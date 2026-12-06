package com.amresalehin.emregallery.ai

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.amresalehin.emregallery.data.MetadataNameNormalizer
import com.amresalehin.emregallery.data.UnifiedMediaSearchIndex
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import org.json.JSONArray

data class AiMediaAnalysis(
    val mediaUri: String,
    val title: String,
    val description: String,
    val tags: List<String>,
    val suggestedCollection: String,
    val modelUsed: String = "",
    val analyzedAtMillis: Long = System.currentTimeMillis(),
    val status: String = STATUS_COMPLETED,
    val errorMessage: String? = null,
    val suggestedCollections: List<String> = suggestedCollection
        .takeIf { it.isNotBlank() }
        ?.let { listOf(it) }
        ?: emptyList(),
    val category: String = "",
    val detectedLanguages: List<String> = emptyList(),
    val extractedTextMarkdown: String? = null
) {
    val isCompleted: Boolean get() = status == STATUS_COMPLETED
    val isFailed: Boolean get() = status == STATUS_FAILED

    companion object {
        const val STATUS_COMPLETED = "completed"
        const val STATUS_FAILED = "failed"
    }
}

data class AiCollectionSummary(
    val name: String,
    val mediaUris: List<String>
) {
    val count: Int get() = mediaUris.size
}

object AiStoreEvents {
    private val _updates = MutableSharedFlow<String>(extraBufferCapacity = 64)
    val updates: SharedFlow<String> = _updates.asSharedFlow()

    fun notifyMediaUpdated(uri: String = "") {
        _updates.tryEmit(uri)
    }
}

/**
 * Persistent SQLite store for Shots Studio-inspired AI analysis metadata
 * (titles, descriptions, tags, and suggested collections).
 */
class AiMetadataStore(context: Context) : SQLiteOpenHelper(
    context.applicationContext,
    DB_NAME,
    null,
    DB_VERSION
) {
    private val appContext: Context = context.applicationContext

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
            CREATE TABLE IF NOT EXISTS $TABLE_ANALYSIS (
                media_uri TEXT PRIMARY KEY,
                title TEXT NOT NULL DEFAULT '',
                description TEXT NOT NULL DEFAULT '',
                tags_json TEXT NOT NULL DEFAULT '[]',
                suggested_collection TEXT NOT NULL DEFAULT '',
                suggested_collections_json TEXT NOT NULL DEFAULT '[]',
                model_used TEXT NOT NULL DEFAULT '',
                analyzed_at_millis INTEGER NOT NULL DEFAULT 0,
                status TEXT NOT NULL DEFAULT 'completed',
                error_message TEXT,
                category TEXT NOT NULL DEFAULT '',
                detected_languages_json TEXT NOT NULL DEFAULT '[]',
                extracted_text_markdown TEXT
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_ai_status ON $TABLE_ANALYSIS(status)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_ai_collection ON $TABLE_ANALYSIS(suggested_collection)")
        createAiSearchIndex(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL(
                "ALTER TABLE $TABLE_ANALYSIS ADD COLUMN suggested_collections_json TEXT NOT NULL DEFAULT '[]'"
            )
            val legacyRows = mutableListOf<Pair<String, String>>()
            db.query(
                TABLE_ANALYSIS,
                arrayOf("media_uri", "suggested_collection"),
                null,
                null,
                null,
                null,
                null
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    legacyRows += cursor.getString(0) to cursor.getString(1).orEmpty().trim()
                }
            }
            legacyRows.forEach { (uri, collection) ->
                val collectionsJson = JSONArray().apply {
                    if (collection.isNotBlank()) put(collection)
                }.toString()
                db.update(
                    TABLE_ANALYSIS,
                    ContentValues().apply { put("suggested_collections_json", collectionsJson) },
                    "media_uri=?",
                    arrayOf(uri)
                )
            }
        }
        if (oldVersion < 6) {
            if (!hasColumn(db, TABLE_ANALYSIS, "category")) {
                db.execSQL("ALTER TABLE $TABLE_ANALYSIS ADD COLUMN category TEXT NOT NULL DEFAULT ''")
            }
            if (!hasColumn(db, TABLE_ANALYSIS, "detected_languages_json")) {
                db.execSQL("ALTER TABLE $TABLE_ANALYSIS ADD COLUMN detected_languages_json TEXT NOT NULL DEFAULT '[]'")
            }
            if (!hasColumn(db, TABLE_ANALYSIS, "extracted_text_markdown")) {
                db.execSQL("ALTER TABLE $TABLE_ANALYSIS ADD COLUMN extracted_text_markdown TEXT")
            }
        }
        if (oldVersion < 7) {
            db.execSQL("DROP TABLE IF EXISTS ai_search_fts")
            createAiSearchIndex(db)
            rebuildAiSearchIndex(db)
        }
    }

    private fun hasColumn(db: SQLiteDatabase, tableName: String, columnName: String): Boolean =
        db.rawQuery("PRAGMA table_info($tableName)", null).use { cursor ->
            val nameIdx = cursor.getColumnIndex("name")
            while (cursor.moveToNext()) {
                if (nameIdx >= 0 && cursor.getString(nameIdx).equals(columnName, ignoreCase = true)) {
                    return@use true
                }
            }
            false
        }

    private fun createAiSearchIndex(db: SQLiteDatabase) {
        // Android's platform SQLite supports FTS4, but FTS5 availability varies by
        // API level and system image. Robolectric may not expose FTS5 even when the
        // target device does; keep the real capability fallback instead of assuming
        // a particular tokenizer/module is available.
        val fts5Created = runCatching {
            db.execSQL(
                """
                CREATE VIRTUAL TABLE IF NOT EXISTS ai_search_fts USING fts5(
                    media_uri UNINDEXED,
                    title,
                    description,
                    tags,
                    collections,
                    search_grams,
                    tokenize='unicode61 remove_diacritics 2',
                    prefix='1 2 3 4 5'
                )
                """.trimIndent()
            )
            true
        }.getOrDefault(false)

        if (!fts5Created) {
            db.execSQL(
                """
                CREATE VIRTUAL TABLE IF NOT EXISTS ai_search_fts USING fts4(
                    media_uri,
                    title,
                    description,
                    tags,
                    collections,
                    search_grams,
                    notindexed=media_uri,
                    tokenize=unicode61 "remove_diacritics=2",
                    prefix='1,2,3,4,5'
                )
                """.trimIndent()
            )
        }
    }

    internal fun isUsingFts5(): Boolean = isFts5Table(readableDatabase)

    private fun isFts5Table(db: SQLiteDatabase): Boolean =
        db.rawQuery(
            "SELECT sql FROM sqlite_master WHERE type='table' AND name='ai_search_fts' LIMIT 1",
            null
        ).use { cursor ->
            if (!cursor.moveToFirst() || cursor.isNull(0)) return@use false
            cursor.getString(0).contains("fts5", ignoreCase = true)
        }

    private fun hasAiSearchIndex(db: SQLiteDatabase): Boolean =
        db.rawQuery(
            "SELECT 1 FROM sqlite_master WHERE type='table' AND name='ai_search_fts' LIMIT 1",
            null
        ).use { it.moveToFirst() }

    private fun hasAiSearchDocuments(db: SQLiteDatabase): Boolean =
        hasAiSearchIndex(db) && db.rawQuery(
            "SELECT 1 FROM ai_search_fts LIMIT 1",
            null
        ).use { it.moveToFirst() }

    private fun insertAiSearchDocument(
        db: SQLiteDatabase,
        rowId: Long,
        uri: String,
        title: String,
        description: String,
        tags: String,
        collections: String,
        category: String = "",
        extractedTextMarkdown: String = ""
    ) {
        if (!hasAiSearchIndex(db)) return
        // N-grams are reserved for short labels. Long descriptions and extracted markdown
        // remain token-prefix indexed, avoiding a several-fold expansion of the AI text index.
        val searchableText = "$title $tags $collections $category".lowercase(java.util.Locale.ROOT)
        val grams = Regex("[\\p{L}\\p{N}]+")
            .findAll(searchableText)
            .flatMap { it.value.windowed(size = 3, step = 1).asSequence() }
            .joinToString(" ")
        val combinedDescription = listOf(description, extractedTextMarkdown)
            .filter { it.isNotBlank() }
            .joinToString("\n")
        val values = ContentValues().apply {
            put("rowid", rowId)
            put("media_uri", uri)
            put("title", title)
            put("description", combinedDescription)
            put("tags", tags)
            put("collections", listOf(collections, category).filter { it.isNotBlank() }.joinToString(" "))
            put("search_grams", grams)
        }
        db.insert("ai_search_fts", null, values)
    }

    private fun rebuildAiSearchIndex(db: SQLiteDatabase) {
        if (!hasAiSearchIndex(db)) return
        db.delete("ai_search_fts", null, null)
        db.rawQuery(
            """
            SELECT rowid, media_uri, title, description, tags_json, suggested_collections_json,
                   category, extracted_text_markdown
            FROM $TABLE_ANALYSIS WHERE status = ?
            """.trimIndent(),
            arrayOf(AiMediaAnalysis.STATUS_COMPLETED)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                insertAiSearchDocument(
                    db = db,
                    rowId = cursor.getLong(0),
                    uri = cursor.getString(1),
                    title = cursor.getString(2).orEmpty(),
                    description = cursor.getString(3).orEmpty(),
                    tags = cursor.getString(4).orEmpty(),
                    collections = cursor.getString(5).orEmpty(),
                    category = cursor.getString(6).orEmpty(),
                    extractedTextMarkdown = cursor.getString(7).orEmpty()
                )
            }
        }
    }

    private fun refreshAiSearchDocument(db: SQLiteDatabase, uri: String) {
        if (!hasAiSearchIndex(db)) return
        db.rawQuery(
            """
            SELECT rowid, title, description, tags_json, suggested_collections_json, status,
                   category, extracted_text_markdown
            FROM $TABLE_ANALYSIS WHERE media_uri = ?
            """.trimIndent(),
            arrayOf(uri)
        ).use { cursor ->
            if (!cursor.moveToFirst()) return
            val rowId = cursor.getLong(0)
            db.delete("ai_search_fts", "rowid = ?", arrayOf(rowId.toString()))
            if (cursor.getString(5) != AiMediaAnalysis.STATUS_COMPLETED) return
            insertAiSearchDocument(
                db = db,
                rowId = rowId,
                uri = uri,
                title = cursor.getString(1).orEmpty(),
                description = cursor.getString(2).orEmpty(),
                tags = cursor.getString(3).orEmpty(),
                collections = cursor.getString(4).orEmpty(),
                category = cursor.getString(6).orEmpty(),
                extractedTextMarkdown = cursor.getString(7).orEmpty()
            )
        }
    }

    private fun deleteAiSearchDocument(db: SQLiteDatabase, uri: String) {
        if (!hasAiSearchIndex(db)) return
        db.rawQuery(
            "SELECT rowid FROM $TABLE_ANALYSIS WHERE media_uri = ?",
            arrayOf(uri)
        ).use { cursor ->
            if (cursor.moveToFirst()) {
                db.delete("ai_search_fts", "rowid = ?", arrayOf(cursor.getLong(0).toString()))
            }
        }
    }

    private fun buildAiFtsQuery(query: String): String? {
        val tokens = Regex("[\\p{L}\\p{N}]+")
            .findAll(query.lowercase(java.util.Locale.ROOT))
            .map { it.value }
            .toList()
        if (tokens.isEmpty()) return null
        return tokens.joinToString(" AND ") { token ->
            // FTS4 prefix terms are unquoted, e.g. sunset*.
            val prefix = "$token*"
            if (token.length >= 3) {
                val grams = token.windowed(size = 3, step = 1)
                val infix = grams.joinToString(" AND ") { "search_grams:$it" }
                "($prefix OR ($infix))"
            } else {
                prefix
            }
        }
    }

    @Synchronized
    fun saveAnalysis(analysis: AiMediaAnalysis) {
        val tagsArr = JSONArray().apply {
            MetadataNameNormalizer.normalizeTags(analysis.tags).forEach { put(it) }
        }
        val collections = normalizeCollectionNames(
            analysis.suggestedCollections.ifEmpty { listOf(analysis.suggestedCollection) }
        )
        val collectionsArr = JSONArray().apply { collections.forEach { put(it) } }
        val languagesArr = JSONArray().apply {
            analysis.detectedLanguages.map { it.trim().lowercase(java.util.Locale.ROOT) }
                .filter { it.isNotBlank() }
                .distinct()
                .forEach { put(it) }
        }
        val cv = ContentValues().apply {
            put("media_uri", analysis.mediaUri)
            put("title", analysis.title.trim())
            put("description", analysis.description.trim())
            put("tags_json", tagsArr.toString())
            put("suggested_collection", collections.firstOrNull().orEmpty())
            put("suggested_collections_json", collectionsArr.toString())
            put("model_used", analysis.modelUsed.trim())
            put("analyzed_at_millis", analysis.analyzedAtMillis)
            put("status", analysis.status)
            put("error_message", analysis.errorMessage)
            put("category", analysis.category.trim().lowercase(java.util.Locale.ROOT))
            put("detected_languages_json", languagesArr.toString())
            val extracted = analysis.extractedTextMarkdown?.trim()?.takeIf { it.isNotEmpty() }
            if (extracted == null) putNull("extracted_text_markdown")
            else put("extracted_text_markdown", extracted)
        }
        val db = writableDatabase
        // One transaction: the FTS row and the analysis row must never get out of sync
        // (REPLACE assigns a new rowid, which the index is keyed on).
        db.beginTransaction()
        try {
            deleteAiSearchDocument(db, analysis.mediaUri)
            db.insertWithOnConflict(TABLE_ANALYSIS, null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            refreshAiSearchDocument(db, analysis.mediaUri)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        if (analysis.isCompleted) {
            runCatching {
                UnifiedMediaSearchIndex.getInstance(appContext).upsertAiMetadata(
                    mediaUri = analysis.mediaUri,
                    title = analysis.title,
                    description = analysis.description,
                    tags = analysis.tags,
                    category = analysis.category,
                    extractedTextMarkdown = analysis.extractedTextMarkdown
                )
            }
        }
        AiStoreEvents.notifyMediaUpdated(analysis.mediaUri)
    }

    @Synchronized
    fun markFailed(uri: String, modelUsed: String, errorMessage: String) {
        val existing = getAnalysis(uri)
        if (existing != null && existing.isCompleted) {
            return
        }
        val cv = ContentValues().apply {
            put("media_uri", uri)
            put("title", "")
            put("description", "")
            put("tags_json", "[]")
            put("suggested_collection", "")
            put("suggested_collections_json", "[]")
            put("model_used", modelUsed)
            put("analyzed_at_millis", System.currentTimeMillis())
            put("status", AiMediaAnalysis.STATUS_FAILED)
            put("error_message", errorMessage.take(500))
        }
        val db = writableDatabase
        db.beginTransaction()
        try {
            deleteAiSearchDocument(db, uri)
            db.insertWithOnConflict(TABLE_ANALYSIS, null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            refreshAiSearchDocument(db, uri)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        AiStoreEvents.notifyMediaUpdated(uri)
    }

    fun getAnalysis(uri: String): AiMediaAnalysis? {
        readableDatabase.rawQuery(
            "SELECT media_uri, title, description, tags_json, suggested_collection, suggested_collections_json, model_used, analyzed_at_millis, status, error_message, category, detected_languages_json, extracted_text_markdown FROM $TABLE_ANALYSIS WHERE media_uri=?",
            arrayOf(uri)
        ).use { cursor ->
            if (!cursor.moveToFirst()) return null
            return readCursorRow(cursor)
        }
    }

    /**
     * Returns only completed AI analyses whose searchable text matches the query.
     * The text predicate is evaluated by SQLite, rather than loading every analysis
     * into memory for each keystroke.
     */
    fun searchCompleted(query: String, limit: Int? = null): Map<String, AiMediaAnalysis> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return emptyMap()

        val db = readableDatabase
        val matchQuery = buildAiFtsQuery(trimmed)
        if (hasAiSearchDocuments(db) && matchQuery != null) {
            val useBm25 = isFts5Table(db)
            val sql = buildString {
                append(
                    """
                    SELECT a.media_uri, a.title, a.description, a.tags_json,
                           a.suggested_collection, a.suggested_collections_json,
                           a.model_used, a.analyzed_at_millis, a.status, a.error_message,
                           a.category, a.detected_languages_json, a.extracted_text_markdown
                    FROM ai_search_fts
                    INNER JOIN $TABLE_ANALYSIS a ON a.rowid = ai_search_fts.rowid
                    WHERE ai_search_fts MATCH ? AND a.status = ?
                    ORDER BY
                        CASE WHEN a.title COLLATE NOCASE LIKE ? THEN 0 ELSE 1 END,
                    """.trimIndent()
                )
                if (useBm25) {
                    append(" bm25(ai_search_fts) ASC, a.analyzed_at_millis DESC")
                } else {
                    append(" a.analyzed_at_millis DESC")
                }
                if (limit != null && limit > 0) append(" LIMIT ").append(limit)
            }
            val results = LinkedHashMap<String, AiMediaAnalysis>()
            runCatching {
                db.rawQuery(
                    sql,
                    arrayOf(
                        matchQuery,
                        AiMediaAnalysis.STATUS_COMPLETED,
                        "%${escapeLikePattern(trimmed)}%"
                    )
                ).use { cursor ->
                    while (cursor.moveToNext()) {
                        val analysis = readCursorRow(cursor)
                        results[analysis.mediaUri] = analysis
                    }
                }
            }.onSuccess { if (results.isNotEmpty()) return results }
        }

        // Fallback for SQLite builds without a populated FTS4 index. Every query
        // token must match somewhere across the searchable metadata fields.
        val searchableColumns = listOf(
            "title", "description", "tags_json", "suggested_collection", "suggested_collections_json",
            "category", "extracted_text_markdown"
        )
        val tokens = Regex("[\\p{L}\\p{N}]+")
            .findAll(trimmed.lowercase(java.util.Locale.ROOT))
            .map { it.value }
            .toList()
        if (tokens.isEmpty()) return emptyMap()

        val predicates = tokens.map {
            "(" + searchableColumns.joinToString(" OR ") { column ->
                "$column COLLATE NOCASE LIKE ? ESCAPE char(92)"
            } + ")"
        }
        val args = buildList {
            add(AiMediaAnalysis.STATUS_COMPLETED)
            tokens.forEach { token ->
                val pattern = "%" + escapeLikePattern(token) + "%"
                searchableColumns.forEach { add(pattern) }
            }
        }
        val sql = buildString {
            append(
                """
                SELECT media_uri, title, description, tags_json, suggested_collection,
                       suggested_collections_json, model_used, analyzed_at_millis, status, error_message,
                       category, detected_languages_json, extracted_text_markdown
                FROM $TABLE_ANALYSIS
                WHERE status = ? AND (${predicates.joinToString(" AND ")})
                ORDER BY analyzed_at_millis DESC
                """.trimIndent()
            )
            if (limit != null && limit > 0) append(" LIMIT ").append(limit)
        }
        val results = LinkedHashMap<String, AiMediaAnalysis>()
        db.rawQuery(sql, args.toTypedArray()).use { cursor ->
            while (cursor.moveToNext()) {
                val analysis = readCursorRow(cursor)
                results[analysis.mediaUri] = analysis
            }
        }
        return results
    }

    private fun escapeLikePattern(value: String): String =
        value.replace("\\", "\\\\")
            .replace("%", "\\%")
            .replace("_", "\\_")

    fun getAllCompleted(): Map<String, AiMediaAnalysis> {
        val map = LinkedHashMap<String, AiMediaAnalysis>()
        readableDatabase.rawQuery(
            "SELECT media_uri, title, description, tags_json, suggested_collection, suggested_collections_json, model_used, analyzed_at_millis, status, error_message, category, detected_languages_json, extracted_text_markdown FROM $TABLE_ANALYSIS WHERE status=?",
            arrayOf(AiMediaAnalysis.STATUS_COMPLETED)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val item = readCursorRow(cursor)
                map[item.mediaUri] = item
            }
        }
        return map
    }

    fun getCompletedCount(uris: Collection<String>): Int {
        if (uris.isEmpty()) return 0
        // URIs only: avoids materialising every analysis (title, description, tags) just to count.
        val completed = getCompletedUris()
        return uris.count { it in completed }
    }

    fun getTotalCompletedCount(): Int {
        readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM $TABLE_ANALYSIS WHERE status=?",
            arrayOf(AiMediaAnalysis.STATUS_COMPLETED)
        ).use { cursor ->
            return if (cursor.moveToFirst()) cursor.getInt(0) else 0
        }
    }

    fun getFailedItems(uris: Collection<String>? = null): List<Pair<String, String>> {
        val uriSet = uris?.toSet()
        val list = mutableListOf<Pair<String, String>>()
        readableDatabase.rawQuery(
            "SELECT media_uri, error_message FROM $TABLE_ANALYSIS WHERE status=?",
            arrayOf(AiMediaAnalysis.STATUS_FAILED)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val uri = cursor.getString(0)
                if (uriSet == null || uri in uriSet) {
                    val err = cursor.getString(1)?.takeIf { it.isNotBlank() } ?: "Analysis failed"
                    list.add(uri to err)
                }
            }
        }
        return list
    }

    fun getFailedUris(): Set<String> = getFailedItems().map { it.first }.toSet()

    fun getCompletedUris(): Set<String> {
        val set = HashSet<String>()
        readableDatabase.rawQuery(
            "SELECT media_uri FROM $TABLE_ANALYSIS WHERE status=?",
            arrayOf(AiMediaAnalysis.STATUS_COMPLETED)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                set.add(cursor.getString(0))
            }
        }
        return set
    }

    fun getCollectionSummaries(allowedUris: Set<String>? = null): List<AiCollectionSummary> {
        val grouped = LinkedHashMap<String, MutableList<String>>()
        readableDatabase.rawQuery(
            "SELECT media_uri, suggested_collection, suggested_collections_json FROM $TABLE_ANALYSIS WHERE status=? ORDER BY analyzed_at_millis DESC",
            arrayOf(AiMediaAnalysis.STATUS_COMPLETED)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val uri = cursor.getString(0)
                if (allowedUris != null && uri !in allowedUris) continue
                val collections = decodeCollectionNames(cursor.getString(2), cursor.getString(1))
                collections.forEach { collection ->
                    val uris = grouped.getOrPut(collection) { mutableListOf() }
                    if (uri !in uris) uris.add(uri)
                }
            }
        }
        return grouped.entries
            .map { (name, uris) -> AiCollectionSummary(name = name, mediaUris = uris) }
            .sortedByDescending { it.count }
    }

    @Synchronized
    fun deleteAnalysis(uri: String) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            deleteAiSearchDocument(db, uri)
            db.delete(TABLE_ANALYSIS, "media_uri=?", arrayOf(uri))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        AiStoreEvents.notifyMediaUpdated(uri)
    }

    @Synchronized
    fun deleteBatch(uris: Collection<String>) {
        if (uris.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (uri in uris) {
                deleteAiSearchDocument(db, uri)
                db.delete(TABLE_ANALYSIS, "media_uri=?", arrayOf(uri))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        AiStoreEvents.notifyMediaUpdated()
    }

    @Synchronized
    fun clearFailed() {
        writableDatabase.delete(TABLE_ANALYSIS, "status=?", arrayOf(AiMediaAnalysis.STATUS_FAILED))
        AiStoreEvents.notifyMediaUpdated()
    }

    @Synchronized
    fun clearForUris(uris: Collection<String>) {
        val distinctUris = uris.distinct()
        if (distinctUris.isEmpty()) return

        val db = writableDatabase
        db.beginTransaction()
        try {
            // Keep each statement below SQLite's bind-parameter limit.
            distinctUris.forEach { uri -> deleteAiSearchDocument(db, uri) }
            distinctUris.chunked(900).forEach { chunk ->
                val placeholders = chunk.joinToString(",") { "?" }
                db.delete(
                    TABLE_ANALYSIS,
                    "media_uri IN ($placeholders)",
                    chunk.toTypedArray()
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        AiStoreEvents.notifyMediaUpdated()
    }

    /**
     * Clears and rebuilds the derived full-text search cache without touching
     * persisted AI analyses (titles, descriptions, tags, or collections).
     */
    @Synchronized
    fun clearSearchIndexCache() {
        val db = writableDatabase
        db.beginTransaction()
        try {
            createAiSearchIndex(db)
            if (hasAiSearchIndex(db)) {
                db.delete("ai_search_fts", null, null)
                rebuildAiSearchIndex(db)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        AiStoreEvents.notifyMediaUpdated()
    }

    @Synchronized
    fun clearAll() {
        val db = writableDatabase
        if (hasAiSearchIndex(db)) db.delete("ai_search_fts", null, null)
        db.delete(TABLE_ANALYSIS, null, null)
        AiStoreEvents.notifyMediaUpdated()
    }

    private fun decodeCollectionNames(collectionsJson: String?, legacyCollection: String?): List<String> {
        val decoded = runCatching {
            val array = JSONArray(collectionsJson ?: "[]")
            buildList {
                for (index in 0 until array.length()) {
                    add(array.optString(index, ""))
                }
            }
        }.getOrDefault(emptyList())
        return normalizeCollectionNames(decoded.ifEmpty { listOf(legacyCollection.orEmpty()) })
    }

    private fun normalizeCollectionNames(names: Collection<String>): List<String> =
        MetadataNameNormalizer.normalizeCollectionNames(names)

    private fun readCursorRow(cursor: android.database.Cursor): AiMediaAnalysis {
        val tagsRaw = cursor.getString(3) ?: "[]"
        val tags = MetadataNameNormalizer.normalizeTags(
            runCatching {
                val arr = JSONArray(tagsRaw)
                (0 until arr.length()).map { arr.optString(it, "") }
            }.getOrDefault(emptyList())
        )
        val collections = decodeCollectionNames(cursor.getString(5), cursor.getString(4))
        val category = if (cursor.columnCount > 10 && !cursor.isNull(10)) cursor.getString(10).orEmpty() else ""
        val langsRaw = if (cursor.columnCount > 11 && !cursor.isNull(11)) cursor.getString(11) else "[]"
        val detectedLanguages = runCatching {
            val arr = JSONArray(langsRaw ?: "[]")
            (0 until arr.length()).map { arr.optString(it, "").trim() }.filter { it.isNotEmpty() }.distinct()
        }.getOrDefault(emptyList())
        val extractedTextMarkdown = if (cursor.columnCount > 12 && !cursor.isNull(12)) {
            cursor.getString(12)?.takeIf { it.isNotBlank() }
        } else null
        return AiMediaAnalysis(
            mediaUri = cursor.getString(0),
            title = cursor.getString(1) ?: "",
            description = cursor.getString(2) ?: "",
            tags = tags,
            suggestedCollection = collections.firstOrNull().orEmpty(),
            suggestedCollections = collections,
            modelUsed = cursor.getString(6) ?: "",
            analyzedAtMillis = cursor.getLong(7),
            status = cursor.getString(8) ?: AiMediaAnalysis.STATUS_COMPLETED,
            errorMessage = cursor.getString(9),
            category = category,
            detectedLanguages = detectedLanguages,
            extractedTextMarkdown = extractedTextMarkdown
        )
    }

    companion object {
        private const val DB_NAME = "emre_ai_metadata.db"
        private const val DB_VERSION = 7
        private const val TABLE_ANALYSIS = "ai_media_analysis"

        @Volatile
        private var sharedInstance: AiMetadataStore? = null
        @Volatile
        private var sharedAppContext: Context? = null

        fun getInstance(context: Context): AiMetadataStore {
            val appCtx = context.applicationContext
            val existing = sharedInstance
            if (existing != null && sharedAppContext === appCtx) return existing
            return synchronized(this) {
                val current = sharedInstance
                if (current != null && sharedAppContext === appCtx) {
                    current
                } else {
                    current?.let { runCatching { it.close() } }
                    AiMetadataStore(appCtx).also {
                        sharedInstance = it
                        sharedAppContext = appCtx
                    }
                }
            }
        }
    }
}
