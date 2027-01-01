package com.amresalehin.emre.people.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.amresalehin.emre.gallery.map.PhotoMapLocationCache
import com.amresalehin.emre.people.engine.FaceClustering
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

    // ---- Clustering (Incremental Linear & Complete-Linkage) ----

    /**
     * Low-RAM incremental clustering: decodes embeddings ONLY for unassigned faces and seeds
     * existing clusters from precomputed `cluster_summary` rows + lightweight media/time/GPS metadata.
     */
    fun runIncrementalClustering(
        distanceThreshold: Double = FaceClustering.RECOMMENDED_DISTANCE_THRESHOLD,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ): Int {
        val db = readableDb()
        val hasUnassigned = db.rawQuery(
            "SELECT 1 FROM faces f LEFT JOIN face_clusters fc ON f.face_id = fc.face_id WHERE f.engine_id = ? AND fc.face_id IS NULL LIMIT 1",
            arrayOf(engineId)
        ).use { it.moveToFirst() }
        if (!hasUnassigned) {
            setFaceMeta(writableDb(), metaKey(engineId, FACE_KEY_GROUPING_DIRTY), "0")
            cache.groupingRequiredCacheByEngine.remove(engineId)
            return personCount(engineId)
        }

        val cachedLocations = runCatching {
            PhotoMapLocationCache.getInstance(appContext).loadAll()
        }.getOrDefault(emptyMap())
        val unassignedNodes = loadUnassignedFaceNodes(engineId, cachedLocations)
        if (unassignedNodes.isEmpty()) {
            setFaceMeta(writableDb(), metaKey(engineId, FACE_KEY_GROUPING_DIRTY), "0")
            cache.groupingRequiredCacheByEngine.remove(engineId)
            return personCount(engineId)
        }

        val existingSeeds = loadExistingClusterSeeds(engineId, cachedLocations)
        val result = FaceClustering.clusterIncrementallyFromSeeds(
            unassignedFaces = unassignedNodes,
            existingSeeds = existingSeeds,
            distanceThreshold = distanceThreshold
        )
        persistClusteringResult(result, engineId, clearExisting = false)
        return personCount(engineId)
    }

    /**
     * Immich-style MISSING / orphan refinement pass: sweeps faces stranded in small unnamed,
     * unlocked clusters (`count < minGroupFaces`) against already-established people (`cluster_summary`)
     * without decoding embeddings for established people or resetting any named/edited groups.
     * Returns the number of orphan faces rescued into established clusters.
     */
    fun runMissingFacesRefinementPass(
        distanceThreshold: Double = FaceClustering.RECOMMENDED_DISTANCE_THRESHOLD,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ): Int {
        val minFaces = FaceRecognitionSettings.minGroupFaces(appContext, engineId)
        if (minFaces <= 1) return 0

        val cachedLocations = runCatching {
            PhotoMapLocationCache.getInstance(appContext).loadAll()
        }.getOrDefault(emptyMap())

        val (orphanNodes, orphanClusterIds) = loadOrphanClusterFaceNodes(engineId, minFaces, cachedLocations)
        if (orphanNodes.isEmpty()) return 0

        val allSeeds = loadExistingClusterSeeds(engineId, cachedLocations)
        val establishedSeeds = allSeeds.filter { it.clusterId !in orphanClusterIds && it.isCore }
        if (establishedSeeds.isEmpty()) return 0

        val result = FaceClustering.matchOrphansToEstablishedSeeds(
            orphanFaces = orphanNodes,
            establishedSeeds = establishedSeeds,
            distanceThreshold = distanceThreshold
        )
        if (result.assignments.isEmpty()) return 0

        val db = writableDb()
        db.beginTransaction()
        try {
            val updateFaceCluster = db.compileStatement(
                "INSERT OR REPLACE INTO face_clusters (face_id, cluster_id, engine_id) VALUES (?, ?, ?)"
            )
            try {
                for ((faceId, clusterId) in result.assignments) {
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
                for ((clusterId, mean) in result.means) {
                    updateSummary.clearBindings()
                    updateSummary.bindString(1, clusterId)
                    updateSummary.bindString(2, engineId)
                    updateSummary.bindBlob(3, FaceClusterStore.encodeFloatArray(mean.mean))
                    updateSummary.bindLong(4, mean.count.toLong())
                    updateSummary.executeInsert()
                }
            } finally {
                updateSummary.close()
            }

            // Clean up any orphan clusters/people that became empty after rescuing their faces.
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
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        cache.invalidateCaches(engineId)
        FaceStoreEvents.notifyFaceMembershipUpdated()
        return result.assignments.size
    }

    fun reclusterAll(
        distanceThreshold: Double = FaceClustering.RECOMMENDED_DISTANCE_THRESHOLD,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ): Int {
        val nodes = loadFaceNodes(engineId)
        if (nodes.isEmpty()) return 0
        val result = FaceClustering.recluster(nodes, distanceThreshold)
        persistClusteringResult(result, engineId, clearExisting = true)
        return personCount(engineId)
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
