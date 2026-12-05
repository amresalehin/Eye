package com.amresalehin.emregallery.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.zIndex
import com.amresalehin.emregallery.data.CustomAlbum
import com.amresalehin.emregallery.data.MediaItem

/**
 * Routes and hosts all non-viewer app destinations, keeping persistent off-screen subtrees
 * (Home, Albums, People) mounted to preserve scroll and lazy state across transitions.
 */
@Composable
fun GalleryDestinationHost(
    navState: GalleryNavigationState,
    mediaState: MediaLibraryState,
    prefsState: GalleryPreferencesState,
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
    val collections = prefsState.collections
    val presentation = prefsState.presentation
    val media = mediaState.media

    // Retain AlbumsScreen off-screen once visited to preserve scroll and remembered UI state.
    if (navState.hasOpenedAlbumsScreen || baseDestination == Destination.ALBUMS) {
        val albumsVisible = baseDestination == Destination.ALBUMS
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
                isRefreshing = mediaState.isRefreshing,
                onRefresh = { viewModel.refreshMedia(userInitiated = true) },
                onFilter = { filter ->
                    if (filter in ALBUM_SHORTCUT_FILTERS) {
                        viewModel.navigation.openAlbumsFilterShortcut(filter)
                    } else {
                        viewModel.openCollection(filter, Destination.ALBUMS)
                    }
                },
                onOpenFolder = { folderPath -> viewModel.openDeviceFolder(folderPath, Destination.ALBUMS) },
                onOpen = { onOpenInViewer(it, visibleMediaState.visibleMediaForCurrentFilter) },
                onOpenPerson = { personId -> viewModel.navigation.openPerson(personId) },
                onOpenBrowser = { viewModel.navigation.openBrowser() },
                isVisible = albumsVisible,
                onCreateAlbumClick = { parentPreset -> modalState.openCreateAlbum(parentPreset) },
                onDeleteAlbum = { id -> viewModel.deleteCustomAlbum(id) },
                onRenameAlbum = { id, newName -> viewModel.renameCustomAlbum(id, newName) }
            )
        }
    }

    // Retain face-index and People UI state after the first visit.
    if (navState.hasOpenedPeopleScreen) {
        val peopleVisible = baseDestination == Destination.PEOPLE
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
                media = visibleMediaState.peopleMedia,
                initialPersonId = navState.activePersonId,
                isVisible = peopleVisible,
                onBack = {
                    viewModel.navigation.setActivePersonId(null)
                    onBack()
                },
                onOpenMedia = { item -> onOpenInViewer(item, visibleMediaState.peopleMedia) },
                onOpenIndexStatus = { viewModel.navigation.navigateTo(Destination.INDEXING_STATUS) }
            )
        }
    }

    // Keep the main Home/collection grid mounted so navigating away and back does not
    // recreate its grid, scroll effects, or remembered UI state.
    val homeVisible = baseDestination == Destination.HOME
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
                "album" -> presentation.albumContent
                "folder" -> presentation.folderContent
                else -> presentation.home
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
                folderSortOrder = presentation.folderSortOrder,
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
                    actions.moveItemsToLocked(uris, prefsState.lockedFolderPinHash) {
                        modalState.showLockedFolderSetupPrompt = true
                    }
                },
                onShareItems = { uris -> actions.shareItems(media.filter { it.uri in uris }) },
                onAddToAlbum = { uris ->
                    media.firstOrNull { it.uri in uris }?.let { modalState.openAddToAlbum(it) }
                },
                selectedUris = navState.homeSelectedUris,
                onSelectionChange = { viewModel.navigation.setHomeSelectedUris(it) },
                enableSlideSelection = baseDestination == Destination.HOME && activeCollectionMediaType == null,
                onOpen = onOpenInViewer
            )
        }
    }

    when (baseDestination) {
        Destination.HOME,
        Destination.ALBUMS,
        Destination.VIEWER,
        Destination.PEOPLE -> Unit

        Destination.FAVOURITES -> {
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
                sortOrder = presentation.favourites.sortOrder,
                groupBy = presentation.favourites.groupBy,
                gridColumns = presentation.favourites.gridColumns,
                gridStyle = presentation.favourites.gridStyle,
                listViewSelected = presentation.favourites.listView,
                onOpenViewOptions = { viewModel.navigation.setHomeViewOptionsVisible(true) }
            )
        }

        Destination.BIN -> {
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
                sortOrder = presentation.bin.sortOrder,
                groupBy = presentation.bin.groupBy,
                gridColumns = presentation.bin.gridColumns,
                gridStyle = presentation.bin.gridStyle,
                listViewSelected = presentation.bin.listView,
                onOpenViewOptions = { viewModel.navigation.setHomeViewOptionsVisible(true) }
            )
        }

        Destination.VIDEOS -> {
            val videoItems = remember(media, collections.hidden, collections.inBin, collections.archive) {
                GalleryMediaFilter.filterVideos(media, collections.hidden, collections.inBin, collections.archive)
            }
            FilteredCollectionHomeScreen(
                title = "Videos",
                items = videoItems,
                allMedia = media,
                mediaState = mediaState,
                homePresentation = presentation.home,
                lockedFolderPinHash = prefsState.lockedFolderPinHash,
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
            val recentItems = remember(media, collections.hidden, collections.inBin, collections.archive) {
                GalleryMediaFilter.filterRecentlyAdded(media, collections.hidden, collections.inBin, collections.archive)
            }
            FilteredCollectionHomeScreen(
                title = "Recently added",
                items = recentItems,
                allMedia = media,
                mediaState = mediaState,
                homePresentation = presentation.home,
                lockedFolderPinHash = prefsState.lockedFolderPinHash,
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
                hasPinSet = !prefsState.lockedFolderPinHash.isNullOrBlank(),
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
                    actions.moveItemsToLocked(uris, prefsState.lockedFolderPinHash) {
                        modalState.showLockedFolderSetupPrompt = true
                    }
                },
                onSetPin = { newPin -> viewModel.setLockedFolderPin(newPin) },
                onVerifyPin = { pin -> viewModel.verifyLockedFolderPin(pin) },
                onUnlockSuccess = { viewModel.navigation.setLockedFolderUnlocked(true) },
                onLockAgain = { viewModel.navigation.setLockedFolderUnlocked(false) },
                sortOrder = presentation.lockedFolder.sortOrder,
                groupBy = presentation.lockedFolder.groupBy,
                gridColumns = presentation.lockedFolder.gridColumns,
                gridStyle = presentation.lockedFolder.gridStyle,
                listViewSelected = presentation.lockedFolder.listView,
                onOpenViewOptions = { viewModel.navigation.setHomeViewOptionsVisible(true) }
            )
        }

        Destination.ARCHIVE -> {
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
                sortOrder = presentation.archive.sortOrder,
                groupBy = presentation.archive.groupBy,
                gridColumns = presentation.archive.gridColumns,
                gridStyle = presentation.archive.gridStyle,
                listViewSelected = presentation.archive.listView,
                onOpenViewOptions = { viewModel.navigation.setHomeViewOptionsVisible(true) }
            )
        }

        Destination.MAP -> {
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

        Destination.DEVICE_FOLDERS -> DeviceFoldersScreen(
            media = GalleryMediaFilter.filterStandardVisible(media, collections.hidden, collections.inBin, collections.archive),
            isRefreshing = mediaState.isRefreshing,
            onRefresh = { viewModel.refreshMedia(userInitiated = true) },
            onBack = onBack,
            onOpenFolder = { folderPath -> viewModel.openDeviceFolder(folderPath, Destination.DEVICE_FOLDERS) },
            folderSortOrder = presentation.deviceFoldersCatalogue.sortOrder,
            groupBy = presentation.deviceFoldersCatalogue.groupBy,
            gridColumns = presentation.deviceFoldersCatalogue.gridColumns,
            gridStyle = presentation.deviceFoldersCatalogue.gridStyle,
            listViewSelected = presentation.deviceFoldersCatalogue.listView,
            onOpenViewOptions = { viewModel.navigation.setHomeViewOptionsVisible(true) }
        )

        Destination.ALBUM_CATALOG -> AlbumCatalogScreen(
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
            folderSortOrder = presentation.albumCatalogueSortOrder,
            groupBy = presentation.albumCatalogueGroupBy,
            gridColumns = presentation.home.gridColumns,
            gridStyle = presentation.home.gridStyle,
            listViewSelected = navState.albumCatalogListView,
            onOpenViewOptions = { viewModel.navigation.setHomeViewOptionsVisible(true) }
        )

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
            prefsState = prefsState,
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
