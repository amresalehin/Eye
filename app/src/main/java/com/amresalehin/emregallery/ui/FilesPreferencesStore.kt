package com.amresalehin.emregallery.ui

import android.content.Context
import androidx.compose.runtime.Immutable
import com.amresalehin.emregallery.files.FileCategory
import com.amresalehin.emregallery.files.FileGroupBy
import com.amresalehin.emregallery.files.FileSortField
import com.amresalehin.emregallery.files.FileSortOrder
import com.amresalehin.emregallery.files.FileViewMode
import org.json.JSONArray
import java.io.File

@Immutable
data class FileExplorerTab(
    val id: String,
    val volumeRoot: String,
    val currentPath: String,
    val activeCategory: FileCategory? = null,
    val isOnLanding: Boolean = true
) {
    val displayTitle: String
        get() = when {
            activeCategory != null -> activeCategory.label
            isOnLanding -> "Files"
            currentPath == volumeRoot -> "Internal storage"
            else -> File(currentPath).name.ifBlank { "Storage" }
        }
}

object FilesPreferencesStore {
    private const val PREFS_NAME = "eye_files_ui_prefs"
    private const val KEY_SORT_FIELD = "sort_field"
    private const val KEY_SORT_ASCENDING = "sort_ascending"
    private const val KEY_SORT_FOLDERS_FIRST = "sort_folders_first"
    private const val KEY_GROUP_BY = "group_by"
    private const val KEY_VIEW_MODE = "view_mode"
    private const val KEY_GRID_COLUMNS = "grid_columns"
    private const val KEY_SHOW_HIDDEN = "show_hidden"
    private const val KEY_RECENT_DIRECTORIES = "recent_directories"
    private const val MAX_RECENT_DIRECTORIES = 8

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun loadSortOrder(context: Context): FileSortOrder {
        val sp = prefs(context)
        val rawField = sp.getString(KEY_SORT_FIELD, FileSortField.NAME.name)
        val field = FileSortField.entries.firstOrNull { it.name == rawField } ?: FileSortField.NAME
        val ascending = sp.getBoolean(KEY_SORT_ASCENDING, true)
        val foldersFirst = sp.getBoolean(KEY_SORT_FOLDERS_FIRST, true)
        return FileSortOrder(
            field = field,
            ascending = ascending,
            foldersFirst = foldersFirst
        )
    }

    fun saveSortOrder(context: Context, sortOrder: FileSortOrder) {
        prefs(context).edit()
            .putString(KEY_SORT_FIELD, sortOrder.field.name)
            .putBoolean(KEY_SORT_ASCENDING, sortOrder.ascending)
            .putBoolean(KEY_SORT_FOLDERS_FIRST, sortOrder.foldersFirst)
            .apply()
    }

    fun loadGroupBy(context: Context): FileGroupBy {
        val raw = prefs(context).getString(KEY_GROUP_BY, FileGroupBy.NONE.name)
        return FileGroupBy.entries.firstOrNull { it.name == raw } ?: FileGroupBy.NONE
    }

    fun saveGroupBy(context: Context, groupBy: FileGroupBy) {
        prefs(context).edit()
            .putString(KEY_GROUP_BY, groupBy.name)
            .apply()
    }

    fun loadViewMode(context: Context): FileViewMode {
        val raw = prefs(context).getString(KEY_VIEW_MODE, FileViewMode.LIST.name)
        return FileViewMode.entries.firstOrNull { it.name == raw } ?: FileViewMode.LIST
    }

    fun saveViewMode(context: Context, viewMode: FileViewMode) {
        prefs(context).edit()
            .putString(KEY_VIEW_MODE, viewMode.name)
            .apply()
    }

    fun loadGridColumns(context: Context): Int {
        return prefs(context).getInt(KEY_GRID_COLUMNS, 3).coerceIn(1, 6)
    }

    fun saveGridColumns(context: Context, columns: Int) {
        prefs(context).edit()
            .putInt(KEY_GRID_COLUMNS, columns.coerceIn(1, 6))
            .apply()
    }

    fun loadShowHidden(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_SHOW_HIDDEN, false)
    }

    fun saveShowHidden(context: Context, showHidden: Boolean) {
        prefs(context).edit()
            .putBoolean(KEY_SHOW_HIDDEN, showHidden)
            .apply()
    }

    fun loadRecentDirectories(context: Context): List<String> {
        val raw = prefs(context).getString(KEY_RECENT_DIRECTORIES, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            val result = ArrayList<String>(array.length().coerceAtMost(MAX_RECENT_DIRECTORIES))
            val seen = HashSet<String>()
            for (i in 0 until array.length()) {
                val path = array.optString(i).trim()
                if (path.isNotEmpty() && seen.add(path)) {
                    result.add(path)
                    if (result.size >= MAX_RECENT_DIRECTORIES) break
                }
            }
            result
        }.getOrDefault(emptyList())
    }

    fun saveRecentDirectories(context: Context, directories: List<String>) {
        val sanitized = ArrayList<String>(MAX_RECENT_DIRECTORIES)
        val seen = HashSet<String>()
        for (rawPath in directories) {
            val normalized = rawPath.trim()
            if (normalized.isNotEmpty() && seen.add(normalized)) {
                sanitized.add(normalized)
                if (sanitized.size >= MAX_RECENT_DIRECTORIES) break
            }
        }
        val array = JSONArray()
        sanitized.forEach { array.put(it) }
        prefs(context).edit()
            .putString(KEY_RECENT_DIRECTORIES, array.toString())
            .apply()
    }

    fun recordRecentDirectory(context: Context, path: String): List<String> {
        val normalized = path.trim()
        if (normalized.isEmpty()) return loadRecentDirectories(context)
        val current = loadRecentDirectories(context)
        val updated = buildList(MAX_RECENT_DIRECTORIES) {
            add(normalized)
            for (existing in current) {
                if (existing != normalized && size < MAX_RECENT_DIRECTORIES) {
                    add(existing)
                }
            }
        }
        saveRecentDirectories(context, updated)
        return updated
    }

    fun clearRecentDirectories(context: Context) {
        prefs(context).edit()
            .remove(KEY_RECENT_DIRECTORIES)
            .apply()
    }
}
