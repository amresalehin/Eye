package com.amresalehin.emre.ai.ocr

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.util.LruCache
import java.util.Locale
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

/**
 * Durable OCR result store.
 *
 * Each result is isolated by media URI, engine, model, and language. Re-running one
 * recognizer only replaces that recognizer's record; outputs from other recognizers
 * and language models remain intact.
 */
internal class OcrResultStore(
    context: Context,
    databaseName: String = DATABASE_NAME
) : SQLiteOpenHelper(
    context.applicationContext,
    databaseName,
    null,
    DATABASE_VERSION
) {
    private val readCache = LruCache<String, List<OcrLanguageResult>>(256)
    private val rwLock = ReentrantReadWriteLock()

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
            CREATE TABLE ocr_results (
                media_uri TEXT NOT NULL,
                engine_id TEXT NOT NULL,
                model_id TEXT NOT NULL DEFAULT '',
                language_code TEXT NOT NULL,
                language_name TEXT NOT NULL,
                status TEXT NOT NULL,
                recognized_text TEXT NOT NULL DEFAULT '',
                error_message TEXT,
                updated_at INTEGER NOT NULL,
                boxes_json TEXT,
                retry_count INTEGER NOT NULL DEFAULT 0,
                last_failed_at INTEGER NOT NULL DEFAULT 0,
                PRIMARY KEY(media_uri, engine_id, model_id, language_code)
            )
            """.trimIndent()
        )
        db.execSQL(
            "CREATE INDEX idx_ocr_results_engine_model_language " +
                "ON ocr_results(engine_id, model_id, language_code)"
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            if (!hasColumn(db, "ocr_results", "boxes_json")) {
                db.execSQL("ALTER TABLE ocr_results ADD COLUMN boxes_json TEXT")
            }
        }
        if (oldVersion < 3) {
            if (!hasColumn(db, "ocr_results", "retry_count")) {
                db.execSQL("ALTER TABLE ocr_results ADD COLUMN retry_count INTEGER NOT NULL DEFAULT 0")
            }
            if (!hasColumn(db, "ocr_results", "last_failed_at")) {
                db.execSQL("ALTER TABLE ocr_results ADD COLUMN last_failed_at INTEGER NOT NULL DEFAULT 0")
            }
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

    fun readForMedia(mediaUri: String): List<OcrLanguageResult> = rwLock.read {
        readCache.get(mediaUri)?.let { return@read it }
        val results = ArrayList<OcrLanguageResult>()
        readableDatabase.rawQuery(
            """
            SELECT language_code, language_name, engine_id, model_id,
                   status, recognized_text, error_message, boxes_json
            FROM ocr_results
            WHERE media_uri = ?
            ORDER BY updated_at ASC, rowid ASC
            """.trimIndent(),
            arrayOf(mediaUri)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val status = runCatching {
                    OcrResultStatus.valueOf(cursor.getString(4))
                }.getOrDefault(OcrResultStatus.FAILED)
                val boxesJson = if (cursor.isNull(7)) null else cursor.getString(7)
                results += OcrLanguageResult(
                    languageCode = cursor.getString(0),
                    languageName = cursor.getString(1),
                    engine = cursor.getString(2),
                    modelId = cursor.getString(3),
                    status = status,
                    text = cursor.getString(5).orEmpty(),
                    errorMessage = if (cursor.isNull(6)) null else cursor.getString(6),
                    boxes = OcrTextBoxCodec.decode(boxesJson)
                )
            }
        }
        val immutable = results.toList()
        readCache.put(mediaUri, immutable)
        immutable
    }

    /** Atomically upserts only the supplied engine/model/language records. */
    fun upsert(mediaUri: String, results: List<OcrLanguageResult>) {
        if (results.isEmpty()) return
        rwLock.write {
            val db = writableDatabase
            var committed = false
            db.beginTransaction()
            try {
                writeResults(db, mediaUri, results, ignoreExisting = false)
                db.setTransactionSuccessful()
                committed = true
            } finally {
                db.endTransaction()
            }
            if (committed) {
                readCache.remove(mediaUri)
            }
        }
        OcrSyncEvents.notifyDataChanged(mediaUri)
    }

    /**
     * Atomically upserts multiple media items' OCR results inside one SQLite transaction
     * and emits a single bulk sync notification.
     */
    fun upsertBatch(entries: List<Pair<String, List<OcrLanguageResult>>>) {
        if (entries.isEmpty()) return
        val nonEmpty = entries.filter { it.second.isNotEmpty() }
        if (nonEmpty.isEmpty()) return
        rwLock.write {
            val db = writableDatabase
            var committed = false
            db.beginTransaction()
            try {
                for ((mediaUri, results) in nonEmpty) {
                    writeResults(db, mediaUri, results, ignoreExisting = false)
                }
                db.setTransactionSuccessful()
                committed = true
            } finally {
                db.endTransaction()
            }
            if (committed) {
                for ((mediaUri, _) in nonEmpty) {
                    readCache.remove(mediaUri)
                }
            }
        }
        if (nonEmpty.size == 1) {
            OcrSyncEvents.notifyDataChanged(nonEmpty[0].first)
        } else {
            OcrSyncEvents.notifyBulkDataChanged()
        }
    }

    /**
     * Reads all non-blank SUCCESS OCR text across the database in one streaming scan,
     * eliminating N+1 per-item queries during semantic knowledge indexing.
     */
    fun readAllMergedTextMap(): Map<String, String> = rwLock.read {
        val builders = HashMap<String, StringBuilder>()
        readableDatabase.rawQuery(
            "SELECT media_uri, recognized_text FROM ocr_results WHERE status = 'SUCCESS' AND TRIM(recognized_text) != '' ORDER BY media_uri ASC, updated_at ASC, rowid ASC",
            null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val uri = cursor.getString(0) ?: continue
                val txt = cursor.getString(1)?.trim() ?: continue
                if (txt.isEmpty()) continue
                val sb = builders.getOrPut(uri) { StringBuilder(txt.length) }
                if (sb.isNotEmpty()) sb.append("\n\n")
                sb.append(txt)
            }
        }
        val out = HashMap<String, String>(builders.size)
        for ((uri, sb) in builders) {
            out[uri] = sb.toString()
        }
        out
    }

    /**
     * Reads preferred OCR text per media URI in one scan: prefers AI-enriched (`ai_ocr_enrichment`)
     * cleaned text when present, falling back to merged raw OCR text.
     */
    fun readAllPreferredTextMap(): Map<String, String> = rwLock.read {
        val enriched = HashMap<String, String>()
        val rawBuilders = HashMap<String, StringBuilder>()
        readableDatabase.rawQuery(
            "SELECT media_uri, engine_id, recognized_text FROM ocr_results WHERE status = 'SUCCESS' AND TRIM(recognized_text) != '' ORDER BY media_uri ASC, updated_at ASC, rowid ASC",
            null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val uri = cursor.getString(0) ?: continue
                val engineId = cursor.getString(1).orEmpty()
                val txt = cursor.getString(2)?.trim() ?: continue
                if (txt.isEmpty()) continue
                if (engineId.equals("ai_ocr_enrichment", ignoreCase = true)) {
                    enriched[uri] = txt
                } else {
                    val sb = rawBuilders.getOrPut(uri) { StringBuilder(txt.length) }
                    if (sb.isNotEmpty()) sb.append("\n\n")
                    sb.append(txt)
                }
            }
        }
        val out = HashMap<String, String>(rawBuilders.size + enriched.size)
        for ((uri, sb) in rawBuilders) {
            out[uri] = sb.toString()
        }
        for ((uri, txt) in enriched) {
            out[uri] = txt
        }
        out
    }

    /**
     * Fast, zero-RAM-text count of `(totalEligible, enrichedEligible)` media URIs for Fix OCR.
     * Never reads `recognized_text` into a CursorWindow and never runs a temp-table `ORDER BY`,
     * preventing CursorWindow overflow or OOM on large OCR libraries.
     */
    fun countEnrichmentProgress(): Pair<Int, Int> = rwLock.read {
        val eligibleUris = HashSet<String>()
        readableDatabase.rawQuery(
            "SELECT DISTINCT media_uri FROM ocr_results " +
                "WHERE LOWER(COALESCE(engine_id, '')) != 'ai_ocr_enrichment' " +
                "AND UPPER(COALESCE(status, '')) = 'SUCCESS' " +
                "AND LENGTH(TRIM(recognized_text)) > 0",
            null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                cursor.getString(0)?.takeIf { it.isNotBlank() }?.let { eligibleUris.add(it) }
            }
        }
        if (eligibleUris.isEmpty()) return@read 0 to 0
        var enrichedCount = 0
        readableDatabase.rawQuery(
            "SELECT DISTINCT media_uri FROM ocr_results " +
                "WHERE LOWER(COALESCE(engine_id, '')) = 'ai_ocr_enrichment' " +
                "AND LOWER(COALESCE(language_code, '')) = 'enriched' " +
                "AND UPPER(COALESCE(status, '')) IN ('SUCCESS', 'EMPTY')",
            null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val uri = cursor.getString(0) ?: continue
                if (uri in eligibleUris) enrichedCount++
            }
        }
        eligibleUris.size to enrichedCount
    }

    /**
     * Returns all distinct media URIs that have non-blank raw OCR text eligible for Fix OCR,
     * without loading `recognized_text` blobs into memory.
     */
    fun readRawOcrMediaUrisForEnrichment(): List<String> = rwLock.read {
        val uris = ArrayList<String>()
        readableDatabase.rawQuery(
            "SELECT DISTINCT media_uri FROM ocr_results " +
                "WHERE LOWER(COALESCE(engine_id, '')) != 'ai_ocr_enrichment' " +
                "AND UPPER(COALESCE(status, '')) = 'SUCCESS' " +
                "AND LENGTH(TRIM(recognized_text)) > 0 " +
                "ORDER BY media_uri ASC",
            null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                cursor.getString(0)?.takeIf { it.isNotBlank() }?.let { uris.add(it) }
            }
        }
        uris
    }

    /**
     * Reads merged raw non-enrichment SUCCESS OCR text for a single [mediaUri] via the primary key index.
     */
    fun readRawOcrTextForMedia(mediaUri: String): String = rwLock.read {
        val sb = StringBuilder()
        readableDatabase.rawQuery(
            "SELECT recognized_text FROM ocr_results " +
                "WHERE media_uri = ? " +
                "AND LOWER(COALESCE(engine_id, '')) != 'ai_ocr_enrichment' " +
                "AND UPPER(COALESCE(status, '')) = 'SUCCESS' " +
                "AND LENGTH(TRIM(recognized_text)) > 0 " +
                "ORDER BY updated_at ASC, rowid ASC",
            arrayOf(mediaUri)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val txt = cursor.getString(0)?.trim() ?: continue
                if (txt.isEmpty()) continue
                if (sb.isNotEmpty()) sb.append("\n\n")
                sb.append(txt)
            }
        }
        sb.toString()
    }

    /**
     * Reads all non-blank SUCCESS raw OCR text (excluding `ai_ocr_enrichment` rows)
     * safely per-URI so huge text blobs never overflow Android's 2MB CursorWindow.
     */
    fun readRawOcrTextMapForEnrichment(): Map<String, String> = rwLock.read {
        val uris = readRawOcrMediaUrisForEnrichment()
        val out = LinkedHashMap<String, String>(uris.size)
        for (uri in uris) {
            val txt = runCatching { readRawOcrTextForMedia(uri) }.getOrDefault("")
            if (txt.isNotBlank()) {
                out[uri] = txt
            }
        }
        out
    }

    /** Media URIs that already have a completed AI OCR enrichment record (SUCCESS or EMPTY). */
    fun enrichedMediaUris(): Set<String> = rwLock.read {
        val uris = HashSet<String>()
        readableDatabase.rawQuery(
            "SELECT DISTINCT media_uri FROM ocr_results " +
                "WHERE LOWER(COALESCE(engine_id, '')) = 'ai_ocr_enrichment' " +
                "AND LOWER(COALESCE(language_code, '')) = 'enriched' " +
                "AND UPPER(COALESCE(status, '')) IN ('SUCCESS', 'EMPTY')",
            null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                uris.add(cursor.getString(0))
            }
        }
        uris
    }

    /** Deletes only `ai_ocr_enrichment` rows, leaving all raw OCR text and bounding boxes untouched. */
    fun clearEnrichmentResults(): Pair<Int, Set<String>> = rwLock.write {
        val db = writableDatabase
        val affectedUris = LinkedHashSet<String>()
        var deleted = 0
        db.beginTransaction()
        try {
            db.rawQuery(
                "SELECT DISTINCT media_uri FROM ocr_results WHERE engine_id = 'ai_ocr_enrichment'",
                null
            ).use { cursor ->
                while (cursor.moveToNext()) affectedUris += cursor.getString(0)
            }
            deleted = db.delete("ocr_results", "engine_id = ?", arrayOf("ai_ocr_enrichment"))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        affectedUris.forEach { readCache.remove(it) }
        deleted to affectedUris
    }.also { (deleted, _) ->
        if (deleted > 0) OcrSyncEvents.notifyBulkDataChanged()
    }

    /** Imports old per-image cache files without overwriting newer database records. */
    fun importIfAbsent(mediaUri: String, results: List<OcrLanguageResult>) {
        if (results.isEmpty()) return
        rwLock.write {
            val db = writableDatabase
            var committed = false
            db.beginTransaction()
            try {
                writeResults(db, mediaUri, results, ignoreExisting = true)
                db.setTransactionSuccessful()
                committed = true
            } finally {
                db.endTransaction()
            }
            if (committed) {
                readCache.remove(mediaUri)
            }
        }
        OcrSyncEvents.notifyDataChanged(mediaUri)
    }

    /**
     * Deletes only the requested OCR partition and returns its affected media URIs.
     * Other engines, models, and languages are never touched.
     */
    fun deleteSelection(
        engineId: String,
        modelId: String,
        languageCodes: Collection<String>,
        mediaUris: Collection<String>? = null
    ): Pair<Int, Set<String>> = rwLock.write<Pair<Int, Set<String>>> {
        val languages = languageCodes.map(::normalize).filter { it.isNotEmpty() }.distinct()
        if (languages.isEmpty()) return@write 0 to emptySet<String>()
        val scopedUris = mediaUris
            ?.asSequence()
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?.distinct()
            ?.toList()
        if (mediaUris != null && scopedUris.isNullOrEmpty()) return@write 0 to emptySet<String>()

        val langPlaceholders = languages.joinToString(",") { "?" }
        val normalizedEngine = normalize(engineId)
        val normalizedModel = normalize(modelId)
        val baseSelection = "engine_id = ? AND model_id = ? AND language_code IN ($langPlaceholders)"
        val baseArgs = listOf(normalizedEngine, normalizedModel) + languages
        val db = writableDatabase
        db.beginTransaction()
        try {
            val affectedUris = LinkedHashSet<String>()
            var totalDeleted = 0
            if (scopedUris == null) {
                val args = baseArgs.toTypedArray()
                db.rawQuery(
                    "SELECT DISTINCT media_uri FROM ocr_results WHERE $baseSelection",
                    args
                ).use { cursor ->
                    while (cursor.moveToNext()) affectedUris += cursor.getString(0)
                }
                totalDeleted = db.delete("ocr_results", baseSelection, args)
            } else {
                val maxChunk = (900 - baseArgs.size).coerceIn(1, 400)
                scopedUris.chunked(maxChunk).forEach { chunk ->
                    val uriPlaceholders = chunk.joinToString(",") { "?" }
                    val selection = "$baseSelection AND media_uri IN ($uriPlaceholders)"
                    val args = (baseArgs + chunk).toTypedArray()
                    db.rawQuery(
                        "SELECT DISTINCT media_uri FROM ocr_results WHERE $selection",
                        args
                    ).use { cursor ->
                        while (cursor.moveToNext()) affectedUris += cursor.getString(0)
                    }
                    totalDeleted += db.delete("ocr_results", selection, args)
                }
            }
            db.setTransactionSuccessful()
            totalDeleted to affectedUris
        } finally {
            db.endTransaction()
        }.also { (_, affected) ->
            affected.forEach { readCache.remove(it) }
        }
    }.also { (deleted, _) ->
        if (deleted > 0) OcrSyncEvents.notifyBulkDataChanged()
    }

    /** Removes all OCR result records for the given deleted media URIs. */
    fun deleteBatch(uris: Collection<String>): Int = rwLock.write {
        val distinct = uris.asSequence().map { it.trim() }.filter { it.isNotEmpty() }.distinct().toList()
        if (distinct.isEmpty()) return@write 0
        val db = writableDatabase
        var totalDeleted = 0
        var committed = false
        db.beginTransaction()
        try {
            distinct.chunked(500).forEach { chunk ->
                val placeholders = chunk.joinToString(",") { "?" }
                totalDeleted += db.delete("ocr_results", "media_uri IN ($placeholders)", chunk.toTypedArray())
            }
            db.setTransactionSuccessful()
            committed = true
        } finally {
            db.endTransaction()
        }
        if (committed) {
            distinct.forEach { readCache.remove(it) }
        }
        totalDeleted
    }.also { deleted ->
        if (deleted > 0) OcrSyncEvents.notifyBulkDataChanged()
    }

    /** Removes every OCR result record. Legacy cache files are handled by the caller. */
    fun clearAll(): Int = rwLock.write {
        val db = writableDatabase
        var committed = false
        db.beginTransaction()
        try {
            val mediaCount = db.rawQuery(
                "SELECT COUNT(DISTINCT media_uri) FROM ocr_results",
                null
            ).use { if (it.moveToFirst()) it.getInt(0) else 0 }
            db.delete("ocr_results", null, null)
            db.setTransactionSuccessful()
            committed = true
            mediaCount
        } finally {
            db.endTransaction()
        }.also {
            if (committed) readCache.evictAll()
        }
    }.also {
        OcrSyncEvents.notifyBulkDataChanged()
    }

    fun cachedMediaCount(): Int = rwLock.read {
        readableDatabase.rawQuery(
            "SELECT COUNT(DISTINCT media_uri) FROM ocr_results",
            null
        ).use { if (it.moveToFirst()) it.getInt(0) else 0 }
    }

    /** Media that already have SUCCESS/EMPTY results for every requested language of one engine/model. */
    fun mediaUrisForSelection(engineId: String, modelId: String, languageCodes: Collection<String>): Set<String> =
        rwLock.read {
            val codes = languageCodes.map(::normalize).filter { it.isNotEmpty() }.distinct()
            if (codes.isEmpty()) return@read emptySet()
            val placeholders = codes.joinToString(",") { "?" }
            val args = arrayOf(normalize(engineId), normalize(modelId), *codes.toTypedArray())
            val uris = HashSet<String>()
            readableDatabase.rawQuery(
                "SELECT media_uri FROM ocr_results WHERE engine_id = ? AND model_id = ? " +
                    "AND language_code IN ($placeholders) AND status IN ('SUCCESS','EMPTY') " +
                    "GROUP BY media_uri HAVING COUNT(DISTINCT language_code) = ${codes.size}",
                args
            ).use { c -> while (c.moveToNext()) uris.add(c.getString(0)) }
            uris
        }

    /** Media that have at least one FAILED result for the requested engine/model/languages. */
    fun failedMediaUrisForSelection(engineId: String, modelId: String, languageCodes: Collection<String>): Set<String> =
        rwLock.read {
            val codes = languageCodes.map(::normalize).filter { it.isNotEmpty() }.distinct()
            if (codes.isEmpty()) return@read emptySet()
            val placeholders = codes.joinToString(",") { "?" }
            val args = arrayOf(normalize(engineId), normalize(modelId), *codes.toTypedArray())
            val uris = HashSet<String>()
            readableDatabase.rawQuery(
                "SELECT DISTINCT media_uri FROM ocr_results WHERE engine_id = ? AND model_id = ? " +
                    "AND language_code IN ($placeholders) AND status = 'FAILED'",
                args
            ).use { c -> while (c.moveToNext()) uris.add(c.getString(0)) }
            uris
        }

    /**
     * Media URIs whose FAILED records have hit [maxRetries] or are still within [cooldownMillis]
     * of their last failure, so background workers skip terminally unreadable files instead of
     * burning CPU/battery retrying them every run.
     */
    fun skippedFailedMediaUrisForSelection(
        engineId: String,
        modelId: String,
        languageCodes: Collection<String>,
        maxRetries: Int = DEFAULT_MAX_RETRIES,
        cooldownMillis: Long = DEFAULT_RETRY_COOLDOWN_MS,
        nowMillis: Long = System.currentTimeMillis()
    ): Set<String> = rwLock.read {
        val codes = languageCodes.map(::normalize).filter { it.isNotEmpty() }.distinct()
        if (codes.isEmpty()) return@read emptySet()
        val placeholders = codes.joinToString(",") { "?" }
        val cutoffMillis = (nowMillis - cooldownMillis).coerceAtLeast(0L)
        val args = arrayOf(
            normalize(engineId),
            normalize(modelId),
            *codes.toTypedArray(),
            maxRetries.toString(),
            cutoffMillis.toString()
        )
        val uris = HashSet<String>()
        readableDatabase.rawQuery(
            "SELECT DISTINCT media_uri FROM ocr_results WHERE engine_id = ? AND model_id = ? " +
                "AND language_code IN ($placeholders) AND status = 'FAILED' " +
                "AND (retry_count >= ? OR last_failed_at > ?)",
            args
        ).use { c -> while (c.moveToNext()) uris.add(c.getString(0)) }
        uris
    }

    /** Bulk set of media URIs that have at least one non-blank SUCCESS OCR text result. */
    fun mediaUrisWithText(): Set<String> = rwLock.read {
        val uris = HashSet<String>()
        readableDatabase.rawQuery(
            "SELECT DISTINCT media_uri FROM ocr_results WHERE status = 'SUCCESS' AND TRIM(recognized_text) != ''",
            null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                uris.add(cursor.getString(0))
            }
        }
        uris
    }

    fun cachedMediaUris(): Set<String> = rwLock.read {
        val uris = HashSet<String>()
        readableDatabase.rawQuery(
            "SELECT DISTINCT media_uri FROM ocr_results",
            null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                uris.add(cursor.getString(0))
            }
        }
        uris
    }

    private fun writeResults(
        db: SQLiteDatabase,
        mediaUri: String,
        results: List<OcrLanguageResult>,
        ignoreExisting: Boolean
    ) {
        val conflict = if (ignoreExisting) {
            SQLiteDatabase.CONFLICT_IGNORE
        } else {
            SQLiteDatabase.CONFLICT_REPLACE
        }
        val nowMillis = System.currentTimeMillis()
        val baseTimestamp = nowMillis * 1000L
        results.forEachIndexed { index, result ->
            val normEngine = normalize(result.engine)
            val normModel = normalize(result.modelId)
            val normLang = normalize(result.languageCode)
            val prevRetryCount = if (result.status == OcrResultStatus.FAILED && !ignoreExisting) {
                db.rawQuery(
                    "SELECT retry_count FROM ocr_results WHERE media_uri = ? AND engine_id = ? AND model_id = ? AND language_code = ?",
                    arrayOf(mediaUri, normEngine, normModel, normLang)
                ).use { cursor ->
                    if (cursor.moveToFirst()) cursor.getInt(0) else 0
                }
            } else {
                0
            }
            val encodedBoxes = OcrTextBoxCodec.encode(result.boxes)
            val values = ContentValues().apply {
                put("media_uri", mediaUri)
                put("engine_id", normEngine)
                put("model_id", normModel)
                put("language_code", normLang)
                put("language_name", result.languageName)
                put("status", result.status.name)
                put("recognized_text", result.text)
                if (result.errorMessage == null) putNull("error_message")
                else put("error_message", result.errorMessage)
                put("updated_at", baseTimestamp + index)
                if (encodedBoxes == null) putNull("boxes_json")
                else put("boxes_json", encodedBoxes)
                if (result.status == OcrResultStatus.FAILED) {
                    put("retry_count", prevRetryCount + 1)
                    put("last_failed_at", nowMillis)
                } else {
                    put("retry_count", 0)
                    put("last_failed_at", 0L)
                }
            }
            db.insertWithOnConflict("ocr_results", null, values, conflict)
        }
    }

    private fun normalize(value: String): String = value.trim().lowercase(Locale.ROOT)

    companion object {
        private const val DATABASE_NAME = "ocr_results.db"
        private const val DATABASE_VERSION = 3
        const val DEFAULT_MAX_RETRIES = 3
        const val DEFAULT_RETRY_COOLDOWN_MS = 6L * 60L * 60L * 1000L
        private val DATABASE_LOCK = Any()

        @Volatile
        private var instance: OcrResultStore? = null

        fun get(context: Context): OcrResultStore =
            instance ?: synchronized(DATABASE_LOCK) {
                instance ?: OcrResultStore(context.applicationContext).also { instance = it }
            }

        fun resetInstanceForRestore() {
            synchronized(DATABASE_LOCK) {
                instance?.let {
                    it.readCache.evictAll()
                    runCatching { it.close() }
                }
                instance = null
            }
            OcrSyncEvents.notifyBulkDataChanged()
        }
    }
}
