package com.amresalehin.emregallery.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.util.Locale

/**
 * Unified SQLite FTS5 search index combining local OCR text, VLM descriptions,
 * structured/zero-shot tags, scene categories, and extracted document Markdown
 * into a single virtual table with BM25 relevance ranking.
 *
 * Enables cross-source queries (for example, matching one word from PP-OCRv5 text
 * and another word from Qwen3-VL / Gemini description or tags in a single FTS5 query).
 */
class UnifiedMediaSearchIndex(
    context: Context,
    databaseName: String = DB_NAME
) : SQLiteOpenHelper(
    context.applicationContext,
    databaseName,
    null,
    DB_VERSION
) {

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.enableWriteAheadLogging()
        runCatching {
            db.rawQuery("PRAGMA busy_timeout = 5000", null).use { it.moveToFirst() }
            db.execSQL("PRAGMA synchronous = NORMAL")
            db.execSQL("PRAGMA temp_store = MEMORY")
        }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_DOCS (
                media_uri TEXT PRIMARY KEY NOT NULL,
                ocr_text TEXT NOT NULL DEFAULT '',
                vlm_description TEXT NOT NULL DEFAULT '',
                tags TEXT NOT NULL DEFAULT '',
                category TEXT NOT NULL DEFAULT '',
                extracted_text_markdown TEXT NOT NULL DEFAULT '',
                updated_at INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        createFullTextTable(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Initial v1 schema
    }

    private fun createFullTextTable(db: SQLiteDatabase) {
        val fts5Created = runCatching {
            db.execSQL(
                """
                CREATE VIRTUAL TABLE IF NOT EXISTS $TABLE_FTS USING fts5(
                    media_uri UNINDEXED,
                    ocr_text,
                    vlm_description,
                    tags,
                    category,
                    extracted_text_markdown,
                    tokenize='unicode61 remove_diacritics 2',
                    prefix='1 2 3 4 5'
                )
                """.trimIndent()
            )
            true
        }.getOrDefault(false)

        if (!fts5Created) {
            runCatching {
                db.execSQL(
                    """
                    CREATE VIRTUAL TABLE IF NOT EXISTS $TABLE_FTS USING fts4(
                        media_uri,
                        ocr_text,
                        vlm_description,
                        tags,
                        category,
                        extracted_text_markdown,
                        notindexed=media_uri,
                        tokenize=unicode61 "remove_diacritics=2",
                        prefix='1,2,3,4,5'
                    )
                    """.trimIndent()
                )
            }
        }
    }

    fun isUsingFts5(): Boolean = isFts5Table(readableDatabase)

    private fun isFts5Table(db: SQLiteDatabase): Boolean =
        db.rawQuery(
            "SELECT sql FROM sqlite_master WHERE type='table' AND name='$TABLE_FTS' LIMIT 1",
            null
        ).use { cursor ->
            if (!cursor.moveToFirst() || cursor.isNull(0)) return@use false
            cursor.getString(0).contains("fts5", ignoreCase = true)
        }

    private fun hasFtsTable(db: SQLiteDatabase): Boolean =
        db.rawQuery(
            "SELECT 1 FROM sqlite_master WHERE type='table' AND name='$TABLE_FTS' LIMIT 1",
            null
        ).use { it.moveToFirst() }

    private fun hasFtsDocuments(db: SQLiteDatabase): Boolean =
        hasFtsTable(db) && db.rawQuery(
            "SELECT 1 FROM $TABLE_FTS LIMIT 1",
            null
        ).use { it.moveToFirst() }

    @Synchronized
    fun upsertOcrText(mediaUri: String, ocrText: String) {
        upsertPartial(mediaUri = mediaUri, ocrText = ocrText)
    }

    @Synchronized
    fun upsertAiMetadata(
        mediaUri: String,
        title: String = "",
        description: String = "",
        tags: Collection<String> = emptyList(),
        category: String = "",
        extractedTextMarkdown: String? = null
    ) {
        val mergedDesc = listOf(title.trim(), description.trim())
            .filter { it.isNotEmpty() }
            .joinToString(" ")
        val tagsText = tags.map { it.trim() }.filter { it.isNotEmpty() }.distinct().joinToString(" ")
        upsertPartial(
            mediaUri = mediaUri,
            vlmDescription = mergedDesc,
            tags = tagsText,
            category = category.trim(),
            extractedTextMarkdown = extractedTextMarkdown?.trim().orEmpty()
        )
    }

    @Synchronized
    fun upsertZeroShotTags(mediaUri: String, zeroShotTags: Collection<String>) {
        if (zeroShotTags.isEmpty()) return
        val db = writableDatabase
        val existingTags = readColumn(db, mediaUri, "tags")
        val merged = (existingTags.split(" ") + zeroShotTags)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase(Locale.ROOT) }
            .joinToString(" ")
        upsertPartial(mediaUri = mediaUri, tags = merged)
    }

    private fun upsertPartial(
        mediaUri: String,
        ocrText: String? = null,
        vlmDescription: String? = null,
        tags: String? = null,
        category: String? = null,
        extractedTextMarkdown: String? = null
    ) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val current = readRow(db, mediaUri)
            val finalOcr = ocrText ?: current?.ocrText.orEmpty()
            val finalDesc = vlmDescription ?: current?.vlmDescription.orEmpty()
            val finalTags = tags ?: current?.tags.orEmpty()
            val finalCategory = category ?: current?.category.orEmpty()
            val finalMarkdown = extractedTextMarkdown ?: current?.extractedTextMarkdown.orEmpty()

            if (current != null && hasFtsTable(db)) {
                db.delete(TABLE_FTS, "rowid = ?", arrayOf(current.rowId.toString()))
            }

            val cv = ContentValues().apply {
                put("media_uri", mediaUri)
                put("ocr_text", finalOcr)
                put("vlm_description", finalDesc)
                put("tags", finalTags)
                put("category", finalCategory)
                put("extracted_text_markdown", finalMarkdown)
                put("updated_at", System.currentTimeMillis())
            }
            db.insertWithOnConflict(TABLE_DOCS, null, cv, SQLiteDatabase.CONFLICT_REPLACE)

            val newRowId = findRowId(db, mediaUri)
            val hasAnyText = finalOcr.isNotBlank() ||
                finalDesc.isNotBlank() ||
                finalTags.isNotBlank() ||
                finalCategory.isNotBlank() ||
                finalMarkdown.isNotBlank()
            if (newRowId != null && hasAnyText && hasFtsTable(db)) {
                val ftsCv = ContentValues().apply {
                    put("rowid", newRowId)
                    put("media_uri", mediaUri)
                    put("ocr_text", finalOcr)
                    put("vlm_description", finalDesc)
                    put("tags", finalTags)
                    put("category", finalCategory)
                    put("extracted_text_markdown", finalMarkdown)
                }
                db.insert(TABLE_FTS, null, ftsCv)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /**
     * Queries the unified FTS5 table across OCR text, VLM description, tags, category,
     * and extracted document Markdown. Returns URIs mapped to BM25-derived relevance scores
     * (higher is better).
     */
    @Synchronized
    fun search(query: String, limit: Int? = null): Map<String, Float> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return emptyMap()
        val db = readableDatabase
        val matchQuery = buildMatchQuery(trimmed) ?: return emptyMap()

        if (hasFtsDocuments(db)) {
            val useBm25 = isFts5Table(db)
            val sql = buildString {
                if (useBm25) {
                    append("SELECT media_uri, bm25($TABLE_FTS) FROM $TABLE_FTS WHERE $TABLE_FTS MATCH ? ORDER BY bm25($TABLE_FTS) ASC, rowid DESC")
                } else {
                    append("SELECT media_uri, -1.0 FROM $TABLE_FTS WHERE $TABLE_FTS MATCH ? ORDER BY rowid DESC")
                }
                if (limit != null && limit > 0) append(" LIMIT ").append(limit)
            }
            val results = LinkedHashMap<String, Float>()
            val ok = runCatching {
                db.rawQuery(sql, arrayOf(matchQuery)).use { cursor ->
                    var rank = 0
                    while (cursor.moveToNext()) {
                        val uri = cursor.getString(0)
                        val bm25Raw = cursor.getDouble(1)
                        val score = if (useBm25 && bm25Raw.isFinite()) {
                            // SQLite FTS5 bm25() returns negative values where more negative = better match.
                            (1.0 / (1.0 + kotlin.math.exp(bm25Raw.coerceIn(-20.0, 20.0)))).toFloat()
                        } else {
                            (1.0f / (1f + rank * 0.05f))
                        }
                        results[uri] = score
                        rank++
                    }
                }
            }.isSuccess
            if (ok && results.isNotEmpty()) return results
        }

        return searchLike(db, trimmed, limit)
    }

    private fun searchLike(db: SQLiteDatabase, query: String, limit: Int?): Map<String, Float> {
        val tokens = Regex("[\\p{L}\\p{N}]+")
            .findAll(query.lowercase(Locale.ROOT))
            .map { it.value }
            .toList()
        if (tokens.isEmpty()) return emptyMap()
        val columns = listOf("ocr_text", "vlm_description", "tags", "category", "extracted_text_markdown")
        val predicates = tokens.map {
            "(" + columns.joinToString(" OR ") { col -> "$col COLLATE NOCASE LIKE ? ESCAPE char(92)" } + ")"
        }
        val args = buildList {
            tokens.forEach { token ->
                val pattern = "%" + token.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
                columns.forEach { add(pattern) }
            }
        }
        val sql = buildString {
            append("SELECT media_uri FROM $TABLE_DOCS WHERE ${predicates.joinToString(" AND ")} ORDER BY updated_at DESC")
            if (limit != null && limit > 0) append(" LIMIT ").append(limit)
        }
        val results = LinkedHashMap<String, Float>()
        runCatching {
            db.rawQuery(sql, args.toTypedArray()).use { cursor ->
                var rank = 0
                while (cursor.moveToNext()) {
                    results[cursor.getString(0)] = 1.0f / (1f + rank * 0.05f)
                    rank++
                }
            }
        }
        return results
    }

    @Synchronized
    fun clearAiMetadataForUri(mediaUri: String) {
        upsertPartial(
            mediaUri = mediaUri,
            vlmDescription = "",
            tags = "",
            category = "",
            extractedTextMarkdown = ""
        )
    }

    @Synchronized
    fun clearAllAiMetadata() {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val cv = ContentValues().apply {
                put("vlm_description", "")
                put("tags", "")
                put("category", "")
                put("extracted_text_markdown", "")
            }
            db.update(TABLE_DOCS, cv, null, null)
            rebuildFts(db)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    @Synchronized
    fun clearAllOcrText() {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val cv = ContentValues().apply { put("ocr_text", "") }
            db.update(TABLE_DOCS, cv, null, null)
            rebuildFts(db)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun rebuildFts(db: SQLiteDatabase) {
        if (!hasFtsTable(db)) return
        db.delete(TABLE_FTS, null, null)
        db.rawQuery(
            "SELECT rowid, media_uri, ocr_text, vlm_description, tags, category, extracted_text_markdown FROM $TABLE_DOCS",
            null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val ocr = cursor.getString(2).orEmpty()
                val desc = cursor.getString(3).orEmpty()
                val tags = cursor.getString(4).orEmpty()
                val cat = cursor.getString(5).orEmpty()
                val md = cursor.getString(6).orEmpty()
                if (ocr.isNotBlank() || desc.isNotBlank() || tags.isNotBlank() || cat.isNotBlank() || md.isNotBlank()) {
                    val ftsCv = ContentValues().apply {
                        put("rowid", cursor.getLong(0))
                        put("media_uri", cursor.getString(1))
                        put("ocr_text", ocr)
                        put("vlm_description", desc)
                        put("tags", tags)
                        put("category", cat)
                        put("extracted_text_markdown", md)
                    }
                    db.insert(TABLE_FTS, null, ftsCv)
                }
            }
        }
    }

    @Synchronized
    fun deleteMedia(mediaUri: String) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val rowId = findRowId(db, mediaUri)
            if (rowId != null && hasFtsTable(db)) {
                db.delete(TABLE_FTS, "rowid = ?", arrayOf(rowId.toString()))
            }
            db.delete(TABLE_DOCS, "media_uri = ?", arrayOf(mediaUri))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    @Synchronized
    fun clearAll() {
        val db = writableDatabase
        db.beginTransaction()
        try {
            if (hasFtsTable(db)) db.delete(TABLE_FTS, null, null)
            db.delete(TABLE_DOCS, null, null)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private data class StoredRow(
        val rowId: Long,
        val ocrText: String,
        val vlmDescription: String,
        val tags: String,
        val category: String,
        val extractedTextMarkdown: String
    )

    private fun readRow(db: SQLiteDatabase, mediaUri: String): StoredRow? =
        db.rawQuery(
            """
            SELECT rowid, ocr_text, vlm_description, tags, category, extracted_text_markdown
            FROM $TABLE_DOCS WHERE media_uri = ? LIMIT 1
            """.trimIndent(),
            arrayOf(mediaUri)
        ).use { cursor ->
            if (!cursor.moveToFirst()) return@use null
            StoredRow(
                rowId = cursor.getLong(0),
                ocrText = cursor.getString(1).orEmpty(),
                vlmDescription = cursor.getString(2).orEmpty(),
                tags = cursor.getString(3).orEmpty(),
                category = cursor.getString(4).orEmpty(),
                extractedTextMarkdown = cursor.getString(5).orEmpty()
            )
        }

    private fun readColumn(db: SQLiteDatabase, mediaUri: String, column: String): String =
        db.rawQuery(
            "SELECT $column FROM $TABLE_DOCS WHERE media_uri = ? LIMIT 1",
            arrayOf(mediaUri)
        ).use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0).orEmpty() else ""
        }

    private fun findRowId(db: SQLiteDatabase, mediaUri: String): Long? =
        db.rawQuery(
            "SELECT rowid FROM $TABLE_DOCS WHERE media_uri = ? LIMIT 1",
            arrayOf(mediaUri)
        ).use { cursor ->
            if (cursor.moveToFirst()) cursor.getLong(0) else null
        }

    private fun buildMatchQuery(query: String): String? {
        val tokens = Regex("[\\p{L}\\p{N}]+")
            .findAll(query.lowercase(Locale.ROOT))
            .map { it.value }
            .toList()
        if (tokens.isEmpty()) return null
        return tokens.joinToString(" AND ") { "$it*" }
    }

    companion object {
        private const val DB_NAME = "emre_unified_search.db"
        private const val DB_VERSION = 1
        private const val TABLE_DOCS = "unified_media_docs"
        private const val TABLE_FTS = "unified_media_fts"

        @Volatile
        private var sharedInstance: UnifiedMediaSearchIndex? = null

        @Volatile
        private var sharedAppContext: Context? = null

        fun getInstance(context: Context): UnifiedMediaSearchIndex {
            val appCtx = context.applicationContext
            val existing = sharedInstance
            if (existing != null && sharedAppContext === appCtx) return existing
            return synchronized(this) {
                val current = sharedInstance
                if (current != null && sharedAppContext === appCtx) {
                    current
                } else {
                    current?.let { runCatching { it.close() } }
                    UnifiedMediaSearchIndex(appCtx).also {
                        sharedInstance = it
                        sharedAppContext = appCtx
                    }
                }
            }
        }
    }
}
