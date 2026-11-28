package com.amresalehin.emregallery.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.database.Cursor

internal data class MediaIndexSyncState(
    val volumeName: String,
    val version: String,
    val generation: Long,
    val permissionScope: String,
    val membershipAuditMillis: Long
)

internal data class MediaStoreMediaRecord(
    val item: MediaItem,
    val volumeName: String,
    val generationAdded: Long,
    val generationModified: Long
)

/**
 * Durable metadata index for MediaStore.
 *
 * The index stores only media metadata, never image or video bytes. Full-volume refreshes
 * are written to a staging table and become visible atomically after the provider cursor
 * completes successfully. Incremental updates are idempotent URI upserts.
 */
internal class MediaIndexStore(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DATABASE_NAME, null, DATABASE_VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE media_index (
                uri TEXT PRIMARY KEY NOT NULL,
                media_id INTEGER NOT NULL,
                volume_name TEXT NOT NULL,
                name TEXT NOT NULL,
                mime_type TEXT,
                date_added_seconds INTEGER NOT NULL,
                date_taken_millis INTEGER NOT NULL,
                size_bytes INTEGER NOT NULL,
                width INTEGER NOT NULL,
                height INTEGER NOT NULL,
                relative_path TEXT NOT NULL,
                is_video INTEGER NOT NULL,
                duration_millis INTEGER NOT NULL,
                is_trashed INTEGER NOT NULL,
                generation_added INTEGER NOT NULL,
                generation_modified INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX media_index_volume_idx ON media_index(volume_name)")
        db.execSQL("CREATE INDEX media_index_date_idx ON media_index(date_added_seconds DESC)")
        createSearchIndexes(db)
        db.execSQL(
            """
            CREATE TABLE media_index_sync_state (
                volume_name TEXT PRIMARY KEY NOT NULL,
                version TEXT NOT NULL,
                generation INTEGER NOT NULL,
                permission_scope TEXT NOT NULL,
                membership_audit_millis INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE media_index_staging (
                sync_token TEXT NOT NULL,
                uri TEXT NOT NULL,
                media_id INTEGER NOT NULL,
                volume_name TEXT NOT NULL,
                name TEXT NOT NULL,
                mime_type TEXT,
                date_added_seconds INTEGER NOT NULL,
                date_taken_millis INTEGER NOT NULL,
                size_bytes INTEGER NOT NULL,
                width INTEGER NOT NULL,
                height INTEGER NOT NULL,
                relative_path TEXT NOT NULL,
                is_video INTEGER NOT NULL,
                duration_millis INTEGER NOT NULL,
                is_trashed INTEGER NOT NULL,
                generation_added INTEGER NOT NULL,
                generation_modified INTEGER NOT NULL,
                PRIMARY KEY(sync_token, uri)
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            createSearchIndexes(db)
        }
    }

    private fun createSearchIndexes(db: SQLiteDatabase) {
        db.execSQL("CREATE INDEX IF NOT EXISTS media_index_name_idx ON media_index(name COLLATE NOCASE)")
        db.execSQL("CREATE INDEX IF NOT EXISTS media_index_path_idx ON media_index(relative_path COLLATE NOCASE)")
    }

    fun hasIndexedSnapshot(): Boolean {
        readableDatabase.rawQuery(
            "SELECT 1 FROM media_index_sync_state LIMIT 1",
            null
        ).use { return it.moveToFirst() }
    }

    fun loadAllMedia(): List<MediaItem> {
        val result = ArrayList<MediaItem>()
        readableDatabase.rawQuery(
            """
            SELECT media_id, uri, name, mime_type, date_added_seconds, date_taken_millis,
                   size_bytes, width, height, relative_path, is_video, duration_millis, is_trashed
            FROM media_index
            ORDER BY date_added_seconds DESC, media_id DESC
            """.trimIndent(),
            null
        ).use { cursor ->
            while (cursor.moveToNext()) result.add(cursor.toMediaItem())
        }
        return result
    }

    /**
     * Runs the filename and folder-path portion of a search directly against the durable
     * SQLite index. Rows in the full-sync staging table are included so search remains
     * complete while a first-time or recovery scan is still publishing batches.
     *
     * Returns null only before the media index has received any rows; callers can then use
     * their current in-memory snapshot as a startup/test fallback. An empty map is a valid
     * indexed result meaning that the query did not match indexed media.
     */
    fun searchMetadataMatchScores(query: String): Map<String, Int>? {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return emptyMap()

        val db = readableDatabase
        val hasIndexedRows = db.rawQuery(
            "SELECT 1 FROM media_index UNION ALL SELECT 1 FROM media_index_staging LIMIT 1",
            null
        ).use { it.moveToFirst() }
        if (!hasIndexedRows) return null

        val escaped = escapeLikePattern(trimmed)
        val prefixPattern = "$escaped%"
        val containsPattern = "%$escaped%"
        val matches = LinkedHashMap<String, Int>()

        db.rawQuery(
            """
            SELECT uri,
                   (CASE
                       WHEN name COLLATE NOCASE LIKE ? ESCAPE '\\' THEN 100
                       WHEN name COLLATE NOCASE LIKE ? ESCAPE '\\' THEN 60
                       ELSE 0
                    END)
                   + CASE
                       WHEN relative_path COLLATE NOCASE LIKE ? ESCAPE '\\' THEN 30
                       ELSE 0
                     END AS match_score
            FROM (
                SELECT uri, name, relative_path, is_trashed FROM media_index
                UNION ALL
                SELECT uri, name, relative_path, is_trashed FROM media_index_staging
            )
            WHERE is_trashed = 0
              AND (
                  name COLLATE NOCASE LIKE ? ESCAPE '\\'
                  OR relative_path COLLATE NOCASE LIKE ? ESCAPE '\\'
              )
            """.trimIndent(),
            arrayOf(prefixPattern, containsPattern, containsPattern, containsPattern, containsPattern)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val uri = cursor.getString(0)
                val score = cursor.getInt(1)
                val previous = matches[uri]
                if (previous == null || score > previous) matches[uri] = score
            }
        }
        return matches
    }

    private fun escapeLikePattern(value: String): String =
        value.replace("\\\\", "\\\\\\\\")
            .replace("%", "\\\\%")
            .replace("_", "\\\\_")

    fun getSyncState(volumeName: String): MediaIndexSyncState? =
        readableDatabase.rawQuery(
            """
            SELECT version, generation, permission_scope, membership_audit_millis
            FROM media_index_sync_state WHERE volume_name = ?
            """.trimIndent(),
            arrayOf(volumeName)
        ).use { cursor ->
            if (!cursor.moveToFirst()) return@use null
            MediaIndexSyncState(
                volumeName = volumeName,
                version = cursor.getString(0),
                generation = cursor.getLong(1),
                permissionScope = cursor.getString(2),
                membershipAuditMillis = cursor.getLong(3)
            )
        }

    fun stageFullSyncBatch(syncToken: String, records: List<MediaStoreMediaRecord>) {
        if (records.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            records.forEach { record ->
                db.insertWithOnConflict(
                    "media_index_staging",
                    null,
                    record.toStagingContentValues(syncToken),
                    SQLiteDatabase.CONFLICT_REPLACE
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun commitFullSync(
        volumeName: String,
        syncToken: String,
        version: String,
        generation: Long,
        permissionScope: String,
        auditMillis: Long
    ) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("media_index", "volume_name = ?", arrayOf(volumeName))
            db.execSQL(
                """
                INSERT OR REPLACE INTO media_index (
                    uri, media_id, volume_name, name, mime_type, date_added_seconds,
                    date_taken_millis, size_bytes, width, height, relative_path, is_video,
                    duration_millis, is_trashed, generation_added, generation_modified
                )
                SELECT uri, media_id, volume_name, name, mime_type, date_added_seconds,
                       date_taken_millis, size_bytes, width, height, relative_path, is_video,
                       duration_millis, is_trashed, generation_added, generation_modified
                FROM media_index_staging WHERE sync_token = ?
                """.trimIndent(),
                arrayOf(syncToken)
            )
            db.delete("media_index_staging", "sync_token = ?", arrayOf(syncToken))
            saveState(db, volumeName, version, generation, permissionScope, auditMillis)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun discardStagedSync(syncToken: String) {
        writableDatabase.delete("media_index_staging", "sync_token = ?", arrayOf(syncToken))
    }

    fun applyIncrementalBatch(records: List<MediaStoreMediaRecord>) {
        if (records.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            records.forEach { record ->
                db.insertWithOnConflict(
                    "media_index",
                    null,
                    record.toContentValues(),
                    SQLiteDatabase.CONFLICT_REPLACE
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun commitIncrementalSync(
        volumeName: String,
        version: String,
        generation: Long,
        permissionScope: String
    ) {
        val previousState = getSyncState(volumeName)
        val db = writableDatabase
        db.beginTransaction()
        try {
            saveState(
                db,
                volumeName,
                version,
                generation,
                permissionScope,
                previousState?.membershipAuditMillis ?: 0L
            )
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /**
     * Reconciles removals only when MediaStore reports a generation change, or during the
     * periodic integrity audit. The provider query for this operation requests IDs and media
     * type only, avoiding full metadata decoding for every item.
     */
    fun reconcileMembership(
        volumeName: String,
        presentUris: Set<String>,
        checkedAtMillis: Long
    ): List<String> {
        val previousState = getSyncState(volumeName)
        val db = writableDatabase
        val removed = ArrayList<String>()
        db.beginTransaction()
        try {
            db.rawQuery(
                "SELECT uri FROM media_index WHERE volume_name = ?",
                arrayOf(volumeName)
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val uri = cursor.getString(0)
                    if (uri !in presentUris) removed.add(uri)
                }
            }
            removed.forEach { uri ->
                db.delete(
                    "media_index",
                    "volume_name = ? AND uri = ?",
                    arrayOf(volumeName, uri)
                )
            }
            previousState?.let { state ->
                saveState(
                    db,
                    volumeName,
                    state.version,
                    state.generation,
                    state.permissionScope,
                    checkedAtMillis
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return removed
    }

    fun removeUnavailableVolumes(availableVolumes: Set<String>): List<String> {
        val db = writableDatabase
        val removed = ArrayList<String>()
        db.beginTransaction()
        try {
            val storedVolumes = mutableSetOf<String>()
            db.rawQuery("SELECT DISTINCT volume_name FROM media_index", null).use { cursor ->
                while (cursor.moveToNext()) storedVolumes.add(cursor.getString(0))
            }
            db.rawQuery("SELECT volume_name FROM media_index_sync_state", null).use { cursor ->
                while (cursor.moveToNext()) storedVolumes.add(cursor.getString(0))
            }
            (storedVolumes - availableVolumes).forEach { volume ->
                db.rawQuery(
                    "SELECT uri FROM media_index WHERE volume_name = ?",
                    arrayOf(volume)
                ).use { cursor ->
                    while (cursor.moveToNext()) removed.add(cursor.getString(0))
                }
                db.delete("media_index", "volume_name = ?", arrayOf(volume))
                db.delete("media_index_sync_state", "volume_name = ?", arrayOf(volume))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return removed
    }

    private fun saveState(
        db: SQLiteDatabase,
        volumeName: String,
        version: String,
        generation: Long,
        permissionScope: String,
        auditMillis: Long
    ) {
        val values = ContentValues().apply {
            put("volume_name", volumeName)
            put("version", version)
            put("generation", generation)
            put("permission_scope", permissionScope)
            put("membership_audit_millis", auditMillis)
        }
        db.insertWithOnConflict(
            "media_index_sync_state",
            null,
            values,
            SQLiteDatabase.CONFLICT_REPLACE
        )
    }

    private fun MediaStoreMediaRecord.toStagingContentValues(syncToken: String): ContentValues =
        toContentValues().apply { put("sync_token", syncToken) }

    private fun MediaStoreMediaRecord.toContentValues(): ContentValues =
        ContentValues().apply {
            put("uri", item.uri)
            put("media_id", item.id)
            put("volume_name", volumeName)
            put("name", item.name)
            put("mime_type", item.mimeType)
            put("date_added_seconds", item.dateAddedSeconds)
            put("date_taken_millis", item.dateTakenMillis)
            put("size_bytes", item.sizeBytes)
            put("width", item.width)
            put("height", item.height)
            put("relative_path", item.relativePath)
            put("is_video", if (item.isVideo) 1 else 0)
            put("duration_millis", item.durationMillis)
            put("is_trashed", if (item.isTrashed) 1 else 0)
            put("generation_added", generationAdded)
            put("generation_modified", generationModified)
        }

    private fun Cursor.toMediaItem(): MediaItem =
        MediaItem(
            id = getLong(0),
            uri = getString(1),
            name = getString(2),
            mimeType = if (isNull(3)) null else getString(3),
            dateAddedSeconds = getLong(4),
            dateTakenMillis = getLong(5),
            sizeBytes = getLong(6),
            width = getInt(7),
            height = getInt(8),
            relativePath = getString(9),
            isVideo = getInt(10) != 0,
            durationMillis = getLong(11),
            isTrashed = getInt(12) != 0
        )

    companion object {
        private const val DATABASE_NAME = "media_index.db"
        private const val DATABASE_VERSION = 2
        const val MEMBERSHIP_AUDIT_INTERVAL_MILLIS = 7L * 24L * 60L * 60L * 1000L
    }
}
