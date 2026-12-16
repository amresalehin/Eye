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

internal class FaceMaintenanceAndComparisonStore(private val store: FaceClusterStore) {

    fun findCommonIndexedMediaUri(
        engineA: String = BuffaloLFaceEngine.ENGINE_ID,
        engineB: String = EnteFaceConstants.ENGINE_ID
    ): String? {
        val sql = """
            SELECT m1.media_uri 
            FROM indexed_media m1 
            INNER JOIN indexed_media m2 ON m1.media_uri = m2.media_uri 
            WHERE m1.engine_id = ? AND m2.engine_id = ? AND m1.status='done' AND m2.status='done'
            LIMIT 1
        """
        return store.readableDatabase.rawQuery(sql, arrayOf(engineA, engineB)).use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }

    @Synchronized
    fun pruneStaleFacesForMedia(mediaUri: String, engineId: String, currentFaceCount: Int) {
        val db = store.writableDatabase
        var deleted = 0
        db.beginTransaction()
        try {
            val whereClause = "media_uri=? AND engine_id=? AND face_index >= ?"
            val args = arrayOf(mediaUri, engineId, currentFaceCount.toString())
            val affectedClusters = store.dbHelpers.collectAffectedClustersForQuery(db, "$whereClause AND cluster_id IS NOT NULL", args)
            val removedFaceIds = mutableListOf<String>()
            db.rawQuery("SELECT face_id FROM faces WHERE $whereClause AND face_id IS NOT NULL", args).use { c ->
                while (c.moveToNext()) c.getString(0)?.let { removedFaceIds += it }
            }
            deleted = db.delete("faces", whereClause, args)
            if (deleted > 0) {
                db.delete("face_metrics_v2", whereClause, args)
                db.delete("review_suggestions", whereClause, args)
                store.dbHelpers.reconcileAfterFaceDeletion(db, affectedClusters, setOf(engineId), removedFaceIds)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        if (deleted > 0) {
            store.cache.clearPeopleMemoryCache()
            FaceStoreEvents.notifyMediaUpdated(mediaUri)
        }
    }

    @Synchronized
    fun pruneStaleFacesForMedia(mediaUri: String, engineId: String, keptIndices: Collection<Int>) {
        val db = store.writableDatabase
        var deleted = 0
        db.beginTransaction()
        try {
            val (whereClause, args) = if (keptIndices.isEmpty()) {
                "media_uri=? AND engine_id=?" to arrayOf(mediaUri, engineId)
            } else {
                val placeholders = keptIndices.joinToString(",") { "?" }
                val a = arrayOf(mediaUri, engineId) + keptIndices.map { it.toString() }.toTypedArray()
                "media_uri=? AND engine_id=? AND face_index NOT IN ($placeholders)" to a
            }
            val affectedClusters = store.dbHelpers.collectAffectedClustersForQuery(db, "$whereClause AND cluster_id IS NOT NULL", args)
            val removedFaceIds = mutableListOf<String>()
            db.rawQuery("SELECT face_id FROM faces WHERE $whereClause AND face_id IS NOT NULL", args).use { c ->
                while (c.moveToNext()) c.getString(0)?.let { removedFaceIds += it }
            }
            deleted = db.delete("faces", whereClause, args)
            if (deleted > 0) {
                db.delete("face_metrics_v2", whereClause, args)
                db.delete("review_suggestions", whereClause, args)
                store.dbHelpers.reconcileAfterFaceDeletion(db, affectedClusters, setOf(engineId), removedFaceIds)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        if (deleted > 0) {
            store.cache.clearPeopleMemoryCache()
            FaceStoreEvents.notifyMediaUpdated(mediaUri)
        }
    }

    @Synchronized
    fun deleteMediaCompletely(mediaUris: Collection<String>) {
        val uniqueUris = mediaUris.distinct()
        if (uniqueUris.isEmpty()) return
        val db = store.writableDatabase
        val clearCover = ContentValues().apply {
            putNull("cover_media_uri")
            putNull("cover_face_id")
            putNull("cover_face_index")
            put("updated_at", System.currentTimeMillis())
        }
        db.beginTransaction()
        try {
            val affectedClusters = LinkedHashSet<AffectedClusterKey>()
            val affectedEngines = LinkedHashSet<String>()
            for (batch in uniqueUris.chunked(500)) {
                val placeholders = batch.joinToString(",") { "?" }
                val batchArgs = batch.toTypedArray()
                db.rawQuery(
                    "SELECT DISTINCT cluster_id, engine_id, model_version FROM faces WHERE media_uri IN ($placeholders)",
                    batchArgs
                ).use { cursor ->
                    while (cursor.moveToNext()) {
                        val cId = if (cursor.isNull(0)) null else cursor.getString(0)
                        val engId = if (cursor.isNull(1)) null else cursor.getString(1)
                        val mv = if (cursor.isNull(2)) null else cursor.getString(2)
                        if (!engId.isNullOrBlank()) affectedEngines += engId
                        if (!cId.isNullOrBlank() && !engId.isNullOrBlank() && !mv.isNullOrBlank()) {
                            affectedClusters += AffectedClusterKey(cId, engId, mv)
                        }
                    }
                }
                db.delete("faces", "media_uri IN ($placeholders)", batchArgs)
                db.delete("indexed_media", "media_uri IN ($placeholders)", batchArgs)
                db.delete("review_suggestions", "media_uri IN ($placeholders)", batchArgs)
                db.delete("face_metrics_v2", "media_uri IN ($placeholders)", batchArgs)
                db.delete("pet_detections", "media_uri IN ($placeholders)", batchArgs)
                db.delete("video_face_tracks", "media_uri IN ($placeholders)", batchArgs)
                db.delete("dismissed_face_boxes", "media_uri IN ($placeholders)", batchArgs)
                db.update("people", clearCover, "cover_media_uri IN ($placeholders)", batchArgs)
            }
            store.dbHelpers.reconcileAfterFaceDeletion(db, affectedClusters, affectedEngines)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        for (uri in uniqueUris) {
            runCatching { com.amresalehin.emregallery.data.FaceThumbnailFetcher.invalidate(uri, store.appContext) }
        }
        store.cache.clearPeopleMemoryCache()
        FaceStoreEvents.notifyAllUpdated()
    }

    fun compareEnginesOnMedia(
        mediaUri: String,
        engineA: String = BuffaloLFaceEngine.ENGINE_ID,
        engineB: String = EnteFaceConstants.ENGINE_ID,
        iouThreshold: Float = 0.40f,
        context: Context? = null
    ): EngineComparisonResult {
        fun loadFaces(eng: String): List<EngineComparisonFace> {
            val list = mutableListOf<EngineComparisonFace>()
            store.readableDatabase.rawQuery(
                """SELECT face_index, box_left, box_top, box_right, box_bottom, detection_confidence, quality_score
                   FROM faces WHERE media_uri=? AND engine_id=? ORDER BY face_index""",
                arrayOf(mediaUri, eng)
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    list.add(
                        EngineComparisonFace(
                            faceIndex = cursor.getInt(0),
                            bounds = RectF(cursor.getFloat(1), cursor.getFloat(2), cursor.getFloat(3), cursor.getFloat(4)),
                            confidence = cursor.getFloat(5),
                            quality = cursor.getFloat(6)
                        )
                    )
                }
            }
            return list
        }

        var facesA = loadFaces(engineA)
        var facesB = loadFaces(engineB)

        // If stored detections are missing for one or both engines, and context is available, run on-demand inference
        if ((facesA.isEmpty() || facesB.isEmpty()) && context != null && mediaUri.isNotBlank()) {
            val factoryA = FaceEngineRegistry.getFactory(engineA)
            val factoryB = FaceEngineRegistry.getFactory(engineB)
            if (factoryA?.isInstalled(context) == true && factoryB?.isInstalled(context) == true) {
                runCatching {
                    val uri = Uri.parse(mediaUri)
                    if (facesA.isEmpty()) {
                        factoryA.create(context, FaceRecognitionSettings.detectionConfidence(context, engineA)).use { eng ->
                            facesA = eng.embed(uri).map {
                                EngineComparisonFace(it.faceIndex, it.bounds, it.score, it.quality)
                            }
                        }
                    }
                    if (facesB.isEmpty()) {
                        factoryB.create(context, FaceRecognitionSettings.detectionConfidence(context, engineB)).use { eng ->
                            facesB = eng.embed(uri).map {
                                EngineComparisonFace(it.faceIndex, it.bounds, it.score, it.quality)
                            }
                        }
                    }
                }
            }
        }

        // Calculate overlap count using IoU >= iouThreshold
        var matches = 0
        val matchedB = mutableSetOf<Int>()
        for (a in facesA) {
            for (b in facesB) {
                if (b.faceIndex in matchedB) continue
                if (store.dbHelpers.calculateIoU(a.bounds, b.bounds) >= iouThreshold) {
                    matches++
                    matchedB.add(b.faceIndex)
                    break
                }
            }
        }

        return EngineComparisonResult(
            mediaUri = mediaUri,
            engineA = engineA,
            facesA = facesA,
            engineB = engineB,
            facesB = facesB,
            matchingFaceCount = matches
        )
    }

    fun getPendingSuggestions(engineId: String = BuffaloLFaceEngine.ENGINE_ID): List<ReviewSuggestion> {
        val result = mutableListOf<ReviewSuggestion>()
        store.readableDatabase.rawQuery(
            """SELECT s.id, s.face_id, s.media_uri, s.face_index, s.suggested_person_id,
                      COALESCE(p.name, 'Person'), s.distance, s.engine_id,
                      COALESCE(f.cluster_id, ''), f.embedding,
                      COALESCE(f.detection_confidence, 1.0), COALESCE(f.quality_score, 1.0),
                      COALESCE(f.box_left, 0.0), COALESCE(f.box_top, 0.0),
                      COALESCE(f.box_right, 0.0), COALESCE(f.box_bottom, 0.0)
               FROM review_suggestions s
               JOIN people p ON s.suggested_person_id = p.id AND p.engine_id = s.engine_id
               JOIN faces f ON f.media_uri = s.media_uri AND f.face_index = s.face_index AND f.engine_id = s.engine_id
               WHERE s.status = 'pending'
                 AND s.engine_id = ?
                 AND COALESCE(p.is_hidden, 0) = 0
                 AND COALESCE(p.allow_recognition, 1) = 1
                 AND COALESCE(f.person_id, '') != s.suggested_person_id
               ORDER BY s.distance ASC, s.media_uri ASC, s.face_index ASC""".trimIndent(),
            arrayOf(engineId)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                result += ReviewSuggestion(
                    id = cursor.getString(0),
                    faceId = cursor.getString(1),
                    mediaUri = cursor.getString(2),
                    faceIndex = cursor.getInt(3),
                    suggestedPersonId = cursor.getString(4),
                    suggestedPersonName = cursor.getString(5),
                    distance = cursor.getFloat(6),
                    engineId = cursor.getString(7),
                    clusterId = cursor.getString(8).orEmpty(),
                    embedding = if (cursor.isNull(9)) FloatArray(0) else FaceClusterStore.bytesToFloats(cursor.getBlob(9)),
                    confidence = cursor.getFloat(10).coerceIn(0f, 1f),
                    quality = cursor.getFloat(11).coerceIn(0f, 1f),
                    boxLeft = cursor.getFloat(12),
                    boxTop = cursor.getFloat(13),
                    boxRight = cursor.getFloat(14),
                    boxBottom = cursor.getFloat(15)
                )
            }
        }
        return result
    }

    @Synchronized
    fun acceptSuggestion(suggestionId: String): Boolean =
        acceptSuggestions(listOf(suggestionId)) > 0

    /**
     * Accepts one or more review suggestions inside a single SQLite transaction using O(dim)
     * incremental centroid updates and a single coalesced UI notification.
     */
    @Synchronized
    fun acceptSuggestions(suggestionIds: Collection<String>): Int {
        val uniqueIds = suggestionIds.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (uniqueIds.isEmpty()) return 0

        val db = store.writableDatabase
        var acceptedCount = 0
        db.beginTransaction()
        try {
            val now = System.currentTimeMillis()
            val affectedEngines = LinkedHashSet<String>()
            val targetClusterCache = HashMap<Pair<String, String>, Pair<String, String>>()
            val targetAddedEmbeddings = LinkedHashMap<AffectedClusterKey, MutableList<FloatArray>>()
            val targetNeedsRecompute = LinkedHashSet<AffectedClusterKey>()
            val oldRemovedEmbeddings = LinkedHashMap<AffectedClusterKey, MutableList<FloatArray>>()
            val oldNeedsRecompute = LinkedHashSet<AffectedClusterKey>()

            for (suggestionId in uniqueIds) {
                var faceId: String? = null
                var mediaUri: String? = null
                var faceIndex = 0
                var suggestedPersonId: String? = null
                var engineId = BuffaloLFaceEngine.ENGINE_ID

                db.rawQuery(
                    "SELECT face_id, media_uri, face_index, suggested_person_id, engine_id FROM review_suggestions WHERE id=?",
                    arrayOf(suggestionId)
                ).use { cursor ->
                    if (cursor.moveToFirst()) {
                        faceId = cursor.getString(0)
                        mediaUri = if (cursor.isNull(1)) null else cursor.getString(1)
                        faceIndex = cursor.getInt(2)
                        suggestedPersonId = cursor.getString(3)
                        engineId = cursor.getString(4)
                    }
                }

                val fId = faceId
                val pId = suggestedPersonId
                if (fId == null || pId == null) continue

                val uri = mediaUri?.takeIf { it.isNotBlank() } ?: run {
                    val parts = fId.split("#")
                    if (parts.size >= 3) parts[1] else parts[0]
                }
                val index = if (!mediaUri.isNullOrBlank()) faceIndex else run {
                    val parts = fId.split("#")
                    if (parts.size >= 3) parts[2].toIntOrNull() ?: 0 else parts.getOrNull(1)?.toIntOrNull() ?: 0
                }

                var oldClusterId: String? = null
                var embBlob: ByteArray? = null
                var modelVersion = BuffaloLFaceEngine.MODEL_VERSION
                var dim = BuffaloLFaceEngine.EMBEDDING_DIMENSION
                db.rawQuery(
                    "SELECT cluster_id, embedding, model_version, embedding_dim FROM faces WHERE media_uri=? AND face_index=? AND engine_id=?",
                    arrayOf(uri, index.toString(), engineId)
                ).use { c ->
                    if (!c.moveToFirst()) continue
                    oldClusterId = if (c.isNull(0)) null else c.getString(0)
                    embBlob = c.getBlob(1)
                    modelVersion = c.getString(2).orEmpty().ifBlank { BuffaloLFaceEngine.MODEL_VERSION }
                    dim = c.getInt(3).takeIf { it > 0 } ?: BuffaloLFaceEngine.EMBEDDING_DIMENSION
                }

                val cacheKey = pId to engineId
                val cachedTarget = targetClusterCache[cacheKey]
                var targetClusterId: String? = cachedTarget?.first
                var targetModelVersion = cachedTarget?.second ?: modelVersion
                if (targetClusterId == null) {
                    db.rawQuery(
                        "SELECT id, model_version FROM clusters WHERE person_id=? AND engine_id=? ORDER BY face_count DESC LIMIT 1",
                        arrayOf(pId, engineId)
                    ).use { c ->
                        if (c.moveToFirst()) {
                            targetClusterId = c.getString(0)
                            targetModelVersion = c.getString(1).orEmpty().ifBlank { modelVersion }
                        }
                    }
                }
                if (targetClusterId == null) {
                    val createdId = UUID.randomUUID().toString()
                    val clusterVals = ContentValues().apply {
                        put("id", createdId)
                        put("person_id", pId)
                        put("display_name", store.dbHelpers.getPersonName(db, pId))
                        put("centroid", embBlob ?: ByteArray(0))
                        put("embedding_dim", dim)
                        put("engine_id", engineId)
                        put("model_version", modelVersion)
                        put("face_count", 0)
                        put("created_at", now)
                        put("updated_at", now)
                    }
                    db.insertOrThrow("clusters", null, clusterVals)
                    targetClusterId = createdId
                    targetModelVersion = modelVersion
                }
                val resolvedTargetClusterId = targetClusterId!!
                targetClusterCache[cacheKey] = resolvedTargetClusterId to targetModelVersion

                val vals = ContentValues().apply {
                    put("person_id", pId)
                    put("cluster_id", resolvedTargetClusterId)
                }
                db.update("faces", vals, "media_uri=? AND face_index=? AND engine_id=?", arrayOf(uri, index.toString(), engineId))
                store.dbHelpers.syncVideoFaceTrack(db, engineId, uri, index, pId, resolvedTargetClusterId)
                store.dbHelpers.recordFeedback(db, "ASSIGN_FACE_TO_PERSON", fId, pId, engineId = engineId)

                val acceptedVal = ContentValues().apply { put("status", "accepted") }
                db.update("review_suggestions", acceptedVal, "id=?", arrayOf(suggestionId))
                val rejectedVal = ContentValues().apply { put("status", "rejected") }
                db.update(
                    "review_suggestions",
                    rejectedVal,
                    "media_uri=? AND face_index=? AND engine_id=? AND id!=? AND status='pending'",
                    arrayOf(uri, index.toString(), engineId, suggestionId)
                )

                val emb = embBlob?.let { FaceVectorMath.bytesToFloats(it) }?.takeIf { it.isNotEmpty() }
                val targetKey = AffectedClusterKey(resolvedTargetClusterId, engineId, targetModelVersion)
                if (emb != null) {
                    targetAddedEmbeddings.getOrPut(targetKey) { mutableListOf() }.add(emb)
                } else {
                    targetNeedsRecompute += targetKey
                }

                val prevCluster = oldClusterId
                if (!prevCluster.isNullOrBlank() && prevCluster != resolvedTargetClusterId) {
                    val prevKey = AffectedClusterKey(prevCluster, engineId, modelVersion)
                    if (emb != null) {
                        oldRemovedEmbeddings.getOrPut(prevKey) { mutableListOf() }.add(emb)
                    } else {
                        oldNeedsRecompute += prevKey
                    }
                }
                affectedEngines += engineId
                acceptedCount++
            }

            if (acceptedCount > 0) {
                for (key in targetNeedsRecompute) {
                    store.dbHelpers.recomputeCentroid(db, key.clusterId, key.engineId, key.modelVersion)
                }
                for ((key, embeddings) in targetAddedEmbeddings) {
                    if (key in targetNeedsRecompute) continue
                    for (emb in embeddings) {
                        store.dbHelpers.updateCentroidIncremental(db, key.clusterId, emb, key.engineId, key.modelVersion)
                    }
                }
                for (key in oldNeedsRecompute) {
                    store.dbHelpers.recomputeCentroid(db, key.clusterId, key.engineId, key.modelVersion)
                }
                for ((key, embeddings) in oldRemovedEmbeddings) {
                    if (key in oldNeedsRecompute) continue
                    for (emb in embeddings) {
                        store.dbHelpers.removeFromCentroidIncremental(db, key.clusterId, emb, key.engineId, key.modelVersion)
                    }
                }
                for (engId in affectedEngines) {
                    store.pruneEmptyAutoPeople(db, engId)
                }
            }

            db.setTransactionSuccessful()
            return acceptedCount
        } finally {
            db.endTransaction()
            if (acceptedCount > 0) {
                store.cache.clearPeopleMemoryCache()
                FaceStoreEvents.scheduleNotifyAllUpdated()
            }
        }
    }

    @Synchronized
    fun rejectSuggestion(suggestionId: String): Boolean =
        rejectSuggestions(listOf(suggestionId)) > 0

    /**
     * Rejects one or more review suggestions inside a single SQLite transaction with a single
     * coalesced UI notification.
     */
    @Synchronized
    fun rejectSuggestions(suggestionIds: Collection<String>): Int {
        val uniqueIds = suggestionIds.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (uniqueIds.isEmpty()) return 0

        val db = store.writableDatabase
        var rejectedCount = 0
        db.beginTransaction()
        try {
            val statusVal = ContentValues().apply { put("status", "rejected") }
            for (suggestionId in uniqueIds) {
                var faceId: String? = null
                var suggestedPersonId: String? = null
                var engineId = BuffaloLFaceEngine.ENGINE_ID

                db.rawQuery(
                    "SELECT face_id, suggested_person_id, engine_id FROM review_suggestions WHERE id=?",
                    arrayOf(suggestionId)
                ).use { cursor ->
                    if (cursor.moveToFirst()) {
                        faceId = cursor.getString(0)
                        suggestedPersonId = cursor.getString(1)
                        engineId = cursor.getString(2)
                    }
                }

                val fId = faceId
                val pId = suggestedPersonId
                if (fId != null && pId != null) {
                    store.dbHelpers.recordFeedback(db, "REJECTED_MATCH", fId, pId, engineId = engineId)
                }

                val updated = db.update("review_suggestions", statusVal, "id=?", arrayOf(suggestionId))
                if (updated > 0 || fId != null) {
                    rejectedCount++
                }
            }

            db.setTransactionSuccessful()
            return rejectedCount
        } finally {
            db.endTransaction()
            if (rejectedCount > 0) {
                store.cache.clearPeopleMemoryCache()
                FaceStoreEvents.scheduleNotifyAllUpdated()
            }
        }
    }


    /**
     * Remember that a named identity was rejected for each face in an unknown-face group.
     * The source ID format intentionally matches FaceIngestionStore so later recognition
     * passes also exclude the rejected person for these observations.
     */
    @Synchronized
    fun rejectUnknownFaceIdentityMatch(
        faces: Collection<Pair<String, Int>>,
        personId: String,
        engineId: String
    ): Int {
        if (personId.isBlank() || engineId.isBlank()) return 0
        val uniqueFaces = faces.distinct()
        if (uniqueFaces.isEmpty()) return 0

        val db = store.writableDatabase
        var recorded = 0
        db.beginTransaction()
        try {
            for ((mediaUri, faceIndex) in uniqueFaces) {
                val sourceId = "$engineId#$mediaUri#$faceIndex"
                store.dbHelpers.recordFeedback(
                    db = db,
                    type = "REJECTED_MATCH",
                    sourceId = sourceId,
                    targetId = personId,
                    engineId = engineId
                )
                recorded++
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return recorded
    }

    /**
     * Load persisted rejected identity pairs for the supplied observations.
     * Queries are chunked to remain below SQLite's bind-parameter limit on large libraries.
     */
    fun getRejectedUnknownFaceIdentityMatches(
        faces: Collection<Pair<String, Int>>,
        engineId: String
    ): Map<Pair<String, Int>, Set<String>> {
        if (engineId.isBlank() || faces.isEmpty()) return emptyMap()

        val requestedFaces = faces as? Set<Pair<String, Int>> ?: faces.toHashSet()
        val prefix = "${engineId}#"
        val result = LinkedHashMap<Pair<String, Int>, MutableSet<String>>()
        val db = store.readableDatabase
        // Single-pass scan over REJECTED_MATCH rows (typically tiny) avoids chunking thousands of
        // unknown face keys into repeated SQL IN (...) clauses when opening the Unknown tab.
        db.rawQuery(
            """SELECT source_id, target_id FROM face_feedback
               WHERE engine_id=? AND feedback_type='REJECTED_MATCH'""".trimIndent(),
            arrayOf(engineId)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val sourceId = cursor.getString(0) ?: continue
                if (!sourceId.startsWith(prefix)) continue
                val sep = sourceId.lastIndexOf('#')
                if (sep <= prefix.length) continue
                val mediaUri = sourceId.substring(prefix.length, sep)
                val faceIndex = sourceId.substring(sep + 1).toIntOrNull() ?: continue
                val face = mediaUri to faceIndex
                if (face !in requestedFaces) continue
                val targetId = cursor.getString(1) ?: continue
                result.getOrPut(face) { linkedSetOf() }.add(targetId)
            }
        }
        return result.mapValues { it.value.toSet() }
    }
}
