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

internal class FaceIndexingStatusStore(private val store: FaceClusterStore) {

    fun getFaceBounds(mediaUri: String, faceIndex: Int, engineId: String = BuffaloLFaceEngine.ENGINE_ID): RectF? {
        return store.readableDatabase.rawQuery(
            "SELECT box_left, box_top, box_right, box_bottom FROM faces WHERE media_uri=? AND face_index=? AND engine_id=? LIMIT 1",
            arrayOf(mediaUri, faceIndex.toString(), engineId)
        ).use { cursor ->
            if (cursor.moveToFirst()) {
                val left = cursor.getFloat(0)
                val top = cursor.getFloat(1)
                val right = cursor.getFloat(2)
                val bottom = cursor.getFloat(3)
                if (right > left && bottom > top) RectF(left, top, right, bottom) else null
            } else null
        }
    }

    /**
     * Computes indexed, with-faces, failed counts and failed-media list in a single chunked scan
     * of indexed_media + one faces count query, replacing 5 separate round-trips per engine.
     */
    fun getEngineIndexingSnapshot(
        mediaUris: List<String>,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ): FaceClusterStore.EngineIndexingSnapshot {
        val totalFaces = indexedFaceCount(engineId)
        val uniqueUris = mediaUris.distinct()
        if (uniqueUris.isEmpty()) {
            return FaceClusterStore.EngineIndexingSnapshot(0, 0, totalFaces, 0, emptyList())
        }
        var indexed = 0
        var withFaces = 0
        var failed = 0
        val failedList = mutableListOf<Pair<String, String>>()
        for (batch in uniqueUris.chunked(800)) {
            val placeholders = batch.joinToString(",") { "?" }
            val args = arrayOf(engineId, *batch.toTypedArray())
            store.readableDatabase.rawQuery(
                "SELECT media_uri, status, face_count, error_message FROM indexed_media WHERE engine_id=? AND media_uri IN ($placeholders)",
                args
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val uri = cursor.getString(0)
                    val status = cursor.getString(1)
                    val faceCount = cursor.getInt(2)
                    val err = if (!cursor.isNull(3)) cursor.getString(3) else null
                    when (status) {
                        "done" -> {
                            indexed++
                            if (faceCount > 0) withFaces++
                        }
                        "failed" -> {
                            failed++
                            failedList.add(uri to (err ?: "Detection failed"))
                        }
                    }
                }
            }
        }
        return FaceClusterStore.EngineIndexingSnapshot(
            indexedCount = indexed,
            mediaWithFacesCount = withFaces,
            totalFacesCount = totalFaces,
            failedCount = failed,
            failedMedia = failedList
        )
    }

    fun indexedMediaUriSet(engineId: String = BuffaloLFaceEngine.ENGINE_ID): Set<String> {
        val out = HashSet<String>()
        store.readableDatabase.rawQuery(
            "SELECT media_uri FROM indexed_media WHERE engine_id=? AND status='done'",
            arrayOf(engineId)
        ).use { c -> while (c.moveToNext()) out.add(c.getString(0)) }
        return out
    }

    fun isMediaIndexed(uri: String, engineId: String = BuffaloLFaceEngine.ENGINE_ID): Boolean =
        store.readableDatabase.rawQuery(
            "SELECT 1 FROM indexed_media WHERE media_uri=? AND engine_id=? AND status='done' LIMIT 1",
            arrayOf(uri, engineId)
        ).use { it.moveToFirst() }

    fun getMediaIndexedInfo(uri: String, engineId: String = BuffaloLFaceEngine.ENGINE_ID): FaceClusterStore.MediaIndexedInfo? {
        return store.readableDatabase.rawQuery(
            "SELECT media_uri, engine_id, status, face_count, error_message, indexed_at FROM indexed_media WHERE media_uri=? AND engine_id=? LIMIT 1",
            arrayOf(uri, engineId)
        ).use { cursor ->
            if (cursor.moveToFirst()) {
                val errorCol = cursor.getColumnIndex("error_message")
                val err = if (errorCol >= 0 && !cursor.isNull(errorCol)) cursor.getString(errorCol) else null
                FaceClusterStore.MediaIndexedInfo(
                    mediaUri = cursor.getString(0),
                    engineId = cursor.getString(1),
                    status = cursor.getString(2),
                    faceCount = cursor.getInt(3),
                    errorMessage = err,
                    indexedAt = cursor.getLong(5)
                )
            } else null
        }
    }

    @Synchronized
    fun clearMediaFaces(mediaUri: String, engineId: String = BuffaloLFaceEngine.ENGINE_ID) {
        val db = store.writableDatabase
        db.beginTransaction()
        try {
            val affectedClusters = store.dbHelpers.collectAffectedClustersForQuery(
                db = db,
                whereClause = "media_uri=? AND engine_id=? AND cluster_id IS NOT NULL",
                whereArgs = arrayOf(mediaUri, engineId)
            )
            db.delete("faces", "media_uri=? AND engine_id=?", arrayOf(mediaUri, engineId))
            db.delete("indexed_media", "media_uri=? AND engine_id=?", arrayOf(mediaUri, engineId))
            db.delete("review_suggestions", "media_uri=? AND engine_id=?", arrayOf(mediaUri, engineId))
            db.delete("face_metrics_v2", "media_uri=? AND engine_id=?", arrayOf(mediaUri, engineId))
            db.delete("pet_detections", "media_uri=? AND engine_id=?", arrayOf(mediaUri, engineId))
            db.delete("video_face_tracks", "media_uri=? AND engine_id=?", arrayOf(mediaUri, engineId))
            val clearCover = ContentValues().apply {
                putNull("cover_media_uri")
                putNull("cover_face_id")
                putNull("cover_face_index")
                put("updated_at", System.currentTimeMillis())
            }
            db.update("people", clearCover, "cover_media_uri=? AND engine_id=?", arrayOf(mediaUri, engineId))
            store.dbHelpers.reconcileAfterFaceDeletion(db, affectedClusters, setOf(engineId))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        runCatching { com.amresalehin.emregallery.data.FaceThumbnailFetcher.invalidate(mediaUri, store.appContext) }
        store.cache.clearPeopleMemoryCache()
        FaceStoreEvents.notifyMediaUpdated(mediaUri)
    }

    fun getFailedMedia(engineId: String = BuffaloLFaceEngine.ENGINE_ID): List<Pair<String, String?>> {
        val list = mutableListOf<Pair<String, String?>>()
        store.readableDatabase.rawQuery(
            "SELECT media_uri, error_message FROM indexed_media WHERE engine_id=? AND status='failed'",
            arrayOf(engineId)
        ).use { cursor ->
            val errCol = cursor.getColumnIndex("error_message")
            while (cursor.moveToNext()) {
                val uri = cursor.getString(0)
                val err = if (errCol >= 0 && !cursor.isNull(errCol)) cursor.getString(errCol) else null
                list.add(uri to err)
            }
        }
        return list
    }

    /**
     * Returns failures scoped to the current media library, matching failedMediaCount(mediaUris, ...).
     */
    fun getFailedMedia(
        mediaUris: List<String>,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ): List<Pair<String, String?>> {
        val uniqueUris = mediaUris.distinct()
        if (uniqueUris.isEmpty()) return emptyList()
        val list = mutableListOf<Pair<String, String?>>()
        for (batch in uniqueUris.chunked(800)) {
            val placeholders = batch.joinToString(",") { "?" }
            val args = arrayOf(engineId, *batch.toTypedArray())
            store.readableDatabase.rawQuery(
                "SELECT media_uri, error_message FROM indexed_media WHERE engine_id=? AND status='failed' AND media_uri IN ($placeholders)",
                args
            ).use { cursor ->
                val errorColumn = cursor.getColumnIndex("error_message")
                while (cursor.moveToNext()) {
                    val uri = cursor.getString(0)
                    val error = if (errorColumn >= 0 && !cursor.isNull(errorColumn)) cursor.getString(errorColumn) else null
                    list.add(uri to error)
                }
            }
        }
        return list
    }

    @Synchronized
    fun markMediaFailed(uri: String, engineId: String = BuffaloLFaceEngine.ENGINE_ID, errorMessage: String? = null) {
        val values = ContentValues().apply {
            put("media_uri", uri)
            put("engine_id", engineId)
            put("indexed_at", System.currentTimeMillis())
            put("face_count", 0)
            put("status", "failed")
            if (errorMessage != null) {
                put("error_message", errorMessage)
            }
        }
        store.writableDatabase.insertWithOnConflict("indexed_media", null, values, SQLiteDatabase.CONFLICT_REPLACE)
        FaceStoreEvents.notifyMediaUpdated(uri)
    }

    @Synchronized
    fun markMediaIndexed(
        uri: String,
        detectedFaces: Int,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID,
        captureTimeMillis: Long = 0L,
        latitude: Double? = null,
        longitude: Double? = null,
        isVideo: Boolean = false
    ) {
        val values = ContentValues().apply {
            put("media_uri", uri)
            put("engine_id", engineId)
            put("indexed_at", System.currentTimeMillis())
            put("face_count", detectedFaces)
            put("status", "done")
            putNull("error_message")
            put("capture_time_ms", captureTimeMillis)
            if (latitude != null && longitude != null && RecognitionContextScorer.isValidCoordinate(latitude, longitude)) {
                put("latitude", latitude)
                put("longitude", longitude)
            } else {
                putNull("latitude")
                putNull("longitude")
            }
            put("is_video", if (isVideo) 1 else 0)
        }
        store.writableDatabase.insertWithOnConflict("indexed_media", null, values, SQLiteDatabase.CONFLICT_REPLACE)
        FaceStoreEvents.notifyMediaUpdated(uri)
    }

    fun indexedMediaCount(engineId: String = BuffaloLFaceEngine.ENGINE_ID): Int =
        store.readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM indexed_media WHERE engine_id=? AND status='done'",
            arrayOf(engineId)
        ).use { if (it.moveToFirst()) it.getInt(0) else 0 }

    fun indexedMediaCount(mediaUris: List<String>, engineId: String = BuffaloLFaceEngine.ENGINE_ID): Int {
        val uniqueUris = mediaUris.distinct()
        if (uniqueUris.isEmpty()) return 0
        return uniqueUris.chunked(800).sumOf { batch ->
            val placeholders = batch.joinToString(",") { "?" }
            val args = arrayOf(engineId, *batch.toTypedArray())
            store.readableDatabase.rawQuery(
                "SELECT COUNT(*) FROM indexed_media WHERE engine_id=? AND status='done' AND media_uri IN ($placeholders)",
                args
            ).use { cursor -> if (cursor.moveToFirst()) cursor.getInt(0) else 0 }
        }
    }

    fun mediaWithFacesCount(engineId: String = BuffaloLFaceEngine.ENGINE_ID): Int =
        store.readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM indexed_media WHERE engine_id=? AND status='done' AND face_count > 0",
            arrayOf(engineId)
        ).use { if (it.moveToFirst()) it.getInt(0) else 0 }

    fun mediaWithFacesCount(mediaUris: List<String>, engineId: String = BuffaloLFaceEngine.ENGINE_ID): Int {
        val uniqueUris = mediaUris.distinct()
        if (uniqueUris.isEmpty()) return 0
        return uniqueUris.chunked(800).sumOf { batch ->
            val placeholders = batch.joinToString(",") { "?" }
            val args = arrayOf(engineId, *batch.toTypedArray())
            store.readableDatabase.rawQuery(
                "SELECT COUNT(*) FROM indexed_media WHERE engine_id=? AND status='done' AND face_count > 0 AND media_uri IN ($placeholders)",
                args
            ).use { cursor -> if (cursor.moveToFirst()) cursor.getInt(0) else 0 }
        }
    }

    fun indexedFaceCount(engineId: String = BuffaloLFaceEngine.ENGINE_ID): Int =
        store.readableDatabase.rawQuery("SELECT COUNT(*) FROM faces WHERE engine_id=?", arrayOf(engineId))
            .use { if (it.moveToFirst()) it.getInt(0) else 0 }

    fun getMediaUrisWithFaces(engineId: String = BuffaloLFaceEngine.ENGINE_ID): Set<String> {
        val result = mutableSetOf<String>()
        runCatching {
            store.readableDatabase.rawQuery(
                "SELECT DISTINCT media_uri FROM faces WHERE engine_id=?",
                arrayOf(engineId)
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    result.add(cursor.getString(0))
                }
            }
            store.readableDatabase.rawQuery(
                "SELECT DISTINCT media_uri FROM indexed_media WHERE engine_id=? AND status='done' AND face_count > 0",
                arrayOf(engineId)
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    result.add(cursor.getString(0))
                }
            }
        }
        return result
    }

    fun getFaceCountsByMediaUri(engineId: String = BuffaloLFaceEngine.ENGINE_ID): Map<String, Int> {
        val counts = HashMap<String, Int>()
        runCatching {
            store.readableDatabase.rawQuery(
                "SELECT media_uri, face_count FROM indexed_media WHERE engine_id=? AND status='done' AND face_count >= 0",
                arrayOf(engineId)
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    counts[cursor.getString(0)] = cursor.getInt(1)
                }
            }
            store.readableDatabase.rawQuery(
                "SELECT media_uri, COUNT(*) FROM faces WHERE engine_id=? GROUP BY media_uri",
                arrayOf(engineId)
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val uri = cursor.getString(0)
                    val detected = cursor.getInt(1)
                    val existing = counts[uri] ?: 0
                    if (detected > existing) {
                        counts[uri] = detected
                    }
                }
            }
        }
        return counts
    }

    fun failedMediaCount(engineId: String = BuffaloLFaceEngine.ENGINE_ID): Int =
        store.readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM indexed_media WHERE engine_id=? AND status='failed'",
            arrayOf(engineId)
        ).use { if (it.moveToFirst()) it.getInt(0) else 0 }

    fun failedMediaCount(mediaUris: List<String>, engineId: String = BuffaloLFaceEngine.ENGINE_ID): Int {
        val uniqueUris = mediaUris.distinct()
        if (uniqueUris.isEmpty()) return 0
        return uniqueUris.chunked(800).sumOf { batch ->
            val placeholders = batch.joinToString(",") { "?" }
            val args = arrayOf(engineId, *batch.toTypedArray())
            store.readableDatabase.rawQuery(
                "SELECT COUNT(*) FROM indexed_media WHERE engine_id=? AND status='failed' AND media_uri IN ($placeholders)",
                args
            ).use { cursor -> if (cursor.moveToFirst()) cursor.getInt(0) else 0 }
        }
    }

    fun clusterCount(engineId: String = BuffaloLFaceEngine.ENGINE_ID): Int =
        store.readableDatabase.rawQuery("SELECT COUNT(*) FROM clusters WHERE engine_id=?", arrayOf(engineId))
            .use { if (it.moveToFirst()) it.getInt(0) else 0 }

    fun personCount(includeHidden: Boolean = false, engineId: String = BuffaloLFaceEngine.ENGINE_ID): Int {
        val clause = if (includeHidden) "WHERE engine_id=?" else "WHERE engine_id=? AND is_hidden = 0"
        return store.readableDatabase.rawQuery("SELECT COUNT(*) FROM people $clause", arrayOf(engineId))
            .use { if (it.moveToFirst()) it.getInt(0) else 0 }
    }

}
