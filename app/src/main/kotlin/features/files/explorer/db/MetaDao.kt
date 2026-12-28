package com.amresalehin.emregallery.files.explorer

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.io.File

/**
 * DAO for explorer metadata tables:
 * - `folder_size_cache`
 * - `recent_folders`
 * - `custom_bookmarks`
 * - `folder_display_overrides`
 */
class ExplorerMetadataDao internal constructor(
    private val dbProvider: SQLiteOpenHelper
) {

    // -------------------------------------------------------------------------
    // Folder Size Cache
    // -------------------------------------------------------------------------

    fun getCachedFolderSize(folderPath: String, maxAgeMillis: Long = 10L * 60L * 1000L): Long? {
        val cutoff = System.currentTimeMillis() - maxAgeMillis
        return dbProvider.readableDatabase.rawQuery(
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
        dbProvider.writableDatabase.insertWithOnConflict("folder_size_cache", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    // -------------------------------------------------------------------------
    // Recent Folders
    // -------------------------------------------------------------------------

    fun loadRecentFolders(limit: Int = Int.MAX_VALUE): List<String> {
        return dbProvider.readableDatabase.rawQuery(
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
        val db = dbProvider.writableDatabase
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
        val db = dbProvider.writableDatabase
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
        dbProvider.writableDatabase.delete("recent_folders", null, null)
    }

    // -------------------------------------------------------------------------
    // Custom Bookmarks
    // -------------------------------------------------------------------------

    fun loadCustomBookmarks(): List<QuickBookmark> {
        return dbProvider.readableDatabase.rawQuery(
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
        return dbProvider.readableDatabase.rawQuery("SELECT 1 FROM custom_bookmarks LIMIT 1", null).use { it.moveToFirst() }
    }

    fun toggleCustomBookmark(directoryPath: String): Boolean {
        val db = dbProvider.writableDatabase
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
        val db = dbProvider.writableDatabase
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
        dbProvider.readableDatabase.rawQuery(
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
        dbProvider.writableDatabase.insertWithOnConflict("folder_display_overrides", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun clearFolderOverride(directoryPath: String) {
        if (directoryPath.isBlank()) return
        dbProvider.writableDatabase.delete("folder_display_overrides", "directory_path = ?", arrayOf(directoryPath))
    }
}
