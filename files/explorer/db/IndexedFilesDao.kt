package com.amresalehin.emregallery.files.explorer

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.amresalehin.emregallery.files.explorer.FileExplorerSqlHelpers.toFileEntry

/**
 * DAO for `indexed_files`, `indexed_files_fts`, `index_sync_state`, and `directory_snapshots`:
 * sync checkpoints, bulk/incremental root sync, category queries, and fast directory snapshots.
 */
class IndexedFilesDao internal constructor(
    private val dbProvider: SQLiteOpenHelper,
    private val schema: FileExplorerSchema
) {

    fun lastSyncedMillis(rootPath: String): Long? {
        return dbProvider.readableDatabase.rawQuery(
            "SELECT last_synced_millis FROM index_sync_state WHERE root_path = ?",
            arrayOf(rootPath)
        ).use { cursor ->
            if (cursor.moveToFirst()) cursor.getLong(0) else null
        }
    }

    fun loadSyncCheckpoint(rootPath: String): IndexSyncCheckpoint? {
        return dbProvider.readableDatabase.rawQuery(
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
        val db = dbProvider.writableDatabase
        db.beginTransactionNonExclusive()
        try {
            val ftsAvailable = schema.hasSearchFtsTable(db)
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
                    val parentPath = FileExplorerSqlHelpers.parentDirOf(entry.path, rootPath)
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
        val db = dbProvider.writableDatabase
        db.beginTransactionNonExclusive()
        try {
            val ftsAvailable = schema.hasSearchFtsTable(db)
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
                        val parentPath = FileExplorerSqlHelpers.parentDirOf(entry.path, rootPath)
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
        return dbProvider.readableDatabase.rawQuery(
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
        val db = dbProvider.writableDatabase
        db.beginTransactionNonExclusive()
        try {
            val ftsAvailable = schema.hasSearchFtsTable(db)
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
                    val parentPath = FileExplorerSqlHelpers.parentDirOf(entry.path, rootPath)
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
        val db = dbProvider.writableDatabase
        db.beginTransactionNonExclusive()
        try {
            val ftsAvailable = schema.hasSearchFtsTable(db)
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
                val parent = FileExplorerSqlHelpers.parentDirOf(clean, "")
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
        return dbProvider.readableDatabase.rawQuery(sql, args.toTypedArray()).use { cursor ->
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
        dbProvider.readableDatabase.rawQuery(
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
        dbProvider.readableDatabase.rawQuery(
            """
            SELECT COUNT(*)
            FROM indexed_files
            WHERE root_path = ? AND is_directory = 0$hiddenClause AND size_bytes >= ?
            """.trimIndent(),
            arrayOf(rootPath, largeFileThresholdBytes.toString())
        ).use { cursor ->
            if (cursor.moveToFirst()) counts[FileCategory.LARGE_FILES] = cursor.getInt(0)
        }
        dbProvider.readableDatabase.rawQuery(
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
        return dbProvider.readableDatabase.rawQuery(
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
        dbProvider.writableDatabase.delete("directory_snapshots", "directory_path = ?", arrayOf(clean))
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
        return dbProvider.readableDatabase.rawQuery(sql, arrayOf(cleanParent)).use { cursor ->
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
        val db = dbProvider.writableDatabase
        db.beginTransactionNonExclusive()
        try {
            val ftsAvailable = schema.hasSearchFtsTable(db)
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
        return dbProvider.readableDatabase.rawQuery(sql, args.toTypedArray()).use { cursor ->
            val list = ArrayList<FileEntry>(cursor.count.coerceAtLeast(0))
            while (cursor.moveToNext()) {
                list.add(cursor.toFileEntry())
            }
            list
        }
    }
}
