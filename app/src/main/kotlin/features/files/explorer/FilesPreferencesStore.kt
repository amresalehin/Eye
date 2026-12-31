package com.amresalehin.emre.files.explorer

import android.content.Context
import androidx.compose.runtime.Immutable
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

@Immutable
data class FileExplorerTab(
    val id: String,
    val volumeRoot: String,
    val currentPath: String,
    val activeCategory: FileCategory? = null,
    val isOnLanding: Boolean = true,
    val isTelegramDrive: Boolean = false
) {
    val displayTitle: String
        get() = when {
            isTelegramDrive -> "Telegram Drive"
            activeCategory != null -> activeCategory.label
            isOnLanding -> "Files"
            SafStorageBridge.isSafPath(currentPath) -> {
                val docId = SafStorageBridge.decodeSafPath(currentPath)?.second.orEmpty()
                docId.substringAfterLast('/').substringAfterLast(':').ifBlank { "External (SAF)" }
            }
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
    private const val KEY_SHOW_FOLDER_SIZES = "show_folder_sizes"
    private const val KEY_RECENT_DIRECTORIES = "recent_directories"
    private const val KEY_FOLDER_OVERRIDES = "per_folder_display_overrides"
    private const val KEY_SAVED_TABS = "saved_explorer_tabs"
    private const val KEY_ACTIVE_TAB_ID = "saved_active_tab_id"
    private const val KEY_RECENT_SEARCHES = "files_recent_searches"
    private const val MAX_RECENT_DIRECTORIES = Int.MAX_VALUE
    private const val MAX_RECENT_SEARCHES = Int.MAX_VALUE
    private const val MAX_FOLDER_OVERRIDES = Int.MAX_VALUE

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

    fun loadShowFolderSizes(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_SHOW_FOLDER_SIZES, false)
    }

    fun saveShowFolderSizes(context: Context, showFolderSizes: Boolean) {
        prefs(context).edit()
            .putBoolean(KEY_SHOW_FOLDER_SIZES, showFolderSizes)
            .apply()
    }

    // -------------------------------------------------------------------------
    // Per-Folder & Per-Category Display Overrides (SQLite-backed)
    // -------------------------------------------------------------------------

    fun categoryOverrideKey(category: FileCategory): String = "__category__:${category.name}"

    fun loadAllFolderOverrides(context: Context): Map<String, FolderDisplayOverride> {
        val db = FileExplorerDatabase.getInstance(context)
        val existing = db.loadAllFolderOverrides()
        if (existing.isNotEmpty()) return existing
        val legacyRaw = prefs(context).getString(KEY_FOLDER_OVERRIDES, null) ?: return emptyMap()
        val migrated = parseLegacyFolderOverrides(legacyRaw)
        if (migrated.isNotEmpty()) {
            migrated.forEach { (dirPath, ov) -> db.saveFolderOverride(dirPath, ov) }
            prefs(context).edit().remove(KEY_FOLDER_OVERRIDES).apply()
        }
        return migrated
    }

    private fun parseLegacyFolderOverrides(raw: String): Map<String, FolderDisplayOverride> {
        return runCatching {
            val rootObj = JSONObject(raw)
            val result = LinkedHashMap<String, FolderDisplayOverride>()
            val keys = rootObj.keys()
            while (keys.hasNext()) {
                val path = keys.next()
                val obj = rootObj.optJSONObject(path) ?: continue
                val viewMode = obj.optString("viewMode").takeIf { it.isNotBlank() }?.let { name ->
                    FileViewMode.entries.firstOrNull { it.name == name }
                }
                val gridCols = if (obj.has("gridColumns")) obj.optInt("gridColumns", 3).coerceIn(1, 6) else null
                val sortOrder = if (obj.has("sortField")) {
                    val field = FileSortField.entries.firstOrNull { it.name == obj.optString("sortField") }
                        ?: FileSortField.NAME
                    FileSortOrder(
                        field = field,
                        ascending = obj.optBoolean("sortAscending", true),
                        foldersFirst = obj.optBoolean("sortFoldersFirst", true)
                    )
                } else {
                    null
                }
                val groupBy = obj.optString("groupBy").takeIf { it.isNotBlank() }?.let { name ->
                    FileGroupBy.entries.firstOrNull { it.name == name }
                }
                val showHidden = if (obj.has("showHidden")) obj.optBoolean("showHidden") else null
                val showFolderSizes = if (obj.has("showFolderSizes")) obj.optBoolean("showFolderSizes") else null
                result[path] = FolderDisplayOverride(
                    viewMode = viewMode,
                    gridColumns = gridCols,
                    sortOrder = sortOrder,
                    groupBy = groupBy,
                    showHidden = showHidden,
                    showFolderSizes = showFolderSizes
                )
            }
            result
        }.getOrDefault(emptyMap())
    }

    fun loadFolderOverride(context: Context, directoryPath: String): FolderDisplayOverride? {
        if (directoryPath.isBlank()) return null
        return loadAllFolderOverrides(context)[directoryPath]
    }

    fun saveFolderOverride(context: Context, directoryPath: String, override: FolderDisplayOverride) {
        if (directoryPath.isBlank()) return
        FileExplorerDatabase.getInstance(context).saveFolderOverride(directoryPath, override)
    }

    fun clearFolderOverride(context: Context, directoryPath: String) {
        if (directoryPath.isBlank()) return
        FileExplorerDatabase.getInstance(context).clearFolderOverride(directoryPath)
    }

    // -------------------------------------------------------------------------
    // Tab Persistence
    // -------------------------------------------------------------------------

    fun saveTabs(context: Context, tabs: List<FileExplorerTab>, activeTabId: String) {
        val persistableTabs = tabs.filterNot { it.isTelegramDrive }
        val persistableActiveId = persistableTabs.firstOrNull { it.id == activeTabId }?.id
            ?: persistableTabs.firstOrNull()?.id
            ?: ""
        val array = JSONArray()
        persistableTabs.forEach { tab ->
            array.put(
                JSONObject().apply {
                    put("id", tab.id)
                    put("volumeRoot", tab.volumeRoot)
                    put("currentPath", tab.currentPath)
                    put("activeCategory", tab.activeCategory?.name ?: "")
                    put("isOnLanding", tab.isOnLanding)
                    put("isTelegramDrive", false)
                }
            )
        }
        prefs(context).edit()
            .putString(KEY_SAVED_TABS, array.toString())
            .putString(KEY_ACTIVE_TAB_ID, persistableActiveId)
            .apply()
    }

    fun loadSavedTabs(context: Context, fallbackRoot: String): Pair<List<FileExplorerTab>, String> {
        val sp = prefs(context)
        val raw = sp.getString(KEY_SAVED_TABS, null)
        val savedActiveId = sp.getString(KEY_ACTIVE_TAB_ID, null)
        val parsed = if (raw.isNullOrBlank()) {
            emptyList()
        } else {
            runCatching {
                val array = JSONArray(raw)
                buildList(array.length()) {
                    for (i in 0 until array.length()) {
                        val obj = array.optJSONObject(i) ?: continue
                        val id = obj.optString("id").ifBlank { continue }
                        val volRoot = obj.optString("volumeRoot").ifBlank { fallbackRoot }
                        val curPath = obj.optString("currentPath").ifBlank { volRoot }
                        val catName = obj.optString("activeCategory")
                        val category = FileCategory.entries.firstOrNull { it.name == catName }
                        val isOnLanding = obj.optBoolean("isOnLanding", true)
                        val isTelegramDrive = obj.optBoolean("isTelegramDrive", false)
                        if (isTelegramDrive) continue
                        add(
                            FileExplorerTab(
                                id = id,
                                volumeRoot = volRoot,
                                currentPath = curPath,
                                activeCategory = category,
                                isOnLanding = isOnLanding,
                                isTelegramDrive = false
                            )
                        )
                    }
                }
            }.getOrDefault(emptyList())
        }
        if (parsed.isEmpty()) {
            val defaultTab = FileExplorerTab(
                id = "tab_main",
                volumeRoot = fallbackRoot,
                currentPath = fallbackRoot,
                isOnLanding = true
            )
            return listOf(defaultTab) to defaultTab.id
        }
        val activeId = parsed.firstOrNull { it.id == savedActiveId }?.id ?: parsed.first().id
        return parsed to activeId
    }

    // -------------------------------------------------------------------------
    // Recent Directories (SQLite-backed)
    // -------------------------------------------------------------------------

    fun loadRecentDirectories(context: Context): List<String> {
        val db = FileExplorerDatabase.getInstance(context)
        val fromDb = db.loadRecentFolders(MAX_RECENT_DIRECTORIES)
        if (fromDb.isNotEmpty()) return fromDb
        val raw = prefs(context).getString(KEY_RECENT_DIRECTORIES, null) ?: return emptyList()
        val migrated = runCatching {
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
        if (migrated.isNotEmpty()) {
            db.replaceRecentFolders(migrated, MAX_RECENT_DIRECTORIES)
            prefs(context).edit().remove(KEY_RECENT_DIRECTORIES).apply()
        }
        return migrated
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
        FileExplorerDatabase.getInstance(context).replaceRecentFolders(sanitized, MAX_RECENT_DIRECTORIES)
    }

    fun recordRecentDirectory(context: Context, path: String): List<String> {
        val normalized = path.trim()
        if (normalized.isEmpty()) return loadRecentDirectories(context)
        val db = FileExplorerDatabase.getInstance(context)
        db.recordRecentFolder(normalized, MAX_RECENT_DIRECTORIES)
        return db.loadRecentFolders(MAX_RECENT_DIRECTORIES)
    }

    fun clearRecentDirectories(context: Context) {
        FileExplorerDatabase.getInstance(context).clearRecentFolders()
        prefs(context).edit().remove(KEY_RECENT_DIRECTORIES).apply()
    }

    // -------------------------------------------------------------------------
    // Recent File Explorer Searches
    // -------------------------------------------------------------------------

    fun loadRecentSearches(context: Context): List<String> {
        val raw = prefs(context).getString(KEY_RECENT_SEARCHES, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            val result = ArrayList<String>(array.length().coerceAtMost(MAX_RECENT_SEARCHES))
            val seen = HashSet<String>()
            for (i in 0 until array.length()) {
                val q = array.optString(i).trim()
                if (q.isNotEmpty() && seen.add(q.lowercase())) {
                    result.add(q)
                    if (result.size >= MAX_RECENT_SEARCHES) break
                }
            }
            result
        }.getOrDefault(emptyList())
    }

    fun recordRecentSearch(context: Context, query: String): List<String> {
        val clean = query.trim()
        if (clean.length < 2) return loadRecentSearches(context)
        val updated = ArrayList<String>(MAX_RECENT_SEARCHES)
        updated.add(clean)
        for (existing in loadRecentSearches(context)) {
            if (!existing.equals(clean, ignoreCase = true)) {
                updated.add(existing)
                if (updated.size >= MAX_RECENT_SEARCHES) break
            }
        }
        saveRecentSearches(context, updated)
        return updated
    }

    fun removeRecentSearch(context: Context, query: String): List<String> {
        val updated = loadRecentSearches(context).filterNot { it.equals(query, ignoreCase = true) }
        saveRecentSearches(context, updated)
        return updated
    }

    fun clearRecentSearches(context: Context) {
        prefs(context).edit().remove(KEY_RECENT_SEARCHES).apply()
    }

    private fun saveRecentSearches(context: Context, queries: List<String>) {
        val array = JSONArray()
        queries.take(MAX_RECENT_SEARCHES).forEach { array.put(it) }
        prefs(context).edit().putString(KEY_RECENT_SEARCHES, array.toString()).apply()
    }
}
