package com.amresalehin.emregallery.face

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import java.util.UUID
import kotlin.math.abs
import org.json.JSONArray
import org.json.JSONObject

internal class FaceCorrectionHistoryStore(private val store: FaceClusterStore) {

    companion object {
        // Strict UTF-8 byte budget well below Android's 2MB SQLite CursorWindow limit.
        internal const val MAX_HISTORY_PAYLOAD_BYTES = 500_000
        internal const val MAX_HISTORY_FACES = 2_000
        private const val LIST_VISUAL_MAX_BYTES = 32_768
    }

    internal fun isPayloadWithinBudget(payloadJson: String): Boolean =
        payloadJson.toByteArray(Charsets.UTF_8).size <= MAX_HISTORY_PAYLOAD_BYTES

    internal fun recordCorrectionHistory(
        db: SQLiteDatabase,
        engineId: String,
        actionType: CorrectionActionType,
        summary: String,
        payloadJson: String
    ): String {
        val id = UUID.randomUUID().toString()
        // Guard against Android SQLite 2MB CursorWindow limit on readback using UTF-8 bytes.
        if (!isPayloadWithinBudget(payloadJson)) {
            return id
        }
        val vals = ContentValues().apply {
            put("id", id)
            put("engine_id", engineId)
            put("action_type", actionType.wireValue)
            put("summary", summary)
            put("payload_json", payloadJson)
            put("status", CorrectionHistoryEntry.STATUS_APPLIED)
            put("created_at", System.currentTimeMillis())
            putNull("reverted_at")
        }
        db.insertWithOnConflict("correction_history", null, vals, SQLiteDatabase.CONFLICT_REPLACE)
        // Keep history bounded to the most recent 50 entries per engine.
        runCatching {
            db.execSQL(
                """DELETE FROM correction_history
                   WHERE engine_id=? AND id NOT IN (
                       SELECT id FROM correction_history
                       WHERE engine_id=?
                       ORDER BY created_at DESC, rowid DESC
                       LIMIT 50
                   )""".trimIndent(),
                arrayOf(engineId, engineId)
            )
        }
        return id
    }

    fun getCorrectionHistory(
        engineId: String = BuffaloLFaceEngine.ENGINE_ID,
        includeReverted: Boolean = false,
        limit: Int = 50
    ): List<CorrectionHistoryEntry> {
        val out = mutableListOf<CorrectionHistoryEntry>()
        val statusClause = if (includeReverted) "" else "AND status='${CorrectionHistoryEntry.STATUS_APPLIED}'"
        store.readableDatabase.rawQuery(
            """SELECT id, engine_id, action_type, summary, status, created_at, reverted_at,
                      CASE WHEN LENGTH(CAST(payload_json AS BLOB)) <= $LIST_VISUAL_MAX_BYTES THEN payload_json ELSE NULL END
               FROM correction_history
               WHERE engine_id=? $statusClause
               ORDER BY created_at DESC, rowid DESC
               LIMIT ?""".trimIndent(),
            arrayOf(engineId, limit.coerceIn(1, 200).toString())
        ).use { c ->
            while (c.moveToNext()) {
                val actionType = CorrectionActionType.fromWire(c.getString(2))
                val payloadJson = if (c.isNull(7)) null else c.getString(7)
                out += CorrectionHistoryEntry(
                    id = c.getString(0),
                    engineId = c.getString(1),
                    actionType = actionType,
                    summary = c.getString(3),
                    status = c.getString(4),
                    createdAt = c.getLong(5),
                    revertedAt = if (c.isNull(6)) null else c.getLong(6),
                    visual = CorrectionHistoryCodec.extractVisual(actionType, payloadJson)
                )
            }
        }
        return out
    }

    /**
     * Recovers and reverses a persisted correction by ID, even after an app restart.
     */
    fun undoCorrectionById(correctionId: String): Boolean = synchronized(store.dbWriteLock) {
        if (correctionId.isBlank()) return@synchronized false
        val db = store.writableDatabase
        var actionType: CorrectionActionType? = null
        var payloadJson: String? = null
        var status: String? = null
        db.rawQuery(
            "SELECT action_type, payload_json, status FROM correction_history WHERE id=?",
            arrayOf(correctionId)
        ).use { c ->
            if (c.moveToFirst()) {
                actionType = CorrectionActionType.fromWire(c.getString(0))
                payloadJson = c.getString(1)
                status = c.getString(2)
            }
        }
        if (actionType == null || payloadJson.isNullOrBlank() || status != CorrectionHistoryEntry.STATUS_APPLIED) {
            return@synchronized false
        }

        var invalidatedFaceBoxUri: String? = null
        var undone = false
        db.beginTransaction()
        try {
            undone = when (actionType!!) {
                CorrectionActionType.MERGE_PEOPLE -> {
                    val baseSnap = CorrectionHistoryCodec.decodeMergeSnapshot(payloadJson!!)
                    val enrichedSnap = enrichMergeSnapshotFromPayload(baseSnap, payloadJson!!)
                    store.identityStore.undoMergeInTransaction(db, enrichedSnap)
                }
                CorrectionActionType.RENAME_PERSON -> {
                    val p = CorrectionHistoryCodec.decodeRenamePayload(payloadJson!!)
                    val now = System.currentTimeMillis()
                    val pVals = ContentValues().apply {
                        put("name", p.previousName)
                        put("updated_at", now)
                    }
                    db.update("people", pVals, "id=?", arrayOf(p.personId))
                    val cVals = ContentValues().apply {
                        put("display_name", p.previousName)
                        put("updated_at", now)
                    }
                    db.update("clusters", cVals, "person_id=?", arrayOf(p.personId))
                    true
                }
                CorrectionActionType.ASSIGN_FACES -> {
                    val p = CorrectionHistoryCodec.decodeAssignFacesPayload(payloadJson!!)
                    val removedPeople = decodeRestorablePeopleFromPayload(payloadJson!!)
                    val restored = restoreFacesToPriorAssignments(
                        db = db,
                        priorFaces = p.previousFaces,
                        engineId = p.engineId,
                        removedPeople = removedPeople,
                        targetPersonIdToRecompute = p.targetPersonId
                    )
                    if (restored) {
                        for (face in p.previousFaces) {
                            val faceId = "${p.engineId}#${face.mediaUri}#${face.faceIndex}"
                            db.delete(
                                "face_feedback",
                                "feedback_type='ASSIGN_FACE_TO_PERSON' AND source_id=? AND target_id=? AND engine_id=?",
                                arrayOf(faceId, p.targetPersonId, p.engineId)
                            )
                        }
                    }
                    restored
                }
                CorrectionActionType.SPLIT_FACES -> {
                    val p = CorrectionHistoryCodec.decodeSplitFacesPayload(payloadJson!!)
                    val removedPeople = decodeRestorablePeopleFromPayload(payloadJson!!)
                    val restored = restoreFacesToPriorAssignments(
                        db = db,
                        priorFaces = p.previousFaces,
                        engineId = p.engineId,
                        removedPeople = removedPeople
                    )
                    if (restored) {
                        for (face in p.previousFaces) {
                            val faceId = "${p.engineId}#${face.mediaUri}#${face.faceIndex}"
                            db.delete(
                                "face_feedback",
                                "feedback_type='ASSIGN_FACE_TO_PERSON' AND source_id=? AND target_id=? AND engine_id=?",
                                arrayOf(faceId, p.createdPersonId, p.engineId)
                            )
                            if (!face.personId.isNullOrBlank()) {
                                db.delete(
                                    "face_feedback",
                                    "feedback_type='REMOVE_FACE_FROM_PERSON' AND source_id=? AND target_id=? AND engine_id=?",
                                    arrayOf(faceId, face.personId, p.engineId)
                                )
                            }
                        }
                        db.delete("clusters", "person_id=? AND engine_id=?", arrayOf(p.createdPersonId, p.engineId))
                        db.delete("people", "id=?", arrayOf(p.createdPersonId))
                    }
                    restored
                }
                CorrectionActionType.DISMISS_FACES -> {
                    val p = CorrectionHistoryCodec.decodeDismissFacesPayload(payloadJson!!)
                    val removedPeople = decodeRestorablePeopleFromPayload(payloadJson!!)
                    val restored = store.manualEditStore.restoreDismissedFacesInTransaction(db, p.dismissedFaces, p.engineId, removedPeople) > 0
                    if (restored) {
                        for (face in p.dismissedFaces) {
                            val shortFaceId = "${face.mediaUri}#${face.faceIndex}"
                            val fullFaceId = "${p.engineId}#${face.mediaUri}#${face.faceIndex}"
                            db.delete(
                                "face_feedback",
                                "feedback_type='DISMISS_FALSE_DETECTION' AND (source_id=? OR source_id=?) AND engine_id=?",
                                arrayOf(shortFaceId, fullFaceId, p.engineId)
                            )
                        }
                    }
                    restored
                }
                CorrectionActionType.UPDATE_PRIVACY -> {
                    val p = CorrectionHistoryCodec.decodePrivacyPayload(payloadJson!!)
                    store.privacyStore.setPersonPrivacyInTransaction(
                        db = db,
                        personId = p.personId,
                        allowRecognition = p.prevAllowRecognition,
                        allowMemories = p.prevAllowMemories,
                        allowSearch = p.prevAllowSearch,
                        recordHistory = false
                    )
                    true
                }
                CorrectionActionType.UPDATE_FACE_BOX -> {
                    val p = CorrectionHistoryCodec.decodeFaceBoxPayload(payloadJson!!)
                    val vals = ContentValues().apply {
                        put("box_left", p.prevLeft)
                        put("box_top", p.prevTop)
                        put("box_right", p.prevRight)
                        put("box_bottom", p.prevBottom)
                    }
                    val ok = db.update(
                        "faces",
                        vals,
                        "media_uri=? AND face_index=? AND engine_id=?",
                        arrayOf(p.mediaUri, p.faceIndex.toString(), p.engineId)
                    ) > 0
                    if (ok) invalidatedFaceBoxUri = p.mediaUri
                    ok
                }
            }

            if (undone) {
                val markReverted = ContentValues().apply {
                    put("status", CorrectionHistoryEntry.STATUS_REVERTED)
                    put("reverted_at", System.currentTimeMillis())
                }
                db.update("correction_history", markReverted, "id=?", arrayOf(correctionId))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }

        if (undone) {
            invalidatedFaceBoxUri?.let { uri ->
                runCatching { com.amresalehin.emregallery.data.FaceThumbnailFetcher.invalidate(uri, store.appContext) }
            }
            store.cache.clearPeopleMemoryCache()
            FaceStoreEvents.notifyAllUpdated()
        }
        return@synchronized undone
    }

    fun clearCorrectionHistory(engineId: String = BuffaloLFaceEngine.ENGINE_ID) = synchronized(store.dbWriteLock) {
        store.writableDatabase.delete("correction_history", "engine_id=?", arrayOf(engineId))
    }

    private fun restoreFacesToPriorAssignments(
        db: SQLiteDatabase,
        priorFaces: List<StoredFace>,
        engineId: String,
        removedPeople: List<RestorablePersonRecord> = emptyList(),
        targetPersonIdToRecompute: String? = null
    ): Boolean {
        if (priorFaces.isEmpty()) return false
        val now = System.currentTimeMillis()
        val affectedClusters = mutableMapOf<String, String>()
        db.beginTransaction()
        try {
            for (person in removedPeople) {
                upsertRestorablePerson(db, person, now)
            }
            for (face in priorFaces) {
                val origPersonId = face.personId
                val origClusterId = face.clusterId
                if (!origPersonId.isNullOrBlank()) {
                    val pVals = ContentValues().apply {
                        put("id", origPersonId)
                        put("name", "")
                        put("cover_media_uri", face.mediaUri)
                        put("engine_id", engineId)
                        put("created_at", now)
                        put("updated_at", now)
                    }
                    db.insertWithOnConflict("people", null, pVals, SQLiteDatabase.CONFLICT_IGNORE)
                }
                if (origClusterId.isNotBlank() && !origPersonId.isNullOrBlank()) {
                    val origPersonName = store.dbHelpers.getPersonName(db, origPersonId)
                    val seedDim = if (face.embedding.isNotEmpty()) face.embedding.size else store.dbHelpers.expectedEmbeddingDim(engineId)
                    val cVals = ContentValues().apply {
                        put("id", origClusterId)
                        put("person_id", origPersonId)
                        put("display_name", origPersonName)
                        put("centroid", FaceVectorMath.floatsToBytes(face.embedding))
                        put("embedding_dim", seedDim)
                        put("engine_id", engineId)
                        put("model_version", face.modelVersion.ifBlank { BuffaloLFaceEngine.MODEL_VERSION })
                        put("face_count", 1)
                        put("created_at", now)
                        put("updated_at", now)
                    }
                    db.insertWithOnConflict("clusters", null, cVals, SQLiteDatabase.CONFLICT_IGNORE)
                    affectedClusters[origClusterId] = face.modelVersion.ifBlank { BuffaloLFaceEngine.MODEL_VERSION }
                }
                val fVals = ContentValues().apply {
                    if (origPersonId != null) put("person_id", origPersonId) else putNull("person_id")
                    if (origClusterId.isNotBlank()) put("cluster_id", origClusterId) else putNull("cluster_id")
                }
                db.update(
                    "faces",
                    fVals,
                    "media_uri=? AND face_index=? AND engine_id=?",
                    arrayOf(face.mediaUri, face.faceIndex.toString(), engineId)
                )
            }
            if (!targetPersonIdToRecompute.isNullOrBlank()) {
                db.rawQuery(
                    "SELECT id, model_version FROM clusters WHERE person_id=? AND engine_id=?",
                    arrayOf(targetPersonIdToRecompute, engineId)
                ).use { c ->
                    while (c.moveToNext()) {
                        val cid = c.getString(0) ?: continue
                        val mv = c.getString(1).orEmpty().ifBlank { BuffaloLFaceEngine.MODEL_VERSION }
                        affectedClusters[cid] = mv
                    }
                }
            }
            affectedClusters.forEach { (clusterId, mv) ->
                store.dbHelpers.recomputeCentroid(db, clusterId, engineId, mv)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return true
    }

    internal fun readRestorablePersonRecord(
        db: SQLiteDatabase,
        personId: String
    ): RestorablePersonRecord? {
        return db.rawQuery(
            """SELECT id, name, cover_face_id, cover_media_uri, cover_face_index, is_hidden,
                      COALESCE(is_pinned, 0), COALESCE(is_me, 0), COALESCE(is_pet, 0),
                      COALESCE(entity_type, 'human'), COALESCE(pet_species, ''),
                      COALESCE(auto_detected_pet, 0), COALESCE(pet_confidence, 0.0),
                      COALESCE(show_less, 0), COALESCE(allow_recognition, 1),
                      COALESCE(allow_memories, 1), COALESCE(allow_search, 1),
                      COALESCE(relationship, ''), COALESCE(aliases, ''), COALESCE(birthday, ''),
                      engine_id, created_at
               FROM people WHERE id=?""".trimIndent(),
            arrayOf(personId)
        ).use { c ->
            if (!c.moveToFirst()) return@use null
            RestorablePersonRecord(
                id = c.getString(0),
                name = c.getString(1).orEmpty(),
                coverFaceId = if (c.isNull(2)) null else c.getString(2),
                coverMediaUri = if (c.isNull(3)) null else c.getString(3),
                isHidden = c.getInt(5) == 1,
                isPinned = c.getInt(6) == 1,
                isMe = c.getInt(7) == 1,
                isPet = c.getInt(8) == 1,
                entityType = c.getString(9).orEmpty().ifBlank { "human" },
                petSpecies = c.getString(10).orEmpty(),
                isAutoDetectedPet = c.getInt(11) == 1,
                petConfidence = c.getFloat(12),
                showLess = c.getInt(13) == 1,
                allowRecognition = c.getInt(14) == 1,
                allowMemories = c.getInt(15) == 1,
                allowSearch = c.getInt(16) == 1,
                relationship = c.getString(17).orEmpty(),
                aliases = c.getString(18).orEmpty(),
                birthday = c.getString(19).orEmpty(),
                engineId = c.getString(20).orEmpty(),
                createdAt = c.getLong(21),
                coverFaceIndex = if (c.isNull(4)) null else c.getInt(4)
            )
        }
    }

    internal fun upsertRestorablePerson(
        db: SQLiteDatabase,
        person: RestorablePersonRecord,
        now: Long
    ) {
        val updateVals = ContentValues().apply {
            put("name", person.name)
            if (person.coverFaceId != null) put("cover_face_id", person.coverFaceId) else putNull("cover_face_id")
            if (person.coverMediaUri != null) put("cover_media_uri", person.coverMediaUri) else putNull("cover_media_uri")
            if (person.coverFaceIndex != null) put("cover_face_index", person.coverFaceIndex) else putNull("cover_face_index")
            put("is_hidden", if (person.isHidden) 1 else 0)
            put("is_pinned", if (person.isPinned) 1 else 0)
            put("is_me", if (person.isMe) 1 else 0)
            put("is_pet", if (person.isPet) 1 else 0)
            put("entity_type", person.entityType)
            put("pet_species", person.petSpecies)
            put("auto_detected_pet", if (person.isAutoDetectedPet) 1 else 0)
            put("pet_confidence", person.petConfidence)
            put("show_less", if (person.showLess) 1 else 0)
            put("allow_recognition", if (person.allowRecognition) 1 else 0)
            put("allow_memories", if (person.allowMemories) 1 else 0)
            put("allow_search", if (person.allowSearch) 1 else 0)
            put("relationship", person.relationship)
            put("aliases", person.aliases)
            put("birthday", person.birthday)
            put("engine_id", person.engineId)
            put("created_at", person.createdAt)
            put("updated_at", now)
        }
        val updated = db.update("people", updateVals, "id=?", arrayOf(person.id))
        if (updated == 0) {
            val insertVals = ContentValues(updateVals).apply {
                put("id", person.id)
            }
            db.insertWithOnConflict("people", null, insertVals, SQLiteDatabase.CONFLICT_IGNORE)
        }
    }

    internal fun encodeRestorablePeopleArray(people: List<RestorablePersonRecord>): JSONArray =
        JSONArray().apply {
            people.forEach { p ->
                put(JSONObject().apply {
                    put("id", p.id)
                    put("name", p.name)
                    put("coverFaceId", p.coverFaceId ?: JSONObject.NULL)
                    put("coverMediaUri", p.coverMediaUri ?: JSONObject.NULL)
                    put("coverFaceIndex", p.coverFaceIndex ?: JSONObject.NULL)
                    put("isHidden", p.isHidden)
                    put("isPinned", p.isPinned)
                    put("isMe", p.isMe)
                    put("isPet", p.isPet)
                    put("entityType", p.entityType)
                    put("petSpecies", p.petSpecies)
                    put("isAutoDetectedPet", p.isAutoDetectedPet)
                    put("petConfidence", p.petConfidence.toDouble())
                    put("showLess", p.showLess)
                    put("allowRecognition", p.allowRecognition)
                    put("allowMemories", p.allowMemories)
                    put("allowSearch", p.allowSearch)
                    put("relationship", p.relationship)
                    put("aliases", p.aliases)
                    put("birthday", p.birthday)
                    put("engineId", p.engineId)
                    put("createdAt", p.createdAt)
                })
            }
        }

    private fun decodeRestorablePersonJson(obj: JSONObject): RestorablePersonRecord =
        RestorablePersonRecord(
            id = obj.getString("id"),
            name = obj.optString("name", ""),
            coverFaceId = obj.optString("coverFaceId").takeIf { it.isNotEmpty() && !obj.isNull("coverFaceId") },
            coverMediaUri = obj.optString("coverMediaUri").takeIf { it.isNotEmpty() && !obj.isNull("coverMediaUri") },
            isHidden = obj.optBoolean("isHidden", false),
            isPinned = obj.optBoolean("isPinned", false),
            isMe = obj.optBoolean("isMe", false),
            isPet = obj.optBoolean("isPet", false),
            entityType = obj.optString("entityType", "human"),
            petSpecies = obj.optString("petSpecies", ""),
            isAutoDetectedPet = obj.optBoolean("isAutoDetectedPet", false),
            petConfidence = obj.optDouble("petConfidence", 0.0).toFloat(),
            showLess = obj.optBoolean("showLess", false),
            allowRecognition = obj.optBoolean("allowRecognition", true),
            allowMemories = obj.optBoolean("allowMemories", true),
            allowSearch = obj.optBoolean("allowSearch", true),
            relationship = obj.optString("relationship", ""),
            aliases = obj.optString("aliases", ""),
            birthday = obj.optString("birthday", ""),
            engineId = obj.optString("engineId", BuffaloLFaceEngine.ENGINE_ID),
            createdAt = obj.optLong("createdAt", System.currentTimeMillis()),
            coverFaceIndex = if (obj.has("coverFaceIndex") && !obj.isNull("coverFaceIndex")) obj.optInt("coverFaceIndex") else null
        )

    private fun decodeRestorablePeopleFromPayload(
        payloadJson: String,
        key: String = "removedPeople"
    ): List<RestorablePersonRecord> {
        val root = runCatching { JSONObject(payloadJson) }.getOrNull() ?: return emptyList()
        val arr = root.optJSONArray(key) ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { add(decodeRestorablePersonJson(it)) }
            }
        }
    }

    private fun enrichMergeSnapshotFromPayload(
        base: MergeUndoSnapshot,
        payloadJson: String
    ): MergeUndoSnapshot {
        val root = runCatching { JSONObject(payloadJson) }.getOrNull() ?: return base
        val peopleFromPayload = decodeRestorablePeopleFromPayload(payloadJson, "removedPeople")
        val tracksArr = root.optJSONArray("migratedVideoTracks")
        val tracks = if (tracksArr != null) {
            buildList {
                for (i in 0 until tracksArr.length()) {
                    val obj = tracksArr.optJSONObject(i) ?: continue
                    val trackId = obj.optString("trackId", "")
                    val prevPerson = obj.optString("previousPersonId", "")
                    if (trackId.isNotEmpty() && prevPerson.isNotEmpty()) {
                        val prevCluster = obj.optString("previousClusterId")
                            .takeIf { it.isNotEmpty() && !obj.isNull("previousClusterId") }
                        add(MigratedVideoTrackRef(trackId, prevPerson, prevCluster))
                    }
                }
            }
        } else {
            emptyList()
        }
        val petsArr = root.optJSONArray("migratedPetDetections")
        val pets = if (petsArr != null) {
            buildList {
                for (i in 0 until petsArr.length()) {
                    val obj = petsArr.optJSONObject(i) ?: continue
                    val detId = obj.optString("detectionId", "")
                    val prevPerson = obj.optString("previousPersonId", "")
                    if (detId.isNotEmpty() && prevPerson.isNotEmpty()) {
                        add(MigratedPetDetectionRef(detId, prevPerson))
                    }
                }
            }
        } else {
            emptyList()
        }
        return base.copy(
            removedPeople = if (peopleFromPayload.isNotEmpty()) peopleFromPayload else base.removedPeople,
            migratedVideoTracks = tracks,
            migratedPetDetections = pets
        )
    }

    internal fun deleteMatchingDismissedBoxes(
        db: SQLiteDatabase,
        mediaUri: String,
        engineId: String,
        face: StoredFace,
        iouThreshold: Float = 0.45f
    ) {
        if (face.boxRight <= face.boxLeft || face.boxBottom <= face.boxTop) return
        val matchingIds = mutableListOf<String>()
        val areaA = (face.boxRight - face.boxLeft).coerceAtLeast(0f) *
            (face.boxBottom - face.boxTop).coerceAtLeast(0f)
        db.rawQuery(
            "SELECT id, box_left, box_top, box_right, box_bottom FROM dismissed_face_boxes WHERE media_uri=? AND engine_id=?",
            arrayOf(mediaUri, engineId)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getString(0) ?: continue
                val l = cursor.getFloat(1)
                val t = cursor.getFloat(2)
                val r = cursor.getFloat(3)
                val b = cursor.getFloat(4)
                val closeMatch = abs(l - face.boxLeft) <= 1e-2f &&
                    abs(t - face.boxTop) <= 1e-2f &&
                    abs(r - face.boxRight) <= 1e-2f &&
                    abs(b - face.boxBottom) <= 1e-2f
                if (closeMatch) {
                    matchingIds += id
                    continue
                }
                val interLeft = maxOf(face.boxLeft, l)
                val interTop = maxOf(face.boxTop, t)
                val interRight = minOf(face.boxRight, r)
                val interBottom = minOf(face.boxBottom, b)
                if (interRight > interLeft && interBottom > interTop) {
                    val interArea = (interRight - interLeft) * (interBottom - interTop)
                    val areaB = (r - l).coerceAtLeast(0f) * (b - t).coerceAtLeast(0f)
                    val unionArea = (areaA + areaB - interArea).coerceAtLeast(1e-5f)
                    if (interArea / unionArea >= iouThreshold) {
                        matchingIds += id
                    }
                }
            }
        }
        for (id in matchingIds) {
            db.delete("dismissed_face_boxes", "id=?", arrayOf(id))
        }
    }

}
