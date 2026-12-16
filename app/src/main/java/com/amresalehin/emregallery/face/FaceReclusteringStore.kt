package com.amresalehin.emregallery.face

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.graphics.RectF
import android.net.Uri
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.sqrt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

internal class FaceReclusteringStore(private val store: FaceClusterStore) {

    fun reclusterAllSafely(
        maxDistance: Float = 0.60f,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID,
        modelVersion: String = BuffaloLFaceEngine.MODEL_VERSION
    ): Int = FaceProcessingCoordinator.withProcessing(
        operationId = "reclusterAllSafely_${System.nanoTime()}",
        type = FaceProcessingOperation.GROUPING,
        engineId = engineId,
        description = "Reclustering all faces"
    ) {
        data class FaceEntry(
            val mediaUri: String,
            val faceIndex: Int,
            val faceId: String,
            val personId: String?,
            val clusterId: String?,
            val embedding: FloatArray,
            val bounds: RectF,
            val confidence: Float,
            val quality: Float
        )

        class TempCluster(
            var id: String,
            var personId: String,
            val centroidSum: FloatArray,
            var centroid: FloatArray,
            val faces: MutableList<FaceEntry>,
            val mediaUris: HashSet<String> = HashSet(),
            val captureTimesMillis: MutableList<Long> = mutableListOf(),
            val locations: MutableList<Pair<Double, Double>> = mutableListOf()
        )

        data class PendingReviewCandidate(
            val face: FaceEntry,
            val targetCluster: TempCluster,
            val distance: Float
        )

        // Phase 1: Read snapshot outside any write transaction so WAL readers and UI stay responsive.
        val readDb = store.readableDatabase
        val engineFaces = mutableListOf<FaceEntry>()
        readDb.rawQuery(
            """SELECT media_uri, face_index, face_id, person_id, cluster_id, embedding,
                      box_left, box_top, box_right, box_bottom, detection_confidence, quality_score
               FROM faces
               WHERE engine_id=? AND model_version=?""",
            arrayOf(engineId, modelVersion)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val mediaUri = cursor.getString(0)
                val faceIndex = cursor.getInt(1)
                val faceId = cursor.getString(2) ?: "${engineId}#${mediaUri}#${faceIndex}"
                val personId = if (cursor.isNull(3)) null else cursor.getString(3)
                val clusterId = if (cursor.isNull(4)) null else cursor.getString(4)
                val emb = FaceVectorMath.bytesToFloats(cursor.getBlob(5))
                val bounds = RectF(cursor.getFloat(6), cursor.getFloat(7), cursor.getFloat(8), cursor.getFloat(9))
                val conf = cursor.getFloat(10)
                val qual = cursor.getFloat(11)
                engineFaces += FaceEntry(mediaUri, faceIndex, faceId, personId, clusterId, emb, bounds, conf, qual)
            }
        }

        if (engineFaces.isEmpty()) {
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
                store.cache.clearPeopleMemoryCache()
                FaceStoreEvents.notifyAllUpdated()
            }
            return@withProcessing 0
        }

        val lockedFaceIds = mutableSetOf<String>()
        val lockedPersonIds = mutableSetOf<String>()
        val exclusions = mutableMapOf<String, MutableSet<String>>()

        readDb.rawQuery(
            "SELECT source_id, target_id, feedback_type FROM face_feedback WHERE engine_id=?",
            arrayOf(engineId)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val src = cursor.getString(0)
                val tgt = cursor.getString(1)
                val type = cursor.getString(2)
                when (type) {
                    "ASSIGN_FACE_TO_PERSON" -> {
                        lockedFaceIds.add(src)
                        if (tgt.isNotBlank()) lockedPersonIds.add(tgt)
                    }
                    "REMOVE_FACE_FROM_PERSON" -> {
                        lockedFaceIds.add(src)
                        if (tgt.isNotBlank()) {
                            lockedPersonIds.add(tgt)
                            exclusions.getOrPut(src) { mutableSetOf() }.add(tgt)
                        }
                    }
                    "REJECTED_MATCH" -> {
                        if (tgt.isNotBlank()) {
                            exclusions.getOrPut(src) { mutableSetOf() }.add(tgt)
                        }
                    }
                    "MERGE_PEOPLE" -> {
                        if (src.isNotBlank()) lockedPersonIds.add(src)
                        if (tgt.isNotBlank()) lockedPersonIds.add(tgt)
                    }
                    "SPLIT_CLUSTER" -> {
                        if (tgt.isNotBlank()) lockedPersonIds.add(tgt)
                    }
                }
            }
        }

        val preservedPeopleRecords = mutableMapOf<String, RestorablePersonRecord>()
        val recognitionDisabledPeople = mutableSetOf<String>()
        val petPeopleIds = mutableSetOf<String>()
        readDb.rawQuery(
            """SELECT id, name, cover_face_id, cover_media_uri, cover_face_index, is_hidden,
                      COALESCE(is_pinned, 0), COALESCE(is_me, 0), COALESCE(is_pet, 0),
                      COALESCE(entity_type, 'human'), COALESCE(pet_species, ''),
                      COALESCE(auto_detected_pet, 0), COALESCE(pet_confidence, 0.0),
                      COALESCE(show_less, 0), COALESCE(allow_recognition, 1),
                      COALESCE(allow_memories, 1), COALESCE(allow_search, 1),
                      COALESCE(relationship, ''), COALESCE(aliases, ''), COALESCE(birthday, ''),
                      engine_id, created_at
               FROM people WHERE engine_id=?""".trimIndent(),
            arrayOf(engineId)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getString(0)
                val name = cursor.getString(1).orEmpty()
                val rec = RestorablePersonRecord(
                    id = id,
                    name = name,
                    coverFaceId = if (cursor.isNull(2)) null else cursor.getString(2),
                    coverMediaUri = if (cursor.isNull(3)) null else cursor.getString(3),
                    coverFaceIndex = if (cursor.isNull(4)) null else cursor.getInt(4),
                    isHidden = cursor.getInt(5) == 1,
                    isPinned = cursor.getInt(6) == 1,
                    isMe = cursor.getInt(7) == 1,
                    isPet = cursor.getInt(8) == 1,
                    entityType = cursor.getString(9).orEmpty().ifBlank { "human" },
                    petSpecies = cursor.getString(10).orEmpty(),
                    isAutoDetectedPet = cursor.getInt(11) == 1,
                    petConfidence = cursor.getFloat(12),
                    showLess = cursor.getInt(13) == 1,
                    allowRecognition = cursor.getInt(14) == 1,
                    allowMemories = cursor.getInt(15) == 1,
                    allowSearch = cursor.getInt(16) == 1,
                    relationship = cursor.getString(17).orEmpty(),
                    aliases = cursor.getString(18).orEmpty(),
                    birthday = cursor.getString(19).orEmpty(),
                    engineId = cursor.getString(20).orEmpty(),
                    createdAt = cursor.getLong(21)
                )
                preservedPeopleRecords[id] = rec
                if (name.isNotBlank() && !name.equals("Unknown", ignoreCase = true)) {
                    lockedPersonIds.add(id)
                }
                if (rec.isHidden || !rec.allowRecognition || rec.entityType == "pet") {
                    lockedPersonIds.add(id)
                }
                if (!rec.allowRecognition) recognitionDisabledPeople.add(id)
                if (rec.entityType == "pet") petPeopleIds.add(id)
            }
        }
        val mediaContextsByUri = store.loadMediaRecognitionContexts(readDb, engineId)

        // Phase 2: Pure in-memory clustering with O(D) incremental centroids and zero DB locks.
        fun addContextToCluster(cluster: TempCluster, mediaUri: String) {
            if (cluster.mediaUris.add(mediaUri)) {
                val ctx = mediaContextsByUri[mediaUri] ?: return
                if (ctx.captureTimeMillis > 0L) cluster.captureTimesMillis.add(ctx.captureTimeMillis)
                if (ctx.hasValidLocation) cluster.locations.add(ctx.latitude!! to ctx.longitude!!)
            }
        }

        val tempClusters = mutableListOf<TempCluster>()
        val pendingReviewCandidates = mutableListOf<PendingReviewCandidate>()

        val (lockedOrNamedFaces, fluidFaces) = engineFaces.partition {
            it.faceId in lockedFaceIds || (it.personId != null && it.personId in lockedPersonIds)
        }

        val groupedByPerson = lockedOrNamedFaces.groupBy { it.personId ?: UUID.randomUUID().toString() }
        for ((personId, faces) in groupedByPerson) {
            val clusterId = UUID.randomUUID().toString()
            val dim = faces.first().embedding.size
            val centroidSum = FloatArray(dim)
            faces.forEach { f ->
                val norm = FaceVectorMath.normalize(f.embedding)
                for (i in 0 until dim) centroidSum[i] += norm[i]
            }
            val centroid = FaceVectorMath.normalize(centroidSum)
            val cluster = TempCluster(clusterId, personId, centroidSum, centroid, faces.toMutableList())
            for (f in faces) addContextToCluster(cluster, f.mediaUri)
            tempClusters.add(cluster)
        }

        val visualCeiling = maxDistance + RecognitionContextScorer.MAX_VISUAL_SLACK
        for (face in fluidFaces) {
            val normVec = FaceVectorMath.normalize(face.embedding)
            val excludedForFace = exclusions[face.faceId] ?: emptySet()
            val obsCtx = mediaContextsByUri[face.mediaUri]

            var best: TempCluster? = null
            var bestDist = Float.POSITIVE_INFINITY
            var secondBestDist = Float.POSITIVE_INFINITY

            for (c in tempClusters) {
                if (c.personId in recognitionDisabledPeople || c.personId in petPeopleIds) continue
                if (c.personId in excludedForFace) continue
                if (obsCtx != null && !obsCtx.isVideo && obsCtx.mediaUri in c.mediaUris) continue

                val rawDist = FaceVectorMath.cosineDistance(normVec, c.centroid)
                val dist = if (obsCtx != null && rawDist <= visualCeiling) {
                    val candCtx = CandidateClusterContext(
                        personId = c.personId,
                        captureTimesMillis = c.captureTimesMillis,
                        locations = c.locations,
                        mediaUris = c.mediaUris
                    )
                    val eval = RecognitionContextScorer.evaluate(rawDist, maxDistance, obsCtx, candCtx)
                    if (eval.sameMediaConflict) continue
                    eval.adjustedDistance
                } else {
                    rawDist
                }
                if (dist < bestDist) {
                    secondBestDist = bestDist
                    bestDist = dist
                    best = c
                } else if (dist < secondBestDist) {
                    secondBestDist = dist
                }
            }

            val effThresh = if (face.quality < 0.40f) maxDistance * 0.85f else maxDistance
            val isMatch = best != null && bestDist <= effThresh
            val isAmbiguous = isMatch && (secondBestDist - bestDist < 0.05f) && bestDist > (effThresh * 0.8f)

            if (best != null && isMatch && !isAmbiguous) {
                best.faces.add(face)
                addContextToCluster(best, face.mediaUri)
                if (best.centroidSum.size == normVec.size) {
                    for (i in normVec.indices) best.centroidSum[i] += normVec[i]
                    best.centroid = FaceVectorMath.normalize(best.centroidSum)
                }
            } else {
                val newClusterId = UUID.randomUUID().toString()
                val newPersonId = UUID.randomUUID().toString()
                val created = TempCluster(
                    id = newClusterId,
                    personId = newPersonId,
                    centroidSum = normVec.copyOf(),
                    centroid = normVec.copyOf(),
                    faces = mutableListOf(face)
                )
                addContextToCluster(created, face.mediaUri)
                tempClusters.add(created)

                if (best != null && bestDist <= maxDistance * 1.15f) {
                    pendingReviewCandidates += PendingReviewCandidate(face, best, bestDist)
                }
            }
        }

        // Keep prior IDs for unchanged unnamed groups, but don't recycle a locked identity.
        val usedPersonIds = mutableSetOf<String>()
        val usedClusterIds = mutableSetOf<String>()
        for (cluster in tempClusters) {
            if (cluster.personId !in lockedPersonIds) {
                val priorId = cluster.faces.mapNotNull { it.personId }.groupingBy { it }.eachCount().entries
                    .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
                    .firstOrNull { it.key !in lockedPersonIds && it.key !in usedPersonIds }?.key
                if (priorId != null) cluster.personId = priorId
            }
            if (!usedPersonIds.add(cluster.personId)) {
                cluster.personId = UUID.randomUUID().toString()
                usedPersonIds.add(cluster.personId)
            }
            val priorCluster = cluster.faces.mapNotNull { it.clusterId }.groupingBy { it }.eachCount().entries
                .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
                .firstOrNull { it.key !in usedClusterIds }?.key
            if (priorCluster != null) cluster.id = priorCluster
            if (!usedClusterIds.add(cluster.id)) {
                cluster.id = UUID.randomUUID().toString()
                usedClusterIds.add(cluster.id)
            }
        }

        // Resolve review suggestions AFTER ID-preservation so suggested_person_id always points
        // to a valid persisted person row, deduplicating by (faceId, personId).
        val assignedPersonByFaceId = HashMap<String, String>(engineFaces.size)
        for (c in tempClusters) {
            for (f in c.faces) assignedPersonByFaceId[f.faceId] = c.personId
        }
        val resolvedSuggestions = LinkedHashMap<String, Triple<FaceEntry, String, Float>>()
        for (cand in pendingReviewCandidates) {
            val targetPersonId = cand.targetCluster.personId
            if (targetPersonId in recognitionDisabledPeople || targetPersonId in petPeopleIds) continue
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
            val dim = engineFaces.first().embedding.size
            db.beginTransactionNonExclusive()
            try {
                db.delete("clusters", "engine_id=? AND model_version=?", arrayOf(engineId, modelVersion))

                val updatePersonStmt = db.compileStatement(
                    """UPDATE people SET
                           name=?, cover_face_id=?, cover_media_uri=?, cover_face_index=?, is_hidden=?,
                           is_pinned=?, is_me=?, is_pet=?, entity_type=?, pet_species=?, auto_detected_pet=?,
                           pet_confidence=?, show_less=?, allow_recognition=?, allow_memories=?, allow_search=?,
                           relationship=?, aliases=?, birthday=?, engine_id=?, created_at=?, updated_at=?
                       WHERE id=?""".trimIndent()
                )
                val insertPersonStmt = db.compileStatement(
                    """INSERT OR IGNORE INTO people (
                           id, name, cover_face_id, cover_media_uri, cover_face_index, is_hidden,
                           is_pinned, is_me, is_pet, entity_type, pet_species, auto_detected_pet,
                           pet_confidence, show_less, allow_recognition, allow_memories, allow_search,
                           relationship, aliases, birthday, engine_id, created_at, updated_at
                       ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""".trimIndent()
                )
                val insertClusterStmt = db.compileStatement(
                    """INSERT INTO clusters (
                           id, person_id, display_name, centroid, face_count, embedding_dim,
                           engine_id, model_version, representative_face_id, created_at, updated_at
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
                    for (c in tempClusters) {
                        val rec = preservedPeopleRecords[c.personId]
                        val existingName = rec?.name.orEmpty()
                        val existingCover = rec?.coverMediaUri ?: c.faces.firstOrNull()?.mediaUri

                        updatePersonStmt.clearBindings()
                        updatePersonStmt.bindString(1, existingName)
                        if (rec?.coverFaceId != null) updatePersonStmt.bindString(2, rec.coverFaceId) else updatePersonStmt.bindNull(2)
                        if (existingCover != null) updatePersonStmt.bindString(3, existingCover) else updatePersonStmt.bindNull(3)
                        if (rec?.coverFaceIndex != null) updatePersonStmt.bindLong(4, rec.coverFaceIndex.toLong()) else updatePersonStmt.bindNull(4)
                        updatePersonStmt.bindLong(5, if (rec?.isHidden == true) 1L else 0L)
                        updatePersonStmt.bindLong(6, if (rec?.isPinned == true) 1L else 0L)
                        updatePersonStmt.bindLong(7, if (rec?.isMe == true) 1L else 0L)
                        updatePersonStmt.bindLong(8, if (rec?.isPet == true) 1L else 0L)
                        updatePersonStmt.bindString(9, rec?.entityType ?: "human")
                        updatePersonStmt.bindString(10, rec?.petSpecies.orEmpty())
                        updatePersonStmt.bindLong(11, if (rec?.isAutoDetectedPet == true) 1L else 0L)
                        updatePersonStmt.bindDouble(12, (rec?.petConfidence ?: 0f).toDouble())
                        updatePersonStmt.bindLong(13, if (rec?.showLess == true) 1L else 0L)
                        updatePersonStmt.bindLong(14, if (rec?.allowRecognition != false) 1L else 0L)
                        updatePersonStmt.bindLong(15, if (rec?.allowMemories != false) 1L else 0L)
                        updatePersonStmt.bindLong(16, if (rec?.allowSearch != false) 1L else 0L)
                        updatePersonStmt.bindString(17, rec?.relationship.orEmpty())
                        updatePersonStmt.bindString(18, rec?.aliases.orEmpty())
                        updatePersonStmt.bindString(19, rec?.birthday.orEmpty())
                        updatePersonStmt.bindString(20, engineId)
                        updatePersonStmt.bindLong(21, rec?.createdAt ?: now)
                        updatePersonStmt.bindLong(22, now)
                        updatePersonStmt.bindString(23, c.personId)
                        if (updatePersonStmt.executeUpdateDelete() == 0) {
                            insertPersonStmt.clearBindings()
                            insertPersonStmt.bindString(1, c.personId)
                            insertPersonStmt.bindString(2, existingName)
                            if (rec?.coverFaceId != null) insertPersonStmt.bindString(3, rec.coverFaceId) else insertPersonStmt.bindNull(3)
                            if (existingCover != null) insertPersonStmt.bindString(4, existingCover) else insertPersonStmt.bindNull(4)
                            if (rec?.coverFaceIndex != null) insertPersonStmt.bindLong(5, rec.coverFaceIndex.toLong()) else insertPersonStmt.bindNull(5)
                            insertPersonStmt.bindLong(6, if (rec?.isHidden == true) 1L else 0L)
                            insertPersonStmt.bindLong(7, if (rec?.isPinned == true) 1L else 0L)
                            insertPersonStmt.bindLong(8, if (rec?.isMe == true) 1L else 0L)
                            insertPersonStmt.bindLong(9, if (rec?.isPet == true) 1L else 0L)
                            insertPersonStmt.bindString(10, rec?.entityType ?: "human")
                            insertPersonStmt.bindString(11, rec?.petSpecies.orEmpty())
                            insertPersonStmt.bindLong(12, if (rec?.isAutoDetectedPet == true) 1L else 0L)
                            insertPersonStmt.bindDouble(13, (rec?.petConfidence ?: 0f).toDouble())
                            insertPersonStmt.bindLong(14, if (rec?.showLess == true) 1L else 0L)
                            insertPersonStmt.bindLong(15, if (rec?.allowRecognition != false) 1L else 0L)
                            insertPersonStmt.bindLong(16, if (rec?.allowMemories != false) 1L else 0L)
                            insertPersonStmt.bindLong(17, if (rec?.allowSearch != false) 1L else 0L)
                            insertPersonStmt.bindString(18, rec?.relationship.orEmpty())
                            insertPersonStmt.bindString(19, rec?.aliases.orEmpty())
                            insertPersonStmt.bindString(20, rec?.birthday.orEmpty())
                            insertPersonStmt.bindString(21, engineId)
                            insertPersonStmt.bindLong(22, rec?.createdAt ?: now)
                            insertPersonStmt.bindLong(23, now)
                            insertPersonStmt.executeInsert()
                        }

                        insertClusterStmt.clearBindings()
                        insertClusterStmt.bindString(1, c.id)
                        insertClusterStmt.bindString(2, c.personId)
                        insertClusterStmt.bindString(3, existingName)
                        insertClusterStmt.bindBlob(4, FaceVectorMath.floatsToBytes(c.centroid))
                        insertClusterStmt.bindLong(5, c.faces.size.toLong())
                        insertClusterStmt.bindLong(6, dim.toLong())
                        insertClusterStmt.bindString(7, engineId)
                        insertClusterStmt.bindString(8, modelVersion)
                        val repFaceId = c.faces.firstOrNull()?.faceId
                        if (repFaceId != null) insertClusterStmt.bindString(9, repFaceId) else insertClusterStmt.bindNull(9)
                        insertClusterStmt.bindLong(10, now)
                        insertClusterStmt.bindLong(11, now)
                        insertClusterStmt.executeInsert()

                        for (f in c.faces) {
                            updateFaceStmt.clearBindings()
                            updateFaceStmt.bindString(1, c.id)
                            updateFaceStmt.bindString(2, c.personId)
                            updateFaceStmt.bindString(3, f.mediaUri)
                            updateFaceStmt.bindLong(4, f.faceIndex.toLong())
                            updateFaceStmt.bindString(5, engineId)
                            updateFaceStmt.executeUpdateDelete()
                        }
                    }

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
                store.cache.clearPeopleMemoryCache()
                FaceStoreEvents.notifyAllUpdated()
            }
        }
        tempClusters.size
    }

    @Synchronized
    fun reclusterAll(maxDistance: Float = 0.60f): Int = reclusterAllSafely(maxDistance)

    @Synchronized
    fun resetClustersOnly(engineId: String = BuffaloLFaceEngine.ENGINE_ID) = FaceProcessingCoordinator.withProcessing(
        operationId = "resetClustersOnly_${System.nanoTime()}",
        type = FaceProcessingOperation.FACE_DB_MUTATION,
        engineId = engineId,
        description = "Resetting face clusters"
    ) {
        val db = store.writableDatabase
        db.beginTransaction()
        try {
            db.delete("clusters", "engine_id=?", arrayOf(engineId))
            val faceReset = ContentValues().apply {
                putNull("cluster_id")
                putNull("person_id")
            }
            db.update("faces", faceReset, "engine_id=?", arrayOf(engineId))
            db.delete("people", "engine_id=?", arrayOf(engineId))
            db.delete("face_feedback", "engine_id=?", arrayOf(engineId))
            db.delete("review_suggestions", "engine_id=?", arrayOf(engineId))
            db.delete("grouping_state", "engine_id=?", arrayOf(engineId))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        store.cache.clearPeopleMemoryCache()
        FaceStoreEvents.notifyAllUpdated()
    }

    @Synchronized
    fun clearAllFaceData() {
        val db = store.writableDatabase
        db.beginTransaction()
        try {
            db.delete("faces", null, null)
            db.delete("clusters", null, null)
            db.delete("people", null, null)
            db.delete("face_feedback", null, null)
            db.delete("review_suggestions", null, null)
            db.delete("indexed_media", null, null)
            db.delete("face_metrics_v2", null, null)
            db.delete("grouping_state", null, null)
            db.delete("dismissed_face_boxes", null, null)
            db.delete("pet_detections", null, null)
            db.delete("video_face_tracks", null, null)
            db.delete("correction_history", null, null)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        runCatching { com.amresalehin.emregallery.data.FaceThumbnailFetcher.clearAll(store.appContext) }
        store.cache.clearPeopleMemoryCache()
        FaceStoreEvents.notifyAllUpdated()
    }

    /**
     * Proactively finds pairs of distinct visible people whose centroids are very close,
     * excluding pairs previously dismissed via [dismissMergeSuggestion].
     */
    fun findDuplicatePersonSuggestions(
        engineId: String = BuffaloLFaceEngine.ENGINE_ID,
        maxCosineDistance: Float = 0.36f,
        limit: Int = 10
    ): List<DuplicatePersonSuggestion> {
        if (limit <= 0) return emptyList()
        val cacheKey = "$engineId|$maxCosineDistance|$limit"
        val currentVersion = FaceStoreEvents.currentVersion()
        store.cache.duplicateSuggestionsCache[cacheKey]?.takeIf { it.version == currentVersion }?.let {
            return it.suggestions
        }
        val versionBefore = FaceStoreEvents.currentVersion()

        val db = store.readableDatabase
        val rejectedPairs = HashSet<String>()
        db.rawQuery(
            "SELECT source_id, target_id FROM face_feedback WHERE engine_id=? AND feedback_type='REJECT_MERGE_SUGGESTION'",
            arrayOf(engineId)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val a = cursor.getString(0) ?: continue
                val b = cursor.getString(1) ?: continue
                rejectedPairs += store.dbHelpers.canonicalPairKey(a, b)
            }
        }

        data class CentroidItem(
            val personIdx: Int,
            val vector: FloatArray
        )

        val personIds = ArrayList<String>()
        val personIndexById = HashMap<String, Int>()
        val itemsByDim = HashMap<Int, ArrayList<CentroidItem>>()

        db.rawQuery(
            """SELECT p.id, c.centroid
               FROM people p
               INNER JOIN clusters c ON c.person_id = p.id
               WHERE p.engine_id = ?
                 AND c.engine_id = ?
                 AND COALESCE(p.is_hidden, 0) = 0
                 AND COALESCE(p.allow_recognition, 1) = 1
                 AND COALESCE(p.entity_type, 'human') != 'pet'
                 AND c.centroid IS NOT NULL""".trimIndent(),
            arrayOf(engineId, engineId)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val pId = cursor.getString(0) ?: continue
                val blob = cursor.getBlob(1) ?: continue
                val vec = FaceVectorMath.normalize(FaceVectorMath.bytesToFloats(blob))
                if (vec.isEmpty()) continue
                val pIdx = personIndexById.getOrPut(pId) {
                    val idx = personIds.size
                    personIds.add(pId)
                    idx
                }
                itemsByDim.getOrPut(vec.size) { ArrayList() }.add(CentroidItem(pIdx, vec))
            }
        }

        if (personIds.size < 2) {
            if (FaceStoreEvents.currentVersion() == versionBefore) {
                store.cache.duplicateSuggestionsCache[cacheKey] = FaceStoreCache.CachedDuplicateSuggestionsEntry(emptyList(), versionBefore)
            }
            return emptyList()
        }

        // Pre-map rejected string pair keys to packed Long person-index pairs for O(1) allocation-free checks.
        val rejectedIndexPairs = HashSet<Long>(rejectedPairs.size)
        for (pair in rejectedPairs) {
            val sep = pair.indexOf('|')
            if (sep <= 0) continue
            val idxA = personIndexById[pair.substring(0, sep)] ?: continue
            val idxB = personIndexById[pair.substring(sep + 1)] ?: continue
            val lo = minOf(idxA, idxB).toLong()
            val hi = maxOf(idxA, idxB).toLong()
            rejectedIndexPairs.add((lo shl 32) or (hi and 0xffffffffL))
        }

        // Exact metric-space pivot pruning: for unit vectors u, v, ||u - v||_2 = sqrt(2 * cosineDistance(u, v)).
        // By the triangle inequality, |d(u, q) - d(v, q)| <= ||u - v||_2 <= r must hold for every pivot q,
        // guaranteeing zero false negatives while pruning the vast majority of distant pairs in O(M log M).
        val chordThreshold = sqrt((2f * maxCosineDistance.coerceIn(0f, 2f)).toDouble()).toFloat() + 1e-4f
        val bestDistByPair = HashMap<Long, Float>()

        for ((_, items) in itemsByDim) {
            val m = items.size
            if (m < 2) continue

            if (m <= 32) {
                for (i in 0 until m) {
                    val a = items[i]
                    for (j in i + 1 until m) {
                        val b = items[j]
                        if (a.personIdx == b.personIdx) continue
                        val lo = minOf(a.personIdx, b.personIdx).toLong()
                        val hi = maxOf(a.personIdx, b.personIdx).toLong()
                        val pairKey = (lo shl 32) or (hi and 0xffffffffL)
                        if (pairKey in rejectedIndexPairs) continue
                        val d = FaceVectorMath.cosineDistance(a.vector, b.vector)
                        if (d <= maxCosineDistance) {
                            val prev = bestDistByPair[pairKey]
                            if (prev == null || d < prev) bestDistByPair[pairKey] = d
                        }
                    }
                }
                continue
            }

            // Select up to 8 well-spread pivots via deterministic farthest-first traversal in O(M * K * D).
            val kPivots = minOf(8, m)
            val pivotDists = Array(kPivots) { FloatArray(m) }
            val minDistToChosen = FloatArray(m) { Float.POSITIVE_INFINITY }
            var nextPivotIdx = 0
            for (k in 0 until kPivots) {
                val pivotVec = items[nextPivotIdx].vector
                var farthestIdx = 0
                var farthestDist = -1f
                val distRow = pivotDists[k]
                for (i in 0 until m) {
                    val cd = FaceVectorMath.cosineDistance(items[i].vector, pivotVec)
                    val ed = sqrt((2f * cd).toDouble()).toFloat()
                    distRow[i] = ed
                    if (ed < minDistToChosen[i]) minDistToChosen[i] = ed
                    if (minDistToChosen[i] > farthestDist) {
                        farthestDist = minDistToChosen[i]
                        farthestIdx = i
                    }
                }
                nextPivotIdx = farthestIdx
            }

            // Sort indices by distance to primary pivot 0 so the inner loop terminates early as soon as
            // p0[j] - p0[i] > chordThreshold.
            val order = Array(m) { it }
            order.sortWith(compareBy { pivotDists[0][it] })
            val p0 = pivotDists[0]

            for (posI in 0 until m) {
                val idxI = order[posI]
                val itemI = items[idxI]
                val d0I = p0[idxI]
                for (posJ in posI + 1 until m) {
                    val idxJ = order[posJ]
                    if (p0[idxJ] - d0I > chordThreshold) break
                    val itemJ = items[idxJ]
                    if (itemI.personIdx == itemJ.personIdx) continue

                    var pruned = false
                    for (k in 1 until kPivots) {
                        if (abs(pivotDists[k][idxJ] - pivotDists[k][idxI]) > chordThreshold) {
                            pruned = true
                            break
                        }
                    }
                    if (pruned) continue

                    val lo = minOf(itemI.personIdx, itemJ.personIdx).toLong()
                    val hi = maxOf(itemI.personIdx, itemJ.personIdx).toLong()
                    val pairKey = (lo shl 32) or (hi and 0xffffffffL)
                    if (pairKey in rejectedIndexPairs) continue

                    val d = FaceVectorMath.cosineDistance(itemI.vector, itemJ.vector)
                    if (d <= maxCosineDistance) {
                        val prev = bestDistByPair[pairKey]
                        if (prev == null || d < prev) bestDistByPair[pairKey] = d
                    }
                }
            }
        }

        val result = bestDistByPair.entries
            .sortedBy { it.value }
            .take(limit)
            .map { (pairKey, bestDist) ->
                val idxA = (pairKey ushr 32).toInt()
                val idxB = (pairKey and 0xffffffffL).toInt()
                val simPct = ((1f - bestDist).coerceIn(0f, 1f) * 100f).toInt()
                DuplicatePersonSuggestion(
                    personAId = personIds[idxA],
                    personBId = personIds[idxB],
                    distance = bestDist,
                    similarityPercent = simPct
                )
            }
        if (FaceStoreEvents.currentVersion() == versionBefore) {
            store.cache.duplicateSuggestionsCache[cacheKey] = FaceStoreCache.CachedDuplicateSuggestionsEntry(result, versionBefore)
        }
        return result
    }

    @Synchronized
    fun dismissMergeSuggestion(
        personAId: String,
        personBId: String,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ) {
        val (a, b) = if (personAId <= personBId) personAId to personBId else personBId to personAId
        store.dbHelpers.recordFeedback(
            db = store.writableDatabase,
            type = "REJECT_MERGE_SUGGESTION",
            sourceId = a,
            targetId = b,
            engineId = engineId
        )
        store.cache.clearPeopleMemoryCache()
        FaceStoreEvents.notifyAllUpdated()
    }

}
