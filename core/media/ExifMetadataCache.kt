package com.amresalehin.emregallery.core.media

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import com.amresalehin.emregallery.core.catalog.MediaItem

/**
 * Persistent WAL-mode SQLite cache for camera EXIF metadata so power-search
 * operators (`camera:`, `make:`, `model:`, `lens:`, `iso:`, `aperture:`,
 * `shutter:`, `focal:`, `flash:`, `software:`) stay fast across large libraries.
 */
class ExifMetadataCache(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION) {

    data class CachedExif(
        val mediaUri: String,
        val make: String = "",
        val model: String = "",
        val lens: String = "",
        val iso: Int? = null,
        val aperture: Double? = null,
        val shutterSeconds: Double? = null,
        val focalLengthMm: Double? = null,
        val focalLength35mm: Int? = null,
        val flashFired: Boolean? = null,
        val software: String = "",
        val whiteBalance: Int? = null,
        val hasExif: Boolean = false
    ) {
        val cameraDisplayName: String
            get() = when {
                make.isBlank() -> model
                model.isBlank() -> make
                model.startsWith(make, ignoreCase = true) -> model
                else -> "$make $model"
            }
    }

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.enableWriteAheadLogging()
        runCatching {
            db.rawQuery("PRAGMA busy_timeout = 5000", null).use { it.moveToFirst() }
            db.execSQL("PRAGMA synchronous = NORMAL")
        }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_EXIF (
                media_uri TEXT PRIMARY KEY NOT NULL,
                size_bytes INTEGER NOT NULL DEFAULT 0,
                date_modified INTEGER NOT NULL DEFAULT 0,
                make TEXT NOT NULL DEFAULT '',
                model TEXT NOT NULL DEFAULT '',
                lens TEXT NOT NULL DEFAULT '',
                iso INTEGER,
                aperture REAL,
                shutter_seconds REAL,
                focal_length_mm REAL,
                focal_length_35mm INTEGER,
                flash_fired INTEGER,
                software TEXT NOT NULL DEFAULT '',
                white_balance INTEGER,
                has_exif INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL("DROP TABLE IF EXISTS $TABLE_EXIF")
        onCreate(db)
    }

    fun loadAll(): Map<String, CachedExif> {
        val result = HashMap<String, CachedExif>()
        runCatching {
            readableDatabase.query(
                TABLE_EXIF,
                arrayOf(
                    "media_uri", "make", "model", "lens", "iso", "aperture",
                    "shutter_seconds", "focal_length_mm", "focal_length_35mm",
                    "flash_fired", "software", "white_balance", "has_exif"
                ),
                null, null, null, null, null
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val uri = cursor.getString(0)
                    result[uri] = CachedExif(
                        mediaUri = uri,
                        make = cursor.getString(1).orEmpty(),
                        model = cursor.getString(2).orEmpty(),
                        lens = cursor.getString(3).orEmpty(),
                        iso = if (cursor.isNull(4)) null else cursor.getInt(4),
                        aperture = if (cursor.isNull(5)) null else cursor.getDouble(5),
                        shutterSeconds = if (cursor.isNull(6)) null else cursor.getDouble(6),
                        focalLengthMm = if (cursor.isNull(7)) null else cursor.getDouble(7),
                        focalLength35mm = if (cursor.isNull(8)) null else cursor.getInt(8),
                        flashFired = if (cursor.isNull(9)) null else cursor.getInt(9) != 0,
                        software = cursor.getString(10).orEmpty(),
                        whiteBalance = if (cursor.isNull(11)) null else cursor.getInt(11),
                        hasExif = cursor.getInt(12) != 0
                    )
                }
            }
        }
        return result
    }

    fun clearAll() {
        runCatching {
            val db = writableDatabase
            db.delete(TABLE_EXIF, null, null)
            db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
            db.execSQL("VACUUM")
            db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
        }
    }

    fun deleteBatch(uris: Collection<String>) {
        if (uris.isEmpty()) return
        val distinct = uris.distinct()
        runCatching {
            val db = writableDatabase
            db.beginTransaction()
            try {
                distinct.chunked(500).forEach { chunk ->
                    val placeholders = chunk.joinToString(",") { "?" }
                    db.delete(TABLE_EXIF, "media_uri IN ($placeholders)", chunk.toTypedArray())
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
    }

    fun saveEntry(
        entry: CachedExif,
        sizeBytes: Long = 0L,
        dateModifiedSeconds: Long = 0L
    ) {
        val db = writableDatabase
        val values = toContentValues(entry, sizeBytes, dateModifiedSeconds)
        db.insertWithOnConflict(TABLE_EXIF, null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    /**
     * Scans only uncached or modified image items in [candidates] and persists their EXIF metadata.
     * Videos and GIFs are skipped quickly without touching disk.
     */
    fun scanMissing(context: Context, candidates: List<MediaItem>) {
        if (candidates.isEmpty()) return
        val existingSignatures = HashMap<String, Pair<Long, Long>>()
        runCatching {
            readableDatabase.query(
                TABLE_EXIF,
                arrayOf("media_uri", "size_bytes", "date_modified"),
                null, null, null, null, null
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    existingSignatures[cursor.getString(0)] = cursor.getLong(1) to cursor.getLong(2)
                }
            }
        }

        val toScan = candidates.filter { item ->
            if (item.isVideo || MediaClassifier.isGif(item)) return@filter false
            val sig = existingSignatures[item.uri]
            sig == null || sig.first != item.sizeBytes || sig.second != item.dateModifiedSeconds
        }
        if (toScan.isEmpty()) return

        val resolver = context.contentResolver
        val batch = ArrayList<Triple<CachedExif, Long, Long>>(minOf(toScan.size, 64))

        fun flushBatch() {
            if (batch.isEmpty()) return
            runCatching {
                val db = writableDatabase
                db.beginTransaction()
                try {
                    for ((entry, size, mod) in batch) {
                        db.insertWithOnConflict(
                            TABLE_EXIF,
                            null,
                            toContentValues(entry, size, mod),
                            SQLiteDatabase.CONFLICT_REPLACE
                        )
                    }
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
            }
            batch.clear()
        }

        for (item in toScan) {
            val extracted = extractExif(resolver, item.uri)
            batch.add(Triple(extracted, item.sizeBytes, item.dateModifiedSeconds))
            if (batch.size >= 64) {
                flushBatch()
            }
        }
        flushBatch()
    }

    private fun extractExif(
        resolver: android.content.ContentResolver,
        uriString: String
    ): CachedExif {
        return runCatching {
            val uri = Uri.parse(uriString)
            resolver.openInputStream(uri)?.use { stream ->
                val exif = ExifInterface(stream)
                parseExifInterface(uriString, exif)
            } ?: CachedExif(mediaUri = uriString, hasExif = false)
        }.getOrElse {
            CachedExif(mediaUri = uriString, hasExif = false)
        }
    }

    private fun parseExifInterface(uriString: String, exif: ExifInterface): CachedExif {
        val make = exif.getAttribute(ExifInterface.TAG_MAKE)?.trim().orEmpty()
        val model = exif.getAttribute(ExifInterface.TAG_MODEL)?.trim().orEmpty()
        val lens = exif.getAttribute(ExifInterface.TAG_LENS_MODEL)?.trim().orEmpty()
        val software = exif.getAttribute(ExifInterface.TAG_SOFTWARE)?.trim().orEmpty()

        val iso = exif.getAttributeInt(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, -1)
            .takeIf { it > 0 }
            ?: exif.getAttribute(ExifInterface.TAG_ISO_SPEED_RATINGS)
                ?.trim()
                ?.substringBefore(',')
                ?.toIntOrNull()
                ?.takeIf { it > 0 }

        val aperture = exif.getAttributeDouble(ExifInterface.TAG_F_NUMBER, -1.0)
            .takeIf { it > 0.0 }

        val shutterSeconds = exif.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, -1.0)
            .takeIf { it > 0.0 }

        val focalLengthMm = exif.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH, -1.0)
            .takeIf { it > 0.0 }

        val focalLength35mm = exif.getAttributeInt(ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, -1)
            .takeIf { it > 0 }

        val flashRaw = exif.getAttributeInt(ExifInterface.TAG_FLASH, -1)
        val flashFired = if (flashRaw >= 0) (flashRaw and 0x1) != 0 else null

        val whiteBalance = exif.getAttributeInt(ExifInterface.TAG_WHITE_BALANCE, -1)
            .takeIf { it >= 0 }

        val hasAny = make.isNotEmpty() || model.isNotEmpty() || lens.isNotEmpty() ||
            iso != null || aperture != null || shutterSeconds != null ||
            focalLengthMm != null || focalLength35mm != null || software.isNotEmpty()

        return CachedExif(
            mediaUri = uriString,
            make = make,
            model = model,
            lens = lens,
            iso = iso,
            aperture = aperture,
            shutterSeconds = shutterSeconds,
            focalLengthMm = focalLengthMm,
            focalLength35mm = focalLength35mm,
            flashFired = flashFired,
            software = software,
            whiteBalance = whiteBalance,
            hasExif = hasAny
        )
    }

    private fun toContentValues(
        entry: CachedExif,
        sizeBytes: Long,
        dateModifiedSeconds: Long
    ): ContentValues = ContentValues().apply {
        put("media_uri", entry.mediaUri)
        put("size_bytes", sizeBytes)
        put("date_modified", dateModifiedSeconds)
        put("make", entry.make)
        put("model", entry.model)
        put("lens", entry.lens)
        if (entry.iso != null) put("iso", entry.iso) else putNull("iso")
        if (entry.aperture != null) put("aperture", entry.aperture) else putNull("aperture")
        if (entry.shutterSeconds != null) put("shutter_seconds", entry.shutterSeconds) else putNull("shutter_seconds")
        if (entry.focalLengthMm != null) put("focal_length_mm", entry.focalLengthMm) else putNull("focal_length_mm")
        if (entry.focalLength35mm != null) put("focal_length_35mm", entry.focalLength35mm) else putNull("focal_length_35mm")
        if (entry.flashFired != null) put("flash_fired", if (entry.flashFired) 1 else 0) else putNull("flash_fired")
        put("software", entry.software)
        if (entry.whiteBalance != null) put("white_balance", entry.whiteBalance) else putNull("white_balance")
        put("has_exif", if (entry.hasExif) 1 else 0)
    }

    companion object {
        const val DB_NAME = "exif_metadata_cache.db"
        private const val DB_VERSION = 1
        private const val TABLE_EXIF = "exif_metadata"

        @Volatile
        private var instance: ExifMetadataCache? = null

        fun getInstance(context: Context): ExifMetadataCache =
            instance ?: synchronized(this) {
                instance ?: ExifMetadataCache(context.applicationContext).also { instance = it }
            }

        fun clearIfPresent(context: Context) {
            val appCtx = context.applicationContext
            val dbFile = appCtx.getDatabasePath(DB_NAME)
            val walFile = java.io.File("${dbFile.path}-wal")
            val shmFile = java.io.File("${dbFile.path}-shm")
            if (!dbFile.exists() && !walFile.exists() && !shmFile.exists()) return
            getInstance(appCtx).clearAll()
        }

        fun resetInstanceForRestore() {
            synchronized(this) {
                instance?.let { runCatching { it.close() } }
                instance = null
            }
        }
    }
}
