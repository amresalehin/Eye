package com.amresalehin.emregallery.ocr

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.util.Locale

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
    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        runCatching { db.rawQuery("PRAGMA busy_timeout = 5000", null).use { it.moveToFirst() } }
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

    fun readForMedia(mediaUri: String): List<OcrLanguageResult> = synchronized(DATABASE_LOCK) {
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
        results
    }

    /** Atomically upserts only the supplied engine/model/language records. */
    fun upsert(mediaUri: String, results: List<OcrLanguageResult>) {
        if (results.isEmpty()) return
        synchronized(DATABASE_LOCK) {
            val db = writableDatabase
            db.beginTransaction()
            try {
                writeResults(db, mediaUri, results, ignoreExisting = false)
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
    }

    /** Imports old per-image cache files without overwriting newer database records. */
    fun importIfAbsent(mediaUri: String, results: List<OcrLanguageResult>) {
        if (results.isEmpty()) return
        synchronized(DATABASE_LOCK) {
            val db = writableDatabase
            db.beginTransaction()
            try {
                writeResults(db, mediaUri, results, ignoreExisting = true)
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
    }

    /**
     * Deletes only the requested OCR partition and returns its affected media URIs.
     * Other engines, models, and languages are never touched.
     */
    fun deleteSelection(
        engineId: String,
        modelId: String,
        languageCodes: Collection<String>
    ): Pair<Int, Set<String>> = synchronized(DATABASE_LOCK) {
        val languages = languageCodes.map(::normalize).filter { it.isNotEmpty() }.distinct()
        if (languages.isEmpty()) return@synchronized 0 to emptySet()

        val placeholders = languages.joinToString(",") { "?" }
        val normalizedEngine = normalize(engineId)
        val normalizedModel = normalize(modelId)
        val selection = "engine_id = ? AND model_id = ? AND language_code IN ($placeholders)"
        val selectionArgs = arrayOf(normalizedEngine, normalizedModel, *languages.toTypedArray())
        val db = writableDatabase
        db.beginTransaction()
        try {
            val affectedUris = LinkedHashSet<String>()
            db.rawQuery(
                "SELECT DISTINCT media_uri FROM ocr_results WHERE $selection",
                selectionArgs
            ).use { cursor ->
                while (cursor.moveToNext()) affectedUris += cursor.getString(0)
            }
            val deleted = db.delete("ocr_results", selection, selectionArgs)
            db.setTransactionSuccessful()
            deleted to affectedUris
        } finally {
            db.endTransaction()
        }
    }

    /** Removes all OCR result records for the given deleted media URIs. */
    fun deleteBatch(uris: Collection<String>): Int = synchronized(DATABASE_LOCK) {
        val distinct = uris.asSequence().map { it.trim() }.filter { it.isNotEmpty() }.distinct().toList()
        if (distinct.isEmpty()) return@synchronized 0
        val db = writableDatabase
        var totalDeleted = 0
        db.beginTransaction()
        try {
            distinct.chunked(500).forEach { chunk ->
                val placeholders = chunk.joinToString(",") { "?" }
                totalDeleted += db.delete("ocr_results", "media_uri IN ($placeholders)", chunk.toTypedArray())
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        totalDeleted
    }

    /** Removes every OCR result record. Legacy cache files are handled by the caller. */
    fun clearAll(): Int = synchronized(DATABASE_LOCK) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val mediaCount = db.rawQuery(
                "SELECT COUNT(DISTINCT media_uri) FROM ocr_results",
                null
            ).use { if (it.moveToFirst()) it.getInt(0) else 0 }
            db.delete("ocr_results", null, null)
            db.setTransactionSuccessful()
            mediaCount
        } finally {
            db.endTransaction()
        }
    }

    fun cachedMediaCount(): Int = synchronized(DATABASE_LOCK) {
        readableDatabase.rawQuery(
            "SELECT COUNT(DISTINCT media_uri) FROM ocr_results",
            null
        ).use { if (it.moveToFirst()) it.getInt(0) else 0 }
    }

    /** Media that already have SUCCESS/EMPTY results for every requested language of one engine/model. */
    fun mediaUrisForSelection(engineId: String, modelId: String, languageCodes: Collection<String>): Set<String> =
        synchronized(DATABASE_LOCK) {
            val codes = languageCodes.map { it.lowercase() }.distinct()
            if (codes.isEmpty()) return emptySet()
            val placeholders = codes.joinToString(",") { "?" }
            val args = arrayOf(engineId.lowercase(), modelId.lowercase(), *codes.toTypedArray())
            val uris = HashSet<String>()
            readableDatabase.rawQuery(
                "SELECT media_uri FROM ocr_results WHERE lower(engine_id)=? AND lower(model_id)=? " +
                    "AND lower(language_code) IN ($placeholders) AND status IN ('SUCCESS','EMPTY') " +
                    "GROUP BY media_uri HAVING COUNT(DISTINCT lower(language_code)) = ${codes.size}",
                args
            ).use { c -> while (c.moveToNext()) uris.add(c.getString(0)) }
            uris
        }

    fun cachedMediaUris(): Set<String> = synchronized(DATABASE_LOCK) {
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
        val baseTimestamp = System.currentTimeMillis() * 1000L
        results.forEachIndexed { index, result ->
            val encodedBoxes = OcrTextBoxCodec.encode(result.boxes)
            val values = ContentValues().apply {
                put("media_uri", mediaUri)
                put("engine_id", normalize(result.engine))
                put("model_id", normalize(result.modelId))
                put("language_code", normalize(result.languageCode))
                put("language_name", result.languageName)
                put("status", result.status.name)
                put("recognized_text", result.text)
                if (result.errorMessage == null) putNull("error_message")
                else put("error_message", result.errorMessage)
                put("updated_at", baseTimestamp + index)
                if (encodedBoxes == null) putNull("boxes_json")
                else put("boxes_json", encodedBoxes)
            }
            db.insertWithOnConflict("ocr_results", null, values, conflict)
        }
    }

    private fun normalize(value: String): String = value.trim().lowercase(Locale.ROOT)

    companion object {
        private const val DATABASE_NAME = "ocr_results.db"
        private const val DATABASE_VERSION = 2
        private val DATABASE_LOCK = Any()

        @Volatile
        private var instance: OcrResultStore? = null

        fun get(context: Context): OcrResultStore =
            instance ?: synchronized(DATABASE_LOCK) {
                instance ?: OcrResultStore(context.applicationContext).also { instance = it }
            }

        fun resetInstanceForRestore() {
            synchronized(DATABASE_LOCK) {
                instance?.let { runCatching { it.close() } }
                instance = null
            }
        }
    }
}
