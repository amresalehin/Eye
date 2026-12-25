package com.amresalehin.emregallery.people.data

import android.content.ContentValues
import com.amresalehin.emregallery.people.engine.BuffaloLFaceEngine

internal class FacePrivacyStore(private val store: FaceClusterStore) {

    @Synchronized
    fun setPersonPrivacy(
        personId: String,
        allowRecognition: Boolean,
        allowMemories: Boolean,
        allowSearch: Boolean,
        recordHistory: Boolean = true
    ) {
        if (personId.isBlank()) return
        val db = store.writableDatabase
        val prev = getPersonPrivacy(personId)
        var updatedRows = 0
        db.beginTransaction()
        try {
            var engineId = BuffaloLFaceEngine.ENGINE_ID
            var personName = ""
            db.rawQuery("SELECT engine_id, name FROM people WHERE id=?", arrayOf(personId)).use { c ->
                if (c.moveToFirst()) {
                    if (!c.isNull(0)) engineId = c.getString(0)
                    if (!c.isNull(1)) personName = c.getString(1).orEmpty()
                }
            }
            val vals = ContentValues().apply {
                put("allow_recognition", if (allowRecognition) 1 else 0)
                put("allow_memories", if (allowMemories) 1 else 0)
                put("allow_search", if (allowSearch) 1 else 0)
                put("updated_at", System.currentTimeMillis())
            }
            updatedRows = db.update("people", vals, "id=?", arrayOf(personId))
            if (updatedRows > 0) {
                if (!allowRecognition) {
                    db.delete(
                        "review_suggestions",
                        "suggested_person_id=? AND status='pending'",
                        arrayOf(personId)
                    )
                }
                if (recordHistory && (prev.allowRecognition != allowRecognition || prev.allowMemories != allowMemories || prev.allowSearch != allowSearch)) {
                    val label = personName.ifBlank { "person" }
                    store.recordCorrectionHistory(
                        db = db,
                        engineId = engineId,
                        actionType = CorrectionActionType.UPDATE_PRIVACY,
                        summary = "Updated privacy for $label",
                        payloadJson = CorrectionHistoryCodec.encodePrivacyPayload(
                            PrivacyUndoPayload(
                                personId = personId,
                                prevAllowRecognition = prev.allowRecognition,
                                prevAllowMemories = prev.allowMemories,
                                prevAllowSearch = prev.allowSearch,
                                newAllowRecognition = allowRecognition,
                                newAllowMemories = allowMemories,
                                newAllowSearch = allowSearch
                            )
                        )
                    )
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        if (updatedRows > 0) {
            store.cache.clearPeopleMemoryCache()
            FaceStoreEvents.notifyAllUpdated()
        }
    }

    fun getPersonPrivacy(personId: String): PersonPrivacySettings {
        return store.readableDatabase.rawQuery(
            "SELECT COALESCE(allow_recognition, 1), COALESCE(allow_memories, 1), COALESCE(allow_search, 1) FROM people WHERE id=?",
            arrayOf(personId)
        ).use { c ->
            if (c.moveToFirst()) {
                PersonPrivacySettings(
                    allowRecognition = c.getInt(0) == 1,
                    allowMemories = c.getInt(1) == 1,
                    allowSearch = c.getInt(2) == 1
                )
            } else {
                PersonPrivacySettings()
            }
        }
    }

    /**
     * Returns all media URIs that contain at least one person whose Memories privacy toggle is disabled.
     */
    fun getMemoryExcludedMediaUris(engineId: String = BuffaloLFaceEngine.ENGINE_ID): Set<String> {
        val out = LinkedHashSet<String>()
        store.readableDatabase.rawQuery(
            """SELECT DISTINCT f.media_uri
               FROM faces f
               INNER JOIN people p ON f.person_id = p.id
               WHERE f.engine_id=? AND COALESCE(p.allow_memories, 1) = 0""".trimIndent(),
            arrayOf(engineId)
        ).use { c -> while (c.moveToNext()) out += c.getString(0) }
        store.readableDatabase.rawQuery(
            """SELECT DISTINCT pd.media_uri
               FROM pet_detections pd
               INNER JOIN people p ON pd.person_id = p.id
               WHERE pd.engine_id=? AND COALESCE(p.allow_memories, 1) = 0""".trimIndent(),
            arrayOf(engineId)
        ).use { c -> while (c.moveToNext()) out += c.getString(0) }
        return out
    }

}
