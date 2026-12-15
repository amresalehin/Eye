package com.amresalehin.emregallery.face

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.graphics.RectF
import android.net.Uri
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.sqrt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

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
        db.update("people", vals, "id=?", arrayOf(personId))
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
        store.cache.clearPeopleMemoryCache()
        FaceStoreEvents.notifyAllUpdated()
    }

    @Synchronized
    fun setPersonAllowRecognition(personId: String, allow: Boolean) {
        val current = getPersonPrivacy(personId)
        setPersonPrivacy(personId, allow, current.allowMemories, current.allowSearch)
    }

    @Synchronized
    fun setPersonAllowMemories(personId: String, allow: Boolean) {
        val current = getPersonPrivacy(personId)
        setPersonPrivacy(personId, current.allowRecognition, allow, current.allowSearch)
    }

    @Synchronized
    fun setPersonAllowSearch(personId: String, allow: Boolean) {
        val current = getPersonPrivacy(personId)
        setPersonPrivacy(personId, current.allowRecognition, current.allowMemories, allow)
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

    fun getRecognitionDisabledPersonIds(engineId: String = BuffaloLFaceEngine.ENGINE_ID): Set<String> {
        val out = LinkedHashSet<String>()
        store.readableDatabase.rawQuery(
            "SELECT id FROM people WHERE engine_id=? AND COALESCE(allow_recognition, 1) = 0",
            arrayOf(engineId)
        ).use { c -> while (c.moveToNext()) out += c.getString(0) }
        return out
    }

    fun getMemoriesDisabledPersonIds(engineId: String = BuffaloLFaceEngine.ENGINE_ID): Set<String> {
        val out = LinkedHashSet<String>()
        store.readableDatabase.rawQuery(
            "SELECT id FROM people WHERE engine_id=? AND COALESCE(allow_memories, 1) = 0",
            arrayOf(engineId)
        ).use { c -> while (c.moveToNext()) out += c.getString(0) }
        return out
    }

    fun getMemoriesDisabledPersonNames(engineId: String = BuffaloLFaceEngine.ENGINE_ID): Set<String> {
        val out = LinkedHashSet<String>()
        store.readableDatabase.rawQuery(
            "SELECT name FROM people WHERE engine_id=? AND COALESCE(allow_memories, 1) = 0 AND TRIM(name) != ''",
            arrayOf(engineId)
        ).use { c -> while (c.moveToNext()) out += c.getString(0).trim() }
        return out
    }

    fun getSearchDisabledPersonIds(engineId: String = BuffaloLFaceEngine.ENGINE_ID): Set<String> {
        val out = LinkedHashSet<String>()
        store.readableDatabase.rawQuery(
            "SELECT id FROM people WHERE engine_id=? AND COALESCE(allow_search, 1) = 0",
            arrayOf(engineId)
        ).use { c -> while (c.moveToNext()) out += c.getString(0) }
        return out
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
