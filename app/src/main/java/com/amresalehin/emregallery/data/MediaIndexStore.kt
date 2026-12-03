package com.amresalehin.emregallery.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.database.Cursor
import kotlinx.coroutines.flow.flow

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

internal data class MediaPageCursor(
    val displayTimestampMillis: Long,
    val mediaId: Long,
    val uri: String
)

internal data class MediaIndexPage(
    val items: List<MediaItem>,
    val nextCursor: MediaPageCursor?,
    val hasMore: Boolean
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
                orientation_degrees INTEGER NOT NULL DEFAULT 0,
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
        db.execSQL("CREATE INDEX media_index_page_idx ON media_index((CASE WHEN date_taken_millis > 0 THEN date_taken_millis ELSE date_added_seconds * 1000 END) DESC, media_id ASC, uri ASC)")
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
                orientation_degrees INTEGER NOT NULL DEFAULT 0,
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
        createMediaSearchIndex(db)
        createEnrichmentSearchIndex(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 3) {
            db.execSQL("DROP TABLE IF EXISTS media_search_fts")
            createMediaSearchIndex(db)
            rebuildAllMediaSearchDocuments(db)
        }
        if (oldVersion < 4) {
            createEnrichmentSearchIndex(db)
        }
        if (oldVersion < 6) {
            // Ensure the fallback tables exist before inspecting or upgrading their state.
            createEnrichmentSearchIndex(db)
        }
        if (oldVersion < 7) {
            addOrientationColumnIfMissing(db, "media_index")
            addOrientationColumnIfMissing(db, "media_index_staging")
        }
        if (oldVersion < 8) {
            db.execSQL("CREATE INDEX IF NOT EXISTS media_index_page_idx ON media_index(date_added_seconds DESC, media_id DESC, uri DESC)")
        }
        if (oldVersion < 9) {
            db.execSQL("DROP INDEX IF EXISTS media_index_page_idx")
            db.execSQL("CREATE INDEX IF NOT EXISTS media_index_page_idx ON media_index((CASE WHEN date_taken_millis > 0 THEN date_taken_millis ELSE date_added_seconds * 1000 END) DESC, media_id ASC, uri ASC)")
        }
        if (oldVersion < 5) {
            val columns = mutableSetOf<String>()
            db.rawQuery("PRAGMA table_info(media_enrichment_state)", null).use { cursor ->
                while (cursor.moveToNext()) columns.add(cursor.getString(1))
            }
            if ("content_fingerprint" !in columns) {
                db.execSQL(
                    "ALTER TABLE media_enrichment_state ADD COLUMN content_fingerprint TEXT NOT NULL DEFAULT ''"
                )
            }
        }
    }

    private fun addOrientationColumnIfMissing(db: SQLiteDatabase, tableName: String) {
        val columns = mutableSetOf<String>()
        db.rawQuery("PRAGMA table_info($tableName)", null).use { cursor ->
            while (cursor.moveToNext()) columns.add(cursor.getString(1))
        }
        if ("orientation_degrees" !in columns) {
            db.execSQL(
                "ALTER TABLE $tableName ADD COLUMN orientation_degrees INTEGER NOT NULL DEFAULT 0"
            )
        }
    }

    private fun createMediaSearchIndex(db: SQLiteDatabase) {
        runCatching {
            db.execSQL(
                """
                CREATE VIRTUAL TABLE IF NOT EXISTS media_search_fts USING fts4(
                    uri,
                    volume_name,
                    sync_token,
                    name,
                    relative_path,
                    mime_type,
                    name_grams,
                    path_grams,
                    notindexed=uri,
                    notindexed=volume_name,
                    notindexed=sync_token,
                    tokenize=unicode61 "remove_diacritics=2",
                    prefix='1,2,3,4,5'
                )
                """.trimIndent()
            )
        }
    }

    private fun createEnrichmentSearchIndex(db: SQLiteDatabase) {
        // Keep an ordinary SQLite document table as the correctness fallback. Some
        // SQLite builds (including test/runtime variants) do not expose FTS4.
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS media_enrichment_documents (
                uri TEXT PRIMARY KEY NOT NULL,
                tags TEXT NOT NULL DEFAULT '',
                people TEXT NOT NULL DEFAULT ''
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS media_enrichment_state (
                id INTEGER PRIMARY KEY NOT NULL CHECK (id = 1),
                is_ready INTEGER NOT NULL DEFAULT 0,
                content_fingerprint TEXT NOT NULL DEFAULT ''
            )
            """.trimIndent()
        )
        runCatching {
            db.execSQL(
                """
                CREATE VIRTUAL TABLE IF NOT EXISTS media_enrichment_fts USING fts4(
                    uri,
                    tags,
                    people,
                    tag_grams,
                    people_grams,
                    notindexed=uri,
                    tokenize=unicode61 "remove_diacritics=2",
                    prefix='1,2,3,4,5'
                )
                """.trimIndent()
            )
        }
    }

    private fun hasEnrichmentSearchIndex(db: SQLiteDatabase): Boolean =
        db.rawQuery(
            "SELECT 1 FROM sqlite_master WHERE type='table' AND name='media_enrichment_fts' LIMIT 1",
            null
        ).use { it.moveToFirst() }

    private fun hasEnrichmentSearchStorage(db: SQLiteDatabase): Boolean =
        db.rawQuery(
            "SELECT 1 FROM sqlite_master WHERE type='table' AND name='media_enrichment_documents' LIMIT 1",
            null
        ).use { it.moveToFirst() }

    private fun hasEnrichmentFtsDocuments(db: SQLiteDatabase): Boolean =
        hasEnrichmentSearchIndex(db) && db.rawQuery(
            "SELECT 1 FROM media_enrichment_fts LIMIT 1",
            null
        ).use { it.moveToFirst() }

    private fun searchCustomMetadataLike(db: SQLiteDatabase, tokens: List<String>): Set<String> {
        if (tokens.isEmpty()) return emptySet()
        val predicates = tokens.joinToString(" AND ") { "(tags LIKE ? COLLATE NOCASE OR people LIKE ? COLLATE NOCASE)" }
        val args = tokens.flatMap { token -> listOf("%$token%", "%$token%") }.toTypedArray()
        val results = LinkedHashSet<String>()
        db.rawQuery(
            "SELECT uri FROM media_enrichment_documents WHERE $predicates ORDER BY uri ASC",
            args
        ).use { cursor ->
            while (cursor.moveToNext()) results.add(cursor.getString(0))
        }
        return results
    }

    private fun makeSearchGrams(value: String): String =
        Regex("[\\p{L}\\p{N}]+")
            .findAll(value.lowercase(java.util.Locale.ROOT))
            .flatMap { it.value.windowed(size = 3, step = 1).asSequence() }
            .joinToString(" ")

    private fun customMetadataFingerprint(
        customTagsMap: Map<String, Set<String>>,
        customPeopleMap: Map<String, Set<String>>
    ): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        fun add(value: String) {
            val bytes = value.toByteArray(Charsets.UTF_8)
            val length = java.nio.ByteBuffer.allocate(4).putInt(bytes.size).array()
            digest.update(length)
            digest.update(bytes)
        }
        customTagsMap.toSortedMap().forEach { (uri, tags) ->
            add("T")
            add(uri)
            tags.sorted().forEach(::add)
        }
        customPeopleMap.toSortedMap().forEach { (uri, people) ->
            add("P")
            add(uri)
            people.sorted().forEach(::add)
        }
        return digest.digest().joinToString("") { byte ->
            "%02x".format(byte.toInt() and 0xff)
        }
    }

    /**
     * Replaces the secondary FTS document set when user-defined tags or people labels change.
     * This runs off the UI thread and is independent of the MediaStore synchronization tables.
     */
    fun replaceCustomMetadataIndex(
        customTagsMap: Map<String, Set<String>>,
        customPeopleMap: Map<String, Set<String>>
    ): Boolean {
        val db = writableDatabase
        if (!hasEnrichmentSearchStorage(db)) return false

        val fingerprint = customMetadataFingerprint(customTagsMap, customPeopleMap)
        val currentFingerprint = db.rawQuery(
            "SELECT content_fingerprint FROM media_enrichment_state WHERE id = 1",
            null
        ).use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0).orEmpty() else null
        }
        if (currentFingerprint == fingerprint) return true

        db.beginTransaction()
        try {
            db.delete("media_enrichment_documents", null, null)
            if (hasEnrichmentSearchIndex(db)) {
                db.delete("media_enrichment_fts", null, null)
            }
            val uris = (customTagsMap.keys + customPeopleMap.keys).toSet()
            uris.forEach { uri ->
                val tags = customTagsMap[uri].orEmpty()
                    .filter { it.isNotBlank() }
                    .joinToString(" ")
                val people = customPeopleMap[uri].orEmpty()
                    .filter { it.isNotBlank() }
                    .joinToString(" ")
                if (tags.isNotBlank() || people.isNotBlank()) {
                    val documentValues = ContentValues().apply {
                        put("uri", uri)
                        put("tags", tags)
                        put("people", people)
                    }
                    db.insertWithOnConflict(
                        "media_enrichment_documents",
                        null,
                        documentValues,
                        SQLiteDatabase.CONFLICT_REPLACE
                    )
                    if (hasEnrichmentSearchIndex(db)) {
                        val ftsValues = ContentValues().apply {
                            put("uri", uri)
                            put("tags", tags)
                            put("people", people)
                            put("tag_grams", makeSearchGrams(tags))
                            put("people_grams", makeSearchGrams(people))
                        }
                        runCatching { db.insert("media_enrichment_fts", null, ftsValues) }
                    }
                }
            }
            db.insertWithOnConflict(
                "media_enrichment_state",
                null,
                ContentValues().apply {
                    put("id", 1)
                    put("is_ready", 1)
                    put("content_fingerprint", fingerprint)
                },
                SQLiteDatabase.CONFLICT_REPLACE
            )
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return true
    }

    /**
     * Returns null until the DataStore-backed tag/person metadata has been indexed;
     * an empty set means the index is ready and no metadata matches the query.
     */
    fun searchCustomMetadataUris(query: String): Set<String>? {
        val db = readableDatabase
        if (!hasEnrichmentSearchStorage(db)) return null
        val isReady = db.rawQuery(
            "SELECT is_ready FROM media_enrichment_state WHERE id = 1",
            null
        ).use { cursor -> cursor.moveToFirst() && cursor.getInt(0) != 0 }
        if (!isReady) return null

        val tokens = Regex("[\\p{L}\\p{N}]+")
            .findAll(query.lowercase(java.util.Locale.ROOT))
            .map { it.value }
            .toList()
        if (tokens.isEmpty()) return emptySet()
        val matchQuery = tokens.joinToString(" AND ") { token ->
            val prefix = "$token*"
            if (token.length >= 3) {
                val grams = token.windowed(size = 3, step = 1)
                val tagInfix = grams.joinToString(" AND ") { "tag_grams:$it" }
                val peopleInfix = grams.joinToString(" AND ") { "people_grams:$it" }
                "($prefix OR ($tagInfix) OR ($peopleInfix))"
            } else {
                prefix
            }
        }

        if (hasEnrichmentFtsDocuments(db)) {
            val results = LinkedHashSet<String>()
            val ftsSucceeded = runCatching {
                db.rawQuery(
                    "SELECT uri FROM media_enrichment_fts WHERE media_enrichment_fts MATCH ?",
                    arrayOf(matchQuery)
                ).use { cursor ->
                    while (cursor.moveToNext()) results.add(cursor.getString(0))
                }
            }.isSuccess
            if (ftsSucceeded && results.isNotEmpty()) return results
        }
        return searchCustomMetadataLike(db, tokens)
    }

    private fun hasMediaSearchIndex(db: SQLiteDatabase): Boolean =
        db.rawQuery(
            "SELECT 1 FROM sqlite_master WHERE type='table' AND name='media_search_fts' LIMIT 1",
            null
        ).use { it.moveToFirst() }

    private fun hasMediaSearchDocuments(db: SQLiteDatabase): Boolean =
        hasMediaSearchIndex(db) && db.rawQuery(
            "SELECT 1 FROM media_search_fts LIMIT 1",
            null
        ).use { it.moveToFirst() }

    private fun rebuildAllMediaSearchDocuments(db: SQLiteDatabase) {
        if (!hasMediaSearchIndex(db)) return
        db.delete("media_search_fts", null, null)
        db.rawQuery(
            "SELECT uri, volume_name, name, relative_path, mime_type FROM media_index",
            null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                insertMediaSearchDocument(
                    db = db,
                    uri = cursor.getString(0),
                    volumeName = cursor.getString(1),
                    syncToken = "",
                    name = cursor.getString(2),
                    relativePath = cursor.getString(3),
                    mimeType = if (cursor.isNull(4)) "" else cursor.getString(4)
                )
            }
        }
        db.rawQuery(
            "SELECT sync_token, uri, volume_name, name, relative_path, mime_type FROM media_index_staging",
            null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                insertMediaSearchDocument(
                    db = db,
                    uri = cursor.getString(1),
                    volumeName = cursor.getString(2),
                    syncToken = cursor.getString(0),
                    name = cursor.getString(3),
                    relativePath = cursor.getString(4),
                    mimeType = if (cursor.isNull(5)) "" else cursor.getString(5)
                )
            }
        }
    }

    private fun insertMediaSearchDocument(
        db: SQLiteDatabase,
        uri: String,
        volumeName: String,
        syncToken: String,
        name: String,
        relativePath: String,
        mimeType: String?
    ) {
        if (!hasMediaSearchIndex(db)) return
        fun makeTrigrams(value: String): String =
            Regex("[\\p{L}\\p{N}]+")
                .findAll(value.lowercase(java.util.Locale.ROOT))
                .flatMap { match -> match.value.windowed(size = 3, step = 1).asSequence() }
                .joinToString(" ")

        val nameGrams = makeTrigrams(name)
        val pathGrams = makeTrigrams(relativePath)
        val values = ContentValues().apply {
            put("uri", uri)
            put("volume_name", volumeName)
            put("sync_token", syncToken)
            put("name", name)
            put("relative_path", relativePath)
            put("mime_type", mimeType.orEmpty())
            put("name_grams", nameGrams)
            put("path_grams", pathGrams)
        }
        db.insert("media_search_fts", null, values)
    }

    private fun buildMediaFtsQuery(query: String): String? {
        val tokens = Regex("[\\p{L}\\p{N}]+")
            .findAll(query.lowercase(java.util.Locale.ROOT))
            .map { it.value }
            .toList()
        if (tokens.isEmpty()) return null
        return tokens.joinToString(" AND ") { token ->
            // FTS4 prefix terms are unquoted (for example: camera*).
            val prefix = "$token*"
            if (token.length >= 3) {
                val grams = token.windowed(size = 3, step = 1)
                val nameInfix = grams.joinToString(" AND ") { "name_grams:$it" }
                val pathInfix = grams.joinToString(" AND ") { "path_grams:$it" }
                "($prefix OR ($nameInfix) OR ($pathInfix))"
            } else {
                prefix
            }
        }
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
                   size_bytes, width, height, relative_path, is_video, duration_millis, is_trashed,
                   orientation_degrees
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
     * Loads one stable keyset page in the same date-descending order used by the
     * default gallery sort. The cursor includes deterministic tie-breakers so equal
     * timestamps cannot duplicate or skip media between requests.
     */
    fun loadMediaPage(
        pageSize: Int,
        after: MediaPageCursor? = null
    ): MediaIndexPage {
        val safePageSize = pageSize.coerceIn(1, 2_000)
        val displayTimestamp = "(CASE WHEN date_taken_millis > 0 THEN date_taken_millis ELSE date_added_seconds * 1000 END)"
        val selection = if (after == null) {
            null
        } else {
            "$displayTimestamp < CAST(? AS INTEGER) OR " +
                "($displayTimestamp = CAST(? AS INTEGER) AND media_id > CAST(? AS INTEGER)) OR " +
                "($displayTimestamp = CAST(? AS INTEGER) AND media_id = CAST(? AS INTEGER) AND uri > ?)"
        }
        val selectionArgs = after?.let {
            arrayOf(
                it.displayTimestampMillis.toString(),
                it.displayTimestampMillis.toString(),
                it.mediaId.toString(),
                it.displayTimestampMillis.toString(),
                it.mediaId.toString(),
                it.uri
            )
        }
        val rows = ArrayList<MediaItem>(safePageSize + 1)
        val whereClause = if (selection == null) "" else "WHERE ($selection)"
        readableDatabase.rawQuery(
            """
            SELECT media_id, uri, name, mime_type, date_added_seconds, date_taken_millis,
                   size_bytes, width, height, relative_path, is_video, duration_millis, is_trashed,
                   orientation_degrees
            FROM media_index
            $whereClause
            ORDER BY $displayTimestamp DESC, media_id ASC, uri ASC
            LIMIT ?
            """.trimIndent(),
            if (selectionArgs == null) {
                arrayOf((safePageSize + 1).toString())
            } else {
                selectionArgs + (safePageSize + 1).toString()
            }
        ).use { cursor ->
            while (cursor.moveToNext()) rows.add(cursor.toMediaItem())
        }

        val hasMore = rows.size > safePageSize
        if (hasMore) rows.removeAt(rows.lastIndex)
        val nextCursor = rows.lastOrNull()?.let { item ->
            MediaPageCursor(
                displayTimestampMillis = if (item.dateTakenMillis > 0L) {
                    item.dateTakenMillis
                } else {
                    item.dateAddedSeconds * 1_000L
                },
                mediaId = item.id,
                uri = item.uri
            )
        }
        return MediaIndexPage(rows, nextCursor, hasMore)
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
    fun searchMetadataMatchScores(query: String, limit: Int? = null): Map<String, Int>? {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return emptyMap()

        val db = readableDatabase
        val hasIndexedRows = db.rawQuery(
            "SELECT 1 FROM media_index UNION ALL SELECT 1 FROM media_index_staging LIMIT 1",
            null
        ).use { it.moveToFirst() }
        if (!hasIndexedRows) return null

        val ftsQuery = buildMediaFtsQuery(trimmed)
        if (hasMediaSearchDocuments(db) && ftsQuery != null) {
            val escaped = escapeLikePattern(trimmed)
            val prefixPattern = "$escaped%"
            val containsPattern = "%$escaped%"
            val sql = buildString {
                append(
                    """
                    SELECT uri, MAX(
                        CASE
                            WHEN name COLLATE NOCASE LIKE ? ESCAPE '\' THEN 100
                            WHEN name COLLATE NOCASE LIKE ? ESCAPE '\' THEN 60
                            ELSE 20
                        END
                        + CASE
                            WHEN relative_path COLLATE NOCASE LIKE ? ESCAPE '\' THEN 30
                            ELSE 0
                          END
                    ) AS match_score
                    FROM media_search_fts
                    WHERE media_search_fts MATCH ?
                    GROUP BY uri
                    ORDER BY match_score DESC, uri ASC
                    """.trimIndent()
                )
                if (limit != null && limit > 0) append(" LIMIT ").append(limit)
            }
            val matches = LinkedHashMap<String, Int>()
            runCatching {
                db.rawQuery(
                    sql,
                    arrayOf(prefixPattern, containsPattern, containsPattern, ftsQuery)
                ).use { cursor ->
                    while (cursor.moveToNext()) {
                        matches[cursor.getString(0)] = cursor.getInt(1)
                    }
                }
            }.onSuccess { if (matches.isNotEmpty()) return matches }
        }

        // Compatibility fallback for SQLite builds without FTS4.
        val escaped = escapeLikePattern(trimmed)
        val prefixPattern = "$escaped%"
        val containsPattern = "%$escaped%"
        val matches = LinkedHashMap<String, Int>()
        val sql = buildString {
            append(
                """
                SELECT uri,
                       (CASE
                           WHEN name COLLATE NOCASE LIKE ? ESCAPE '\' THEN 100
                           WHEN name COLLATE NOCASE LIKE ? ESCAPE '\' THEN 60
                           ELSE 0
                        END)
                       + CASE
                           WHEN relative_path COLLATE NOCASE LIKE ? ESCAPE '\' THEN 30
                           ELSE 0
                         END AS match_score
                FROM (
                    SELECT uri, name, relative_path, is_trashed FROM media_index
                    UNION ALL
                    SELECT uri, name, relative_path, is_trashed FROM media_index_staging
                )
                WHERE is_trashed = 0
                  AND (
                      name COLLATE NOCASE LIKE ? ESCAPE '\'
                      OR relative_path COLLATE NOCASE LIKE ? ESCAPE '\'
                  )
                """.trimIndent()
            )
            if (limit != null && limit > 0) append(" LIMIT ").append(limit)
        }
        db.rawQuery(
            sql,
            arrayOf(prefixPattern, containsPattern, containsPattern, containsPattern, containsPattern)
        ).use { cursor ->
            while (cursor.moveToNext()) matches[cursor.getString(0)] = cursor.getInt(1)
        }
        return matches
    }

    private fun escapeLikePattern(value: String): String =
        value.replace("\\", "\\\\")
            .replace("%", "\\%")
            .replace("_", "\\_")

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
                runCatching {
                    insertMediaSearchDocument(
                        db,
                        record.item.uri,
                        record.volumeName,
                        syncToken,
                        record.item.name,
                        record.item.relativePath,
                        record.item.mimeType
                    )
                }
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
                    date_taken_millis, size_bytes, width, height, orientation_degrees,
                    relative_path, is_video, duration_millis, is_trashed,
                    generation_added, generation_modified
                )
                SELECT uri, media_id, volume_name, name, mime_type, date_added_seconds,
                       date_taken_millis, size_bytes, width, height, orientation_degrees,
                       relative_path, is_video, duration_millis, is_trashed,
                       generation_added, generation_modified
                FROM media_index_staging WHERE sync_token = ?
                """.trimIndent(),
                arrayOf(syncToken)
            )
            db.delete("media_index_staging", "sync_token = ?", arrayOf(syncToken))
            if (hasMediaSearchIndex(db)) {
                db.delete("media_search_fts", "volume_name = ?", arrayOf(volumeName))
                db.rawQuery(
                    "SELECT uri, volume_name, name, relative_path, mime_type FROM media_index WHERE volume_name = ?",
                    arrayOf(volumeName)
                ).use { cursor ->
                    while (cursor.moveToNext()) {
                        insertMediaSearchDocument(
                            db,
                            cursor.getString(0),
                            cursor.getString(1),
                            "",
                            cursor.getString(2),
                            cursor.getString(3),
                            if (cursor.isNull(4)) "" else cursor.getString(4)
                        )
                    }
                }
            }
            saveState(db, volumeName, version, generation, permissionScope, auditMillis)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun discardStagedSync(syncToken: String) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            if (hasMediaSearchIndex(db)) {
                db.delete("media_search_fts", "sync_token = ?", arrayOf(syncToken))
            }
            db.delete("media_index_staging", "sync_token = ?", arrayOf(syncToken))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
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
                if (hasMediaSearchIndex(db)) {
                    db.delete("media_search_fts", "uri = ?", arrayOf(record.item.uri))
                    insertMediaSearchDocument(
                        db,
                        record.item.uri,
                        record.volumeName,
                        "",
                        record.item.name,
                        record.item.relativePath,
                        record.item.mimeType
                    )
                }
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
     * Reconciles removals during a periodic integrity audit or an explicit observer-triggered
     * audit. The provider query requests IDs and media type only, avoiding full metadata
     * decoding for every item.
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
                if (hasMediaSearchIndex(db)) {
                    db.delete("media_search_fts", "uri = ?", arrayOf(uri))
                }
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
                if (hasMediaSearchIndex(db)) {
                    db.delete("media_search_fts", "volume_name = ?", arrayOf(volume))
                }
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
            put("orientation_degrees", item.orientationDegrees)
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
            isTrashed = getInt(12) != 0,
            orientationDegrees = getInt(13)
        )

    companion object {
        private const val DATABASE_NAME = "media_index.db"
        private const val DATABASE_VERSION = 9
        const val MEMBERSHIP_AUDIT_INTERVAL_MILLIS = 7L * 24L * 60L * 60L * 1000L
    }
}
