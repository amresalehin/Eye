package com.amresalehin.emregallery.files

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

data class IndexedDocument(
    val path: String,
    val name: String,
    val extension: String,
    val sizeBytes: Long,
    val lastModifiedMs: Long,
    val pageCount: Int,
    val extractedText: String,
    val indexedAtMs: Long = System.currentTimeMillis()
)

data class DocumentSearchHit(
    val path: String,
    val name: String,
    val extension: String,
    val snippet: String,
    val score: Float
)

object DocumentIndexEvents {
    private val _version = MutableStateFlow(0L)
    val version: StateFlow<Long> = _version.asStateFlow()

    fun notifyChanged() {
        _version.value = _version.value + 1L
    }
}

/**
 * SQLite + FTS5 full-text index for local documents (PDF, DOCX, EPUB, TXT, MD, JSON, code)
 * discovered via FilesScreen / Gander so they are unified with gallery search & RAG chat.
 */
class DocumentIndexStore private constructor(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION) {

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.enableWriteAheadLogging()
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS indexed_documents (
                path TEXT PRIMARY KEY NOT NULL,
                name TEXT NOT NULL,
                extension TEXT NOT NULL,
                size_bytes INTEGER NOT NULL,
                last_modified_ms INTEGER NOT NULL,
                page_count INTEGER NOT NULL,
                extracted_text TEXT NOT NULL,
                indexed_at_ms INTEGER NOT NULL
            )
            """.trimIndent()
        )
        runCatching {
            db.execSQL(
                """
                CREATE VIRTUAL TABLE IF NOT EXISTS indexed_documents_fts USING fts5(
                    path UNINDEXED,
                    name,
                    extracted_text,
                    tokenize = 'unicode61'
                )
                """.trimIndent()
            )
        }
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        onCreate(db)
    }

    fun upsert(doc: IndexedDocument) = synchronized(DB_LOCK) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val cv = ContentValues().apply {
                put("path", doc.path)
                put("name", doc.name)
                put("extension", doc.extension)
                put("size_bytes", doc.sizeBytes)
                put("last_modified_ms", doc.lastModifiedMs)
                put("page_count", doc.pageCount)
                put("extracted_text", doc.extractedText)
                put("indexed_at_ms", doc.indexedAtMs)
            }
            db.insertWithOnConflict("indexed_documents", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            runCatching {
                db.delete("indexed_documents_fts", "path = ?", arrayOf(doc.path))
                val fts = ContentValues().apply {
                    put("path", doc.path)
                    put("name", doc.name)
                    put("extracted_text", doc.extractedText)
                }
                db.insert("indexed_documents_fts", null, fts)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        DocumentIndexEvents.notifyChanged()
    }

    fun isUpToDate(path: String, lastModifiedMs: Long, sizeBytes: Long): Boolean = synchronized(DB_LOCK) {
        readableDatabase.query(
            "indexed_documents",
            arrayOf("last_modified_ms", "size_bytes"),
            "path = ?",
            arrayOf(path),
            null,
            null,
            null,
            "1"
        ).use { c ->
            if (!c.moveToFirst()) return@synchronized false
            c.getLong(0) == lastModifiedMs && c.getLong(1) == sizeBytes
        }
    }

    fun search(query: String, limit: Int = 50): List<DocumentSearchHit> = synchronized(DB_LOCK) {
        val clean = query.trim()
        if (clean.isEmpty()) return@synchronized emptyList()
        val hits = mutableListOf<DocumentSearchHit>()
        val matchedPaths = LinkedHashSet<String>()
        val ftsQuery = buildFtsQuery(clean)

        if (ftsQuery != null) {
            runCatching {
                readableDatabase.rawQuery(
                    "SELECT path FROM indexed_documents_fts WHERE indexed_documents_fts MATCH ? LIMIT ?",
                    arrayOf(ftsQuery, limit.toString())
                ).use { c ->
                    while (c.moveToNext()) matchedPaths.add(c.getString(0))
                }
            }
        }
        if (matchedPaths.isEmpty()) {
            val like = "%${clean.replace("%", "\\%").replace("_", "\\_")}%"
            readableDatabase.rawQuery(
                "SELECT path FROM indexed_documents WHERE name LIKE ? ESCAPE '\\' OR extracted_text LIKE ? ESCAPE '\\' LIMIT ?",
                arrayOf(like, like, limit.toString())
            ).use { c ->
                while (c.moveToNext()) matchedPaths.add(c.getString(0))
            }
        }

        val terms = clean.lowercase(Locale.ROOT).split(Regex("\\s+")).filter { it.isNotBlank() }
        for (path in matchedPaths) {
            val doc = getByPath(path) ?: continue
            val lower = doc.extractedText.lowercase(Locale.ROOT)
            val hitIdx = terms.mapNotNull { t -> lower.indexOf(t).takeIf { it >= 0 } }.minOrNull() ?: 0
            val start = (hitIdx - 50).coerceAtLeast(0)
            val end = (start + 220).coerceAtMost(doc.extractedText.length)
            val snippet = doc.extractedText.substring(start, end).replace(Regex("\\s+"), " ").trim()
            val matchCount = terms.count { lower.contains(it) || doc.name.lowercase(Locale.ROOT).contains(it) }
            val score = if (terms.isEmpty()) 0.5f else (matchCount.toFloat() / terms.size.toFloat())
            hits.add(
                DocumentSearchHit(
                    path = doc.path,
                    name = doc.name,
                    extension = doc.extension,
                    snippet = snippet.ifBlank { doc.name },
                    score = score
                )
            )
        }
        hits.sortedByDescending { it.score }
    }

    fun getByPath(path: String): IndexedDocument? = synchronized(DB_LOCK) {
        readableDatabase.query(
            "indexed_documents",
            arrayOf("path", "name", "extension", "size_bytes", "last_modified_ms", "page_count", "extracted_text", "indexed_at_ms"),
            "path = ?",
            arrayOf(path),
            null,
            null,
            null,
            "1"
        ).use { c ->
            if (!c.moveToFirst()) return@synchronized null
            IndexedDocument(
                path = c.getString(0),
                name = c.getString(1),
                extension = c.getString(2),
                sizeBytes = c.getLong(3),
                lastModifiedMs = c.getLong(4),
                pageCount = c.getInt(5),
                extractedText = c.getString(6),
                indexedAtMs = c.getLong(7)
            )
        }
    }

    fun indexedCount(): Int = synchronized(DB_LOCK) {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM indexed_documents", null).use { c ->
            if (c.moveToFirst()) c.getInt(0) else 0
        }
    }

    fun clearAll() = synchronized(DB_LOCK) {
        writableDatabase.delete("indexed_documents", null, null)
        runCatching { writableDatabase.delete("indexed_documents_fts", null, null) }
        DocumentIndexEvents.notifyChanged()
    }

    private fun buildFtsQuery(raw: String): String? {
        val tokens = raw.split(Regex("[^\\p{L}\\p{N}]+"))
            .map { it.trim() }
            .filter { it.length >= 2 }
        if (tokens.isEmpty()) return null
        return tokens.joinToString(" AND ") { "\"$it\"*" }
    }

    companion object {
        private const val DB_NAME = "eye_documents_index.db"
        private const val DB_VERSION = 1
        private val DB_LOCK = Any()

        @Volatile
        private var instance: DocumentIndexStore? = null

        fun getInstance(context: Context): DocumentIndexStore {
            return instance ?: synchronized(DB_LOCK) {
                instance ?: DocumentIndexStore(context.applicationContext).also { instance = it }
            }
        }
    }
}
