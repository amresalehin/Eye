package com.amresalehin.emre.people.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.amresalehin.emre.gallery.map.PhotoMapLocationCache
import com.amresalehin.emre.people.engine.FaceClustering
import com.amresalehin.emre.people.engine.InlineFaceAssigner
import com.amresalehin.emre.people.engine.RawFaceDetection
import com.amresalehin.emre.people.engine.YoloFaceConstants
import com.amresalehin.emre.people.engine.YoloFacePipeline
import java.util.UUID

/**
 * Handles face detection ingestion, media deletion/rescan state, incremental/full clustering,
 * and indexing status snapshots.
 */
internal class FaceIngestionDao(
    private val appContext: Context,
    private val readableDb: () -> SQLiteDatabase,
    private val writableDb: () -> SQLiteDatabase,
    private val cache: FaceClusterCache,
    private val queryDao: FacePeopleQueryDao
) {
    fun replaceFacesForMedia(
        mediaUri: String,
        detections: List<RawFaceDetection>,
        creationTimeMs: Long = System.currentTimeMillis(),
        engineId: String = YoloFaceConstants.ENGINE_ID,
        modelVersion: String = YoloFaceConstants.MODEL_VERSION
    ) {
        val db = writableDb()
        db.beginTransaction()
        try {
            db.execSQL(
                "UPDATE people SET cover_face_id = NULL WHERE engine_id = ? AND cover_face_id IN (SELECT face_id FROM faces WHERE media_uri = ? AND engine_id = ?)",
                arrayOf(engineId, mediaUri, engineId)
            )
            db.execSQL(
                "DELETE FROM face_clusters WHERE face_id IN (SELECT face_id FROM faces WHERE media_uri = ? AND engine_id = ?)",
                arrayOf(mediaUri, engineId)
            )
            db.delete("faces", "media_uri = ? AND engine_id = ?", arrayOf(mediaUri, engineId))

            detections.forEachIndexed { idx, det ->
                val faceId = faceKey(engineId, mediaUri, idx)
                val cv = ContentValues().apply {
                    put("face_id", faceId)
                    put("engine_id", engineId)
                    put("media_uri", mediaUri)
                    put("face_index", idx)
                    put("box_left", det.left)
                    put("box_top", det.top)
                    put("box_right", det.right)
                    put("box_bottom", det.bottom)
                    put("embedding", FaceClusterStore.encodeFloatArray(det.embedding))
                    put("score", det.score)
                    put("blur", det.blurValue)
                    put("is_sideways", if (det.isSideways) 1 else 0)
                    put("creation_time", creationTimeMs)
                    put("model_version", modelVersion)
                }
                db.insertWithOnConflict("faces", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            }

            val idxCv = ContentValues().apply {
                put("media_uri", mediaUri)
                put("engine_id", engineId)
                put("status", "DONE")
                put("face_count", detections.size)
                putNull("error_message")
                put("indexed_at", System.currentTimeMillis())
            }
            db.insertWithOnConflict("indexed_media", null, idxCv, SQLiteDatabase.CONFLICT_REPLACE)
            setFaceMeta(db, metaKey(engineId, FACE_KEY_GROUPING_DIRTY), "1")
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        cache.invalidateCaches(engineId)
        FaceStoreEvents.notifyMediaUpdated()
    }

    /**
     * Commits a batch of scanned media items and their face detections in a single SQLite
     * transaction, eliminating per-photo fsync and UI cache-invalidation overhead.
     */
    fun replaceFacesForMediaBatch(
        entries: List<FaceClusterStore.MediaFacesBatchEntry>,
        engineId: String = YoloFaceConstants.ENGINE_ID,
        modelVersion: String = YoloFaceConstants.MODEL_VERSION
    ) {
        if (entries.isEmpty()) return
        val db = writableDb()
        val nowMs = System.currentTimeMillis()
        db.beginTransaction()
        try {
            val clearCoverStmt = db.compileStatement(
                "UPDATE people SET cover_face_id = NULL WHERE engine_id = ? AND cover_face_id IN (SELECT face_id FROM faces WHERE media_uri = ? AND engine_id = ?)"
            )
            val delClusterStmt = db.compileStatement(
                "DELETE FROM face_clusters WHERE face_id IN (SELECT face_id FROM faces WHERE media_uri = ? AND engine_id = ?)"
            )
            val delFacesStmt = db.compileStatement(
                "DELETE FROM faces WHERE media_uri = ? AND engine_id = ?"
            )
            val insFaceStmt = db.compileStatement(
                "INSERT OR REPLACE INTO faces (face_id, engine_id, media_uri, face_index, box_left, box_top, box_right, box_bottom, embedding, score, blur, is_sideways, creation_time, model_version) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)"
            )
            val insIdxStmt = db.compileStatement(
                "INSERT OR REPLACE INTO indexed_media (media_uri, engine_id, status, face_count, error_message, indexed_at) VALUES (?, ?, 'DONE', ?, NULL, ?)"
            )
            try {
                for (entry in entries) {
                    val mediaUri = entry.mediaUri
                    clearCoverStmt.bindString(1, engineId)
                    clearCoverStmt.bindString(2, mediaUri)
                    clearCoverStmt.bindString(3, engineId)
                    clearCoverStmt.executeUpdateDelete()

                    delClusterStmt.bindString(1, mediaUri)
                    delClusterStmt.bindString(2, engineId)
                    delClusterStmt.executeUpdateDelete()

                    delFacesStmt.bindString(1, mediaUri)
                    delFacesStmt.bindString(2, engineId)
                    delFacesStmt.executeUpdateDelete()

                    val dets = entry.detections
                    for (idx in dets.indices) {
                        val det = dets[idx]
                        insFaceStmt.bindString(1, faceKey(engineId, mediaUri, idx))
                        insFaceStmt.bindString(2, engineId)
                        insFaceStmt.bindString(3, mediaUri)
                        insFaceStmt.bindLong(4, idx.toLong())
                        insFaceStmt.bindDouble(5, det.left.toDouble())
                        insFaceStmt.bindDouble(6, det.top.toDouble())
                        insFaceStmt.bindDouble(7, det.right.toDouble())
                        insFaceStmt.bindDouble(8, det.bottom.toDouble())
                        insFaceStmt.bindBlob(9, FaceClusterStore.encodeFloatArray(det.embedding))
                        insFaceStmt.bindDouble(10, det.score.toDouble())
                        insFaceStmt.bindDouble(11, det.blurValue.toDouble())
                        insFaceStmt.bindLong(12, if (det.isSideways) 1L else 0L)
                        insFaceStmt.bindLong(13, entry.creationTimeMs)
                        insFaceStmt.bindString(14, modelVersion)
                        insFaceStmt.executeInsert()
                    }

                    insIdxStmt.bindString(1, mediaUri)
                    insIdxStmt.bindString(2, engineId)
                    insIdxStmt.bindLong(3, dets.size.toLong())
                    insIdxStmt.bindLong(4, nowMs)
                    insIdxStmt.executeInsert()
                }
            } finally {
                clearCoverStmt.close()
                delClusterStmt.close()
                delFacesStmt.close()
                insFaceStmt.close()
                insIdxStmt.close()
            }
            setFaceMeta(db, metaKey(engineId, FACE_KEY_GROUPING_DIRTY), "1")
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        cache.invalidateCaches(engineId)
        FaceStoreEvents.notifyMediaUpdated()
    }

    /**
     * Loads lightweight cluster centroids for [InlineFaceAssigner] directly from `cluster_summary`
     * without scanning the `faces` table, `media_uri` sets, or GPS caches.
     *
     * Always includes all established/locked clusters (`count >= 2` or named/pinned/hidden/me)
     * plus all singletons (uncapped; ~540 B per cluster in packed Int8 + SimHash64).
     */
    fun loadInlineAssignerSeeds(
        engineId: String = YoloFaceConstants.ENGINE_ID
    ): List<InlineFaceAssigner.ClusterSeed> {
        val seeds = ArrayList<InlineFaceAssigner.ClusterSeed>()
        val sql = """
            SELECT cs.cluster_id, cs.avg, cs.count, cp.person_id,
                   CASE WHEN (
                       COALESCE(p.display_name, '') != '' OR COALESCE(p.is_hidden, 0) = 1
                       OR COALESCE(p.is_pinned, 0) = 1 OR COALESCE(p.is_me, 0) = 1
                   ) THEN 1 ELSE 0 END AS is_locked
            FROM cluster_summary cs
            LEFT JOIN cluster_person cp ON cs.cluster_id = cp.cluster_id AND cp.engine_id = cs.engine_id
            LEFT JOIN people p ON cp.person_id = p.person_id AND p.engine_id = cp.engine_id
            WHERE cs.engine_id = ?
            ORDER BY is_locked DESC, cs.count DESC, cs.rowid DESC
        """.trimIndent()
        readableDb().rawQuery(sql, arrayOf(engineId)).use { c ->
            while (c.moveToNext()) {
                val cid = c.getString(0) ?: continue
                val count = c.getInt(2)
                val isLocked = c.getInt(4) != 0
                val mean = FaceClusterStore.decodeFloatArray(c.getBlob(1))
                if (mean.isEmpty()) continue
                seeds.add(
                    InlineFaceAssigner.ClusterSeed(
                        clusterId = cid,
                        mean = mean,
                        count = count,
                        personId = c.getString(3),
                        isLocked = isLocked
                    )
                )
            }
        }
        return seeds
    }

    /**
     * Commits a batch of newly detected faces together with their inline cluster assignments,
     * dirty `cluster_summary` updates, new `people`/`cluster_person` links, and any dirty-only
     * micro-merges in a single SQLite transaction—eliminating separate clustering passes.
     */
    fun commitInlineAssignedBatch(
        entries: List<FaceClusterStore.MediaFacesBatchEntry>,
        dirtySummaries: List<InlineFaceAssigner.DirtyClusterSummary>,
        merges: List<InlineFaceAssigner.ClusterMerge> = emptyList(),
        engineId: String = YoloFaceConstants.ENGINE_ID,
        modelVersion: String = YoloFaceConstants.MODEL_VERSION,
        hasDeferredBorderFaces: Boolean = false
    ) {
        if (entries.isEmpty() && dirtySummaries.isEmpty() && merges.isEmpty()) return
        val db = writableDb()
        val nowMs = System.currentTimeMillis()
        db.beginTransaction()
        try {
            val assignedClusterIds = HashSet<String>()
            if (entries.isNotEmpty()) {
                val clearCoverStmt = db.compileStatement(
                    "UPDATE people SET cover_face_id = NULL WHERE engine_id = ? AND cover_face_id IN (SELECT face_id FROM faces WHERE media_uri = ? AND engine_id = ?)"
                )
                val delClusterStmt = db.compileStatement(
                    "DELETE FROM face_clusters WHERE face_id IN (SELECT face_id FROM faces WHERE media_uri = ? AND engine_id = ?)"
                )
                val delFacesStmt = db.compileStatement(
                    "DELETE FROM faces WHERE media_uri = ? AND engine_id = ?"
                )
                val insFaceStmt = db.compileStatement(
                    "INSERT OR REPLACE INTO faces (face_id, engine_id, media_uri, face_index, box_left, box_top, box_right, box_bottom, embedding, score, blur, is_sideways, creation_time, model_version) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)"
                )
                val insFaceClusterStmt = db.compileStatement(
                    "INSERT OR REPLACE INTO face_clusters (face_id, cluster_id, engine_id) VALUES (?, ?, ?)"
                )
                val insIdxStmt = db.compileStatement(
                    "INSERT OR REPLACE INTO indexed_media (media_uri, engine_id, status, face_count, error_message, indexed_at) VALUES (?, ?, 'DONE', ?, NULL, ?)"
                )
                try {
                    for (entry in entries) {
                        val mediaUri = entry.mediaUri
                        clearCoverStmt.bindString(1, engineId)
                        clearCoverStmt.bindString(2, mediaUri)
                        clearCoverStmt.bindString(3, engineId)
                        clearCoverStmt.executeUpdateDelete()

                        delClusterStmt.bindString(1, mediaUri)
                        delClusterStmt.bindString(2, engineId)
                        delClusterStmt.executeUpdateDelete()

                        delFacesStmt.bindString(1, mediaUri)
                        delFacesStmt.bindString(2, engineId)
                        delFacesStmt.executeUpdateDelete()

                        val dets = entry.detections
                        for (idx in dets.indices) {
                            val det = dets[idx]
                            val fid = faceKey(engineId, mediaUri, idx)
                            insFaceStmt.bindString(1, fid)
                            insFaceStmt.bindString(2, engineId)
                            insFaceStmt.bindString(3, mediaUri)
                            insFaceStmt.bindLong(4, idx.toLong())
                            insFaceStmt.bindDouble(5, det.left.toDouble())
                            insFaceStmt.bindDouble(6, det.top.toDouble())
                            insFaceStmt.bindDouble(7, det.right.toDouble())
                            insFaceStmt.bindDouble(8, det.bottom.toDouble())
                            insFaceStmt.bindBlob(9, FaceClusterStore.encodeFloatArray(det.embedding))
                            insFaceStmt.bindDouble(10, det.score.toDouble())
                            insFaceStmt.bindDouble(11, det.blurValue.toDouble())
                            insFaceStmt.bindLong(12, if (det.isSideways) 1L else 0L)
                            insFaceStmt.bindLong(13, entry.creationTimeMs)
                            insFaceStmt.bindString(14, modelVersion)
                            insFaceStmt.executeInsert()

                            val cid = entry.assignedClusterIds.getOrNull(idx)
                            if (!cid.isNullOrBlank()) {
                                insFaceClusterStmt.bindString(1, fid)
                                insFaceClusterStmt.bindString(2, cid)
                                insFaceClusterStmt.bindString(3, engineId)
                                insFaceClusterStmt.executeInsert()
                                assignedClusterIds.add(cid)
                            }
                        }

                        insIdxStmt.bindString(1, mediaUri)
                        insIdxStmt.bindString(2, engineId)
                        insIdxStmt.bindLong(3, dets.size.toLong())
                        insIdxStmt.bindLong(4, nowMs)
                        insIdxStmt.executeInsert()
                    }
                } finally {
                    clearCoverStmt.close()
                    delClusterStmt.close()
                    delFacesStmt.close()
                    insFaceStmt.close()
                    insFaceClusterStmt.close()
                    insIdxStmt.close()
                }
            }

            if (dirtySummaries.isNotEmpty()) {
                val insSummaryStmt = db.compileStatement(
                    "INSERT OR REPLACE INTO cluster_summary (cluster_id, engine_id, avg, count) VALUES (?, ?, ?, ?)"
                )
                try {
                    for (summary in dirtySummaries) {
                        insSummaryStmt.bindString(1, summary.clusterId)
                        insSummaryStmt.bindString(2, engineId)
                        insSummaryStmt.bindBlob(3, FaceClusterStore.encodeFloatArray(summary.mean))
                        insSummaryStmt.bindLong(4, summary.count.toLong())
                        insSummaryStmt.executeInsert()
                        assignedClusterIds.add(summary.clusterId)
                    }
                } finally {
                    insSummaryStmt.close()
                }
            }

            if (merges.isNotEmpty()) {
                val repointFacesStmt = db.compileStatement(
                    "UPDATE face_clusters SET cluster_id = ? WHERE cluster_id = ? AND engine_id = ?"
                )
                val delMergedSummaryStmt = db.compileStatement(
                    "DELETE FROM cluster_summary WHERE cluster_id = ? AND engine_id = ?"
                )
                val delMergedLinkStmt = db.compileStatement(
                    "DELETE FROM cluster_person WHERE cluster_id = ? AND engine_id = ?"
                )
                try {
                    for (merge in merges) {
                        repointFacesStmt.bindString(1, merge.intoClusterId)
                        repointFacesStmt.bindString(2, merge.fromClusterId)
                        repointFacesStmt.bindString(3, engineId)
                        repointFacesStmt.executeUpdateDelete()

                        delMergedSummaryStmt.bindString(1, merge.fromClusterId)
                        delMergedSummaryStmt.bindString(2, engineId)
                        delMergedSummaryStmt.executeUpdateDelete()

                        delMergedLinkStmt.bindString(1, merge.fromClusterId)
                        delMergedLinkStmt.bindString(2, engineId)
                        delMergedLinkStmt.executeUpdateDelete()

                        assignedClusterIds.remove(merge.fromClusterId)
                        assignedClusterIds.add(merge.intoClusterId)
                    }
                } finally {
                    repointFacesStmt.close()
                    delMergedSummaryStmt.close()
                    delMergedLinkStmt.close()
                }
            }

            if (assignedClusterIds.isNotEmpty()) {
                val existingClusterToPerson = HashSet<String>()
                db.rawQuery(
                    "SELECT cluster_id FROM cluster_person WHERE engine_id = ?",
                    arrayOf(engineId)
                ).use { c ->
                    while (c.moveToNext()) {
                        c.getString(0)?.let { existingClusterToPerson.add(it) }
                    }
                }
                val insertPerson = db.compileStatement(
                    "INSERT OR IGNORE INTO people (person_id, engine_id, display_name, is_hidden, is_pinned, updated_at) VALUES (?, ?, '', 0, 0, ?)"
                )
                val insertClusterPerson = db.compileStatement(
                    "INSERT OR REPLACE INTO cluster_person (cluster_id, person_id, engine_id) VALUES (?, ?, ?)"
                )
                try {
                    for (cid in assignedClusterIds) {
                        if (cid in existingClusterToPerson) continue
                        val pid = "person_${UUID.randomUUID().toString().replace("-", "").take(16)}"
                        insertPerson.bindString(1, pid)
                        insertPerson.bindString(2, engineId)
                        insertPerson.bindLong(3, nowMs)
                        insertPerson.executeInsert()

                        insertClusterPerson.bindString(1, cid)
                        insertClusterPerson.bindString(2, pid)
                        insertClusterPerson.bindString(3, engineId)
                        insertClusterPerson.executeInsert()
                    }
                } finally {
                    insertPerson.close()
                    insertClusterPerson.close()
                }
            }

            if (merges.isNotEmpty()) {
                db.execSQL(
                    """
                    DELETE FROM people
                    WHERE engine_id = ?
                      AND COALESCE(auto_detected_pet, 0) = 0
                      AND COALESCE(display_name, '') = ''
                      AND COALESCE(is_hidden, 0) = 0
                      AND COALESCE(is_pinned, 0) = 0
                      AND COALESCE(is_me, 0) = 0
                      AND person_id NOT IN (
                          SELECT DISTINCT person_id FROM cluster_person WHERE engine_id = ?
                      )
                    """.trimIndent(),
                    arrayOf(engineId, engineId)
                )
            }

            setFaceMeta(db, metaKey(engineId, FACE_KEY_GROUPING_DIRTY), if (hasDeferredBorderFaces) "1" else "0")
            setFaceMeta(db, metaKey(engineId, FACE_KEY_GROUPING_ERROR), "")
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        cache.invalidateCaches(engineId)
        // Avoid triggering full PeopleScreen + suggestion reload storms every 16-32 photos during
        // active scanning; emit lightweight media update here and full notifyAllUpdated() at scan end.
        FaceStoreEvents.notifyMediaUpdated()
    }

    /**
     * Low-RAM chunked rescue pass for deferred border/blurry faces (`cluster_id IS NULL`).
     *
     * Streams unassigned faces in fixed 256-row chunks and matches them only against already-
     * established centroids inside [assigner], never creating new junk clusters or mutating
     * sharp centroids.
     */
    fun runDeferredBorderRescuePass(
        assigner: InlineFaceAssigner,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ): Int {
        if (assigner.establishedCount == 0) {
            setFaceMeta(writableDb(), metaKey(engineId, FACE_KEY_GROUPING_DIRTY), "0")
            cache.groupingRequiredCacheByEngine.remove(engineId)
            return 0
        }

        val rescuedAssignments = ArrayList<Pair<String, String>>()
        val readDb = readableDb()
        var lastFaceId = ""
        val chunkSize = 256

        while (true) {
            val chunkFaces = ArrayList<String>(chunkSize)
            val chunkMediaUris = ArrayList<String>(chunkSize)
            val chunkEmbeddings = ArrayList<FloatArray>(chunkSize)
            val chunkQualities = FloatArray(chunkSize)
            val chunkBad = BooleanArray(chunkSize)
            var loaded = 0

            val sql = """
                SELECT f.face_id, f.media_uri, f.embedding, f.score, f.blur, f.is_sideways,
                       f.box_left, f.box_top, f.box_right, f.box_bottom
                FROM faces f
                LEFT JOIN face_clusters fc ON f.face_id = fc.face_id
                WHERE f.engine_id = ? AND fc.face_id IS NULL AND f.face_id > ?
                ORDER BY f.face_id ASC
                LIMIT ?
            """.trimIndent()
            readDb.rawQuery(sql, arrayOf(engineId, lastFaceId, chunkSize.toString())).use { c ->
                while (c.moveToNext()) {
                    val fid = c.getString(0) ?: continue
                    lastFaceId = fid
                    val mediaUri = c.getString(1) ?: ""
                    val emb = FaceClusterStore.decodeFloatArray(c.getBlob(2))
                    if (emb.isEmpty()) continue
                    val score = c.getFloat(3)
                    val blur = c.getFloat(4)
                    val sideways = c.getInt(5) != 0
                    val boxW = (c.getFloat(8) - c.getFloat(6)).coerceAtLeast(0f)
                    val boxH = (c.getFloat(9) - c.getFloat(7)).coerceAtLeast(0f)
                    val bad = blur < YoloFaceConstants.LAPLACIAN_HARD_THRESHOLD ||
                        score < YoloFaceConstants.MIN_QUALITY_FACE_SCORE ||
                        sideways
                    val quality = YoloFacePipeline.computeContinuousQuality(
                        score = score,
                        blurValue = blur,
                        isSideways = sideways,
                        boxWidthNorm = boxW,
                        boxHeightNorm = boxH
                    )
                    chunkFaces.add(fid)
                    chunkMediaUris.add(mediaUri)
                    chunkEmbeddings.add(emb)
                    chunkQualities[loaded] = quality
                    chunkBad[loaded] = bad
                    loaded++
                }
            }

            if (loaded == 0) break

            val rejectedByFace = HashMap<String, MutableSet<String>>()
            val placeholders = chunkFaces.joinToString(",") { "?" }
            readDb.rawQuery(
                "SELECT face_id, cluster_id FROM not_person_feedback WHERE face_id IN ($placeholders)",
                chunkFaces.toTypedArray()
            ).use { c ->
                while (c.moveToNext()) {
                    rejectedByFace.getOrPut(c.getString(0)) { HashSet() }.add(c.getString(1))
                }
            }

            val stillUris = chunkMediaUris.filter { it.isNotEmpty() && !queryDao.looksLikeVideoUriString(it) }.distinct()
            val existingClustersByMedia = loadExistingClustersByMedia(readDb, engineId, stillUris)

            for (i in 0 until loaded) {
                val fid = chunkFaces[i]
                val mediaUri = chunkMediaUris[i]
                val isVideo = mediaUri.isEmpty() || queryDao.looksLikeVideoUriString(mediaUri)
                val excluded = if (isVideo) emptySet() else existingClustersByMedia[mediaUri].orEmpty()
                val matchedCid = assigner.assignDeferredBorderFace(
                    embedding = chunkEmbeddings[i],
                    quality = chunkQualities[i],
                    bad = chunkBad[i],
                    rejectedClusterIds = rejectedByFace[fid].orEmpty(),
                    excludedClusterIds = excluded
                )
                if (matchedCid != null) {
                    rescuedAssignments.add(fid to matchedCid)
                    if (!isVideo) {
                        existingClustersByMedia.getOrPut(mediaUri) { HashSet() }.add(matchedCid)
                    }
                }
            }

            if (loaded < chunkSize) break
        }

        val dirtySummaries = assigner.drainDirtySummaries()
        val db = writableDb()
        db.beginTransaction()
        try {
            if (rescuedAssignments.isNotEmpty()) {
                val insFaceCluster = db.compileStatement(
                    "INSERT OR REPLACE INTO face_clusters (face_id, cluster_id, engine_id) VALUES (?, ?, ?)"
                )
                try {
                    for ((fid, cid) in rescuedAssignments) {
                        insFaceCluster.bindString(1, fid)
                        insFaceCluster.bindString(2, cid)
                        insFaceCluster.bindString(3, engineId)
                        insFaceCluster.executeInsert()
                    }
                } finally {
                    insFaceCluster.close()
                }
            }
            if (dirtySummaries.isNotEmpty()) {
                val insSummary = db.compileStatement(
                    "INSERT OR REPLACE INTO cluster_summary (cluster_id, engine_id, avg, count) VALUES (?, ?, ?, ?)"
                )
                try {
                    for (summary in dirtySummaries) {
                        insSummary.bindString(1, summary.clusterId)
                        insSummary.bindString(2, engineId)
                        insSummary.bindBlob(3, FaceClusterStore.encodeFloatArray(summary.mean))
                        insSummary.bindLong(4, summary.count.toLong())
                        insSummary.executeInsert()
                    }
                } finally {
                    insSummary.close()
                }
            }
            setFaceMeta(db, metaKey(engineId, FACE_KEY_GROUPING_DIRTY), "0")
            setFaceMeta(db, metaKey(engineId, FACE_KEY_GROUPING_ERROR), "")
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        cache.invalidateCaches(engineId)
        if (rescuedAssignments.isNotEmpty()) {
            FaceStoreEvents.notifyFaceMembershipUpdated()
        }
        return rescuedAssignments.size
    }

    fun markMediaFailed(
        mediaUri: String,
        engineId: String = YoloFaceConstants.ENGINE_ID,
        errorMessage: String
    ) {
        val cv = ContentValues().apply {
            put("media_uri", mediaUri)
            put("engine_id", engineId)
            put("status", "FAILED")
            put("face_count", 0)
            put("error_message", errorMessage.take(300))
            put("indexed_at", System.currentTimeMillis())
        }
        writableDb().insertWithOnConflict("indexed_media", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        FaceStoreEvents.notifyMediaUpdated(mediaUri)
    }

    fun clearIndexedMediaForRescan(engineId: String = YoloFaceConstants.ENGINE_ID) {
        writableDb().delete("indexed_media", "engine_id = ?", arrayOf(engineId))
        cache.invalidateCaches(engineId)
        FaceStoreEvents.notifyAllUpdated()
    }

    fun deleteMediaCompletely(mediaUris: Collection<String>) {
        if (mediaUris.isEmpty()) return
        val db = writableDb()
        db.beginTransaction()
        try {
            for (uri in mediaUris) {
                db.execSQL("UPDATE people SET cover_face_id = NULL WHERE cover_face_id IN (SELECT face_id FROM faces WHERE media_uri = ?)", arrayOf(uri))
                db.execSQL("DELETE FROM face_clusters WHERE face_id IN (SELECT face_id FROM faces WHERE media_uri = ?)", arrayOf(uri))
                db.execSQL("DELETE FROM not_person_feedback WHERE face_id IN (SELECT face_id FROM faces WHERE media_uri = ?)", arrayOf(uri))
                db.delete("faces", "media_uri = ?", arrayOf(uri))
                runCatching { db.delete("pet_detections", "media_uri = ?", arrayOf(uri)) }
                db.delete("indexed_media", "media_uri = ?", arrayOf(uri))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        cache.invalidateCaches()
        FaceStoreEvents.notifyAllUpdated()
    }

    // ---- Uncapped Streaming Int8 Grouping, Refinement & Re-Clustering ----

    /**
     * Uncapped, low-RAM streaming incremental grouping: seeds [InlineFaceAssigner] from
     * `cluster_summary` (zero `faces` table scan for existing clusters) and streams only
     * unassigned faces in 256-media-URI chronological chunks, followed by a chunked border
     * rescue pass if any blurry/sideways faces were deferred.
     */
    fun runIncrementalClustering(
        distanceThreshold: Double = FaceClustering.RECOMMENDED_DISTANCE_THRESHOLD,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ): Int {
        val readDb = readableDb()
        val hasUnassigned = readDb.rawQuery(
            "SELECT 1 FROM faces f LEFT JOIN face_clusters fc ON f.face_id = fc.face_id WHERE f.engine_id = ? AND fc.face_id IS NULL LIMIT 1",
            arrayOf(engineId)
        ).use { it.moveToFirst() }
        if (!hasUnassigned) {
            setFaceMeta(writableDb(), metaKey(engineId, FACE_KEY_GROUPING_DIRTY), "0")
            cache.groupingRequiredCacheByEngine.remove(engineId)
            return personCount(engineId)
        }

        val assigner = InlineFaceAssigner(
            distanceThreshold = distanceThreshold,
            seeds = loadInlineAssignerSeeds(engineId),
            rejectedClustersByFaceId = loadNotPersonFeedbackForEngine(readDb, engineId)
        )

        var deferredCount = 0
        var lastTime = Long.MIN_VALUE
        var lastUri = ""
        val mediaChunkSize = 256

        while (true) {
            val chunkUris = ArrayList<String>(mediaChunkSize)
            val chunkMinTimes = LongArray(mediaChunkSize)
            var loadedUris = 0
            readDb.rawQuery(
                """
                SELECT f.media_uri, MIN(f.creation_time) AS min_t
                FROM faces f
                LEFT JOIN face_clusters fc ON f.face_id = fc.face_id
                WHERE f.engine_id = ? AND fc.face_id IS NULL
                GROUP BY f.media_uri
                HAVING min_t > CAST(? AS INTEGER) OR (min_t = CAST(? AS INTEGER) AND f.media_uri > ?)
                ORDER BY min_t ASC, f.media_uri ASC
                LIMIT ?
                """.trimIndent(),
                arrayOf(engineId, lastTime.toString(), lastTime.toString(), lastUri, mediaChunkSize.toString())
            ).use { c ->
                while (c.moveToNext()) {
                    val uri = c.getString(0) ?: continue
                    val t = c.getLong(1)
                    chunkUris.add(uri)
                    chunkMinTimes[loadedUris++] = t
                    lastTime = t
                    lastUri = uri
                }
            }
            if (loadedUris == 0) break

            deferredCount += processStreamingMediaChunk(
                readDb = readDb,
                assigner = assigner,
                engineId = engineId,
                mediaUris = chunkUris,
                unassignedOnly = true
            )
            if (loadedUris < mediaChunkSize) break
        }

        if (deferredCount > 0 && assigner.establishedCount > 0) {
            runDeferredBorderRescuePass(assigner, engineId)
        } else {
            val db = writableDb()
            db.beginTransaction()
            try {
                setFaceMeta(db, metaKey(engineId, FACE_KEY_GROUPING_DIRTY), "0")
                setFaceMeta(db, metaKey(engineId, FACE_KEY_GROUPING_ERROR), "")
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            cache.invalidateCaches(engineId)
            FaceStoreEvents.notifyAllUpdated()
        }
        return personCount(engineId)
    }

    /**
     * Uncapped, low-RAM orphan refinement pass: loads only established `cluster_summary` seeds
     * into [InlineFaceAssigner] and streams faces from small unnamed, unlocked clusters
     * (`count < minGroupFaces`) in 256-row keyset chunks—never decoding established face
     * embeddings or mutating sharp centroids.
     */
    fun runMissingFacesRefinementPass(
        distanceThreshold: Double = FaceClustering.RECOMMENDED_DISTANCE_THRESHOLD,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ): Int {
        val minFaces = FaceRecognitionSettings.minGroupFaces(appContext, engineId)
        if (minFaces <= 1) return 0

        val readDb = readableDb()
        val establishedSeeds = loadInlineAssignerSeeds(engineId).filter { it.count >= minFaces || it.isLocked }
        if (establishedSeeds.isEmpty()) return 0

        val assigner = InlineFaceAssigner(
            distanceThreshold = distanceThreshold,
            seeds = establishedSeeds
        )

        val rescuedAssignments = ArrayList<Pair<String, String>>()
        var lastFaceId = ""
        val chunkSize = 256

        while (true) {
            val chunkFaces = ArrayList<String>(chunkSize)
            val chunkMediaUris = ArrayList<String>(chunkSize)
            val chunkEmbeddings = ArrayList<FloatArray>(chunkSize)
            val chunkQualities = FloatArray(chunkSize)
            val chunkBad = BooleanArray(chunkSize)
            var loaded = 0

            val sql = """
                SELECT f.face_id, f.media_uri, f.embedding, f.score, f.blur, f.is_sideways,
                       f.box_left, f.box_top, f.box_right, f.box_bottom
                FROM faces f
                JOIN face_clusters fc ON f.face_id = fc.face_id AND fc.engine_id = f.engine_id
                LEFT JOIN cluster_summary cs ON fc.cluster_id = cs.cluster_id AND cs.engine_id = f.engine_id
                LEFT JOIN cluster_person cp ON fc.cluster_id = cp.cluster_id AND cp.engine_id = f.engine_id
                LEFT JOIN people p ON cp.person_id = p.person_id AND p.engine_id = f.engine_id
                WHERE f.engine_id = ?
                  AND COALESCE(cs.count, 1) < CAST(? AS INTEGER)
                  AND COALESCE(p.display_name, '') = ''
                  AND COALESCE(p.is_hidden, 0) = 0
                  AND COALESCE(p.is_pinned, 0) = 0
                  AND COALESCE(p.is_me, 0) = 0
                  AND f.face_id > ?
                ORDER BY f.face_id ASC
                LIMIT ?
            """.trimIndent()
            readDb.rawQuery(sql, arrayOf(engineId, minFaces.toString(), lastFaceId, chunkSize.toString())).use { c ->
                while (c.moveToNext()) {
                    val fid = c.getString(0) ?: continue
                    lastFaceId = fid
                    val mediaUri = c.getString(1) ?: ""
                    val emb = FaceClusterStore.decodeFloatArray(c.getBlob(2))
                    if (emb.isEmpty()) continue
                    val score = c.getFloat(3)
                    val blur = c.getFloat(4)
                    val sideways = c.getInt(5) != 0
                    val boxW = (c.getFloat(8) - c.getFloat(6)).coerceAtLeast(0f)
                    val boxH = (c.getFloat(9) - c.getFloat(7)).coerceAtLeast(0f)
                    val bad = blur < YoloFaceConstants.LAPLACIAN_HARD_THRESHOLD ||
                        score < YoloFaceConstants.MIN_QUALITY_FACE_SCORE ||
                        sideways
                    val quality = YoloFacePipeline.computeContinuousQuality(
                        score = score,
                        blurValue = blur,
                        isSideways = sideways,
                        boxWidthNorm = boxW,
                        boxHeightNorm = boxH
                    )
                    chunkFaces.add(fid)
                    chunkMediaUris.add(mediaUri)
                    chunkEmbeddings.add(emb)
                    chunkQualities[loaded] = quality
                    chunkBad[loaded] = bad
                    loaded++
                }
            }
            if (loaded == 0) break

            val rejectedByFace = HashMap<String, MutableSet<String>>()
            val placeholders = chunkFaces.joinToString(",") { "?" }
            readDb.rawQuery(
                "SELECT face_id, cluster_id FROM not_person_feedback WHERE face_id IN ($placeholders)",
                chunkFaces.toTypedArray()
            ).use { c ->
                while (c.moveToNext()) {
                    rejectedByFace.getOrPut(c.getString(0)) { HashSet() }.add(c.getString(1))
                }
            }

            val stillUris = chunkMediaUris.filter { it.isNotEmpty() && !queryDao.looksLikeVideoUriString(it) }.distinct()
            val existingClustersByMedia = loadExistingClustersByMedia(readDb, engineId, stillUris)

            for (i in 0 until loaded) {
                val fid = chunkFaces[i]
                val mediaUri = chunkMediaUris[i]
                val isVideo = mediaUri.isEmpty() || queryDao.looksLikeVideoUriString(mediaUri)
                val excluded = if (isVideo) emptySet() else existingClustersByMedia[mediaUri].orEmpty()
                val matchedCid = assigner.assignDeferredBorderFace(
                    embedding = chunkEmbeddings[i],
                    quality = chunkQualities[i],
                    bad = chunkBad[i],
                    rejectedClusterIds = rejectedByFace[fid].orEmpty(),
                    excludedClusterIds = excluded
                )
                if (matchedCid != null) {
                    rescuedAssignments.add(fid to matchedCid)
                    if (!isVideo) {
                        existingClustersByMedia.getOrPut(mediaUri) { HashSet() }.add(matchedCid)
                    }
                }
            }
            if (loaded < chunkSize) break
        }

        if (rescuedAssignments.isEmpty()) return 0

        val dirtySummaries = assigner.drainDirtySummaries()
        val db = writableDb()
        db.beginTransaction()
        try {
            val updateFaceCluster = db.compileStatement(
                "INSERT OR REPLACE INTO face_clusters (face_id, cluster_id, engine_id) VALUES (?, ?, ?)"
            )
            try {
                for ((faceId, clusterId) in rescuedAssignments) {
                    updateFaceCluster.clearBindings()
                    updateFaceCluster.bindString(1, faceId)
                    updateFaceCluster.bindString(2, clusterId)
                    updateFaceCluster.bindString(3, engineId)
                    updateFaceCluster.executeInsert()
                }
            } finally {
                updateFaceCluster.close()
            }

            val updateSummary = db.compileStatement(
                "INSERT OR REPLACE INTO cluster_summary (cluster_id, engine_id, avg, count) VALUES (?, ?, ?, ?)"
            )
            try {
                for (summary in dirtySummaries) {
                    updateSummary.clearBindings()
                    updateSummary.bindString(1, summary.clusterId)
                    updateSummary.bindString(2, engineId)
                    updateSummary.bindBlob(3, FaceClusterStore.encodeFloatArray(summary.mean))
                    updateSummary.bindLong(4, summary.count.toLong())
                    updateSummary.executeInsert()
                }
            } finally {
                updateSummary.close()
            }

            db.execSQL(
                """
                DELETE FROM cluster_summary
                WHERE engine_id = ? AND cluster_id NOT IN (
                    SELECT DISTINCT cluster_id FROM face_clusters WHERE engine_id = ?
                )
                """.trimIndent(),
                arrayOf(engineId, engineId)
            )
            db.execSQL(
                """
                DELETE FROM cluster_person
                WHERE engine_id = ? AND cluster_id NOT IN (
                    SELECT DISTINCT cluster_id FROM face_clusters WHERE engine_id = ?
                )
                """.trimIndent(),
                arrayOf(engineId, engineId)
            )
            db.execSQL(
                """
                DELETE FROM people
                WHERE engine_id = ?
                  AND COALESCE(auto_detected_pet, 0) = 0
                  AND COALESCE(display_name, '') = ''
                  AND COALESCE(is_hidden, 0) = 0
                  AND COALESCE(is_pinned, 0) = 0
                  AND COALESCE(is_me, 0) = 0
                  AND person_id NOT IN (
                      SELECT DISTINCT person_id FROM cluster_person WHERE engine_id = ?
                  )
                  AND person_id NOT IN (
                      SELECT person_id FROM pet_detections WHERE engine_id = ?
                  )
                """.trimIndent(),
                arrayOf(engineId, engineId, engineId)
            )
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        cache.invalidateCaches(engineId)
        FaceStoreEvents.notifyFaceMembershipUpdated()
        return rescuedAssignments.size
    }

    /**
     * Uncapped, two-pass streaming full re-cluster: preserves user-locked (named/pinned/hidden/me)
     * people, then streams all remaining faces in 256-media-URI chronological chunks through
     * [InlineFaceAssigner] (leveraging Int8 centroids, SimHash64 prefiltering, and burst locality),
     * followed by a chunked border rescue pass—never loading all face embeddings into RAM.
     */
    fun reclusterAll(
        distanceThreshold: Double = FaceClustering.RECOMMENDED_DISTANCE_THRESHOLD,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ): Int {
        val readDb = readableDb()
        val hasFaces = readDb.rawQuery(
            "SELECT 1 FROM faces WHERE engine_id = ? LIMIT 1",
            arrayOf(engineId)
        ).use { it.moveToFirst() }
        if (!hasFaces) return 0

        // 1. Preserve user-locked (named / hidden / pinned / me) clusters and their face anchors
        val lockedSeeds = loadInlineAssignerSeeds(engineId).filter { it.isLocked }
        val lockedClusterIds = lockedSeeds.mapTo(HashSet(lockedSeeds.size * 2)) { it.clusterId }
        val lockedFaceAssignments = ArrayList<Pair<String, String>>()
        val lockedClusterPerson = ArrayList<Pair<String, String>>()
        if (lockedClusterIds.isNotEmpty()) {
            for (seed in lockedSeeds) {
                val pid = seed.personId
                if (!pid.isNullOrBlank()) {
                    lockedClusterPerson.add(seed.clusterId to pid)
                }
            }
            for (chunk in lockedClusterIds.chunked(200)) {
                val ph = chunk.joinToString(",") { "?" }
                val args = Array(chunk.size + 1) { idx -> if (idx == 0) engineId else chunk[idx - 1] }
                readDb.rawQuery(
                    "SELECT face_id, cluster_id FROM face_clusters WHERE engine_id = ? AND cluster_id IN ($ph)",
                    args
                ).use { c ->
                    while (c.moveToNext()) {
                        val fid = c.getString(0) ?: continue
                        val cid = c.getString(1) ?: continue
                        lockedFaceAssignments.add(fid to cid)
                    }
                }
            }
        }

        val feedback = loadNotPersonFeedbackForEngine(readDb, engineId)

        // 2. Clear unlocked clusters atomically and restore locked anchors
        val db = writableDb()
        db.beginTransaction()
        try {
            db.execSQL(
                "UPDATE people SET cover_face_id = NULL WHERE engine_id = ? AND COALESCE(display_name, '') = '' AND COALESCE(is_hidden, 0) = 0 AND COALESCE(is_pinned, 0) = 0 AND COALESCE(is_me, 0) = 0",
                arrayOf(engineId)
            )
            db.delete("face_clusters", "engine_id = ?", arrayOf(engineId))
            db.delete("cluster_summary", "engine_id = ?", arrayOf(engineId))
            db.delete("cluster_person", "engine_id = ?", arrayOf(engineId))

            if (lockedFaceAssignments.isNotEmpty()) {
                val insFc = db.compileStatement(
                    "INSERT OR REPLACE INTO face_clusters (face_id, cluster_id, engine_id) VALUES (?, ?, ?)"
                )
                try {
                    for ((fid, cid) in lockedFaceAssignments) {
                        insFc.clearBindings()
                        insFc.bindString(1, fid)
                        insFc.bindString(2, cid)
                        insFc.bindString(3, engineId)
                        insFc.executeInsert()
                    }
                } finally {
                    insFc.close()
                }
            }
            if (lockedSeeds.isNotEmpty()) {
                val insSum = db.compileStatement(
                    "INSERT OR REPLACE INTO cluster_summary (cluster_id, engine_id, avg, count) VALUES (?, ?, ?, ?)"
                )
                try {
                    for (seed in lockedSeeds) {
                        insSum.clearBindings()
                        insSum.bindString(1, seed.clusterId)
                        insSum.bindString(2, engineId)
                        insSum.bindBlob(3, FaceClusterStore.encodeFloatArray(seed.mean))
                        insSum.bindLong(4, seed.count.coerceAtLeast(1).toLong())
                        insSum.executeInsert()
                    }
                } finally {
                    insSum.close()
                }
            }
            if (lockedClusterPerson.isNotEmpty()) {
                val insCp = db.compileStatement(
                    "INSERT OR REPLACE INTO cluster_person (cluster_id, person_id, engine_id) VALUES (?, ?, ?)"
                )
                try {
                    for ((cid, pid) in lockedClusterPerson) {
                        insCp.clearBindings()
                        insCp.bindString(1, cid)
                        insCp.bindString(2, pid)
                        insCp.bindString(3, engineId)
                        insCp.executeInsert()
                    }
                } finally {
                    insCp.close()
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }

        // 3. Pass 1: Stream all unlocked faces in 256-media-URI chronological chunks
        val assigner = InlineFaceAssigner(
            distanceThreshold = distanceThreshold,
            seeds = lockedSeeds,
            rejectedClustersByFaceId = feedback
        )
        var deferredCount = 0
        var lastTime = Long.MIN_VALUE
        var lastUri = ""
        val mediaChunkSize = 256

        while (true) {
            val chunkUris = ArrayList<String>(mediaChunkSize)
            var loadedUris = 0
            readDb.rawQuery(
                """
                SELECT f.media_uri, MIN(f.creation_time) AS min_t
                FROM faces f
                LEFT JOIN face_clusters fc ON f.face_id = fc.face_id
                WHERE f.engine_id = ? AND fc.face_id IS NULL
                GROUP BY f.media_uri
                HAVING min_t > CAST(? AS INTEGER) OR (min_t = CAST(? AS INTEGER) AND f.media_uri > ?)
                ORDER BY min_t ASC, f.media_uri ASC
                LIMIT ?
                """.trimIndent(),
                arrayOf(engineId, lastTime.toString(), lastTime.toString(), lastUri, mediaChunkSize.toString())
            ).use { c ->
                while (c.moveToNext()) {
                    val uri = c.getString(0) ?: continue
                    val t = c.getLong(1)
                    chunkUris.add(uri)
                    loadedUris++
                    lastTime = t
                    lastUri = uri
                }
            }
            if (loadedUris == 0) break

            deferredCount += processStreamingMediaChunk(
                readDb = readDb,
                assigner = assigner,
                engineId = engineId,
                mediaUris = chunkUris,
                unassignedOnly = true
            )
            if (loadedUris < mediaChunkSize) break
        }

        // 4. Pass 2: Chunked deferred border rescue for blurry/sideways faces
        if (deferredCount > 0 && assigner.establishedCount > 0) {
            runDeferredBorderRescuePass(assigner, engineId)
        }

        // 5. Prune orphaned unnamed people (preserving pets and locked profiles) & mark clean
        val cleanDb = writableDb()
        cleanDb.beginTransaction()
        try {
            cleanDb.execSQL(
                "DELETE FROM people WHERE engine_id = ? AND COALESCE(auto_detected_pet, 0) = 0 " +
                    "AND COALESCE(display_name, '') = '' AND COALESCE(is_hidden, 0) = 0 " +
                    "AND COALESCE(is_pinned, 0) = 0 AND COALESCE(is_me, 0) = 0 " +
                    "AND person_id NOT IN (SELECT person_id FROM cluster_person WHERE engine_id = ?) " +
                    "AND person_id NOT IN (SELECT person_id FROM pet_detections WHERE engine_id = ?)",
                arrayOf(engineId, engineId, engineId)
            )
            setFaceMeta(cleanDb, metaKey(engineId, FACE_KEY_GROUPING_DIRTY), "0")
            setFaceMeta(cleanDb, metaKey(engineId, FACE_KEY_GROUPING_ERROR), "")
            cleanDb.setTransactionSuccessful()
        } finally {
            cleanDb.endTransaction()
        }
        cache.invalidateCaches(engineId)
        FaceStoreEvents.notifyAllUpdated()
        return personCount(engineId)
    }

    private fun processStreamingMediaChunk(
        readDb: SQLiteDatabase,
        assigner: InlineFaceAssigner,
        engineId: String,
        mediaUris: List<String>,
        unassignedOnly: Boolean
    ): Int {
        if (mediaUris.isEmpty()) return 0
        val placeholders = mediaUris.joinToString(",") { "?" }
        val args = Array(mediaUris.size + 1) { idx -> if (idx == 0) engineId else mediaUris[idx - 1] }
        val filterClause = if (unassignedOnly) "AND fc.face_id IS NULL" else ""
        val sql = """
            SELECT f.face_id, f.media_uri, f.box_left, f.box_top, f.box_right, f.box_bottom,
                   f.embedding, f.score, f.blur, f.is_sideways, f.creation_time
            FROM faces f
            LEFT JOIN face_clusters fc ON f.face_id = fc.face_id
            WHERE f.engine_id = ? AND f.media_uri IN ($placeholders) $filterClause
            ORDER BY f.media_uri ASC, f.face_index ASC
        """.trimIndent()

        val detectionsByUri = LinkedHashMap<String, ArrayList<RawFaceDetection>>(mediaUris.size)
        val faceIdsByUri = LinkedHashMap<String, ArrayList<String>>(mediaUris.size)
        val creationTimeByUri = HashMap<String, Long>(mediaUris.size * 2)

        readDb.rawQuery(sql, args).use { c ->
            while (c.moveToNext()) {
                val fid = c.getString(0) ?: continue
                val uri = c.getString(1) ?: continue
                val emb = FaceClusterStore.decodeFloatArray(c.getBlob(6))
                if (emb.isEmpty()) continue
                val det = RawFaceDetection(
                    left = c.getFloat(2),
                    top = c.getFloat(3),
                    right = c.getFloat(4),
                    bottom = c.getFloat(5),
                    score = c.getFloat(7),
                    embedding = emb,
                    blurValue = c.getFloat(8),
                    isSideways = c.getInt(9) != 0
                )
                detectionsByUri.getOrPut(uri) { ArrayList(2) }.add(det)
                faceIdsByUri.getOrPut(uri) { ArrayList(2) }.add(fid)
                val t = c.getLong(10)
                if (uri !in creationTimeByUri || t < (creationTimeByUri[uri] ?: Long.MAX_VALUE)) {
                    creationTimeByUri[uri] = t
                }
            }
        }

        val stillUris = mediaUris.filter { !queryDao.looksLikeVideoUriString(it) }
        val existingClustersByMedia = loadExistingClustersByMedia(readDb, engineId, stillUris)

        val assignments = ArrayList<Pair<String, String>>()
        var deferred = 0
        for (uri in mediaUris) {
            val dets = detectionsByUri[uri] ?: continue
            val fids = faceIdsByUri[uri] ?: continue
            val isVideo = queryDao.looksLikeVideoUriString(uri)
            val excluded = if (isVideo) emptySet() else existingClustersByMedia[uri].orEmpty()
            val assigned = assigner.assignPhoto(
                detections = dets,
                isVideo = isVideo,
                creationTimeMs = creationTimeByUri[uri] ?: 0L,
                faceIds = fids,
                excludedClusterIds = excluded
            )
            for (i in fids.indices) {
                val cid = assigned.getOrNull(i)
                if (cid != null) {
                    assignments.add(fids[i] to cid)
                } else {
                    deferred++
                }
            }
        }

        commitStreamingClusterChunk(
            assignments = assignments,
            dirtySummaries = assigner.drainDirtySummaries(),
            merges = assigner.drainPendingMerges(),
            engineId = engineId
        )
        return deferred
    }

    private fun commitStreamingClusterChunk(
        assignments: List<Pair<String, String>>,
        dirtySummaries: List<InlineFaceAssigner.DirtyClusterSummary>,
        merges: List<InlineFaceAssigner.ClusterMerge>,
        engineId: String
    ) {
        if (assignments.isEmpty() && dirtySummaries.isEmpty() && merges.isEmpty()) return
        val db = writableDb()
        val nowMs = System.currentTimeMillis()
        db.beginTransaction()
        try {
            val touchedClusters = HashSet<String>()
            if (assignments.isNotEmpty()) {
                val insFc = db.compileStatement(
                    "INSERT OR REPLACE INTO face_clusters (face_id, cluster_id, engine_id) VALUES (?, ?, ?)"
                )
                try {
                    for ((fid, cid) in assignments) {
                        insFc.clearBindings()
                        insFc.bindString(1, fid)
                        insFc.bindString(2, cid)
                        insFc.bindString(3, engineId)
                        insFc.executeInsert()
                        touchedClusters.add(cid)
                    }
                } finally {
                    insFc.close()
                }
            }
            if (dirtySummaries.isNotEmpty()) {
                val insSum = db.compileStatement(
                    "INSERT OR REPLACE INTO cluster_summary (cluster_id, engine_id, avg, count) VALUES (?, ?, ?, ?)"
                )
                try {
                    for (summary in dirtySummaries) {
                        insSum.clearBindings()
                        insSum.bindString(1, summary.clusterId)
                        insSum.bindString(2, engineId)
                        insSum.bindBlob(3, FaceClusterStore.encodeFloatArray(summary.mean))
                        insSum.bindLong(4, summary.count.toLong())
                        insSum.executeInsert()
                        touchedClusters.add(summary.clusterId)
                    }
                } finally {
                    insSum.close()
                }
            }
            if (merges.isNotEmpty()) {
                val repointStmt = db.compileStatement(
                    "UPDATE face_clusters SET cluster_id = ? WHERE cluster_id = ? AND engine_id = ?"
                )
                val delSumStmt = db.compileStatement(
                    "DELETE FROM cluster_summary WHERE cluster_id = ? AND engine_id = ?"
                )
                val delCpStmt = db.compileStatement(
                    "DELETE FROM cluster_person WHERE cluster_id = ? AND engine_id = ?"
                )
                try {
                    for (merge in merges) {
                        repointStmt.clearBindings()
                        repointStmt.bindString(1, merge.intoClusterId)
                        repointStmt.bindString(2, merge.fromClusterId)
                        repointStmt.bindString(3, engineId)
                        repointStmt.executeUpdateDelete()

                        delSumStmt.clearBindings()
                        delSumStmt.bindString(1, merge.fromClusterId)
                        delSumStmt.bindString(2, engineId)
                        delSumStmt.executeUpdateDelete()

                        delCpStmt.clearBindings()
                        delCpStmt.bindString(1, merge.fromClusterId)
                        delCpStmt.bindString(2, engineId)
                        delCpStmt.executeUpdateDelete()

                        touchedClusters.remove(merge.fromClusterId)
                        touchedClusters.add(merge.intoClusterId)
                    }
                } finally {
                    repointStmt.close()
                    delSumStmt.close()
                    delCpStmt.close()
                }
            }
            if (touchedClusters.isNotEmpty()) {
                val existingClusterToPerson = HashSet<String>()
                db.rawQuery(
                    "SELECT cluster_id FROM cluster_person WHERE engine_id = ?",
                    arrayOf(engineId)
                ).use { c ->
                    while (c.moveToNext()) {
                        c.getString(0)?.let { existingClusterToPerson.add(it) }
                    }
                }
                val insertPerson = db.compileStatement(
                    "INSERT OR IGNORE INTO people (person_id, engine_id, display_name, is_hidden, is_pinned, updated_at) VALUES (?, ?, '', 0, 0, ?)"
                )
                val insertClusterPerson = db.compileStatement(
                    "INSERT OR REPLACE INTO cluster_person (cluster_id, person_id, engine_id) VALUES (?, ?, ?)"
                )
                try {
                    for (cid in touchedClusters) {
                        if (cid in existingClusterToPerson) continue
                        val pid = "person_${UUID.randomUUID().toString().replace("-", "").take(16)}"
                        insertPerson.clearBindings()
                        insertPerson.bindString(1, pid)
                        insertPerson.bindString(2, engineId)
                        insertPerson.bindLong(3, nowMs)
                        insertPerson.executeInsert()

                        insertClusterPerson.clearBindings()
                        insertClusterPerson.bindString(1, cid)
                        insertClusterPerson.bindString(2, pid)
                        insertClusterPerson.bindString(3, engineId)
                        insertClusterPerson.executeInsert()
                    }
                } finally {
                    insertPerson.close()
                    insertClusterPerson.close()
                }
            }
            if (merges.isNotEmpty()) {
                db.execSQL(
                    """
                    DELETE FROM people
                    WHERE engine_id = ?
                      AND COALESCE(auto_detected_pet, 0) = 0
                      AND COALESCE(display_name, '') = ''
                      AND COALESCE(is_hidden, 0) = 0
                      AND COALESCE(is_pinned, 0) = 0
                      AND COALESCE(is_me, 0) = 0
                      AND person_id NOT IN (
                          SELECT DISTINCT person_id FROM cluster_person WHERE engine_id = ?
                      )
                      AND person_id NOT IN (
                          SELECT person_id FROM pet_detections WHERE engine_id = ?
                      )
                    """.trimIndent(),
                    arrayOf(engineId, engineId, engineId)
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun loadExistingClustersByMedia(
        readDb: SQLiteDatabase,
        engineId: String,
        stillUris: List<String>
    ): HashMap<String, MutableSet<String>> {
        val out = HashMap<String, MutableSet<String>>()
        if (stillUris.isEmpty()) return out
        for (chunk in stillUris.chunked(200)) {
            val ph = chunk.joinToString(",") { "?" }
            val args = Array(chunk.size + 1) { idx -> if (idx == 0) engineId else chunk[idx - 1] }
            readDb.rawQuery(
                """
                SELECT f.media_uri, fc.cluster_id
                FROM faces f
                JOIN face_clusters fc ON f.face_id = fc.face_id AND fc.engine_id = f.engine_id
                WHERE f.engine_id = ? AND f.media_uri IN ($ph)
                """.trimIndent(),
                args
            ).use { c ->
                while (c.moveToNext()) {
                    val uri = c.getString(0) ?: continue
                    val cid = c.getString(1) ?: continue
                    out.getOrPut(uri) { HashSet() }.add(cid)
                }
            }
        }
        return out
    }

    private fun loadNotPersonFeedbackForEngine(
        readDb: SQLiteDatabase,
        engineId: String
    ): Map<String, Set<String>> {
        val out = HashMap<String, MutableSet<String>>()
        readDb.rawQuery(
            """
            SELECT npf.face_id, npf.cluster_id
            FROM not_person_feedback npf
            JOIN faces f ON npf.face_id = f.face_id
            WHERE f.engine_id = ?
            """.trimIndent(),
            arrayOf(engineId)
        ).use { c ->
            while (c.moveToNext()) {
                val fid = c.getString(0) ?: continue
                val cid = c.getString(1) ?: continue
                out.getOrPut(fid) { HashSet() }.add(cid)
            }
        }
        return out
    }

    fun resetClustersOnly(engineId: String = YoloFaceConstants.ENGINE_ID) {
        val db = writableDb()
        db.beginTransaction()
        try {
            db.delete("face_clusters", "engine_id = ?", arrayOf(engineId))
            db.delete("cluster_person", "engine_id = ?", arrayOf(engineId))
            db.delete("cluster_summary", "engine_id = ?", arrayOf(engineId))
            db.delete("people", "engine_id = ?", arrayOf(engineId))
            setFaceMeta(db, metaKey(engineId, FACE_KEY_GROUPING_DIRTY), "1")
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        cache.invalidateCaches(engineId)
        FaceStoreEvents.notifyAllUpdated()
    }

    private fun persistClusteringResult(
        result: FaceClustering.ClusteringResult,
        engineId: String,
        clearExisting: Boolean
    ) {
        val db = writableDb()
        db.beginTransaction()
        try {
            if (clearExisting) {
                db.execSQL("UPDATE people SET cover_face_id = NULL WHERE engine_id = ? AND COALESCE(display_name, '') = '' AND COALESCE(is_hidden, 0) = 0 AND COALESCE(is_pinned, 0) = 0 AND COALESCE(is_me, 0) = 0", arrayOf(engineId))
                db.delete("face_clusters", "engine_id = ?", arrayOf(engineId))
                db.delete("cluster_summary", "engine_id = ?", arrayOf(engineId))
                db.delete("cluster_person", "engine_id = ?", arrayOf(engineId))
            }
            val insertFaceCluster = db.compileStatement(
                "INSERT OR REPLACE INTO face_clusters (face_id, cluster_id, engine_id) VALUES (?, ?, ?)"
            )
            try {
                for ((faceId, clusterId) in result.assignments) {
                    insertFaceCluster.clearBindings()
                    insertFaceCluster.bindString(1, faceId)
                    insertFaceCluster.bindString(2, clusterId)
                    insertFaceCluster.bindString(3, engineId)
                    insertFaceCluster.executeInsert()
                }
            } finally {
                insertFaceCluster.close()
            }

            val insertSummary = db.compileStatement(
                "INSERT OR REPLACE INTO cluster_summary (cluster_id, engine_id, avg, count) VALUES (?, ?, ?, ?)"
            )
            try {
                for ((clusterId, mean) in result.means) {
                    insertSummary.clearBindings()
                    insertSummary.bindString(1, clusterId)
                    insertSummary.bindString(2, engineId)
                    insertSummary.bindBlob(3, FaceClusterStore.encodeFloatArray(mean.mean))
                    insertSummary.bindLong(4, mean.count.toLong())
                    insertSummary.executeInsert()
                }
            } finally {
                insertSummary.close()
            }

            val now = System.currentTimeMillis()
            val allClusters = HashSet<String>(result.assignments.values)
            val existingClusterToPerson = HashSet<String>()
            if (!clearExisting && allClusters.isNotEmpty()) {
                db.rawQuery(
                    "SELECT cluster_id FROM cluster_person WHERE engine_id = ?",
                    arrayOf(engineId)
                ).use { c ->
                    while (c.moveToNext()) {
                        c.getString(0)?.let { existingClusterToPerson.add(it) }
                    }
                }
            }
            val insertPerson = db.compileStatement(
                "INSERT OR IGNORE INTO people (person_id, engine_id, display_name, is_hidden, is_pinned, updated_at) VALUES (?, ?, '', 0, 0, ?)"
            )
            val insertClusterPerson = db.compileStatement(
                "INSERT OR REPLACE INTO cluster_person (cluster_id, person_id, engine_id) VALUES (?, ?, ?)"
            )
            try {
                for (cid in allClusters) {
                    if (cid in existingClusterToPerson) continue
                    val preservedPersonId = result.clusterToPersonId[cid]
                    val pid = preservedPersonId ?: "person_${UUID.randomUUID().toString().replace("-", "").take(16)}"
                    insertPerson.clearBindings()
                    insertPerson.bindString(1, pid)
                    insertPerson.bindString(2, engineId)
                    insertPerson.bindLong(3, now)
                    insertPerson.executeInsert()

                    insertClusterPerson.clearBindings()
                    insertClusterPerson.bindString(1, cid)
                    insertClusterPerson.bindString(2, pid)
                    insertClusterPerson.bindString(3, engineId)
                    insertClusterPerson.executeInsert()
                }
            } finally {
                insertPerson.close()
                insertClusterPerson.close()
            }
            if (clearExisting) {
                db.execSQL(
                    "DELETE FROM people WHERE engine_id = ? AND COALESCE(auto_detected_pet, 0) = 0 " +
                        "AND COALESCE(display_name, '') = '' AND COALESCE(is_hidden, 0) = 0 " +
                        "AND COALESCE(is_pinned, 0) = 0 AND COALESCE(is_me, 0) = 0 " +
                        "AND person_id NOT IN (SELECT person_id FROM cluster_person WHERE engine_id = ?) " +
                        "AND person_id NOT IN (SELECT person_id FROM pet_detections WHERE engine_id = ?)",
                    arrayOf(engineId, engineId, engineId)
                )
            }
            setFaceMeta(db, metaKey(engineId, FACE_KEY_GROUPING_DIRTY), "0")
            setFaceMeta(db, metaKey(engineId, FACE_KEY_GROUPING_ERROR), "")
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        cache.invalidateCaches(engineId)
        FaceStoreEvents.notifyAllUpdated()
    }

    fun getFailedMedia(engineId: String = YoloFaceConstants.ENGINE_ID): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        readableDb().rawQuery(
            "SELECT media_uri, COALESCE(error_message, '') FROM indexed_media WHERE status = 'FAILED' AND engine_id = ?",
            arrayOf(engineId)
        ).use { c ->
            while (c.moveToNext()) out.add(c.getString(0) to c.getString(1))
        }
        return out
    }

    fun indexedMediaCount(
        uris: Collection<String>,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ): Int {
        val done = getIndexedMediaUris(engineId)
        return if (uris.isEmpty()) done.size else uris.count { it in done }
    }

    fun failedMediaCount(
        uris: Collection<String>,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ): Int {
        val failed = getFailedMedia(engineId).map { it.first }.toHashSet()
        return if (uris.isEmpty()) failed.size else uris.count { it in failed }
    }

    fun getIndexedMediaUris(engineId: String = YoloFaceConstants.ENGINE_ID): Set<String> {
        val set = HashSet<String>()
        readableDb().rawQuery(
            "SELECT media_uri FROM indexed_media WHERE status = 'DONE' AND engine_id = ?",
            arrayOf(engineId)
        ).use { c ->
            while (c.moveToNext()) set.add(c.getString(0))
        }
        return set
    }

    fun getCachedMediaIndexedInfo(
        mediaUri: String,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ): Pair<Boolean, FaceClusterStore.MediaIndexedInfo?> {
        val v = FaceStoreEvents.currentMediaVersion()
        val entry = cache.mediaIndexedInfoCache["$engineId|$mediaUri"]
        return if (entry != null && entry.first == v) true to entry.second else false to null
    }

    fun getMediaIndexedInfo(
        mediaUri: String,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ): FaceClusterStore.MediaIndexedInfo? {
        val v = FaceStoreEvents.currentMediaVersion()
        val key = "$engineId|$mediaUri"
        cache.mediaIndexedInfoCache[key]?.let { if (it.first == v) return it.second }
        var result: FaceClusterStore.MediaIndexedInfo? = null
        readableDb().rawQuery(
            "SELECT media_uri, status, face_count, error_message, indexed_at FROM indexed_media WHERE media_uri = ? AND engine_id = ?",
            arrayOf(mediaUri, engineId)
        ).use { c ->
            if (c.moveToFirst()) {
                result = FaceClusterStore.MediaIndexedInfo(
                    mediaUri = c.getString(0),
                    engineId = engineId,
                    status = c.getString(1),
                    faceCount = c.getInt(2),
                    errorMessage = c.getString(3),
                    indexedAt = c.getLong(4)
                )
            }
        }
        if (FaceStoreEvents.currentMediaVersion() == v) {
            cache.trimMediaCachesIfNeeded()
            cache.mediaIndexedInfoCache[key] = v to result
        }
        return result
    }

    fun getEngineIndexingSnapshot(
        scopedUris: Collection<String>,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ): FaceClusterStore.EngineIndexingSnapshot {
        val scope = scopedUris.toHashSet()
        var indexed = 0
        var withFaces = 0
        var totalFaces = 0
        val failedList = ArrayList<Pair<String, String>>()
        readableDb().rawQuery(
            "SELECT media_uri, status, face_count, error_message FROM indexed_media WHERE engine_id = ?",
            arrayOf(engineId)
        ).use { c ->
            while (c.moveToNext()) {
                val uri = c.getString(0)
                if (scope.isNotEmpty() && uri !in scope) continue
                val status = c.getString(1)
                val faces = c.getInt(2)
                if (status == "DONE") {
                    indexed++
                    if (faces > 0) withFaces++
                    totalFaces += faces
                } else if (status == "FAILED") {
                    failedList.add(uri to c.getString(3).orEmpty())
                }
            }
        }
        return FaceClusterStore.EngineIndexingSnapshot(indexed, withFaces, totalFaces, failedList.size, failedList)
    }

    fun mediaWithFacesCount(
        uris: Collection<String>,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ): Int {
        val withFaces = queryDao.getMediaUrisWithFaces(engineId)
        return if (uris.isEmpty()) withFaces.size else uris.count { it in withFaces }
    }

    fun indexedFaceCount(engineId: String = YoloFaceConstants.ENGINE_ID): Int =
        querySingleInt(readableDb(), "SELECT COUNT(*) FROM faces WHERE engine_id = ?", arrayOf(engineId)) ?: 0

    fun faceEmbeddingCount(
        engineId: String = YoloFaceConstants.ENGINE_ID,
        @Suppress("UNUSED_PARAMETER") modelVersion: String = YoloFaceConstants.MODEL_VERSION
    ): Int = indexedFaceCount(engineId)

    fun unassignedFaceCount(
        engineId: String = YoloFaceConstants.ENGINE_ID,
        @Suppress("UNUSED_PARAMETER") modelVersion: String = YoloFaceConstants.MODEL_VERSION
    ): Int = querySingleInt(
        readableDb(),
        "SELECT COUNT(*) FROM faces f LEFT JOIN face_clusters fc ON f.face_id = fc.face_id WHERE f.engine_id = ? AND fc.face_id IS NULL",
        arrayOf(engineId)
    ) ?: 0

    fun personCount(engineId: String = YoloFaceConstants.ENGINE_ID): Int =
        queryDao.loadVisiblePeopleCached(engineId).size

    fun summaries(engineId: String = YoloFaceConstants.ENGINE_ID): List<FaceClusterSummary> =
        queryDao.loadVisiblePeopleCached(engineId).map { FaceClusterSummary(it.id, it.displayName, it.faceCount, it.sampleUri) }

    fun getCachedGroupingRequired(engineId: String = YoloFaceConstants.ENGINE_ID): Boolean? {
        val v = FaceStoreEvents.currentFaceMembershipVersion()
        val entry = cache.groupingRequiredCacheByEngine[engineId]
        return if (entry != null && entry.first == v) entry.second else null
    }

    fun isGroupingRequired(
        engineId: String = YoloFaceConstants.ENGINE_ID,
        @Suppress("UNUSED_PARAMETER") modelVersion: String = YoloFaceConstants.MODEL_VERSION,
        @Suppress("UNUSED_PARAMETER") strategyVersion: String = FaceClustering.STRATEGY_VERSION
    ): Boolean {
        val v = FaceStoreEvents.currentFaceMembershipVersion()
        cache.groupingRequiredCacheByEngine[engineId]?.let { if (it.first == v) return it.second }
        val db = readableDb()
        val required = if (getFaceMeta(db, metaKey(engineId, FACE_KEY_GROUPING_DIRTY)) == "1") {
            true
        } else {
            db.rawQuery(
                "SELECT 1 FROM faces f LEFT JOIN face_clusters fc ON f.face_id = fc.face_id WHERE f.engine_id = ? AND fc.face_id IS NULL LIMIT 1",
                arrayOf(engineId)
            ).use { it.moveToFirst() }
        }
        if (FaceStoreEvents.currentFaceMembershipVersion() == v) {
            cache.groupingRequiredCacheByEngine[engineId] = v to required
        }
        return required
    }

    fun groupingFailure(
        engineId: String = YoloFaceConstants.ENGINE_ID,
        @Suppress("UNUSED_PARAMETER") modelVersion: String = YoloFaceConstants.MODEL_VERSION,
        @Suppress("UNUSED_PARAMETER") strategyVersion: String = FaceClustering.STRATEGY_VERSION
    ): String? = getFaceMeta(readableDb(), metaKey(engineId, FACE_KEY_GROUPING_ERROR))?.takeIf(String::isNotBlank)

    fun markGroupingPending(
        engineId: String = YoloFaceConstants.ENGINE_ID,
        @Suppress("UNUSED_PARAMETER") modelVersion: String = YoloFaceConstants.MODEL_VERSION,
        @Suppress("UNUSED_PARAMETER") strategyVersion: String = FaceClustering.STRATEGY_VERSION
    ) {
        setFaceMeta(writableDb(), metaKey(engineId, FACE_KEY_GROUPING_DIRTY), "1")
        cache.groupingRequiredCacheByEngine.remove(engineId)
        setFaceMeta(writableDb(), metaKey(engineId, FACE_KEY_GROUPING_ERROR), "")
    }

    fun markGroupingCompleted(
        engineId: String = YoloFaceConstants.ENGINE_ID,
        @Suppress("UNUSED_PARAMETER") modelVersion: String = YoloFaceConstants.MODEL_VERSION,
        @Suppress("UNUSED_PARAMETER") strategyVersion: String = FaceClustering.STRATEGY_VERSION,
        @Suppress("UNUSED_PARAMETER") peopleCount: Int = 0,
        @Suppress("UNUSED_PARAMETER") faceCount: Int = 0
    ) {
        setFaceMeta(writableDb(), metaKey(engineId, FACE_KEY_GROUPING_DIRTY), "0")
        cache.groupingRequiredCacheByEngine.remove(engineId)
        setFaceMeta(writableDb(), metaKey(engineId, FACE_KEY_GROUPING_ERROR), "")
    }

    fun markGroupingFailed(
        engineId: String = YoloFaceConstants.ENGINE_ID,
        @Suppress("UNUSED_PARAMETER") modelVersion: String = YoloFaceConstants.MODEL_VERSION,
        @Suppress("UNUSED_PARAMETER") strategyVersion: String = FaceClustering.STRATEGY_VERSION,
        error: String
    ) {
        setFaceMeta(writableDb(), metaKey(engineId, FACE_KEY_GROUPING_ERROR), error)
    }

    private fun loadUnassignedFaceNodes(
        engineId: String,
        cachedLocations: Map<String, PhotoMapLocationCache.CachedLocation>
    ): List<FaceClustering.FaceNode> {
        val db = readableDb()
        val rejected = HashMap<String, MutableSet<String>>()
        db.rawQuery(
            """
            SELECT npf.face_id, npf.cluster_id
            FROM not_person_feedback npf
            JOIN faces f ON npf.face_id = f.face_id
            LEFT JOIN face_clusters fc ON f.face_id = fc.face_id
            WHERE f.engine_id = ? AND fc.face_id IS NULL
            """.trimIndent(),
            arrayOf(engineId)
        ).use { c ->
            while (c.moveToNext()) {
                rejected.getOrPut(c.getString(0)) { HashSet() }.add(c.getString(1))
            }
        }
        val nodes = ArrayList<FaceClustering.FaceNode>()
        val sql = """
            SELECT f.face_id, f.embedding, f.creation_time, f.score, f.blur, f.is_sideways,
                   f.media_uri, f.box_left, f.box_top, f.box_right, f.box_bottom
            FROM faces f
            LEFT JOIN face_clusters fc ON f.face_id = fc.face_id
            WHERE f.engine_id = ? AND fc.face_id IS NULL
        """.trimIndent()
        db.rawQuery(sql, arrayOf(engineId)).use { c ->
            while (c.moveToNext()) {
                val fid = c.getString(0)
                val emb = FaceClusterStore.decodeFloatArray(c.getBlob(1))
                if (emb.isEmpty()) continue
                val time = c.getLong(2)
                val score = c.getFloat(3)
                val blur = c.getFloat(4)
                val sideways = c.getInt(5) != 0
                val mediaUri = c.getString(6)
                val boxW = (c.getFloat(9) - c.getFloat(7)).coerceAtLeast(0f)
                val boxH = (c.getFloat(10) - c.getFloat(8)).coerceAtLeast(0f)
                val bad = blur < YoloFaceConstants.LAPLACIAN_HARD_THRESHOLD ||
                    score < YoloFaceConstants.MIN_QUALITY_FACE_SCORE ||
                    sideways
                val quality = YoloFacePipeline.computeContinuousQuality(
                    score = score,
                    blurValue = blur,
                    isSideways = sideways,
                    boxWidthNorm = boxW,
                    boxHeightNorm = boxH
                )
                val isVideo = !mediaUri.isNullOrBlank() && queryDao.looksLikeVideoUriString(mediaUri)
                val locPoint = if (!mediaUri.isNullOrBlank()) cachedLocations[mediaUri]?.point else null
                nodes.add(
                    FaceClustering.FaceNode(
                        faceId = fid,
                        embedding = emb,
                        creationTime = time,
                        clusterId = null,
                        bad = bad,
                        rejectedClusterIds = rejected[fid].orEmpty(),
                        mediaUri = mediaUri,
                        quality = quality,
                        isVideo = isVideo,
                        latitude = locPoint?.latitude,
                        longitude = locPoint?.longitude
                    )
                )
            }
        }
        return nodes
    }

    private fun loadOrphanClusterFaceNodes(
        engineId: String,
        minFaces: Int,
        cachedLocations: Map<String, PhotoMapLocationCache.CachedLocation>
    ): Pair<List<FaceClustering.FaceNode>, Set<String>> {
        val db = readableDb()
        val orphanClusters = HashSet<String>()
        db.rawQuery(
            """
            SELECT cs.cluster_id
            FROM cluster_summary cs
            JOIN cluster_person cp ON cs.cluster_id = cp.cluster_id AND cp.engine_id = cs.engine_id
            JOIN people p ON cp.person_id = p.person_id AND p.engine_id = cp.engine_id
            WHERE cs.engine_id = ?
              AND cs.count < ?
              AND COALESCE(p.display_name, '') = ''
              AND COALESCE(p.is_hidden, 0) = 0
              AND COALESCE(p.is_pinned, 0) = 0
              AND COALESCE(p.is_me, 0) = 0
            """.trimIndent(),
            arrayOf(engineId, minFaces.toString())
        ).use { c ->
            while (c.moveToNext()) {
                c.getString(0)?.let { orphanClusters.add(it) }
            }
        }
        if (orphanClusters.isEmpty()) return emptyList<FaceClustering.FaceNode>() to emptySet()

        val rejected = HashMap<String, MutableSet<String>>()
        db.rawQuery(
            """
            SELECT npf.face_id, npf.cluster_id
            FROM not_person_feedback npf
            JOIN faces f ON npf.face_id = f.face_id
            WHERE f.engine_id = ?
            """.trimIndent(),
            arrayOf(engineId)
        ).use { c ->
            while (c.moveToNext()) {
                rejected.getOrPut(c.getString(0)) { HashSet() }.add(c.getString(1))
            }
        }

        val nodes = ArrayList<FaceClustering.FaceNode>()
        for (chunk in orphanClusters.chunked(100)) {
            val placeholders = chunk.joinToString(",") { "?" }
            val sql = """
                SELECT f.face_id, f.embedding, f.creation_time, f.score, f.blur, f.is_sideways,
                       f.media_uri, f.box_left, f.box_top, f.box_right, f.box_bottom, fc.cluster_id
                FROM face_clusters fc
                JOIN faces f ON fc.face_id = f.face_id AND f.engine_id = fc.engine_id
                WHERE fc.engine_id = ? AND fc.cluster_id IN ($placeholders)
            """.trimIndent()
            val args = Array(chunk.size + 1) { idx -> if (idx == 0) engineId else chunk[idx - 1] }
            db.rawQuery(sql, args).use { c ->
                while (c.moveToNext()) {
                    val fid = c.getString(0)
                    val emb = FaceClusterStore.decodeFloatArray(c.getBlob(1))
                    if (emb.isEmpty()) continue
                    val time = c.getLong(2)
                    val score = c.getFloat(3)
                    val blur = c.getFloat(4)
                    val sideways = c.getInt(5) != 0
                    val mediaUri = c.getString(6)
                    val boxW = (c.getFloat(9) - c.getFloat(7)).coerceAtLeast(0f)
                    val boxH = (c.getFloat(10) - c.getFloat(8)).coerceAtLeast(0f)
                    val cid = c.getString(11)
                    val bad = blur < YoloFaceConstants.LAPLACIAN_HARD_THRESHOLD ||
                        score < YoloFaceConstants.MIN_QUALITY_FACE_SCORE ||
                        sideways
                    val quality = YoloFacePipeline.computeContinuousQuality(
                        score = score,
                        blurValue = blur,
                        isSideways = sideways,
                        boxWidthNorm = boxW,
                        boxHeightNorm = boxH
                    )
                    val isVideo = !mediaUri.isNullOrBlank() && queryDao.looksLikeVideoUriString(mediaUri)
                    val locPoint = if (!mediaUri.isNullOrBlank()) cachedLocations[mediaUri]?.point else null
                    nodes.add(
                        FaceClustering.FaceNode(
                            faceId = fid,
                            embedding = emb,
                            creationTime = time,
                            clusterId = cid,
                            bad = bad,
                            rejectedClusterIds = rejected[fid].orEmpty(),
                            mediaUri = mediaUri,
                            quality = quality,
                            isVideo = isVideo,
                            latitude = locPoint?.latitude,
                            longitude = locPoint?.longitude
                        )
                    )
                }
            }
        }
        return nodes to orphanClusters
    }

    private fun loadExistingClusterSeeds(
        engineId: String,
        cachedLocations: Map<String, PhotoMapLocationCache.CachedLocation>
    ): List<FaceClustering.ExistingClusterSeed> {
        val db = readableDb()
        val means = loadClusterMeans(engineId)
        if (means.isEmpty()) return emptyList()

        val lockedByCluster = HashMap<String, String>()
        db.rawQuery(
            """
            SELECT cp.cluster_id, cp.person_id
            FROM cluster_person cp
            JOIN people p ON cp.person_id = p.person_id AND p.engine_id = cp.engine_id
            WHERE cp.engine_id = ?
              AND (COALESCE(p.display_name, '') != '' OR COALESCE(p.is_hidden, 0) = 1
                   OR COALESCE(p.is_pinned, 0) = 1 OR COALESCE(p.is_me, 0) = 1)
            """.trimIndent(),
            arrayOf(engineId)
        ).use { c ->
            while (c.moveToNext()) {
                val cid = c.getString(0) ?: continue
                val pid = c.getString(1) ?: continue
                lockedByCluster[cid] = pid
            }
        }

        val mediaUrisByCluster = HashMap<String, HashSet<String>>(means.size * 2)
        val timesByCluster = HashMap<String, ArrayList<Long>>(means.size * 2)
        val locsByCluster = HashMap<String, ArrayList<Pair<Double, Double>>>(means.size * 2)
        db.rawQuery(
            """
            SELECT fc.cluster_id, f.media_uri, f.creation_time
            FROM face_clusters fc
            JOIN faces f ON fc.face_id = f.face_id AND f.engine_id = fc.engine_id
            WHERE fc.engine_id = ?
            """.trimIndent(),
            arrayOf(engineId)
        ).use { c ->
            while (c.moveToNext()) {
                val cid = c.getString(0) ?: continue
                if (cid !in means) continue
                val uri = c.getString(1)
                if (!uri.isNullOrBlank()) {
                    if (!queryDao.looksLikeVideoUriString(uri)) {
                        mediaUrisByCluster.getOrPut(cid) { HashSet() }.add(uri)
                    }
                    val loc = cachedLocations[uri]?.point
                    if (loc != null) {
                        locsByCluster.getOrPut(cid) { ArrayList() }.add(loc.latitude to loc.longitude)
                    }
                }
                val ts = c.getLong(2)
                if (ts > 0L) {
                    timesByCluster.getOrPut(cid) { ArrayList() }.add(ts)
                }
            }
        }

        val minCoreFaces = FaceRecognitionSettings.minGroupFaces(appContext, engineId).coerceAtLeast(2)
        val seeds = ArrayList<FaceClustering.ExistingClusterSeed>(means.size)
        for ((cid, cm) in means) {
            val lockedPid = lockedByCluster[cid]
            seeds.add(
                FaceClustering.ExistingClusterSeed(
                    clusterId = cid,
                    mean = cm.mean,
                    count = cm.count,
                    lockedPersonId = lockedPid,
                    mediaUris = mediaUrisByCluster[cid].orEmpty(),
                    captureTimesMillis = timesByCluster[cid].orEmpty(),
                    locations = locsByCluster[cid].orEmpty(),
                    isCore = cm.count >= minCoreFaces || lockedPid != null
                )
            )
        }
        return seeds
    }

    private fun loadFaceNodes(engineId: String): List<FaceClustering.FaceNode> {
        val rejected = HashMap<String, MutableSet<String>>()
        readableDb().rawQuery("SELECT face_id, cluster_id FROM not_person_feedback", null).use { c ->
            while (c.moveToNext()) {
                rejected.getOrPut(c.getString(0)) { HashSet() }.add(c.getString(1))
            }
        }
        val lockedPeople = HashSet<String>()
        readableDb().rawQuery(
            """
            SELECT person_id FROM people
            WHERE engine_id = ?
              AND (COALESCE(display_name, '') != '' OR COALESCE(is_hidden, 0) = 1
                   OR COALESCE(is_pinned, 0) = 1 OR COALESCE(is_me, 0) = 1)
            """.trimIndent(),
            arrayOf(engineId)
        ).use { c ->
            while (c.moveToNext()) {
                c.getString(0)?.takeIf { it.isNotBlank() }?.let { lockedPeople.add(it) }
            }
        }
        val cachedLocations = runCatching {
            PhotoMapLocationCache.getInstance(appContext).loadAll()
        }.getOrDefault(emptyMap())
        val nodes = ArrayList<FaceClustering.FaceNode>()
        val sql = """
            SELECT f.face_id, f.embedding, f.creation_time, fc.cluster_id, f.score, f.blur, f.is_sideways,
                   f.media_uri, f.box_left, f.box_top, f.box_right, f.box_bottom, cp.person_id
            FROM faces f
            LEFT JOIN face_clusters fc ON f.face_id = fc.face_id
            LEFT JOIN cluster_person cp ON fc.cluster_id = cp.cluster_id
            WHERE f.engine_id = ?
        """.trimIndent()
        readableDb().rawQuery(sql, arrayOf(engineId)).use { c ->
            while (c.moveToNext()) {
                val fid = c.getString(0)
                val emb = FaceClusterStore.decodeFloatArray(c.getBlob(1))
                if (emb.isEmpty()) continue
                val time = c.getLong(2)
                val cid = c.getString(3)
                val score = c.getFloat(4)
                val blur = c.getFloat(5)
                val sideways = c.getInt(6) != 0
                val mediaUri = c.getString(7)
                val boxW = (c.getFloat(10) - c.getFloat(8)).coerceAtLeast(0f)
                val boxH = (c.getFloat(11) - c.getFloat(9)).coerceAtLeast(0f)
                val priorPersonId = c.getString(12)
                val bad = blur < YoloFaceConstants.LAPLACIAN_HARD_THRESHOLD ||
                    score < YoloFaceConstants.MIN_QUALITY_FACE_SCORE ||
                    sideways
                val quality = YoloFacePipeline.computeContinuousQuality(
                    score = score,
                    blurValue = blur,
                    isSideways = sideways,
                    boxWidthNorm = boxW,
                    boxHeightNorm = boxH
                )
                val isVideo = !mediaUri.isNullOrBlank() && queryDao.looksLikeVideoUriString(mediaUri)
                val locPoint = if (!mediaUri.isNullOrBlank()) cachedLocations[mediaUri]?.point else null
                nodes.add(
                    FaceClustering.FaceNode(
                        faceId = fid,
                        embedding = emb,
                        creationTime = time,
                        clusterId = cid,
                        bad = bad,
                        rejectedClusterIds = rejected[fid].orEmpty(),
                        mediaUri = mediaUri,
                        quality = quality,
                        lockedPersonId = if (priorPersonId != null && priorPersonId in lockedPeople) priorPersonId else null,
                        priorPersonId = priorPersonId,
                        isVideo = isVideo,
                        latitude = locPoint?.latitude,
                        longitude = locPoint?.longitude
                    )
                )
            }
        }
        return nodes
    }

    private fun loadClusterMeans(engineId: String): Map<String, FaceClustering.ClusterMean> {
        val map = HashMap<String, FaceClustering.ClusterMean>()
        readableDb().rawQuery(
            "SELECT cluster_id, avg, count FROM cluster_summary WHERE engine_id = ?",
            arrayOf(engineId)
        ).use { c ->
            while (c.moveToNext()) {
                val avg = FaceClusterStore.decodeFloatArray(c.getBlob(1))
                if (avg.isNotEmpty()) {
                    map[c.getString(0)] = FaceClustering.ClusterMean(avg, c.getInt(2))
                }
            }
        }
        return map
    }
}
