package com.amresalehin.emregallery.face

import android.content.ContentValues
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

    @Synchronized
    fun reclusterChronologically(
        store: FaceClusterStore,
        maxDistance: Float = DEFAULT_THRESHOLD,
        engineId: String = EnteFaceConstants.ENGINE_ID,
        modelVersion: String = EnteFaceConstants.MODEL_VERSION,
        onProgress: (processedFaces: Int, totalFaces: Int) -> Unit = { _, _ -> }
    ): Int {
        val db = store.writableDatabase
        db.beginTransaction()
        try {
            // 1. Fetch all faces for this engine with photo date ordering (chronological)
            val observations = mutableListOf<FaceObservation>()
            db.rawQuery(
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
                store.pruneEmptyAutoPeople(db, engineId)
                db.setTransactionSuccessful()
                onProgress(0, 0)
                return 0
            }

            // 2. Load manual feedback exclusions: (source_id -> excluded target person IDs)
            val exclusions = mutableMapOf<String, MutableSet<String>>()
            db.rawQuery(
                """SELECT source_id, target_id FROM face_feedback
                   WHERE engine_id=? AND feedback_type IN ('REJECTED_MATCH', 'REMOVE_FACE_FROM_PERSON')""",
                arrayOf(engineId)
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val src = cursor.getString(0)
                    val tgt = cursor.getString(1)
                    exclusions.getOrPut(src) { mutableSetOf() }.add(tgt)
                }
            }

            // 3. Load full person metadata (v5/v6 columns preserved across recluster),
            // privacy flags (allow_recognition), and pet isolation (entity_type = 'pet').
            data class PreservedPersonMeta(
                val name: String,
                val isHidden: Int,
                val coverMediaUri: String?,
                val coverFaceId: String?,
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
            val lockedPeople = mutableSetOf<String>()
            val recognitionDisabledOrPetPeople = mutableSetOf<String>()

            db.rawQuery(
                """SELECT id, name, is_hidden, cover_media_uri, cover_face_id,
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
                    val isPinned = if (cursor.isNull(5)) 0 else cursor.getInt(5)
                    val isMe = if (cursor.isNull(6)) 0 else cursor.getInt(6)
                    val isPet = if (cursor.isNull(7)) 0 else cursor.getInt(7)
                    val entityType = if (cursor.isNull(8)) "human" else cursor.getString(8).orEmpty().ifBlank { "human" }
                    val petSpecies = if (cursor.isNull(9)) "" else cursor.getString(9).orEmpty()
                    val autoDetectedPet = if (cursor.isNull(10)) 0 else cursor.getInt(10)
                    val petConfidence = if (cursor.isNull(11)) 0f else cursor.getFloat(11)
                    val showLess = if (cursor.isNull(12)) 0 else cursor.getInt(12)
                    val allowRecognition = if (cursor.isNull(13)) 1 else cursor.getInt(13)
                    val allowMemories = if (cursor.isNull(14)) 1 else cursor.getInt(14)
                    val allowSearch = if (cursor.isNull(15)) 1 else cursor.getInt(15)
                    val relationship = if (cursor.isNull(16)) "" else cursor.getString(16).orEmpty()
                    val aliases = if (cursor.isNull(17)) "" else cursor.getString(17).orEmpty()
                    val birthday = if (cursor.isNull(18)) "" else cursor.getString(18).orEmpty()
                    val createdAt = if (cursor.isNull(19)) System.currentTimeMillis() else cursor.getLong(19)

                    preservedPeopleMeta[id] = PreservedPersonMeta(
                        name = name,
                        isHidden = hidden,
                        coverMediaUri = cover,
                        coverFaceId = coverFaceId,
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

            // 4. Locked faces: faces explicitly assigned by user, merged, split, or in named/hidden people
            val explicitlyAssignedFaceToPerson = mutableMapOf<String, String>()
            db.rawQuery(
                "SELECT source_id, target_id, feedback_type FROM face_feedback WHERE engine_id=?",
                arrayOf(engineId)
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val src = cursor.getString(0)
                    val tgt = cursor.getString(1)
                    val type = cursor.getString(2)
                    when (type) {
                        "ASSIGN_FACE_TO_PERSON" -> {
                            explicitlyAssignedFaceToPerson[src] = tgt
                            if (tgt.isNotBlank()) lockedPeople.add(tgt)
                        }
                        "REMOVE_FACE_FROM_PERSON" -> {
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

            val workingClusters = mutableListOf<WorkingCluster>()

            // Partition locked faces from fluid faces
            val (lockedObs, fluidObs) = observations.partition { obs ->
                explicitlyAssignedFaceToPerson.containsKey(obs.faceId) ||
                (obs.personId != null && obs.personId in lockedPeople)
            }

            // Seed working clusters from user-named / explicitly locked persons
            val lockedByPerson = lockedObs.groupBy { obs ->
                explicitlyAssignedFaceToPerson[obs.faceId] ?: obs.personId ?: "unknown_${obs.faceId}"
            }

            val mediaContexts = store.loadMediaRecognitionContexts(db, engineId)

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

            // 5. Linear Incremental Pass on remaining faces in chronological order
            val suggestionsToInsert = mutableListOf<ContentValues>()

            onProgress(lockedObs.size, observations.size)
            for ((facePosition, face) in fluidObs.withIndex()) {
                val normEmb = FaceClusterStore.normalize(face.embedding)
                val excludedForFace = exclusions[face.faceId] ?: emptySet()
                val faceContext = mediaContexts[face.mediaUri]

                // Dynamic threshold based on face quality:
                // Lower quality faces require stricter proximity to prevent noise pollution.
                val qualityScale = (0.75f + 0.25f * face.quality.coerceIn(0f, 1f))
                val effectiveThresh = maxDistance * qualityScale
                val visualCeiling = effectiveThresh + RecognitionContextScorer.MAX_VISUAL_SLACK

                var bestCluster: WorkingCluster? = null
                var bestDistance = Float.POSITIVE_INFINITY
                var secondBestDistance = Float.POSITIVE_INFINITY

                for (c in workingClusters) {
                    if (c.personId in excludedForFace) continue
                    if (c.personId in recognitionDisabledOrPetPeople) continue

                    // Fast same-photo conflict reject before vector math when context is present
                    if (faceContext != null && !faceContext.isVideo && faceContext.mediaUri in c.mediaUris) {
                        continue
                    }

                    // In Ente pipeline, compare with cluster representative & centroid
                    val distRep = FaceClusterStore.cosineDistance(normEmb, c.representativeEmbedding)
                    val distCentroid = FaceClusterStore.cosineDistance(normEmb, c.centroid)
                    val visualDist = minOf(distRep, distCentroid)

                    // Contextual intelligence: time & location act ONLY as bounded supporting evidence,
                    // never as proof of identity, and only evaluated inside the visual gate.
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
                    // Update cluster centroid incrementally in O(D) instead of O(|cluster|*D)
                    if (cluster.centroidSum.size == normEmb.size) {
                        for (i in normEmb.indices) cluster.centroidSum[i] += normEmb[i]
                        cluster.centroid = FaceClusterStore.normalize(cluster.centroidSum)
                    }
                    if (face.quality > cluster.maxFaceQuality) {
                        cluster.representativeEmbedding = normEmb
                        cluster.maxFaceQuality = face.quality
                    }
                } else if (face.quality < MIN_QUALITY_FOR_CLUSTER_ANCHOR) {
                    // Quality is below anchor threshold; do not mint a brand-new identity.
                    // Generate review suggestion if a candidate cluster exists.
                    if (bestCluster != null && bestDistance <= (maxDistance * 1.5f)) {
                        val suggestion = ContentValues().apply {
                            put("id", UUID.randomUUID().toString())
                            put("face_id", face.faceId)
                            put("media_uri", face.mediaUri)
                            put("face_index", face.faceIndex)
                            put("engine_id", engineId)
                            put("suggested_person_id", bestCluster.personId)
                            put("distance", bestDistance)
                            put("status", "pending")
                            put("created_at", System.currentTimeMillis())
                        }
                        suggestionsToInsert.add(suggestion)
                    }
                } else {
                    // Confident, high-quality face: create a new cluster / person identity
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

                    // If borderline or ambiguous, generate a review suggestion for the best match
                    if (bestCluster != null && bestDistance <= (maxDistance * 1.15f)) {
                        val suggestion = ContentValues().apply {
                            put("id", UUID.randomUUID().toString())
                            put("face_id", face.faceId)
                            put("media_uri", face.mediaUri)
                            put("face_index", face.faceIndex)
                            put("engine_id", engineId)
                            put("suggested_person_id", bestCluster.personId)
                            put("distance", bestDistance)
                            put("status", "pending")
                            put("created_at", System.currentTimeMillis())
                        }
                        suggestionsToInsert.add(suggestion)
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

            // 6. Persist Updated Clusters and Faces for this engine
            // Remove previous non-locked clusters for this engine only
            db.delete("clusters", "engine_id=? AND model_version=?", arrayOf(engineId, modelVersion))

            val now = System.currentTimeMillis()
            val dim = observations.first().embedding.size

            for (c in workingClusters) {
                val preserved = preservedPeopleMeta[c.personId]
                val preservedName = userNamedPeople[c.personId] ?: preserved?.name.orEmpty()
                val isHidden = preserved?.isHidden ?: if (hiddenPeople.contains(c.personId)) 1 else 0
                val coverMedia = userCoverMedia[c.personId] ?: preserved?.coverMediaUri ?: (c.faces.maxByOrNull { it.quality }?.mediaUri ?: c.faces.first().mediaUri)

                val personVals = ContentValues().apply {
                    put("id", c.personId)
                    put("name", preservedName)
                    put("cover_media_uri", coverMedia)
                    put("cover_face_id", preserved?.coverFaceId)
                    put("is_hidden", isHidden)
                    put("is_pinned", preserved?.isPinned ?: 0)
                    put("is_me", preserved?.isMe ?: 0)
                    put("is_pet", preserved?.isPet ?: 0)
                    put("entity_type", preserved?.entityType ?: "human")
                    put("pet_species", preserved?.petSpecies ?: "")
                    put("auto_detected_pet", preserved?.autoDetectedPet ?: 0)
                    put("pet_confidence", preserved?.petConfidence ?: 0f)
                    put("show_less", preserved?.showLess ?: 0)
                    put("allow_recognition", preserved?.allowRecognition ?: 1)
                    put("allow_memories", preserved?.allowMemories ?: 1)
                    put("allow_search", preserved?.allowSearch ?: 1)
                    put("relationship", preserved?.relationship ?: "")
                    put("aliases", preserved?.aliases ?: "")
                    put("birthday", preserved?.birthday ?: "")
                    put("engine_id", engineId)
                    put("created_at", preserved?.createdAt ?: now)
                    put("updated_at", now)
                }
                db.insertWithOnConflict("people", null, personVals, SQLiteDatabase.CONFLICT_REPLACE)

                val clusterVals = ContentValues().apply {
                    put("id", c.clusterId)
                    put("person_id", c.personId)
                    put("display_name", preservedName)
                    put("centroid", FaceClusterStore.floatsToBytes(c.centroid))
                    put("embedding_dim", dim)
                    put("engine_id", engineId)
                    put("model_version", modelVersion)
                    put("face_count", c.faces.size)
                    put("representative_face_id", c.faces.firstOrNull()?.faceId)
                    put("created_at", now)
                    put("updated_at", now)
                }
                db.insertOrThrow("clusters", null, clusterVals)

                for (f in c.faces) {
                    val faceVals = ContentValues().apply {
                        put("cluster_id", c.clusterId)
                        put("person_id", c.personId)
                    }
                    db.update(
                        "faces",
                        faceVals,
                        "media_uri=? AND face_index=? AND engine_id=?",
                        arrayOf(f.mediaUri, f.faceIndex.toString(), engineId)
                    )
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

            // Clean up old pending suggestions for this engine and insert new ones
            db.delete("review_suggestions", "engine_id=? AND status='pending'", arrayOf(engineId))
            for (s in suggestionsToInsert) {
                db.insertWithOnConflict("review_suggestions", null, s, SQLiteDatabase.CONFLICT_REPLACE)
            }
            store.pruneEmptyAutoPeople(db, engineId)

            db.setTransactionSuccessful()
            return workingClusters.size
        } finally {
            db.endTransaction()
        }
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
