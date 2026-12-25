package com.amresalehin.emregallery.core.catalog

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.util.LruCache
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

object MediaNoteEvents {
    private val _dataVersion = MutableStateFlow(0L)
    val dataVersion: StateFlow<Long> = _dataVersion.asStateFlow()

    fun notifyChanged() {
        _dataVersion.update { it + 1L }
    }
}

/**
 * Local-first SQLite WAL store for user-authored notes attached to any photo or video.
 */
class MediaNoteStore private constructor(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION) {

    private val appContext = context.applicationContext
    private val cache = LruCache<String, String>(512)

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.enableWriteAheadLogging()
        runCatching { db.rawQuery("PRAGMA busy_timeout = 10000", null).use { it.moveToFirst() } }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS media_notes (
                media_uri TEXT PRIMARY KEY,
                note TEXT NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_media_notes_updated ON media_notes(updated_at DESC)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        onCreate(db)
    }

    fun getNote(mediaUri: String): String {
        if (mediaUri.isBlank()) return ""
        cache.get(mediaUri)?.let { return it }
        val loaded = runCatching {
            readableDatabase.rawQuery(
                "SELECT note FROM media_notes WHERE media_uri = ? LIMIT 1",
                arrayOf(mediaUri)
            ).use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) ?: "" else ""
            }
        }.getOrDefault("")
        cache.put(mediaUri, loaded)
        return loaded
    }

    fun saveNote(mediaUri: String, rawNote: String): Boolean {
        if (mediaUri.isBlank()) return false
        val trimmed = rawNote.trim()
        val saved = runCatching {
            val db = writableDatabase
            if (trimmed.isEmpty()) {
                db.delete("media_notes", "media_uri = ?", arrayOf(mediaUri))
                cache.put(mediaUri, "")
                true
            } else {
                val values = ContentValues().apply {
                    put("media_uri", mediaUri)
                    put("note", trimmed)
                    put("updated_at", System.currentTimeMillis())
                }
                val rowId = db.insertWithOnConflict("media_notes", null, values, SQLiteDatabase.CONFLICT_REPLACE)
                if (rowId != -1L) {
                    cache.put(mediaUri, trimmed)
                    true
                } else {
                    false
                }
            }
        }.getOrDefault(false)
        if (!saved) return false
        runCatching {
            com.amresalehin.emregallery.pkm.vault.KnowledgeLinkStore
                .getInstance(appContext)
                .syncLinksFromText(mediaUri, trimmed)
        }
        MediaNoteEvents.notifyChanged()
        return true
    }

    fun getAllNotes(): Map<String, String> = runCatching {
        val map = LinkedHashMap<String, String>()
        readableDatabase.rawQuery(
            "SELECT media_uri, note FROM media_notes WHERE length(trim(note)) > 0",
            null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val uri = cursor.getString(0) ?: continue
                val note = cursor.getString(1) ?: continue
                map[uri] = note
                cache.put(uri, note)
            }
        }
        map
    }.getOrDefault(emptyMap())

    fun searchUris(query: String): Set<String> {
        val q = query.trim()
        if (q.isEmpty()) return emptySet()
        val tokens = q.lowercase(java.util.Locale.ROOT)
            .split(Regex("\\s+"))
            .filter { it.isNotBlank() }
        if (tokens.isEmpty()) return emptySet()
        return runCatching {
            val result = LinkedHashSet<String>()
            val where = tokens.joinToString(" AND ") { "lower(note) LIKE ? ESCAPE char(92)" }
            val args = tokens.map { tok ->
                val escaped = tok.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
                "%$escaped%"
            }.toTypedArray()
            readableDatabase.rawQuery(
                "SELECT media_uri FROM media_notes WHERE $where",
                args
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    cursor.getString(0)?.let { result.add(it) }
                }
            }
            result
        }.getOrDefault(emptySet())
    }

    companion object {
        private const val DB_NAME = "emre_media_notes.db"
        private const val DB_VERSION = 1

        @Volatile
        private var instance: MediaNoteStore? = null

        fun getInstance(context: Context): MediaNoteStore {
            return instance ?: synchronized(this) {
                instance ?: MediaNoteStore(context.applicationContext).also { instance = it }
            }
        }

        fun resetInstanceForRestore() {
            synchronized(this) {
                runCatching { instance?.cache?.evictAll() }
                runCatching { instance?.close() }
                instance = null
            }
        }
    }
}
