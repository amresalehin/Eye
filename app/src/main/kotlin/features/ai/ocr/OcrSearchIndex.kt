package com.amresalehin.emre.ai.ocr

import android.content.ContentValues
import android.content.Context
import com.amresalehin.emre.search.FuzzySearchMatcher
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.util.Locale
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

/**
 * Persistent full-text index for already-recognized OCR text.
 *
 * Uses SQLite FTS5 (with BM25 relevance ranking) when supported by the device's
 * SQLite build, falling back cleanly to FTS4 and then LIKE queries.
 * OCR itself is never run as part of search. Recognized text is indexed when saved,
 * and legacy text cache files are imported in the background once per media URI.
 */
internal class OcrSearchIndex(context: Context) : SQLiteOpenHelper(
    context.applicationContext,
    DATABASE_NAME,
    null,
    DATABASE_VERSION
) {

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        runCatching { db.enableWriteAheadLogging() }
        runCatching { db.rawQuery("PRAGMA busy_timeout = 5000", null).use { it.moveToFirst() } }
        runCatching { db.execSQL("PRAGMA synchronous = NORMAL") }
        runCatching { db.execSQL("PRAGMA temp_store = MEMORY") }
        runCatching { db.execSQL("PRAGMA cache_size = -8000") }
    }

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
        if (oldVersion < 4) {
            db.execSQL("DROP TABLE IF EXISTS ocr_search_fts")
            createFullTextTable(db)
            rebuildFullTextTable(db)
        }
    }

    private fun createFullTextTable(db: SQLiteDatabase) {
        val fts5Created = runCatching {
            db.execSQL(
                """
                CREATE VIRTUAL TABLE IF NOT EXISTS ocr_search_fts USING fts5(
                    uri UNINDEXED,
                    text,
                    tokenize='unicode61 remove_diacritics 2',
                    prefix='1 2 3 4 5'
                )
                """.trimIndent()
            )
            true
        }.getOrDefault(false)

        if (!fts5Created) {
            val fts4WithDiacritics = runCatching {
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
                true
            }.getOrDefault(false)
            if (!fts4WithDiacritics) {
                runCatching {
                    db.execSQL(
                        """
                        CREATE VIRTUAL TABLE IF NOT EXISTS ocr_search_fts USING fts4(
                            uri,
                            text,
                            notindexed=uri,
                            tokenize=unicode61,
                            prefix='1,2,3,4,5'
                        )
                        """.trimIndent()
                    )
                }
            }
        }
    }

    private fun hasFullTextTable(db: SQLiteDatabase): Boolean =
        db.rawQuery(
            "SELECT 1 FROM sqlite_master WHERE type='table' AND name='ocr_search_fts' LIMIT 1",
            null
        ).use { it.moveToFirst() }

    private fun isFts5Table(db: SQLiteDatabase): Boolean =
        db.rawQuery(
            "SELECT sql FROM sqlite_master WHERE type='table' AND name='ocr_search_fts' LIMIT 1",
            null
        ).use { cursor ->
            if (!cursor.moveToFirst() || cursor.isNull(0)) return@use false
            cursor.getString(0).contains("fts5", ignoreCase = true)
        }

    private fun hasFullTextDocuments(db: SQLiteDatabase): Boolean =
        hasFullTextTable(db) && db.rawQuery(
            "SELECT 1 FROM ocr_search_fts LIMIT 1",
            null
        ).use { it.moveToFirst() }

    fun save(uri: String, text: String) = rwLock.write {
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
                insertFullTextDocument(db, rowId, uri, text)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /**
     * Upserts multiple `(uri, text)` documents into `ocr_search_documents` and `ocr_search_fts`
     * inside a single SQLite transaction.
     */
    fun saveBatch(entries: List<Pair<String, String>>) = rwLock.write {
        if (entries.isEmpty()) return@write
        val db = writableDatabase
        db.beginTransaction()
        try {
            val ftsAvailable = hasFullTextTable(db)
            val docValues = ContentValues(2)
            for ((uri, text) in entries) {
                val oldRowId = findRowId(db, uri)
                if (oldRowId != null && ftsAvailable) {
                    db.delete("ocr_search_fts", "rowid = ?", arrayOf(oldRowId.toString()))
                }
                docValues.clear()
                docValues.put("uri", uri)
                docValues.put("text", text)
                db.insertWithOnConflict(
                    "ocr_search_documents",
                    null,
                    docValues,
                    SQLiteDatabase.CONFLICT_REPLACE
                )
                if (text.isNotBlank() && ftsAvailable) {
                    val rowId = findRowId(db, uri)
                    if (rowId != null) {
                        insertFullTextDocument(db, rowId, uri, text)
                    }
                }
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
    fun importLegacyCache(documents: List<Pair<String, String>>): Int = rwLock.write {
        if (documents.isEmpty()) return@write 0
        val db = writableDatabase
        db.beginTransaction()
        var imported = 0
        try {
            documents.forEach { (uri, text) ->
                val values = ContentValues().apply {
                    put("uri", uri)
                    put("text", text)
                }
                val rowId = db.insertWithOnConflict(
                    "ocr_search_documents",
                    null,
                    values,
                    SQLiteDatabase.CONFLICT_IGNORE
                )
                if (rowId != -1L) {
                    imported++
                    if (text.isNotBlank() && hasFullTextTable(db)) {
                        insertFullTextDocument(db, rowId, uri, text)
                    }
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        imported
    }

    fun searchUris(query: String, limit: Int? = null, allowFuzzy: Boolean = true): Set<String> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return emptySet()

        val shouldRunFuzzy: Boolean = rwLock.read {
            val db = readableDatabase
            if (hasFullTextDocuments(db)) {
                val useFts5 = isFts5Table(db)
                val matchQuery = buildMatchQuery(trimmed, isFts5 = useFts5)
                if (matchQuery != null) {
                    val sql = buildString {
                        append("SELECT uri FROM ocr_search_fts WHERE ocr_search_fts MATCH ? ")
                        if (useFts5) {
                            append("ORDER BY bm25(ocr_search_fts) ASC, rowid DESC")
                        } else {
                            append("ORDER BY rowid DESC")
                        }
                        if (limit != null && limit > 0) append(" LIMIT ").append(limit)
                    }
                    val results = LinkedHashSet<String>()
                    val ftsSucceeded = runCatching {
                        db.rawQuery(sql, arrayOf(matchQuery)).use { cursor ->
                            while (cursor.moveToNext()) results.add(cursor.getString(0))
                        }
                    }.onFailure { err ->
                        runCatching { android.util.Log.w("OcrSearchIndex", "FTS query failed: ${err.message}", err) }
                    }.isSuccess
                    if (ftsSucceeded && results.isNotEmpty()) return results
                }
            }

            // Compatibility fallback for SQLite builds without FTS and punctuation-only input.
            val likeResults = searchUrisLike(db, trimmed, limit)
            if (likeResults.isNotEmpty() || !allowFuzzy || trimmed.length < 4) return likeResults
            true
        }

        if (!shouldRunFuzzy) return emptySet()

        // Stream across the entire OCR corpus in bounded cursor batches (no 500-doc ceiling)
        // so older receipts/documents remain fuzzy-searchable without spiking RAM.
        val scored = ArrayList<Pair<String, Int>>()
        var lastRowId = 0L
        while (true) {
            val batch = rwLock.read {
                val rows = ArrayList<Triple<Long, String, String>>(FUZZY_CURSOR_BATCH_SIZE)
                readableDatabase.rawQuery(
                    "SELECT rowid, uri, text FROM ocr_search_documents WHERE rowid > ? AND text != '' ORDER BY rowid ASC LIMIT $FUZZY_CURSOR_BATCH_SIZE",
                    arrayOf(lastRowId.toString())
                ).use { cursor ->
                    while (cursor.moveToNext()) {
                        rows.add(Triple(cursor.getLong(0), cursor.getString(1), cursor.getString(2)))
                    }
                }
                rows
            }
            if (batch.isEmpty()) break
            lastRowId = batch.last().first
            for ((_, uri, text) in batch) {
                val matchScore = FuzzySearchMatcher.score(text, trimmed)
                if (matchScore > 0) {
                    scored.add(uri to matchScore)
                }
            }
            if (batch.size < FUZZY_CURSOR_BATCH_SIZE) break
        }
        if (scored.isEmpty()) return emptySet()
        scored.sortByDescending { it.second }
        val maxResults = if (limit != null && limit > 0) limit else scored.size
        val results = LinkedHashSet<String>(minOf(maxResults, scored.size))
        for (i in 0 until minOf(maxResults, scored.size)) {
            results.add(scored[i].first)
        }
        return results
    }

    private fun scoreFuzzyCandidates(
        candidates: List<Pair<String, String>>,
        query: String,
        limit: Int?
    ): Set<String> {
        val scored = ArrayList<Pair<String, Int>>()
        for ((uri, text) in candidates) {
            val matchScore = FuzzySearchMatcher.score(text, query)
            if (matchScore > 0) {
                scored.add(uri to matchScore)
            }
        }
        if (scored.isEmpty()) return emptySet()
        scored.sortByDescending { it.second }
        val maxResults = if (limit != null && limit > 0) limit else scored.size
        val results = LinkedHashSet<String>(minOf(maxResults, scored.size))
        for (i in 0 until minOf(maxResults, scored.size)) {
            results.add(scored[i].first)
        }
        return results
    }

    private fun searchUrisLike(db: SQLiteDatabase, query: String, limit: Int?): Set<String> {
        val terms = TOKEN_REGEX
            .findAll(query.lowercase(Locale.ROOT))
            .map { it.value }
            .toList()
            .ifEmpty { listOf(query.trim()) }
            .filter { it.isNotBlank() }
        if (terms.isEmpty()) return emptySet()
        val selection = terms.joinToString(" AND ") { "text LIKE ? ESCAPE char(92)" }
        val args = terms.map { "%" + escapeLikePattern(it) + "%" }.toTypedArray()
        val sql = buildString {
            append("SELECT uri FROM ocr_search_documents WHERE $selection ORDER BY rowid DESC")
            if (limit != null && limit > 0) append(" LIMIT ").append(limit)
        }
        val results = LinkedHashSet<String>()
        db.rawQuery(sql, args).use { cursor ->
            while (cursor.moveToNext()) results.add(cursor.getString(0))
        }
        return results
    }

    private fun escapeLikePattern(value: String): String =
        value.replace("\\", "\\\\")
            .replace("%", "\\%")
            .replace("_", "\\_")

    private fun insertFullTextDocument(db: SQLiteDatabase, rowId: Long, uri: String, text: String) {
        val indexed = ContentValues().apply {
            put("rowid", rowId)
            put("uri", uri)
            put("text", text)
        }
        db.insert("ocr_search_fts", null, indexed)
    }

    /**
     * Returns matched URI -> highlighted snippet pairs when FTS5 is available.
     * Falls back to a concise plain-text excerpt on FTS4/non-FTS builds.
     */
    fun searchSnippets(query: String, limit: Int? = null): Map<String, String> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return emptyMap()
        return rwLock.read {
            val db = readableDatabase
            if (!hasFullTextDocuments(db)) return@read emptyMap()
            val useFts5 = isFts5Table(db)
            val matchQuery = buildMatchQuery(trimmed, isFts5 = useFts5) ?: return@read emptyMap()
            val out = LinkedHashMap<String, String>()
            val limitClause = if (limit != null && limit > 0) " LIMIT $limit" else ""
            if (useFts5) {
                runCatching {
                    db.rawQuery(
                        "SELECT uri, snippet(ocr_search_fts, 1, '[', ']', '…', 12) " +
                            "FROM ocr_search_fts WHERE ocr_search_fts MATCH ? " +
                            "ORDER BY bm25(ocr_search_fts) ASC, rowid DESC$limitClause",
                        arrayOf(matchQuery)
                    ).use { cursor ->
                        while (cursor.moveToNext()) {
                            out[cursor.getString(0)] = cursor.getString(1).orEmpty()
                        }
                    }
                }.onFailure { err ->
                    runCatching { android.util.Log.w("OcrSearchIndex", "FTS5 snippet query failed: ${err.message}", err) }
                }
            } else {
                runCatching {
                    db.rawQuery(
                        "SELECT uri, text FROM ocr_search_fts " +
                            "WHERE ocr_search_fts MATCH ? ORDER BY rowid DESC$limitClause",
                        arrayOf(matchQuery)
                    ).use { cursor ->
                        while (cursor.moveToNext()) {
                            out[cursor.getString(0)] = extractExcerptAroundMatch(cursor.getString(1).orEmpty(), trimmed)
                        }
                    }
                }.onFailure { err ->
                    runCatching { android.util.Log.w("OcrSearchIndex", "FTS4 snippet query failed: ${err.message}", err) }
                }
            }
            out
        }
    }

    /**
     * Fetches match-centered OCR excerpts for a specific set of URIs (works for FTS5, FTS4, LIKE, and fuzzy hits).
     */
    fun searchSnippetsForUris(query: String, uris: Collection<String>): Map<String, String> {
        val trimmed = query.trim()
        if (trimmed.isEmpty() || uris.isEmpty()) return emptyMap()
        val distinct = uris.distinct()
        return rwLock.read {
            val db = readableDatabase
            val out = LinkedHashMap<String, String>(distinct.size)
            distinct.chunked(400).forEach { chunk ->
                val placeholders = chunk.joinToString(",") { "?" }
                db.rawQuery(
                    "SELECT uri, text FROM ocr_search_documents WHERE uri IN ($placeholders) AND text != ''",
                    chunk.toTypedArray()
                ).use { cursor ->
                    while (cursor.moveToNext()) {
                        val uri = cursor.getString(0)
                        val text = cursor.getString(1).orEmpty()
                        if (text.isNotBlank()) {
                            out[uri] = extractExcerptAroundMatch(text, trimmed)
                        }
                    }
                }
            }
            out
        }
    }

    private fun extractExcerptAroundMatch(text: String, query: String, radius: Int = 56): String {
        val cleaned = text.replace(Regex("\\s+"), " ").trim()
        if (cleaned.length <= radius * 2 + 12) return cleaned
        val lower = cleaned.lowercase(Locale.ROOT)
        val qLower = query.lowercase(Locale.ROOT)
        var idx = lower.indexOf(qLower)
        var matchLen = qLower.length
        if (idx < 0) {
            val firstToken = TOKEN_REGEX.findAll(qLower).map { it.value }.firstOrNull()
            if (!firstToken.isNullOrEmpty()) {
                idx = lower.indexOf(firstToken)
                matchLen = firstToken.length
            }
        }
        if (idx < 0) return cleaned.take(radius * 2) + "…"
        val start = (idx - radius).coerceAtLeast(0)
        val end = (idx + matchLen + radius).coerceAtMost(cleaned.length)
        return buildString {
            if (start > 0) append('…')
            append(cleaned.substring(start, end).trim())
            if (end < cleaned.length) append('…')
        }
    }

    private fun rebuildFullTextTable(db: SQLiteDatabase) {
        if (!hasFullTextTable(db)) return
        db.delete("ocr_search_fts", null, null)
        db.rawQuery("SELECT rowid, uri, text FROM ocr_search_documents", null).use { cursor ->
            while (cursor.moveToNext()) {
                val text = cursor.getString(2).orEmpty()
                if (text.isNotBlank()) {
                    insertFullTextDocument(db, cursor.getLong(0), cursor.getString(1), text)
                }
            }
        }
    }

    fun deleteBatch(uris: Collection<String>) = rwLock.write {
        val distinct = uris.asSequence().map { it.trim() }.filter { it.isNotEmpty() }.distinct().toList()
        if (distinct.isEmpty()) return@write
        val db = writableDatabase
        db.beginTransaction()
        try {
            val hasFts = hasFullTextTable(db)
            for (uri in distinct) {
                val rowId = findRowId(db, uri)
                if (rowId != null && hasFts) {
                    db.delete("ocr_search_fts", "rowid = ?", arrayOf(rowId.toString()))
                }
                db.delete("ocr_search_documents", "uri = ?", arrayOf(uri))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun clear() = rwLock.write {
        val db = writableDatabase
        db.beginTransaction()
        try {
            if (hasFullTextTable(db)) db.delete("ocr_search_fts", null, null)
            db.delete("ocr_search_documents", null, null)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun readNonEmptyUris(): List<String> = rwLock.read {
        val out = ArrayList<String>()
        readableDatabase.rawQuery(
            "SELECT uri FROM ocr_search_documents WHERE LENGTH(TRIM(text)) > 0 ORDER BY uri ASC",
            null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                cursor.getString(0)?.takeIf { it.isNotBlank() }?.let { out.add(it) }
            }
        }
        out
    }

    fun readTextForUri(uri: String): String = rwLock.read {
        readableDatabase.rawQuery(
            "SELECT text FROM ocr_search_documents WHERE uri = ? LIMIT 1",
            arrayOf(uri)
        ).use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0)?.trim().orEmpty() else ""
        }
    }

    fun indexedUris(): Set<String> = rwLock.read { indexedUris(readableDatabase) }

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

    private fun buildMatchQuery(query: String, isFts5: Boolean = true): String? {
        val tokens = TOKEN_REGEX
            .findAll(query.lowercase(Locale.ROOT))
            .map { it.value }
            .toList()
        if (tokens.isEmpty()) return null
        if (isFts5) {
            // FTS5 supports quoted prefix queries so reserved keywords (AND/OR/NOT/NEAR) stay literal.
            return tokens.joinToString(" AND ") { "\"${it.replace("\"", "\"\"")}\"*" }
        }
        // FTS4 forbids `"token"*`; emit unquoted prefix terms and skip bare reserved keywords.
        val fts4Tokens = tokens.filterNot { it in FTS4_RESERVED_KEYWORDS }
        if (fts4Tokens.isEmpty()) return null
        return fts4Tokens.joinToString(" ") { "$it*" }
    }

    companion object {
        private const val DATABASE_NAME = "ocr_search.db"
        private const val FUZZY_CURSOR_BATCH_SIZE = 1000
        private val FTS4_RESERVED_KEYWORDS = setOf("and", "or", "not", "near")
        // Include Unicode combining marks (\p{M}) so Indic/Bengali/Devanagari/Arabic/Thai vowel signs stay attached.
        private val TOKEN_REGEX = Regex("[\\p{L}\\p{M}\\p{N}]+")
        private const val DATABASE_VERSION = 4
        private val rwLock = ReentrantReadWriteLock()

        @Volatile
        private var instance: OcrSearchIndex? = null

        fun get(context: Context): OcrSearchIndex =
            instance ?: rwLock.write {
                instance ?: OcrSearchIndex(context.applicationContext).also { instance = it }
            }

        fun resetInstanceForRestore() {
            rwLock.write {
                instance?.let { runCatching { it.close() } }
                instance = null
            }
        }
    }
}
