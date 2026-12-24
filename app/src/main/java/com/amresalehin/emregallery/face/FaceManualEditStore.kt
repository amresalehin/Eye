package com.amresalehin.emregallery.face

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.graphics.RectF
import java.util.UUID
import org.json.JSONObject

internal class FaceManualEditStore(private val store: FaceClusterStore) {

    fun ensurePersonForFace(mediaUri: String, faceIndex: Int, engineId: String): String = synchronized(store.dbWriteLock) {
        if (FaceProcessingCoordinator.isBusy()) {
            val db = store.readableDatabase
            val existingPersonId = db.rawQuery(
                "SELECT person_id FROM faces WHERE media_uri=? AND face_index=? AND engine_id=?",
                arrayOf(mediaUri, faceIndex.toString(), engineId)
            ).use { cursor ->
                if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getString(0) else null
            }
            // Never return "" as a person id — callers treat the result as a real identity key.
            // When indexing/grouping is active and the face has no person yet, surface the
            // cluster id (if any) or refuse rather than inventing work under a busy lock.
            if (!existingPersonId.isNullOrBlank()) return@synchronized existingPersonId
            val existingClusterId = db.rawQuery(
                "SELECT cluster_id FROM faces WHERE media_uri=? AND face_index=? AND engine_id=?",
                arrayOf(mediaUri, faceIndex.toString(), engineId)
            ).use { cursor ->
                if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getString(0) else null
            }
            if (!existingClusterId.isNullOrBlank()) {
                val clusterPerson = store.dbHelpers.getPersonIdForCluster(existingClusterId)
                if (!clusterPerson.isNullOrBlank()) return@synchronized clusterPerson
            }
            return@synchronized ""
        }
        val db = store.writableDatabase
        var resolvedId: String? = null
        var mutated = false
        db.beginTransaction()
        try {
            db.rawQuery(
                "SELECT person_id, cluster_id FROM faces WHERE media_uri=? AND face_index=? AND engine_id=?",
                arrayOf(mediaUri, faceIndex.toString(), engineId)
            ).use { cursor ->
                if (cursor.moveToFirst()) {
                    val pId = if (!cursor.isNull(0)) cursor.getString(0) else null
                    if (!pId.isNullOrBlank()) {
                        resolvedId = pId
                    } else {
                        val cId = if (!cursor.isNull(1)) cursor.getString(1) else null
                        if (!cId.isNullOrBlank()) {
                            val clusterPerson = store.dbHelpers.getPersonIdForCluster(cId)
                            if (!clusterPerson.isNullOrBlank()) {
                                db.execSQL(
                                    "UPDATE faces SET person_id=? WHERE media_uri=? AND face_index=? AND engine_id=?",
                                    arrayOf(clusterPerson, mediaUri, faceIndex.toString(), engineId)
                                )
                                resolvedId = clusterPerson
                                mutated = true
                            } else {
                                val now = System.currentTimeMillis()
                                val pVals = ContentValues().apply {
                                    put("id", cId)
                                    put("name", "")
                                    put("engine_id", engineId)
                                    put("created_at", now)
                                    put("updated_at", now)
                                }
                                db.insertWithOnConflict("people", null, pVals, SQLiteDatabase.CONFLICT_IGNORE)
                                db.execSQL(
                                    "UPDATE faces SET person_id=? WHERE media_uri=? AND face_index=? AND engine_id=?",
                                    arrayOf(cId, mediaUri, faceIndex.toString(), engineId)
                                )
                                db.execSQL("UPDATE clusters SET person_id=? WHERE id=? AND engine_id=?", arrayOf(cId, cId, engineId))
                                resolvedId = cId
                                mutated = true
                            }
                        }
                    }
                }
            }
            if (resolvedId == null) {
                val newPersonId = UUID.randomUUID().toString()
                val now = System.currentTimeMillis()
                val pVals = ContentValues().apply {
                    put("id", newPersonId)
                    put("name", "")
                    put("engine_id", engineId)
                    put("created_at", now)
                    put("updated_at", now)
                }
                db.insertWithOnConflict("people", null, pVals, SQLiteDatabase.CONFLICT_IGNORE)
                val fVals = ContentValues().apply {
                    put("person_id", newPersonId)
                }
                db.update(
                    "faces",
                    fVals,
                    "media_uri=? AND face_index=? AND engine_id=?",
                    arrayOf(mediaUri, faceIndex.toString(), engineId)
                )
                resolvedId = newPersonId
                mutated = true
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        if (mutated) {
            store.cache.clearPeopleMemoryCache()
            FaceStoreEvents.scheduleNotifyAllUpdated()
        }
        return@synchronized resolvedId!!
    }

    /**
     * Dismisses one or more false/incorrect face detections, records their boxes in
     * dismissed_face_boxes so re-indexing won't re-add them, and returns count dismissed.
     */
    fun dismissFaces(
        faces: Collection<Pair<String, Int>>,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ): Int = dismissFacesWithSnapshot(faces, engineId).size

    /**
     * Same as [dismissFaces], returning the full [StoredFace] snapshots so callers can offer Undo.
     */
    fun dismissFacesWithSnapshot(
        faces: Collection<Pair<String, Int>>,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ): List<StoredFace> = dismissFacesWithHistoryId(faces, engineId).first

    /**
     * Same as [dismissFacesWithSnapshot], also returning the persisted `correction_history` ID
     * (if recorded) so UI Undo actions can revert through [undoCorrectionById].
     */
    fun dismissFacesWithHistoryId(
        faces: Collection<Pair<String, Int>>,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ): Pair<List<StoredFace>, String?> = synchronized(store.dbWriteLock) {
        if (faces.isEmpty()) return@synchronized emptyList<StoredFace>() to null
        val db = store.writableDatabase
        val affectedClusters = mutableMapOf<String, String>()
        val affectedClusterEmbeddings = mutableMapOf<String, MutableList<FloatArray>>()
        val affectedPeople = mutableSetOf<String>()
        val dismissedSnapshots = mutableListOf<StoredFace>()
        var historyId: String? = null
        val now = System.currentTimeMillis()

        db.beginTransaction()
        try {
            for ((mediaUri, faceIndex) in faces.distinct()) {
                var snapshot: StoredFace? = null
                db.rawQuery(
                    """SELECT cluster_id, embedding, person_id, box_left, box_top, box_right, box_bottom,
                              detection_confidence, quality_score, model_version
                       FROM faces WHERE media_uri=? AND face_index=? AND engine_id=?""".trimIndent(),
                    arrayOf(mediaUri, faceIndex.toString(), engineId)
                ).use { cursor ->
                    if (cursor.moveToFirst()) {
                        snapshot = StoredFace(
                            mediaUri = mediaUri,
                            faceIndex = faceIndex,
                            clusterId = if (cursor.isNull(0)) "" else cursor.getString(0),
                            embedding = FaceVectorMath.bytesToFloats(cursor.getBlob(1)),
                            personId = if (cursor.isNull(2)) null else cursor.getString(2),
                            boxLeft = cursor.getFloat(3),
                            boxTop = cursor.getFloat(4),
                            boxRight = cursor.getFloat(5),
                            boxBottom = cursor.getFloat(6),
                            confidence = cursor.getFloat(7),
                            quality = cursor.getFloat(8),
                            engineId = engineId,
                            modelVersion = if (cursor.isNull(9)) BuffaloLFaceEngine.MODEL_VERSION else cursor.getString(9)
                        )
                    }
                }

                val snap = snapshot ?: continue
                val deleted = db.delete(
                    "faces",
                    "media_uri=? AND face_index=? AND engine_id=?",
                    arrayOf(mediaUri, faceIndex.toString(), engineId)
                )
                if (deleted > 0) {
                    dismissedSnapshots += snap
                    db.delete(
                        "face_metrics_v2",
                        "media_uri=? AND face_index=? AND engine_id=?",
                        arrayOf(mediaUri, faceIndex.toString(), engineId)
                    )
                    db.delete(
                        "review_suggestions",
                        "media_uri=? AND face_index=? AND engine_id=?",
                        arrayOf(mediaUri, faceIndex.toString(), engineId)
                    )
                    if (snap.boxRight > snap.boxLeft && snap.boxBottom > snap.boxTop) {
                        val boxVals = ContentValues().apply {
                            put("id", UUID.randomUUID().toString())
                            put("media_uri", mediaUri)
                            put("engine_id", engineId)
                            put("box_left", snap.boxLeft)
                            put("box_top", snap.boxTop)
                            put("box_right", snap.boxRight)
                            put("box_bottom", snap.boxBottom)
                            put("created_at", now)
                        }
                        db.insertWithOnConflict("dismissed_face_boxes", null, boxVals, SQLiteDatabase.CONFLICT_REPLACE)
                    }
                    if (snap.clusterId.isNotBlank()) {
                        affectedClusters[snap.clusterId] = snap.modelVersion
                        if (snap.embedding.isNotEmpty()) {
                            affectedClusterEmbeddings.getOrPut(snap.clusterId) { mutableListOf() }.add(snap.embedding)
                        }
                    }
                    if (!snap.personId.isNullOrBlank()) {
                        affectedPeople += snap.personId
                    }
                    store.dbHelpers.recordFeedback(
                        db = db,
                        type = "DISMISS_FALSE_DETECTION",
                        sourceId = "$mediaUri#$faceIndex",
                        targetId = snap.clusterId,
                        notes = "dismissed_by_user",
                        engineId = engineId
                    )
                }
            }

            affectedClusters.forEach { (clusterId, modelVersion) ->
                val removed = affectedClusterEmbeddings[clusterId]
                if (!removed.isNullOrEmpty()) {
                    for (emb in removed) {
                        store.dbHelpers.removeFromCentroidIncremental(db, clusterId, emb, engineId, modelVersion)
                    }
                } else {
                    store.dbHelpers.recomputeCentroid(db, clusterId, engineId, modelVersion)
                }
            }

            val removedPeople = mutableListOf<RestorablePersonRecord>()
            affectedPeople.forEach { personId ->
                val remaining = db.rawQuery(
                    "SELECT COUNT(*) FROM faces WHERE person_id=? AND engine_id=?",
                    arrayOf(personId, engineId)
                ).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
                val remainingPets = db.rawQuery(
                    "SELECT COUNT(*) FROM pet_detections WHERE person_id=? AND engine_id=?",
                    arrayOf(personId, engineId)
                ).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
                if (remaining == 0 && remainingPets == 0) {
                    val snapshot = store.correctionHistoryStore.readRestorablePersonRecord(db, personId)
                    if (db.delete("people", "id=?", arrayOf(personId)) > 0 && snapshot != null) {
                        removedPeople += snapshot
                    }
                }
            }

            if (dismissedSnapshots.isNotEmpty()) {
                store.dbHelpers.syncGroupingFaceCountIfCompleted(
                    db = db,
                    engineId = engineId,
                    modelVersions = dismissedSnapshots.map { it.modelVersion }
                )
                if (dismissedSnapshots.size <= FaceCorrectionHistoryStore.MAX_HISTORY_FACES) {
                    val basePayload = CorrectionHistoryCodec.encodeDismissFacesPayload(
                        DismissFacesUndoPayload(engineId = engineId, dismissedFaces = dismissedSnapshots)
                    )
                    val payloadWithPeople = if (removedPeople.isNotEmpty()) {
                        JSONObject(basePayload).apply {
                            put("removedPeople", store.correctionHistoryStore.encodeRestorablePeopleArray(removedPeople))
                        }.toString()
                    } else {
                        basePayload
                    }
                    if (store.correctionHistoryStore.isPayloadWithinBudget(payloadWithPeople)) {
                        historyId = store.recordCorrectionHistory(
                            db = db,
                            engineId = engineId,
                            actionType = CorrectionActionType.DISMISS_FACES,
                            summary = "Dismissed ${dismissedSnapshots.size} face${if (dismissedSnapshots.size == 1) "" else "s"}",
                            payloadJson = payloadWithPeople
                        )
                    }
                }
            }

            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }

        if (dismissedSnapshots.isNotEmpty()) {
            store.cache.clearPeopleMemoryCache()
            FaceStoreEvents.scheduleNotifyAllUpdated()
        }
        return@synchronized dismissedSnapshots to historyId
    }

    /**
     * Restores previously dismissed faces (Undo Dismiss) and clears their dismissed_face_boxes entries.
     */
    fun restoreDismissedFaces(
        faces: List<StoredFace>,
        engineId: String? = null,
        removedPeople: List<RestorablePersonRecord> = emptyList()
    ): Int = synchronized(store.dbWriteLock) {
        if (faces.isEmpty()) return@synchronized 0
        val db = store.writableDatabase
        var restored = 0
        db.beginTransaction()
        try {
            restored = restoreDismissedFacesInTransaction(db, faces, engineId, removedPeople)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        if (restored > 0) {
            store.cache.clearPeopleMemoryCache()
            FaceStoreEvents.scheduleNotifyAllUpdated()
        }
        return@synchronized restored
    }

    internal fun restoreDismissedFacesInTransaction(
        db: SQLiteDatabase,
        faces: List<StoredFace>,
        engineId: String? = null,
        removedPeople: List<RestorablePersonRecord> = emptyList()
    ): Int {
        if (faces.isEmpty()) return 0
        val now = System.currentTimeMillis()
        var restored = 0
        val affectedClusters = mutableMapOf<String, Pair<String, String>>()
        val versionsByEngine = mutableMapOf<String, MutableSet<String>>()

        for (person in removedPeople) {
            store.correctionHistoryStore.upsertRestorablePerson(db, person, now)
        }
        for (face in faces) {
            val resolvedEngineId = engineId?.takeIf { it.isNotBlank() } ?: face.engineId
            val mv = face.modelVersion.ifBlank { BuffaloLFaceEngine.MODEL_VERSION }
            val pId = face.personId?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
            val cId = face.clusterId.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
            val pVals = ContentValues().apply {
                put("id", pId)
                put("name", "")
                put("engine_id", resolvedEngineId)
                put("created_at", now)
                put("updated_at", now)
            }
            db.insertWithOnConflict("people", null, pVals, SQLiteDatabase.CONFLICT_IGNORE)

            val personName = store.dbHelpers.getPersonName(db, pId)
            val seedDim = if (face.embedding.isNotEmpty()) face.embedding.size else store.dbHelpers.expectedEmbeddingDim(resolvedEngineId)
            val cVals = ContentValues().apply {
                put("id", cId)
                put("person_id", pId)
                put("display_name", personName)
                put("centroid", FaceVectorMath.floatsToBytes(face.embedding))
                put("embedding_dim", seedDim)
                put("engine_id", resolvedEngineId)
                put("model_version", mv)
                put("face_count", 1)
                put("created_at", now)
                put("updated_at", now)
            }
            db.insertWithOnConflict("clusters", null, cVals, SQLiteDatabase.CONFLICT_IGNORE)

            val fVals = ContentValues().apply {
                put("media_uri", face.mediaUri)
                put("face_index", face.faceIndex)
                put("engine_id", resolvedEngineId)
                put("face_id", "$resolvedEngineId#${face.mediaUri}#${face.faceIndex}")
                put("cluster_id", cId)
                put("person_id", pId)
                put("embedding", FaceVectorMath.floatsToBytes(face.embedding))
                put("model_version", mv)
                put("embedding_dim", seedDim)
                put("box_left", face.boxLeft)
                put("box_top", face.boxTop)
                put("box_right", face.boxRight)
                put("box_bottom", face.boxBottom)
                put("detection_confidence", face.confidence)
                put("quality_score", face.quality)
                put("created_at", now)
            }
            db.insertWithOnConflict("faces", null, fVals, SQLiteDatabase.CONFLICT_REPLACE)
            store.correctionHistoryStore.deleteMatchingDismissedBoxes(db, face.mediaUri, resolvedEngineId, face)
            affectedClusters[cId] = resolvedEngineId to mv
            versionsByEngine.getOrPut(resolvedEngineId) { mutableSetOf() }.add(mv)
            restored++
        }
        affectedClusters.forEach { (clusterId, meta) ->
            store.dbHelpers.recomputeCentroid(db, clusterId, meta.first, meta.second)
        }
        versionsByEngine.forEach { (engId, mvs) ->
            store.dbHelpers.syncGroupingFaceCountIfCompleted(db, engId, mvs)
        }
        return restored
    }

    /**
     * Returns true if a detected bounding box significantly overlaps a user-dismissed false detection
     * on the same photo, preventing re-indexing from bringing dismissed detections back.
     */
    fun isFaceBoxDismissed(
        mediaUri: String,
        bounds: RectF?,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID,
        iouThreshold: Float = 0.45f
    ): Boolean {
        if (bounds == null || bounds.width() <= 0f || bounds.height() <= 0f) return false
        val db = store.readableDatabase
        return runCatching {
            db.rawQuery(
                "SELECT box_left, box_top, box_right, box_bottom FROM dismissed_face_boxes WHERE media_uri=? AND engine_id=?",
                arrayOf(mediaUri, engineId)
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val l = cursor.getFloat(0)
                    val t = cursor.getFloat(1)
                    val r = cursor.getFloat(2)
                    val b = cursor.getFloat(3)
                    val interLeft = maxOf(bounds.left, l)
                    val interTop = maxOf(bounds.top, t)
                    val interRight = minOf(bounds.right, r)
                    val interBottom = minOf(bounds.bottom, b)
                    if (interRight > interLeft && interBottom > interTop) {
                        val interArea = (interRight - interLeft) * (interBottom - interTop)
                        val areaA = bounds.width() * bounds.height()
                        val areaB = (r - l).coerceAtLeast(0f) * (b - t).coerceAtLeast(0f)
                        val unionArea = (areaA + areaB - interArea).coerceAtLeast(1e-5f)
                        if (interArea / unionArea >= iouThreshold) {
                            return@use true
                        }
                    }
                }
                false
            }
        }.getOrDefault(false)
    }

    /**
     * Updates the bounding box (in EXIF-oriented original image pixel coordinates) for a detected face.
     * When [newEmbedding] is supplied (e.g. re-extracted from the corrected crop), updates the stored
     * embedding and recomputes the cluster centroid.
     */
    fun updateFaceBoundingBox(
        mediaUri: String,
        faceIndex: Int,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID,
        newEmbedding: FloatArray? = null
    ): Boolean = synchronized(store.dbWriteLock) {
        val safeLeft = minOf(left, right).coerceAtLeast(0f)
        val safeRight = maxOf(left, right).coerceAtLeast(safeLeft + 4f)
        val safeTop = minOf(top, bottom).coerceAtLeast(0f)
        val safeBottom = maxOf(top, bottom).coerceAtLeast(safeTop + 4f)

        val db = store.writableDatabase
        var clusterId: String? = null
        var modelVersion = BuffaloLFaceEngine.MODEL_VERSION
        var prevLeft = 0f
        var prevTop = 0f
        var prevRight = 0f
        var prevBottom = 0f
        var hadPreviousBox = false
        db.rawQuery(
            "SELECT cluster_id, model_version, box_left, box_top, box_right, box_bottom FROM faces WHERE media_uri=? AND face_index=? AND engine_id=?",
            arrayOf(mediaUri, faceIndex.toString(), engineId)
        ).use { cursor ->
            if (cursor.moveToFirst()) {
                clusterId = if (cursor.isNull(0)) null else cursor.getString(0)
                if (!cursor.isNull(1)) modelVersion = cursor.getString(1)
                prevLeft = cursor.getFloat(2)
                prevTop = cursor.getFloat(3)
                prevRight = cursor.getFloat(4)
                prevBottom = cursor.getFloat(5)
                hadPreviousBox = true
            }
        }

        var updated = 0
        db.beginTransaction()
        try {
            val values = ContentValues().apply {
                put("box_left", safeLeft)
                put("box_top", safeTop)
                put("box_right", safeRight)
                put("box_bottom", safeBottom)
                if (newEmbedding != null && newEmbedding.isNotEmpty() && newEmbedding.all { it.isFinite() }) {
                    val normalized = FaceVectorMath.normalize(newEmbedding)
                    put("embedding", FaceVectorMath.floatsToBytes(normalized))
                    put("embedding_dim", normalized.size)
                }
            }
            updated = db.update(
                "faces",
                values,
                "media_uri=? AND face_index=? AND engine_id=?",
                arrayOf(mediaUri, faceIndex.toString(), engineId)
            )
            if (updated > 0) {
                if (newEmbedding != null && newEmbedding.isNotEmpty() && newEmbedding.all { it.isFinite() } && !clusterId.isNullOrBlank()) {
                    store.dbHelpers.recomputeCentroid(db, clusterId!!, engineId, modelVersion)
                }
                store.dbHelpers.recordFeedback(
                    db = db,
                    type = "ADJUST_FACE_BOX",
                    sourceId = "$mediaUri#$faceIndex",
                    targetId = "%.1f,%.1f,%.1f,%.1f".format(java.util.Locale.US, safeLeft, safeTop, safeRight, safeBottom),
                    engineId = engineId
                )
                if (hadPreviousBox) {
                    store.recordCorrectionHistory(
                        db = db,
                        engineId = engineId,
                        actionType = CorrectionActionType.UPDATE_FACE_BOX,
                        summary = "Adjusted face bounding box",
                        payloadJson = CorrectionHistoryCodec.encodeFaceBoxPayload(
                            FaceBoxUndoPayload(
                                mediaUri = mediaUri,
                                faceIndex = faceIndex,
                                engineId = engineId,
                                prevLeft = prevLeft,
                                prevTop = prevTop,
                                prevRight = prevRight,
                                prevBottom = prevBottom
                            )
                        )
                    )
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        if (updated > 0) {
            runCatching { com.amresalehin.emregallery.data.FaceThumbnailFetcher.invalidate(mediaUri, store.appContext) }
            store.cache.clearPeopleMemoryCache()
            FaceStoreEvents.scheduleNotifyAllUpdated()
        }
        return@synchronized updated > 0
    }

    /**
     * Manually adds a missed face tag on a photo with a user-drawn bounding box.
     */
    fun addManualFaceTag(
        mediaUri: String,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        targetPersonId: String? = null,
        newPersonName: String = "",
        rawEmbedding: FloatArray? = null,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ): Pair<Int, String> = synchronized(store.dbWriteLock) {
        val safeLeft = minOf(left, right).coerceAtLeast(0f)
        val safeRight = maxOf(left, right).coerceAtLeast(safeLeft + 4f)
        val safeTop = minOf(top, bottom).coerceAtLeast(0f)
        val safeBottom = maxOf(top, bottom).coerceAtLeast(safeTop + 4f)

        val db = store.writableDatabase
        val now = System.currentTimeMillis()
        val nextIndex = db.rawQuery(
            "SELECT COALESCE(MAX(face_index), -1) + 1 FROM faces WHERE media_uri=? AND engine_id=?",
            arrayOf(mediaUri, engineId)
        ).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }

        val resolvedModelVersion = if (engineId == EnteFaceConstants.ENGINE_ID) {
            EnteFaceConstants.MODEL_VERSION
        } else {
            BuffaloLFaceEngine.MODEL_VERSION
        }
        val defaultDim = if (engineId == EnteFaceConstants.ENGINE_ID) {
            EnteFaceConstants.EMBEDDING_DIMENSION
        } else {
            BuffaloLFaceEngine.EMBEDDING_DIMENSION
        }
        val dim = rawEmbedding?.takeIf { it.isNotEmpty() }?.size ?: defaultDim
        val emb = if (rawEmbedding != null && rawEmbedding.isNotEmpty()) {
            FaceVectorMath.normalize(rawEmbedding)
        } else {
            FloatArray(dim)
        }

        val resolvedPersonId = targetPersonId?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
        var resolvedClusterId: String? = null
        var reusedExistingCluster = false

        db.beginTransaction()
        try {
            if (targetPersonId.isNullOrBlank()) {
                val pVals = ContentValues().apply {
                    put("id", resolvedPersonId)
                    put("name", newPersonName.trim().take(80))
                    put("cover_face_id", "$engineId#$mediaUri#$nextIndex")
                    put("cover_media_uri", mediaUri)
                    put("cover_face_index", nextIndex)
                    put("engine_id", engineId)
                    put("created_at", now)
                    put("updated_at", now)
                }
                db.insertWithOnConflict("people", null, pVals, SQLiteDatabase.CONFLICT_IGNORE)
            } else {
                db.rawQuery(
                    "SELECT id FROM clusters WHERE person_id=? AND engine_id=? ORDER BY face_count DESC LIMIT 1",
                    arrayOf(resolvedPersonId, engineId)
                ).use { c ->
                    if (c.moveToFirst()) {
                        resolvedClusterId = c.getString(0)
                        reusedExistingCluster = true
                    }
                }
            }

            val hasValidEmbedding = rawEmbedding != null && rawEmbedding.isNotEmpty() && rawEmbedding.all { it.isFinite() }
            if (resolvedClusterId == null) {
                resolvedClusterId = UUID.randomUUID().toString()
                val cVals = ContentValues().apply {
                    put("id", resolvedClusterId)
                    put("person_id", resolvedPersonId)
                    put("display_name", store.dbHelpers.getPersonName(db, resolvedPersonId))
                    put("centroid", if (hasValidEmbedding) FaceVectorMath.floatsToBytes(emb) else ByteArray(0))
                    put("embedding_dim", if (hasValidEmbedding) dim else 0)
                    put("engine_id", engineId)
                    put("model_version", resolvedModelVersion)
                    put("face_count", 1)
                    put("created_at", now)
                    put("updated_at", now)
                }
                db.insertWithOnConflict("clusters", null, cVals, SQLiteDatabase.CONFLICT_REPLACE)
            }

            val fVals = ContentValues().apply {
                put("media_uri", mediaUri)
                put("face_index", nextIndex)
                put("engine_id", engineId)
                put("face_id", "$engineId#$mediaUri#$nextIndex")
                put("cluster_id", resolvedClusterId)
                put("person_id", resolvedPersonId)
                put("embedding", FaceVectorMath.floatsToBytes(emb))
                put("model_version", resolvedModelVersion)
                put("embedding_dim", dim)
                put("box_left", safeLeft)
                put("box_top", safeTop)
                put("box_right", safeRight)
                put("box_bottom", safeBottom)
                put("detection_confidence", 1.0f)
                put("quality_score", 0.9f)
                put("created_at", now)
            }
            db.insertWithOnConflict("faces", null, fVals, SQLiteDatabase.CONFLICT_REPLACE)
            if (rawEmbedding != null && rawEmbedding.isNotEmpty()) {
                store.dbHelpers.recomputeCentroid(db, resolvedClusterId!!, engineId, resolvedModelVersion)
            } else if (reusedExistingCluster) {
                db.execSQL(
                    "UPDATE clusters SET face_count = (SELECT COUNT(*) FROM faces WHERE cluster_id = ?), updated_at = ? WHERE id = ?",
                    arrayOf<Any>(resolvedClusterId!!, now, resolvedClusterId!!)
                )
            }
            val totalMediaFaces = db.rawQuery(
                "SELECT COUNT(*) FROM faces WHERE media_uri=? AND engine_id=?",
                arrayOf(mediaUri, engineId)
            ).use { c -> if (c.moveToFirst()) c.getInt(0) else 1 }
            val idxUpdate = ContentValues().apply {
                put("face_count", totalMediaFaces)
                put("status", "done")
                putNull("error_message")
                put("indexed_at", now)
            }
            val updatedIndexed = db.update(
                "indexed_media",
                idxUpdate,
                "media_uri=? AND engine_id=?",
                arrayOf(mediaUri, engineId)
            )
            if (updatedIndexed == 0) {
                idxUpdate.put("media_uri", mediaUri)
                idxUpdate.put("engine_id", engineId)
                db.insertWithOnConflict("indexed_media", null, idxUpdate, SQLiteDatabase.CONFLICT_REPLACE)
            }
            store.dbHelpers.recordFeedback(
                db = db,
                type = "ASSIGN_FACE_TO_PERSON",
                sourceId = "$engineId#$mediaUri#$nextIndex",
                targetId = resolvedPersonId,
                notes = "manual_add_face",
                engineId = engineId
            )
            store.dbHelpers.syncGroupingFaceCountIfCompleted(db, engineId, listOf(resolvedModelVersion))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }

        store.cache.clearPeopleMemoryCache()
        FaceStoreEvents.scheduleNotifyAllUpdated()
        return@synchronized nextIndex to resolvedPersonId
    }

}
