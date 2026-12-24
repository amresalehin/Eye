package com.amresalehin.emregallery.face

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.graphics.RectF
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.sqrt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

internal data class AffectedClusterKey(
    val clusterId: String,
    val engineId: String,
    val modelVersion: String
)

internal class FaceStoreDbHelpers(private val store: FaceClusterStore) {

    /** Remove only empty unnamed people without a cluster, face, or manual-feedback reference. */
    internal fun pruneEmptyAutoPeople(db: SQLiteDatabase, engineId: String): Int =
        db.delete("people",
            """engine_id=? AND COALESCE(TRIM(name), '')='' AND is_hidden=0
               AND NOT EXISTS (SELECT 1 FROM faces f WHERE f.engine_id=people.engine_id AND f.person_id=people.id)
               AND NOT EXISTS (SELECT 1 FROM clusters c WHERE c.engine_id=people.engine_id AND c.person_id=people.id)
               AND NOT EXISTS (SELECT 1 FROM pet_detections pd WHERE pd.engine_id=people.engine_id AND pd.person_id=people.id)
               AND NOT EXISTS (SELECT 1 FROM face_feedback fb WHERE fb.engine_id=people.engine_id
                   AND (fb.source_id=people.id OR fb.target_id=people.id))""".trimIndent(),
            arrayOf(engineId))

    private val backgroundMaintenanceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    internal fun shutdown() {
        backgroundMaintenanceScope.cancel()
        coverBackfillInFlight.clear()
    }

    private val coverBackfillInFlight = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /**
     * Cheap read-only check for missing person covers; if any exist and indexing is not holding
     * the write lock, schedules `ensurePersonCovers` asynchronously so UI reads never stall on
     * SQLite's 15-second write busy_timeout.
     */
    internal fun scheduleMissingCoversBackfillIfNeeded(engineId: String) {
        val versionBefore = FaceStoreEvents.currentVersion()
        if (store.cache.coversEnsuredVersionByEngine[engineId] == versionBefore) return
        if (FaceProcessingCoordinator.isProcessingActive.value) return
        val hasMissing = runCatching {
            store.readableDatabase.rawQuery(
                """SELECT 1 FROM people p
                   WHERE p.engine_id = ?
                     AND p.cover_face_id IS NULL
                     AND EXISTS (
                         SELECT 1 FROM faces f
                         WHERE f.person_id = p.id
                           AND f.engine_id = p.engine_id
                           AND f.face_id IS NOT NULL
                           AND f.face_id != ''
                     )
                   LIMIT 1""".trimIndent(),
                arrayOf(engineId)
            ).use { it.moveToFirst() }
        }.getOrDefault(false)
        if (!hasMissing) {
            store.cache.coversEnsuredVersionByEngine[engineId] = versionBefore
            return
        }
        if (!coverBackfillInFlight.add(engineId)) return
        backgroundMaintenanceScope.launch {
            try {
                if (!FaceProcessingCoordinator.isProcessingActive.value) {
                    val updated = ensurePersonCovers(engineId)
                    if (updated > 0) {
                        store.cache.clearPeopleMemoryCache()
                        FaceStoreEvents.notifyPeopleUpdated()
                    }
                    store.cache.coversEnsuredVersionByEngine[engineId] = FaceStoreEvents.currentVersion()
                }
            } catch (_: Throwable) {
                // Non-fatal: will retry on next idle load
            } finally {
                coverBackfillInFlight.remove(engineId)
            }
        }
    }

    /**
     * Keep a single representative face for each person. Explicit cover selection sets
     * cover_face_id directly; otherwise choose the highest-quality observation deterministically.
     * Returns the number of person rows whose `cover_face_id` was updated.
     */
    fun ensurePersonCovers(engineId: String): Int = synchronized(store.dbWriteLock) {
        val versionBefore = FaceStoreEvents.currentVersion()
        if (store.cache.coversEnsuredVersionByEngine[engineId] == versionBefore) return@synchronized 0
        val db = store.writableDatabase
        db.execSQL(
            """UPDATE people
               SET cover_face_id = (
                   SELECT best_face.face_id
                   FROM faces best_face
                   WHERE best_face.person_id = people.id
                     AND best_face.engine_id = people.engine_id
                     AND best_face.face_id IS NOT NULL
                     AND best_face.face_id != ''
                   ORDER BY best_face.quality_score DESC,
                            best_face.detection_confidence DESC,
                            ((best_face.box_right - best_face.box_left) *
                             (best_face.box_bottom - best_face.box_top)) DESC,
                            best_face.media_uri ASC, best_face.face_index ASC
                   LIMIT 1
               )
               WHERE people.engine_id = ?
                 AND EXISTS (
                    SELECT 1 FROM faces f
                    WHERE f.person_id = people.id
                      AND f.engine_id = people.engine_id
                      AND f.face_id IS NOT NULL
                      AND f.face_id != ''
                 )
                 AND (
                    people.cover_face_id IS NULL OR
                    NOT EXISTS (
                        SELECT 1 FROM faces current_face
                        WHERE current_face.face_id = people.cover_face_id
                          AND current_face.person_id = people.id
                          AND current_face.engine_id = people.engine_id
                    )
                 )""".trimIndent(),
            arrayOf(engineId)
        )
        val updatedRows = db.rawQuery("SELECT changes()", null).use { c ->
            if (c.moveToFirst()) c.getInt(0) else 0
        }
        if (FaceStoreEvents.currentVersion() == versionBefore) {
            store.cache.coversEnsuredVersionByEngine[engineId] = versionBefore
        }
        updatedRows
    }

    /**
     * Keep `grouping_state.face_count` synchronized with live `faces` counts after manual
     * dismiss/restore/add edits so `isGroupingRequired` does not trigger a full recluster.
     */
    internal fun syncGroupingFaceCountIfCompleted(
        db: SQLiteDatabase,
        engineId: String,
        modelVersions: Collection<String>
    ) {
        val distinctVersions = modelVersions.map { it.ifBlank { BuffaloLFaceEngine.MODEL_VERSION } }.distinct()
        if (distinctVersions.isEmpty()) return
        val now = System.currentTimeMillis()
        for (mv in distinctVersions) {
            db.execSQL(
                """UPDATE grouping_state
                   SET face_count = (
                       SELECT COUNT(*) FROM faces
                       WHERE engine_id = grouping_state.engine_id
                         AND model_version = grouping_state.model_version
                   ),
                   updated_at = ?
                   WHERE engine_id = ? AND model_version = ? AND status = 'completed'""".trimIndent(),
                arrayOf<Any>(now, engineId, mv)
            )
        }
    }

    internal fun collectAffectedClustersForQuery(
        db: SQLiteDatabase,
        whereClause: String,
        whereArgs: Array<String>
    ): MutableSet<AffectedClusterKey> {
        val affected = LinkedHashSet<AffectedClusterKey>()
        db.rawQuery(
            "SELECT DISTINCT cluster_id, engine_id, model_version FROM faces WHERE $whereClause",
            whereArgs
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val cId = if (cursor.isNull(0)) null else cursor.getString(0)
                val engId = if (cursor.isNull(1)) null else cursor.getString(1)
                val mv = if (cursor.isNull(2)) null else cursor.getString(2)
                if (!cId.isNullOrBlank() && !engId.isNullOrBlank() && !mv.isNullOrBlank()) {
                    affected += AffectedClusterKey(cId, engId, mv)
                }
            }
        }
        return affected
    }

    internal fun reconcileAfterFaceDeletion(
        db: SQLiteDatabase,
        affectedClusters: Collection<AffectedClusterKey>,
        affectedEngines: Collection<String>,
        removedFaceIds: Collection<String> = emptyList()
    ) {
        for (key in affectedClusters) {
            recomputeCentroid(db, key.clusterId, key.engineId, key.modelVersion)
        }
        if (removedFaceIds.isNotEmpty()) {
            val clearCover = ContentValues().apply {
                putNull("cover_media_uri")
                putNull("cover_face_id")
                putNull("cover_face_index")
                put("updated_at", System.currentTimeMillis())
            }
            for (batch in removedFaceIds.distinct().chunked(500)) {
                val placeholders = batch.joinToString(",") { "?" }
                db.update("people", clearCover, "cover_face_id IN ($placeholders)", batch.toTypedArray())
            }
        }
        for (engineId in affectedEngines) {
            pruneEmptyAutoPeople(db, engineId)
            db.delete(
                "review_suggestions",
                "engine_id=? AND status='pending' AND NOT EXISTS (SELECT 1 FROM people p WHERE p.id=review_suggestions.suggested_person_id AND p.engine_id=review_suggestions.engine_id)",
                arrayOf(engineId)
            )
        }
    }

    internal fun calculateIoU(a: RectF, b: RectF): Float {
        val interLeft = maxOf(a.left, b.left)
        val interTop = maxOf(a.top, b.top)
        val interRight = minOf(a.right, b.right)
        val interBottom = minOf(a.bottom, b.bottom)
        if (interRight <= interLeft || interBottom <= interTop) return 0f
        val interArea = (interRight - interLeft) * (interBottom - interTop)
        val areaA = (a.right - a.left) * (a.bottom - a.top)
        val areaB = (b.right - b.left) * (b.bottom - b.top)
        val unionArea = areaA + areaB - interArea
        return if (unionArea > 0f) interArea / unionArea else 0f
    }

    internal fun expectedEmbeddingDim(engineId: String): Int =
        if (engineId == EnteFaceConstants.ENGINE_ID) {
            EnteFaceConstants.EMBEDDING_DIMENSION
        } else {
            BuffaloLFaceEngine.EMBEDDING_DIMENSION
        }

    private fun vectorNorm(vector: FloatArray): Float {
        var sumSq = 0.0
        for (value in vector) sumSq += value.toDouble() * value.toDouble()
        return kotlin.math.sqrt(sumSq).toFloat()
    }

    internal fun syncVideoFaceTrack(
        db: SQLiteDatabase,
        engineId: String,
        mediaUri: String,
        faceIndex: Int,
        personId: String?,
        clusterId: String?
    ) {
        val trackVals = ContentValues().apply {
            if (personId != null) put("person_id", personId) else putNull("person_id")
            if (clusterId != null) put("cluster_id", clusterId) else putNull("cluster_id")
        }
        db.update(
            "video_face_tracks",
            trackVals,
            "media_uri=? AND track_index=? AND engine_id=?",
            arrayOf(mediaUri, faceIndex.toString(), engineId)
        )
    }

    internal fun updateCentroidIncremental(
        db: SQLiteDatabase,
        clusterId: String,
        newEmbedding: FloatArray,
        engineId: String,
        modelVersion: String
    ) {
        val newNorm = vectorNorm(newEmbedding)
        if (newEmbedding.isEmpty() || !newEmbedding.all { it.isFinite() } || !newNorm.isFinite() || newNorm < 1e-6f) {
            recomputeCentroid(db, clusterId, engineId, modelVersion)
            return
        }
        var updated = false
        db.rawQuery("SELECT centroid, face_count FROM clusters WHERE id=?", arrayOf(clusterId)).use { cursor ->
            if (cursor.moveToFirst() && !cursor.isNull(0)) {
                val oldCentroid = FaceVectorMath.bytesToFloats(cursor.getBlob(0))
                val oldCount = cursor.getInt(1)
                val oldNorm = vectorNorm(oldCentroid)
                if (oldCount > 0 && oldCentroid.size == newEmbedding.size &&
                    oldCentroid.all { it.isFinite() } && oldNorm.isFinite() && oldNorm >= 1e-6f
                ) {
                    val newCount = oldCount + 1
                    val newCentroidRaw = FloatArray(newEmbedding.size)
                    for (i in newCentroidRaw.indices) {
                        newCentroidRaw[i] = oldCentroid[i] * oldCount + newEmbedding[i]
                    }
                    val updatedNorm = vectorNorm(newCentroidRaw)
                    if (!updatedNorm.isFinite() || updatedNorm < 1e-6f) {
                        return@use
                    }
                    val updatedCentroid = FaceVectorMath.normalize(newCentroidRaw)
                    val vals = ContentValues().apply {
                        put("centroid", FaceVectorMath.floatsToBytes(updatedCentroid))
                        put("embedding_dim", updatedCentroid.size)
                        put("face_count", newCount)
                        put("updated_at", System.currentTimeMillis())
                    }
                    db.update("clusters", vals, "id=?", arrayOf(clusterId))
                    updated = true
                }
            }
        }
        if (!updated) {
            recomputeCentroid(db, clusterId, engineId, modelVersion)
        }
    }

    
    /**
     * O(dim) centroid update when removing one face from a cluster. Falls back to a full
     * [recomputeCentroid] if counts/dimensions are inconsistent so the mean stays correct.
     */
    internal fun removeFromCentroidIncremental(
        db: SQLiteDatabase,
        clusterId: String,
        removedEmbedding: FloatArray,
        engineId: String,
        modelVersion: String
    ) {
        val remNorm = vectorNorm(removedEmbedding)
        if (removedEmbedding.isEmpty() || !removedEmbedding.all { it.isFinite() } || !remNorm.isFinite() || remNorm < 1e-6f) {
            recomputeCentroid(db, clusterId, engineId, modelVersion)
            return
        }
        var updated = false
        db.rawQuery("SELECT centroid, face_count FROM clusters WHERE id=?", arrayOf(clusterId)).use { cursor ->
            if (cursor.moveToFirst() && !cursor.isNull(0)) {
                val oldCentroid = FaceVectorMath.bytesToFloats(cursor.getBlob(0))
                val oldCount = cursor.getInt(1)
                if (oldCount <= 1) {
                    // Last face — let full recompute delete the empty cluster if needed.
                    return@use
                }
                val oldNorm = vectorNorm(oldCentroid)
                if (oldCentroid.size == removedEmbedding.size &&
                    oldCentroid.all { it.isFinite() } && oldNorm.isFinite() && oldNorm >= 1e-6f
                ) {
                    val newCount = oldCount - 1
                    val newCentroidRaw = FloatArray(removedEmbedding.size)
                    for (i in newCentroidRaw.indices) {
                        newCentroidRaw[i] = oldCentroid[i] * oldCount - removedEmbedding[i]
                    }
                    val newNorm = vectorNorm(newCentroidRaw)
                    if (!newNorm.isFinite() || newNorm < 1e-6f) {
                        return@use
                    }
                    val updatedCentroid = FaceVectorMath.normalize(newCentroidRaw)
                    val vals = ContentValues().apply {
                        put("centroid", FaceVectorMath.floatsToBytes(updatedCentroid))
                        put("embedding_dim", updatedCentroid.size)
                        put("face_count", newCount)
                        put("updated_at", System.currentTimeMillis())
                    }
                    db.update("clusters", vals, "id=?", arrayOf(clusterId))
                    updated = true
                }
            }
        }
        if (!updated) {
            recomputeCentroid(db, clusterId, engineId, modelVersion)
        }
    }

internal fun recomputeCentroid(
        db: SQLiteDatabase,
        clusterId: String,
        engineId: String,
        modelVersion: String
    ) {
        val vectors = mutableListOf<FloatArray>()
        db.rawQuery(
            "SELECT embedding FROM faces WHERE cluster_id=? AND engine_id=? AND model_version=?",
            arrayOf(clusterId, engineId, modelVersion)
        ).use { cursor ->
            while (cursor.moveToNext()) vectors += FaceVectorMath.bytesToFloats(cursor.getBlob(0))
        }

        if (vectors.isEmpty()) {
            db.delete("clusters", "id=?", arrayOf(clusterId))
            return
        }

        val validVectors = vectors.filter { vec ->
            if (vec.isEmpty() || !vec.all { it.isFinite() }) return@filter false
            val n = vectorNorm(vec)
            n.isFinite() && n >= 1e-6f
        }
        val centroid = if (validVectors.isNotEmpty()) {
            val dimensions = validVectors.first().size
            val mean = FloatArray(dimensions)
            validVectors.forEach { vector ->
                if (vector.size == dimensions) {
                    for (i in vector.indices) mean[i] += vector[i]
                }
            }
            FaceVectorMath.normalize(mean)
        } else {
            val dimensions = vectors.firstOrNull { it.isNotEmpty() }?.size ?: expectedEmbeddingDim(engineId)
            FloatArray(dimensions)
        }
        val vals = ContentValues().apply {
            put("centroid", FaceVectorMath.floatsToBytes(centroid))
            put("embedding_dim", centroid.size)
            put("face_count", vectors.size)
            put("updated_at", System.currentTimeMillis())
        }
        db.update("clusters", vals, "id=?", arrayOf(clusterId))
    }

    internal fun recordFeedback(
        db: SQLiteDatabase,
        type: String,
        sourceId: String,
        targetId: String,
        notes: String? = null,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ) {
        val vals = ContentValues().apply {
            put("id", UUID.randomUUID().toString())
            put("feedback_type", type)
            put("source_id", sourceId)
            put("target_id", targetId)
            put("engine_id", engineId)
            put("notes", notes)
            put("created_at", System.currentTimeMillis())
        }
        db.insertWithOnConflict("face_feedback", null, vals, SQLiteDatabase.CONFLICT_REPLACE)
    }

    internal fun getPersonIdForCluster(clusterId: String): String? {
        return store.readableDatabase.rawQuery("SELECT person_id FROM clusters WHERE id=?", arrayOf(clusterId))
            .use { if (it.moveToFirst() && !it.isNull(0)) it.getString(0) else null }
    }

    fun getPersonName(personId: String): String {
        return getPersonName(store.readableDatabase, personId)
    }

    internal fun canonicalPairKey(a: String, b: String): String =
        if (a <= b) "$a|$b" else "$b|$a"

    internal fun getPersonName(db: SQLiteDatabase, personId: String): String {
        return db.rawQuery("SELECT name FROM people WHERE id=?", arrayOf(personId))
            .use { if (it.moveToFirst() && !it.isNull(0)) it.getString(0) else "" }
    }

}
