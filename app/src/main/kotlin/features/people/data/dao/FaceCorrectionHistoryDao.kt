package com.amresalehin.emre.people.data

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
        cache.recentCorrectionsCacheByEngine.remove(engineId)
        // Correction history retained without an arbitrary trim.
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

    fun getCachedRecentCorrections(
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)
    ): List<CorrectionEntry>? {
        val currentVersion = FaceStoreEvents.currentPeopleVersion()
        val cached = cache.recentCorrectionsCacheByEngine[engineId]
        return if (cached != null && cached.first == currentVersion) cached.second else null
    }

    fun getRecentCorrections(
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext),
        limit: Int = Int.MAX_VALUE
    ): List<CorrectionEntry> {
        val currentVersion = FaceStoreEvents.currentPeopleVersion()
        val cached = cache.recentCorrectionsCacheByEngine[engineId]
        if (cached != null && cached.first == currentVersion) {
            return if (limit in 1 until cached.second.size) cached.second.take(limit) else cached.second
        }

        val db = readableDb()
        data class ParsedRow(
            val id: Long,
            val actionType: String,
            val description: String,
            val createdAt: Long,
            val payload: JSONObject?
        )

        val rows = ArrayList<ParsedRow>()
        val sql = if (limit in 1 until Int.MAX_VALUE) {
            "SELECT id, action_type, description, created_at, payload FROM correction_history WHERE engine_id = ? ORDER BY id DESC LIMIT ?"
        } else {
            "SELECT id, action_type, description, created_at, payload FROM correction_history WHERE engine_id = ? ORDER BY id DESC"
        }
        val args = if (limit in 1 until Int.MAX_VALUE) {
            arrayOf(engineId, limit.toString())
        } else {
            arrayOf(engineId)
        }
        db.rawQuery(sql, args).use { c ->
            while (c.moveToNext()) {
                val payload = runCatching { JSONObject(c.getString(4)) }.getOrNull()
                rows.add(
                    ParsedRow(
                        id = c.getLong(0),
                        actionType = c.getString(1),
                        description = c.getString(2),
                        createdAt = c.getLong(3),
                        payload = payload
                    )
                )
            }
        }
        if (rows.isEmpty()) {
            if (limit == Int.MAX_VALUE) {
                cache.recentCorrectionsCacheByEngine[engineId] = currentVersion to emptyList()
            }
            return emptyList()
        }

        // Collect all referenced entity IDs in one pass
        val neededFaceIds = LinkedHashSet<String>()
        val neededPersonIds = LinkedHashSet<String>()
        val neededClusterIds = LinkedHashSet<String>()

        for (r in rows) {
            val payload = r.payload ?: continue
            when (r.actionType) {
                "rename" -> {
                    payload.optString("personId").takeIf { it.isNotBlank() }?.let { neededPersonIds.add(it) }
                }
                "merge" -> {
                    if (!payload.isNull("sourceCover")) {
                        payload.optString("sourceCover").takeIf { it.isNotBlank() }?.let { neededFaceIds.add(it) }
                    }
                    payload.optString("sourcePersonId").takeIf { it.isNotBlank() }?.let { neededPersonIds.add(it) }
                    payload.optString("targetPersonId").takeIf { it.isNotBlank() }?.let { neededPersonIds.add(it) }
                    val movedArr = payload.optJSONArray("movedClusters")
                    if (movedArr != null && movedArr.length() > 0) {
                        movedArr.optString(0).takeIf { it.isNotBlank() }?.let { neededClusterIds.add(it) }
                    }
                }
                "remove_face" -> {
                    payload.optString("faceId").takeIf { it.isNotBlank() }?.let { neededFaceIds.add(it) }
                    payload.optString("newPersonId").takeIf { it.isNotBlank() }?.let { neededPersonIds.add(it) }
                    payload.optString("oldPersonId").takeIf { it.isNotBlank() }?.let { neededPersonIds.add(it) }
                }
                "assign_face" -> {
                    payload.optString("faceId").takeIf { it.isNotBlank() }?.let { neededFaceIds.add(it) }
                    payload.optString("newCluster").takeIf { it.isNotBlank() }?.let { neededClusterIds.add(it) }
                    payload.optString("targetPersonId").takeIf { it.isNotBlank() }?.let { neededPersonIds.add(it) }
                }
            }
        }

        // 1. Seed person previews from already-warm RAM visible people cache (zero SQLite cost)
        val personPreviewMap = HashMap<String, FacePreviewRef>(neededPersonIds.size * 2)
        cache.visibleCacheByEngine[engineId]?.third?.forEach { p ->
            if (p.id in neededPersonIds && p.portraitUri != null && p.portraitFaceIndex != null) {
                personPreviewMap[p.id] = FacePreviewRef(p.portraitUri, p.portraitFaceIndex, p.portraitBounds)
            }
        }

        // 2. Batch-map clusterId -> personId
        val clusterToPerson = HashMap<String, String>(neededClusterIds.size * 2)
        if (neededClusterIds.isNotEmpty()) {
            for (chunk in neededClusterIds.chunked(200)) {
                val ph = chunk.joinToString(",") { "?" }
                val qArgs = Array(chunk.size + 1) { if (it == 0) engineId else chunk[it - 1] }
                db.rawQuery(
                    "SELECT cluster_id, person_id FROM cluster_person WHERE engine_id = ? AND cluster_id IN ($ph)",
                    qArgs
                ).use { c ->
                    while (c.moveToNext()) {
                        val cid = c.getString(0) ?: continue
                        val pid = if (c.isNull(1)) null else c.getString(1)
                        if (!pid.isNullOrBlank()) {
                            clusterToPerson[cid] = pid
                            if (pid !in personPreviewMap) neededPersonIds.add(pid)
                        }
                    }
                }
            }
            // Check RAM cache again for newly discovered personIds from clusters
            cache.visibleCacheByEngine[engineId]?.third?.forEach { p ->
                if (p.id in neededPersonIds && p.id !in personPreviewMap && p.portraitUri != null && p.portraitFaceIndex != null) {
                    personPreviewMap[p.id] = FacePreviewRef(p.portraitUri, p.portraitFaceIndex, p.portraitBounds)
                }
            }
        }

        // 3. Batch-resolve remaining person cover_face_ids from people table
        val unresolvedPersons = neededPersonIds.filter { it !in personPreviewMap }
        val personCoverFaceId = HashMap<String, String>(unresolvedPersons.size * 2)
        if (unresolvedPersons.isNotEmpty()) {
            for (chunk in unresolvedPersons.chunked(200)) {
                val ph = chunk.joinToString(",") { "?" }
                val qArgs = Array(chunk.size + 1) { if (it == 0) engineId else chunk[it - 1] }
                db.rawQuery(
                    "SELECT person_id, cover_face_id FROM people WHERE engine_id = ? AND person_id IN ($ph) AND cover_face_id IS NOT NULL AND cover_face_id != ''",
                    qArgs
                ).use { c ->
                    while (c.moveToNext()) {
                        val pid = c.getString(0) ?: continue
                        val fid = c.getString(1) ?: continue
                        personCoverFaceId[pid] = fid
                        neededFaceIds.add(fid)
                    }
                }
            }
        }

        // 4. Batch-resolve all face_ids in chunked IN (...) queries
        val facePreviewMap = HashMap<String, FacePreviewRef>(neededFaceIds.size * 2)
        if (neededFaceIds.isNotEmpty()) {
            for (chunk in neededFaceIds.chunked(200)) {
                val ph = chunk.joinToString(",") { "?" }
                val qArgs = Array(chunk.size + 1) { if (it == 0) engineId else chunk[it - 1] }
                db.rawQuery(
                    "SELECT face_id, media_uri, face_index, box_left, box_top, box_right, box_bottom FROM faces WHERE engine_id = ? AND face_id IN ($ph)",
                    qArgs
                ).use { c ->
                    while (c.moveToNext()) {
                        val fid = c.getString(0) ?: continue
                        val bounds = RectF(c.getFloat(3), c.getFloat(4), c.getFloat(5), c.getFloat(6))
                            .takeIf { it.width() > 0f && it.height() > 0f }
                        facePreviewMap[fid] = FacePreviewRef(c.getString(1), c.getInt(2), bounds)
                    }
                }
            }
        }
        for ((pid, fid) in personCoverFaceId) {
            facePreviewMap[fid]?.let { personPreviewMap[pid] = it }
        }

        // 5. Single batched fallback for any still-unresolved persons (no per-row ORDER BY!)
        val stillMissingPersons = neededPersonIds.filter { it !in personPreviewMap }
        if (stillMissingPersons.isNotEmpty()) {
            for (chunk in stillMissingPersons.chunked(200)) {
                val ph = chunk.joinToString(",") { "?" }
                val qArgs = Array(chunk.size + 1) { if (it == 0) engineId else chunk[it - 1] }
                db.rawQuery(
                    """
                    SELECT cp.person_id, f.media_uri, f.face_index, f.box_left, f.box_top, f.box_right, f.box_bottom
                    FROM cluster_person cp
                    JOIN face_clusters fc ON cp.cluster_id = fc.cluster_id AND fc.engine_id = cp.engine_id
                    JOIN faces f ON fc.face_id = f.face_id AND f.engine_id = cp.engine_id
                    WHERE cp.engine_id = ? AND cp.person_id IN ($ph)
                    GROUP BY cp.person_id
                    """.trimIndent(),
                    qArgs
                ).use { c ->
                    while (c.moveToNext()) {
                        val pid = c.getString(0) ?: continue
                        if (pid in personPreviewMap) continue
                        val bounds = RectF(c.getFloat(3), c.getFloat(4), c.getFloat(5), c.getFloat(6))
                            .takeIf { it.width() > 0f && it.height() > 0f }
                        personPreviewMap[pid] = FacePreviewRef(c.getString(1), c.getInt(2), bounds)
                    }
                }
            }
        }

        // 6. Single batched fallback for any clusters not mapped to a resolved person
        val clusterPreviewMap = HashMap<String, FacePreviewRef>(neededClusterIds.size * 2)
        val missingClusters = neededClusterIds.filter { cid ->
            val pid = clusterToPerson[cid]
            val pRef = pid?.let { personPreviewMap[it] }
            if (pRef != null) {
                clusterPreviewMap[cid] = pRef
                false
            } else {
                true
            }
        }
        if (missingClusters.isNotEmpty()) {
            for (chunk in missingClusters.chunked(200)) {
                val ph = chunk.joinToString(",") { "?" }
                val qArgs = Array(chunk.size + 1) { if (it == 0) engineId else chunk[it - 1] }
                db.rawQuery(
                    """
                    SELECT fc.cluster_id, f.media_uri, f.face_index, f.box_left, f.box_top, f.box_right, f.box_bottom
                    FROM face_clusters fc
                    JOIN faces f ON fc.face_id = f.face_id AND f.engine_id = fc.engine_id
                    WHERE fc.engine_id = ? AND fc.cluster_id IN ($ph)
                    GROUP BY fc.cluster_id
                    """.trimIndent(),
                    qArgs
                ).use { c ->
                    while (c.moveToNext()) {
                        val cid = c.getString(0) ?: continue
                        if (cid in clusterPreviewMap) continue
                        val bounds = RectF(c.getFloat(3), c.getFloat(4), c.getFloat(5), c.getFloat(6))
                            .takeIf { it.width() > 0f && it.height() > 0f }
                        clusterPreviewMap[cid] = FacePreviewRef(c.getString(1), c.getInt(2), bounds)
                    }
                }
            }
        }

        fun lookupFace(faceId: String?): FacePreviewRef? {
            if (faceId.isNullOrBlank()) return null
            facePreviewMap[faceId]?.let { return it }
            val splitIdx = faceId.lastIndexOf('#')
            if (splitIdx > 0) {
                val uri = faceId.substring(0, splitIdx)
                val idx = faceId.substring(splitIdx + 1).toIntOrNull()
                if (idx != null) return FacePreviewRef(uri, idx, null)
            }
            return null
        }

        val list = ArrayList<CorrectionEntry>(rows.size)
        for (r in rows) {
            val payload = r.payload
            var primary: FacePreviewRef? = null
            var secondary: FacePreviewRef? = null
            var primaryPid: String? = null
            var secondaryPid: String? = null
            if (payload != null) {
                when (r.actionType) {
                    "rename" -> {
                        val pid = payload.optString("personId").takeIf { it.isNotBlank() }
                        primaryPid = pid
                        primary = pid?.let { personPreviewMap[it] }
                    }
                    "merge" -> {
                        val srcCover = if (payload.isNull("sourceCover")) null else payload.optString("sourceCover")
                        val movedArr = payload.optJSONArray("movedClusters")
                        val firstMovedCluster = if (movedArr != null && movedArr.length() > 0) movedArr.optString(0) else null
                        val srcPid = payload.optString("sourcePersonId").takeIf { it.isNotBlank() }
                        val dstPid = payload.optString("targetPersonId").takeIf { it.isNotBlank() }
                        primaryPid = dstPid ?: srcPid
                        secondaryPid = if (dstPid != null && srcPid != dstPid) srcPid else null
                        val srcPreview = lookupFace(srcCover)
                            ?: srcPid?.let { personPreviewMap[it] }
                            ?: firstMovedCluster?.let { clusterPreviewMap[it] }
                        val dstPreview = dstPid?.let { personPreviewMap[it] }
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
                        val newPid = payload.optString("newPersonId").takeIf { it.isNotBlank() }
                        val oldPid = payload.optString("oldPersonId").takeIf { it.isNotBlank() }
                        primaryPid = newPid ?: oldPid
                        secondaryPid = if (newPid != null && oldPid != newPid) oldPid else null
                        primary = lookupFace(payload.optString("faceId"))
                            ?: newPid?.let { personPreviewMap[it] }
                    }
                    "assign_face" -> {
                        val newCluster = payload.optString("newCluster").takeIf { it.isNotBlank() }
                        val targetPid = payload.optString("targetPersonId").takeIf { it.isNotBlank() }
                            ?: newCluster?.let { clusterToPerson[it] }
                        primaryPid = targetPid
                        primary = lookupFace(payload.optString("faceId"))
                        val targetPreview = targetPid?.let { personPreviewMap[it] }
                            ?: newCluster?.let { clusterPreviewMap[it] }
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
                    id = r.id,
                    actionType = r.actionType,
                    description = r.description,
                    createdAt = r.createdAt,
                    engineId = engineId,
                    previewMediaUri = primary?.mediaUri,
                    previewFaceIndex = primary?.faceIndex,
                    previewBounds = primary?.bounds,
                    secondaryPreviewMediaUri = secondary?.mediaUri,
                    secondaryPreviewFaceIndex = secondary?.faceIndex,
                    secondaryPreviewBounds = secondary?.bounds,
                    primaryPersonId = primaryPid,
                    secondaryPersonId = secondaryPid
                )
            )
        }

        if (limit == Int.MAX_VALUE && FaceStoreEvents.currentPeopleVersion() == currentVersion) {
            cache.recentCorrectionsCacheByEngine[engineId] = currentVersion to list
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
