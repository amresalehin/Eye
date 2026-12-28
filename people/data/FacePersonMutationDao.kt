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
        db.update("people", cv, "person_id = ?", arrayOf(personId))
        if (oldName != clean) {
            val payload = JSONObject()
                .put("personId", personId)
                .put("oldName", oldName)
                .toString()
            correctionsDao.recordCorrection(db, engineId, "rename", "Renamed to ${clean.ifBlank { "Unnamed" }}", payload)
        }
        cache.invalidateCaches(engineId)
        FaceStoreEvents.notifyPeopleUpdated()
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
            correctionsDao.recordCorrection(db, engineId, "merge", "Merged people", payload)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        cache.invalidateCaches(engineId)
        FaceStoreEvents.notifyAllUpdated()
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
            val targetUpdate = ContentValues().apply {
                put("updated_at", System.currentTimeMillis())
                if (anySrcMe) put("is_me", 1)
            }
            db.update("people", targetUpdate, "person_id = ?", arrayOf(targetPersonId))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        cache.invalidateCaches(engineId)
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
        val db = writableDb()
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
        cache.invalidateCaches(engineId)
        FaceStoreEvents.notifyAllUpdated()
    }

    fun assignFaceToPerson(mediaUri: String, faceIndex: Int, targetPersonId: String, engineId: String? = null) {
        val db = writableDb()
        val resolvedEngine = engineId ?: queryDao.resolvePersonEngineId(db, targetPersonId)
        val faceId = faceKey(resolvedEngine, mediaUri, faceIndex)
        db.beginTransaction()
        try {
            val oldCluster = querySingleString(db, "SELECT cluster_id FROM face_clusters WHERE face_id = ?", arrayOf(faceId))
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
        cache.invalidateCaches(resolvedEngine)
        FaceStoreEvents.notifyAllUpdated()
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
            writableDb().update("faces", cv, "face_id = ?", arrayOf(faceKey(engineId, mediaUri, faceIndex)))
        } else {
            writableDb().update("faces", cv, "media_uri = ? AND face_index = ?", arrayOf(mediaUri, faceIndex.toString()))
        }
        FaceThumbnailFetcher.clearMetadataCache()
        cache.invalidateCaches(engineId)
        FaceStoreEvents.notifyAllUpdated()
    }

    fun deleteFace(mediaUri: String, faceIndex: Int, engineId: String? = null) {
        val db = writableDb()
        db.beginTransaction()
        try {
            if (engineId != null) {
                val fid = faceKey(engineId, mediaUri, faceIndex)
                db.execSQL("UPDATE people SET cover_face_id = NULL WHERE cover_face_id = ?", arrayOf(fid))
                db.delete("face_clusters", "face_id = ?", arrayOf(fid))
                db.delete("not_person_feedback", "face_id = ?", arrayOf(fid))
                db.delete("faces", "face_id = ?", arrayOf(fid))
            } else {
                db.execSQL(
                    "UPDATE people SET cover_face_id = NULL WHERE cover_face_id IN (SELECT face_id FROM faces WHERE media_uri = ? AND face_index = ?)",
                    arrayOf(mediaUri, faceIndex.toString())
                )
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
        cache.invalidateCaches(engineId)
        FaceStoreEvents.notifyAllUpdated()
    }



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


}
