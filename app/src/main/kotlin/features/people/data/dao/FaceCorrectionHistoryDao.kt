package com.amresalehin.emregallery.people.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.graphics.RectF
import org.json.JSONArray
import org.json.JSONObject

/**
 * Records user face/person corrections (rename, merge, remove, reassign) and supports
 * atomic undo with preview resolution.
 */
internal class FaceCorrectionHistoryDao(
    private val appContext: Context,
    private val readableDb: () -> SQLiteDatabase,
    private val writableDb: () -> SQLiteDatabase,
    private val cache: FaceClusterCache
) {
    fun recordCorrection(
        db: SQLiteDatabase,
        engineId: String,
        actionType: String,
        description: String,
        payload: String
    ) {
        db.insert(
            "correction_history",
            null,
            ContentValues().apply {
                put("engine_id", engineId)
                put("action_type", actionType)
                put("description", description)
                put("payload", payload)
                put("created_at", System.currentTimeMillis())
            }
        )
        // Correction history retained without an arbitrary 25-row trim.
    }

    private data class FacePreviewRef(
        val mediaUri: String,
        val faceIndex: Int,
        val bounds: RectF?
    )

    private fun resolveFacePreview(db: SQLiteDatabase, engineId: String, faceId: String?): FacePreviewRef? {
        if (faceId.isNullOrBlank()) return null
        val splitIdx = faceId.lastIndexOf('#')
        val parsedUri = if (splitIdx > 0) faceId.substring(0, splitIdx) else null
        val parsedIndex = if (splitIdx > 0) faceId.substring(splitIdx + 1).toIntOrNull() else null
        db.rawQuery(
            "SELECT media_uri, face_index, box_left, box_top, box_right, box_bottom FROM faces WHERE face_id = ? AND engine_id = ? LIMIT 1",
            arrayOf(faceId, engineId)
        ).use { c ->
            if (c.moveToFirst()) {
                val bounds = RectF(c.getFloat(2), c.getFloat(3), c.getFloat(4), c.getFloat(5))
                    .takeIf { it.width() > 0f && it.height() > 0f }
                return FacePreviewRef(c.getString(0), c.getInt(1), bounds)
            }
        }
        return if (parsedUri != null && parsedIndex != null) FacePreviewRef(parsedUri, parsedIndex, null) else null
    }

    private fun resolvePersonPreview(db: SQLiteDatabase, engineId: String, personId: String?): FacePreviewRef? {
        if (personId.isNullOrBlank()) return null
        db.rawQuery(
            """
            SELECT f.media_uri, f.face_index, f.box_left, f.box_top, f.box_right, f.box_bottom
            FROM people p
            JOIN faces f ON p.cover_face_id = f.face_id AND f.engine_id = p.engine_id
            JOIN face_clusters fc ON f.face_id = fc.face_id
            JOIN cluster_person cp ON fc.cluster_id = cp.cluster_id AND cp.person_id = p.person_id
            WHERE p.person_id = ? AND p.engine_id = ?
              AND p.cover_face_id IS NOT NULL AND p.cover_face_id != ''
              AND f.box_right > f.box_left AND f.box_bottom > f.box_top
            LIMIT 1
            """.trimIndent(),
            arrayOf(personId, engineId)
        ).use { c ->
            if (c.moveToFirst()) {
                val bounds = RectF(c.getFloat(2), c.getFloat(3), c.getFloat(4), c.getFloat(5))
                    .takeIf { it.width() > 0f && it.height() > 0f }
                return FacePreviewRef(c.getString(0), c.getInt(1), bounds)
            }
        }
        db.rawQuery(
            """
            SELECT f.media_uri, f.face_index, f.box_left, f.box_top, f.box_right, f.box_bottom
            FROM faces f
            JOIN face_clusters fc ON f.face_id = fc.face_id AND f.engine_id = fc.engine_id
            JOIN cluster_person cp ON fc.cluster_id = cp.cluster_id AND fc.engine_id = cp.engine_id
            WHERE cp.person_id = ? AND f.engine_id = ?
            ORDER BY f.is_sideways ASC, f.score DESC, f.blur DESC
            LIMIT 1
            """.trimIndent(),
            arrayOf(personId, engineId)
        ).use { c ->
            if (c.moveToFirst()) {
                val bounds = RectF(c.getFloat(2), c.getFloat(3), c.getFloat(4), c.getFloat(5))
                    .takeIf { it.width() > 0f && it.height() > 0f }
                return FacePreviewRef(c.getString(0), c.getInt(1), bounds)
            }
        }
        return null
    }

    private fun resolveClusterPreview(db: SQLiteDatabase, engineId: String, clusterId: String?): FacePreviewRef? {
        if (clusterId.isNullOrBlank()) return null
        val personId = db.rawQuery(
            "SELECT person_id FROM cluster_person WHERE cluster_id = ? AND engine_id = ? LIMIT 1",
            arrayOf(clusterId, engineId)
        ).use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getString(0) else null }
        resolvePersonPreview(db, engineId, personId)?.let { return it }
        db.rawQuery(
            """
            SELECT f.media_uri, f.face_index, f.box_left, f.box_top, f.box_right, f.box_bottom
            FROM faces f
            JOIN face_clusters fc ON f.face_id = fc.face_id AND f.engine_id = fc.engine_id
            WHERE fc.cluster_id = ? AND f.engine_id = ?
            ORDER BY f.is_sideways ASC, f.score DESC, f.blur DESC
            LIMIT 1
            """.trimIndent(),
            arrayOf(clusterId, engineId)
        ).use { c ->
            if (c.moveToFirst()) {
                val bounds = RectF(c.getFloat(2), c.getFloat(3), c.getFloat(4), c.getFloat(5))
                    .takeIf { it.width() > 0f && it.height() > 0f }
                return FacePreviewRef(c.getString(0), c.getInt(1), bounds)
            }
        }
        return null
    }

    fun latestCorrectionId(
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)
    ): Long? {
        return readableDb().rawQuery(
            "SELECT id FROM correction_history WHERE engine_id = ? ORDER BY id DESC LIMIT 1",
            arrayOf(engineId)
        ).use { cursor ->
            if (cursor.moveToFirst()) cursor.getLong(0) else null
        }
    }

    fun getRecentCorrections(
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext),
        limit: Int = 200
    ): List<CorrectionEntry> {
        val db = readableDb()
        val list = ArrayList<CorrectionEntry>()
        db.rawQuery(
            "SELECT id, action_type, description, created_at, payload FROM correction_history WHERE engine_id = ? ORDER BY id DESC LIMIT ?",
            arrayOf(engineId, limit.toString())
        ).use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                val actionType = c.getString(1)
                val description = c.getString(2)
                val createdAt = c.getLong(3)
                val payload = runCatching { JSONObject(c.getString(4)) }.getOrNull()
                var primary: FacePreviewRef? = null
                var secondary: FacePreviewRef? = null
                if (payload != null) {
                    when (actionType) {
                        "rename" -> {
                            primary = resolvePersonPreview(db, engineId, payload.optString("personId"))
                        }
                        "merge" -> {
                            val srcCover = if (payload.isNull("sourceCover")) null else payload.optString("sourceCover")
                            val movedArr = payload.optJSONArray("movedClusters")
                            val firstMovedCluster = if (movedArr != null && movedArr.length() > 0) movedArr.optString(0) else null
                            val srcPreview = resolveFacePreview(db, engineId, srcCover)
                                ?: resolvePersonPreview(db, engineId, payload.optString("sourcePersonId"))
                                ?: resolveClusterPreview(db, engineId, firstMovedCluster)
                            val dstPreview = resolvePersonPreview(db, engineId, payload.optString("targetPersonId"))
                            if (srcPreview != null && dstPreview != null &&
                                (srcPreview.mediaUri != dstPreview.mediaUri || srcPreview.faceIndex != dstPreview.faceIndex)
                            ) {
                                primary = srcPreview
                                secondary = dstPreview
                            } else {
                                primary = dstPreview ?: srcPreview
                            }
                        }
                        "remove_face" -> {
                            primary = resolveFacePreview(db, engineId, payload.optString("faceId"))
                                ?: resolvePersonPreview(db, engineId, payload.optString("newPersonId"))
                        }
                        "assign_face" -> {
                            primary = resolveFacePreview(db, engineId, payload.optString("faceId"))
                            val targetPreview = resolveClusterPreview(db, engineId, payload.optString("newCluster"))
                            if (primary == null) {
                                primary = targetPreview
                            } else if (targetPreview != null &&
                                (targetPreview.mediaUri != primary.mediaUri || targetPreview.faceIndex != primary.faceIndex)
                            ) {
                                secondary = targetPreview
                            }
                        }
                    }
                }
                list.add(
                    CorrectionEntry(
                        id = id,
                        actionType = actionType,
                        description = description,
                        createdAt = createdAt,
                        engineId = engineId,
                        previewMediaUri = primary?.mediaUri,
                        previewFaceIndex = primary?.faceIndex,
                        previewBounds = primary?.bounds,
                        secondaryPreviewMediaUri = secondary?.mediaUri,
                        secondaryPreviewFaceIndex = secondary?.faceIndex,
                        secondaryPreviewBounds = secondary?.bounds
                    )
                )
            }
        }
        return list
    }

    private data class RawCorrectionRow(
        val id: Long,
        val actionType: String,
        val description: String,
        val payload: JSONObject
    )

    private fun extractCorrectionEntities(actionType: String, payload: JSONObject): Set<String> {
        val refs = HashSet<String>()
        fun addIfPresent(prefix: String, key: String) {
            val v = payload.optString(key, "")
            if (v.isNotBlank()) refs.add("$prefix:$v")
        }
        when (actionType) {
            "rename" -> addIfPresent("p", "personId")
            "merge" -> {
                addIfPresent("p", "sourcePersonId")
                addIfPresent("p", "targetPersonId")
                val arr = payload.optJSONArray("movedClusters")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val cid = arr.optString(i, "")
                        if (cid.isNotBlank()) refs.add("c:$cid")
                    }
                }
            }
            "remove_face" -> {
                addIfPresent("f", "faceId")
                addIfPresent("c", "oldCluster")
                addIfPresent("c", "newCluster")
                addIfPresent("p", "newPersonId")
            }
            "assign_face" -> {
                addIfPresent("f", "faceId")
                addIfPresent("c", "oldCluster")
                addIfPresent("c", "newCluster")
            }
        }
        return refs
    }

    private fun applyCorrectionUndoRow(db: SQLiteDatabase, engineId: String, row: RawCorrectionRow) {
        val payload = row.payload
        when (row.actionType) {
            "rename" -> {
                val personId = payload.getString("personId")
                val oldName = payload.getString("oldName")
                db.update(
                    "people",
                    ContentValues().apply {
                        put("display_name", oldName)
                        put("updated_at", System.currentTimeMillis())
                    },
                    "person_id = ?",
                    arrayOf(personId)
                )
            }
            "merge" -> {
                val sourcePersonId = payload.getString("sourcePersonId")
                val srcName = payload.optString("sourceName", "")
                val srcHidden = payload.optInt("sourceHidden", 0)
                val srcPinned = payload.optInt("sourcePinned", 0)
                val srcMe = payload.optInt("sourceMe", 0)
                val srcCover = if (payload.isNull("sourceCover")) null else payload.optString("sourceCover")
                val clusters = payload.optJSONArray("movedClusters") ?: JSONArray()
                db.insertWithOnConflict(
                    "people",
                    null,
                    ContentValues().apply {
                        put("person_id", sourcePersonId)
                        put("engine_id", engineId)
                        put("display_name", srcName)
                        put("is_hidden", srcHidden)
                        put("is_pinned", srcPinned)
                        put("is_me", srcMe)
                        if (srcCover != null) put("cover_face_id", srcCover)
                        put("updated_at", System.currentTimeMillis())
                    },
                    SQLiteDatabase.CONFLICT_REPLACE
                )
                for (i in 0 until clusters.length()) {
                    val cid = clusters.getString(i)
                    db.update(
                        "cluster_person",
                        ContentValues().apply { put("person_id", sourcePersonId) },
                        "cluster_id = ?",
                        arrayOf(cid)
                    )
                }
            }
            "remove_face" -> {
                val faceId = payload.getString("faceId")
                val oldCluster = payload.getString("oldCluster")
                val newCluster = payload.getString("newCluster")
                val newPersonId = payload.getString("newPersonId")
                db.insertWithOnConflict(
                    "face_clusters",
                    null,
                    ContentValues().apply {
                        put("face_id", faceId)
                        put("cluster_id", oldCluster)
                        put("engine_id", engineId)
                    },
                    SQLiteDatabase.CONFLICT_REPLACE
                )
                db.delete("not_person_feedback", "face_id = ? AND cluster_id = ?", arrayOf(faceId, oldCluster))
                db.delete("cluster_person", "cluster_id = ? AND person_id = ?", arrayOf(newCluster, newPersonId))
                db.delete("people", "person_id = ?", arrayOf(newPersonId))
            }
            "assign_face" -> {
                val faceId = payload.getString("faceId")
                val oldCluster = payload.getString("oldCluster")
                db.insertWithOnConflict(
                    "face_clusters",
                    null,
                    ContentValues().apply {
                        put("face_id", faceId)
                        put("cluster_id", oldCluster)
                        put("engine_id", engineId)
                    },
                    SQLiteDatabase.CONFLICT_REPLACE
                )
            }
        }
        db.delete("correction_history", "id = ?", arrayOf(row.id.toString()))
    }

    fun undoLastCorrection(engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)): String? {
        val latestId = readableDb().rawQuery(
            "SELECT id FROM correction_history WHERE engine_id = ? ORDER BY id DESC LIMIT 1",
            arrayOf(engineId)
        ).use { c -> if (c.moveToFirst()) c.getLong(0) else null } ?: return null
        return undoCorrection(latestId, engineId)
    }

    fun undoCorrection(
        correctionId: Long,
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)
    ): String? {
        val db = writableDb()
        val candidateRows = ArrayList<RawCorrectionRow>()
        db.rawQuery(
            "SELECT id, action_type, description, payload FROM correction_history WHERE engine_id = ? AND id >= ? ORDER BY id ASC",
            arrayOf(engineId, correctionId.toString())
        ).use { c ->
            while (c.moveToNext()) {
                val payload = runCatching { JSONObject(c.getString(3)) }.getOrNull() ?: continue
                candidateRows.add(RawCorrectionRow(c.getLong(0), c.getString(1), c.getString(2), payload))
            }
        }
        val target = candidateRows.firstOrNull { it.id == correctionId } ?: return null

        // Collect the target plus any newer edits that touch the same people, clusters, or faces
        // (transitively) so reverting an older entry never leaves orphaned clusters or broken references.
        val touched = HashSet<String>(extractCorrectionEntities(target.actionType, target.payload))
        val toUndoAsc = ArrayList<RawCorrectionRow>()
        toUndoAsc.add(target)
        for (row in candidateRows) {
            if (row.id <= target.id) continue
            val rowEntities = extractCorrectionEntities(row.actionType, row.payload)
            if (rowEntities.any { it in touched }) {
                toUndoAsc.add(row)
                touched.addAll(rowEntities)
            }
        }

        db.beginTransaction()
        try {
            for (row in toUndoAsc.asReversed()) {
                applyCorrectionUndoRow(db, engineId, row)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        cache.invalidateCaches(engineId)
        FaceStoreEvents.notifyAllUpdated()
        val extraCount = toUndoAsc.size - 1
        return if (extraCount > 0) {
            "Undid: ${target.description} (+$extraCount dependent)"
        } else {
            "Undid: ${target.description}"
        }
    }

    // ---- "Me" Self-Identity Anchor, Relationship Graph & Fact Memory ----

}
