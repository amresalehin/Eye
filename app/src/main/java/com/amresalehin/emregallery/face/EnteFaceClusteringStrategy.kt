package com.amresalehin.emregallery.face

import android.database.sqlite.SQLiteDatabase
import android.graphics.RectF
import java.util.UUID

/**
 * Ente-style Linear Incremental Face Clustering Strategy.
 *
 * Characteristics:
 * 1. Linear: Evaluates faces in strict chronological order (oldest photos to newest photos)
 *    to align with natural human identity progression and keep clustering deterministic.
 * 2. Incremental: New observations are matched against established clusters; reprocessing
 *    yields stable clusters without dismantling existing, user-corrected groups.
 * 3. Quality-Aware: Utilizes FaceQualityMetrics (blur, pose, size) to prevent blurry/ambiguous
 *    faces from polluting clean identities. Low-quality or borderline-distance faces generate
 *    review suggestions instead of being forced into confident person clusters.
 * 4. User-Feedback Preserving: Strictly honors manual names, splits, merges, and face exclusions.
 * 5. Strict Provenance Isolation: Only processes embeddings matching [EnteFaceConstants.ENGINE_ID]
 *    and [EnteFaceConstants.MODEL_VERSION].
 */
object EnteFaceClusteringStrategy : FaceClusteringStrategy {

    override val strategyId: String = "ente_linear_incremental_v1"
    override val strategyVersion: Int = 1

    const val DEFAULT_THRESHOLD = EnteFaceConstants.DEFAULT_RECOGNITION_DISTANCE // 0.55f
    const val AMBIGUITY_MARGIN = 0.06f
    const val MIN_QUALITY_FOR_CLUSTER_ANCHOR = 0.60f

    override fun clusterFaces(
        store: FaceClusterStore,
        mediaUris: List<String>,
        engineId: String,
        modelVersion: String,
        embeddingDimension: Int,
        maxDistance: Float,
        onProgress: (processedFaces: Int, totalFaces: Int) -> Unit
    ): Int {
        check(engineId == EnteFaceConstants.ENGINE_ID) {
            "EnteFaceClusteringStrategy must only be run with engine ${EnteFaceConstants.ENGINE_ID}"
        }
        return reclusterChronologically(store, maxDistance, engineId, modelVersion, onProgress)
    }

    data class FaceObservation(
        val mediaUri: String,
        val faceIndex: Int,
        val faceId: String,
        val personId: String?,
        val clusterId: String?,
        val embedding: FloatArray,
        val bounds: RectF,
        val confidence: Float,
        val quality: Float,
        val timestamp: Long
    )

    private data class WorkingCluster(
        var clusterId: String,
        var personId: String,
        var representativeEmbedding: FloatArray,
        var centroidSum: FloatArray,
        var centroid: FloatArray,
        var maxFaceQuality: Float,
        val faces: MutableList<FaceObservation>,
        val mediaUris: HashSet<String> = HashSet(),
        val captureTimesMillis: MutableList<Long> = mutableListOf(),
        val locations: MutableList<Pair<Double, Double>> = mutableListOf()
    )

    private data class PendingReviewCandidate(
        val face: FaceObservation,
        val targetCluster: WorkingCluster,
        val distance: Float
    )

    @Synchronized
    fun reclusterChronologically(
        store: FaceClusterStore,
        maxDistance: Float = DEFAULT_THRESHOLD,
        engineId: String = EnteFaceConstants.ENGINE_ID,
        modelVersion: String = EnteFaceConstants.MODEL_VERSION,
        onProgress: (processedFaces: Int, totalFaces: Int) -> Unit = { _, _ -> }
    ): Int {
        // Phase 1: Read snapshot outside any write transaction so WAL readers and UI stay responsive.
        val readDb = store.readableDatabase
        val observations = mutableListOf<FaceObservation>()
        readDb.rawQuery(
            """SELECT f.media_uri, f.face_index, f.face_id, f.person_id, f.cluster_id,
                      f.embedding, f.box_left, f.box_top, f.box_right, f.box_bottom,
                      f.detection_confidence, f.quality_score,
                      COALESCE(m.indexed_at, f.created_at) AS sort_time
               FROM faces f
               LEFT JOIN indexed_media m ON f.media_uri = m.media_uri AND m.engine_id = f.engine_id
               WHERE f.engine_id=? AND f.model_version=?
               ORDER BY sort_time ASC, f.media_uri ASC, f.face_index ASC""",
            arrayOf(engineId, modelVersion)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val uri = cursor.getString(0)
                val idx = cursor.getInt(1)
                val faceId = cursor.getString(2) ?: "${engineId}#${uri}#${idx}"
                val personId = if (cursor.isNull(3)) null else cursor.getString(3)
                val clusterId = if (cursor.isNull(4)) null else cursor.getString(4)
                val emb = FaceClusterStore.bytesToFloats(cursor.getBlob(5))
                val bounds = RectF(cursor.getFloat(6), cursor.getFloat(7), cursor.getFloat(8), cursor.getFloat(9))
                val conf = cursor.getFloat(10)
                val qual = cursor.getFloat(11)
                val time = cursor.getLong(12)
                observations.add(
                    FaceObservation(uri, idx, faceId, personId, clusterId, emb, bounds, conf, qual, time)
                )
            }
        }

        if (observations.isEmpty()) {
            synchronized(store) {
                val db = store.writableDatabase
                db.beginTransactionNonExclusive()
                try {
                    db.delete("review_suggestions", "engine_id=? AND status='pending'", arrayOf(engineId))
                    store.pruneEmptyAutoPeople(db, engineId)
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
                store.clearPeopleMemoryCache()
        FaceStoreEvents.notifyAllUpdated()
            }
            onProgress(0, 0)
            return 0
        }

        // 2. Load manual feedback exclusions & explicit assignments in one pass.
        val exclusions = mutableMapOf<String, MutableSet<String>>()
        val explicitlyAssignedFaceToPerson = mutableMapOf<String, String>()
        val lockedPeople = mutableSetOf<String>()
        readDb.rawQuery(
            "SELECT source_id, target_id, feedback_type FROM face_feedback WHERE engine_id=? ORDER BY created_at ASC, id ASC",
            arrayOf(engineId)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val src = cursor.getString(0)
                val tgt = cursor.getString(1)
                val type = cursor.getString(2)
                when (type) {
                    "REJECTED_MATCH" -> {
                        exclusions.getOrPut(src) { mutableSetOf() }.add(tgt)
                    }
                    "REMOVE_FACE_FROM_PERSON" -> {
                        exclusions.getOrPut(src) { mutableSetOf() }.add(tgt)
                        if (explicitlyAssignedFaceToPerson[src] == tgt) {
                            explicitlyAssignedFaceToPerson.remove(src)
                        }
                        if (tgt.isNotBlank()) lockedPeople.add(tgt)
                    }
                    "ASSIGN_FACE_TO_PERSON" -> {
                        explicitlyAssignedFaceToPerson[src] = tgt
                        exclusions[src]?.remove(tgt)
                        if (tgt.isNotBlank()) lockedPeople.add(tgt)
                    }
                    "MERGE_PEOPLE" -> {
                        if (src.isNotBlank()) lockedPeople.add(src)
                        if (tgt.isNotBlank()) lockedPeople.add(tgt)
                    }
                    "SPLIT_CLUSTER" -> {
                        if (tgt.isNotBlank()) lockedPeople.add(tgt)
                    }
                }
            }
        }

        // 3. Load full person metadata (v5/v6 columns preserved across recluster),
        // privacy flags (allow_recognition), and pet isolation (entity_type = 'pet').
        data class PreservedPersonMeta(
            val name: String,
            val isHidden: Int,
            val coverMediaUri: String?,
            val coverFaceId: String?,
            val coverFaceIndex: Int?,
            val isPinned: Int,
            val isMe: Int,
            val isPet: Int,
            val entityType: String,
            val petSpecies: String,
            val autoDetectedPet: Int,
            val petConfidence: Float,
            val showLess: Int,
            val allowRecognition: Int,
            val allowMemories: Int,
            val allowSearch: Int,
            val relationship: String,
            val aliases: String,
            val birthday: String,
            val createdAt: Long
        )

        val preservedPeopleMeta = mutableMapOf<String, PreservedPersonMeta>()
        val userNamedPeople = mutableMapOf<String, String>()
        val hiddenPeople = mutableSetOf<String>()
        val userCoverMedia = mutableMapOf<String, String>()
        val recognitionDisabledOrPetPeople = mutableSetOf<String>()

        readDb.rawQuery(
            """SELECT id, name, is_hidden, cover_media_uri, cover_face_id, cover_face_index,
                      is_pinned, is_me, is_pet, entity_type, pet_species, auto_detected_pet, pet_confidence,
                      show_less, allow_recognition, allow_memories, allow_search,
                      relationship, aliases, birthday, created_at
               FROM people WHERE engine_id=?""",
            arrayOf(engineId)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getString(0)
                val name = cursor.getString(1).orEmpty()
                val hidden = cursor.getInt(2)
                val cover = if (cursor.isNull(3)) null else cursor.getString(3)
                val coverFaceId = if (cursor.isNull(4)) null else cursor.getString(4)
                val coverFaceIndex = if (cursor.isNull(5)) null else cursor.getInt(5)
                val isPinned = if (cursor.isNull(6)) 0 else cursor.getInt(6)
                val isMe = if (cursor.isNull(7)) 0 else cursor.getInt(7)
                val isPet = if (cursor.isNull(8)) 0 else cursor.getInt(8)
                val entityType = if (cursor.isNull(9)) "human" else cursor.getString(9).orEmpty().ifBlank { "human" }
                val petSpecies = if (cursor.isNull(10)) "" else cursor.getString(10).orEmpty()
                val autoDetectedPet = if (cursor.isNull(11)) 0 else cursor.getInt(11)
                val petConfidence = if (cursor.isNull(12)) 0f else cursor.getFloat(12)
                val showLess = if (cursor.isNull(13)) 0 else cursor.getInt(13)
                val allowRecognition = if (cursor.isNull(14)) 1 else cursor.getInt(14)
                val allowMemories = if (cursor.isNull(15)) 1 else cursor.getInt(15)
                val allowSearch = if (cursor.isNull(16)) 1 else cursor.getInt(16)
                val relationship = if (cursor.isNull(17)) "" else cursor.getString(17).orEmpty()
                val aliases = if (cursor.isNull(18)) "" else cursor.getString(18).orEmpty()
                val birthday = if (cursor.isNull(19)) "" else cursor.getString(19).orEmpty()
                val createdAt = if (cursor.isNull(20)) System.currentTimeMillis() else cursor.getLong(20)

                preservedPeopleMeta[id] = PreservedPersonMeta(
                    name = name,
                    isHidden = hidden,
                    coverMediaUri = cover,
                    coverFaceId = coverFaceId,
                    coverFaceIndex = coverFaceIndex,
                    isPinned = isPinned,
                    isMe = isMe,
                    isPet = isPet,
                    entityType = entityType,
                    petSpecies = petSpecies,
                    autoDetectedPet = autoDetectedPet,
                    petConfidence = petConfidence,
                    showLess = showLess,
                    allowRecognition = allowRecognition,
                    allowMemories = allowMemories,
                    allowSearch = allowSearch,
                    relationship = relationship,
                    aliases = aliases,
                    birthday = birthday,
                    createdAt = createdAt
                )
                if (name.isNotBlank() && !name.equals("Unknown", ignoreCase = true)) {
                    userNamedPeople[id] = name
                    lockedPeople.add(id)
                }
                if (hidden == 1) {
                    hiddenPeople.add(id)
                    lockedPeople.add(id)
                }
                if (allowRecognition == 0 || entityType.equals("pet", ignoreCase = true)) {
                    recognitionDisabledOrPetPeople.add(id)
                    lockedPeople.add(id)
                }
                if (!cover.isNullOrBlank()) {
                    userCoverMedia[id] = cover
                }
            }
        }

        val mediaContexts = store.loadMediaRecognitionContexts(readDb, engineId)

        // Phase 2: Pure in-memory linear incremental clustering (no SQLite lock held).
        val workingClusters = mutableListOf<WorkingCluster>()
        val (lockedObs, fluidObs) = observations.partition { obs ->
            explicitlyAssignedFaceToPerson.containsKey(obs.faceId) ||
            (obs.personId != null && obs.personId in lockedPeople)
        }

        val lockedByPerson = lockedObs.groupBy { obs ->
            explicitlyAssignedFaceToPerson[obs.faceId] ?: obs.personId ?: "unknown_${obs.faceId}"
        }

        fun addContextToCluster(cluster: WorkingCluster, mediaUri: String) {
            if (cluster.mediaUris.add(mediaUri)) {
                val ctx = mediaContexts[mediaUri] ?: return
                if (ctx.captureTimeMillis > 0L) cluster.captureTimesMillis.add(ctx.captureTimeMillis)
                if (ctx.hasValidLocation) cluster.locations.add(ctx.latitude!! to ctx.longitude!!)
            }
        }

        for ((pId, faces) in lockedByPerson) {
            val clusterId = UUID.randomUUID().toString()
            val dim = faces.first().embedding.size
            val centroidSum = FloatArray(dim)
            for (f in faces) {
                val norm = FaceClusterStore.normalize(f.embedding)
                for (i in 0 until dim) centroidSum[i] += norm[i]
            }
            val centroid = FaceClusterStore.normalize(centroidSum)
            val highestQualFace = faces.maxByOrNull { it.quality } ?: faces.first()
            val wc = WorkingCluster(
                clusterId = clusterId,
                personId = pId,
                representativeEmbedding = FaceClusterStore.normalize(highestQualFace.embedding),
                centroidSum = centroidSum,
                centroid = centroid,
                maxFaceQuality = highestQualFace.quality,
                faces = faces.toMutableList()
            )
            for (f in faces) addContextToCluster(wc, f.mediaUri)
            workingClusters.add(wc)
        }

        // Store cluster references instead of temporary personIds so suggestions resolve cleanly
        // after the ID-preservation pass remaps unnamed clusters to their prior personIds.
        val pendingReviewCandidates = mutableListOf<PendingReviewCandidate>()

        onProgress(lockedObs.size, observations.size)
        for ((facePosition, face) in fluidObs.withIndex()) {
            val normEmb = FaceClusterStore.normalize(face.embedding)
            val excludedForFace = exclusions[face.faceId] ?: emptySet()
            val faceContext = mediaContexts[face.mediaUri]

            val qualityScale = (0.75f + 0.25f * face.quality.coerceIn(0f, 1f))
            val effectiveThresh = maxDistance * qualityScale
            val visualCeiling = effectiveThresh + RecognitionContextScorer.MAX_VISUAL_SLACK

            var bestCluster: WorkingCluster? = null
            var bestDistance = Float.POSITIVE_INFINITY
            var secondBestDistance = Float.POSITIVE_INFINITY

            for (c in workingClusters) {
                if (c.personId in excludedForFace) continue
                if (c.personId in recognitionDisabledOrPetPeople) continue

                if (faceContext != null && !faceContext.isVideo && faceContext.mediaUri in c.mediaUris) {
                    continue
                }

                val distRep = FaceClusterStore.cosineDistance(normEmb, c.representativeEmbedding)
                val distCentroid = FaceClusterStore.cosineDistance(normEmb, c.centroid)
                val visualDist = minOf(distRep, distCentroid)

                val effectiveDist = if (faceContext != null && visualDist <= visualCeiling) {
                    val candidateCtx = CandidateClusterContext(
                        personId = c.personId,
                        captureTimesMillis = c.captureTimesMillis,
                        locations = c.locations,
                        mediaUris = c.mediaUris
                    )
                    val eval = RecognitionContextScorer.evaluate(
                        rawEmbeddingDistance = visualDist,
                        maxDistance = effectiveThresh,
                        observationContext = faceContext,
                        candidateContext = candidateCtx
                    )
                    if (eval.sameMediaConflict) continue
                    eval.adjustedDistance
                } else {
                    visualDist
                }

                if (effectiveDist < bestDistance) {
                    secondBestDistance = bestDistance
                    bestDistance = effectiveDist
                    bestCluster = c
                } else if (effectiveDist < secondBestDistance) {
                    secondBestDistance = effectiveDist
                }
            }

            val isMatch = bestCluster != null && bestDistance <= effectiveThresh
            val isAmbiguous = isMatch && ((secondBestDistance - bestDistance) < AMBIGUITY_MARGIN)

            if (bestCluster != null && isMatch && !isAmbiguous) {
                val cluster = bestCluster
                cluster.faces.add(face)
                addContextToCluster(cluster, face.mediaUri)
                if (cluster.centroidSum.size == normEmb.size) {
                    for (i in normEmb.indices) cluster.centroidSum[i] += normEmb[i]
                    cluster.centroid = FaceClusterStore.normalize(cluster.centroidSum)
                }
                if (face.quality > cluster.maxFaceQuality) {
                    cluster.representativeEmbedding = normEmb
                    cluster.maxFaceQuality = face.quality
                }
            } else if (face.quality < MIN_QUALITY_FOR_CLUSTER_ANCHOR) {
                if (bestCluster != null && bestDistance <= (maxDistance * 1.5f)) {
                    pendingReviewCandidates.add(PendingReviewCandidate(face, bestCluster, bestDistance))
                }
            } else {
                val newClusterId = UUID.randomUUID().toString()
                val newPersonId = UUID.randomUUID().toString()
                val newCluster = WorkingCluster(
                    clusterId = newClusterId,
                    personId = newPersonId,
                    representativeEmbedding = normEmb.copyOf(),
                    centroidSum = normEmb.copyOf(),
                    centroid = normEmb.copyOf(),
                    maxFaceQuality = face.quality,
                    faces = mutableListOf(face)
                )
                addContextToCluster(newCluster, face.mediaUri)
                workingClusters.add(newCluster)

                if (bestCluster != null && bestDistance <= (maxDistance * 1.15f)) {
                    pendingReviewCandidates.add(PendingReviewCandidate(face, bestCluster, bestDistance))
                }
            }
            val processedFaces = lockedObs.size + facePosition + 1
            val interval = maxOf(1, observations.size / 100)
            if (processedFaces % interval == 0 || processedFaces == observations.size) {
                onProgress(processedFaces, observations.size)
            }
        }

        // Preserve identities for unchanged unnamed groups; locked identity records always win.
        val usedPersonIds = mutableSetOf<String>()
        val usedClusterIds = mutableSetOf<String>()
        for (cluster in workingClusters) {
            if (cluster.personId !in lockedPeople) {
                val priorId = cluster.faces.mapNotNull { it.personId }.groupingBy { it }.eachCount().entries
                    .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
                    .firstOrNull { it.key !in lockedPeople && it.key !in usedPersonIds }?.key
                if (priorId != null) cluster.personId = priorId
            }
            if (!usedPersonIds.add(cluster.personId)) {
                cluster.personId = UUID.randomUUID().toString()
                usedPersonIds.add(cluster.personId)
            }
            val priorCluster = cluster.faces.mapNotNull { it.clusterId }.groupingBy { it }.eachCount().entries
                .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
                .firstOrNull { it.key !in usedClusterIds }?.key
            if (priorCluster != null) cluster.clusterId = priorCluster
            if (!usedClusterIds.add(cluster.clusterId)) {
                cluster.clusterId = UUID.randomUUID().toString()
                usedClusterIds.add(cluster.clusterId)
            }
        }

        // Resolve review suggestions AFTER ID-preservation so suggested_person_id always references
        // the final persisted person row.
        val assignedPersonByFaceId = HashMap<String, String>(observations.size)
        for (c in workingClusters) {
            for (f in c.faces) assignedPersonByFaceId[f.faceId] = c.personId
        }
        val resolvedSuggestions = LinkedHashMap<String, Triple<FaceObservation, String, Float>>()
        for (cand in pendingReviewCandidates) {
            val targetPersonId = cand.targetCluster.personId
            if (targetPersonId in recognitionDisabledOrPetPeople) continue
            if (targetPersonId in (exclusions[cand.face.faceId] ?: emptySet())) continue
            if (assignedPersonByFaceId[cand.face.faceId] == targetPersonId) continue
            val dedupKey = "${cand.face.faceId}|$targetPersonId"
            val existing = resolvedSuggestions[dedupKey]
            if (existing == null || cand.distance < existing.third) {
                resolvedSuggestions[dedupKey] = Triple(cand.face, targetPersonId, cand.distance)
            }
        }

        // Phase 3: Short, non-exclusive atomic write commit using compiled SQLiteStatements.
        synchronized(store) {
            val db = store.writableDatabase
            val now = System.currentTimeMillis()
            val dim = observations.first().embedding.size
            db.beginTransactionNonExclusive()
            try {
                db.delete("clusters", "engine_id=? AND model_version=?", arrayOf(engineId, modelVersion))
                db.execSQL(
                    "UPDATE faces SET cluster_id=NULL, person_id=NULL WHERE engine_id=? AND model_version=?",
                    arrayOf(engineId, modelVersion)
                )

                val updatePersonStmt = db.compileStatement(
                    """UPDATE people SET
                           name=?, cover_media_uri=?, cover_face_id=?, cover_face_index=?, is_hidden=?,
                           is_pinned=?, is_me=?, is_pet=?, entity_type=?, pet_species=?, auto_detected_pet=?,
                           pet_confidence=?, show_less=?, allow_recognition=?, allow_memories=?, allow_search=?,
                           relationship=?, aliases=?, birthday=?, engine_id=?, created_at=?, updated_at=?
                       WHERE id=?""".trimIndent()
                )
                val insertPersonStmt = db.compileStatement(
                    """INSERT OR IGNORE INTO people (
                           id, name, cover_media_uri, cover_face_id, cover_face_index, is_hidden,
                           is_pinned, is_me, is_pet, entity_type, pet_species, auto_detected_pet,
                           pet_confidence, show_less, allow_recognition, allow_memories, allow_search,
                           relationship, aliases, birthday, engine_id, created_at, updated_at
                       ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""".trimIndent()
                )
                val insertClusterStmt = db.compileStatement(
                    """INSERT INTO clusters (
                           id, person_id, display_name, centroid, embedding_dim,
                           engine_id, model_version, face_count, representative_face_id, created_at, updated_at
                       ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""".trimIndent()
                )
                val updateFaceStmt = db.compileStatement(
                    "UPDATE faces SET cluster_id=?, person_id=? WHERE media_uri=? AND face_index=? AND engine_id=?"
                )
                val insertSuggestionStmt = db.compileStatement(
                    """INSERT OR REPLACE INTO review_suggestions (
                           id, face_id, media_uri, face_index, engine_id, suggested_person_id,
                           distance, status, created_at
                       ) VALUES (?, ?, ?, ?, ?, ?, ?, 'pending', ?)""".trimIndent()
                )

                try {
                    for (c in workingClusters) {
                        val preserved = preservedPeopleMeta[c.personId]
                        val preservedName = userNamedPeople[c.personId] ?: preserved?.name.orEmpty()
                        val isHidden = preserved?.isHidden ?: if (hiddenPeople.contains(c.personId)) 1 else 0
                        val coverMedia = userCoverMedia[c.personId] ?: preserved?.coverMediaUri ?: (c.faces.maxByOrNull { it.quality }?.mediaUri ?: c.faces.first().mediaUri)

                        updatePersonStmt.clearBindings()
                        updatePersonStmt.bindString(1, preservedName)
                        updatePersonStmt.bindString(2, coverMedia)
                        if (preserved?.coverFaceId != null) updatePersonStmt.bindString(3, preserved.coverFaceId) else updatePersonStmt.bindNull(3)
                        if (preserved?.coverFaceIndex != null) updatePersonStmt.bindLong(4, preserved.coverFaceIndex.toLong()) else updatePersonStmt.bindNull(4)
                        updatePersonStmt.bindLong(5, isHidden.toLong())
                        updatePersonStmt.bindLong(6, (preserved?.isPinned ?: 0).toLong())
                        updatePersonStmt.bindLong(7, (preserved?.isMe ?: 0).toLong())
                        updatePersonStmt.bindLong(8, (preserved?.isPet ?: 0).toLong())
                        updatePersonStmt.bindString(9, preserved?.entityType ?: "human")
                        updatePersonStmt.bindString(10, preserved?.petSpecies ?: "")
                        updatePersonStmt.bindLong(11, (preserved?.autoDetectedPet ?: 0).toLong())
                        updatePersonStmt.bindDouble(12, (preserved?.petConfidence ?: 0f).toDouble())
                        updatePersonStmt.bindLong(13, (preserved?.showLess ?: 0).toLong())
                        updatePersonStmt.bindLong(14, (preserved?.allowRecognition ?: 1).toLong())
                        updatePersonStmt.bindLong(15, (preserved?.allowMemories ?: 1).toLong())
                        updatePersonStmt.bindLong(16, (preserved?.allowSearch ?: 1).toLong())
                        updatePersonStmt.bindString(17, preserved?.relationship ?: "")
                        updatePersonStmt.bindString(18, preserved?.aliases ?: "")
                        updatePersonStmt.bindString(19, preserved?.birthday ?: "")
                        updatePersonStmt.bindString(20, engineId)
                        updatePersonStmt.bindLong(21, preserved?.createdAt ?: now)
                        updatePersonStmt.bindLong(22, now)
                        updatePersonStmt.bindString(23, c.personId)
                        if (updatePersonStmt.executeUpdateDelete() == 0) {
                            insertPersonStmt.clearBindings()
                            insertPersonStmt.bindString(1, c.personId)
                            insertPersonStmt.bindString(2, preservedName)
                            insertPersonStmt.bindString(3, coverMedia)
                            if (preserved?.coverFaceId != null) insertPersonStmt.bindString(4, preserved.coverFaceId) else insertPersonStmt.bindNull(4)
                            if (preserved?.coverFaceIndex != null) insertPersonStmt.bindLong(5, preserved.coverFaceIndex.toLong()) else insertPersonStmt.bindNull(5)
                            insertPersonStmt.bindLong(6, isHidden.toLong())
                            insertPersonStmt.bindLong(7, (preserved?.isPinned ?: 0).toLong())
                            insertPersonStmt.bindLong(8, (preserved?.isMe ?: 0).toLong())
                            insertPersonStmt.bindLong(9, (preserved?.isPet ?: 0).toLong())
                            insertPersonStmt.bindString(10, preserved?.entityType ?: "human")
                            insertPersonStmt.bindString(11, preserved?.petSpecies ?: "")
                            insertPersonStmt.bindLong(12, (preserved?.autoDetectedPet ?: 0).toLong())
                            insertPersonStmt.bindDouble(13, (preserved?.petConfidence ?: 0f).toDouble())
                            insertPersonStmt.bindLong(14, (preserved?.showLess ?: 0).toLong())
                            insertPersonStmt.bindLong(15, (preserved?.allowRecognition ?: 1).toLong())
                            insertPersonStmt.bindLong(16, (preserved?.allowMemories ?: 1).toLong())
                            insertPersonStmt.bindLong(17, (preserved?.allowSearch ?: 1).toLong())
                            insertPersonStmt.bindString(18, preserved?.relationship ?: "")
                            insertPersonStmt.bindString(19, preserved?.aliases ?: "")
                            insertPersonStmt.bindString(20, preserved?.birthday ?: "")
                            insertPersonStmt.bindString(21, engineId)
                            insertPersonStmt.bindLong(22, preserved?.createdAt ?: now)
                            insertPersonStmt.bindLong(23, now)
                            insertPersonStmt.executeInsert()
                        }

                        insertClusterStmt.clearBindings()
                        insertClusterStmt.bindString(1, c.clusterId)
                        insertClusterStmt.bindString(2, c.personId)
                        insertClusterStmt.bindString(3, preservedName)
                        insertClusterStmt.bindBlob(4, FaceClusterStore.floatsToBytes(c.centroid))
                        insertClusterStmt.bindLong(5, dim.toLong())
                        insertClusterStmt.bindString(6, engineId)
                        insertClusterStmt.bindString(7, modelVersion)
                        insertClusterStmt.bindLong(8, c.faces.size.toLong())
                        val repFaceId = c.faces.firstOrNull()?.faceId
                        if (repFaceId != null) insertClusterStmt.bindString(9, repFaceId) else insertClusterStmt.bindNull(9)
                        insertClusterStmt.bindLong(10, now)
                        insertClusterStmt.bindLong(11, now)
                        insertClusterStmt.executeInsert()

                        for (f in c.faces) {
                            updateFaceStmt.clearBindings()
                            updateFaceStmt.bindString(1, c.clusterId)
                            updateFaceStmt.bindString(2, c.personId)
                            updateFaceStmt.bindString(3, f.mediaUri)
                            updateFaceStmt.bindLong(4, f.faceIndex.toLong())
                            updateFaceStmt.bindString(5, engineId)
                            updateFaceStmt.executeUpdateDelete()
                        }
                    }

                    // Sync video_face_tracks with updated person_id / cluster_id from faces
                    db.execSQL(
                        """UPDATE video_face_tracks
                           SET person_id = (SELECT f.person_id FROM faces f
                                            WHERE f.media_uri = video_face_tracks.media_uri
                                              AND f.face_index = video_face_tracks.track_index
                                              AND f.engine_id = video_face_tracks.engine_id),
                               cluster_id = (SELECT f.cluster_id FROM faces f
                                             WHERE f.media_uri = video_face_tracks.media_uri
                                               AND f.face_index = video_face_tracks.track_index
                                               AND f.engine_id = video_face_tracks.engine_id)
                           WHERE engine_id = ?""".trimIndent(),
                        arrayOf(engineId)
                    )

                    // Clean up old pending suggestions for this engine and insert freshly resolved ones
                    db.delete("review_suggestions", "engine_id=? AND status='pending'", arrayOf(engineId))
                    for ((face, targetPersonId, dist) in resolvedSuggestions.values) {
                        insertSuggestionStmt.clearBindings()
                        insertSuggestionStmt.bindString(1, UUID.randomUUID().toString())
                        insertSuggestionStmt.bindString(2, face.faceId)
                        insertSuggestionStmt.bindString(3, face.mediaUri)
                        insertSuggestionStmt.bindLong(4, face.faceIndex.toLong())
                        insertSuggestionStmt.bindString(5, engineId)
                        insertSuggestionStmt.bindString(6, targetPersonId)
                        insertSuggestionStmt.bindDouble(7, dist.toDouble())
                        insertSuggestionStmt.bindLong(8, now)
                        insertSuggestionStmt.executeInsert()
                    }
                    store.pruneEmptyAutoPeople(db, engineId)

                    db.setTransactionSuccessful()
                } finally {
                    updatePersonStmt.close()
                    insertPersonStmt.close()
                    insertClusterStmt.close()
                    updateFaceStmt.close()
                    insertSuggestionStmt.close()
                }
            } finally {
                db.endTransaction()
                store.clearPeopleMemoryCache()
        FaceStoreEvents.notifyAllUpdated()
            }
        }
        return workingClusters.size
    }

    private fun computeMeanNormalized(embeddings: List<FloatArray>, dim: Int): FloatArray {
        val sum = FloatArray(dim)
        for (emb in embeddings) {
            val norm = FaceClusterStore.normalize(emb)
            for (i in 0 until dim) sum[i] += norm[i]
        }
        return FaceClusterStore.normalize(sum)
    }
}
