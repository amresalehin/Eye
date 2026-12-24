package com.amresalehin.emregallery.face

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase

internal class FacePrivacyStore(private val store: FaceClusterStore) {

    fun setPersonPrivacy(
        personId: String,
        allowRecognition: Boolean,
        allowMemories: Boolean,
        allowSearch: Boolean,
        recordHistory: Boolean = true
    ) = synchronized(store.dbWriteLock) {
        if (personId.isBlank()) return@synchronized
        val db = store.writableDatabase
        var updatedRows = 0
        db.beginTransaction()
        try {
            updatedRows = setPersonPrivacyInTransaction(
                db = db,
                personId = personId,
                allowRecognition = allowRecognition,
                allowMemories = allowMemories,
                allowSearch = allowSearch,
                recordHistory = recordHistory
            )
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        if (updatedRows > 0) {
            store.cache.clearPeopleMemoryCache()
            FaceStoreEvents.scheduleNotifyPeopleMetadataUpdated()
        }
    }

    internal fun setPersonPrivacyInTransaction(
        db: SQLiteDatabase,
        personId: String,
        allowRecognition: Boolean,
        allowMemories: Boolean,
        allowSearch: Boolean,
        recordHistory: Boolean = true
    ): Int {
        if (personId.isBlank()) return 0
        var engineId = BuffaloLFaceEngine.ENGINE_ID
        var personName = ""
        var prevAllowRecognition = true
        var prevAllowMemories = true
        var prevAllowSearch = true
        db.rawQuery(
            "SELECT engine_id, name, COALESCE(allow_recognition, 1), COALESCE(allow_memories, 1), COALESCE(allow_search, 1) FROM people WHERE id=?",
            arrayOf(personId)
        ).use { c ->
            if (c.moveToFirst()) {
                if (!c.isNull(0)) engineId = c.getString(0)
                if (!c.isNull(1)) personName = c.getString(1).orEmpty()
                prevAllowRecognition = c.getInt(2) == 1
                prevAllowMemories = c.getInt(3) == 1
                prevAllowSearch = c.getInt(4) == 1
            }
        }
        val vals = ContentValues().apply {
            put("allow_recognition", if (allowRecognition) 1 else 0)
            put("allow_memories", if (allowMemories) 1 else 0)
            put("allow_search", if (allowSearch) 1 else 0)
            put("updated_at", System.currentTimeMillis())
        }
        val updatedRows = db.update("people", vals, "id=?", arrayOf(personId))
        if (updatedRows > 0) {
            if (!allowRecognition) {
                db.delete(
                    "review_suggestions",
                    "suggested_person_id=? AND status='pending'",
                    arrayOf(personId)
                )
            }
            if (recordHistory && (prevAllowRecognition != allowRecognition || prevAllowMemories != allowMemories || prevAllowSearch != allowSearch)) {
                val label = personName.ifBlank { "person" }
                store.recordCorrectionHistory(
                    db = db,
                    engineId = engineId,
                    actionType = CorrectionActionType.UPDATE_PRIVACY,
                    summary = "Updated privacy for $label",
                    payloadJson = CorrectionHistoryCodec.encodePrivacyPayload(
                        PrivacyUndoPayload(
                            personId = personId,
                            prevAllowRecognition = prevAllowRecognition,
                            prevAllowMemories = prevAllowMemories,
                            prevAllowSearch = prevAllowSearch,
                            newAllowRecognition = allowRecognition,
                            newAllowMemories = allowMemories,
                            newAllowSearch = allowSearch
                        )
                    )
                )
            }
        }
        return updatedRows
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
