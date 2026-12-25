package com.amresalehin.emregallery.core.catalog

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.database.sqlite.SQLiteStatement
import android.net.Uri
import android.util.Log

internal data class MediaCatalogVolumeState(
    val version: String,
    val generation: Long?
)

/**
 * Aves-style persistent media catalogue backed by indexed SQLite rows.
 *
 * The database is the source of truth for known MediaStore entries. It avoids serializing and
 * reparsing one large binary snapshot at every launch and gives refreshes a durable generation
 * checkpoint so only changed MediaStore records need metadata resolution.
 */
class MediaCatalogDatabase(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DATABASE_NAME, null, DATABASE_VERSION) {

    init {
        runCatching { setWriteAheadLoggingEnabled(true) }
    }

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        runCatching { db.enableWriteAheadLogging() }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE media_catalog (
                uri TEXT PRIMARY KEY NOT NULL,
                id INTEGER NOT NULL,
                volume_name TEXT NOT NULL,
                name TEXT NOT NULL,
                mime_type TEXT,
                date_added_seconds INTEGER NOT NULL,
                raw_date_taken_millis INTEGER,
                capture_date_millis INTEGER NOT NULL,
                size_bytes INTEGER NOT NULL,
                width INTEGER NOT NULL,
                height INTEGER NOT NULL,
                relative_path TEXT NOT NULL,
                is_video INTEGER NOT NULL,
                duration_millis INTEGER NOT NULL,
                is_trashed INTEGER NOT NULL,
                orientation_degrees INTEGER NOT NULL,
                date_modified_seconds INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX media_catalog_capture_date ON media_catalog(capture_date_millis DESC, id DESC)")
        db.execSQL("CREATE INDEX media_catalog_date_added ON media_catalog(date_added_seconds DESC, id DESC)")
        db.execSQL("CREATE INDEX media_catalog_name ON media_catalog(name COLLATE NOCASE, id)")
        db.execSQL("CREATE INDEX media_catalog_size ON media_catalog(size_bytes, id)")
        db.execSQL("CREATE INDEX media_catalog_folder ON media_catalog(volume_name, relative_path)")
        db.execSQL(
            """
            CREATE TABLE media_sync_state (
                volume_name TEXT PRIMARY KEY NOT NULL,
                media_store_version TEXT NOT NULL,
                generation INTEGER
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE media_scan_seen (
                volume_name TEXT NOT NULL,
                uri TEXT NOT NULL,
                PRIMARY KEY(volume_name, uri)
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Version 1 is the first SQLite-backed catalogue. An older binary cache, when present,
        // is migrated by GalleryMediaLoader before the MediaStore generation scan.
        db.execSQL("DROP TABLE IF EXISTS media_catalog")
        db.execSQL("DROP TABLE IF EXISTS media_sync_state")
        db.execSQL("DROP TABLE IF EXISTS media_scan_seen")
        onCreate(db)
    }

    fun loadRecent(limit: Int = 90): List<MediaItem> {
        val sql = """
            SELECT id, uri, name, mime_type, date_added_seconds, capture_date_millis,
                   raw_date_taken_millis, size_bytes, width, height, relative_path, is_video,
                   duration_millis, is_trashed, orientation_degrees, date_modified_seconds
            FROM media_catalog
            ORDER BY capture_date_millis DESC, id DESC, uri ASC
            LIMIT ?
        """.trimIndent()
        return readableDatabase.rawQuery(sql, arrayOf(limit.coerceAtLeast(1).toString())).use { cursor ->
            val rows = ArrayList<MediaItem>(cursor.count.coerceAtLeast(0))
            while (cursor.moveToNext()) rows.add(cursor.toMediaItem())
            rows
        }
    }

    fun loadAll(): List<MediaItem> {
        val sql = """
            SELECT id, uri, name, mime_type, date_added_seconds, capture_date_millis,
                   raw_date_taken_millis, size_bytes, width, height, relative_path, is_video,
                   duration_millis, is_trashed, orientation_degrees, date_modified_seconds
            FROM media_catalog
            ORDER BY capture_date_millis DESC, id DESC, uri ASC
        """.trimIndent()
        return readableDatabase.rawQuery(sql, null).use { cursor ->
            val rows = ArrayList<MediaItem>(cursor.count.coerceAtLeast(0))
            while (cursor.moveToNext()) rows.add(cursor.toMediaItem())
            rows
        }
    }

    internal fun loadVolumeState(volumeName: String): MediaCatalogVolumeState? =
        readableDatabase.rawQuery(
            "SELECT media_store_version, generation FROM media_sync_state WHERE volume_name = ?",
            arrayOf(volumeName)
        ).use { cursor ->
            if (!cursor.moveToFirst()) null else MediaCatalogVolumeState(
                version = cursor.getString(0),
                generation = if (cursor.isNull(1)) null else cursor.getLong(1)
            )
        }

    fun seedLegacyCatalogIfEmpty(items: List<MediaItem>) {
        if (items.isEmpty() || readableDatabase.rawQuery("SELECT 1 FROM media_catalog LIMIT 1", null).use { it.moveToFirst() }) {
            return
        }
        val db = writableDatabase
        db.beginTransaction()
        try {
            val statement = db.compileStatement(UPSERT_SQL)
            items.forEach { item ->
                bindMediaItem(statement, item)
                statement.executeInsert()
            }
            statement.close()
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /**
     * Atomically applies a complete volume snapshot or an incremental delta.
     *
     * [seenUris] contains every currently supported image/video URI in this volume. For
     * incremental refreshes, it removes deleted rows without constructing a huge SQL IN clause.
     */
    fun applyVolumeScan(
        volumeName: String,
        version: String,
        generation: Long?,
        seenUris: Collection<String>,
        changedItems: List<MediaItem>,
        replaceVolume: Boolean
    ) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            if (replaceVolume) {
                db.delete("media_catalog", "volume_name = ?", arrayOf(volumeName))
            } else {
                db.delete("media_scan_seen", "volume_name = ?", arrayOf(volumeName))
                val seenInsert = db.compileStatement(
                    "INSERT OR IGNORE INTO media_scan_seen(volume_name, uri) VALUES (?, ?)"
                )
                try {
                    seenUris.forEach { uri ->
                        seenInsert.clearBindings()
                        seenInsert.bindString(1, volumeName)
                        seenInsert.bindString(2, uri)
                        seenInsert.executeInsert()
                    }
                } finally {
                    seenInsert.close()
                }
                db.execSQL(
                    """
                    DELETE FROM media_catalog
                    WHERE volume_name = ?
                      AND uri NOT IN (
                          SELECT uri FROM media_scan_seen WHERE volume_name = ?
                      )
                    """.trimIndent(),
                    arrayOf(volumeName, volumeName)
                )
            }

            val upsert = db.compileStatement(UPSERT_SQL)
            try {
                changedItems.forEach { item ->
                    upsert.clearBindings()
                    bindMediaItem(upsert, item)
                    upsert.executeInsert()
                }
            } finally {
                upsert.close()
            }

            db.execSQL(
                """
                INSERT OR REPLACE INTO media_sync_state(volume_name, media_store_version, generation)
                VALUES (?, ?, ?)
                """.trimIndent(),
                arrayOf<Any?>(volumeName, version, generation)
            )
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /**
     * Fast incremental update that deletes only the exact [removedUris] computed in memory
     * and upserts only [changedItems], avoiding rewriting tens of thousands of rows into
     * media_scan_seen on every pull-to-refresh.
     */
    fun applyVolumeDelta(
        volumeName: String,
        version: String,
        generation: Long?,
        removedUris: Collection<String>,
        changedItems: List<MediaItem>,
        replaceVolume: Boolean
    ) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            if (replaceVolume) {
                db.delete("media_catalog", "volume_name = ?", arrayOf(volumeName))
            } else if (removedUris.isNotEmpty()) {
                val removedList = if (removedUris is List<String>) removedUris else removedUris.toList()
                var offset = 0
                while (offset < removedList.size) {
                    val end = (offset + DELETE_BATCH_SIZE).coerceAtMost(removedList.size)
                    val batch = removedList.subList(offset, end)
                    val placeholders = batch.joinToString(",") { "?" }
                    val args = Array(batch.size + 1) { idx ->
                        if (idx == 0) volumeName else batch[idx - 1]
                    }
                    db.execSQL(
                        "DELETE FROM media_catalog WHERE volume_name = ? AND uri IN ($placeholders)",
                        args
                    )
                    offset = end
                }
            }

            if (changedItems.isNotEmpty()) {
                val upsert = db.compileStatement(UPSERT_SQL)
                try {
                    changedItems.forEach { item ->
                        upsert.clearBindings()
                        bindMediaItem(upsert, item)
                        upsert.executeInsert()
                    }
                } finally {
                    upsert.close()
                }
            }

            db.execSQL(
                """
                INSERT OR REPLACE INTO media_sync_state(volume_name, media_store_version, generation)
                VALUES (?, ?, ?)
                """.trimIndent(),
                arrayOf<Any?>(volumeName, version, generation)
            )
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun volumeNamesInDatabase(): Set<String> =
        readableDatabase.rawQuery(
            "SELECT volume_name FROM media_catalog UNION SELECT volume_name FROM media_sync_state",
            null
        ).use { cursor ->
            buildSet { while (cursor.moveToNext()) add(cursor.getString(0)) }
        }

    private fun bindMediaItem(statement: SQLiteStatement, item: MediaItem) {
        val volumeName = Uri.parse(item.uri).pathSegments.firstOrNull()?.takeIf { it.isNotBlank() } ?: LEGACY_VOLUME
        statement.bindString(1, item.uri)
        statement.bindLong(2, item.id)
        statement.bindString(3, volumeName)
        statement.bindString(4, item.name)
        if (item.mimeType == null) statement.bindNull(5) else statement.bindString(5, item.mimeType)
        statement.bindLong(6, item.dateAddedSeconds)
        val rawDateTaken = item.mediaStoreDateTakenMillis
        if (rawDateTaken == null) statement.bindNull(7) else statement.bindLong(7, rawDateTaken)
        statement.bindLong(8, item.dateTakenMillis)
        statement.bindLong(9, item.sizeBytes)
        statement.bindLong(10, item.width.toLong())
        statement.bindLong(11, item.height.toLong())
        statement.bindString(12, item.relativePath)
        statement.bindLong(13, if (item.isVideo) 1L else 0L)
        statement.bindLong(14, item.durationMillis)
        statement.bindLong(15, if (item.isTrashed) 1L else 0L)
        statement.bindLong(16, item.orientationDegrees.toLong())
        statement.bindLong(17, item.dateModifiedSeconds)
    }

    private fun Cursor.toMediaItem(): MediaItem = MediaItem(
        id = getLong(0),
        uri = getString(1),
        name = getString(2),
        mimeType = if (isNull(3)) null else getString(3),
        dateAddedSeconds = getLong(4),
        dateTakenMillis = getLong(5),
        sizeBytes = getLong(7),
        width = getInt(8),
        height = getInt(9),
        relativePath = getString(10),
        isVideo = getInt(11) != 0,
        durationMillis = getLong(12),
        isTrashed = getInt(13) != 0,
        orientationDegrees = getInt(14),
        dateModifiedSeconds = getLong(15),
        mediaStoreDateTakenMillis = if (isNull(6)) null else getLong(6)
    )

    fun clearAll() {
        runCatching {
            val db = writableDatabase
            db.beginTransaction()
            try {
                db.delete("media_catalog", null, null)
                db.delete("media_sync_state", null, null)
                db.delete("media_scan_seen", null, null)
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
            db.execSQL("VACUUM")
            db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
        }
    }

    companion object {
        const val DATABASE_NAME = "media_catalog.db"

        fun clearPersistedCatalog(context: Context) {
            val appCtx = context.applicationContext
            val dbFile = appCtx.getDatabasePath(DATABASE_NAME)
            val walFile = java.io.File("${dbFile.path}-wal")
            val shmFile = java.io.File("${dbFile.path}-shm")
            if (!dbFile.exists() && !walFile.exists() && !shmFile.exists()) return
            MediaCatalogDatabase(appCtx).use { db ->
                db.clearAll()
            }
        }
        private const val DATABASE_VERSION = 1
        private const val LEGACY_VOLUME = "external"
        private const val TAG = "MediaCatalogDatabase"
        private const val DELETE_BATCH_SIZE = 400
        private const val UPSERT_SQL = """
            INSERT OR REPLACE INTO media_catalog(
                uri, id, volume_name, name, mime_type, date_added_seconds,
                raw_date_taken_millis, capture_date_millis, size_bytes, width, height,
                relative_path, is_video, duration_millis, is_trashed, orientation_degrees,
                date_modified_seconds
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
        """
    }
}
