package com.amresalehin.emregallery.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class SmartAlbum(
    val id: String,
    val name: String,
    val query: String,
    val description: String = "",
    val isBuiltIn: Boolean = false,
    val createdAtMs: Long = System.currentTimeMillis()
)

object SmartAlbumEvents {
    private val _version = MutableStateFlow(0L)
    val version: StateFlow<Long> = _version.asStateFlow()

    fun notifyChanged() {
        _version.value = _version.value + 1L
    }
}

/**
 * Persists user-pinned Dynamic Smart Albums (saved structured/natural-language queries)
 * that evaluate live against the current media library via [SearchEngine].
 */
object SmartAlbumStore {
    private const val PREFS_NAME = "eye_smart_albums_prefs"
    private const val KEY_ALBUMS = "smart_albums_json"
    private const val KEY_SEEDED = "smart_albums_seeded_v1"

    private val DEFAULT_SMART_ALBUMS = listOf(
        SmartAlbum(
            id = "smart_receipts_docs",
            name = "Documents & Text",
            query = "has:ocr",
            description = "Photos and scans with detected text",
            isBuiltIn = true
        ),
        SmartAlbum(
            id = "smart_screenshots",
            name = "Screenshots",
            query = "type:screenshot",
            description = "All device screenshots",
            isBuiltIn = true
        ),
        SmartAlbum(
            id = "smart_recent_videos",
            name = "Recent Videos",
            query = "type:video",
            description = "Dynamic live collection of videos",
            isBuiltIn = true
        ),
        SmartAlbum(
            id = "smart_geotagged",
            name = "Mapped Memories",
            query = "has:gps",
            description = "Photos with GPS coordinates",
            isBuiltIn = true
        )
    )

    fun loadAll(context: Context): List<SmartAlbum> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_SEEDED, false)) {
            saveAll(context, DEFAULT_SMART_ALBUMS)
            prefs.edit().putBoolean(KEY_SEEDED, true).apply()
            return DEFAULT_SMART_ALBUMS
        }
        val raw = prefs.getString(KEY_ALBUMS, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optString("id", "").trim()
                    val name = obj.optString("name", "").trim()
                    val query = obj.optString("query", "").trim()
                    if (id.isNotEmpty() && name.isNotEmpty() && query.isNotEmpty()) {
                        add(
                            SmartAlbum(
                                id = id,
                                name = name,
                                query = query,
                                description = obj.optString("description", ""),
                                isBuiltIn = obj.optBoolean("isBuiltIn", false),
                                createdAtMs = obj.optLong("createdAtMs", System.currentTimeMillis())
                            )
                        )
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    fun upsert(context: Context, name: String, query: String, description: String = ""): SmartAlbum {
        val existing = loadAll(context).toMutableList()
        val album = SmartAlbum(
            id = "smart_${UUID.randomUUID().toString().take(8)}",
            name = name.trim(),
            query = query.trim(),
            description = description.trim(),
            isBuiltIn = false
        )
        existing.add(0, album)
        saveAll(context, existing)
        return album
    }

    fun delete(context: Context, albumId: String) {
        val updated = loadAll(context).filterNot { it.id == albumId }
        saveAll(context, updated)
    }

    fun findById(context: Context, albumId: String): SmartAlbum? =
        loadAll(context).firstOrNull { it.id == albumId }

    private fun saveAll(context: Context, albums: List<SmartAlbum>) {
        val arr = JSONArray()
        for (a in albums) {
            arr.put(
                JSONObject().apply {
                    put("id", a.id)
                    put("name", a.name)
                    put("query", a.query)
                    put("description", a.description)
                    put("isBuiltIn", a.isBuiltIn)
                    put("createdAtMs", a.createdAtMs)
                }
            )
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_ALBUMS, arr.toString())
            .apply()
        SmartAlbumEvents.notifyChanged()
    }
}
