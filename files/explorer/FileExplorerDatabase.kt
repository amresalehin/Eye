package com.amresalehin.emregallery.files.explorer

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.io.File

data class IndexSyncCheckpoint(
    val rootPath: String,
    val lastSyncedMillis: Long,
    val fileCount: Int,
    val totalBytes: Long,
    val mediaStoreVersion: String = "",
    val mediaStoreGeneration: Long = -1L,
    val syncSource: String = ""
)

data class DirectorySnapshot(
    val directoryPath: String,
    val dirLastModifiedMillis: Long,
    val syncedAtMillis: Long
)

data class ContentIndexStats(
    val indexedCount: Int,
    val totalSearchableCount: Int
)

data class IndexedContentEntry(
    val path: String,
    val lastModifiedMillis: Long,
    val sizeBytes: Long,
    val body: String
)

/**
 * Persistent SQLite store for the File Explorer (`eye_file_explorer.db`).
 *
 * Persists across app launches:
 * - Indexed file/directory metadata per storage root for instant, uncapped Quick Tiles and search
 * - MediaStore version + generation checkpoints for zero-cost relaunches and incremental delta syncs
 * - Folder size cache for fast inline folder-size display
 * - Recent directories, pinned custom bookmarks, and per-folder / per-category display overrides
 */
class FileExplorerDatabase(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DATABASE_NAME, null, DATABASE_VERSION) {

    private class ScoredHit(val entry: FileEntry, val score: Int)

    @Volatile
    private var cachedHasSearchFts: Boolean? = null

    @Volatile
    private var cachedHasContentFts: Boolean? = null

    init {
        runCatching { setWriteAheadLoggingEnabled(true) }
    }

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        runCatching { db.enableWriteAheadLogging() }
        runCatching {
            db.rawQuery("PRAGMA synchronous = NORMAL", null).use { }
            db.rawQuery("PRAGMA temp_store = MEMORY", null).use { }
            db.rawQuery("PRAGMA cache_size = -8192", null).use { }
        }
    }

    override fun onCreate(db: SQLiteDatabase) {
        createIndexedTables(db)

        db.execSQL(
            """
            CREATE TABLE folder_size_cache (
                folder_path TEXT PRIMARY KEY NOT NULL,
                size_bytes INTEGER NOT NULL,
                file_count INTEGER NOT NULL,
                folder_count INTEGER NOT NULL,
                updated_millis INTEGER NOT NULL
            )
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE recent_folders (
                path TEXT PRIMARY KEY NOT NULL,
                visited_at_millis INTEGER NOT NULL
            )
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE custom_bookmarks (
                path TEXT PRIMARY KEY NOT NULL,
                label TEXT NOT NULL,
                created_at_millis INTEGER NOT NULL
            )
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE folder_display_overrides (
                directory_path TEXT PRIMARY KEY NOT NULL,
                view_mode TEXT,
                grid_columns INTEGER,
                sort_field TEXT,
                sort_ascending INTEGER,
                sort_folders_first INTEGER,
                group_by TEXT,
                show_hidden INTEGER,
                show_folder_sizes INTEGER,
                updated_millis INTEGER NOT NULL
            )
            """.trimIndent()
        )
    }

    private fun createIndexedTables(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS indexed_files (
                path TEXT PRIMARY KEY NOT NULL,
                root_path TEXT NOT NULL,
                parent_path TEXT NOT NULL,
                name TEXT NOT NULL,
                is_directory INTEGER NOT NULL,
                size_bytes INTEGER NOT NULL,
                last_modified_millis INTEGER NOT NULL,
                extension TEXT NOT NULL,
                mime_type TEXT NOT NULL,
                is_hidden INTEGER NOT NULL,
                category TEXT NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS idx_indexed_files_root_cat ON indexed_files(root_path, is_directory, category, is_hidden, last_modified_millis DESC)"
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS idx_indexed_files_root_cat_name ON indexed_files(root_path, is_directory, category, is_hidden, name COLLATE NOCASE)"
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS idx_indexed_files_root_cat_size ON indexed_files(root_path, is_directory, category, is_hidden, size_bytes DESC)"
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS idx_indexed_files_root_size ON indexed_files(root_path, is_directory, is_hidden, size_bytes DESC)"
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS idx_indexed_files_root_mod ON indexed_files(root_path, is_directory, is_hidden, last_modified_millis DESC)"
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS idx_indexed_files_parent ON indexed_files(parent_path, is_directory, name COLLATE NOCASE)"
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS idx_indexed_files_root_name ON indexed_files(root_path, name COLLATE NOCASE)"
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS idx_indexed_files_root_ext ON indexed_files(root_path, is_directory, extension, is_hidden)"
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS index_sync_state (
                root_path TEXT PRIMARY KEY NOT NULL,
                last_synced_millis INTEGER NOT NULL,
                file_count INTEGER NOT NULL,
                total_bytes INTEGER NOT NULL,
                media_store_version TEXT NOT NULL DEFAULT '',
                media_store_generation INTEGER NOT NULL DEFAULT -1,
                sync_source TEXT NOT NULL DEFAULT ''
            )
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS directory_snapshots (
                directory_path TEXT PRIMARY KEY NOT NULL,
                dir_last_modified_millis INTEGER NOT NULL,
                synced_at_millis INTEGER NOT NULL
            )
            """.trimIndent()
        )
        createSearchFtsTable(db)
        createContentIndexTables(db)
    }

    private fun createSearchFtsTable(db: SQLiteDatabase) {
        cachedHasSearchFts = null
        val created = runCatching {
            db.execSQL(
                """
                CREATE VIRTUAL TABLE IF NOT EXISTS indexed_files_fts USING fts4(
                    name_tokens,
                    path_tokens,
                    extension,
                    tokenize=unicode61,
                    prefix='1,2,3'
                )
                """.trimIndent()
            )
            true
        }.getOrDefault(false)
        if (!created) {
            runCatching {
                db.execSQL(
                    """
                    CREATE VIRTUAL TABLE IF NOT EXISTS indexed_files_fts USING fts4(
                        name_tokens,
                        path_tokens,
                        extension
                    )
                    """.trimIndent()
                )
            }
        }
    }

    private fun createContentIndexTables(db: SQLiteDatabase) {
        cachedHasContentFts = null
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS file_content_meta (
                path TEXT PRIMARY KEY NOT NULL,
                root_path TEXT NOT NULL,
                last_modified_millis INTEGER NOT NULL,
                size_bytes INTEGER NOT NULL,
                indexed_at_millis INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS idx_file_content_meta_root ON file_content_meta(root_path)"
        )
        val created = runCatching {
            db.execSQL(
                """
                CREATE VIRTUAL TABLE IF NOT EXISTS file_content_fts USING fts4(
                    body,
                    tokenize=unicode61,
                    prefix='1,2,3'
                )
                """.trimIndent()
            )
            true
        }.getOrDefault(false)
        if (!created) {
            runCatching {
                db.execSQL(
                    """
                    CREATE VIRTUAL TABLE IF NOT EXISTS file_content_fts USING fts4(
                        body
                    )
                    """.trimIndent()
                )
            }
        }
    }

    private fun hasContentFtsTable(db: SQLiteDatabase): Boolean {
        cachedHasContentFts?.let { return it }
        val exists = runCatching {
            db.rawQuery(
                "SELECT 1 FROM sqlite_master WHERE type='table' AND name='file_content_fts' LIMIT 1",
                null
            ).use { it.moveToFirst() }
        }.getOrDefault(false)
        cachedHasContentFts = exists
        return exists
    }

    private fun hasSearchFtsTable(db: SQLiteDatabase): Boolean {
        cachedHasSearchFts?.let { return it }
        val exists = runCatching {
            db.rawQuery(
                "SELECT 1 FROM sqlite_master WHERE type='table' AND name='indexed_files_fts' LIMIT 1",
                null
            ).use { it.moveToFirst() }
        }.getOrDefault(false)
        cachedHasSearchFts = exists
        return exists
    }

    private fun rebuildSearchFts(db: SQLiteDatabase) {
        if (!hasSearchFtsTable(db)) return
        runCatching {
            db.delete("indexed_files_fts", null, null)
            val insertStmt = db.compileStatement(
                "INSERT INTO indexed_files_fts(rowid, name_tokens, path_tokens, extension) VALUES (?, ?, ?, ?)"
            )
            try {
                db.rawQuery(
                    "SELECT rowid, name, parent_path, extension FROM indexed_files",
                    null
                ).use { cursor ->
                    while (cursor.moveToNext()) {
                        val rowId = cursor.getLong(0)
                        val name = cursor.getString(1) ?: ""
                        val parentPath = cursor.getString(2) ?: ""
                        val ext = cursor.getString(3) ?: ""
                        insertStmt.clearBindings()
                        insertStmt.bindLong(1, rowId)
                        insertStmt.bindString(2, FileExplorerSearchEngine.buildSearchableTokens(name))
                        insertStmt.bindString(3, FileExplorerSearchEngine.buildSearchableTokens(parentPath))
                        insertStmt.bindString(4, ext.lowercase())
                        insertStmt.executeInsert()
                    }
                }
            } finally {
                insertStmt.close()
            }
        }
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            runCatching { db.execSQL("ALTER TABLE index_sync_state ADD COLUMN media_store_version TEXT NOT NULL DEFAULT ''") }
            runCatching { db.execSQL("ALTER TABLE index_sync_state ADD COLUMN media_store_generation INTEGER NOT NULL DEFAULT -1") }
            runCatching { db.execSQL("ALTER TABLE index_sync_state ADD COLUMN sync_source TEXT NOT NULL DEFAULT ''") }
        }
        if (oldVersion < 3) {
            createIndexedTables(db)
        }
        if (oldVersion < 4) {
            createSearchFtsTable(db)
            rebuildSearchFts(db)
        }
        if (oldVersion < 5) {
            createContentIndexTables(db)
        }
        if (oldVersion < 6) {
            runCatching {
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS idx_indexed_files_root_ext ON indexed_files(root_path, is_directory, extension, is_hidden)"
                )
            }
        }
    }

    // -------------------------------------------------------------------------
    // Indexed Files & Sync Checkpoints
    // -------------------------------------------------------------------------

    fun lastSyncedMillis(rootPath: String): Long? {
        return readableDatabase.rawQuery(
            "SELECT last_synced_millis FROM index_sync_state WHERE root_path = ?",
            arrayOf(rootPath)
        ).use { cursor ->
            if (cursor.moveToFirst()) cursor.getLong(0) else null
        }
    }

    fun loadSyncCheckpoint(rootPath: String): IndexSyncCheckpoint? {
        return readableDatabase.rawQuery(
            """
            SELECT root_path, last_synced_millis, file_count, total_bytes,
                   media_store_version, media_store_generation, sync_source
            FROM index_sync_state
            WHERE root_path = ?
            """.trimIndent(),
            arrayOf(rootPath)
        ).use { cursor ->
            if (!cursor.moveToFirst()) return null
            IndexSyncCheckpoint(
                rootPath = cursor.getString(0),
                lastSyncedMillis = cursor.getLong(1),
                fileCount = cursor.getInt(2),
                totalBytes = cursor.getLong(3),
                mediaStoreVersion = cursor.getString(4) ?: "",
                mediaStoreGeneration = cursor.getLong(5),
                syncSource = cursor.getString(6) ?: ""
            )
        }
    }

    fun hasSyncedRoot(rootPath: String): Boolean = lastSyncedMillis(rootPath) != null

    fun replaceRootIndex(
        rootPath: String,
        entries: List<FileEntry>,
        syncedAtMillis: Long = System.currentTimeMillis(),
        mediaStoreVersion: String = "",
        mediaStoreGeneration: Long = -1L,
        syncSource: String = "filesystem"
    ) {
        val db = writableDatabase
        db.beginTransactionNonExclusive()
        try {
            val ftsAvailable = hasSearchFtsTable(db)
            if (ftsAvailable) {
                db.execSQL(
                    "DELETE FROM indexed_files_fts WHERE rowid IN (SELECT rowid FROM indexed_files WHERE root_path = ?)",
                    arrayOf(rootPath)
                )
            }
            db.delete("indexed_files", "root_path = ?", arrayOf(rootPath))
            val stmt = db.compileStatement(
                """
                INSERT OR REPLACE INTO indexed_files(
                    path, root_path, parent_path, name, is_directory,
                    size_bytes, last_modified_millis, extension, mime_type,
                    is_hidden, category
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """.trimIndent()
            )
            val ftsStmt = if (ftsAvailable) {
                db.compileStatement(
                    "INSERT INTO indexed_files_fts(rowid, name_tokens, path_tokens, extension) VALUES (?, ?, ?, ?)"
                )
            } else {
                null
            }
            var fileCount = 0
            var totalBytes = 0L
            try {
                for (entry in entries) {
                    val parentPath = parentDirOf(entry.path, rootPath)
                    stmt.clearBindings()
                    stmt.bindString(1, entry.path)
                    stmt.bindString(2, rootPath)
                    stmt.bindString(3, parentPath)
                    stmt.bindString(4, entry.name)
                    stmt.bindLong(5, if (entry.isDirectory) 1L else 0L)
                    stmt.bindLong(6, entry.sizeBytes.coerceAtLeast(0L))
                    stmt.bindLong(7, entry.lastModifiedMillis)
                    stmt.bindString(8, entry.extension)
                    stmt.bindString(9, entry.mimeType)
                    stmt.bindLong(10, if (entry.isHidden) 1L else 0L)
                    stmt.bindString(11, entry.category.name)
                    val rowId = stmt.executeInsert()
                    if (ftsStmt != null && rowId > 0L) {
                        ftsStmt.clearBindings()
                        ftsStmt.bindLong(1, rowId)
                        ftsStmt.bindString(2, FileExplorerSearchEngine.buildSearchableTokens(entry.name))
                        ftsStmt.bindString(3, FileExplorerSearchEngine.buildSearchableTokens(parentPath))
                        ftsStmt.bindString(4, entry.extension.lowercase())
                        ftsStmt.executeInsert()
                    }
                    if (!entry.isDirectory) {
                        fileCount++
                        totalBytes += entry.sizeBytes.coerceAtLeast(0L)
                    }
                }
            } finally {
                stmt.close()
                ftsStmt?.close()
            }

            writeCheckpointRow(
                db = db,
                rootPath = rootPath,
                syncedAtMillis = syncedAtMillis,
                fileCount = fileCount,
                totalBytes = totalBytes,
                mediaStoreVersion = mediaStoreVersion,
                mediaStoreGeneration = mediaStoreGeneration,
                syncSource = syncSource
            )
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /**
     * Applies an incremental delta sync (upserting changed/new rows and deleting removed rows)
     * without wiping unchanged rows in `indexed_files`.
     */
    fun applyIncrementalSync(
        rootPath: String,
        upserts: List<FileEntry>,
        deletedPaths: List<String>,
        syncedAtMillis: Long = System.currentTimeMillis(),
        mediaStoreVersion: String = "",
        mediaStoreGeneration: Long = -1L,
        syncSource: String = "mediastore"
    ) {
        val db = writableDatabase
        db.beginTransactionNonExclusive()
        try {
            val ftsAvailable = hasSearchFtsTable(db)
            if (deletedPaths.isNotEmpty()) {
                val delFtsStmt = if (ftsAvailable) {
                    db.compileStatement(
                        "DELETE FROM indexed_files_fts WHERE rowid IN (SELECT rowid FROM indexed_files WHERE path = ?)"
                    )
                } else {
                    null
                }
                val delStmt = db.compileStatement("DELETE FROM indexed_files WHERE path = ?")
                try {
                    for (path in deletedPaths) {
                        if (delFtsStmt != null) {
                            delFtsStmt.clearBindings()
                            delFtsStmt.bindString(1, path)
                            delFtsStmt.executeUpdateDelete()
                        }
                        delStmt.clearBindings()
                        delStmt.bindString(1, path)
                        delStmt.executeUpdateDelete()
                    }
                } finally {
                    delFtsStmt?.close()
                    delStmt.close()
                }
            }
            if (upserts.isNotEmpty()) {
                val delOldFtsStmt = if (ftsAvailable) {
                    db.compileStatement(
                        "DELETE FROM indexed_files_fts WHERE rowid IN (SELECT rowid FROM indexed_files WHERE path = ?)"
                    )
                } else {
                    null
                }
                val upsertStmt = db.compileStatement(
                    """
                    INSERT OR REPLACE INTO indexed_files(
                        path, root_path, parent_path, name, is_directory,
                        size_bytes, last_modified_millis, extension, mime_type,
                        is_hidden, category
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """.trimIndent()
                )
                val ftsStmt = if (ftsAvailable) {
                    db.compileStatement(
                        "INSERT INTO indexed_files_fts(rowid, name_tokens, path_tokens, extension) VALUES (?, ?, ?, ?)"
                    )
                } else {
                    null
                }
                try {
                    for (entry in upserts) {
                        val parentPath = parentDirOf(entry.path, rootPath)
                        if (delOldFtsStmt != null) {
                            delOldFtsStmt.clearBindings()
                            delOldFtsStmt.bindString(1, entry.path)
                            delOldFtsStmt.executeUpdateDelete()
                        }
                        upsertStmt.clearBindings()
                        upsertStmt.bindString(1, entry.path)
                        upsertStmt.bindString(2, rootPath)
                        upsertStmt.bindString(3, parentPath)
                        upsertStmt.bindString(4, entry.name)
                        upsertStmt.bindLong(5, if (entry.isDirectory) 1L else 0L)
                        upsertStmt.bindLong(6, entry.sizeBytes.coerceAtLeast(0L))
                        upsertStmt.bindLong(7, entry.lastModifiedMillis)
                        upsertStmt.bindString(8, entry.extension)
                        upsertStmt.bindString(9, entry.mimeType)
                        upsertStmt.bindLong(10, if (entry.isHidden) 1L else 0L)
                        upsertStmt.bindString(11, entry.category.name)
                        val rowId = upsertStmt.executeInsert()
                        if (ftsStmt != null && rowId > 0L) {
                            ftsStmt.clearBindings()
                            ftsStmt.bindLong(1, rowId)
                            ftsStmt.bindString(2, FileExplorerSearchEngine.buildSearchableTokens(entry.name))
                            ftsStmt.bindString(3, FileExplorerSearchEngine.buildSearchableTokens(parentPath))
                            ftsStmt.bindString(4, entry.extension.lowercase())
                            ftsStmt.executeInsert()
                        }
                    }
                } finally {
                    delOldFtsStmt?.close()
                    upsertStmt.close()
                    ftsStmt?.close()
                }
            }

            var fileCount = 0
            var totalBytes = 0L
            db.rawQuery(
                "SELECT COUNT(*), COALESCE(SUM(size_bytes), 0) FROM indexed_files WHERE root_path = ? AND is_directory = 0",
                arrayOf(rootPath)
            ).use { cursor ->
                if (cursor.moveToFirst()) {
                    fileCount = cursor.getInt(0)
                    totalBytes = cursor.getLong(1)
                }
            }

            writeCheckpointRow(
                db = db,
                rootPath = rootPath,
                syncedAtMillis = syncedAtMillis,
                fileCount = fileCount,
                totalBytes = totalBytes,
                mediaStoreVersion = mediaStoreVersion,
                mediaStoreGeneration = mediaStoreGeneration,
                syncSource = syncSource
            )
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun loadIndexedFilePaths(rootPath: String): HashSet<String> {
        return readableDatabase.rawQuery(
            "SELECT path FROM indexed_files WHERE root_path = ? AND is_directory = 0",
            arrayOf(rootPath)
        ).use { cursor ->
            val set = HashSet<String>((cursor.count.coerceAtLeast(16) * 4) / 3 + 1)
            while (cursor.moveToNext()) {
                set.add(cursor.getString(0))
            }
            set
        }
    }

    private fun writeCheckpointRow(
        db: SQLiteDatabase,
        rootPath: String,
        syncedAtMillis: Long,
        fileCount: Int,
        totalBytes: Long,
        mediaStoreVersion: String,
        mediaStoreGeneration: Long,
        syncSource: String
    ) {
        val stateValues = ContentValues().apply {
            put("root_path", rootPath)
            put("last_synced_millis", syncedAtMillis)
            put("file_count", fileCount)
            put("total_bytes", totalBytes)
            put("media_store_version", mediaStoreVersion)
            put("media_store_generation", mediaStoreGeneration)
            put("sync_source", syncSource)
        }
        db.insertWithOnConflict("index_sync_state", null, stateValues, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun upsertEntries(rootPath: String, entries: List<FileEntry>) {
        if (entries.isEmpty()) return
        val db = writableDatabase
        db.beginTransactionNonExclusive()
        try {
            val ftsAvailable = hasSearchFtsTable(db)
            val delOldFtsStmt = if (ftsAvailable) {
                db.compileStatement(
                    "DELETE FROM indexed_files_fts WHERE rowid IN (SELECT rowid FROM indexed_files WHERE path = ?)"
                )
            } else {
                null
            }
            val stmt = db.compileStatement(
                """
                INSERT OR REPLACE INTO indexed_files(
                    path, root_path, parent_path, name, is_directory,
                    size_bytes, last_modified_millis, extension, mime_type,
                    is_hidden, category
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """.trimIndent()
            )
            val ftsStmt = if (ftsAvailable) {
                db.compileStatement(
                    "INSERT INTO indexed_files_fts(rowid, name_tokens, path_tokens, extension) VALUES (?, ?, ?, ?)"
                )
            } else {
                null
            }
            try {
                for (entry in entries) {
                    val parentPath = parentDirOf(entry.path, rootPath)
                    if (delOldFtsStmt != null) {
                        delOldFtsStmt.clearBindings()
                        delOldFtsStmt.bindString(1, entry.path)
                        delOldFtsStmt.executeUpdateDelete()
                    }
                    stmt.clearBindings()
                    stmt.bindString(1, entry.path)
                    stmt.bindString(2, rootPath)
                    stmt.bindString(3, parentPath)
                    stmt.bindString(4, entry.name)
                    stmt.bindLong(5, if (entry.isDirectory) 1L else 0L)
                    stmt.bindLong(6, entry.sizeBytes.coerceAtLeast(0L))
                    stmt.bindLong(7, entry.lastModifiedMillis)
                    stmt.bindString(8, entry.extension)
                    stmt.bindString(9, entry.mimeType)
                    stmt.bindLong(10, if (entry.isHidden) 1L else 0L)
                    stmt.bindString(11, entry.category.name)
                    val rowId = stmt.executeInsert()
                    if (ftsStmt != null && rowId > 0L) {
                        ftsStmt.clearBindings()
                        ftsStmt.bindLong(1, rowId)
                        ftsStmt.bindString(2, FileExplorerSearchEngine.buildSearchableTokens(entry.name))
                        ftsStmt.bindString(3, FileExplorerSearchEngine.buildSearchableTokens(parentPath))
                        ftsStmt.bindString(4, entry.extension.lowercase())
                        ftsStmt.executeInsert()
                    }
                }
            } finally {
                delOldFtsStmt?.close()
                stmt.close()
                ftsStmt?.close()
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun deletePathsAndDescendants(paths: List<String>) {
        if (paths.isEmpty()) return
        val db = writableDatabase
        db.beginTransactionNonExclusive()
        try {
            val ftsAvailable = hasSearchFtsTable(db)
            for (rawPath in paths) {
                val clean = rawPath.trimEnd('/')
                if (clean.isEmpty()) continue
                if (ftsAvailable) {
                    db.execSQL(
                        "DELETE FROM indexed_files_fts WHERE rowid IN (SELECT rowid FROM indexed_files WHERE path = ? OR (path >= ? AND path < ?))",
                        arrayOf(clean, "$clean/", "${clean}0")
                    )
                }
                db.delete(
                    "indexed_files",
                    "path = ? OR (path >= ? AND path < ?)",
                    arrayOf(clean, "$clean/", "${clean}0")
                )
                db.delete(
                    "folder_size_cache",
                    "folder_path = ? OR folder_path LIKE ?",
                    arrayOf(clean, "$clean/%")
                )
                db.delete(
                    "directory_snapshots",
                    "directory_path = ? OR directory_path LIKE ?",
                    arrayOf(clean, "$clean/%")
                )
                val parent = parentDirOf(clean, "")
                if (parent.isNotEmpty()) {
                    db.delete("directory_snapshots", "directory_path = ?", arrayOf(parent))
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun queryCategory(
        rootPath: String,
        category: FileCategory,
        showHidden: Boolean,
        largeFileThresholdBytes: Long,
        recentCutoffMillis: Long,
        sortOrder: FileSortOrder? = null,
        limit: Int? = null
    ): List<FileEntry> {
        val where = StringBuilder("root_path = ? AND is_directory = 0")
        val args = ArrayList<String>(4).apply { add(rootPath) }
        if (!showHidden) {
            where.append(" AND is_hidden = 0")
        }
        val defaultOrderBy: String
        when (category) {
            FileCategory.ALL -> {
                defaultOrderBy = "last_modified_millis DESC"
            }
            FileCategory.LARGE_FILES -> {
                where.append(" AND size_bytes >= ?")
                args.add(largeFileThresholdBytes.toString())
                defaultOrderBy = "size_bytes DESC, last_modified_millis DESC"
            }
            FileCategory.RECENT -> {
                where.append(" AND last_modified_millis >= ?")
                args.add(recentCutoffMillis.toString())
                defaultOrderBy = "last_modified_millis DESC"
            }
            else -> {
                where.append(" AND category = ?")
                args.add(category.name)
                defaultOrderBy = "last_modified_millis DESC"
            }
        }
        val orderBy = if (sortOrder != null) {
            val dir = if (sortOrder.ascending) "ASC" else "DESC"
            when (sortOrder.field) {
                FileSortField.NAME -> "name COLLATE NOCASE $dir"
                FileSortField.SIZE -> "size_bytes $dir, last_modified_millis DESC"
                FileSortField.DATE_MODIFIED -> "last_modified_millis $dir, name COLLATE NOCASE ASC"
                FileSortField.TYPE -> "extension COLLATE NOCASE $dir, name COLLATE NOCASE ASC"
            }
        } else {
            defaultOrderBy
        }
        val limitClause = if (limit != null && limit > 0) " LIMIT $limit" else ""
        val sql = """
            SELECT path, name, is_directory, size_bytes, last_modified_millis,
                   extension, mime_type, is_hidden, category
            FROM indexed_files
            WHERE $where
            ORDER BY $orderBy$limitClause
        """.trimIndent()
        return readableDatabase.rawQuery(sql, args.toTypedArray()).use { cursor ->
            val result = ArrayList<FileEntry>(cursor.count.coerceAtLeast(0))
            while (cursor.moveToNext()) {
                result.add(cursor.toFileEntry())
            }
            result
        }
    }

    fun queryCategoryCounts(
        rootPath: String,
        showHidden: Boolean,
        largeFileThresholdBytes: Long,
        recentCutoffMillis: Long
    ): Map<FileCategory, Int> {
        val hiddenClause = if (showHidden) "" else " AND is_hidden = 0"
        val counts = HashMap<FileCategory, Int>()
        readableDatabase.rawQuery(
            """
            SELECT category, COUNT(*)
            FROM indexed_files
            WHERE root_path = ? AND is_directory = 0$hiddenClause
            GROUP BY category
            """.trimIndent(),
            arrayOf(rootPath)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val catName = cursor.getString(0)
                val cat = FileCategory.entries.firstOrNull { it.name == catName } ?: continue
                counts[cat] = cursor.getInt(1)
            }
        }
        readableDatabase.rawQuery(
            """
            SELECT COUNT(*)
            FROM indexed_files
            WHERE root_path = ? AND is_directory = 0$hiddenClause AND size_bytes >= ?
            """.trimIndent(),
            arrayOf(rootPath, largeFileThresholdBytes.toString())
        ).use { cursor ->
            if (cursor.moveToFirst()) counts[FileCategory.LARGE_FILES] = cursor.getInt(0)
        }
        readableDatabase.rawQuery(
            """
            SELECT COUNT(*)
            FROM indexed_files
            WHERE root_path = ? AND is_directory = 0$hiddenClause AND last_modified_millis >= ?
            """.trimIndent(),
            arrayOf(rootPath, recentCutoffMillis.toString())
        ).use { cursor ->
            if (cursor.moveToFirst()) counts[FileCategory.RECENT] = cursor.getInt(0)
        }
        return counts
    }

    fun loadDirectorySnapshot(directoryPath: String): DirectorySnapshot? {
        val clean = directoryPath.trimEnd('/').ifEmpty { "/" }
        return readableDatabase.rawQuery(
            "SELECT directory_path, dir_last_modified_millis, synced_at_millis FROM directory_snapshots WHERE directory_path = ?",
            arrayOf(clean)
        ).use { cursor ->
            if (!cursor.moveToFirst()) return null
            DirectorySnapshot(
                directoryPath = cursor.getString(0),
                dirLastModifiedMillis = cursor.getLong(1),
                syncedAtMillis = cursor.getLong(2)
            )
        }
    }

    fun invalidateDirectorySnapshot(directoryPath: String) {
        val clean = directoryPath.trimEnd('/').ifEmpty { "/" }
        writableDatabase.delete("directory_snapshots", "directory_path = ?", arrayOf(clean))
    }

    /**
     * Queries direct children (subfolders + files) of `directoryPath` directly from SQLite
     * with SQL-pushed sorting (honoring `foldersFirst`, field, and ascending/descending).
     */
    fun queryDirectory(
        directoryPath: String,
        showHidden: Boolean,
        sortOrder: FileSortOrder
    ): List<FileEntry> {
        val cleanParent = directoryPath.trimEnd('/').ifEmpty { "/" }
        val where = StringBuilder("parent_path = ?")
        if (!showHidden) {
            where.append(" AND is_hidden = 0")
        }
        val dir = if (sortOrder.ascending) "ASC" else "DESC"
        val primarySort = when (sortOrder.field) {
            FileSortField.NAME -> "name COLLATE NOCASE $dir"
            FileSortField.SIZE -> "size_bytes $dir, name COLLATE NOCASE ASC"
            FileSortField.DATE_MODIFIED -> "last_modified_millis $dir, name COLLATE NOCASE ASC"
            FileSortField.TYPE -> "extension COLLATE NOCASE $dir, name COLLATE NOCASE ASC"
        }
        val orderBy = if (sortOrder.foldersFirst) {
            "is_directory DESC, $primarySort"
        } else {
            primarySort
        }
        val sql = """
            SELECT path, name, is_directory, size_bytes, last_modified_millis,
                   extension, mime_type, is_hidden, category
            FROM indexed_files
            WHERE $where
            ORDER BY $orderBy
        """.trimIndent()
        return readableDatabase.rawQuery(sql, arrayOf(cleanParent)).use { cursor ->
            val result = ArrayList<FileEntry>(cursor.count.coerceAtLeast(0))
            while (cursor.moveToNext()) {
                result.add(cursor.toFileEntry())
            }
            result
        }
    }

    /**
     * Atomically replaces the direct children of `directoryPath` in `indexed_files` and updates
     * `directory_snapshots` with the directory's current `lastModified()` timestamp so future
     * opens (including after app restarts) skip `File.listFiles()` completely when unchanged.
     */
    fun replaceDirectoryChildren(
        rootPath: String,
        directoryPath: String,
        children: List<FileEntry>,
        dirLastModifiedMillis: Long,
        syncedAtMillis: Long = System.currentTimeMillis()
    ) {
        val cleanParent = directoryPath.trimEnd('/').ifEmpty { "/" }
        val db = writableDatabase
        db.beginTransactionNonExclusive()
        try {
            val ftsAvailable = hasSearchFtsTable(db)
            if (ftsAvailable) {
                db.execSQL(
                    "DELETE FROM indexed_files_fts WHERE rowid IN (SELECT rowid FROM indexed_files WHERE parent_path = ?)",
                    arrayOf(cleanParent)
                )
            }
            db.delete("indexed_files", "parent_path = ?", arrayOf(cleanParent))
            if (children.isNotEmpty()) {
                val delOldFtsStmt = if (ftsAvailable) {
                    db.compileStatement(
                        "DELETE FROM indexed_files_fts WHERE rowid IN (SELECT rowid FROM indexed_files WHERE path = ?)"
                    )
                } else {
                    null
                }
                val stmt = db.compileStatement(
                    """
                    INSERT OR REPLACE INTO indexed_files(
                        path, root_path, parent_path, name, is_directory,
                        size_bytes, last_modified_millis, extension, mime_type,
                        is_hidden, category
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """.trimIndent()
                )
                val ftsStmt = if (ftsAvailable) {
                    db.compileStatement(
                        "INSERT INTO indexed_files_fts(rowid, name_tokens, path_tokens, extension) VALUES (?, ?, ?, ?)"
                    )
                } else {
                    null
                }
                try {
                    for (entry in children) {
                        if (delOldFtsStmt != null) {
                            delOldFtsStmt.clearBindings()
                            delOldFtsStmt.bindString(1, entry.path)
                            delOldFtsStmt.executeUpdateDelete()
                        }
                        stmt.clearBindings()
                        stmt.bindString(1, entry.path)
                        stmt.bindString(2, rootPath)
                        stmt.bindString(3, cleanParent)
                        stmt.bindString(4, entry.name)
                        stmt.bindLong(5, if (entry.isDirectory) 1L else 0L)
                        stmt.bindLong(6, entry.sizeBytes.coerceAtLeast(0L))
                        stmt.bindLong(7, entry.lastModifiedMillis)
                        stmt.bindString(8, entry.extension)
                        stmt.bindString(9, entry.mimeType)
                        stmt.bindLong(10, if (entry.isHidden) 1L else 0L)
                        stmt.bindString(11, entry.category.name)
                        val rowId = stmt.executeInsert()
                        if (ftsStmt != null && rowId > 0L) {
                            ftsStmt.clearBindings()
                            ftsStmt.bindLong(1, rowId)
                            ftsStmt.bindString(2, FileExplorerSearchEngine.buildSearchableTokens(entry.name))
                            ftsStmt.bindString(3, FileExplorerSearchEngine.buildSearchableTokens(cleanParent))
                            ftsStmt.bindString(4, entry.extension.lowercase())
                            ftsStmt.executeInsert()
                        }
                    }
                } finally {
                    delOldFtsStmt?.close()
                    stmt.close()
                    ftsStmt?.close()
                }
            }
            val snap = ContentValues().apply {
                put("directory_path", cleanParent)
                put("dir_last_modified_millis", dirLastModifiedMillis)
                put("synced_at_millis", syncedAtMillis)
            }
            db.insertWithOnConflict("directory_snapshots", null, snap, SQLiteDatabase.CONFLICT_REPLACE)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun queryAllUnderPath(
        rootPath: String,
        scopePath: String,
        showHidden: Boolean
    ): List<FileEntry> {
        val cleanScope = scopePath.trimEnd('/')
        val where = StringBuilder("root_path = ?")
        val args = ArrayList<String>(4).apply { add(rootPath) }
        if (cleanScope != rootPath.trimEnd('/')) {
            where.append(" AND path >= ? AND path < ?")
            args.add("$cleanScope/")
            args.add("${cleanScope}0")
        }
        if (!showHidden) {
            where.append(" AND is_hidden = 0")
        }
        val sql = """
            SELECT path, name, is_directory, size_bytes, last_modified_millis,
                   extension, mime_type, is_hidden, category
            FROM indexed_files
            WHERE $where
        """.trimIndent()
        return readableDatabase.rawQuery(sql, args.toTypedArray()).use { cursor ->
            val list = ArrayList<FileEntry>(cursor.count.coerceAtLeast(0))
            while (cursor.moveToNext()) {
                list.add(cursor.toFileEntry())
            }
            list
        }
    }

    /**
     * High-speed SQLite-pushed search using FTS4 (`indexed_files_fts`) and B-tree index range scans
     * (`path >= ? AND path < ?` or `parent_path = ?`), avoiding full-table JVM deserialization.
     */
    fun searchIndexedFiles(
        rootPath: String,
        scopePath: String,
        includeSubfolders: Boolean,
        hints: FileSearchSqlHints,
        largeFileThresholdBytes: Long,
        recentCutoffMillis: Long,
        useFts: Boolean = true,
        useLikePreFilter: Boolean = false,
        limit: Int = Int.MAX_VALUE,
        skipSqlSort: Boolean = false
    ): List<FileEntry> {
        val db = readableDatabase
        val ftsExpr = if (useFts && hints.canUseFtsFastPath && hasSearchFtsTable(db)) {
            hints.ftsMatchExpression
        } else {
            null
        }
        val cleanScope = scopePath.trimEnd('/').ifEmpty { "/" }
        val cleanRoot = rootPath.trimEnd('/').ifEmpty { "/" }

        val fromClause = if (ftsExpr != null) {
            "indexed_files_fts INNER JOIN indexed_files f ON f.rowid = indexed_files_fts.rowid"
        } else {
            "indexed_files f"
        }

        val where = StringBuilder("f.root_path = ?")
        val args = ArrayList<String>(12).apply { add(rootPath) }

        if (ftsExpr != null) {
            where.append(" AND indexed_files_fts MATCH ?")
            args.add(ftsExpr)
        }

        if (!includeSubfolders) {
            where.append(" AND f.parent_path = ?")
            args.add(cleanScope)
        } else if (cleanScope != cleanRoot) {
            where.append(" AND f.path >= ? AND f.path < ?")
            args.add("$cleanScope/")
            args.add("${cleanScope}0")
        }

        if (!hints.showHidden) {
            where.append(" AND f.is_hidden = 0")
        }
        if (hints.foldersOnly) {
            where.append(" AND f.is_directory = 1")
        } else if (hints.filesOnly) {
            where.append(" AND f.is_directory = 0")
        }

        if (hints.extensions.isNotEmpty()) {
            where.append(" AND f.is_directory = 0 AND f.extension IN (")
            hints.extensions.forEachIndexed { idx, ext ->
                if (idx > 0) where.append(',')
                where.append('?')
                args.add(ext)
            }
            where.append(')')
        }

        val cat = hints.category
        if (cat != null && cat != FileCategory.ALL) {
            where.append(" AND f.is_directory = 0")
            when (cat) {
                FileCategory.LARGE_FILES -> {
                    where.append(" AND f.size_bytes >= ?")
                    args.add(largeFileThresholdBytes.toString())
                }
                FileCategory.RECENT -> {
                    where.append(" AND f.last_modified_millis >= ?")
                    args.add(recentCutoffMillis.toString())
                }
                else -> {
                    where.append(" AND f.category = ?")
                    args.add(cat.name)
                }
            }
        }

        if (hints.minSizeBytes != null) {
            where.append(" AND f.is_directory = 0 AND f.size_bytes >= ?")
            args.add(hints.minSizeBytes.toString())
        }
        if (hints.maxSizeBytes != null) {
            where.append(" AND f.is_directory = 0 AND f.size_bytes <= ?")
            args.add(hints.maxSizeBytes.toString())
        }
        if (hints.modifiedAfterMillis != null) {
            where.append(" AND f.last_modified_millis >= ?")
            args.add(hints.modifiedAfterMillis.toString())
        }
        if (hints.modifiedBeforeMillis != null) {
            where.append(" AND f.last_modified_millis <= ?")
            args.add(hints.modifiedBeforeMillis.toString())
        }

        for (pathFragment in hints.pathContains) {
            val escaped = escapeSqlLike(pathFragment)
            where.append(" AND LOWER(f.path) LIKE ? ESCAPE '\\'")
            args.add("%$escaped%")
        }

        if (ftsExpr == null && useLikePreFilter && hints.likeTokens.isNotEmpty()) {
            for (token in hints.likeTokens) {
                val escaped = escapeSqlLike(token)
                where.append(" AND (LOWER(f.name) LIKE ? ESCAPE '\\' OR LOWER(f.parent_path) LIKE ? ESCAPE '\\')")
                args.add("%$escaped%")
                args.add("%$escaped%")
            }
        }

        val hasBoundedLimit = limit > 0 && limit < Int.MAX_VALUE
        val orderClause = if (skipSqlSort && !hasBoundedLimit) {
            ""
        } else {
            " ORDER BY f.is_directory DESC, f.last_modified_millis DESC"
        }
        val limitClause = if (hasBoundedLimit) " LIMIT $limit" else ""
        val sql = """
            SELECT f.path, f.name, f.is_directory, f.size_bytes, f.last_modified_millis,
                   f.extension, f.mime_type, f.is_hidden, f.category
            FROM $fromClause
            WHERE $where$orderClause$limitClause
        """.trimIndent()

        return runCatching {
            db.rawQuery(sql, args.toTypedArray()).use { cursor ->
                val list = ArrayList<FileEntry>(256)
                while (cursor.moveToNext()) {
                    list.add(cursor.toFileEntry())
                }
                list
            }
        }.getOrElse {
            if (ftsExpr != null) {
                // Graceful fallback if FTS4 syntax or table encounters an unexpected issue
                searchIndexedFiles(
                    rootPath = rootPath,
                    scopePath = scopePath,
                    includeSubfolders = includeSubfolders,
                    hints = hints,
                    largeFileThresholdBytes = largeFileThresholdBytes,
                    recentCutoffMillis = recentCutoffMillis,
                    useFts = false,
                    useLikePreFilter = true,
                    limit = limit,
                    skipSqlSort = skipSqlSort
                )
            } else {
                emptyList()
            }
        }
    }

    /**
     * Uncapped, zero-ORDER-BY streaming SQLite scan for typo/diacritic fuzzy fallback across
     * the entire storage root. Evaluates [FileExplorerSearchEngine.scoreRawRow] directly on raw
     * cursor columns and only materializes [FileEntry] objects for rows that actually match.
     */
    fun streamFuzzySearchIndexedFiles(
        rootPath: String,
        scopePath: String,
        includeSubfolders: Boolean,
        compiled: FileExplorerSearchEngine.CompiledFileSearch,
        largeFileThresholdBytes: Long,
        recentCutoffMillis: Long,
        maxResults: Int = Int.MAX_VALUE,
        isCancelled: () -> Boolean = { false }
    ): List<FileEntry> {
        val db = readableDatabase
        val hints = compiled.sqlHints
        val cleanScope = scopePath.trimEnd('/').ifEmpty { "/" }
        val cleanRoot = rootPath.trimEnd('/').ifEmpty { "/" }

        val where = StringBuilder("f.root_path = ?")
        val args = ArrayList<String>(12).apply { add(rootPath) }

        if (!includeSubfolders) {
            where.append(" AND f.parent_path = ?")
            args.add(cleanScope)
        } else if (cleanScope != cleanRoot) {
            where.append(" AND f.path >= ? AND f.path < ?")
            args.add("$cleanScope/")
            args.add("${cleanScope}0")
        }

        if (!hints.showHidden) {
            where.append(" AND f.is_hidden = 0")
        }
        if (hints.foldersOnly) {
            where.append(" AND f.is_directory = 1")
        } else if (hints.filesOnly) {
            where.append(" AND f.is_directory = 0")
        }

        if (hints.extensions.isNotEmpty()) {
            where.append(" AND f.is_directory = 0 AND f.extension IN (")
            hints.extensions.forEachIndexed { idx, ext ->
                if (idx > 0) where.append(',')
                where.append('?')
                args.add(ext)
            }
            where.append(')')
        }

        val cat = hints.category
        if (cat != null && cat != FileCategory.ALL) {
            where.append(" AND f.is_directory = 0")
            when (cat) {
                FileCategory.LARGE_FILES -> {
                    where.append(" AND f.size_bytes >= ?")
                    args.add(largeFileThresholdBytes.toString())
                }
                FileCategory.RECENT -> {
                    where.append(" AND f.last_modified_millis >= ?")
                    args.add(recentCutoffMillis.toString())
                }
                else -> {
                    where.append(" AND f.category = ?")
                    args.add(cat.name)
                }
            }
        }

        if (hints.minSizeBytes != null) {
            where.append(" AND f.is_directory = 0 AND f.size_bytes >= ?")
            args.add(hints.minSizeBytes.toString())
        }
        if (hints.maxSizeBytes != null) {
            where.append(" AND f.is_directory = 0 AND f.size_bytes <= ?")
            args.add(hints.maxSizeBytes.toString())
        }
        if (hints.modifiedAfterMillis != null) {
            where.append(" AND f.last_modified_millis >= ?")
            args.add(hints.modifiedAfterMillis.toString())
        }
        if (hints.modifiedBeforeMillis != null) {
            where.append(" AND f.last_modified_millis <= ?")
            args.add(hints.modifiedBeforeMillis.toString())
        }
        for (pathFragment in hints.pathContains) {
            val escaped = escapeSqlLike(pathFragment)
            where.append(" AND LOWER(f.path) LIKE ? ESCAPE '\\'")
            args.add("%$escaped%")
        }

        val sql = """
            SELECT f.path, f.name, f.is_directory, f.size_bytes, f.last_modified_millis,
                   f.extension, f.mime_type, f.is_hidden, f.category
            FROM indexed_files f
            WHERE $where
        """.trimIndent()

        val scored = ArrayList<ScoredHit>(64)
        var scanned = 0
        runCatching {
            db.rawQuery(sql, args.toTypedArray()).use { cursor ->
                while (cursor.moveToNext()) {
                    if ((scanned++ and 255) == 0 && isCancelled()) return emptyList()
                    val path = cursor.getString(0) ?: continue
                    val name = cursor.getString(1) ?: continue
                    val isDir = cursor.getInt(2) != 0
                    val ext = cursor.getString(5) ?: ""
                    val score = FileExplorerSearchEngine.scoreRawRow(
                        path = path,
                        name = name,
                        isDirectory = isDir,
                        extension = ext,
                        compiled = compiled,
                        cleanScopeRoot = cleanScope
                    )
                    if (score > 0) {
                        scored.add(ScoredHit(cursor.toFileEntry(), score))
                    }
                }
            }
        }
        if (scored.isEmpty()) return emptyList()
        if (compiled.hasTextQuery) {
            scored.sortWith(
                compareByDescending<ScoredHit> { it.score }
                    .thenBy { it.entry.name.length }
                    .thenByDescending { it.entry.isDirectory }
                    .thenByDescending { it.entry.lastModifiedMillis }
            )
        } else {
            scored.sortWith(
                compareByDescending<ScoredHit> { it.entry.isDirectory }
                    .thenByDescending { it.entry.lastModifiedMillis }
            )
        }
        val outLimit = if (maxResults <= 0 || maxResults == Int.MAX_VALUE) scored.size else minOf(maxResults, scored.size)
        val out = ArrayList<FileEntry>(outLimit)
        for (i in 0 until outLimit) {
            out.add(scored[i].entry)
        }
        return out
    }

    /**
     * Fast SQLite candidate query for in-file content search: returns non-directory files
     * matching structural filters and content-searchable extensions within [maxFileSizeBytes],
     * ordered by most recently modified first.
     */
    fun queryContentSearchCandidates(
        rootPath: String,
        scopePath: String,
        includeSubfolders: Boolean,
        hints: FileSearchSqlHints,
        searchableExtensions: Set<String>,
        maxFileSizeBytes: Long,
        largeFileThresholdBytes: Long,
        recentCutoffMillis: Long,
        limit: Int = Int.MAX_VALUE
    ): List<FileEntry> {
        if (hints.foldersOnly || searchableExtensions.isEmpty()) return emptyList()
        val effectiveExts = if (hints.extensions.isNotEmpty()) {
            hints.extensions.intersect(searchableExtensions)
        } else {
            searchableExtensions
        }
        if (effectiveExts.isEmpty()) return emptyList()

        val db = readableDatabase
        val cleanScope = scopePath.trimEnd('/').ifEmpty { "/" }
        val cleanRoot = rootPath.trimEnd('/').ifEmpty { "/" }

        val where = StringBuilder("f.root_path = ? AND f.is_directory = 0 AND f.size_bytes > 0 AND f.size_bytes <= ?")
        val args = ArrayList<String>(effectiveExts.size + 12).apply {
            add(rootPath)
            add(maxFileSizeBytes.toString())
        }

        if (!includeSubfolders) {
            where.append(" AND f.parent_path = ?")
            args.add(cleanScope)
        } else if (cleanScope != cleanRoot) {
            where.append(" AND f.path >= ? AND f.path < ?")
            args.add("$cleanScope/")
            args.add("${cleanScope}0")
        }

        if (!hints.showHidden) {
            where.append(" AND f.is_hidden = 0")
        }

        where.append(" AND f.extension IN (")
        effectiveExts.forEachIndexed { idx, ext ->
            if (idx > 0) where.append(',')
            where.append('?')
            args.add(ext)
        }
        where.append(')')

        val cat = hints.category
        if (cat != null && cat != FileCategory.ALL) {
            when (cat) {
                FileCategory.LARGE_FILES -> {
                    where.append(" AND f.size_bytes >= ?")
                    args.add(largeFileThresholdBytes.toString())
                }
                FileCategory.RECENT -> {
                    where.append(" AND f.last_modified_millis >= ?")
                    args.add(recentCutoffMillis.toString())
                }
                else -> {
                    where.append(" AND f.category = ?")
                    args.add(cat.name)
                }
            }
        }

        if (hints.minSizeBytes != null) {
            where.append(" AND f.size_bytes >= ?")
            args.add(hints.minSizeBytes.toString())
        }
        if (hints.maxSizeBytes != null) {
            where.append(" AND f.size_bytes <= ?")
            args.add(hints.maxSizeBytes.toString())
        }
        if (hints.modifiedAfterMillis != null) {
            where.append(" AND f.last_modified_millis >= ?")
            args.add(hints.modifiedAfterMillis.toString())
        }
        if (hints.modifiedBeforeMillis != null) {
            where.append(" AND f.last_modified_millis <= ?")
            args.add(hints.modifiedBeforeMillis.toString())
        }
        for (pathFragment in hints.pathContains) {
            val escaped = escapeSqlLike(pathFragment)
            where.append(" AND LOWER(f.path) LIKE ? ESCAPE '\\'")
            args.add("%$escaped%")
        }

        val limitClause = if (limit > 0 && limit < Int.MAX_VALUE) " LIMIT $limit" else ""
        val sql = """
            SELECT f.path, f.name, f.is_directory, f.size_bytes, f.last_modified_millis,
                   f.extension, f.mime_type, f.is_hidden, f.category
            FROM indexed_files f
            WHERE $where
            ORDER BY f.last_modified_millis DESC$limitClause
        """.trimIndent()

        return runCatching {
            db.rawQuery(sql, args.toTypedArray()).use { cursor ->
                val list = ArrayList<FileEntry>(256)
                while (cursor.moveToNext()) {
                    list.add(cursor.toFileEntry())
                }
                list
            }
        }.getOrDefault(emptyList())
    }

    // -------------------------------------------------------------------------
    // Persistent Full-Storage FTS4 Content Index
    // -------------------------------------------------------------------------

    /**
     * Returns the next batch of unindexed or modified content-searchable files across the
     * ENTIRE storage root (no global cap — callers loop until this returns empty).
     */
    fun queryPendingContentIndexFiles(
        rootPath: String,
        searchableExtensions: Set<String>,
        maxFileSizeBytes: Long,
        batchSize: Int = 64
    ): List<FileEntry> {
        if (searchableExtensions.isEmpty() || batchSize <= 0) return emptyList()
        val db = readableDatabase
        val args = ArrayList<String>(searchableExtensions.size + 3).apply {
            add(rootPath)
            add(maxFileSizeBytes.toString())
        }
        val extPlaceholders = StringBuilder()
        searchableExtensions.forEachIndexed { idx, ext ->
            if (idx > 0) extPlaceholders.append(',')
            extPlaceholders.append('?')
            args.add(ext)
        }
        val sql = """
            SELECT f.path, f.name, f.is_directory, f.size_bytes, f.last_modified_millis,
                   f.extension, f.mime_type, f.is_hidden, f.category
            FROM indexed_files f
            LEFT JOIN file_content_meta cm ON cm.path = f.path
            WHERE f.root_path = ?
              AND f.is_directory = 0
              AND f.size_bytes > 0
              AND f.size_bytes <= ?
              AND f.extension IN ($extPlaceholders)
              AND (cm.path IS NULL OR cm.last_modified_millis != f.last_modified_millis OR cm.size_bytes != f.size_bytes)
            ORDER BY f.last_modified_millis DESC
            LIMIT $batchSize
        """.trimIndent()
        return runCatching {
            db.rawQuery(sql, args.toTypedArray()).use { cursor ->
                val list = ArrayList<FileEntry>(cursor.count.coerceAtLeast(0))
                while (cursor.moveToNext()) {
                    list.add(cursor.toFileEntry())
                }
                list
            }
        }.getOrDefault(emptyList())
    }

    /**
     * Upserts a batch of extracted file contents into `file_content_meta` + `file_content_fts`
     * in a single fast WAL transaction. Empty bodies are still recorded in `file_content_meta`
     * so unchanged binary/image-only files are never re-read on future syncs.
     */
    fun upsertIndexedContents(rootPath: String, items: List<IndexedContentEntry>) {
        if (items.isEmpty()) return
        val db = writableDatabase
        val hasFts = hasContentFtsTable(db)
        val now = System.currentTimeMillis()
        db.beginTransaction()
        try {
            val lookupStmt = db.compileStatement("SELECT rowid FROM file_content_meta WHERE path = ?")
            val deleteFtsStmt = if (hasFts) {
                db.compileStatement("DELETE FROM file_content_fts WHERE rowid = ?")
            } else null
            val upsertMetaStmt = db.compileStatement(
                """
                INSERT OR REPLACE INTO file_content_meta(path, root_path, last_modified_millis, size_bytes, indexed_at_millis)
                VALUES (?, ?, ?, ?, ?)
                """.trimIndent()
            )
            val insertFtsStmt = if (hasFts) {
                db.compileStatement("INSERT INTO file_content_fts(rowid, body) VALUES (?, ?)")
            } else null
            try {
                for (item in items) {
                    if (deleteFtsStmt != null) {
                        val existingRowId = runCatching {
                            lookupStmt.clearBindings()
                            lookupStmt.bindString(1, item.path)
                            lookupStmt.simpleQueryForLong()
                        }.getOrNull()
                        if (existingRowId != null) {
                            deleteFtsStmt.clearBindings()
                            deleteFtsStmt.bindLong(1, existingRowId)
                            deleteFtsStmt.executeUpdateDelete()
                        }
                    }
                    upsertMetaStmt.clearBindings()
                    upsertMetaStmt.bindString(1, item.path)
                    upsertMetaStmt.bindString(2, rootPath)
                    upsertMetaStmt.bindLong(3, item.lastModifiedMillis)
                    upsertMetaStmt.bindLong(4, item.sizeBytes)
                    upsertMetaStmt.bindLong(5, now)
                    val newRowId = upsertMetaStmt.executeInsert()

                    if (insertFtsStmt != null && newRowId > 0L && item.body.isNotBlank()) {
                        insertFtsStmt.clearBindings()
                        insertFtsStmt.bindLong(1, newRowId)
                        insertFtsStmt.bindString(2, item.body)
                        insertFtsStmt.executeInsert()
                    }
                }
            } finally {
                lookupStmt.close()
                deleteFtsStmt?.close()
                upsertMetaStmt.close()
                insertFtsStmt?.close()
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /**
     * Removes content-index rows for files that have been deleted from `indexed_files`.
     */
    fun pruneStaleContentIndex(rootPath: String) {
        val db = writableDatabase
        val hasFts = hasContentFtsTable(db)
        db.beginTransaction()
        try {
            if (hasFts) {
                db.execSQL(
                    """
                    DELETE FROM file_content_fts
                    WHERE rowid IN (
                        SELECT cm.rowid FROM file_content_meta cm
                        LEFT JOIN indexed_files f ON f.path = cm.path
                        WHERE cm.root_path = ? AND f.path IS NULL
                    )
                    """.trimIndent(),
                    arrayOf(rootPath)
                )
            }
            db.execSQL(
                """
                DELETE FROM file_content_meta
                WHERE root_path = ?
                  AND NOT EXISTS (SELECT 1 FROM indexed_files f WHERE f.path = file_content_meta.path)
                """.trimIndent(),
                arrayOf(rootPath)
            )
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun getContentIndexStats(
        rootPath: String,
        searchableExtensions: Set<String>,
        maxFileSizeBytes: Long
    ): ContentIndexStats {
        if (searchableExtensions.isEmpty()) return ContentIndexStats(0, 0)
        val db = readableDatabase
        val args = ArrayList<String>(searchableExtensions.size + 2).apply {
            add(rootPath)
            add(maxFileSizeBytes.toString())
        }
        val extPlaceholders = StringBuilder()
        searchableExtensions.forEachIndexed { idx, ext ->
            if (idx > 0) extPlaceholders.append(',')
            extPlaceholders.append('?')
            args.add(ext)
        }
        val sql = """
            SELECT COUNT(*),
                   SUM(CASE WHEN cm.path IS NOT NULL AND cm.last_modified_millis = f.last_modified_millis AND cm.size_bytes = f.size_bytes THEN 1 ELSE 0 END)
            FROM indexed_files f
            LEFT JOIN file_content_meta cm ON cm.path = f.path
            WHERE f.root_path = ?
              AND f.is_directory = 0
              AND f.size_bytes > 0
              AND f.size_bytes <= ?
              AND f.extension IN ($extPlaceholders)
        """.trimIndent()
        return runCatching {
            db.rawQuery(sql, args.toTypedArray()).use { c ->
                if (c.moveToFirst()) {
                    val total = c.getInt(0)
                    val indexed = if (c.isNull(1)) 0 else c.getInt(1)
                    ContentIndexStats(indexedCount = indexed, totalSearchableCount = total)
                } else {
                    ContentIndexStats(0, 0)
                }
            }
        }.getOrDefault(ContentIndexStats(0, 0))
    }

    /**
     * O(log N) full-storage SQLite FTS4 content search across ALL indexed files on the device
     * (no candidate cap), returning matched [FileEntry] rows with SQLite-generated snippets.
     */
    fun searchIndexedContentsFts(
        rootPath: String,
        scopePath: String,
        includeSubfolders: Boolean,
        hints: FileSearchSqlHints,
        ftsExpression: String,
        largeFileThresholdBytes: Long,
        recentCutoffMillis: Long,
        limit: Int = Int.MAX_VALUE
    ): List<FileContentMatch> {
        val db = readableDatabase
        if (!hasContentFtsTable(db) || ftsExpression.isBlank()) return emptyList()
        val cleanScope = scopePath.trimEnd('/').ifEmpty { "/" }
        val cleanRoot = rootPath.trimEnd('/').ifEmpty { "/" }

        val where = StringBuilder("cf.body MATCH ? AND f.root_path = ? AND f.is_directory = 0")
        val args = ArrayList<String>(16).apply {
            add(ftsExpression)
            add(rootPath)
        }
        appendContentStructuralWhere(
            where = where,
            args = args,
            cleanRoot = cleanRoot,
            cleanScope = cleanScope,
            includeSubfolders = includeSubfolders,
            hints = hints,
            largeFileThresholdBytes = largeFileThresholdBytes,
            recentCutoffMillis = recentCutoffMillis
        )

        val limitClause = if (limit > 0 && limit < Int.MAX_VALUE) " LIMIT $limit" else ""
        val sql = """
            SELECT f.path, f.name, f.is_directory, f.size_bytes, f.last_modified_millis,
                   f.extension, f.mime_type, f.is_hidden, f.category,
                   snippet(file_content_fts, '', '', '…', 0, -18)
            FROM file_content_fts cf
            INNER JOIN file_content_meta cm ON cm.rowid = cf.rowid
            INNER JOIN indexed_files f ON f.path = cm.path
            WHERE $where
            ORDER BY f.last_modified_millis DESC$limitClause
        """.trimIndent()

        return runCatching {
            db.rawQuery(sql, args.toTypedArray()).use { cursor ->
                val list = ArrayList<FileContentMatch>(64)
                while (cursor.moveToNext()) {
                    val entry = cursor.toFileEntry()
                    val rawSnippet = WHITESPACE_REGEX.replace(cursor.getString(9).orEmpty(), " ").trim()
                    list.add(FileContentMatch(entry = entry, score = 700, snippet = rawSnippet))
                }
                list
            }
        }.getOrDefault(emptyList())
    }

    /**
     * Streaming SQLite content scan for regex, wildcard (`*`, `?`), or complex queries that
     * cannot be expressed directly in FTS4 `MATCH`, still avoiding disk I/O and ZIP/PDF re-parsing.
     */
    fun scanIndexedContentsInDb(
        rootPath: String,
        scopePath: String,
        includeSubfolders: Boolean,
        hints: FileSearchSqlHints,
        compiled: FileExplorerSearchEngine.CompiledFileSearch,
        largeFileThresholdBytes: Long,
        recentCutoffMillis: Long,
        limit: Int = Int.MAX_VALUE,
        isCancelled: () -> Boolean = { false }
    ): List<FileContentMatch> {
        val db = readableDatabase
        if (!hasContentFtsTable(db)) return emptyList()
        val cleanScope = scopePath.trimEnd('/').ifEmpty { "/" }
        val cleanRoot = rootPath.trimEnd('/').ifEmpty { "/" }

        val where = StringBuilder("f.root_path = ? AND f.is_directory = 0")
        val args = ArrayList<String>(16).apply { add(rootPath) }
        appendContentStructuralWhere(
            where = where,
            args = args,
            cleanRoot = cleanRoot,
            cleanScope = cleanScope,
            includeSubfolders = includeSubfolders,
            hints = hints,
            largeFileThresholdBytes = largeFileThresholdBytes,
            recentCutoffMillis = recentCutoffMillis
        )

        val sql = """
            SELECT f.path, f.name, f.is_directory, f.size_bytes, f.last_modified_millis,
                   f.extension, f.mime_type, f.is_hidden, f.category, cf.body
            FROM file_content_fts cf
            INNER JOIN file_content_meta cm ON cm.rowid = cf.rowid
            INNER JOIN indexed_files f ON f.path = cm.path
            WHERE $where
            ORDER BY f.last_modified_millis DESC
        """.trimIndent()

        return runCatching {
            db.rawQuery(sql, args.toTypedArray()).use { cursor ->
                val matches = ArrayList<FileContentMatch>(64)
                val hasBoundedLimit = limit > 0 && limit < Int.MAX_VALUE
                var scanned = 0
                while (cursor.moveToNext()) {
                    if ((scanned++ and 63) == 0 && isCancelled()) return emptyList()
                    val body = cursor.getString(9) ?: continue
                    val hit = FileExplorerSearchEngine.matchContentText(body, compiled) ?: continue
                    val entry = cursor.toFileEntry()
                    val snippet = FileContentSearchEngine.buildSnippet(body, hit.matchStart, hit.matchLength)
                    matches.add(FileContentMatch(entry = entry, score = hit.score, snippet = snippet))
                    if (hasBoundedLimit && matches.size >= limit) break
                }
                matches
            }
        }.getOrDefault(emptyList())
    }

    private fun appendContentStructuralWhere(
        where: StringBuilder,
        args: ArrayList<String>,
        cleanRoot: String,
        cleanScope: String,
        includeSubfolders: Boolean,
        hints: FileSearchSqlHints,
        largeFileThresholdBytes: Long,
        recentCutoffMillis: Long
    ) {
        if (!includeSubfolders) {
            where.append(" AND f.parent_path = ?")
            args.add(cleanScope)
        } else if (cleanScope != cleanRoot) {
            where.append(" AND f.path >= ? AND f.path < ?")
            args.add("$cleanScope/")
            args.add("${cleanScope}0")
        }
        if (!hints.showHidden) {
            where.append(" AND f.is_hidden = 0")
        }
        if (hints.extensions.isNotEmpty()) {
            where.append(" AND f.extension IN (")
            hints.extensions.forEachIndexed { idx, ext ->
                if (idx > 0) where.append(',')
                where.append('?')
                args.add(ext)
            }
            where.append(')')
        }
        val cat = hints.category
        if (cat != null && cat != FileCategory.ALL) {
            when (cat) {
                FileCategory.LARGE_FILES -> {
                    where.append(" AND f.size_bytes >= ?")
                    args.add(largeFileThresholdBytes.toString())
                }
                FileCategory.RECENT -> {
                    where.append(" AND f.last_modified_millis >= ?")
                    args.add(recentCutoffMillis.toString())
                }
                else -> {
                    where.append(" AND f.category = ?")
                    args.add(cat.name)
                }
            }
        }
        if (hints.minSizeBytes != null) {
            where.append(" AND f.size_bytes >= ?")
            args.add(hints.minSizeBytes.toString())
        }
        if (hints.maxSizeBytes != null) {
            where.append(" AND f.size_bytes <= ?")
            args.add(hints.maxSizeBytes.toString())
        }
        if (hints.modifiedAfterMillis != null) {
            where.append(" AND f.last_modified_millis >= ?")
            args.add(hints.modifiedAfterMillis.toString())
        }
        if (hints.modifiedBeforeMillis != null) {
            where.append(" AND f.last_modified_millis <= ?")
            args.add(hints.modifiedBeforeMillis.toString())
        }
        for (pathFragment in hints.pathContains) {
            val escaped = escapeSqlLike(pathFragment)
            where.append(" AND LOWER(f.path) LIKE ? ESCAPE '\\'")
            args.add("%$escaped%")
        }
    }

    private fun escapeSqlLike(value: String): String {
        val sb = StringBuilder(value.length + 4)
        for (ch in value) {
            when (ch) {
                '\\', '%', '_' -> sb.append('\\').append(ch)
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    // -------------------------------------------------------------------------
    // Folder Size Cache
    // -------------------------------------------------------------------------

    fun getCachedFolderSize(folderPath: String, maxAgeMillis: Long = 10L * 60L * 1000L): Long? {
        val cutoff = System.currentTimeMillis() - maxAgeMillis
        return readableDatabase.rawQuery(
            "SELECT size_bytes FROM folder_size_cache WHERE folder_path = ? AND updated_millis >= ?",
            arrayOf(folderPath, cutoff.toString())
        ).use { cursor ->
            if (cursor.moveToFirst()) cursor.getLong(0) else null
        }
    }

    fun saveCachedFolderSize(folderPath: String, sizeBytes: Long, fileCount: Int, folderCount: Int) {
        val cv = ContentValues().apply {
            put("folder_path", folderPath)
            put("size_bytes", sizeBytes.coerceAtLeast(0L))
            put("file_count", fileCount)
            put("folder_count", folderCount)
            put("updated_millis", System.currentTimeMillis())
        }
        writableDatabase.insertWithOnConflict("folder_size_cache", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    // -------------------------------------------------------------------------
    // Recent Folders
    // -------------------------------------------------------------------------

    fun loadRecentFolders(limit: Int = Int.MAX_VALUE): List<String> {
        return readableDatabase.rawQuery(
            "SELECT path FROM recent_folders ORDER BY visited_at_millis DESC LIMIT ?",
            arrayOf(limit.coerceAtLeast(1).toString())
        ).use { cursor ->
            val list = ArrayList<String>(cursor.count.coerceAtLeast(0))
            while (cursor.moveToNext()) {
                list.add(cursor.getString(0))
            }
            list
        }
    }

    fun recordRecentFolder(path: String, maxEntries: Int = Int.MAX_VALUE) {
        val clean = path.trim()
        if (clean.isEmpty()) return
        val db = writableDatabase
        db.beginTransactionNonExclusive()
        try {
            val cv = ContentValues().apply {
                put("path", clean)
                put("visited_at_millis", System.currentTimeMillis())
            }
            db.insertWithOnConflict("recent_folders", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            db.execSQL(
                """
                DELETE FROM recent_folders
                WHERE path NOT IN (
                    SELECT path FROM recent_folders
                    ORDER BY visited_at_millis DESC
                    LIMIT ?
                )
                """.trimIndent(),
                arrayOf(maxEntries.coerceAtLeast(1))
            )
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun replaceRecentFolders(paths: List<String>, maxEntries: Int = Int.MAX_VALUE) {
        val db = writableDatabase
        db.beginTransactionNonExclusive()
        try {
            db.delete("recent_folders", null, null)
            val now = System.currentTimeMillis()
            paths.take(maxEntries).forEachIndexed { idx, raw ->
                val clean = raw.trim()
                if (clean.isNotEmpty()) {
                    val cv = ContentValues().apply {
                        put("path", clean)
                        put("visited_at_millis", now - idx)
                    }
                    db.insertWithOnConflict("recent_folders", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun clearRecentFolders() {
        writableDatabase.delete("recent_folders", null, null)
    }

    // -------------------------------------------------------------------------
    // Custom Bookmarks
    // -------------------------------------------------------------------------

    fun loadCustomBookmarks(): List<QuickBookmark> {
        return readableDatabase.rawQuery(
            "SELECT path, label FROM custom_bookmarks ORDER BY label COLLATE NOCASE ASC",
            null
        ).use { cursor ->
            val list = ArrayList<QuickBookmark>(cursor.count.coerceAtLeast(0))
            while (cursor.moveToNext()) {
                val path = cursor.getString(0)
                val label = cursor.getString(1)
                val file = File(path)
                if (file.exists()) {
                    list.add(
                        QuickBookmark(
                            label = label.ifBlank { file.name.ifBlank { path } },
                            path = path,
                            isCustom = true,
                            isDirectory = file.isDirectory
                        )
                    )
                }
            }
            list
        }
    }

    fun hasAnyCustomBookmarks(): Boolean {
        return readableDatabase.rawQuery("SELECT 1 FROM custom_bookmarks LIMIT 1", null).use { it.moveToFirst() }
    }

    fun toggleCustomBookmark(directoryPath: String): Boolean {
        val db = writableDatabase
        val exists = db.rawQuery(
            "SELECT 1 FROM custom_bookmarks WHERE path = ? LIMIT 1",
            arrayOf(directoryPath)
        ).use { it.moveToFirst() }
        return if (exists) {
            db.delete("custom_bookmarks", "path = ?", arrayOf(directoryPath))
            false
        } else {
            val label = File(directoryPath).name.ifBlank { directoryPath }
            val cv = ContentValues().apply {
                put("path", directoryPath)
                put("label", label)
                put("created_at_millis", System.currentTimeMillis())
            }
            db.insertWithOnConflict("custom_bookmarks", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            true
        }
    }

    fun seedCustomBookmarks(paths: Collection<String>) {
        if (paths.isEmpty()) return
        val db = writableDatabase
        db.beginTransactionNonExclusive()
        try {
            val now = System.currentTimeMillis()
            for (path in paths) {
                val file = File(path)
                if (file.exists()) {
                    val cv = ContentValues().apply {
                        put("path", file.absolutePath)
                        put("label", file.name.ifBlank { file.absolutePath })
                        put("created_at_millis", now)
                    }
                    db.insertWithOnConflict("custom_bookmarks", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    // -------------------------------------------------------------------------
    // Per-Folder & Per-Category Display Overrides
    // -------------------------------------------------------------------------

    fun loadAllFolderOverrides(): Map<String, FolderDisplayOverride> {
        val result = LinkedHashMap<String, FolderDisplayOverride>()
        readableDatabase.rawQuery(
            """
            SELECT directory_path, view_mode, grid_columns, sort_field,
                   sort_ascending, sort_folders_first, group_by,
                   show_hidden, show_folder_sizes
            FROM folder_display_overrides
            ORDER BY updated_millis ASC
            """.trimIndent(),
            null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val path = cursor.getString(0)
                val viewMode = if (cursor.isNull(1)) null else {
                    FileViewMode.entries.firstOrNull { it.name == cursor.getString(1) }
                }
                val gridCols = if (cursor.isNull(2)) null else cursor.getInt(2).coerceIn(1, 6)
                val sortOrder = if (cursor.isNull(3)) null else {
                    val field = FileSortField.entries.firstOrNull { it.name == cursor.getString(3) }
                        ?: FileSortField.NAME
                    FileSortOrder(
                        field = field,
                        ascending = if (cursor.isNull(4)) true else cursor.getInt(4) != 0,
                        foldersFirst = if (cursor.isNull(5)) true else cursor.getInt(5) != 0
                    )
                }
                val groupBy = if (cursor.isNull(6)) null else {
                    FileGroupBy.entries.firstOrNull { it.name == cursor.getString(6) }
                }
                val showHidden = if (cursor.isNull(7)) null else cursor.getInt(7) != 0
                val showFolderSizes = if (cursor.isNull(8)) null else cursor.getInt(8) != 0
                result[path] = FolderDisplayOverride(
                    viewMode = viewMode,
                    gridColumns = gridCols,
                    sortOrder = sortOrder,
                    groupBy = groupBy,
                    showHidden = showHidden,
                    showFolderSizes = showFolderSizes
                )
            }
        }
        return result
    }

    fun saveFolderOverride(directoryPath: String, override: FolderDisplayOverride) {
        if (directoryPath.isBlank()) return
        val cv = ContentValues().apply {
            put("directory_path", directoryPath)
            if (override.viewMode != null) put("view_mode", override.viewMode.name) else putNull("view_mode")
            if (override.gridColumns != null) put("grid_columns", override.gridColumns.coerceIn(1, 6)) else putNull("grid_columns")
            if (override.sortOrder != null) {
                put("sort_field", override.sortOrder.field.name)
                put("sort_ascending", if (override.sortOrder.ascending) 1 else 0)
                put("sort_folders_first", if (override.sortOrder.foldersFirst) 1 else 0)
            } else {
                putNull("sort_field")
                putNull("sort_ascending")
                putNull("sort_folders_first")
            }
            if (override.groupBy != null) put("group_by", override.groupBy.name) else putNull("group_by")
            if (override.showHidden != null) put("show_hidden", if (override.showHidden) 1 else 0) else putNull("show_hidden")
            if (override.showFolderSizes != null) put("show_folder_sizes", if (override.showFolderSizes) 1 else 0) else putNull("show_folder_sizes")
            put("updated_millis", System.currentTimeMillis())
        }
        writableDatabase.insertWithOnConflict("folder_display_overrides", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun clearFolderOverride(directoryPath: String) {
        if (directoryPath.isBlank()) return
        writableDatabase.delete("folder_display_overrides", "directory_path = ?", arrayOf(directoryPath))
    }

    private fun parentDirOf(path: String, fallback: String): String {
        val idx = path.lastIndexOf('/')
        return if (idx > 0) path.substring(0, idx) else fallback
    }

    private fun Cursor.toFileEntry(): FileEntry {
        val catName = getString(8)
        val category = FileCategory.entries.firstOrNull { it.name == catName } ?: FileCategory.ALL
        return FileEntry(
            path = getString(0),
            name = getString(1),
            isDirectory = getInt(2) != 0,
            sizeBytes = getLong(3),
            lastModifiedMillis = getLong(4),
            extension = getString(5),
            mimeType = getString(6),
            childCount = -1,
            isHidden = getInt(7) != 0,
            canRead = true,
            canWrite = true,
            category = category
        )
    }

    companion object {
        const val DATABASE_NAME = "eye_file_explorer.db"
        const val DATABASE_VERSION = 6
        private val WHITESPACE_REGEX = Regex("\\s+")

        @Volatile
        private var instance: FileExplorerDatabase? = null

        fun getInstance(context: Context): FileExplorerDatabase {
            return instance ?: synchronized(this) {
                instance ?: FileExplorerDatabase(context.applicationContext).also { instance = it }
            }
        }

        fun resetInstanceForRestore() {
            synchronized(this) {
                runCatching { instance?.close() }
                instance = null
            }
        }
    }
}
