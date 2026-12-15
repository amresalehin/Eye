package com.amresalehin.emregallery.data.preferences

import android.content.Context
import androidx.datastore.preferences.core.*
import com.amresalehin.emregallery.LaunchState
import com.amresalehin.emregallery.data.galleryDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * Manages UI layout, theming, scrolling, and onboarding preferences.
 */
/**
 * Maps the legacy Home grouping value to the current Day option identifier.
 * Older installs may still have stored "date", while the UI exposes "day".
 */
internal fun normalizeGroupByPreference(value: String?): String = when (value) {
    null -> "none"
    "date" -> "day"
    else -> value
}

class UiPreferencesManager(private val context: Context) {

    private val themeKey = stringPreferencesKey("theme")
    private val sortOrderKey = stringPreferencesKey("sort_order")
    private val photoStacksEnabledKey = booleanPreferencesKey("photo_stacks_enabled")
    private val unstackedStackIdsKey = androidx.datastore.preferences.core.stringSetPreferencesKey("unstacked_photo_stack_ids")
    private val stackTopPicksKey = stringPreferencesKey("photo_stack_top_picks_json")
    private val groupByKey = stringPreferencesKey("group_by")
    private val folderSortOrderKey = stringPreferencesKey("folder_sort_order")
    private val gridColumnsKey = stringPreferencesKey("grid_columns")
    private val gridStyleKey = stringPreferencesKey("grid_style")
    private val deviceFoldersCatalogueSortOrderKey = stringPreferencesKey("device_folders_catalogue_sort_order")
    private val deviceFoldersCatalogueGroupByKey = stringPreferencesKey("device_folders_catalogue_group_by")
    private val albumCatalogueGroupByKey = stringPreferencesKey("album_catalogue_group_by")
    private val albumCatalogueSortOrderKey = stringPreferencesKey("album_catalogue_sort_order")
    private val albumCatalogueGridColumnsKey = intPreferencesKey("album_catalogue_grid_columns")
    private val albumCatalogueGridStyleKey = stringPreferencesKey("album_catalogue_grid_style")
    private val albumCatalogueListViewKey = booleanPreferencesKey("album_catalogue_list_view")
    private val tagTreeGroupByKey = stringPreferencesKey("tag_tree_group_by")
    private val tagTreeSortOrderKey = stringPreferencesKey("tag_tree_sort_order")
    private val tagTreeGridColumnsKey = intPreferencesKey("tag_tree_grid_columns")
    private val tagTreeGridStyleKey = stringPreferencesKey("tag_tree_grid_style")
    private val tagTreeListViewKey = booleanPreferencesKey("tag_tree_list_view")
    private val deviceFoldersCatalogueGridColumnsKey = intPreferencesKey("device_folders_catalogue_grid_columns")
    private val deviceFoldersCatalogueGridStyleKey = stringPreferencesKey("device_folders_catalogue_grid_style")
    private val deviceFoldersCatalogueListViewKey = booleanPreferencesKey("device_folders_catalogue_list_view")
    private val viewOptionsSortOrderKey = stringPreferencesKey("view_options_sort_order")
    private val viewOptionsGroupByKey = stringPreferencesKey("view_options_group_by")
    private val viewOptionsGridColumnsKey = intPreferencesKey("view_options_grid_columns")
    private val viewOptionsGridStyleKey = stringPreferencesKey("view_options_grid_style")
    private val viewOptionsListViewKey = booleanPreferencesKey("view_options_list_view")
    private val searchSortOrderKey = stringPreferencesKey("search_sort_order")
    private val searchGroupByKey = stringPreferencesKey("search_group_by")
    private val searchGridColumnsKey = intPreferencesKey("search_grid_columns")
    private val searchGridStyleKey = stringPreferencesKey("search_grid_style")
    private val searchListViewKey = booleanPreferencesKey("search_list_view")
    private val albumContentSortOrderKey = stringPreferencesKey("album_content_sort_order")
    private val albumContentGroupByKey = stringPreferencesKey("album_content_group_by")
    private val albumContentGridColumnsKey = intPreferencesKey("album_content_grid_columns")
    private val albumContentGridStyleKey = stringPreferencesKey("album_content_grid_style")
    private val albumContentListViewKey = booleanPreferencesKey("album_content_list_view")
    private val folderContentSortOrderKey = stringPreferencesKey("folder_content_sort_order")
    private val folderContentGroupByKey = stringPreferencesKey("folder_content_group_by")
    private val folderContentGridColumnsKey = intPreferencesKey("folder_content_grid_columns")
    private val folderContentGridStyleKey = stringPreferencesKey("folder_content_grid_style")
    private val folderContentListViewKey = booleanPreferencesKey("folder_content_list_view")
    private val binSortOrderKey = stringPreferencesKey("bin_sort_order")
    private val binGroupByKey = stringPreferencesKey("bin_group_by")
    private val binGridColumnsKey = intPreferencesKey("bin_grid_columns")
    private val binGridStyleKey = stringPreferencesKey("bin_grid_style")
    private val binListViewKey = booleanPreferencesKey("bin_list_view")
    private val favouritesSortOrderKey = stringPreferencesKey("favourites_sort_order")
    private val favouritesGroupByKey = stringPreferencesKey("favourites_group_by")
    private val favouritesGridColumnsKey = intPreferencesKey("favourites_grid_columns")
    private val favouritesGridStyleKey = stringPreferencesKey("favourites_grid_style")
    private val favouritesListViewKey = booleanPreferencesKey("favourites_list_view")
    private val lockedFolderSortOrderKey = stringPreferencesKey("locked_folder_sort_order")
    private val lockedFolderGroupByKey = stringPreferencesKey("locked_folder_group_by")
    private val lockedFolderGridColumnsKey = intPreferencesKey("locked_folder_grid_columns")
    private val lockedFolderGridStyleKey = stringPreferencesKey("locked_folder_grid_style")
    private val lockedFolderListViewKey = booleanPreferencesKey("locked_folder_list_view")
    private val archiveSortOrderKey = stringPreferencesKey("archive_sort_order")
    private val archiveGroupByKey = stringPreferencesKey("archive_group_by")
    private val archiveGridColumnsKey = intPreferencesKey("archive_grid_columns")
    private val archiveGridStyleKey = stringPreferencesKey("archive_grid_style")
    private val archiveListViewKey = booleanPreferencesKey("archive_list_view")
    private val homeScrollIndexKey = intPreferencesKey("home_scroll_index")
    private val homeScrollOffsetKey = intPreferencesKey("home_scroll_offset")
    private val welcomeCompletedKey = booleanPreferencesKey("welcome_completed")
    private val visibleHiddenGalleryFoldersKey = stringSetPreferencesKey("visible_hidden_gallery_folders")
    private val hiddenGalleryFoldersKey = stringSetPreferencesKey("hidden_gallery_folders")
    private val sharedPrefs = context.getSharedPreferences("emre_gallery_prefs", Context.MODE_PRIVATE)

    fun isWelcomeCompletedSync(): Boolean =
        sharedPrefs.getBoolean("welcome_completed", false)

    val hasCompletedWelcome: Flow<Boolean> = context.galleryDataStore.data.map {
        it[welcomeCompletedKey] ?: isWelcomeCompletedSync()
    }.distinctUntilChanged()

    suspend fun setCompletedWelcome(completed: Boolean) {
        LaunchState.persistWelcome(context, completed)
        context.galleryDataStore.edit { prefs ->
            prefs[welcomeCompletedKey] = completed
        }
    }

    val homeScrollPosition: Flow<Pair<Int, Int>> = context.galleryDataStore.data.map { prefs ->
        val index = prefs[homeScrollIndexKey] ?: 0
        val offset = prefs[homeScrollOffsetKey] ?: 0
        Pair(index, offset)
    }.distinctUntilChanged()

    suspend fun saveHomeScrollPosition(index: Int, offset: Int) {
        context.galleryDataStore.edit { prefs ->
            prefs[homeScrollIndexKey] = index
            prefs[homeScrollOffsetKey] = offset
        }
    }

    suspend fun clearHomeScrollPosition() {
        context.galleryDataStore.edit { prefs ->
            prefs.remove(homeScrollIndexKey)
            prefs.remove(homeScrollOffsetKey)
        }
    }

    val theme: Flow<String> = context.galleryDataStore.data.map {
        it[themeKey] ?: "system"
    }.distinctUntilChanged()

    suspend fun setTheme(value: String) {
        LaunchState.persistTheme(context, value)
        context.galleryDataStore.edit { it[themeKey] = value }
    }

    val visibleHiddenGalleryFolders: Flow<Set<String>> = context.galleryDataStore.data.map {
        it[visibleHiddenGalleryFoldersKey] ?: emptySet()
    }.distinctUntilChanged()

    suspend fun setHiddenGalleryFolderVisible(path: String, visible: Boolean) {
        val normalizedPath = path.trim().trim('/')
        if (normalizedPath.isBlank()) return
        context.galleryDataStore.edit { prefs ->
            val updated = (prefs[visibleHiddenGalleryFoldersKey] ?: emptySet()).toMutableSet()
            if (visible) {
                if (updated.none { it.equals(normalizedPath, ignoreCase = true) }) {
                    updated.add(normalizedPath)
                }
            } else {
                updated.removeAll { it.equals(normalizedPath, ignoreCase = true) }
            }
            if (updated.isEmpty()) prefs.remove(visibleHiddenGalleryFoldersKey)
            else prefs[visibleHiddenGalleryFoldersKey] = updated
        }
    }

    val hiddenGalleryFolders: Flow<Set<String>> = context.galleryDataStore.data.map {
        it[hiddenGalleryFoldersKey] ?: emptySet()
    }.distinctUntilChanged()

    suspend fun setGalleryFolderVisible(path: String, visible: Boolean) {
        val normalizedPath = path.trim().trim('/')
        if (normalizedPath.isBlank()) return
        context.galleryDataStore.edit { prefs ->
            val updated = (prefs[hiddenGalleryFoldersKey] ?: emptySet()).toMutableSet()
            if (visible) {
                updated.removeAll { it.equals(normalizedPath, ignoreCase = true) }
            } else if (updated.none { it.equals(normalizedPath, ignoreCase = true) }) {
                updated.add(normalizedPath)
            }
            if (updated.isEmpty()) prefs.remove(hiddenGalleryFoldersKey)
            else prefs[hiddenGalleryFoldersKey] = updated
        }
    }

    val sortOrder: Flow<String> = context.galleryDataStore.data.map {
        it[sortOrderKey] ?: "date_desc"
    }.distinctUntilChanged()

    suspend fun setSortOrder(value: String) {
        context.galleryDataStore.edit { it[sortOrderKey] = value }
    }

    val photoStacksEnabled: Flow<Boolean> = context.galleryDataStore.data.map {
        it[photoStacksEnabledKey] ?: false
    }

    suspend fun setPhotoStacksEnabled(enabled: Boolean) {
        context.galleryDataStore.edit { it[photoStacksEnabledKey] = enabled }
    }

    val unstackedStackIds: Flow<Set<String>> = context.galleryDataStore.data.map {
        it[unstackedStackIdsKey] ?: emptySet()
    }

    suspend fun unstackPhotoStack(stackId: String) {
        if (stackId.isBlank()) return
        context.galleryDataStore.edit { prefs ->
            val current = prefs[unstackedStackIdsKey] ?: emptySet()
            prefs[unstackedStackIdsKey] = current + stackId
        }
    }

    val stackTopPicks: Flow<Map<String, String>> = context.galleryDataStore.data.map { prefs ->
        val raw = prefs[stackTopPicksKey] ?: return@map emptyMap()
        runCatching {
            val obj = org.json.JSONObject(raw)
            buildMap {
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = obj.optString(k, "")
                    if (v.isNotBlank()) put(k, v)
                }
            }
        }.getOrDefault(emptyMap())
    }

    suspend fun setPhotoStackTopPick(stackId: String, mediaUri: String) {
        if (stackId.isBlank() || mediaUri.isBlank()) return
        context.galleryDataStore.edit { prefs ->
            val obj = runCatching { org.json.JSONObject(prefs[stackTopPicksKey] ?: "{}") }.getOrElse { org.json.JSONObject() }
            obj.put(stackId, mediaUri)
            prefs[stackTopPicksKey] = obj.toString()
        }
    }

    val groupBy: Flow<String> = context.galleryDataStore.data.map {
        normalizeGroupByPreference(it[groupByKey])
    }.distinctUntilChanged()

    suspend fun setGroupBy(value: String) {
        context.galleryDataStore.edit { it[groupByKey] = normalizeGroupByPreference(value) }
    }

    val folderSortOrder: Flow<String> = context.galleryDataStore.data.map {
        it[folderSortOrderKey] ?: "name_asc"
    }.distinctUntilChanged()

    suspend fun setFolderSortOrder(value: String) {
        val allowed = setOf("name_asc", "name_desc", "newest", "oldest", "most_items", "fewest_items", "random")
        context.galleryDataStore.edit { it[folderSortOrderKey] = value.takeIf(allowed::contains) ?: "name_asc" }
    }

    val gridColumns: Flow<Int> = context.galleryDataStore.data.map {
        it[gridColumnsKey]?.toIntOrNull() ?: 3
    }.distinctUntilChanged()

    suspend fun setGridColumns(value: Int) {
        context.galleryDataStore.edit { it[gridColumnsKey] = value.toString() }
    }

    val gridStyle: Flow<String> = context.galleryDataStore.data.map {
        it[gridStyleKey] ?: "square"
    }.distinctUntilChanged()

    suspend fun setGridStyle(value: String) {
        context.galleryDataStore.edit { it[gridStyleKey] = value }
    }

    val deviceFoldersCatalogueSortOrder: Flow<String> = context.galleryDataStore.data.map {
        it[deviceFoldersCatalogueSortOrderKey] ?: "name_asc"
    }.distinctUntilChanged()

    suspend fun setDeviceFoldersCatalogueSortOrder(value: String) {
        val allowed = setOf("name_asc", "name_desc", "newest", "oldest", "most_items", "fewest_items", "random")
        context.galleryDataStore.edit {
            it[deviceFoldersCatalogueSortOrderKey] = value.takeIf(allowed::contains) ?: "name_asc"
        }
    }

    val deviceFoldersCatalogueGroupBy: Flow<String> = context.galleryDataStore.data.map {
        normalizeGroupByPreference(it[deviceFoldersCatalogueGroupByKey] ?: "none")
    }.distinctUntilChanged()

    suspend fun setDeviceFoldersCatalogueGroupBy(value: String) {
        context.galleryDataStore.edit {
            it[deviceFoldersCatalogueGroupByKey] = normalizeGroupByPreference(value)
        }
    }

    val albumCatalogueGroupBy: Flow<String> = context.galleryDataStore.data.map {
        it[albumCatalogueGroupByKey]?.takeIf { value -> value in setOf("none", "initial") } ?: "none"
    }.distinctUntilChanged()

    suspend fun setAlbumCatalogueGroupBy(value: String) {
        val normalized = value.takeIf { it in setOf("none", "initial") } ?: "none"
        context.galleryDataStore.edit {
            it[albumCatalogueGroupByKey] = normalized
        }
    }

    val albumCatalogueSortOrder: Flow<String> = context.galleryDataStore.data.map {
        it[albumCatalogueSortOrderKey] ?: "name_asc"
    }.distinctUntilChanged()

    suspend fun setAlbumCatalogueSortOrder(value: String) {
        val allowed = setOf("name_asc", "name_desc", "newest", "oldest", "most_items", "fewest_items", "random")
        context.galleryDataStore.edit {
            it[albumCatalogueSortOrderKey] = value.takeIf(allowed::contains) ?: "name_asc"
        }
    }

    val albumCatalogueGridColumns: Flow<Int> = context.galleryDataStore.data.map {
        (it[albumCatalogueGridColumnsKey] ?: 3).coerceIn(1, 6)
    }.distinctUntilChanged()

    suspend fun setAlbumCatalogueGridColumns(value: Int) {
        context.galleryDataStore.edit {
            it[albumCatalogueGridColumnsKey] = value.coerceIn(1, 6)
        }
    }

    val albumCatalogueGridStyle: Flow<String> = context.galleryDataStore.data.map {
        it[albumCatalogueGridStyleKey]?.takeIf { style -> style in setOf("square", "masonry") } ?: "square"
    }.distinctUntilChanged()

    suspend fun setAlbumCatalogueGridStyle(value: String) {
        val allowed = setOf("square", "masonry")
        context.galleryDataStore.edit {
            it[albumCatalogueGridStyleKey] = value.takeIf(allowed::contains) ?: "square"
        }
    }

    val albumCatalogueListView: Flow<Boolean> = context.galleryDataStore.data.map {
        it[albumCatalogueListViewKey] ?: true
    }.distinctUntilChanged()

    suspend fun setAlbumCatalogueListView(value: Boolean) {
        context.galleryDataStore.edit {
            it[albumCatalogueListViewKey] = value
        }
    }

    val tagTreeGroupBy: Flow<String> = context.galleryDataStore.data.map {
        it[tagTreeGroupByKey]?.takeIf { value -> value in setOf("none", "initial") } ?: "none"
    }.distinctUntilChanged()

    suspend fun setTagTreeGroupBy(value: String) {
        val normalized = value.takeIf { it in setOf("none", "initial") } ?: "none"
        context.galleryDataStore.edit {
            it[tagTreeGroupByKey] = normalized
        }
    }

    val tagTreeSortOrder: Flow<String> = context.galleryDataStore.data.map {
        it[tagTreeSortOrderKey] ?: "most_items"
    }.distinctUntilChanged()

    suspend fun setTagTreeSortOrder(value: String) {
        val allowed = setOf("name_asc", "name_desc", "newest", "oldest", "most_items", "fewest_items", "random")
        context.galleryDataStore.edit {
            it[tagTreeSortOrderKey] = value.takeIf(allowed::contains) ?: "most_items"
        }
    }

    val tagTreeGridColumns: Flow<Int> = context.galleryDataStore.data.map {
        (it[tagTreeGridColumnsKey] ?: 3).coerceIn(1, 6)
    }.distinctUntilChanged()

    suspend fun setTagTreeGridColumns(value: Int) {
        context.galleryDataStore.edit {
            it[tagTreeGridColumnsKey] = value.coerceIn(1, 6)
        }
    }

    val tagTreeGridStyle: Flow<String> = context.galleryDataStore.data.map {
        it[tagTreeGridStyleKey]?.takeIf { style -> style in setOf("square", "masonry") } ?: "square"
    }.distinctUntilChanged()

    suspend fun setTagTreeGridStyle(value: String) {
        val allowed = setOf("square", "masonry")
        context.galleryDataStore.edit {
            it[tagTreeGridStyleKey] = value.takeIf(allowed::contains) ?: "square"
        }
    }

    val tagTreeListView: Flow<Boolean> = context.galleryDataStore.data.map {
        it[tagTreeListViewKey] ?: true
    }.distinctUntilChanged()

    suspend fun setTagTreeListView(value: Boolean) {
        context.galleryDataStore.edit {
            it[tagTreeListViewKey] = value
        }
    }

    val deviceFoldersCatalogueGridColumns: Flow<Int> = context.galleryDataStore.data.map {
        it[deviceFoldersCatalogueGridColumnsKey] ?: 3
    }.distinctUntilChanged()

    suspend fun setDeviceFoldersCatalogueGridColumns(value: Int) {
        context.galleryDataStore.edit {
            it[deviceFoldersCatalogueGridColumnsKey] = value.coerceIn(1, 6)
        }
    }

    val deviceFoldersCatalogueGridStyle: Flow<String> = context.galleryDataStore.data.map {
        it[deviceFoldersCatalogueGridStyleKey] ?: "square"
    }.distinctUntilChanged()

    suspend fun setDeviceFoldersCatalogueGridStyle(value: String) {
        val allowed = setOf("square", "masonry")
        context.galleryDataStore.edit {
            it[deviceFoldersCatalogueGridStyleKey] = value.takeIf(allowed::contains) ?: "square"
        }
    }

    val deviceFoldersCatalogueListView: Flow<Boolean> = context.galleryDataStore.data.map {
        it[deviceFoldersCatalogueListViewKey] ?: true
    }.distinctUntilChanged()

    suspend fun setDeviceFoldersCatalogueListView(value: Boolean) {
        context.galleryDataStore.edit {
            it[deviceFoldersCatalogueListViewKey] = value
        }
    }

    val viewOptionsSortOrder: Flow<String> = context.galleryDataStore.data.map {
        it[viewOptionsSortOrderKey] ?: "name_asc"
    }.distinctUntilChanged()

    suspend fun setViewOptionsSortOrder(value: String) {
        val allowed = setOf("name_asc", "name_desc", "newest", "oldest", "most_items", "fewest_items", "random")
        context.galleryDataStore.edit {
            it[viewOptionsSortOrderKey] = value.takeIf(allowed::contains) ?: "name_asc"
        }
    }

    val viewOptionsGroupBy: Flow<String> = context.galleryDataStore.data.map {
        normalizeGroupByPreference(it[viewOptionsGroupByKey] ?: "none")
    }.distinctUntilChanged()

    suspend fun setViewOptionsGroupBy(value: String) {
        context.galleryDataStore.edit {
            it[viewOptionsGroupByKey] = normalizeGroupByPreference(value)
        }
    }

    val viewOptionsGridColumns: Flow<Int> = context.galleryDataStore.data.map {
        it[viewOptionsGridColumnsKey] ?: 2
    }.distinctUntilChanged()

    suspend fun setViewOptionsGridColumns(value: Int) {
        context.galleryDataStore.edit {
            it[viewOptionsGridColumnsKey] = value.coerceIn(1, 6)
        }
    }

    val viewOptionsGridStyle: Flow<String> = context.galleryDataStore.data.map {
        it[viewOptionsGridStyleKey] ?: "square"
    }.distinctUntilChanged()

    suspend fun setViewOptionsGridStyle(value: String) {
        val allowed = setOf("square", "masonry")
        context.galleryDataStore.edit {
            it[viewOptionsGridStyleKey] = value.takeIf(allowed::contains) ?: "square"
        }
    }

    val viewOptionsListView: Flow<Boolean> = context.galleryDataStore.data.map {
        it[viewOptionsListViewKey] ?: true
    }.distinctUntilChanged()

    suspend fun setViewOptionsListView(value: Boolean) {
        context.galleryDataStore.edit {
            it[viewOptionsListViewKey] = value
        }
    }

    // Search presentation settings are independent from Home presentation settings.
    val searchSortOrder: Flow<String> = context.galleryDataStore.data.map {
        it[searchSortOrderKey] ?: "date_desc"
    }.distinctUntilChanged()

    suspend fun setSearchSortOrder(value: String) {
        context.galleryDataStore.edit { it[searchSortOrderKey] = value }
    }

    val searchGroupBy: Flow<String> = context.galleryDataStore.data.map {
        it[searchGroupByKey] ?: "none"
    }.distinctUntilChanged()

    suspend fun setSearchGroupBy(value: String) {
        context.galleryDataStore.edit { it[searchGroupByKey] = value }
    }

    val searchGridColumns: Flow<Int> = context.galleryDataStore.data.map {
        it[searchGridColumnsKey] ?: 3
    }.distinctUntilChanged()

    suspend fun setSearchGridColumns(value: Int) {
        context.galleryDataStore.edit { it[searchGridColumnsKey] = value.coerceIn(1, 6) }
    }

    val searchGridStyle: Flow<String> = context.galleryDataStore.data.map {
        it[searchGridStyleKey] ?: "masonry"
    }.distinctUntilChanged()

    suspend fun setSearchGridStyle(value: String) {
        context.galleryDataStore.edit { it[searchGridStyleKey] = value }
    }

    val searchListView: Flow<Boolean> = context.galleryDataStore.data.map {
        it[searchListViewKey] ?: false
    }.distinctUntilChanged()

    suspend fun setSearchListView(value: Boolean) {
        context.galleryDataStore.edit { it[searchListViewKey] = value }
    }

    // Presentation preferences for media shown inside an opened custom album.
    val albumContentSortOrder: Flow<String> = context.galleryDataStore.data.map {
        it[albumContentSortOrderKey] ?: "date_desc"
    }.distinctUntilChanged()
    suspend fun setAlbumContentSortOrder(value: String) {
        context.galleryDataStore.edit { it[albumContentSortOrderKey] = value }
    }

    val albumContentGroupBy: Flow<String> = context.galleryDataStore.data.map {
        it[albumContentGroupByKey] ?: "none"
    }.distinctUntilChanged()
    suspend fun setAlbumContentGroupBy(value: String) {
        context.galleryDataStore.edit { it[albumContentGroupByKey] = value }
    }

    val albumContentGridColumns: Flow<Int> = context.galleryDataStore.data.map {
        it[albumContentGridColumnsKey] ?: 3
    }.distinctUntilChanged()
    suspend fun setAlbumContentGridColumns(value: Int) {
        context.galleryDataStore.edit { it[albumContentGridColumnsKey] = value.coerceIn(1, 6) }
    }

    val albumContentGridStyle: Flow<String> = context.galleryDataStore.data.map {
        it[albumContentGridStyleKey] ?: "masonry"
    }.distinctUntilChanged()
    suspend fun setAlbumContentGridStyle(value: String) {
        context.galleryDataStore.edit { it[albumContentGridStyleKey] = value }
    }

    val albumContentListView: Flow<Boolean> = context.galleryDataStore.data.map {
        it[albumContentListViewKey] ?: false
    }.distinctUntilChanged()
    suspend fun setAlbumContentListView(value: Boolean) {
        context.galleryDataStore.edit { it[albumContentListViewKey] = value }
    }

    // Presentation preferences for media shown inside an opened device folder.
    val folderContentSortOrder: Flow<String> = context.galleryDataStore.data.map {
        it[folderContentSortOrderKey] ?: "date_desc"
    }.distinctUntilChanged()
    suspend fun setFolderContentSortOrder(value: String) {
        context.galleryDataStore.edit { it[folderContentSortOrderKey] = value }
    }

    val folderContentGroupBy: Flow<String> = context.galleryDataStore.data.map {
        it[folderContentGroupByKey] ?: "none"
    }.distinctUntilChanged()
    suspend fun setFolderContentGroupBy(value: String) {
        context.galleryDataStore.edit { it[folderContentGroupByKey] = value }
    }

    val folderContentGridColumns: Flow<Int> = context.galleryDataStore.data.map {
        it[folderContentGridColumnsKey] ?: 3
    }.distinctUntilChanged()
    suspend fun setFolderContentGridColumns(value: Int) {
        context.galleryDataStore.edit { it[folderContentGridColumnsKey] = value.coerceIn(1, 6) }
    }

    val folderContentGridStyle: Flow<String> = context.galleryDataStore.data.map {
        it[folderContentGridStyleKey] ?: "masonry"
    }.distinctUntilChanged()
    suspend fun setFolderContentGridStyle(value: String) {
        context.galleryDataStore.edit { it[folderContentGridStyleKey] = value }
    }

    val folderContentListView: Flow<Boolean> = context.galleryDataStore.data.map {
        it[folderContentListViewKey] ?: false
    }.distinctUntilChanged()
    suspend fun setFolderContentListView(value: Boolean) {
        context.galleryDataStore.edit { it[folderContentListViewKey] = value }
    }

    // Bin presentation preferences are isolated from every other screen.
    val binSortOrder: Flow<String> = context.galleryDataStore.data.map {
        it[binSortOrderKey] ?: "date_taken_desc"
    }.distinctUntilChanged()

    suspend fun setBinSortOrder(value: String) {
        val allowed = setOf(
            "date_taken_asc", "date_taken_desc",
            "date_added_asc", "date_added_desc",
            "name_asc", "name_desc",
            "size_asc", "size_desc"
        )
        context.galleryDataStore.edit {
            it[binSortOrderKey] = value.takeIf(allowed::contains) ?: "date_taken_desc"
        }
    }

    val binGroupBy: Flow<String> = context.galleryDataStore.data.map {
        it[binGroupByKey]?.takeIf { value ->
            value in setOf("none", "day", "month", "year", "folder", "initial")
        } ?: "none"
    }.distinctUntilChanged()

    suspend fun setBinGroupBy(value: String) {
        val allowed = setOf("none", "day", "month", "year", "folder", "initial")
        context.galleryDataStore.edit {
            it[binGroupByKey] = value.takeIf(allowed::contains) ?: "none"
        }
    }

    val binGridColumns: Flow<Int> = context.galleryDataStore.data.map {
        (it[binGridColumnsKey] ?: 2).coerceIn(1, 6)
    }.distinctUntilChanged()

    suspend fun setBinGridColumns(value: Int) {
        context.galleryDataStore.edit { it[binGridColumnsKey] = value.coerceIn(1, 6) }
    }

    val binGridStyle: Flow<String> = context.galleryDataStore.data.map {
        it[binGridStyleKey]?.takeIf { value -> value in setOf("square", "masonry", "mosaic") } ?: "square"
    }.distinctUntilChanged()

    suspend fun setBinGridStyle(value: String) {
        context.galleryDataStore.edit {
            it[binGridStyleKey] = value.takeIf { style -> style in setOf("square", "masonry", "mosaic") } ?: "square"
        }
    }

    val binListView: Flow<Boolean> = context.galleryDataStore.data.map {
        it[binListViewKey] ?: false
    }.distinctUntilChanged()

    suspend fun setBinListView(value: Boolean) {
        context.galleryDataStore.edit { it[binListViewKey] = value }
    }

    // Favourites presentation preferences are independent from Home, Bin and catalogues.
    val favouritesSortOrder: Flow<String> = context.galleryDataStore.data.map {
        it[favouritesSortOrderKey]?.takeIf { value ->
            value in setOf(
                "date_taken_asc", "date_taken_desc",
                "date_added_asc", "date_added_desc",
                "name_asc", "name_desc",
                "size_asc", "size_desc"
            )
        } ?: "date_taken_desc"
    }.distinctUntilChanged()

    suspend fun setFavouritesSortOrder(value: String) {
        val allowed = setOf(
            "date_taken_asc", "date_taken_desc",
            "date_added_asc", "date_added_desc",
            "name_asc", "name_desc",
            "size_asc", "size_desc"
        )
        context.galleryDataStore.edit {
            it[favouritesSortOrderKey] = value.takeIf(allowed::contains) ?: "date_taken_desc"
        }
    }

    val favouritesGroupBy: Flow<String> = context.galleryDataStore.data.map {
        it[favouritesGroupByKey]?.takeIf { value ->
            value in setOf("none", "day", "month", "year", "folder", "initial")
        } ?: "none"
    }.distinctUntilChanged()

    suspend fun setFavouritesGroupBy(value: String) {
        val allowed = setOf("none", "day", "month", "year", "folder", "initial")
        context.galleryDataStore.edit {
            it[favouritesGroupByKey] = value.takeIf(allowed::contains) ?: "none"
        }
    }

    val favouritesGridColumns: Flow<Int> = context.galleryDataStore.data.map {
        (it[favouritesGridColumnsKey] ?: 2).coerceIn(1, 6)
    }.distinctUntilChanged()

    suspend fun setFavouritesGridColumns(value: Int) {
        context.galleryDataStore.edit { it[favouritesGridColumnsKey] = value.coerceIn(1, 6) }
    }

    val favouritesGridStyle: Flow<String> = context.galleryDataStore.data.map {
        it[favouritesGridStyleKey]?.takeIf { value -> value in setOf("square", "masonry", "mosaic") } ?: "square"
    }.distinctUntilChanged()

    suspend fun setFavouritesGridStyle(value: String) {
        context.galleryDataStore.edit {
            it[favouritesGridStyleKey] = value.takeIf { style -> style in setOf("square", "masonry", "mosaic") } ?: "square"
        }
    }

    val favouritesListView: Flow<Boolean> = context.galleryDataStore.data.map {
        it[favouritesListViewKey] ?: false
    }.distinctUntilChanged()

    suspend fun setFavouritesListView(value: Boolean) {
        context.galleryDataStore.edit { it[favouritesListViewKey] = value }
    }

    // Locked Folder layout settings are isolated and never exposed before authentication.
    val lockedFolderSortOrder: Flow<String> = context.galleryDataStore.data.map {
        it[lockedFolderSortOrderKey]?.takeIf { value ->
            value in setOf(
                "date_taken_asc", "date_taken_desc",
                "date_added_asc", "date_added_desc",
                "name_asc", "name_desc",
                "size_asc", "size_desc"
            )
        } ?: "date_taken_desc"
    }.distinctUntilChanged()

    suspend fun setLockedFolderSortOrder(value: String) {
        val allowed = setOf(
            "date_taken_asc", "date_taken_desc",
            "date_added_asc", "date_added_desc",
            "name_asc", "name_desc",
            "size_asc", "size_desc"
        )
        context.galleryDataStore.edit {
            it[lockedFolderSortOrderKey] = value.takeIf(allowed::contains) ?: "date_taken_desc"
        }
    }

    val lockedFolderGroupBy: Flow<String> = context.galleryDataStore.data.map {
        it[lockedFolderGroupByKey]?.takeIf { value ->
            value in setOf("none", "day", "month", "year", "folder", "initial")
        } ?: "none"
    }.distinctUntilChanged()

    suspend fun setLockedFolderGroupBy(value: String) {
        val allowed = setOf("none", "day", "month", "year", "folder", "initial")
        context.galleryDataStore.edit {
            it[lockedFolderGroupByKey] = value.takeIf(allowed::contains) ?: "none"
        }
    }

    val lockedFolderGridColumns: Flow<Int> = context.galleryDataStore.data.map {
        (it[lockedFolderGridColumnsKey] ?: 2).coerceIn(1, 6)
    }.distinctUntilChanged()

    suspend fun setLockedFolderGridColumns(value: Int) {
        context.galleryDataStore.edit { it[lockedFolderGridColumnsKey] = value.coerceIn(1, 6) }
    }

    val lockedFolderGridStyle: Flow<String> = context.galleryDataStore.data.map {
        it[lockedFolderGridStyleKey]?.takeIf { value -> value in setOf("square", "masonry", "mosaic") } ?: "square"
    }.distinctUntilChanged()

    suspend fun setLockedFolderGridStyle(value: String) {
        context.galleryDataStore.edit {
            it[lockedFolderGridStyleKey] = value.takeIf { style -> style in setOf("square", "masonry", "mosaic") } ?: "square"
        }
    }

    val lockedFolderListView: Flow<Boolean> = context.galleryDataStore.data.map {
        it[lockedFolderListViewKey] ?: false
    }.distinctUntilChanged()

    suspend fun setLockedFolderListView(value: Boolean) {
        context.galleryDataStore.edit { it[lockedFolderListViewKey] = value }
    }

    // Archive presentation preferences are isolated from every other screen.
    val archiveSortOrder: Flow<String> = context.galleryDataStore.data.map {
        it[archiveSortOrderKey]?.takeIf { value ->
            value in setOf(
                "date_taken_asc", "date_taken_desc",
                "date_added_asc", "date_added_desc",
                "name_asc", "name_desc",
                "size_asc", "size_desc"
            )
        } ?: "date_taken_desc"
    }.distinctUntilChanged()

    suspend fun setArchiveSortOrder(value: String) {
        val allowed = setOf(
            "date_taken_asc", "date_taken_desc",
            "date_added_asc", "date_added_desc",
            "name_asc", "name_desc",
            "size_asc", "size_desc"
        )
        context.galleryDataStore.edit {
            it[archiveSortOrderKey] = value.takeIf(allowed::contains) ?: "date_taken_desc"
        }
    }

    val archiveGroupBy: Flow<String> = context.galleryDataStore.data.map {
        it[archiveGroupByKey]?.takeIf { value ->
            value in setOf("none", "day", "month", "year", "folder", "initial")
        } ?: "none"
    }.distinctUntilChanged()

    suspend fun setArchiveGroupBy(value: String) {
        val allowed = setOf("none", "day", "month", "year", "folder", "initial")
        context.galleryDataStore.edit {
            it[archiveGroupByKey] = value.takeIf(allowed::contains) ?: "none"
        }
    }

    val archiveGridColumns: Flow<Int> = context.galleryDataStore.data.map {
        (it[archiveGridColumnsKey] ?: 2).coerceIn(1, 6)
    }.distinctUntilChanged()

    suspend fun setArchiveGridColumns(value: Int) {
        context.galleryDataStore.edit { it[archiveGridColumnsKey] = value.coerceIn(1, 6) }
    }

    val archiveGridStyle: Flow<String> = context.galleryDataStore.data.map {
        it[archiveGridStyleKey]?.takeIf { value -> value in setOf("square", "masonry", "mosaic") } ?: "square"
    }.distinctUntilChanged()

    suspend fun setArchiveGridStyle(value: String) {
        context.galleryDataStore.edit {
            it[archiveGridStyleKey] = value.takeIf { style -> style in setOf("square", "masonry", "mosaic") } ?: "square"
        }
    }

    val archiveListView: Flow<Boolean> = context.galleryDataStore.data.map {
        it[archiveListViewKey] ?: false
    }.distinctUntilChanged()

    suspend fun setArchiveListView(value: Boolean) {
        context.galleryDataStore.edit { it[archiveListViewKey] = value }
    }
}
