package com.amresalehin.emregallery.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.amresalehin.emregallery.data.CustomAlbum
import com.amresalehin.emregallery.data.MediaItem

/**
 * Routes and hosts all non-viewer app destinations, keeping persistent off-screen subtrees
 * (Home, Albums, People) mounted in isolated recomposition scopes so each subtree collects
 * only the preference slices it actually reads.
 */
@Composable
fun GalleryDestinationHost(
    navState: GalleryNavigationState,
    mediaState: MediaLibraryState,
    visibleMediaState: VisibleMediaUiState,
    scrollStates: GalleryScrollStateHolder,
    activeCustomAlbum: CustomAlbum?,
    activeCollectionMediaType: String?,
    activeAlbumTitle: String?,
    topContentPadding: Dp,
    bottomContentPadding: Dp,
    settingsTopPadding: Dp,
    viewModel: GalleryViewModel,
    actions: MediaActionsController,
    modalState: GalleryModalState,
    onOpenInViewer: (MediaItem, List<MediaItem>) -> Unit,
    onBack: () -> Unit
) {
    val baseDestination = navState.baseDestination
    val media = mediaState.media

    // Retain AlbumsScreen off-screen once visited to preserve scroll and remembered UI state.
    if (navState.hasOpenedAlbumsScreen || baseDestination == Destination.ALBUMS) {
        PersistentAlbumsHost(
            albumsVisible = baseDestination == Destination.ALBUMS,
            media = media,
            isRefreshing = mediaState.isRefreshing,
            visibleMediaForCurrentFilter = visibleMediaState.visibleMediaForCurrentFilter,
            topContentPadding = topContentPadding,
            bottomContentPadding = bottomContentPadding,
            viewModel = viewModel,
            modalState = modalState,
            onOpenInViewer = onOpenInViewer
        )
    }

    // Retain face-index and People UI state after the first visit.
    if (navState.hasOpenedPeopleScreen) {
        PersistentPeopleHost(
            peopleVisible = baseDestination == Destination.PEOPLE,
            peopleMedia = visibleMediaState.peopleMedia,
            activePersonId = navState.activePersonId,
            viewModel = viewModel,
            onOpenInViewer = onOpenInViewer,
            onBack = onBack
        )
    }

    // Keep the main Home/collection grid mounted so navigating away and back does not
    // recreate its grid, scroll effects, or remembered UI state.
    PersistentHomeHost(
        homeVisible = baseDestination == Destination.HOME,
        navState = navState,
        mediaState = mediaState,
        visibleMediaState = visibleMediaState,
        scrollStates = scrollStates,
        activeCustomAlbum = activeCustomAlbum,
        activeCollectionMediaType = activeCollectionMediaType,
        activeAlbumTitle = activeAlbumTitle,
        topContentPadding = topContentPadding,
        bottomContentPadding = bottomContentPadding,
        viewModel = viewModel,
        actions = actions,
        modalState = modalState,
        onOpenInViewer = onOpenInViewer,
        onBack = onBack
    )

    when (baseDestination) {
        Destination.HOME,
        Destination.ALBUMS,
        Destination.VIEWER,
        Destination.PEOPLE -> Unit

        Destination.FAVOURITES -> {
            val collections by viewModel.prefsSlices.collections.collectAsStateWithLifecycle()
            val favouritesPresentation by viewModel.prefsSlices.favourites.collectAsStateWithLifecycle()
            val favouriteItems = remember(media, collections.favourites, collections.hidden, collections.inBin, collections.archive) {
                GalleryMediaFilter.filterFavourites(
                    media = media,
                    favourites = collections.favourites,
                    hidden = collections.hidden,
                    inBin = collections.inBin,
                    archive = collections.archive
                )
            }
            FavouritesScreen(
                items = favouriteItems,
                isRefreshing = mediaState.isRefreshing,
                onRefresh = { viewModel.refreshMedia(userInitiated = true) },
                onBack = onBack,
                onOpen = { onOpenInViewer(it, favouriteItems) },
                onRemoveFavourite = { item -> viewModel.toggleFavourite(item.uri) },
                sortOrder = favouritesPresentation.sortOrder,
                groupBy = favouritesPresentation.groupBy,
                gridColumns = favouritesPresentation.gridColumns,
                gridStyle = favouritesPresentation.gridStyle,
                listViewSelected = favouritesPresentation.listView,
                onOpenViewOptions = { viewModel.navigation.setHomeViewOptionsVisible(true) }
            )
        }

        Destination.BIN -> {
            val collections by viewModel.prefsSlices.collections.collectAsStateWithLifecycle()
            val binPresentation by viewModel.prefsSlices.bin.collectAsStateWithLifecycle()
            val binItems = remember(media, collections.inBin) {
                GalleryMediaFilter.filterBin(media, collections.inBin)
            }
            BinScreen(
                items = binItems,
                isRefreshing = mediaState.isRefreshing,
                onRefresh = { viewModel.refreshMedia(userInitiated = true) },
                onBack = onBack,
                onOpen = { onOpenInViewer(it, binItems) },
                onRestore = { item -> actions.restoreFromDeviceTrash(listOf(item)) },
                onRestoreBatch = { uris -> actions.restoreFromDeviceTrash(media.filter { it.uri in uris }) },
                onDeletePermanently = { item -> actions.permanentlyDelete(listOf(item)) },
                onDeletePermanentlyBatch = { items -> actions.permanentlyDelete(items) },
                onEmptyBin = { items -> actions.permanentlyDelete(items) },
                sortOrder = binPresentation.sortOrder,
                groupBy = binPresentation.groupBy,
                gridColumns = binPresentation.gridColumns,
                gridStyle = binPresentation.gridStyle,
                listViewSelected = binPresentation.listView,
                onOpenViewOptions = { viewModel.navigation.setHomeViewOptionsVisible(true) }
            )
        }

        Destination.VIDEOS -> {
            val collections by viewModel.prefsSlices.collections.collectAsStateWithLifecycle()
            val homeAndCollections by viewModel.prefsSlices.homeAndCollections.collectAsStateWithLifecycle()
            val generalPrefs by viewModel.prefsSlices.general.collectAsStateWithLifecycle()
            val videoItems = remember(media, collections.hidden, collections.inBin, collections.archive) {
                GalleryMediaFilter.filterVideos(media, collections.hidden, collections.inBin, collections.archive)
            }
            FilteredCollectionHomeScreen(
                title = "Videos",
                items = videoItems,
                allMedia = media,
                mediaState = mediaState,
                homePresentation = homeAndCollections.home,
                lockedFolderPinHash = generalPrefs.lockedFolderPinHash,
                topContentPadding = topContentPadding,
                bottomContentPadding = bottomContentPadding,
                viewModel = viewModel,
                actions = actions,
                modalState = modalState,
                onBack = onBack,
                onOpenInViewer = onOpenInViewer
            )
        }

        Destination.RECENTLY_ADDED -> {
            val collections by viewModel.prefsSlices.collections.collectAsStateWithLifecycle()
            val homeAndCollections by viewModel.prefsSlices.homeAndCollections.collectAsStateWithLifecycle()
            val generalPrefs by viewModel.prefsSlices.general.collectAsStateWithLifecycle()
            val recentItems = remember(media, collections.hidden, collections.inBin, collections.archive) {
                GalleryMediaFilter.filterRecentlyAdded(media, collections.hidden, collections.inBin, collections.archive)
            }
            FilteredCollectionHomeScreen(
                title = "Recently added",
                items = recentItems,
                allMedia = media,
                mediaState = mediaState,
                homePresentation = homeAndCollections.home,
                lockedFolderPinHash = generalPrefs.lockedFolderPinHash,
                topContentPadding = topContentPadding,
                bottomContentPadding = bottomContentPadding,
                viewModel = viewModel,
                actions = actions,
                modalState = modalState,
                onBack = onBack,
                onOpenInViewer = onOpenInViewer
            )
        }

        Destination.LOCKED_FOLDER -> {
            val collections by viewModel.prefsSlices.collections.collectAsStateWithLifecycle()
            val lockedPresentation by viewModel.prefsSlices.lockedFolder.collectAsStateWithLifecycle()
            val generalPrefs by viewModel.prefsSlices.general.collectAsStateWithLifecycle()
            val legacyLocked = remember(media, collections.hidden, collections.inBin) {
                GalleryMediaFilter.filterLegacyLocked(media, collections.hidden, collections.inBin)
            }
            val allLockedItems = remember(mediaState.lockedVaultItems, legacyLocked) {
                (mediaState.lockedVaultItems + legacyLocked).distinctBy { it.id }
            }
            val availableGalleryMedia = remember(media, collections.hidden, collections.inBin, collections.archive) {
                GalleryMediaFilter.filterStandardVisible(media, collections.hidden, collections.inBin, collections.archive)
            }
            LockedFolderScreen(
                items = allLockedItems,
                availableGalleryMedia = availableGalleryMedia,
                isUnlocked = navState.isLockedFolderUnlocked,
                hasPinSet = !generalPrefs.lockedFolderPinHash.isNullOrBlank(),
                onBack = {
                    viewModel.navigation.setLockedFolderUnlocked(false)
                    onBack()
                },
                onOpen = { onOpenInViewer(it, allLockedItems) },
                onUnlockItem = { item -> actions.unlockLockedItem(item) },
                onUnlockBatch = { uris ->
                    actions.unlockLockedBatch(uris, allLockedItems.filter { it.uri in uris })
                },
                onDeleteBatchToBin = { uris ->
                    actions.deleteLockedBatchPermanently(uris, allLockedItems.filter { it.uri in uris })
                },
                onAddItemsToLocked = { uris ->
                    actions.moveItemsToLocked(uris, generalPrefs.lockedFolderPinHash) {
                        modalState.showLockedFolderSetupPrompt = true
                    }
                },
                onSetPin = { newPin -> viewModel.setLockedFolderPin(newPin) },
                onVerifyPin = { pin -> viewModel.verifyLockedFolderPin(pin) },
                onUnlockSuccess = { viewModel.navigation.setLockedFolderUnlocked(true) },
                onLockAgain = { viewModel.navigation.setLockedFolderUnlocked(false) },
                sortOrder = lockedPresentation.sortOrder,
                groupBy = lockedPresentation.groupBy,
                gridColumns = lockedPresentation.gridColumns,
                gridStyle = lockedPresentation.gridStyle,
                listViewSelected = lockedPresentation.listView,
                onOpenViewOptions = { viewModel.navigation.setHomeViewOptionsVisible(true) }
            )
        }

        Destination.ARCHIVE -> {
            val collections by viewModel.prefsSlices.collections.collectAsStateWithLifecycle()
            val archivePresentation by viewModel.prefsSlices.archive.collectAsStateWithLifecycle()
            val archiveItems = remember(media, collections.archive, collections.inBin, collections.hidden) {
                GalleryMediaFilter.filterArchive(media, collections.archive, collections.inBin, collections.hidden)
            }
            ArchiveScreen(
                items = archiveItems,
                isRefreshing = mediaState.isRefreshing,
                onRefresh = { viewModel.refreshMedia(userInitiated = true) },
                onBack = onBack,
                onOpen = { onOpenInViewer(it, archiveItems) },
                onUnarchive = { item -> viewModel.setArchived(item.uri, false) },
                sortOrder = archivePresentation.sortOrder,
                groupBy = archivePresentation.groupBy,
                gridColumns = archivePresentation.gridColumns,
                gridStyle = archivePresentation.gridStyle,
                listViewSelected = archivePresentation.listView,
                onOpenViewOptions = { viewModel.navigation.setHomeViewOptionsVisible(true) }
            )
        }

        Destination.MAP -> {
            val collections by viewModel.prefsSlices.collections.collectAsStateWithLifecycle()
            val mapMedia = remember(media, collections.hidden, collections.inBin, collections.archive) {
                GalleryMediaFilter.filterStandardVisible(media, collections.hidden, collections.inBin, collections.archive)
            }
            PhotoMapScreen(
                media = mapMedia,
                focusItem = navState.mapFocusItem,
                onBack = onBack,
                onOpen = { photo -> onOpenInViewer(photo, mapMedia) }
            )
        }

        Destination.DEVICE_FOLDERS -> {
            val collections by viewModel.prefsSlices.collections.collectAsStateWithLifecycle()
            val foldersPresentation by viewModel.prefsSlices.deviceFoldersCatalogue.collectAsStateWithLifecycle()
            val visibleMedia = remember(media, collections.hidden, collections.inBin, collections.archive) {
                GalleryMediaFilter.filterStandardVisible(media, collections.hidden, collections.inBin, collections.archive)
            }
            DeviceFoldersScreen(
                media = visibleMedia,
                isRefreshing = mediaState.isRefreshing,
                onRefresh = { viewModel.refreshMedia(userInitiated = true) },
                onBack = onBack,
                onOpenFolder = { folderPath -> viewModel.openDeviceFolder(folderPath, Destination.DEVICE_FOLDERS) },
                folderSortOrder = foldersPresentation.sortOrder,
                groupBy = foldersPresentation.groupBy,
                gridColumns = foldersPresentation.gridColumns,
                gridStyle = foldersPresentation.gridStyle,
                listViewSelected = foldersPresentation.listView,
                onOpenViewOptions = { viewModel.navigation.setHomeViewOptionsVisible(true) }
            )
        }

        Destination.ALBUM_CATALOG -> {
            val collections by viewModel.prefsSlices.collections.collectAsStateWithLifecycle()
            val albumCatalogue by viewModel.prefsSlices.albumCatalogue.collectAsStateWithLifecycle()
            val homeAndCollections by viewModel.prefsSlices.homeAndCollections.collectAsStateWithLifecycle()
            AlbumCatalogScreen(
                albums = collections.customAlbums,
                media = media,
                hidden = collections.hidden,
                inBin = collections.inBin,
                archive = collections.archive,
                isRefreshing = mediaState.isRefreshing,
                onRefresh = { viewModel.refreshMedia(userInitiated = true) },
                onBack = onBack,
                onCreateAlbum = { parentPath -> modalState.openCreateAlbum(parentPath) },
                onOpenAlbum = { album -> viewModel.openCollection(album.id, Destination.ALBUM_CATALOG) },
                folderSortOrder = albumCatalogue.sortOrder,
                groupBy = albumCatalogue.groupBy,
                gridColumns = homeAndCollections.home.gridColumns,
                gridStyle = homeAndCollections.home.gridStyle,
                listViewSelected = navState.albumCatalogListView,
                onOpenViewOptions = { viewModel.navigation.setHomeViewOptionsVisible(true) }
            )
        }

        Destination.SETTINGS,
        Destination.LIBRARY_OVERVIEW,
        Destination.INDEXING_STATUS,
        Destination.OCR_SETTINGS,
        Destination.AI_SETTINGS,
        Destination.ABOUT,
        Destination.MEDIA_INBOX,
        Destination.SEARCH -> GalleryUtilityDestinationHost(
            baseDestination = baseDestination,
            navState = navState,
            mediaState = mediaState,
            bottomContentPadding = bottomContentPadding,
            settingsTopPadding = settingsTopPadding,
            viewModel = viewModel,
            actions = actions,
            modalState = modalState,
            onOpenInViewer = onOpenInViewer,
            onBack = onBack
        )
    }
}

@Composable
private fun PersistentAlbumsHost(
    albumsVisible: Boolean,
    media: List<MediaItem>,
    isRefreshing: Boolean,
    visibleMediaForCurrentFilter: List<MediaItem>,
    topContentPadding: Dp,
    bottomContentPadding: Dp,
    viewModel: GalleryViewModel,
    modalState: GalleryModalState,
    onOpenInViewer: (MediaItem, List<MediaItem>) -> Unit
) {
    val collections by viewModel.prefsSlices.collections.collectAsStateWithLifecycle()
    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                alpha = if (albumsVisible) 1f else 0f
                translationX = if (albumsVisible) 0f else size.width * 2f
            }
            .zIndex(if (albumsVisible) 1f else -1f)
    ) {
        AlbumsScreen(
            media = media,
            favourites = collections.favourites,
            hidden = collections.hidden,
            inBin = collections.inBin,
            archive = collections.archive,
            customAlbums = collections.customAlbums,
            topContentPadding = topContentPadding,
            bottomContentPadding = bottomContentPadding,
            isRefreshing = isRefreshing,
            onRefresh = { viewModel.refreshMedia(userInitiated = true) },
            onFilter = { filter ->
                if (filter in ALBUM_SHORTCUT_FILTERS) {
                    viewModel.navigation.openAlbumsFilterShortcut(filter)
                } else {
                    viewModel.openCollection(filter, Destination.ALBUMS)
                }
            },
            onOpenFolder = { folderPath -> viewModel.openDeviceFolder(folderPath, Destination.ALBUMS) },
            onOpen = { onOpenInViewer(it, visibleMediaForCurrentFilter) },
            onOpenPerson = { personId -> viewModel.navigation.openPerson(personId) },
            onOpenBrowser = { viewModel.navigation.openBrowser() },
            isVisible = albumsVisible,
            onCreateAlbumClick = { parentPreset -> modalState.openCreateAlbum(parentPreset) },
            onDeleteAlbum = { id -> viewModel.deleteCustomAlbum(id) },
            onRenameAlbum = { id, newName -> viewModel.renameCustomAlbum(id, newName) }
        )
    }
}

@Composable
private fun PersistentPeopleHost(
    peopleVisible: Boolean,
    peopleMedia: List<MediaItem>,
    activePersonId: String?,
    viewModel: GalleryViewModel,
    onOpenInViewer: (MediaItem, List<MediaItem>) -> Unit,
    onBack: () -> Unit
) {
    val homeAndCollections by viewModel.prefsSlices.homeAndCollections.collectAsStateWithLifecycle()
    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                alpha = if (peopleVisible) 1f else 0f
                translationX = if (peopleVisible) 0f else size.width * 2f
            }
            .zIndex(if (peopleVisible) 1f else -1f)
    ) {
        PeopleScreen(
            media = peopleMedia,
            initialPersonId = activePersonId,
            isVisible = peopleVisible,
            gridColumns = homeAndCollections.home.gridColumns,
            gridStyle = homeAndCollections.home.gridStyle,
            onBack = {
                viewModel.navigation.setActivePersonId(null)
                onBack()
            },
            onOpenMedia = { item -> onOpenInViewer(item, peopleMedia) },
            onOpenPersonMedia = { item, personOrderedMedia -> onOpenInViewer(item, personOrderedMedia) },
            onOpenIndexStatus = { viewModel.navigation.navigateTo(Destination.INDEXING_STATUS) }
        )
    }
}

@Composable
private fun PersistentHomeHost(
    homeVisible: Boolean,
    navState: GalleryNavigationState,
    mediaState: MediaLibraryState,
    visibleMediaState: VisibleMediaUiState,
    scrollStates: GalleryScrollStateHolder,
    activeCustomAlbum: CustomAlbum?,
    activeCollectionMediaType: String?,
    activeAlbumTitle: String?,
    topContentPadding: Dp,
    bottomContentPadding: Dp,
    viewModel: GalleryViewModel,
    actions: MediaActionsController,
    modalState: GalleryModalState,
    onOpenInViewer: (MediaItem, List<MediaItem>) -> Unit,
    onBack: () -> Unit
) {
    val homeAndCollections by viewModel.prefsSlices.homeAndCollections.collectAsStateWithLifecycle()
    val media = mediaState.media
    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                alpha = if (homeVisible) 1f else 0f
                translationX = if (homeVisible) 0f else size.width * 2f
            }
            .zIndex(if (homeVisible) 1f else -1f)
    ) {
        key(
            when (activeCollectionMediaType) {
                "folder" -> "folder-grid"
                "album" -> "album-grid"
                else -> "home-grid"
            },
            if (activeCollectionMediaType == "folder") navState.albumFilter else null,
            if (activeCollectionMediaType == "folder") navState.folderOpenGeneration else navState.collectionOpenGeneration
        ) {
            val activePresentation = when (activeCollectionMediaType) {
                "album" -> homeAndCollections.albumContent
                "folder" -> homeAndCollections.folderContent
                else -> homeAndCollections.home
            }
            HomeScreen(
                isVisible = homeVisible,
                listState = when (activeCollectionMediaType) {
                    "folder" -> scrollStates.folderListState
                    "album" -> scrollStates.albumCollectionListState
                    else -> scrollStates.homeListState
                },
                gridState = when (activeCollectionMediaType) {
                    "folder" -> scrollStates.folderGridState
                    "album" -> scrollStates.albumCollectionGridState
                    else -> scrollStates.homeGridState
                },
                media = visibleMediaState.visibleMediaForCurrentFilter,
                loading = !navState.isDeviceFolderCollection && (mediaState.loading || visibleMediaState.visibleMediaLoading),
                collectionLoading = visibleMediaState.folderCollectionLoading,
                mediaLoadError = mediaState.mediaLoadError,
                hasMoreMedia = mediaState.hasMoreMedia,
                isLoadingMoreMedia = mediaState.isLoadingMoreMedia,
                isHydratingMediaOutline = mediaState.isHydratingMediaOutline,
                onLoadMoreMedia = { viewModel.loadMoreMedia() },
                onMediaPageRetryReset = { viewModel.resetAutoLoadRetryForCurrentDestination() },
                onLoadAllMedia = { viewModel.loadAllMedia() },
                isRefreshing = mediaState.isRefreshing,
                onRefresh = { viewModel.refreshMedia(userInitiated = true) },
                onPermissionGranted = { viewModel.refreshMedia() },
                albumTitle = activeAlbumTitle,
                sortOrder = activePresentation.sortOrder,
                folderSortOrder = homeAndCollections.folderSortOrder,
                groupBy = activePresentation.groupBy,
                gridColumns = activePresentation.gridColumns,
                gridStyle = activePresentation.gridStyle,
                collectionMediaType = activeCollectionMediaType,
                collectionListView = activePresentation.listView,
                onCollectionListViewChange = { viewModel.setCollectionListView(activeCollectionMediaType, it) },
                onCollectionSortOrderChange = { viewModel.setCollectionSortOrder(activeCollectionMediaType, it) },
                onCollectionFolderSortOrderChange = { viewModel.setFolderSortOrder(it) },
                onCollectionGroupByChange = { viewModel.setCollectionGroupBy(activeCollectionMediaType, it) },
                onCollectionGridColumnsChange = { viewModel.setCollectionGridColumns(activeCollectionMediaType, it) },
                onCollectionGridStyleChange = { viewModel.setCollectionGridStyle(activeCollectionMediaType, it) },
                topContentPadding = topContentPadding,
                bottomContentPadding = bottomContentPadding,
                onClearAlbumFilter = onBack,
                onAddPhotosToAlbum = if (activeCustomAlbum != null && activeCollectionMediaType == "album") {
                    { modalState.showAddPhotosPickerForAlbum = activeCustomAlbum }
                } else null,
                onMoveToBin = { uris -> actions.moveToDeviceTrash(media.filter { it.uri in uris }) },
                onMoveToLocked = { uris ->
                    actions.moveItemsToLocked(uris, viewModel.prefsSlices.general.value.lockedFolderPinHash) {
                        modalState.showLockedFolderSetupPrompt = true
                    }
                },
                onShareItems = { uris -> actions.shareItems(media.filter { it.uri in uris }) },
                onAddToAlbum = { uris ->
                    media.firstOrNull { it.uri in uris }?.let { modalState.openAddToAlbum(it) }
                },
                selectedUris = navState.homeSelectedUris,
                onSelectionChange = { viewModel.navigation.setHomeSelectedUris(it) },
                enableSlideSelection = navState.baseDestination == Destination.HOME && activeCollectionMediaType == null,
                onOpen = onOpenInViewer
            )
        }
    }
}

@Composable
private fun FilteredCollectionHomeScreen(
    title: String,
    items: List<MediaItem>,
    allMedia: List<MediaItem>,
    mediaState: MediaLibraryState,
    homePresentation: PresentationOptions,
    lockedFolderPinHash: String?,
    topContentPadding: Dp,
    bottomContentPadding: Dp,
    viewModel: GalleryViewModel,
    actions: MediaActionsController,
    modalState: GalleryModalState,
    onBack: () -> Unit,
    onOpenInViewer: (MediaItem, List<MediaItem>) -> Unit
) {
    HomeScreen(
        media = items,
        loading = mediaState.loading,
        mediaLoadError = mediaState.mediaLoadError,
        hasMoreMedia = mediaState.hasMoreMedia,
        isLoadingMoreMedia = mediaState.isLoadingMoreMedia,
        onLoadMoreMedia = { viewModel.loadMoreMedia() },
        onLoadAllMedia = { viewModel.loadAllMedia() },
        isRefreshing = mediaState.isRefreshing,
        onRefresh = { viewModel.refreshMedia(userInitiated = true) },
        onPermissionGranted = { viewModel.refreshMedia() },
        albumTitle = title,
        sortOrder = homePresentation.sortOrder,
        groupBy = homePresentation.groupBy,
        gridColumns = homePresentation.gridColumns,
        gridStyle = homePresentation.gridStyle,
        topContentPadding = topContentPadding,
        bottomContentPadding = bottomContentPadding,
        onClearAlbumFilter = onBack,
        onAddPhotosToAlbum = null,
        onMoveToBin = { uris -> actions.moveToDeviceTrash(allMedia.filter { it.uri in uris }) },
        onMoveToLocked = { uris ->
            actions.moveItemsToLocked(uris, lockedFolderPinHash) {
                modalState.showLockedFolderSetupPrompt = true
            }
        },
        onShareItems = { uris -> actions.shareItems(allMedia.filter { it.uri in uris }) },
        onAddToAlbum = null,
        onOpen = onOpenInViewer
    )
}

private val ALBUM_SHORTCUT_FILTERS = setOf(
    "Map",
    "Folders",
    "Albums",
    "Favourites",
    "Bin",
    "Videos",
    "Recently added",
    "Hidden",
    "Locked folder",
    "Archive",
    "People",
    "Saved",
    "Saved Media Library",
    "Saved Library",
    "Media Downloader",
    "Media Inbox",
    "Inbox"
)
