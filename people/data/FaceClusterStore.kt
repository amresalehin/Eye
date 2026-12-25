package com.amresalehin.emregallery.people.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.graphics.RectF
import com.amresalehin.emregallery.people.engine.FaceClustering
import com.amresalehin.emregallery.people.engine.RawFaceDetection
import com.amresalehin.emregallery.people.engine.YoloFaceConstants
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Lean, engine-isolated SQLite store supporting both YOLO v5 and Buffalo L:
 * - `faces` (detected faces + embeddings + blur/sideways quality metrics, scoped by `engine_id`)
 * - `face_clusters` (face_id -> cluster_id)
 * - `people` (named/hidden/pinned person metadata + optional custom cover face, scoped by `engine_id`)
 * - `cluster_person` (person_id <-> cluster_id mapping; merging people is O(1) reassignment)
 * - `cluster_summary` (precomputed L2-normalized cluster centroids + counts)
 * - `not_person_feedback` (negative feedback so rejected faces/clusters are never re-grouped)
 * - `indexed_media` (scan status per media URI & engine)
 * - `ml_meta` (per-engine clustering status key-value store)
 */
class FaceClusterStore private constructor(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION) {

    data class MediaIndexedInfo(
        val mediaUri: String,
        val engineId: String,
        val status: String,
        val faceCount: Int,
        val errorMessage: String?,
        val indexedAt: Long
    )

    data class EngineIndexingSnapshot(
        val indexedCount: Int,
        val mediaWithFacesCount: Int,
        val totalFacesCount: Int,
        val failedCount: Int,
        val failedMedia: List<Pair<String, String>>
    )

    private val appContext = context.applicationContext
    private val visibleCacheByEngine = ConcurrentHashMap<String, Pair<Long, List<PersonSummary>>>()

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.enableWriteAheadLogging()
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS faces (
                face_id TEXT PRIMARY KEY,
                engine_id TEXT NOT NULL,
                media_uri TEXT NOT NULL,
                face_index INTEGER NOT NULL,
                box_left REAL NOT NULL,
                box_top REAL NOT NULL,
                box_right REAL NOT NULL,
                box_bottom REAL NOT NULL,
                embedding BLOB NOT NULL,
                score REAL NOT NULL,
                blur REAL NOT NULL DEFAULT 10000.0,
                is_sideways INTEGER NOT NULL DEFAULT 0,
                creation_time INTEGER NOT NULL DEFAULT 0,
                model_version TEXT NOT NULL DEFAULT ''
            );
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_faces_engine_media ON faces(engine_id, media_uri);")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_faces_media ON faces(media_uri);")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS face_clusters (
                face_id TEXT PRIMARY KEY,
                cluster_id TEXT NOT NULL,
                engine_id TEXT NOT NULL
            );
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_fc_cluster ON face_clusters(cluster_id);")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_fc_engine ON face_clusters(engine_id);")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS people (
                person_id TEXT PRIMARY KEY,
                engine_id TEXT NOT NULL,
                display_name TEXT NOT NULL DEFAULT '',
                is_hidden INTEGER NOT NULL DEFAULT 0,
                is_pinned INTEGER NOT NULL DEFAULT 0,
                cover_face_id TEXT,
                updated_at INTEGER NOT NULL DEFAULT 0
            );
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_people_engine ON people(engine_id);")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS cluster_person (
                cluster_id TEXT PRIMARY KEY,
                person_id TEXT NOT NULL,
                engine_id TEXT NOT NULL
            );
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_cp_person ON cluster_person(person_id);")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_cp_engine ON cluster_person(engine_id);")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS cluster_summary (
                cluster_id TEXT PRIMARY KEY,
                engine_id TEXT NOT NULL,
                avg BLOB NOT NULL,
                count INTEGER NOT NULL
            );
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_cs_engine ON cluster_summary(engine_id);")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS not_person_feedback (
                face_id TEXT NOT NULL,
                cluster_id TEXT NOT NULL,
                PRIMARY KEY (face_id, cluster_id)
            );
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS indexed_media (
                media_uri TEXT NOT NULL,
                engine_id TEXT NOT NULL,
                status TEXT NOT NULL,
                face_count INTEGER NOT NULL DEFAULT 0,
                error_message TEXT,
                indexed_at INTEGER NOT NULL DEFAULT 0,
                PRIMARY KEY (media_uri, engine_id)
            );
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_im_engine ON indexed_media(engine_id);")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS ml_meta (
                key TEXT PRIMARY KEY,
                value TEXT NOT NULL
            );
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        onCreate(db)
    }

    private fun faceKey(engineId: String, mediaUri: String, faceIndex: Int): String =
        "$engineId|$mediaUri#$faceIndex"

    private fun metaKey(engineId: String, key: String): String = "$engineId:$key"

    private fun invalidateCaches(engineId: String? = null) {
        if (engineId == null) {
            visibleCacheByEngine.clear()
        } else {
            visibleCacheByEngine.remove(engineId)
        }
    }

    // ---- Ingestion & Indexing ----

    fun replaceFacesForMedia(
        mediaUri: String,
        detections: List<RawFaceDetection>,
        creationTimeMs: Long = System.currentTimeMillis(),
        engineId: String = YoloFaceConstants.ENGINE_ID,
        modelVersion: String = YoloFaceConstants.MODEL_VERSION
    ) {
        val db = writableDatabase
        db.beginTransaction()
        try {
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
                    put("embedding", encodeFloatArray(det.embedding))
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
            setMeta(db, metaKey(engineId, KEY_GROUPING_DIRTY), "1")
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        invalidateCaches(engineId)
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
        writableDatabase.insertWithOnConflict("indexed_media", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun clearIndexedMediaForRescan(engineId: String = YoloFaceConstants.ENGINE_ID) {
        writableDatabase.delete("indexed_media", "engine_id = ?", arrayOf(engineId))
        invalidateCaches(engineId)
    }

    fun deleteMediaCompletely(mediaUris: Collection<String>) {
        if (mediaUris.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (uri in mediaUris) {
                db.execSQL("DELETE FROM face_clusters WHERE face_id IN (SELECT face_id FROM faces WHERE media_uri = ?)", arrayOf(uri))
                db.execSQL("DELETE FROM not_person_feedback WHERE face_id IN (SELECT face_id FROM faces WHERE media_uri = ?)", arrayOf(uri))
                db.delete("faces", "media_uri = ?", arrayOf(uri))
                db.delete("indexed_media", "media_uri = ?", arrayOf(uri))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        invalidateCaches()
        FaceStoreEvents.notifyAllUpdated()
    }

    // ---- Clustering (Incremental Linear & Complete-Linkage) ----

    fun runIncrementalClustering(
        distanceThreshold: Double = FaceClustering.RECOMMENDED_DISTANCE_THRESHOLD,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ): Int {
        val nodes = loadFaceNodes(engineId)
        if (nodes.isEmpty()) return 0
        val prevMeans = loadClusterMeans(engineId)
        val result = FaceClustering.clusterIncrementally(nodes, distanceThreshold, prevMeans)
        persistClusteringResult(result, engineId, clearExisting = false)
        return personCount(engineId)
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
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("face_clusters", "engine_id = ?", arrayOf(engineId))
            db.delete("cluster_person", "engine_id = ?", arrayOf(engineId))
            db.delete("cluster_summary", "engine_id = ?", arrayOf(engineId))
            db.delete("people", "engine_id = ?", arrayOf(engineId))
            setMeta(db, metaKey(engineId, KEY_GROUPING_DIRTY), "1")
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        invalidateCaches(engineId)
        FaceStoreEvents.notifyAllUpdated()
    }

    private fun persistClusteringResult(
        result: FaceClustering.ClusteringResult,
        engineId: String,
        clearExisting: Boolean
    ) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            if (clearExisting) {
                db.delete("face_clusters", "engine_id = ?", arrayOf(engineId))
                db.delete("cluster_summary", "engine_id = ?", arrayOf(engineId))
                db.delete("cluster_person", "engine_id = ?", arrayOf(engineId))
            }
            for ((faceId, clusterId) in result.assignments) {
                val cv = ContentValues().apply {
                    put("face_id", faceId)
                    put("cluster_id", clusterId)
                    put("engine_id", engineId)
                }
                db.insertWithOnConflict("face_clusters", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            }
            for ((clusterId, mean) in result.means) {
                val cv = ContentValues().apply {
                    put("cluster_id", clusterId)
                    put("engine_id", engineId)
                    put("avg", encodeFloatArray(mean.mean))
                    put("count", mean.count)
                }
                db.insertWithOnConflict("cluster_summary", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            }
            val now = System.currentTimeMillis()
            val allClusters = HashSet<String>(result.assignments.values)
            for (cid in allClusters) {
                val existingPerson = querySingleString(db, "SELECT person_id FROM cluster_person WHERE cluster_id = ?", arrayOf(cid))
                if (existingPerson == null) {
                    val pid = "person_${UUID.randomUUID().toString().replace("-", "").take(16)}"
                    db.insertWithOnConflict(
                        "people",
                        null,
                        ContentValues().apply {
                            put("person_id", pid)
                            put("engine_id", engineId)
                            put("display_name", "")
                            put("is_hidden", 0)
                            put("is_pinned", 0)
                            put("updated_at", now)
                        },
                        SQLiteDatabase.CONFLICT_IGNORE
                    )
                    db.insertWithOnConflict(
                        "cluster_person",
                        null,
                        ContentValues().apply {
                            put("cluster_id", cid)
                            put("person_id", pid)
                            put("engine_id", engineId)
                        },
                        SQLiteDatabase.CONFLICT_REPLACE
                    )
                }
            }
            setMeta(db, metaKey(engineId, KEY_GROUPING_DIRTY), "0")
            setMeta(db, metaKey(engineId, KEY_GROUPING_ERROR), "")
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        invalidateCaches(engineId)
        FaceStoreEvents.notifyAllUpdated()
    }

    // ---- Person Management (Name, Merge, Split/Remove, Hide, Pin, Cover, Manual Tag) ----

    fun renamePerson(personId: String, newName: String) {
        val clean = newName.trim()
        val cv = ContentValues().apply {
            put("display_name", clean)
            put("updated_at", System.currentTimeMillis())
        }
        writableDatabase.update("people", cv, "person_id = ?", arrayOf(personId))
        invalidateCaches()
        FaceStoreEvents.notifyPeopleUpdated()
    }

    fun setPersonHidden(personId: String, hidden: Boolean) {
        val cv = ContentValues().apply {
            put("is_hidden", if (hidden) 1 else 0)
            put("updated_at", System.currentTimeMillis())
        }
        writableDatabase.update("people", cv, "person_id = ?", arrayOf(personId))
        invalidateCaches()
        FaceStoreEvents.notifyPeopleUpdated()
    }

    fun setPersonPinned(personId: String, pinned: Boolean) {
        val cv = ContentValues().apply {
            put("is_pinned", if (pinned) 1 else 0)
            put("updated_at", System.currentTimeMillis())
        }
        writableDatabase.update("people", cv, "person_id = ?", arrayOf(personId))
        invalidateCaches()
        FaceStoreEvents.notifyPeopleUpdated()
    }

    fun setPersonCoverFace(personId: String, mediaUri: String, faceIndex: Int) {
        val engineId = resolvePersonEngineId(writableDatabase, personId)
        val cv = ContentValues().apply {
            put("cover_face_id", faceKey(engineId, mediaUri, faceIndex))
            put("updated_at", System.currentTimeMillis())
        }
        writableDatabase.update("people", cv, "person_id = ?", arrayOf(personId))
        invalidateCaches(engineId)
        FaceStoreEvents.notifyPeopleUpdated()
    }

    /**
     * O(1) person merge: reassign all cluster_person rows from sourcePersonId -> targetPersonId.
     */
    fun mergePeople(sourcePersonId: String, targetPersonId: String) {
        if (sourcePersonId == targetPersonId) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            val cv = ContentValues().apply { put("person_id", targetPersonId) }
            db.update("cluster_person", cv, "person_id = ?", arrayOf(sourcePersonId))
            db.delete("people", "person_id = ?", arrayOf(sourcePersonId))
            db.update(
                "people",
                ContentValues().apply { put("updated_at", System.currentTimeMillis()) },
                "person_id = ?",
                arrayOf(targetPersonId)
            )
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        invalidateCaches()
        FaceStoreEvents.notifyAllUpdated()
    }

    /**
     * Removes a face from its current person, records `not_person_feedback` for its old cluster,
     * and moves it into a fresh standalone cluster.
     */
    fun removeFaceFromPerson(
        mediaUri: String,
        faceIndex: Int,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ) {
        val faceId = faceKey(engineId, mediaUri, faceIndex)
        val db = writableDatabase
        db.beginTransaction()
        try {
            val oldCluster = querySingleString(db, "SELECT cluster_id FROM face_clusters WHERE face_id = ?", arrayOf(faceId))
            if (oldCluster != null) {
                db.insertWithOnConflict(
                    "not_person_feedback",
                    null,
                    ContentValues().apply {
                        put("face_id", faceId)
                        put("cluster_id", oldCluster)
                    },
                    SQLiteDatabase.CONFLICT_IGNORE
                )
            }
            val newCluster = FaceClustering.newClusterId()
            val newPersonId = "person_${UUID.randomUUID().toString().replace("-", "").take(16)}"
            db.insertWithOnConflict(
                "face_clusters",
                null,
                ContentValues().apply {
                    put("face_id", faceId)
                    put("cluster_id", newCluster)
                    put("engine_id", engineId)
                },
                SQLiteDatabase.CONFLICT_REPLACE
            )
            db.insertWithOnConflict(
                "people",
                null,
                ContentValues().apply {
                    put("person_id", newPersonId)
                    put("engine_id", engineId)
                    put("display_name", "")
                    put("updated_at", System.currentTimeMillis())
                },
                SQLiteDatabase.CONFLICT_IGNORE
            )
            db.insertWithOnConflict(
                "cluster_person",
                null,
                ContentValues().apply {
                    put("cluster_id", newCluster)
                    put("person_id", newPersonId)
                    put("engine_id", engineId)
                },
                SQLiteDatabase.CONFLICT_REPLACE
            )
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        invalidateCaches(engineId)
        FaceStoreEvents.notifyAllUpdated()
    }

    fun assignFaceToPerson(mediaUri: String, faceIndex: Int, targetPersonId: String, engineId: String? = null) {
        val db = writableDatabase
        val resolvedEngine = engineId ?: resolvePersonEngineId(db, targetPersonId)
        val faceId = faceKey(resolvedEngine, mediaUri, faceIndex)
        db.beginTransaction()
        try {
            val targetCluster = querySingleString(
                db,
                "SELECT cluster_id FROM cluster_person WHERE person_id = ? LIMIT 1",
                arrayOf(targetPersonId)
            ) ?: FaceClustering.newClusterId().also { cid ->
                db.insertWithOnConflict(
                    "cluster_person",
                    null,
                    ContentValues().apply {
                        put("cluster_id", cid)
                        put("person_id", targetPersonId)
                        put("engine_id", resolvedEngine)
                    },
                    SQLiteDatabase.CONFLICT_REPLACE
                )
            }
            db.insertWithOnConflict(
                "face_clusters",
                null,
                ContentValues().apply {
                    put("face_id", faceId)
                    put("cluster_id", targetCluster)
                    put("engine_id", resolvedEngine)
                },
                SQLiteDatabase.CONFLICT_REPLACE
            )
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        invalidateCaches(resolvedEngine)
        FaceStoreEvents.notifyAllUpdated()
    }

    fun createPersonWithName(name: String, engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)): String {
        val pid = "person_${UUID.randomUUID().toString().replace("-", "").take(16)}"
        val cid = FaceClustering.newClusterId()
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.insertWithOnConflict(
                "people",
                null,
                ContentValues().apply {
                    put("person_id", pid)
                    put("engine_id", engineId)
                    put("display_name", name.trim())
                    put("updated_at", System.currentTimeMillis())
                },
                SQLiteDatabase.CONFLICT_REPLACE
            )
            db.insertWithOnConflict(
                "cluster_person",
                null,
                ContentValues().apply {
                    put("cluster_id", cid)
                    put("person_id", pid)
                    put("engine_id", engineId)
                },
                SQLiteDatabase.CONFLICT_REPLACE
            )
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        invalidateCaches(engineId)
        FaceStoreEvents.notifyPeopleUpdated()
        return pid
    }

    fun ensurePersonForFace(
        mediaUri: String,
        faceIndex: Int,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ): String {
        val faceId = faceKey(engineId, mediaUri, faceIndex)
        val db = writableDatabase
        val existing = querySingleString(
            db,
            """
            SELECT cp.person_id FROM face_clusters fc
            JOIN cluster_person cp ON fc.cluster_id = cp.cluster_id
            WHERE fc.face_id = ?
            """.trimIndent(),
            arrayOf(faceId)
        )
        if (existing != null) return existing
        val pid = createPersonWithName("", engineId)
        assignFaceToPerson(mediaUri, faceIndex, pid, engineId)
        return pid
    }

    fun addManualFaceTag(
        mediaUri: String,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        targetPersonId: String? = null,
        newPersonName: String? = null,
        rawEmbedding: FloatArray? = null,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ): String {
        val pid = targetPersonId ?: createPersonWithName(newPersonName.orEmpty(), engineId)
        val resolvedEngine = if (targetPersonId != null) resolvePersonEngineId(writableDatabase, targetPersonId) else engineId
        val nextIdx = (querySingleInt(
            readableDatabase,
            "SELECT MAX(face_index) FROM faces WHERE media_uri = ? AND engine_id = ?",
            arrayOf(mediaUri, resolvedEngine)
        ) ?: -1) + 1
        val faceId = faceKey(resolvedEngine, mediaUri, nextIdx)
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.insertWithOnConflict(
                "faces",
                null,
                ContentValues().apply {
                    put("face_id", faceId)
                    put("engine_id", resolvedEngine)
                    put("media_uri", mediaUri)
                    put("face_index", nextIdx)
                    put("box_left", left)
                    put("box_top", top)
                    put("box_right", right)
                    put("box_bottom", bottom)
                    put("embedding", encodeFloatArray(rawEmbedding ?: FloatArray(0)))
                    put("score", 1.0f)
                    put("blur", 10_000f)
                    put("is_sideways", 0)
                    put("creation_time", System.currentTimeMillis())
                    put("model_version", resolvedEngine)
                },
                SQLiteDatabase.CONFLICT_REPLACE
            )
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        assignFaceToPerson(mediaUri, nextIdx, pid, resolvedEngine)
        return pid
    }

    fun updateFaceBoundingBox(
        mediaUri: String,
        faceIndex: Int,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        engineId: String? = null
    ) {
        val cv = ContentValues().apply {
            put("box_left", left)
            put("box_top", top)
            put("box_right", right)
            put("box_bottom", bottom)
        }
        if (engineId != null) {
            writableDatabase.update("faces", cv, "face_id = ?", arrayOf(faceKey(engineId, mediaUri, faceIndex)))
        } else {
            writableDatabase.update("faces", cv, "media_uri = ? AND face_index = ?", arrayOf(mediaUri, faceIndex.toString()))
        }
        FaceThumbnailFetcher.clearMetadataCache()
        invalidateCaches(engineId)
        FaceStoreEvents.notifyAllUpdated()
    }

    fun deleteFace(mediaUri: String, faceIndex: Int, engineId: String? = null) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            if (engineId != null) {
                val fid = faceKey(engineId, mediaUri, faceIndex)
                db.delete("face_clusters", "face_id = ?", arrayOf(fid))
                db.delete("not_person_feedback", "face_id = ?", arrayOf(fid))
                db.delete("faces", "face_id = ?", arrayOf(fid))
            } else {
                db.execSQL(
                    "DELETE FROM face_clusters WHERE face_id IN (SELECT face_id FROM faces WHERE media_uri = ? AND face_index = ?)",
                    arrayOf(mediaUri, faceIndex.toString())
                )
                db.execSQL(
                    "DELETE FROM not_person_feedback WHERE face_id IN (SELECT face_id FROM faces WHERE media_uri = ? AND face_index = ?)",
                    arrayOf(mediaUri, faceIndex.toString())
                )
                db.delete("faces", "media_uri = ? AND face_index = ?", arrayOf(mediaUri, faceIndex.toString()))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        invalidateCaches(engineId)
        FaceStoreEvents.notifyAllUpdated()
    }


    fun loadAllPeopleCached(engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)): List<PersonSummary> =
        loadAllPeople(engineId)

    fun dismissFaces(
        faces: List<Pair<String, Int>>,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ) {
        for ((uri, idx) in faces) {
            removeFaceFromPerson(uri, idx, engineId)
        }
    }

    fun assignFacesToPerson(
        faces: List<Pair<String, Int>>,
        targetPersonId: String,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ) {
        for ((uri, idx) in faces) {
            assignFaceToPerson(uri, idx, targetPersonId, engineId)
        }
    }

    fun splitFacesIntoNewPerson(
        faces: List<Pair<String, Int>>,
        newPersonName: String = "",
        engineId: String = YoloFaceConstants.ENGINE_ID
    ): String {
        val pid = createPersonWithName(newPersonName, engineId)
        for ((uri, idx) in faces) {
            assignFaceToPerson(uri, idx, pid, engineId)
        }
        return pid
    }


    fun getFailedMedia(engineId: String = YoloFaceConstants.ENGINE_ID): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        readableDatabase.rawQuery(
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

    // ---- Queries & Caching ----

    fun prewarmActivePeopleCache(context: Context) {
        runCatching { loadVisiblePeopleCached(FaceRecognitionSettings.getActiveEngine(context)) }
    }

    fun getCachedVisiblePeople(engineId: String = YoloFaceConstants.ENGINE_ID): List<PersonSummary>? =
        visibleCacheByEngine[engineId]?.second

    fun isVisiblePeopleCacheFresh(engineId: String = YoloFaceConstants.ENGINE_ID): Boolean {
        val entry = visibleCacheByEngine[engineId] ?: return false
        return entry.first == FaceStoreEvents.currentVersion()
    }

    fun loadVisiblePeopleCached(engineId: String = YoloFaceConstants.ENGINE_ID): List<PersonSummary> {
        val v = FaceStoreEvents.currentVersion()
        val cached = visibleCacheByEngine[engineId]
        if (cached != null && cached.first == v) return cached.second
        val minFaces = FaceRecognitionSettings.minGroupFaces(appContext, engineId)
        val loaded = loadPeople(engineId = engineId, includeHidden = false, minFacesForUnnamed = minFaces)
        visibleCacheByEngine[engineId] = v to loaded
        return loaded
    }

    fun loadHiddenPeople(engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)): List<PersonSummary> =
        loadPeople(engineId = engineId, includeHidden = true, minFacesForUnnamed = 1).filter { it.isHidden }

    fun loadAllPeople(engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)): List<PersonSummary> =
        loadPeople(engineId = engineId, includeHidden = true, minFacesForUnnamed = 1)

    private fun loadPeople(engineId: String, includeHidden: Boolean, minFacesForUnnamed: Int): List<PersonSummary> {
        val whereClause = if (includeHidden) "WHERE p.engine_id = ?" else "WHERE p.engine_id = ? AND p.is_hidden = 0"
        val sql = """
            SELECT
                p.person_id,
                p.display_name,
                p.is_hidden,
                p.is_pinned,
                p.cover_face_id,
                p.updated_at,
                COUNT(DISTINCT fc.face_id) AS face_count,
                COUNT(DISTINCT cp.cluster_id) AS cluster_count
            FROM people p
            JOIN cluster_person cp ON p.person_id = cp.person_id
            JOIN face_clusters fc ON cp.cluster_id = fc.cluster_id
            JOIN faces f ON fc.face_id = f.face_id
            $whereClause
            GROUP BY p.person_id
            ORDER BY p.is_pinned DESC, (CASE WHEN LENGTH(TRIM(p.display_name)) > 0 THEN 0 ELSE 1 END) ASC, face_count DESC
        """.trimIndent()

        val result = ArrayList<PersonSummary>()
        readableDatabase.rawQuery(sql, arrayOf(engineId)).use { c ->
            while (c.moveToNext()) {
                val pid = c.getString(0)
                val name = c.getString(1).orEmpty()
                val hidden = c.getInt(2) != 0
                val pinned = c.getInt(3) != 0
                val coverFaceId = c.getString(4)
                val updatedAt = c.getLong(5)
                val count = c.getInt(6)
                val clusterCount = c.getInt(7)
                val isNamed = name.isNotBlank()
                if (!isNamed && !hidden && count < minFacesForUnnamed) continue

                val portrait = pickPortraitFace(pid, coverFaceId, engineId)
                result.add(
                    PersonSummary(
                        id = pid,
                        displayName = name,
                        faceCount = count,
                        sampleUri = portrait?.mediaUri,
                        isHidden = hidden,
                        isNamed = isNamed,
                        clusterCount = clusterCount,
                        updatedAt = updatedAt,
                        engineId = engineId,
                        portraitUri = portrait?.mediaUri,
                        portraitFaceIndex = portrait?.faceIndex,
                        portraitBounds = portrait?.let { RectF(it.boxLeft, it.boxTop, it.boxRight, it.boxBottom) },
                        isPinned = pinned
                    )
                )
            }
        }
        return result
    }

    private fun pickPortraitFace(personId: String, coverFaceId: String?, engineId: String): StoredFace? {
        if (!coverFaceId.isNullOrBlank()) {
            getFaceById(coverFaceId)?.let { return it }
        }
        val sql = """
            SELECT f.media_uri, f.face_index, fc.cluster_id, f.box_left, f.box_top, f.box_right, f.box_bottom, f.score, f.blur, f.is_sideways
            FROM faces f
            JOIN face_clusters fc ON f.face_id = fc.face_id
            JOIN cluster_person cp ON fc.cluster_id = cp.cluster_id
            WHERE cp.person_id = ?
            ORDER BY f.is_sideways ASC, f.score DESC, f.blur DESC, f.media_uri ASC, f.face_index ASC
            LIMIT 1
        """.trimIndent()
        readableDatabase.rawQuery(sql, arrayOf(personId)).use { c ->
            if (c.moveToFirst()) {
                return StoredFace(
                    mediaUri = c.getString(0),
                    faceIndex = c.getInt(1),
                    clusterId = c.getString(2),
                    embedding = FloatArray(0),
                    personId = personId,
                    boxLeft = c.getFloat(3),
                    boxTop = c.getFloat(4),
                    boxRight = c.getFloat(5),
                    boxBottom = c.getFloat(6),
                    confidence = c.getFloat(7),
                    blurValue = c.getFloat(8),
                    isSideways = c.getInt(9) != 0,
                    engineId = engineId
                )
            }
        }
        return null
    }

    fun facesForPerson(personId: String): List<StoredFace> {
        val sql = """
            SELECT f.media_uri, f.face_index, fc.cluster_id, f.box_left, f.box_top, f.box_right, f.box_bottom, f.score, f.blur, f.is_sideways, f.engine_id
            FROM faces f
            JOIN face_clusters fc ON f.face_id = fc.face_id
            JOIN cluster_person cp ON fc.cluster_id = cp.cluster_id
            WHERE cp.person_id = ?
            ORDER BY f.creation_time DESC
        """.trimIndent()
        val list = ArrayList<StoredFace>()
        readableDatabase.rawQuery(sql, arrayOf(personId)).use { c ->
            while (c.moveToNext()) {
                list.add(
                    StoredFace(
                        mediaUri = c.getString(0),
                        faceIndex = c.getInt(1),
                        clusterId = c.getString(2),
                        embedding = FloatArray(0),
                        personId = personId,
                        boxLeft = c.getFloat(3),
                        boxTop = c.getFloat(4),
                        boxRight = c.getFloat(5),
                        boxBottom = c.getFloat(6),
                        confidence = c.getFloat(7),
                        blurValue = c.getFloat(8),
                        isSideways = c.getInt(9) != 0,
                        engineId = c.getString(10)
                    )
                )
            }
        }
        return list
    }

    fun mediaUrisForPerson(personId: String): Set<String> {
        val out = LinkedHashSet<String>()
        val sql = """
            SELECT DISTINCT f.media_uri FROM faces f
            JOIN face_clusters fc ON f.face_id = fc.face_id
            JOIN cluster_person cp ON fc.cluster_id = cp.cluster_id
            WHERE cp.person_id = ?
        """.trimIndent()
        readableDatabase.rawQuery(sql, arrayOf(personId)).use { c ->
            while (c.moveToNext()) out.add(c.getString(0))
        }
        return out
    }

    fun facesForMedia(
        mediaUri: String,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ): List<DetectedMediaFace> {
        val sql = """
            SELECT f.media_uri, f.face_index, COALESCE(fc.cluster_id, ''), COALESCE(p.display_name, ''), p.person_id,
                   f.box_left, f.box_top, f.box_right, f.box_bottom
            FROM faces f
            LEFT JOIN face_clusters fc ON f.face_id = fc.face_id
            LEFT JOIN cluster_person cp ON fc.cluster_id = cp.cluster_id
            LEFT JOIN people p ON cp.person_id = p.person_id
            WHERE f.media_uri = ? AND f.engine_id = ?
            ORDER BY f.face_index ASC
        """.trimIndent()
        val out = ArrayList<DetectedMediaFace>()
        readableDatabase.rawQuery(sql, arrayOf(mediaUri, engineId)).use { c ->
            while (c.moveToNext()) {
                out.add(
                    DetectedMediaFace(
                        mediaUri = c.getString(0),
                        faceIndex = c.getInt(1),
                        clusterId = c.getString(2),
                        displayName = c.getString(3),
                        personId = c.getString(4),
                        boxLeft = c.getFloat(5),
                        boxTop = c.getFloat(6),
                        boxRight = c.getFloat(7),
                        boxBottom = c.getFloat(8),
                        engineId = engineId,
                        portraitMediaUri = c.getString(0),
                        portraitFaceIndex = c.getInt(1)
                    )
                )
            }
        }
        return out
    }

    fun getFace(
        mediaUri: String,
        faceIndex: Int,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ): StoredFace? = getFaceById(faceKey(engineId, mediaUri, faceIndex))

    private fun getFaceById(faceId: String): StoredFace? {
        val sql = """
            SELECT f.media_uri, f.face_index, COALESCE(fc.cluster_id, ''), cp.person_id,
                   f.box_left, f.box_top, f.box_right, f.box_bottom, f.score, f.blur, f.is_sideways, f.engine_id
            FROM faces f
            LEFT JOIN face_clusters fc ON f.face_id = fc.face_id
            LEFT JOIN cluster_person cp ON fc.cluster_id = cp.cluster_id
            WHERE f.face_id = ?
        """.trimIndent()
        readableDatabase.rawQuery(sql, arrayOf(faceId)).use { c ->
            if (c.moveToFirst()) {
                return StoredFace(
                    mediaUri = c.getString(0),
                    faceIndex = c.getInt(1),
                    clusterId = c.getString(2),
                    embedding = FloatArray(0),
                    personId = c.getString(3),
                    boxLeft = c.getFloat(4),
                    boxTop = c.getFloat(5),
                    boxRight = c.getFloat(6),
                    boxBottom = c.getFloat(7),
                    confidence = c.getFloat(8),
                    blurValue = c.getFloat(9),
                    isSideways = c.getInt(10) != 0,
                    engineId = c.getString(11)
                )
            }
        }
        return null
    }

    fun namedPeopleForMedia(
        mediaUri: String,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ): List<String> = facesForMedia(mediaUri, engineId).mapNotNull { it.displayName.takeIf(String::isNotBlank) }.distinct()

    fun personMediaIndex(
        engineId: String = YoloFaceConstants.ENGINE_ID,
        allowedUris: Collection<String>? = null
    ): Map<String, PersonMediaIndex> {
        val filter = allowedUris?.toHashSet()
        val byPerson = HashMap<String, MutableSet<String>>()
        val counts = HashMap<String, Int>()
        val sql = """
            SELECT cp.person_id, f.media_uri
            FROM faces f
            JOIN face_clusters fc ON f.face_id = fc.face_id
            JOIN cluster_person cp ON fc.cluster_id = cp.cluster_id
            WHERE f.engine_id = ?
        """.trimIndent()
        readableDatabase.rawQuery(sql, arrayOf(engineId)).use { c ->
            while (c.moveToNext()) {
                val pid = c.getString(0)
                val uri = c.getString(1)
                if (filter != null && uri !in filter) continue
                byPerson.getOrPut(pid) { LinkedHashSet() }.add(uri)
                counts[pid] = (counts[pid] ?: 0) + 1
            }
        }
        return byPerson.mapValues { (pid, uris) -> PersonMediaIndex(counts[pid] ?: uris.size, uris) }
    }

    fun getMediaUrisWithFaces(engineId: String = YoloFaceConstants.ENGINE_ID): Set<String> {
        val set = HashSet<String>()
        readableDatabase.rawQuery(
            "SELECT DISTINCT media_uri FROM faces WHERE engine_id = ?",
            arrayOf(engineId)
        ).use { c ->
            while (c.moveToNext()) set.add(c.getString(0))
        }
        return set
    }

    fun getFaceCountsByMediaUri(engineId: String = YoloFaceConstants.ENGINE_ID): Map<String, Int> {
        val map = HashMap<String, Int>()
        readableDatabase.rawQuery(
            "SELECT media_uri, COUNT(*) FROM faces WHERE engine_id = ? GROUP BY media_uri",
            arrayOf(engineId)
        ).use { c ->
            while (c.moveToNext()) map[c.getString(0)] = c.getInt(1)
        }
        return map
    }

    fun getIndexedMediaUris(engineId: String = YoloFaceConstants.ENGINE_ID): Set<String> {
        val set = HashSet<String>()
        readableDatabase.rawQuery(
            "SELECT media_uri FROM indexed_media WHERE status = 'DONE' AND engine_id = ?",
            arrayOf(engineId)
        ).use { c ->
            while (c.moveToNext()) set.add(c.getString(0))
        }
        return set
    }

    fun getMediaIndexedInfo(
        mediaUri: String,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ): MediaIndexedInfo? {
        readableDatabase.rawQuery(
            "SELECT media_uri, status, face_count, error_message, indexed_at FROM indexed_media WHERE media_uri = ? AND engine_id = ?",
            arrayOf(mediaUri, engineId)
        ).use { c ->
            if (c.moveToFirst()) {
                return MediaIndexedInfo(
                    mediaUri = c.getString(0),
                    engineId = engineId,
                    status = c.getString(1),
                    faceCount = c.getInt(2),
                    errorMessage = c.getString(3),
                    indexedAt = c.getLong(4)
                )
            }
        }
        return null
    }

    fun getEngineIndexingSnapshot(
        scopedUris: Collection<String>,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ): EngineIndexingSnapshot {
        val scope = scopedUris.toHashSet()
        var indexed = 0
        var withFaces = 0
        var totalFaces = 0
        val failedList = ArrayList<Pair<String, String>>()
        readableDatabase.rawQuery(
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
        return EngineIndexingSnapshot(indexed, withFaces, totalFaces, failedList.size, failedList)
    }

    fun mediaWithFacesCount(
        uris: Collection<String>,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ): Int {
        val withFaces = getMediaUrisWithFaces(engineId)
        return if (uris.isEmpty()) withFaces.size else uris.count { it in withFaces }
    }

    fun indexedFaceCount(engineId: String = YoloFaceConstants.ENGINE_ID): Int =
        querySingleInt(readableDatabase, "SELECT COUNT(*) FROM faces WHERE engine_id = ?", arrayOf(engineId)) ?: 0

    fun faceEmbeddingCount(
        engineId: String = YoloFaceConstants.ENGINE_ID,
        @Suppress("UNUSED_PARAMETER") modelVersion: String = YoloFaceConstants.MODEL_VERSION
    ): Int = indexedFaceCount(engineId)

    fun unassignedFaceCount(
        engineId: String = YoloFaceConstants.ENGINE_ID,
        @Suppress("UNUSED_PARAMETER") modelVersion: String = YoloFaceConstants.MODEL_VERSION
    ): Int = querySingleInt(
        readableDatabase,
        "SELECT COUNT(*) FROM faces f LEFT JOIN face_clusters fc ON f.face_id = fc.face_id WHERE f.engine_id = ? AND fc.face_id IS NULL",
        arrayOf(engineId)
    ) ?: 0

    fun personCount(engineId: String = YoloFaceConstants.ENGINE_ID): Int =
        loadVisiblePeopleCached(engineId).size

    fun summaries(engineId: String = YoloFaceConstants.ENGINE_ID): List<FaceClusterSummary> =
        loadVisiblePeopleCached(engineId).map { FaceClusterSummary(it.id, it.displayName, it.faceCount, it.sampleUri) }

    fun isGroupingRequired(
        engineId: String = YoloFaceConstants.ENGINE_ID,
        @Suppress("UNUSED_PARAMETER") modelVersion: String = YoloFaceConstants.MODEL_VERSION,
        @Suppress("UNUSED_PARAMETER") strategyVersion: String = FaceClustering.STRATEGY_VERSION
    ): Boolean = unassignedFaceCount(engineId) > 0 || getMeta(metaKey(engineId, KEY_GROUPING_DIRTY)) == "1"

    fun groupingFailure(
        engineId: String = YoloFaceConstants.ENGINE_ID,
        @Suppress("UNUSED_PARAMETER") modelVersion: String = YoloFaceConstants.MODEL_VERSION,
        @Suppress("UNUSED_PARAMETER") strategyVersion: String = FaceClustering.STRATEGY_VERSION
    ): String? = getMeta(metaKey(engineId, KEY_GROUPING_ERROR))?.takeIf(String::isNotBlank)

    fun markGroupingPending(
        engineId: String = YoloFaceConstants.ENGINE_ID,
        @Suppress("UNUSED_PARAMETER") modelVersion: String = YoloFaceConstants.MODEL_VERSION,
        @Suppress("UNUSED_PARAMETER") strategyVersion: String = FaceClustering.STRATEGY_VERSION
    ) {
        setMeta(writableDatabase, metaKey(engineId, KEY_GROUPING_DIRTY), "1")
        setMeta(writableDatabase, metaKey(engineId, KEY_GROUPING_ERROR), "")
    }

    fun markGroupingCompleted(
        engineId: String = YoloFaceConstants.ENGINE_ID,
        @Suppress("UNUSED_PARAMETER") modelVersion: String = YoloFaceConstants.MODEL_VERSION,
        @Suppress("UNUSED_PARAMETER") strategyVersion: String = FaceClustering.STRATEGY_VERSION,
        @Suppress("UNUSED_PARAMETER") peopleCount: Int = 0,
        @Suppress("UNUSED_PARAMETER") faceCount: Int = 0
    ) {
        setMeta(writableDatabase, metaKey(engineId, KEY_GROUPING_DIRTY), "0")
        setMeta(writableDatabase, metaKey(engineId, KEY_GROUPING_ERROR), "")
    }

    fun markGroupingFailed(
        engineId: String = YoloFaceConstants.ENGINE_ID,
        @Suppress("UNUSED_PARAMETER") modelVersion: String = YoloFaceConstants.MODEL_VERSION,
        @Suppress("UNUSED_PARAMETER") strategyVersion: String = FaceClustering.STRATEGY_VERSION,
        error: String
    ) {
        setMeta(writableDatabase, metaKey(engineId, KEY_GROUPING_ERROR), error)
    }

    fun ensurePersonCovers(@Suppress("UNUSED_PARAMETER") engineId: String = YoloFaceConstants.ENGINE_ID) {
        // Portrait selection is computed dynamically from best score/blur unless pinned by user.
    }

    // ---- Internal Helpers ----

    private fun resolvePersonEngineId(db: SQLiteDatabase, personId: String): String =
        querySingleString(db, "SELECT engine_id FROM people WHERE person_id = ?", arrayOf(personId))
            ?: FaceRecognitionSettings.getActiveEngine(appContext)

    private fun loadFaceNodes(engineId: String): List<FaceClustering.FaceNode> {
        val rejected = HashMap<String, MutableSet<String>>()
        readableDatabase.rawQuery("SELECT face_id, cluster_id FROM not_person_feedback", null).use { c ->
            while (c.moveToNext()) {
                rejected.getOrPut(c.getString(0)) { HashSet() }.add(c.getString(1))
            }
        }
        val nodes = ArrayList<FaceClustering.FaceNode>()
        val sql = """
            SELECT f.face_id, f.embedding, f.creation_time, fc.cluster_id, f.score, f.blur, f.is_sideways
            FROM faces f
            LEFT JOIN face_clusters fc ON f.face_id = fc.face_id
            WHERE f.engine_id = ?
        """.trimIndent()
        readableDatabase.rawQuery(sql, arrayOf(engineId)).use { c ->
            while (c.moveToNext()) {
                val fid = c.getString(0)
                val emb = decodeFloatArray(c.getBlob(1))
                if (emb.isEmpty()) continue
                val time = c.getLong(2)
                val cid = c.getString(3)
                val score = c.getFloat(4)
                val blur = c.getFloat(5)
                val sideways = c.getInt(6) != 0
                val bad = blur < YoloFaceConstants.LAPLACIAN_HARD_THRESHOLD ||
                    score < YoloFaceConstants.MIN_QUALITY_FACE_SCORE ||
                    sideways
                nodes.add(
                    FaceClustering.FaceNode(
                        faceId = fid,
                        embedding = emb,
                        creationTime = time,
                        clusterId = cid,
                        bad = bad,
                        rejectedClusterIds = rejected[fid].orEmpty()
                    )
                )
            }
        }
        return nodes
    }

    private fun loadClusterMeans(engineId: String): Map<String, FaceClustering.ClusterMean> {
        val map = HashMap<String, FaceClustering.ClusterMean>()
        readableDatabase.rawQuery(
            "SELECT cluster_id, avg, count FROM cluster_summary WHERE engine_id = ?",
            arrayOf(engineId)
        ).use { c ->
            while (c.moveToNext()) {
                val avg = decodeFloatArray(c.getBlob(1))
                if (avg.isNotEmpty()) {
                    map[c.getString(0)] = FaceClustering.ClusterMean(avg, c.getInt(2))
                }
            }
        }
        return map
    }

    private fun setMeta(db: SQLiteDatabase, key: String, value: String) {
        db.insertWithOnConflict(
            "ml_meta",
            null,
            ContentValues().apply {
                put("key", key)
                put("value", value)
            },
            SQLiteDatabase.CONFLICT_REPLACE
        )
    }

    private fun getMeta(key: String): String? =
        querySingleString(readableDatabase, "SELECT value FROM ml_meta WHERE key = ?", arrayOf(key))

    private fun querySingleString(db: SQLiteDatabase, sql: String, args: Array<String>?): String? =
        db.rawQuery(sql, args).use { c -> if (c.moveToFirst()) c.getString(0) else null }

    private fun querySingleInt(db: SQLiteDatabase, sql: String, args: Array<String>?): Int? =
        db.rawQuery(sql, args).use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getInt(0) else null }

    companion object {
        const val DB_NAME = "emre_people.db"
        const val DATABASE_NAME = DB_NAME
        private const val DB_VERSION = 1
        private const val KEY_GROUPING_DIRTY = "grouping_dirty"
        private const val KEY_GROUPING_ERROR = "grouping_error"

        @Volatile private var instance: FaceClusterStore? = null

        fun getInstance(context: Context): FaceClusterStore {
            return instance ?: synchronized(this) {
                instance ?: FaceClusterStore(context.applicationContext).also { instance = it }
            }
        }

        fun resetInstanceForRestore() {
            synchronized(this) {
                runCatching { instance?.close() }
                instance = null
            }
        }

        internal fun encodeFloatArray(arr: FloatArray): ByteArray {
            val buf = ByteBuffer.allocate(arr.size * 4).order(ByteOrder.LITTLE_ENDIAN)
            for (v in arr) buf.putFloat(v)
            return buf.array()
        }

        internal fun decodeFloatArray(bytes: ByteArray?): FloatArray {
            if (bytes == null || bytes.size < 4) return FloatArray(0)
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            return FloatArray(bytes.size / 4) { buf.float }
        }
    }
}
