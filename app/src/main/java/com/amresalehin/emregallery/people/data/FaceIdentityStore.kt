package com.amresalehin.emregallery.people.data

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject
import com.amresalehin.emregallery.people.engine.BuffaloLFaceEngine
import com.amresalehin.emregallery.people.engine.FaceVectorMath

internal class FaceIdentityStore(private val store: FaceClusterStore) {

    @Synchronized
    fun renamePerson(personId: String, name: String) {
        if (personId.isBlank()) return
        val cleanName = name.trim().take(80)
        val db = store.writableDatabase
        db.beginTransaction()
        try {
            val now = System.currentTimeMillis()
            var engineId = BuffaloLFaceEngine.ENGINE_ID
            var previousName = ""
            db.rawQuery("SELECT engine_id, name FROM people WHERE id=?", arrayOf(personId)).use {
                if (it.moveToFirst()) {
                    if (!it.isNull(0)) engineId = it.getString(0)
                    if (!it.isNull(1)) previousName = it.getString(1).orEmpty()
                }
            }

            val personVals = ContentValues().apply {
                put("name", cleanName)
                put("updated_at", now)
            }
            db.update("people", personVals, "id=?", arrayOf(personId))

            val clusterVals = ContentValues().apply {
                put("display_name", cleanName)
                put("updated_at", now)
            }
            db.update("clusters", clusterVals, "person_id=?", arrayOf(personId))

            store.dbHelpers.recordFeedback(db, "RENAME_PERSON", personId, cleanName, engineId = engineId)
            if (previousName != cleanName) {
                val fromLabel = previousName.ifBlank { "Unnamed" }
                val toLabel = cleanName.ifBlank { "Unnamed" }
                store.recordCorrectionHistory(
                    db = db,
                    engineId = engineId,
                    actionType = CorrectionActionType.RENAME_PERSON,
                    summary = "Renamed $fromLabel to $toLabel",
                    payloadJson = CorrectionHistoryCodec.encodeRenamePayload(
                        RenameUndoPayload(personId = personId, previousName = previousName, newName = cleanName)
                    )
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
            store.cache.clearPeopleMemoryCache()
            FaceStoreEvents.scheduleNotifyAllUpdated()
        }
    }

    @Synchronized
    fun mergePeople(sourcePersonId: String, targetPersonId: String): Boolean {
        if (sourcePersonId == targetPersonId) return false
        val db = store.writableDatabase
        val now = System.currentTimeMillis()
        db.beginTransaction()
        try {
            val ok = mergePeopleInternal(db, sourcePersonId, targetPersonId, now)
            if (ok) db.setTransactionSuccessful()
            return ok
        } finally {
            db.endTransaction()
            store.cache.clearPeopleMemoryCache()
            FaceStoreEvents.scheduleNotifyAllUpdated()
        }
    }

    private fun mergePeopleInternal(
        db: SQLiteDatabase,
        sourcePersonId: String,
        targetPersonId: String,
        now: Long
    ): Boolean {
        if (sourcePersonId.isBlank() || targetPersonId.isBlank()) return false
        if (sourcePersonId == targetPersonId) return false

        var sourceEngineId: String? = null
        var targetEngineId: String? = null
        db.rawQuery("SELECT engine_id FROM people WHERE id=?", arrayOf(sourcePersonId)).use {
            if (it.moveToFirst() && !it.isNull(0)) sourceEngineId = it.getString(0)
        }
        db.rawQuery("SELECT engine_id FROM people WHERE id=?", arrayOf(targetPersonId)).use {
            if (it.moveToFirst() && !it.isNull(0)) targetEngineId = it.getString(0)
        }
        // Both people must exist and belong to the same recognition engine.
        if (sourceEngineId.isNullOrBlank() || targetEngineId.isNullOrBlank()) return false
        if (sourceEngineId != targetEngineId) return false
        val engineId = targetEngineId

        val sourceName = store.dbHelpers.getPersonName(db, sourcePersonId)
        val targetName = store.dbHelpers.getPersonName(db, targetPersonId)
        val finalName = if (targetName.isNotBlank()) targetName else sourceName

        val clusterVals = ContentValues().apply {
            put("person_id", targetPersonId)
            put("display_name", finalName)
            put("updated_at", now)
        }
        val clustersMoved = db.update("clusters", clusterVals, "person_id=?", arrayOf(sourcePersonId))

        val faceVals = ContentValues().apply {
            put("person_id", targetPersonId)
        }
        val facesMoved = db.update("faces", faceVals, "person_id=?", arrayOf(sourcePersonId))

        // Migrate video_face_tracks and pet_detections before deleting source person (ON DELETE SET NULL).
        val refVals = ContentValues().apply {
            put("person_id", targetPersonId)
        }
        db.update("video_face_tracks", refVals, "person_id=?", arrayOf(sourcePersonId))
        db.update("pet_detections", refVals, "person_id=?", arrayOf(sourcePersonId))

        val targetVals = ContentValues().apply {
            put("name", finalName)
            put("updated_at", now)
        }
        db.update("people", targetVals, "id=?", arrayOf(targetPersonId))

        val remapFeedbackVals = ContentValues().apply {
            put("target_id", targetPersonId)
        }
        db.update(
            "face_feedback",
            remapFeedbackVals,
            "feedback_type='ASSIGN_FACE_TO_PERSON' AND target_id=? AND engine_id=?",
            arrayOf(sourcePersonId, engineId)
        )
        db.delete(
            "face_feedback",
            """engine_id=? AND target_id=? AND feedback_type IN ('REMOVE_FACE_FROM_PERSON', 'REJECTED_MATCH')
               AND source_id IN (
                   SELECT source_id FROM face_feedback
                   WHERE engine_id=? AND target_id=? AND feedback_type='ASSIGN_FACE_TO_PERSON'
               )""".trimIndent(),
            arrayOf(engineId, targetPersonId, engineId, targetPersonId)
        )
        db.delete(
            "face_feedback",
            "engine_id=? AND target_id=? AND feedback_type IN ('REMOVE_FACE_FROM_PERSON', 'REJECTED_MATCH')",
            arrayOf(engineId, sourcePersonId)
        )

        store.dbHelpers.recordFeedback(db, "MERGE_PEOPLE", sourcePersonId, targetPersonId, engineId = engineId)
        val deleted = db.delete("people", "id=?", arrayOf(sourcePersonId))
        db.delete("review_suggestions", "suggested_person_id=?", arrayOf(sourcePersonId))
        // Success only when the source person row was removed (or had faces/clusters transferred).
        return deleted > 0 || clustersMoved > 0 || facesMoved > 0
    }

    @Synchronized
    fun splitCluster(clusterId: String, newPersonName: String = ""): String {
        val db = store.writableDatabase
        db.beginTransaction()
        try {
            val newPersonId = UUID.randomUUID().toString()
            val now = System.currentTimeMillis()

            var foundEngineId: String? = null
            db.rawQuery("SELECT engine_id FROM clusters WHERE id=?", arrayOf(clusterId)).use {
                if (it.moveToFirst()) {
                    foundEngineId = if (!it.isNull(0)) it.getString(0) else BuffaloLFaceEngine.ENGINE_ID
                }
            }
            val engineId = foundEngineId ?: return ""

            val personVals = ContentValues().apply {
                put("id", newPersonId)
                put("name", newPersonName.trim().take(80))
                put("is_hidden", 0)
                put("engine_id", engineId)
                put("created_at", now)
                put("updated_at", now)
            }
            db.insertOrThrow("people", null, personVals)

            val clusterVals = ContentValues().apply {
                put("person_id", newPersonId)
                put("display_name", newPersonName.trim().take(80))
                put("updated_at", now)
            }
            db.update("clusters", clusterVals, "id=?", arrayOf(clusterId))

            val faceVals = ContentValues().apply {
                put("person_id", newPersonId)
            }
            db.update("faces", faceVals, "cluster_id=?", arrayOf(clusterId))
            db.rawQuery(
                "SELECT media_uri, face_index FROM faces WHERE cluster_id=? AND engine_id=?",
                arrayOf(clusterId, engineId)
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    store.dbHelpers.syncVideoFaceTrack(
                        db = db,
                        engineId = engineId,
                        mediaUri = cursor.getString(0),
                        faceIndex = cursor.getInt(1),
                        personId = newPersonId,
                        clusterId = clusterId
                    )
                }
            }

            store.dbHelpers.recordFeedback(db, "SPLIT_CLUSTER", clusterId, newPersonId, engineId = engineId)
            db.setTransactionSuccessful()
            return newPersonId
        } finally {
            db.endTransaction()
            store.cache.clearPeopleMemoryCache()
            FaceStoreEvents.scheduleNotifyAllUpdated()
        }
    }

    @Synchronized
    fun removeFaceFromPerson(
        mediaUri: String,
        faceIndex: Int,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ): Boolean {
        val db = store.writableDatabase
        db.beginTransaction()
        try {
            var oldClusterId: String? = null
            var oldPersonId: String? = null

            db.rawQuery(
                "SELECT cluster_id, person_id FROM faces WHERE media_uri=? AND face_index=? AND engine_id=?",
                arrayOf(mediaUri, faceIndex.toString(), engineId)
            ).use { cursor ->
                if (cursor.moveToFirst()) {
                    oldClusterId = cursor.getString(0)
                    oldPersonId = if (cursor.isNull(1)) null else cursor.getString(1)
                }
            }

            if (oldClusterId == null) return false

            val faceId = "${engineId}#${mediaUri}#${faceIndex}"
            val newClusterId = UUID.randomUUID().toString()
            val newPersonId = UUID.randomUUID().toString()
            val now = System.currentTimeMillis()

            val personVals = ContentValues().apply {
                put("id", newPersonId)
                put("name", "")
                put("cover_media_uri", mediaUri)
                put("is_hidden", 0)
                put("engine_id", engineId)
                put("created_at", now)
                put("updated_at", now)
            }
            db.insertOrThrow("people", null, personVals)

            var embBlob: ByteArray? = null
            var modelVersion = BuffaloLFaceEngine.MODEL_VERSION
            var dim = BuffaloLFaceEngine.EMBEDDING_DIMENSION
            db.rawQuery(
                "SELECT embedding, model_version, embedding_dim FROM faces WHERE media_uri=? AND face_index=? AND engine_id=?",
                arrayOf(mediaUri, faceIndex.toString(), engineId)
            ).use { cursor ->
                if (cursor.moveToFirst()) {
                    embBlob = cursor.getBlob(0)
                    modelVersion = cursor.getString(1).orEmpty()
                    dim = cursor.getInt(2)
                }
            }

            if (embBlob == null || embBlob!!.isEmpty()) {
                return false
            }
            val clusterVals = ContentValues().apply {
                put("id", newClusterId)
                put("person_id", newPersonId)
                put("display_name", "")
                put("centroid", embBlob)
                put("embedding_dim", dim)
                put("engine_id", engineId)
                put("model_version", modelVersion)
                put("face_count", 1)
                put("created_at", now)
                put("updated_at", now)
            }
            db.insertOrThrow("clusters", null, clusterVals)

            val faceVals = ContentValues().apply {
                put("cluster_id", newClusterId)
                put("person_id", newPersonId)
            }
            db.update("faces", faceVals, "media_uri=? AND face_index=? AND engine_id=?", arrayOf(mediaUri, faceIndex.toString(), engineId))
            store.dbHelpers.syncVideoFaceTrack(db, engineId, mediaUri, faceIndex, newPersonId, newClusterId)

            if (oldPersonId != null) {
                store.dbHelpers.recordFeedback(db, "REMOVE_FACE_FROM_PERSON", faceId, oldPersonId, engineId = engineId)
            }
            if (oldClusterId != null) {
                val removed = embBlob?.let { FaceVectorMath.bytesToFloats(it) }
                if (removed != null && removed.isNotEmpty()) {
                    store.dbHelpers.removeFromCentroidIncremental(db, oldClusterId, removed, engineId, modelVersion)
                } else {
                    store.dbHelpers.recomputeCentroid(db, oldClusterId, engineId, modelVersion)
                }
            }
            if (!oldPersonId.isNullOrBlank()) {
                val clearCover = ContentValues().apply {
                    putNull("cover_face_id")
                    putNull("cover_media_uri")
                    putNull("cover_face_index")
                    put("updated_at", now)
                }
                db.update(
                    "people",
                    clearCover,
                    "id=? AND (cover_face_id=? OR cover_media_uri=?)",
                    arrayOf(oldPersonId, faceId, mediaUri)
                )
            }
            store.pruneEmptyAutoPeople(db, engineId)

            db.setTransactionSuccessful()
            return true
        } finally {
            db.endTransaction()
            store.cache.clearPeopleMemoryCache()
            FaceStoreEvents.scheduleNotifyAllUpdated()
        }
    }

    /**
     * Merges multiple duplicate people into [targetPersonId]. Returns count of merged source people.
     */
    @Synchronized
    fun mergeMultiplePeople(
        sourcePersonIds: Collection<String>,
        targetPersonId: String
    ): Int {
        val sources = sourcePersonIds.distinct().filter { it != targetPersonId }
        if (sources.isEmpty()) return 0
        val db = store.writableDatabase
        val now = System.currentTimeMillis()
        var merged = 0
        db.beginTransaction()
        try {
            for (sourceId in sources) {
                if (mergePeopleInternal(db, sourceId, targetPersonId, now)) {
                    merged++
                }
            }
            if (merged > 0) db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
            if (merged > 0) {
                store.cache.clearPeopleMemoryCache()
                FaceStoreEvents.scheduleNotifyAllUpdated()
            }
        }
        return merged
    }

    /**
     * Manually assigns or reassigns a single face to an existing person.
     */
    @Synchronized
    fun assignFaceToPerson(
        mediaUri: String,
        faceIndex: Int,
        targetPersonId: String,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ): Boolean = assignFacesToPerson(
        faces = listOf(mediaUri to faceIndex),
        targetPersonId = targetPersonId,
        engineId = engineId
    ) > 0

    /**
     * Manually assigns or reassigns a batch of faces to an existing person in one transaction.
     */
    @Synchronized
    fun assignFacesToPerson(
        faces: List<Pair<String, Int>>,
        targetPersonId: String,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ): Int {
        val uniqueFaces = faces.distinct()
        if (uniqueFaces.isEmpty() || targetPersonId.isBlank()) return 0
        val db = store.writableDatabase
        db.beginTransaction()
        try {
            val targetName = store.dbHelpers.getPersonName(db, targetPersonId)
            val now = System.currentTimeMillis()
            var targetClusterId: String? = null
            var targetModelVersion = BuffaloLFaceEngine.MODEL_VERSION

            db.rawQuery(
                "SELECT id, model_version FROM clusters WHERE person_id=? AND engine_id=? ORDER BY face_count DESC LIMIT 1",
                arrayOf(targetPersonId, engineId)
            ).use { cursor ->
                if (cursor.moveToFirst()) {
                    targetClusterId = cursor.getString(0)
                    targetModelVersion = cursor.getString(1).orEmpty().ifBlank { BuffaloLFaceEngine.MODEL_VERSION }
                }
            }

            val affectedOldClusters = LinkedHashMap<String, String>() // clusterId -> modelVersion
            val affectedOldClusterEmbeddings = LinkedHashMap<String, MutableList<FloatArray>>()
            val targetAddedEmbeddings = mutableListOf<FloatArray>()
            val affectedOldPeople = LinkedHashSet<String>()
            val priorFaceSnapshots = mutableListOf<StoredFace>()
            var updatedCount = 0

            for ((mediaUri, faceIndex) in uniqueFaces) {
                var oldClusterId: String? = null
                var oldPersonId: String? = null
                var embBlob: ByteArray? = null
                var modelVersion = targetModelVersion
                var dim = BuffaloLFaceEngine.EMBEDDING_DIMENSION
                var priorSnapshot: StoredFace? = null

                db.rawQuery(
                    """SELECT cluster_id, person_id, embedding, model_version, embedding_dim,
                              box_left, box_top, box_right, box_bottom, detection_confidence, quality_score
                       FROM faces WHERE media_uri=? AND face_index=? AND engine_id=?""".trimIndent(),
                    arrayOf(mediaUri, faceIndex.toString(), engineId)
                ).use { cursor ->
                    if (!cursor.moveToFirst()) continue
                    oldClusterId = if (cursor.isNull(0)) null else cursor.getString(0)
                    oldPersonId = if (cursor.isNull(1)) null else cursor.getString(1)
                    embBlob = cursor.getBlob(2)
                    modelVersion = cursor.getString(3).orEmpty().ifBlank { targetModelVersion }
                    dim = cursor.getInt(4).takeIf { it > 0 } ?: BuffaloLFaceEngine.EMBEDDING_DIMENSION
                    priorSnapshot = StoredFace(
                        mediaUri = mediaUri,
                        faceIndex = faceIndex,
                        clusterId = oldClusterId.orEmpty(),
                        embedding = embBlob?.let { FaceVectorMath.bytesToFloats(it) } ?: FloatArray(0),
                        personId = oldPersonId,
                        boxLeft = cursor.getFloat(5),
                        boxTop = cursor.getFloat(6),
                        boxRight = cursor.getFloat(7),
                        boxBottom = cursor.getFloat(8),
                        confidence = cursor.getFloat(9),
                        quality = cursor.getFloat(10),
                        engineId = engineId,
                        modelVersion = modelVersion
                    )
                }
                priorSnapshot?.let { priorFaceSnapshots += it }

                if (targetClusterId == null) {
                    // Refuse to seed a cluster with an empty centroid; cosine matching against
                    // ByteArray(0) is undefined and poisons later auto-assignment.
                    if (embBlob == null || embBlob!!.isEmpty()) {
                        continue
                    }
                    val createdClusterId = UUID.randomUUID().toString()
                    val clusterVals = ContentValues().apply {
                        put("id", createdClusterId)
                        put("person_id", targetPersonId)
                        put("display_name", targetName)
                        put("centroid", embBlob)
                        put("embedding_dim", dim)
                        put("engine_id", engineId)
                        put("model_version", modelVersion)
                        put("face_count", 0)
                        put("created_at", now)
                        put("updated_at", now)
                    }
                    db.insertOrThrow("clusters", null, clusterVals)
                    targetClusterId = createdClusterId
                    targetModelVersion = modelVersion
                }

                val faceVals = ContentValues().apply {
                    put("cluster_id", targetClusterId)
                    put("person_id", targetPersonId)
                }
                val rows = db.update(
                    "faces",
                    faceVals,
                    "media_uri=? AND face_index=? AND engine_id=?",
                    arrayOf(mediaUri, faceIndex.toString(), engineId)
                )
                if (rows > 0) {
                    store.dbHelpers.syncVideoFaceTrack(db, engineId, mediaUri, faceIndex, targetPersonId, targetClusterId)
                    updatedCount++
                    val faceId = "${engineId}#${mediaUri}#${faceIndex}"
                    store.dbHelpers.recordFeedback(db, "ASSIGN_FACE_TO_PERSON", faceId, targetPersonId, engineId = engineId)
                    val acceptedVals = ContentValues().apply { put("status", "accepted") }
                    db.update(
                        "review_suggestions",
                        acceptedVals,
                        "media_uri=? AND face_index=? AND engine_id=? AND suggested_person_id=? AND status='pending'",
                        arrayOf(mediaUri, faceIndex.toString(), engineId, targetPersonId)
                    )
                    val rejectedVals = ContentValues().apply { put("status", "rejected") }
                    db.update(
                        "review_suggestions",
                        rejectedVals,
                        "media_uri=? AND face_index=? AND engine_id=? AND suggested_person_id!=? AND status='pending'",
                        arrayOf(mediaUri, faceIndex.toString(), engineId, targetPersonId)
                    )
                    val emb = embBlob?.let { FaceVectorMath.bytesToFloats(it) }?.takeIf { it.isNotEmpty() }
                    if (emb != null) {
                        targetAddedEmbeddings += emb
                    }
                    if (!oldClusterId.isNullOrBlank() && oldClusterId != targetClusterId) {
                        affectedOldClusters[oldClusterId!!] = modelVersion
                        if (emb != null) {
                            affectedOldClusterEmbeddings.getOrPut(oldClusterId!!) { mutableListOf() }.add(emb)
                        }
                    }
                    if (!oldPersonId.isNullOrBlank() && oldPersonId != targetPersonId) {
                        affectedOldPeople.add(oldPersonId!!)
                    }
                }
            }

            if (updatedCount > 0) {
                // Prefer O(dim) incremental centroid math for interactive assigns; full recompute
                // only when we lack a usable embedding snapshot.
                val tid = targetClusterId
                if (tid != null) {
                    if (targetAddedEmbeddings.isNotEmpty()) {
                        for (emb in targetAddedEmbeddings) {
                            store.dbHelpers.updateCentroidIncremental(db, tid, emb, engineId, targetModelVersion)
                        }
                    } else {
                        store.dbHelpers.recomputeCentroid(db, tid, engineId, targetModelVersion)
                    }
                }
                affectedOldClusters.forEach { (clusterId, fallbackModelVer) ->
                    val clusterModelVer = db.rawQuery(
                        "SELECT model_version FROM clusters WHERE id=?",
                        arrayOf(clusterId)
                    ).use { c ->
                        if (c.moveToFirst() && !c.isNull(0)) c.getString(0).ifBlank { fallbackModelVer } else fallbackModelVer
                    }
                    val removed = affectedOldClusterEmbeddings[clusterId]
                    if (!removed.isNullOrEmpty()) {
                        for (emb in removed) {
                            store.dbHelpers.removeFromCentroidIncremental(db, clusterId, emb, engineId, clusterModelVer)
                        }
                    } else {
                        store.dbHelpers.recomputeCentroid(db, clusterId, engineId, clusterModelVer)
                    }
                }
                val removedOldPeople = mutableListOf<RestorablePersonRecord>()
                for (oldPersonId in affectedOldPeople) {
                    val snapshot = store.correctionHistoryStore.readRestorablePersonRecord(db, oldPersonId)
                    val deleted = db.delete(
                        "people",
                        "id=? AND NOT EXISTS (SELECT 1 FROM faces WHERE person_id=?) AND NOT EXISTS (SELECT 1 FROM pet_detections WHERE person_id=?)",
                        arrayOf(oldPersonId, oldPersonId, oldPersonId)
                    )
                    if (deleted > 0 && snapshot != null) {
                        removedOldPeople += snapshot
                    }
                }
                val personVals = ContentValues().apply { put("updated_at", now) }
                db.update("people", personVals, "id=?", arrayOf(targetPersonId))
                if (priorFaceSnapshots.isNotEmpty()) {
                    val label = targetName.ifBlank { "person" }
                    val basePayload = CorrectionHistoryCodec.encodeAssignFacesPayload(
                        AssignFacesUndoPayload(
                            targetPersonId = targetPersonId,
                            engineId = engineId,
                            previousFaces = priorFaceSnapshots
                        )
                    )
                    val payloadWithPeople = if (removedOldPeople.isNotEmpty()) {
                        JSONObject(basePayload).apply {
                            put("removedPeople", store.correctionHistoryStore.encodeRestorablePeopleArray(removedOldPeople))
                        }.toString()
                    } else {
                        basePayload
                    }
                    store.recordCorrectionHistory(
                        db = db,
                        engineId = engineId,
                        actionType = CorrectionActionType.ASSIGN_FACES,
                        summary = "Assigned $updatedCount face${if (updatedCount == 1) "" else "s"} to $label",
                        payloadJson = payloadWithPeople
                    )
                }
            }

            db.setTransactionSuccessful()
            return updatedCount
        } finally {
            db.endTransaction()
            store.cache.clearPeopleMemoryCache()
            FaceStoreEvents.scheduleNotifyAllUpdated()
        }
    }

    /**
     * Splits a selected batch of faces into a brand-new person (optionally named).
     * Returns the new person's ID, or null if no valid faces were moved.
     */
    @Synchronized
    fun splitFacesIntoNewPerson(
        faces: List<Pair<String, Int>>,
        newPersonName: String = "",
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ): String? {
        val uniqueFaces = faces.distinct()
        if (uniqueFaces.isEmpty()) return null
        val db = store.writableDatabase
        db.beginTransaction()
        try {
            val cleanName = newPersonName.trim().take(80)
            val now = System.currentTimeMillis()
            val newPersonId = UUID.randomUUID().toString()
            val newClusterId = UUID.randomUUID().toString()

            var firstMediaUri: String? = null
            var firstEmbBlob: ByteArray? = null
            var clusterModelVersion = BuffaloLFaceEngine.MODEL_VERSION
            var clusterDim = BuffaloLFaceEngine.EMBEDDING_DIMENSION
            val validFaces = mutableListOf<Triple<String, Int, Pair<String?, String?>>>()
            val priorFaceSnapshots = mutableListOf<StoredFace>()

            for ((mediaUri, faceIndex) in uniqueFaces) {
                db.rawQuery(
                    """SELECT cluster_id, person_id, embedding, model_version, embedding_dim,
                              box_left, box_top, box_right, box_bottom, detection_confidence, quality_score
                       FROM faces WHERE media_uri=? AND face_index=? AND engine_id=?""".trimIndent(),
                    arrayOf(mediaUri, faceIndex.toString(), engineId)
                ).use { cursor ->
                    if (cursor.moveToFirst()) {
                        val oldCluster = if (cursor.isNull(0)) null else cursor.getString(0)
                        val oldPerson = if (cursor.isNull(1)) null else cursor.getString(1)
                        val blob = cursor.getBlob(2)
                        val mv = cursor.getString(3).orEmpty().ifBlank { BuffaloLFaceEngine.MODEL_VERSION }
                        if (firstMediaUri == null) {
                            firstMediaUri = mediaUri
                            firstEmbBlob = blob
                            clusterModelVersion = mv
                            clusterDim = cursor.getInt(4).takeIf { it > 0 } ?: BuffaloLFaceEngine.EMBEDDING_DIMENSION
                        }
                        priorFaceSnapshots += StoredFace(
                            mediaUri = mediaUri,
                            faceIndex = faceIndex,
                            clusterId = oldCluster.orEmpty(),
                            embedding = FaceVectorMath.bytesToFloats(blob),
                            personId = oldPerson,
                            boxLeft = cursor.getFloat(5),
                            boxTop = cursor.getFloat(6),
                            boxRight = cursor.getFloat(7),
                            boxBottom = cursor.getFloat(8),
                            confidence = cursor.getFloat(9),
                            quality = cursor.getFloat(10),
                            engineId = engineId,
                            modelVersion = mv
                        )
                        validFaces.add(Triple(mediaUri, faceIndex, oldCluster to oldPerson))
                    }
                }
            }

            if (validFaces.isEmpty() || firstMediaUri == null) return null

            val personVals = ContentValues().apply {
                put("id", newPersonId)
                put("name", cleanName)
                put("cover_media_uri", firstMediaUri)
                put("is_hidden", 0)
                put("engine_id", engineId)
                put("created_at", now)
                put("updated_at", now)
            }
            db.insertOrThrow("people", null, personVals)

            val clusterVals = ContentValues().apply {
                put("id", newClusterId)
                put("person_id", newPersonId)
                put("display_name", cleanName)
                put("centroid", firstEmbBlob ?: ByteArray(0))
                put("embedding_dim", clusterDim)
                put("engine_id", engineId)
                put("model_version", clusterModelVersion)
                put("face_count", validFaces.size)
                put("created_at", now)
                put("updated_at", now)
            }
            db.insertOrThrow("clusters", null, clusterVals)

            val affectedOldClusters = LinkedHashSet<String>()
            val affectedOldPeople = LinkedHashSet<String>()

            for ((mediaUri, faceIndex, oldLinks) in validFaces) {
                val (oldCluster, oldPerson) = oldLinks
                val faceVals = ContentValues().apply {
                    put("cluster_id", newClusterId)
                    put("person_id", newPersonId)
                }
                db.update(
                    "faces",
                    faceVals,
                    "media_uri=? AND face_index=? AND engine_id=?",
                    arrayOf(mediaUri, faceIndex.toString(), engineId)
                )
                store.dbHelpers.syncVideoFaceTrack(db, engineId, mediaUri, faceIndex, newPersonId, newClusterId)
                val faceId = "${engineId}#${mediaUri}#${faceIndex}"
                if (!oldPerson.isNullOrBlank()) {
                    store.dbHelpers.recordFeedback(db, "REMOVE_FACE_FROM_PERSON", faceId, oldPerson, engineId = engineId)
                    affectedOldPeople.add(oldPerson)
                }
                store.dbHelpers.recordFeedback(db, "ASSIGN_FACE_TO_PERSON", faceId, newPersonId, engineId = engineId)
                if (!oldCluster.isNullOrBlank()) {
                    affectedOldClusters.add(oldCluster)
                }
            }

            store.dbHelpers.recomputeCentroid(db, newClusterId, engineId, clusterModelVersion)
            for (oldCluster in affectedOldClusters) {
                val oldClusterModelVer = db.rawQuery(
                    "SELECT model_version FROM clusters WHERE id=?",
                    arrayOf(oldCluster)
                ).use { c ->
                    if (c.moveToFirst() && !c.isNull(0)) c.getString(0).ifBlank { clusterModelVersion } else clusterModelVersion
                }
                store.dbHelpers.recomputeCentroid(db, oldCluster, engineId, oldClusterModelVer)
            }
            val removedOldPeople = mutableListOf<RestorablePersonRecord>()
            for (oldPerson in affectedOldPeople) {
                val snapshot = store.correctionHistoryStore.readRestorablePersonRecord(db, oldPerson)
                val deleted = db.delete(
                    "people",
                    "id=? AND NOT EXISTS (SELECT 1 FROM faces WHERE person_id=?) AND NOT EXISTS (SELECT 1 FROM pet_detections WHERE person_id=?)",
                    arrayOf(oldPerson, oldPerson, oldPerson)
                )
                if (deleted > 0 && snapshot != null) {
                    removedOldPeople += snapshot
                }
            }
            if (priorFaceSnapshots.isNotEmpty()) {
                val label = cleanName.ifBlank { "new person" }
                val basePayload = CorrectionHistoryCodec.encodeSplitFacesPayload(
                    SplitFacesUndoPayload(
                        createdPersonId = newPersonId,
                        engineId = engineId,
                        previousFaces = priorFaceSnapshots
                    )
                )
                val payloadWithPeople = if (removedOldPeople.isNotEmpty()) {
                    JSONObject(basePayload).apply {
                        put("removedPeople", store.correctionHistoryStore.encodeRestorablePeopleArray(removedOldPeople))
                    }.toString()
                } else {
                    basePayload
                }
                store.recordCorrectionHistory(
                    db = db,
                    engineId = engineId,
                    actionType = CorrectionActionType.SPLIT_FACES,
                    summary = "Split ${priorFaceSnapshots.size} face${if (priorFaceSnapshots.size == 1) "" else "s"} into $label",
                    payloadJson = payloadWithPeople
                )
            }

            db.setTransactionSuccessful()
            return newPersonId
        } finally {
            db.endTransaction()
            store.cache.clearPeopleMemoryCache()
            FaceStoreEvents.scheduleNotifyAllUpdated()
        }
    }

    /**
     * Batch-removes multiple faces from their current person(s), returning count removed.
     */
    @Synchronized
    fun removeFacesFromPerson(
        faces: List<Pair<String, Int>>,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ): Int {
        var removed = 0
        for ((mediaUri, faceIndex) in faces.distinct()) {
            if (removeFaceFromPerson(mediaUri, faceIndex, engineId)) {
                removed++
            }
        }
        return removed
    }

    /**
     * Lists sub-clusters belonging to a person so incorrect sub-groups can be split cleanly.
     */
    fun clustersForPerson(
        personId: String,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ): List<FaceClusterSummary> {
        val result = mutableListOf<FaceClusterSummary>()
        store.readableDatabase.rawQuery(
            """SELECT c.id, c.display_name, COUNT(f.media_uri) AS cnt, MIN(f.media_uri) AS sample_uri
               FROM clusters c
               JOIN faces f ON f.cluster_id = c.id AND f.engine_id = c.engine_id
               WHERE c.person_id = ? AND c.engine_id = ?
               GROUP BY c.id
               HAVING cnt > 0
               ORDER BY cnt DESC""".trimIndent(),
            arrayOf(personId, engineId)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                result += FaceClusterSummary(
                    id = cursor.getString(0),
                    displayName = cursor.getString(1).orEmpty(),
                    faceCount = cursor.getInt(2),
                    sampleUri = if (cursor.isNull(3)) null else cursor.getString(3)
                )
            }
        }
        return result
    }

    @Synchronized
    fun setPersonHidden(personId: String, isHidden: Boolean) {
        val vals = ContentValues().apply {
            put("is_hidden", if (isHidden) 1 else 0)
            put("updated_at", System.currentTimeMillis())
        }
        store.writableDatabase.update("people", vals, "id=?", arrayOf(personId))
        store.cache.clearPeopleMemoryCache()
        FaceStoreEvents.scheduleNotifyAllUpdated()
    }

    @Synchronized
    fun setPersonCover(personId: String, mediaUri: String) {
        val db = store.writableDatabase
        val selectedFace = db.rawQuery(
            """SELECT face_id, face_index FROM faces
               WHERE person_id=? AND media_uri=?
               ORDER BY quality_score DESC, detection_confidence DESC,
                        ((box_right - box_left) * (box_bottom - box_top)) DESC,
                        face_index ASC
               LIMIT 1""".trimIndent(),
            arrayOf(personId, mediaUri)
        ).use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) to cursor.getInt(1) else null
        }
        val vals = ContentValues().apply {
            put("cover_media_uri", mediaUri)
            // A cover photo is not necessarily a detected face. Only replace the stable
            // representative-face ID/index if that photo contains a face for this person.
            if (selectedFace != null) {
                put("cover_face_id", selectedFace.first)
                put("cover_face_index", selectedFace.second)
            }
            put("updated_at", System.currentTimeMillis())
        }
        db.update("people", vals, "id=?", arrayOf(personId))
        store.cache.clearPeopleMemoryCache()
        FaceStoreEvents.scheduleNotifyAllUpdated()
    }

    fun unassignedFaceCount(engineId: String, modelVersion: String): Int =
        store.readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM faces WHERE engine_id=? AND model_version=? AND person_id IS NULL",
            arrayOf(engineId, modelVersion)
        ).use { cursor -> if (cursor.moveToFirst()) cursor.getInt(0) else 0 }

    fun faceEmbeddingCount(engineId: String, modelVersion: String): Int =
        store.readableDatabase.rawQuery("SELECT COUNT(*) FROM faces WHERE engine_id=? AND model_version=?", arrayOf(engineId, modelVersion))
            .use { cursor -> if (cursor.moveToFirst()) cursor.getInt(0) else 0 }

    fun isGroupingRequired(engineId: String, modelVersion: String, strategyVersion: Int): Boolean {
        val count = faceEmbeddingCount(engineId, modelVersion)
        if (count == 0) return false
        return store.readableDatabase.rawQuery(
            "SELECT status, strategy_version, face_count FROM grouping_state WHERE engine_id=? AND model_version=? LIMIT 1",
            arrayOf(engineId, modelVersion)
        ).use { cursor ->
            !cursor.moveToFirst() || cursor.getString(0) != "completed" ||
                cursor.getInt(1) != strategyVersion || cursor.getInt(2) != count
        }
    }

    fun groupingFailure(engineId: String, modelVersion: String, strategyVersion: Int): String? =
        store.readableDatabase.rawQuery(
            "SELECT error_message FROM grouping_state WHERE engine_id=? AND model_version=? AND strategy_version=? AND status='failed' LIMIT 1",
            arrayOf(engineId, modelVersion, strategyVersion.toString())
        ).use { cursor ->
            if (!cursor.moveToFirst()) null
            else cursor.getString(0)?.takeIf { it.isNotBlank() } ?: "Grouping failed"
        }

    @Synchronized
    fun markGroupingPending(engineId: String, modelVersion: String, strategyVersion: Int,
        faceCount: Int = faceEmbeddingCount(engineId, modelVersion)
    ) = saveGroupingState(engineId, modelVersion, strategyVersion, "pending", 0, faceCount, null)

    @Synchronized
    fun markGroupingCompleted(engineId: String, modelVersion: String, strategyVersion: Int, groupedPeople: Int,
        faceCount: Int = faceEmbeddingCount(engineId, modelVersion)
    ) = saveGroupingState(engineId, modelVersion, strategyVersion, "completed", groupedPeople, faceCount, null)

    @Synchronized
    fun markGroupingFailed(engineId: String, modelVersion: String, strategyVersion: Int, errorMessage: String,
        faceCount: Int = faceEmbeddingCount(engineId, modelVersion)
    ) = saveGroupingState(engineId, modelVersion, strategyVersion, "failed", 0, faceCount, errorMessage)

    private fun saveGroupingState(engineId: String, modelVersion: String, strategyVersion: Int, status: String,
        groupedPeople: Int, faceCount: Int, errorMessage: String?
    ) {
        val values = ContentValues().apply {
            put("engine_id", engineId); put("model_version", modelVersion)
            put("strategy_version", strategyVersion); put("status", status)
            put("grouped_people", groupedPeople); put("face_count", faceCount)
            if (errorMessage == null) putNull("error_message") else put("error_message", errorMessage)
            put("updated_at", System.currentTimeMillis())
        }
        store.writableDatabase.insertWithOnConflict("grouping_state", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    @Synchronized
    fun setPersonPinned(personId: String, pinned: Boolean) {
        val vals = ContentValues().apply {
            put("is_pinned", if (pinned) 1 else 0)
            put("updated_at", System.currentTimeMillis())
        }
        store.writableDatabase.update("people", vals, "id=?", arrayOf(personId))
        store.cache.clearPeopleMemoryCache()
        FaceStoreEvents.scheduleNotifyAllUpdated()
    }

    @Synchronized
    fun setPersonIsMe(personId: String, isMe: Boolean, engineId: String = BuffaloLFaceEngine.ENGINE_ID) {
        val db = store.writableDatabase
        db.beginTransaction()
        try {
            if (isMe) {
                val clearVals = ContentValues().apply { put("is_me", 0) }
                db.update("people", clearVals, "engine_id=?", arrayOf(engineId))
            }
            val vals = ContentValues().apply {
                put("is_me", if (isMe) 1 else 0)
                put("updated_at", System.currentTimeMillis())
            }
            db.update("people", vals, "id=?", arrayOf(personId))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        store.cache.clearPeopleMemoryCache()
        FaceStoreEvents.scheduleNotifyAllUpdated()
    }

    @Synchronized
    fun setPersonIsPet(personId: String, isPet: Boolean) {
        val vals = ContentValues().apply {
            put("is_pet", if (isPet) 1 else 0)
            put("updated_at", System.currentTimeMillis())
        }
        store.writableDatabase.update("people", vals, "id=?", arrayOf(personId))
        store.cache.clearPeopleMemoryCache()
        FaceStoreEvents.scheduleNotifyAllUpdated()
    }

    @Synchronized
    fun setPersonShowLess(personId: String, showLess: Boolean) {
        val vals = ContentValues().apply {
            put("show_less", if (showLess) 1 else 0)
            put("updated_at", System.currentTimeMillis())
        }
        store.writableDatabase.update("people", vals, "id=?", arrayOf(personId))
        store.cache.clearPeopleMemoryCache()
        FaceStoreEvents.scheduleNotifyAllUpdated()
    }

    @Synchronized
    fun updatePersonProfile(
        personId: String,
        name: String? = null,
        relationship: String = "",
        aliases: String = "",
        birthday: String = ""
    ) {
        val cleanName = name?.trim()?.take(80)
        val vals = ContentValues().apply {
            if (cleanName != null) {
                put("name", cleanName)
            }
            put("relationship", relationship.trim().take(60))
            put("aliases", aliases.trim().take(160))
            put("birthday", birthday.trim().take(40))
            put("updated_at", System.currentTimeMillis())
        }
        val db = store.writableDatabase
        db.update("people", vals, "id=?", arrayOf(personId))
        if (cleanName != null) {
            val clusterVals = ContentValues().apply { put("display_name", cleanName) }
            db.update("clusters", clusterVals, "person_id=?", arrayOf(personId))
        }
        store.cache.clearPeopleMemoryCache()
        FaceStoreEvents.scheduleNotifyAllUpdated()
    }

    @Synchronized
    fun setPersonCoverFace(
        personId: String,
        mediaUri: String,
        faceIndex: Int,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ) {
        val db = store.writableDatabase
        val resolvedEngineId = db.rawQuery(
            "SELECT engine_id FROM people WHERE id=? LIMIT 1",
            arrayOf(personId)
        ).use { c ->
            if (c.moveToFirst()) c.getString(0)?.takeIf { it.isNotBlank() } ?: engineId else engineId
        }
        val vals = ContentValues().apply {
            put("cover_face_id", "$resolvedEngineId#$mediaUri#$faceIndex")
            put("cover_media_uri", mediaUri)
            put("cover_face_index", faceIndex)
            put("updated_at", System.currentTimeMillis())
        }
        db.update("people", vals, "id=?", arrayOf(personId))
        store.cache.clearPeopleMemoryCache()
        FaceStoreEvents.scheduleNotifyAllUpdated()
    }

    @Synchronized
    fun clearPersonCover(personId: String) {
        val vals = ContentValues().apply {
            putNull("cover_face_id")
            putNull("cover_media_uri")
            putNull("cover_face_index")
            put("updated_at", System.currentTimeMillis())
        }
        store.writableDatabase.update("people", vals, "id=?", arrayOf(personId))
        store.cache.clearPeopleMemoryCache()
        FaceStoreEvents.scheduleNotifyAllUpdated()
    }

    /**
     * Merges [sourcePersonIds] into [targetPersonId] and returns a [MergeUndoSnapshot] so the
     * user can undo the merge cleanly.
     */
    @Synchronized
    fun mergePeopleWithUndoSnapshot(
        sourcePersonIds: List<String>,
        targetPersonId: String,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ): MergeUndoSnapshot? {
        val cleanSources = sourcePersonIds.distinct().filter { it.isNotBlank() && it != targetPersonId }
        if (cleanSources.isEmpty()) return null

        val db = store.readableDatabase
        val resolvedEngineId = db.rawQuery(
            "SELECT engine_id FROM people WHERE id=? LIMIT 1",
            arrayOf(targetPersonId)
        ).use { c ->
            if (c.moveToFirst()) c.getString(0)?.takeIf { it.isNotBlank() } ?: engineId else engineId
        }
        val previousTargetName = store.dbHelpers.getPersonName(db, targetPersonId)
        val removedPeople = mutableListOf<RestorablePersonRecord>()
        val movedFaces = mutableListOf<StoredFace>()
        val migratedVideoTracks = mutableListOf<MigratedVideoTrackRef>()
        val migratedPetDetections = mutableListOf<MigratedPetDetectionRef>()

        for (srcId in cleanSources) {
            var srcEngineId = resolvedEngineId
            store.correctionHistoryStore.readRestorablePersonRecord(db, srcId)?.let { rec ->
                if (rec.engineId.isNotBlank()) srcEngineId = rec.engineId
                removedPeople += rec
            }
            movedFaces += store.petAndVideoStore.faceReferencesForPerson(db, srcId, srcEngineId)
            db.rawQuery(
                "SELECT id, cluster_id FROM video_face_tracks WHERE person_id=?",
                arrayOf(srcId)
            ).use { c ->
                while (c.moveToNext()) {
                    migratedVideoTracks += MigratedVideoTrackRef(
                        trackId = c.getString(0),
                        previousPersonId = srcId,
                        previousClusterId = if (c.isNull(1)) null else c.getString(1)
                    )
                }
            }
            db.rawQuery(
                "SELECT id FROM pet_detections WHERE person_id=?",
                arrayOf(srcId)
            ).use { c ->
                while (c.moveToNext()) {
                    migratedPetDetections += MigratedPetDetectionRef(
                        detectionId = c.getString(0),
                        previousPersonId = srcId
                    )
                }
            }
        }

        val merged = mergeMultiplePeople(cleanSources, targetPersonId)
        if (merged == 0) return null
        val snapshot = MergeUndoSnapshot(
            targetPersonId = targetPersonId,
            engineId = resolvedEngineId,
            removedPeople = removedPeople,
            movedFaces = movedFaces,
            migratedVideoTracks = migratedVideoTracks,
            migratedPetDetections = migratedPetDetections,
            previousTargetName = previousTargetName
        )
        val targetLabel = store.dbHelpers.getPersonName(targetPersonId).ifBlank { "person" }
        val payloadJson = JSONObject(CorrectionHistoryCodec.encodeMergeSnapshot(snapshot)).apply {
            put("removedPeople", store.correctionHistoryStore.encodeRestorablePeopleArray(snapshot.removedPeople))
            if (snapshot.migratedVideoTracks.isNotEmpty()) {
                put("migratedVideoTracks", JSONArray().apply {
                    snapshot.migratedVideoTracks.forEach { t ->
                        put(JSONObject().apply {
                            put("trackId", t.trackId)
                            put("previousPersonId", t.previousPersonId)
                            put("previousClusterId", t.previousClusterId ?: JSONObject.NULL)
                        })
                    }
                })
            }
            if (snapshot.migratedPetDetections.isNotEmpty()) {
                put("migratedPetDetections", JSONArray().apply {
                    snapshot.migratedPetDetections.forEach { pd ->
                        put(JSONObject().apply {
                            put("detectionId", pd.detectionId)
                            put("previousPersonId", pd.previousPersonId)
                        })
                    }
                })
            }
        }.toString()
        val recordedHistoryId = store.recordCorrectionHistory(
            db = store.writableDatabase,
            engineId = resolvedEngineId,
            actionType = CorrectionActionType.MERGE_PEOPLE,
            summary = "Merged ${cleanSources.size} group${if (cleanSources.size == 1) "" else "s"} into $targetLabel",
            payloadJson = payloadJson
        )
        val persistedHistoryId = recordedHistoryId.takeIf { payloadJson.length <= 1_000_000 }
        return snapshot.copy(correctionHistoryId = persistedHistoryId)
    }

    /**
     * Reverses a prior [mergePeopleWithUndoSnapshot].
     */
    @Synchronized
    fun undoMerge(snapshot: MergeUndoSnapshot): Boolean {
        if (snapshot.removedPeople.isEmpty() &&
            snapshot.movedFaces.isEmpty() &&
            snapshot.migratedVideoTracks.isEmpty() &&
            snapshot.migratedPetDetections.isEmpty()
        ) return false
        val db = store.writableDatabase
        val now = System.currentTimeMillis()
        val affectedClusters = mutableMapOf<String, String>()

        db.beginTransaction()
        try {
            for (person in snapshot.removedPeople) {
                store.correctionHistoryStore.upsertRestorablePerson(db, person, now)
            }

            val targetPersonVals = ContentValues().apply {
                put("name", snapshot.previousTargetName)
                put("updated_at", now)
            }
            db.update("people", targetPersonVals, "id=?", arrayOf(snapshot.targetPersonId))
            val targetClusterVals = ContentValues().apply {
                put("display_name", snapshot.previousTargetName)
                put("updated_at", now)
            }
            db.update(
                "clusters",
                targetClusterVals,
                "person_id=? AND engine_id=?",
                arrayOf(snapshot.targetPersonId, snapshot.engineId)
            )

            for (face in snapshot.movedFaces) {
                val origPersonId = face.personId ?: continue
                val origClusterId = face.clusterId.ifBlank { UUID.randomUUID().toString() }
                val origPersonName = store.dbHelpers.getPersonName(db, origPersonId)
                val seedDim = if (face.embedding.isNotEmpty()) face.embedding.size else store.dbHelpers.expectedEmbeddingDim(face.engineId)
                val cVals = ContentValues().apply {
                    put("id", origClusterId)
                    put("person_id", origPersonId)
                    put("display_name", origPersonName)
                    put("centroid", FaceVectorMath.floatsToBytes(face.embedding))
                    put("embedding_dim", seedDim)
                    put("engine_id", face.engineId)
                    put("model_version", face.modelVersion.ifBlank { BuffaloLFaceEngine.MODEL_VERSION })
                    put("face_count", 1)
                    put("created_at", now)
                    put("updated_at", now)
                }
                db.insertWithOnConflict("clusters", null, cVals, SQLiteDatabase.CONFLICT_IGNORE)
                val updCluster = ContentValues().apply {
                    put("person_id", origPersonId)
                    put("display_name", origPersonName)
                    put("updated_at", now)
                }
                db.update("clusters", updCluster, "id=?", arrayOf(origClusterId))

                val fVals = ContentValues().apply {
                    put("person_id", origPersonId)
                    put("cluster_id", origClusterId)
                }
                db.update(
                    "faces",
                    fVals,
                    "media_uri=? AND face_index=? AND engine_id=?",
                    arrayOf(face.mediaUri, face.faceIndex.toString(), face.engineId)
                )
                affectedClusters[origClusterId] = face.modelVersion.ifBlank { BuffaloLFaceEngine.MODEL_VERSION }
            }

            for (trackRef in snapshot.migratedVideoTracks) {
                val tVals = ContentValues().apply {
                    put("person_id", trackRef.previousPersonId)
                    if (trackRef.previousClusterId != null) {
                        put("cluster_id", trackRef.previousClusterId)
                    } else {
                        putNull("cluster_id")
                    }
                }
                db.update("video_face_tracks", tVals, "id=?", arrayOf(trackRef.trackId))
            }

            for (petRef in snapshot.migratedPetDetections) {
                val pdVals = ContentValues().apply {
                    put("person_id", petRef.previousPersonId)
                }
                db.update("pet_detections", pdVals, "id=?", arrayOf(petRef.detectionId))
            }

            db.rawQuery(
                "SELECT id, COALESCE(model_version, ?) FROM clusters WHERE person_id=? AND engine_id=?",
                arrayOf(BuffaloLFaceEngine.MODEL_VERSION, snapshot.targetPersonId, snapshot.engineId)
            ).use { c ->
                while (c.moveToNext()) {
                    val cid = c.getString(0) ?: continue
                    val mv = c.getString(1).orEmpty().ifBlank { BuffaloLFaceEngine.MODEL_VERSION }
                    affectedClusters.putIfAbsent(cid, mv)
                }
            }
            affectedClusters.forEach { (clusterId, mv) ->
                store.dbHelpers.recomputeCentroid(db, clusterId, snapshot.engineId, mv)
            }
            db.execSQL(
                """UPDATE people
                   SET cover_face_id = NULL, cover_media_uri = NULL, cover_face_index = 0, updated_at = ?
                   WHERE id = ?
                     AND cover_face_id IS NOT NULL
                     AND NOT EXISTS (
                         SELECT 1 FROM faces f
                         WHERE f.face_id = people.cover_face_id
                           AND f.person_id = people.id
                           AND f.engine_id = people.engine_id
                     )""".trimIndent(),
                arrayOf<Any>(now, snapshot.targetPersonId)
            )
            val sourceIds = (snapshot.removedPeople.map { it.id } +
                snapshot.movedFaces.mapNotNull { it.personId }).distinct()
            for (srcId in sourceIds) {
                db.delete(
                    "face_feedback",
                    "feedback_type='MERGE_PEOPLE' AND source_id=? AND target_id=? AND engine_id=?",
                    arrayOf(srcId, snapshot.targetPersonId, snapshot.engineId)
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }

        store.cache.clearPeopleMemoryCache()
        FaceStoreEvents.scheduleNotifyAllUpdated()
        return true
    }

}
