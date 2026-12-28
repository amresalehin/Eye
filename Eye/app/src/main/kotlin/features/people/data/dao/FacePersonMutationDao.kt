package com.amresalehin.emregallery.people.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.amresalehin.emregallery.people.engine.FaceClustering
import com.amresalehin.emregallery.people.engine.YoloFaceConstants
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/**
 * Handles person & face mutations: rename, hide, pin, cover selection, merge, remove,
 * reassign, manual face tags, bounding box edits, split, and dismiss.
 */
internal class FacePersonMutationDao(
    private val appContext: Context,
    private val readableDb: () -> SQLiteDatabase,
    private val writableDb: () -> SQLiteDatabase,
    private val cache: FaceClusterCache,
    private val queryDao: FacePeopleQueryDao,
    private val correctionsDao: FaceCorrectionHistoryDao
) {
    fun renamePerson(personId: String, newName: String) {
        val clean = newName.trim()
        val db = writableDb()
        val engineId = queryDao.resolvePersonEngineId(db, personId)
        val oldName = querySingleString(db, "SELECT display_name FROM people WHERE person_id = ?", arrayOf(personId)).orEmpty()
        val cv = ContentValues().apply {
            put("display_name", clean)
            put("updated_at", System.currentTimeMillis())
        }
        db.beginTransaction()
        try {
            db.update("people", cv, "person_id = ?", arrayOf(personId))
            db.execSQL(
                "UPDATE precomputed_review_suggestions SET source_person_name = ? WHERE engine_id = ? AND source_person_id = ?",
                arrayOf(clean, engineId, personId)
            )
            if (oldName != clean) {
                val payload = JSONObject()
                    .put("personId", personId)
                    .put("oldName", oldName)
                    .toString()
                correctionsDao.recordCorrection(db, engineId, "rename", "Renamed to ${clean.ifBlank { "Unnamed" }}", payload)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        val nextVersion = FaceStoreEvents.allocateNextVersion()
        cache.applyPersonRenamedInPlace(engineId, personId, clean, nextVersion)
        FaceStoreEvents.publishPeopleUpdated(nextVersion)
    }

    fun setPersonHidden(personId: String, hidden: Boolean) {
        val cv = ContentValues().apply {
            put("is_hidden", if (hidden) 1 else 0)
            put("updated_at", System.currentTimeMillis())
        }
        writableDb().update("people", cv, "person_id = ?", arrayOf(personId))
        cache.invalidateCaches()
        FaceStoreEvents.notifyPeopleUpdated()
    }

    fun setPersonPinned(personId: String, pinned: Boolean) {
        val cv = ContentValues().apply {
            put("is_pinned", if (pinned) 1 else 0)
            put("updated_at", System.currentTimeMillis())
        }
        writableDb().update("people", cv, "person_id = ?", arrayOf(personId))
        cache.invalidateCaches()
        FaceStoreEvents.notifyPeopleUpdated()
    }

    fun setPeopleHiddenBatch(personIds: Collection<String>, hidden: Boolean) {
        if (personIds.isEmpty()) return
        val db = writableDb()
        val now = System.currentTimeMillis()
        val cv = ContentValues().apply {
            put("is_hidden", if (hidden) 1 else 0)
            put("updated_at", now)
        }
        db.beginTransaction()
        try {
            for (pid in personIds) {
                db.update("people", cv, "person_id = ?", arrayOf(pid))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        cache.invalidateCaches()
        FaceStoreEvents.notifyPeopleUpdated()
    }

    fun setPeoplePinnedBatch(personIds: Collection<String>, pinned: Boolean) {
        if (personIds.isEmpty()) return
        val db = writableDb()
        val now = System.currentTimeMillis()
        val cv = ContentValues().apply {
            put("is_pinned", if (pinned) 1 else 0)
            put("updated_at", now)
        }
        db.beginTransaction()
        try {
            for (pid in personIds) {
                db.update("people", cv, "person_id = ?", arrayOf(pid))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        cache.invalidateCaches()
        FaceStoreEvents.notifyPeopleUpdated()
    }

    fun setPersonCoverFace(personId: String, mediaUri: String, faceIndex: Int) {
        val engineId = queryDao.resolvePersonEngineId(writableDb(), personId)
        val cv = ContentValues().apply {
            put("cover_face_id", faceKey(engineId, mediaUri, faceIndex))
            put("updated_at", System.currentTimeMillis())
        }
        writableDb().update("people", cv, "person_id = ?", arrayOf(personId))
        cache.invalidateCaches(engineId)
        FaceStoreEvents.notifyPeopleUpdated()
    }

    /**
     * O(1) person merge: reassign all cluster_person rows from sourcePersonId -> targetPersonId.
     */
    fun mergePeople(sourcePersonId: String, targetPersonId: String) {
        if (sourcePersonId == targetPersonId) return
        val db = writableDb()
        val engineId = queryDao.resolvePersonEngineId(db, targetPersonId)
        db.beginTransaction()
        try {
            var srcName = ""
            var srcHidden = 0
            var srcPinned = 0
            var srcMe = 0
            var srcCover: String? = null
            db.rawQuery(
                "SELECT display_name, is_hidden, is_pinned, is_me, cover_face_id FROM people WHERE person_id = ?",
                arrayOf(sourcePersonId)
            ).use { c ->
                if (c.moveToFirst()) {
                    srcName = c.getString(0).orEmpty()
                    srcHidden = c.getInt(1)
                    srcPinned = c.getInt(2)
                    srcMe = c.getInt(3)
                    srcCover = c.getString(4)
                }
            }
            val movedClusters = JSONArray()
            db.rawQuery(
                "SELECT cluster_id FROM cluster_person WHERE person_id = ?",
                arrayOf(sourcePersonId)
            ).use { c ->
                while (c.moveToNext()) movedClusters.put(c.getString(0))
            }

            val cv = ContentValues().apply { put("person_id", targetPersonId) }
            db.update("cluster_person", cv, "person_id = ?", arrayOf(sourcePersonId))

            // Migrate person_facts and person_relations cleanly without self-loops or duplicates
            db.update("person_facts", cv, "person_id = ?", arrayOf(sourcePersonId))
            db.execSQL(
                "DELETE FROM person_relations WHERE (from_person_id = ? AND to_person_id = ?) OR (from_person_id = ? AND to_person_id = ?)",
                arrayOf(sourcePersonId, targetPersonId, targetPersonId, sourcePersonId)
            )
            db.execSQL(
                "UPDATE OR IGNORE person_relations SET from_person_id = ? WHERE from_person_id = ?",
                arrayOf(targetPersonId, sourcePersonId)
            )
            db.execSQL(
                "UPDATE OR IGNORE person_relations SET to_person_id = ? WHERE to_person_id = ?",
                arrayOf(targetPersonId, sourcePersonId)
            )
            db.delete("person_relations", "from_person_id = ? OR to_person_id = ?", arrayOf(sourcePersonId, sourcePersonId))

            db.delete("people", "person_id = ?", arrayOf(sourcePersonId))
            val targetUpdate = ContentValues().apply {
                put("updated_at", System.currentTimeMillis())
                if (srcMe != 0) put("is_me", 1)
            }
            db.update("people", targetUpdate, "person_id = ?", arrayOf(targetPersonId))

            val payload = JSONObject()
                .put("sourcePersonId", sourcePersonId)
                .put("targetPersonId", targetPersonId)
                .put("sourceName", srcName)
                .put("sourceHidden", srcHidden)
                .put("sourcePinned", srcPinned)
                .put("sourceMe", srcMe)
                .put("sourceCover", srcCover ?: JSONObject.NULL)
                .put("movedClusters", movedClusters)
                .toString()
            db.delete(
                "precomputed_merge_suggestions",
                "engine_id = ? AND (source_person_id = ? OR target_person_id = ?)",
                arrayOf(engineId, sourcePersonId, sourcePersonId)
            )
            db.delete(
                "precomputed_review_suggestions",
                "engine_id = ? AND (person_id = ? OR source_person_id = ?)",
                arrayOf(engineId, sourcePersonId, sourcePersonId)
            )
            db.delete(
                "precomputed_review_meta",
                "engine_id = ? AND (person_id = ? OR person_id = ?)",
                arrayOf(engineId, sourcePersonId, targetPersonId)
            )
            correctionsDao.recordCorrection(db, engineId, "merge", "Merged people", payload)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        val nextVersion = FaceStoreEvents.allocateNextVersion()
        cache.applyMergedPeopleInPlace(engineId, listOf(sourcePersonId), targetPersonId, nextVersion)
        FaceStoreEvents.publishAllUpdated(nextVersion)
    }

    /**
     * Single-transaction multi-person merge: avoids N sequential transactions and N UI reload storms.
     */
    fun mergePeopleBatch(sourcePersonIds: List<String>, targetPersonId: String) {
        val sources = sourcePersonIds.distinct().filter { it != targetPersonId }
        if (sources.isEmpty()) return
        val db = writableDb()
        val engineId = queryDao.resolvePersonEngineId(db, targetPersonId)
        db.beginTransaction()
        try {
            var anySrcMe = false
            val cvTarget = ContentValues().apply { put("person_id", targetPersonId) }
            for (sourcePersonId in sources) {
                var srcName = ""
                var srcHidden = 0
                var srcPinned = 0
                var srcMe = 0
                var srcCover: String? = null
                db.rawQuery(
                    "SELECT display_name, is_hidden, is_pinned, is_me, cover_face_id FROM people WHERE person_id = ?",
                    arrayOf(sourcePersonId)
                ).use { c ->
                    if (c.moveToFirst()) {
                        srcName = c.getString(0).orEmpty()
                        srcHidden = c.getInt(1)
                        srcPinned = c.getInt(2)
                        srcMe = c.getInt(3)
                        srcCover = c.getString(4)
                    } else {
                        continue
                    }
                }
                if (srcMe != 0) anySrcMe = true
                val movedClusters = JSONArray()
                db.rawQuery(
                    "SELECT cluster_id FROM cluster_person WHERE person_id = ?",
                    arrayOf(sourcePersonId)
                ).use { c ->
                    while (c.moveToNext()) movedClusters.put(c.getString(0))
                }
                db.update("cluster_person", cvTarget, "person_id = ?", arrayOf(sourcePersonId))
                db.update("person_facts", cvTarget, "person_id = ?", arrayOf(sourcePersonId))
                db.execSQL(
                    "DELETE FROM person_relations WHERE (from_person_id = ? AND to_person_id = ?) OR (from_person_id = ? AND to_person_id = ?)",
                    arrayOf(sourcePersonId, targetPersonId, targetPersonId, sourcePersonId)
                )
                db.execSQL(
                    "UPDATE OR IGNORE person_relations SET from_person_id = ? WHERE from_person_id = ?",
                    arrayOf(targetPersonId, sourcePersonId)
                )
                db.execSQL(
                    "UPDATE OR IGNORE person_relations SET to_person_id = ? WHERE to_person_id = ?",
                    arrayOf(targetPersonId, sourcePersonId)
                )
                db.delete("person_relations", "from_person_id = ? OR to_person_id = ?", arrayOf(sourcePersonId, sourcePersonId))
                db.delete("people", "person_id = ?", arrayOf(sourcePersonId))

                val payload = JSONObject()
                    .put("sourcePersonId", sourcePersonId)
                    .put("targetPersonId", targetPersonId)
                    .put("sourceName", srcName)
                    .put("sourceHidden", srcHidden)
                    .put("sourcePinned", srcPinned)
                    .put("sourceMe", srcMe)
                    .put("sourceCover", srcCover ?: JSONObject.NULL)
                    .put("movedClusters", movedClusters)
                    .toString()
                correctionsDao.recordCorrection(db, engineId, "merge", "Merged people", payload)
            }
            for (sourcePersonId in sources) {
                db.delete(
                    "precomputed_merge_suggestions",
                    "engine_id = ? AND (source_person_id = ? OR target_person_id = ?)",
                    arrayOf(engineId, sourcePersonId, sourcePersonId)
                )
                db.delete(
                    "precomputed_review_suggestions",
                    "engine_id = ? AND (person_id = ? OR source_person_id = ?)",
                    arrayOf(engineId, sourcePersonId, sourcePersonId)
                )
                db.delete(
                    "precomputed_review_meta",
                    "engine_id = ? AND person_id = ?",
                    arrayOf(engineId, sourcePersonId)
                )
            }
            db.delete(
                "precomputed_review_meta",
                "engine_id = ? AND person_id = ?",
                arrayOf(engineId, targetPersonId)
            )
            val targetUpdate = ContentValues().apply {
                put("updated_at", System.currentTimeMillis())
                if (anySrcMe) put("is_me", 1)
            }
            db.update("people", targetUpdate, "person_id = ?", arrayOf(targetPersonId))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        val nextVersion = FaceStoreEvents.allocateNextVersion()
        cache.applyMergedPeopleInPlace(engineId, sources, targetPersonId, nextVersion)
        FaceStoreEvents.publishAllUpdated(nextVersion)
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
        val db = writableDb()
        var oldPersonId: String? = null
        db.beginTransaction()
        try {
            val oldCluster = querySingleString(db, "SELECT cluster_id FROM face_clusters WHERE face_id = ?", arrayOf(faceId))
            if (oldCluster != null) {
                oldPersonId = querySingleString(
                    db,
                    "SELECT person_id FROM cluster_person WHERE cluster_id = ? AND engine_id = ? LIMIT 1",
                    arrayOf(oldCluster, engineId)
                )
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
            db.execSQL("UPDATE people SET cover_face_id = NULL WHERE cover_face_id = ?", arrayOf(faceId))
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
            if (oldCluster != null) {
                val payload = JSONObject()
                    .put("faceId", faceId)
                    .put("oldCluster", oldCluster)
                    .put("newCluster", newCluster)
                    .put("newPersonId", newPersonId)
                    .toString()
                correctionsDao.recordCorrection(db, engineId, "remove_face", "Removed face from person", payload)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        val nextVersion = FaceStoreEvents.allocateNextVersion()
        cache.applyFacesMovedOrSplitInPlace(
            engineId = engineId,
            movedFaces = listOf(mediaUri to faceIndex),
            sourcePersonIds = listOfNotNull(oldPersonId),
            targetPersonId = null,
            newVersion = nextVersion
        )
        FaceStoreEvents.publishAllUpdated(nextVersion)
    }

    fun assignFaceToPerson(mediaUri: String, faceIndex: Int, targetPersonId: String, engineId: String? = null) {
        val db = writableDb()
        val resolvedEngine = engineId ?: queryDao.resolvePersonEngineId(db, targetPersonId)
        val faceId = faceKey(resolvedEngine, mediaUri, faceIndex)
        var oldPersonId: String? = null
        db.beginTransaction()
        try {
            val oldCluster = querySingleString(db, "SELECT cluster_id FROM face_clusters WHERE face_id = ?", arrayOf(faceId))
            if (oldCluster != null) {
                oldPersonId = querySingleString(
                    db,
                    "SELECT person_id FROM cluster_person WHERE cluster_id = ? AND engine_id = ? LIMIT 1",
                    arrayOf(oldCluster, resolvedEngine)
                )
            }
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
            db.execSQL(
                "UPDATE people SET cover_face_id = NULL WHERE cover_face_id = ? AND person_id != ?",
                arrayOf(faceId, targetPersonId)
            )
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
            db.delete(
                "precomputed_review_suggestions",
                "engine_id = ? AND face_id = ?",
                arrayOf(resolvedEngine, faceId)
            )
            if (oldCluster != null && oldCluster != targetCluster) {
                val payload = JSONObject()
                    .put("faceId", faceId)
                    .put("oldCluster", oldCluster)
                    .put("newCluster", targetCluster)
                    .toString()
                correctionsDao.recordCorrection(db, resolvedEngine, "assign_face", "Moved face to person", payload)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        val nextVersion = FaceStoreEvents.allocateNextVersion()
        cache.applyFaceAssignedInPlace(
            engineId = resolvedEngine,
            mediaUri = mediaUri,
            faceIndex = faceIndex,
            targetPersonId = targetPersonId,
            sourcePersonId = oldPersonId,
            newVersion = nextVersion
        )
        FaceStoreEvents.publishAllUpdated(nextVersion)
    }

    fun createPersonWithName(name: String, engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)): String {
        val pid = "person_${UUID.randomUUID().toString().replace("-", "").take(16)}"
        val cid = FaceClustering.newClusterId()
        val db = writableDb()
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
        cache.invalidateCaches(engineId)
        FaceStoreEvents.notifyPeopleUpdated()
        return pid
    }

    fun ensurePersonForFace(
        mediaUri: String,
        faceIndex: Int,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ): String {
        val faceId = faceKey(engineId, mediaUri, faceIndex)
        val db = writableDb()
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
        val resolvedEngine = if (targetPersonId != null) queryDao.resolvePersonEngineId(writableDb(), targetPersonId) else engineId
        val nextIdx = (querySingleInt(
            readableDb(),
            "SELECT MAX(face_index) FROM faces WHERE media_uri = ? AND engine_id = ?",
            arrayOf(mediaUri, resolvedEngine)
        ) ?: -1) + 1
        val faceId = faceKey(resolvedEngine, mediaUri, nextIdx)
        val db = writableDb()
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
                    put("embedding", FaceClusterStore.encodeFloatArray(rawEmbedding ?: FloatArray(0)))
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

    fun dismissFaces(
        faces: List<Pair<String, Int>>,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ) {
        if (faces.isEmpty()) return
        val db = writableDb()
        val sourcePersonIds = HashSet<String>()
        val now = System.currentTimeMillis()
        db.beginTransaction()
        try {
            for ((uri, idx) in faces) {
                val faceId = faceKey(engineId, uri, idx)
                val oldCluster = querySingleString(db, "SELECT cluster_id FROM face_clusters WHERE face_id = ?", arrayOf(faceId))
                if (oldCluster != null) {
                    querySingleString(
                        db,
                        "SELECT person_id FROM cluster_person WHERE cluster_id = ? AND engine_id = ? LIMIT 1",
                        arrayOf(oldCluster, engineId)
                    )?.let { sourcePersonIds.add(it) }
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
                db.execSQL("UPDATE people SET cover_face_id = NULL WHERE cover_face_id = ?", arrayOf(faceId))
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
                        put("updated_at", now)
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
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        val nextVersion = FaceStoreEvents.allocateNextVersion()
        cache.applyFacesMovedOrSplitInPlace(
            engineId = engineId,
            movedFaces = faces,
            sourcePersonIds = sourcePersonIds,
            targetPersonId = null,
            newVersion = nextVersion
        )
        FaceStoreEvents.publishAllUpdated(nextVersion)
    }

    /**
     * Single-transaction batch face reassignment: avoids N transactions and N UI reload storms.
     */
    fun assignFacesToPerson(
        faces: List<Pair<String, Int>>,
        targetPersonId: String,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ) {
        if (faces.isEmpty()) return
        val db = writableDb()
        val resolvedEngine = engineId
        val sourcePersonIds = HashSet<String>()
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
            for ((uri, idx) in faces) {
                val faceId = faceKey(resolvedEngine, uri, idx)
                val oldCluster = querySingleString(db, "SELECT cluster_id FROM face_clusters WHERE face_id = ?", arrayOf(faceId))
                if (oldCluster != null) {
                    querySingleString(
                        db,
                        "SELECT person_id FROM cluster_person WHERE cluster_id = ? AND engine_id = ? LIMIT 1",
                        arrayOf(oldCluster, resolvedEngine)
                    )?.let { if (it != targetPersonId) sourcePersonIds.add(it) }
                }
                db.execSQL(
                    "UPDATE people SET cover_face_id = NULL WHERE cover_face_id = ? AND person_id != ?",
                    arrayOf(faceId, targetPersonId)
                )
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
                db.delete(
                    "precomputed_review_suggestions",
                    "engine_id = ? AND face_id = ?",
                    arrayOf(resolvedEngine, faceId)
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        val nextVersion = FaceStoreEvents.allocateNextVersion()
        cache.applyFacesMovedOrSplitInPlace(
            engineId = resolvedEngine,
            movedFaces = faces,
            sourcePersonIds = sourcePersonIds,
            targetPersonId = targetPersonId,
            newVersion = nextVersion
        )
        FaceStoreEvents.publishAllUpdated(nextVersion)
    }

    /**
     * Single-transaction split of selected faces into a brand-new person: avoids N+1 transactions
     * and N+1 cache invalidations/UI reload storms.
     */
    fun splitFacesIntoNewPerson(
        faces: List<Pair<String, Int>>,
        newPersonName: String = "",
        engineId: String = YoloFaceConstants.ENGINE_ID
    ): String {
        val pid = "person_${UUID.randomUUID().toString().replace("-", "").take(16)}"
        val cid = FaceClustering.newClusterId()
        val db = writableDb()
        val sourcePersonIds = HashSet<String>()
        val now = System.currentTimeMillis()
        db.beginTransaction()
        try {
            db.insertWithOnConflict(
                "people",
                null,
                ContentValues().apply {
                    put("person_id", pid)
                    put("engine_id", engineId)
                    put("display_name", newPersonName.trim())
                    put("updated_at", now)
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
            for ((uri, idx) in faces) {
                val faceId = faceKey(engineId, uri, idx)
                val oldCluster = querySingleString(db, "SELECT cluster_id FROM face_clusters WHERE face_id = ?", arrayOf(faceId))
                if (oldCluster != null) {
                    querySingleString(
                        db,
                        "SELECT person_id FROM cluster_person WHERE cluster_id = ? AND engine_id = ? LIMIT 1",
                        arrayOf(oldCluster, engineId)
                    )?.let { sourcePersonIds.add(it) }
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
                db.execSQL("UPDATE people SET cover_face_id = NULL WHERE cover_face_id = ?", arrayOf(faceId))
                db.insertWithOnConflict(
                    "face_clusters",
                    null,
                    ContentValues().apply {
                        put("face_id", faceId)
                        put("cluster_id", cid)
                        put("engine_id", engineId)
                    },
                    SQLiteDatabase.CONFLICT_REPLACE
                )
                db.delete(
                    "precomputed_review_suggestions",
                    "engine_id = ? AND face_id = ?",
                    arrayOf(engineId, faceId)
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        val nextVersion = FaceStoreEvents.allocateNextVersion()
        cache.applyFacesMovedOrSplitInPlace(
            engineId = engineId,
            movedFaces = faces,
            sourcePersonIds = sourcePersonIds,
            targetPersonId = pid,
            newVersion = nextVersion
        )
        FaceStoreEvents.publishAllUpdated(nextVersion)
        return pid
    }

}
