package com.amresalehin.emregallery.ocr

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.util.Locale

/**
 * Persistent full-text index for already-recognized OCR text.
 *
 * OCR itself is never run as part of search. Recognized text is indexed when saved,
 * and legacy text cache files are imported in the background once per media URI.
 */
internal class OcrSearchIndex(context: Context) : SQLiteOpenHelper(
    context.applicationContext,
    DATABASE_NAME,
    null,
    DATABASE_VERSION
) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE ocr_search_documents (
                uri TEXT PRIMARY KEY NOT NULL,
                text TEXT NOT NULL DEFAULT ''
            )
            """.trimIndent()
        )
        createFullTextTable(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 1) createFullTextTable(db)
    }

    private fun createFullTextTable(db: SQLiteDatabase) {
        runCatching {
            db.execSQL(
                """
                CREATE VIRTUAL TABLE IF NOT EXISTS ocr_search_fts USING fts4(
                    uri,
                    text,
                    notindexed=uri,
                    tokenize=unicode61 "remove_diacritics=2",
                    prefix='1,2,3,4,5'
                )
                """.trimIndent()
            )
        }
    }

    private fun hasFullTextTable(db: SQLiteDatabase): Boolean =
        db.rawQuery(
            "SELECT 1 FROM sqlite_master WHERE type='table' AND name='ocr_search_fts' LIMIT 1",
            null
        ).use { it.moveToFirst() }

    @Synchronized
    fun save(uri: String, text: String) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val oldRowId = findRowId(db, uri)
            if (oldRowId != null && hasFullTextTable(db)) {
                db.delete("ocr_search_fts", "rowid = ?", arrayOf(oldRowId.toString()))
            }

            val document = ContentValues().apply {
                put("uri", uri)
                put("text", text)
            }
            db.insertWithOnConflict(
                "ocr_search_documents",
                null,
                document,
                SQLiteDatabase.CONFLICT_REPLACE
            )

            val rowId = findRowId(db, uri)
            if (rowId != null && text.isNotBlank() && hasFullTextTable(db)) {
                val indexed = ContentValues().apply {
                    put("rowid", rowId)
                    put("uri", uri)
                    put("text", text)
                }
                db.insert("ocr_search_fts", null, indexed)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /**
     * Imports pre-existing OCR cache files without doing OCR. Empty records are also marked
     * as checked, so future launches do not repeatedly stat the same uncached media paths.
     */
    @Synchronized
    fun importLegacyCache(documents: List<Pair<String, String>>): Int {
        if (documents.isEmpty()) return 0
        val db = writableDatabase
        val existing = indexedUris(db)
        val pending = documents.filterNot { it.first in existing }
        if (pending.isEmpty()) return 0

        db.beginTransaction()
        try {
            pending.forEach { (uri, text) ->
                val values = ContentValues().apply {
                    put("uri", uri)
                    put("text", text)
                }
                db.insertWithOnConflict(
                    "ocr_search_documents",
                    null,
                    values,
                    SQLiteDatabase.CONFLICT_IGNORE
                )
                if (text.isNotBlank() && hasFullTextTable(db)) {
                    val rowId = findRowId(db, uri)
                    if (rowId != null) {
                        val indexed = ContentValues().apply {
                            put("rowid", rowId)
                            put("uri", uri)
                            put("text", text)
                        }
                        db.insert("ocr_search_fts", null, indexed)
                    }
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return pending.size
    }

    @Synchronized
    fun searchUris(query: String, limit: Int? = null): Set<String> {
        val matchQuery = buildMatchQuery(query) ?: return emptySet()
        val db = readableDatabase
        if (!hasFullTextTable(db)) return emptySet()

        val sql = buildString {
            append("SELECT uri FROM ocr_search_fts WHERE ocr_search_fts MATCH ? ORDER BY rowid DESC")
            if (limit != null && limit > 0) append(" LIMIT ").append(limit)
        }
        val results = LinkedHashSet<String>()
        runCatching {
            db.rawQuery(sql, arrayOf(matchQuery)).use { cursor ->
                while (cursor.moveToNext()) results.add(cursor.getString(0))
            }
        }
        return results
    }

    @Synchronized
    fun indexedUris(): Set<String> = indexedUris(readableDatabase)

    private fun indexedUris(db: SQLiteDatabase): Set<String> {
        val results = HashSet<String>()
        db.rawQuery("SELECT uri FROM ocr_search_documents", null).use { cursor ->
            while (cursor.moveToNext()) results.add(cursor.getString(0))
        }
        return results
    }

    private fun findRowId(db: SQLiteDatabase, uri: String): Long? =
        db.rawQuery(
            "SELECT rowid FROM ocr_search_documents WHERE uri = ?",
            arrayOf(uri)
        ).use { cursor ->
            if (cursor.moveToFirst()) cursor.getLong(0) else null
        }

    private fun buildMatchQuery(query: String): String? {
        val tokens = Regex("[\\\\p{L}\\\\p{N}]+")
            .findAll(query.lowercase(Locale.ROOT))
            .map { it.value }
            .toList()
        if (tokens.isEmpty()) return null
        return tokens.joinToString(" AND ") { "\"$it\"*" }
    }

    companion object {
        private const val DATABASE_NAME = "ocr_search.db"
        private const val DATABASE_VERSION = 1
    }
}
