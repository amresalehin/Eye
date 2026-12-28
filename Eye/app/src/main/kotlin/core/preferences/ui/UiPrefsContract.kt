package com.amresalehin.emregallery.core.preferences

import kotlinx.coroutines.flow.Flow

/** UI, theme, navigation, sorting, grid layout, and onboarding preferences contract. */
interface UiPreferencesContract {
    fun isWelcomeCompletedSync() : Boolean
    val hasCompletedWelcome: Flow<Boolean>
    suspend fun setCompletedWelcome(completed: Boolean)
    val homeScrollPosition: Flow<Pair<Int, Int>>
    suspend fun saveHomeScrollPosition(index: Int, offset: Int)
    suspend fun clearHomeScrollPosition()
    val theme: Flow<String>
    suspend fun setTheme(value: String)
    val visibleHiddenGalleryFolders: Flow<Set<String>>
    suspend fun setHiddenGalleryFolderVisible(path: String, visible: Boolean)
    val hiddenGalleryFolders: Flow<Set<String>>
    suspend fun setGalleryFolderVisible(path: String, visible: Boolean)
    val sortOrder: Flow<String>
    suspend fun setSortOrder(value: String)
    val photoStacksEnabled: Flow<Boolean>
    suspend fun setPhotoStacksEnabled(enabled: Boolean)
    val unstackedStackIds: Flow<Set<String>>
    suspend fun unstackPhotoStack(stackId: String)
    val stackTopPicks: Flow<Map<String, String>>
    suspend fun setPhotoStackTopPick(stackId: String, mediaUri: String)
    val groupBy: Flow<String>
    suspend fun setGroupBy(value: String)
    val folderSortOrder: Flow<String>
    suspend fun setFolderSortOrder(value: String)
    val gridColumns: Flow<Int>
    suspend fun setGridColumns(value: Int)
    val gridStyle: Flow<String>
    suspend fun setGridStyle(value: String)
    val deviceFoldersCatalogueSortOrder: Flow<String>
    suspend fun setDeviceFoldersCatalogueSortOrder(value: String)
    val deviceFoldersCatalogueGroupBy: Flow<String>
    suspend fun setDeviceFoldersCatalogueGroupBy(value: String)
    val albumCatalogueGroupBy: Flow<String>
    suspend fun setAlbumCatalogueGroupBy(value: String)
    val albumCatalogueSortOrder: Flow<String>
    suspend fun setAlbumCatalogueSortOrder(value: String)
    val albumCatalogueGridColumns: Flow<Int>
    suspend fun setAlbumCatalogueGridColumns(value: Int)
    val albumCatalogueGridStyle: Flow<String>
    suspend fun setAlbumCatalogueGridStyle(value: String)
    val albumCatalogueListView: Flow<Boolean>
    suspend fun setAlbumCatalogueListView(value: Boolean)
    val tagTreeGroupBy: Flow<String>
    suspend fun setTagTreeGroupBy(value: String)
    val tagTreeSortOrder: Flow<String>
    suspend fun setTagTreeSortOrder(value: String)
    val tagTreeGridColumns: Flow<Int>
    suspend fun setTagTreeGridColumns(value: Int)
    val tagTreeGridStyle: Flow<String>
    suspend fun setTagTreeGridStyle(value: String)
    val tagTreeListView: Flow<Boolean>
    suspend fun setTagTreeListView(value: Boolean)
    val deviceFoldersCatalogueGridColumns: Flow<Int>
    suspend fun setDeviceFoldersCatalogueGridColumns(value: Int)
    val deviceFoldersCatalogueGridStyle: Flow<String>
    suspend fun setDeviceFoldersCatalogueGridStyle(value: String)
    val deviceFoldersCatalogueListView: Flow<Boolean>
    suspend fun setDeviceFoldersCatalogueListView(value: Boolean)
    val searchSortOrder: Flow<String>
    suspend fun setSearchSortOrder(value: String)
    val searchGroupBy: Flow<String>
    suspend fun setSearchGroupBy(value: String)
    val searchGridColumns: Flow<Int>
    suspend fun setSearchGridColumns(value: Int)
    val searchGridStyle: Flow<String>
    suspend fun setSearchGridStyle(value: String)
    val searchListView: Flow<Boolean>
    suspend fun setSearchListView(value: Boolean)
    val albumContentSortOrder: Flow<String>
    suspend fun setAlbumContentSortOrder(value: String)
    val albumContentGroupBy: Flow<String>
    suspend fun setAlbumContentGroupBy(value: String)
    val albumContentGridColumns: Flow<Int>
    suspend fun setAlbumContentGridColumns(value: Int)
    val albumContentGridStyle: Flow<String>
    suspend fun setAlbumContentGridStyle(value: String)
    val albumContentListView: Flow<Boolean>
    suspend fun setAlbumContentListView(value: Boolean)
    val folderContentSortOrder: Flow<String>
    suspend fun setFolderContentSortOrder(value: String)
    val folderContentGroupBy: Flow<String>
    suspend fun setFolderContentGroupBy(value: String)
    val folderContentGridColumns: Flow<Int>
    suspend fun setFolderContentGridColumns(value: Int)
    val folderContentGridStyle: Flow<String>
    suspend fun setFolderContentGridStyle(value: String)
    val folderContentListView: Flow<Boolean>
    suspend fun setFolderContentListView(value: Boolean)
    val binSortOrder: Flow<String>
    suspend fun setBinSortOrder(value: String)
    val binGroupBy: Flow<String>
    suspend fun setBinGroupBy(value: String)
    val binGridColumns: Flow<Int>
    suspend fun setBinGridColumns(value: Int)
    val binGridStyle: Flow<String>
    suspend fun setBinGridStyle(value: String)
    val binListView: Flow<Boolean>
    suspend fun setBinListView(value: Boolean)
    val favouritesSortOrder: Flow<String>
    suspend fun setFavouritesSortOrder(value: String)
    val favouritesGroupBy: Flow<String>
    suspend fun setFavouritesGroupBy(value: String)
    val favouritesGridColumns: Flow<Int>
    suspend fun setFavouritesGridColumns(value: Int)
    val favouritesGridStyle: Flow<String>
    suspend fun setFavouritesGridStyle(value: String)
    val favouritesListView: Flow<Boolean>
    suspend fun setFavouritesListView(value: Boolean)
    val lockedFolderSortOrder: Flow<String>
    suspend fun setLockedFolderSortOrder(value: String)
    val lockedFolderGroupBy: Flow<String>
    suspend fun setLockedFolderGroupBy(value: String)
    val lockedFolderGridColumns: Flow<Int>
    suspend fun setLockedFolderGridColumns(value: Int)
    val lockedFolderGridStyle: Flow<String>
    suspend fun setLockedFolderGridStyle(value: String)
    val lockedFolderListView: Flow<Boolean>
    suspend fun setLockedFolderListView(value: Boolean)
    val archiveSortOrder: Flow<String>
    suspend fun setArchiveSortOrder(value: String)
    val archiveGroupBy: Flow<String>
    suspend fun setArchiveGroupBy(value: String)
    val archiveGridColumns: Flow<Int>
    suspend fun setArchiveGridColumns(value: Int)
    val archiveGridStyle: Flow<String>
    suspend fun setArchiveGridStyle(value: String)
    val archiveListView: Flow<Boolean>
    suspend fun setArchiveListView(value: Boolean)
}

internal class UiPreferencesAdapter(
    private val uiPrefs: UiPreferencesManager
) : UiPreferencesContract {
    override fun isWelcomeCompletedSync() : Boolean = uiPrefs.isWelcomeCompletedSync()
    override val hasCompletedWelcome: Flow<Boolean> get() = uiPrefs.hasCompletedWelcome
    override suspend fun setCompletedWelcome(completed: Boolean) = uiPrefs.setCompletedWelcome(completed)
    override val homeScrollPosition: Flow<Pair<Int, Int>> get() = uiPrefs.homeScrollPosition
    override suspend fun saveHomeScrollPosition(index: Int, offset: Int) = uiPrefs.saveHomeScrollPosition(index, offset)
    override suspend fun clearHomeScrollPosition() = uiPrefs.clearHomeScrollPosition()
    override val theme: Flow<String> get() = uiPrefs.theme
    override suspend fun setTheme(value: String) = uiPrefs.setTheme(value)
    override val visibleHiddenGalleryFolders: Flow<Set<String>> get() = uiPrefs.visibleHiddenGalleryFolders
    override suspend fun setHiddenGalleryFolderVisible(path: String, visible: Boolean) = uiPrefs.setHiddenGalleryFolderVisible(path, visible)
    override val hiddenGalleryFolders: Flow<Set<String>> get() = uiPrefs.hiddenGalleryFolders
    override suspend fun setGalleryFolderVisible(path: String, visible: Boolean) = uiPrefs.setGalleryFolderVisible(path, visible)
    override val sortOrder: Flow<String> get() = uiPrefs.sortOrder
    override suspend fun setSortOrder(value: String) = uiPrefs.setSortOrder(value)
    override val photoStacksEnabled: Flow<Boolean> get() = uiPrefs.photoStacksEnabled
    override suspend fun setPhotoStacksEnabled(enabled: Boolean) = uiPrefs.setPhotoStacksEnabled(enabled)
    override val unstackedStackIds: Flow<Set<String>> get() = uiPrefs.unstackedStackIds
    override suspend fun unstackPhotoStack(stackId: String) = uiPrefs.unstackPhotoStack(stackId)
    override val stackTopPicks: Flow<Map<String, String>> get() = uiPrefs.stackTopPicks
    override suspend fun setPhotoStackTopPick(stackId: String, mediaUri: String) = uiPrefs.setPhotoStackTopPick(stackId, mediaUri)
    override val groupBy: Flow<String> get() = uiPrefs.groupBy
    override suspend fun setGroupBy(value: String) = uiPrefs.setGroupBy(value)
    override val folderSortOrder: Flow<String> get() = uiPrefs.folderSortOrder
    override suspend fun setFolderSortOrder(value: String) = uiPrefs.setFolderSortOrder(value)
    override val gridColumns: Flow<Int> get() = uiPrefs.gridColumns
    override suspend fun setGridColumns(value: Int) = uiPrefs.setGridColumns(value)
    override val gridStyle: Flow<String> get() = uiPrefs.gridStyle
    override suspend fun setGridStyle(value: String) = uiPrefs.setGridStyle(value)
    override val deviceFoldersCatalogueSortOrder: Flow<String> get() = uiPrefs.deviceFoldersCatalogueSortOrder
    override suspend fun setDeviceFoldersCatalogueSortOrder(value: String) = uiPrefs.setDeviceFoldersCatalogueSortOrder(value)
    override val deviceFoldersCatalogueGroupBy: Flow<String> get() = uiPrefs.deviceFoldersCatalogueGroupBy
    override suspend fun setDeviceFoldersCatalogueGroupBy(value: String) = uiPrefs.setDeviceFoldersCatalogueGroupBy(value)
    override val albumCatalogueGroupBy: Flow<String> get() = uiPrefs.albumCatalogueGroupBy
    override suspend fun setAlbumCatalogueGroupBy(value: String) = uiPrefs.setAlbumCatalogueGroupBy(value)
    override val albumCatalogueSortOrder: Flow<String> get() = uiPrefs.albumCatalogueSortOrder
    override suspend fun setAlbumCatalogueSortOrder(value: String) = uiPrefs.setAlbumCatalogueSortOrder(value)
    override val albumCatalogueGridColumns: Flow<Int> get() = uiPrefs.albumCatalogueGridColumns
    override suspend fun setAlbumCatalogueGridColumns(value: Int) = uiPrefs.setAlbumCatalogueGridColumns(value)
    override val albumCatalogueGridStyle: Flow<String> get() = uiPrefs.albumCatalogueGridStyle
    override suspend fun setAlbumCatalogueGridStyle(value: String) = uiPrefs.setAlbumCatalogueGridStyle(value)
    override val albumCatalogueListView: Flow<Boolean> get() = uiPrefs.albumCatalogueListView
    override suspend fun setAlbumCatalogueListView(value: Boolean) = uiPrefs.setAlbumCatalogueListView(value)
    override val tagTreeGroupBy: Flow<String> get() = uiPrefs.tagTreeGroupBy
    override suspend fun setTagTreeGroupBy(value: String) = uiPrefs.setTagTreeGroupBy(value)
    override val tagTreeSortOrder: Flow<String> get() = uiPrefs.tagTreeSortOrder
    override suspend fun setTagTreeSortOrder(value: String) = uiPrefs.setTagTreeSortOrder(value)
    override val tagTreeGridColumns: Flow<Int> get() = uiPrefs.tagTreeGridColumns
    override suspend fun setTagTreeGridColumns(value: Int) = uiPrefs.setTagTreeGridColumns(value)
    override val tagTreeGridStyle: Flow<String> get() = uiPrefs.tagTreeGridStyle
    override suspend fun setTagTreeGridStyle(value: String) = uiPrefs.setTagTreeGridStyle(value)
    override val tagTreeListView: Flow<Boolean> get() = uiPrefs.tagTreeListView
    override suspend fun setTagTreeListView(value: Boolean) = uiPrefs.setTagTreeListView(value)
    override val deviceFoldersCatalogueGridColumns: Flow<Int> get() = uiPrefs.deviceFoldersCatalogueGridColumns
    override suspend fun setDeviceFoldersCatalogueGridColumns(value: Int) = uiPrefs.setDeviceFoldersCatalogueGridColumns(value)
    override val deviceFoldersCatalogueGridStyle: Flow<String> get() = uiPrefs.deviceFoldersCatalogueGridStyle
    override suspend fun setDeviceFoldersCatalogueGridStyle(value: String) = uiPrefs.setDeviceFoldersCatalogueGridStyle(value)
    override val deviceFoldersCatalogueListView: Flow<Boolean> get() = uiPrefs.deviceFoldersCatalogueListView
    override suspend fun setDeviceFoldersCatalogueListView(value: Boolean) = uiPrefs.setDeviceFoldersCatalogueListView(value)
    override val searchSortOrder: Flow<String> get() = uiPrefs.searchSortOrder
    override suspend fun setSearchSortOrder(value: String) = uiPrefs.setSearchSortOrder(value)
    override val searchGroupBy: Flow<String> get() = uiPrefs.searchGroupBy
    override suspend fun setSearchGroupBy(value: String) = uiPrefs.setSearchGroupBy(value)
    override val searchGridColumns: Flow<Int> get() = uiPrefs.searchGridColumns
    override suspend fun setSearchGridColumns(value: Int) = uiPrefs.setSearchGridColumns(value)
    override val searchGridStyle: Flow<String> get() = uiPrefs.searchGridStyle
    override suspend fun setSearchGridStyle(value: String) = uiPrefs.setSearchGridStyle(value)
    override val searchListView: Flow<Boolean> get() = uiPrefs.searchListView
    override suspend fun setSearchListView(value: Boolean) = uiPrefs.setSearchListView(value)
    override val albumContentSortOrder: Flow<String> get() = uiPrefs.albumContentSortOrder
    override suspend fun setAlbumContentSortOrder(value: String) = uiPrefs.setAlbumContentSortOrder(value)
    override val albumContentGroupBy: Flow<String> get() = uiPrefs.albumContentGroupBy
    override suspend fun setAlbumContentGroupBy(value: String) = uiPrefs.setAlbumContentGroupBy(value)
    override val albumContentGridColumns: Flow<Int> get() = uiPrefs.albumContentGridColumns
    override suspend fun setAlbumContentGridColumns(value: Int) = uiPrefs.setAlbumContentGridColumns(value)
    override val albumContentGridStyle: Flow<String> get() = uiPrefs.albumContentGridStyle
    override suspend fun setAlbumContentGridStyle(value: String) = uiPrefs.setAlbumContentGridStyle(value)
    override val albumContentListView: Flow<Boolean> get() = uiPrefs.albumContentListView
    override suspend fun setAlbumContentListView(value: Boolean) = uiPrefs.setAlbumContentListView(value)
    override val folderContentSortOrder: Flow<String> get() = uiPrefs.folderContentSortOrder
    override suspend fun setFolderContentSortOrder(value: String) = uiPrefs.setFolderContentSortOrder(value)
    override val folderContentGroupBy: Flow<String> get() = uiPrefs.folderContentGroupBy
    override suspend fun setFolderContentGroupBy(value: String) = uiPrefs.setFolderContentGroupBy(value)
    override val folderContentGridColumns: Flow<Int> get() = uiPrefs.folderContentGridColumns
    override suspend fun setFolderContentGridColumns(value: Int) = uiPrefs.setFolderContentGridColumns(value)
    override val folderContentGridStyle: Flow<String> get() = uiPrefs.folderContentGridStyle
    override suspend fun setFolderContentGridStyle(value: String) = uiPrefs.setFolderContentGridStyle(value)
    override val folderContentListView: Flow<Boolean> get() = uiPrefs.folderContentListView
    override suspend fun setFolderContentListView(value: Boolean) = uiPrefs.setFolderContentListView(value)
    override val binSortOrder: Flow<String> get() = uiPrefs.binSortOrder
    override suspend fun setBinSortOrder(value: String) = uiPrefs.setBinSortOrder(value)
    override val binGroupBy: Flow<String> get() = uiPrefs.binGroupBy
    override suspend fun setBinGroupBy(value: String) = uiPrefs.setBinGroupBy(value)
    override val binGridColumns: Flow<Int> get() = uiPrefs.binGridColumns
    override suspend fun setBinGridColumns(value: Int) = uiPrefs.setBinGridColumns(value)
    override val binGridStyle: Flow<String> get() = uiPrefs.binGridStyle
    override suspend fun setBinGridStyle(value: String) = uiPrefs.setBinGridStyle(value)
    override val binListView: Flow<Boolean> get() = uiPrefs.binListView
    override suspend fun setBinListView(value: Boolean) = uiPrefs.setBinListView(value)
    override val favouritesSortOrder: Flow<String> get() = uiPrefs.favouritesSortOrder
    override suspend fun setFavouritesSortOrder(value: String) = uiPrefs.setFavouritesSortOrder(value)
    override val favouritesGroupBy: Flow<String> get() = uiPrefs.favouritesGroupBy
    override suspend fun setFavouritesGroupBy(value: String) = uiPrefs.setFavouritesGroupBy(value)
    override val favouritesGridColumns: Flow<Int> get() = uiPrefs.favouritesGridColumns
    override suspend fun setFavouritesGridColumns(value: Int) = uiPrefs.setFavouritesGridColumns(value)
    override val favouritesGridStyle: Flow<String> get() = uiPrefs.favouritesGridStyle
    override suspend fun setFavouritesGridStyle(value: String) = uiPrefs.setFavouritesGridStyle(value)
    override val favouritesListView: Flow<Boolean> get() = uiPrefs.favouritesListView
    override suspend fun setFavouritesListView(value: Boolean) = uiPrefs.setFavouritesListView(value)
    override val lockedFolderSortOrder: Flow<String> get() = uiPrefs.lockedFolderSortOrder
    override suspend fun setLockedFolderSortOrder(value: String) = uiPrefs.setLockedFolderSortOrder(value)
    override val lockedFolderGroupBy: Flow<String> get() = uiPrefs.lockedFolderGroupBy
    override suspend fun setLockedFolderGroupBy(value: String) = uiPrefs.setLockedFolderGroupBy(value)
    override val lockedFolderGridColumns: Flow<Int> get() = uiPrefs.lockedFolderGridColumns
    override suspend fun setLockedFolderGridColumns(value: Int) = uiPrefs.setLockedFolderGridColumns(value)
    override val lockedFolderGridStyle: Flow<String> get() = uiPrefs.lockedFolderGridStyle
    override suspend fun setLockedFolderGridStyle(value: String) = uiPrefs.setLockedFolderGridStyle(value)
    override val lockedFolderListView: Flow<Boolean> get() = uiPrefs.lockedFolderListView
    override suspend fun setLockedFolderListView(value: Boolean) = uiPrefs.setLockedFolderListView(value)
    override val archiveSortOrder: Flow<String> get() = uiPrefs.archiveSortOrder
    override suspend fun setArchiveSortOrder(value: String) = uiPrefs.setArchiveSortOrder(value)
    override val archiveGroupBy: Flow<String> get() = uiPrefs.archiveGroupBy
    override suspend fun setArchiveGroupBy(value: String) = uiPrefs.setArchiveGroupBy(value)
    override val archiveGridColumns: Flow<Int> get() = uiPrefs.archiveGridColumns
    override suspend fun setArchiveGridColumns(value: Int) = uiPrefs.setArchiveGridColumns(value)
    override val archiveGridStyle: Flow<String> get() = uiPrefs.archiveGridStyle
    override suspend fun setArchiveGridStyle(value: String) = uiPrefs.setArchiveGridStyle(value)
    override val archiveListView: Flow<Boolean> get() = uiPrefs.archiveListView
    override suspend fun setArchiveListView(value: Boolean) = uiPrefs.setArchiveListView(value)
}
