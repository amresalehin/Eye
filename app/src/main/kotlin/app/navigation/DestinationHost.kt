package com.amresalehin.emre.navigation

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.layout.fillMaxSize
import android.app.Activity
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.Modifier
import androidx.activity.BackEventCompat
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.amresalehin.emre.AskEmreOpenRequest
import com.amresalehin.emre.core.catalog.CustomAlbum
import com.amresalehin.emre.core.catalog.MediaItem
import com.amresalehin.emre.files.explorer.FileExplorerEngine
import com.amresalehin.emre.files.explorer.FileExplorerToolsEngine
import com.amresalehin.emre.video.VideoEditorRequest
import com.amresalehin.emre.video.VideoEditorScreen
import com.amresalehin.emre.imagestudio.ImageStudioRequest
import com.amresalehin.emre.core.catalog.EmreMediaFilter
import com.amresalehin.emre.core.catalog.MediaLibraryState
import com.amresalehin.emre.core.preferences.PresentationOptions
import com.amresalehin.emre.core.ui.MediaActionsController
import com.amresalehin.emre.core.ui.predictiveBackForegroundLayer
import com.amresalehin.emre.files.explorer.FileViewerScreen
import com.amresalehin.emre.files.explorer.FilesScreen
import com.amresalehin.emre.gallery.albums.AlbumCatalogScreen
import com.amresalehin.emre.gallery.albums.AlbumsScreen
import com.amresalehin.emre.gallery.albums.AiAlbumCreatorScreen
import com.amresalehin.emre.gallery.albums.DeviceFoldersScreen
import com.amresalehin.emre.gallery.albums.formatItemCount
import com.amresalehin.emre.core.preferences.PreferencesRepository
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import com.amresalehin.emre.gallery.albums.normalizeDeviceFolderPath
import com.amresalehin.emre.gallery.collections.ArchiveScreen
import com.amresalehin.emre.gallery.collections.BinScreen
import com.amresalehin.emre.gallery.collections.FavouritesScreen
import com.amresalehin.emre.gallery.locked.LockedFolderScreen
import com.amresalehin.emre.gallery.home.EmreViewModel
import com.amresalehin.emre.gallery.home.HomeScreen
import com.amresalehin.emre.gallery.home.VisibleMediaUiState
import com.amresalehin.emre.gallery.map.PhotoMapScreen
import com.amresalehin.emre.ai.connections.ConnectionsScreen
import com.amresalehin.emre.ai.gallery3d.Gallery3DScreen
import com.amresalehin.emre.people.ui.PeopleScreen
import com.amresalehin.emre.notes.TagTreeScreen
import com.amresalehin.emre.batchorganizer.BatchOrganizerScreen
import com.amresalehin.emre.datefixer.DateFixerScreen
import com.amresalehin.emre.imagestudio.ImageStudioScreen

/**
 * Routes and hosts all non-viewer app destinations, keeping persistent off-screen subtrees
 * (Home, Albums, People) mounted in isolated recomposition scopes so each subtree collects
 * only the preference slices it actually reads.
 */
@Composable
fun EmreDestinationHost(
    navState: EmreNavigationState,
    mediaState: MediaLibraryState,
    visibleMediaState: VisibleMediaUiState,
    scrollStates: EmreScrollStateHolder,
    filesScrollToTopNonce: Int = 0,
    activeCustomAlbum: CustomAlbum?,
    activeCollectionMediaType: String?,
    activeAlbumTitle: String?,
    topContentPadding: Dp,
    bottomContentPadding: Dp,
    settingsTopPadding: Dp,
    viewModel: EmreViewModel,
    actions: MediaActionsController,
    modalState: EmreModalState,
    onOpenInViewer: (MediaItem, List<MediaItem>) -> Unit,
    onBack: () -> Unit,
    isPredictiveBackActive: Boolean = false,
    predictiveBackProgress: () -> Float = { 0f },
    predictiveBackEdge: () -> Int = { BackEventCompat.EDGE_LEFT },
    predictivePeekDestination: Destination? = null,
    externalAskEmreRequest: AskEmreOpenRequest? = null,
    onExternalAskEmreRequestConsumed: ((Long) -> Unit)? = null
) {
    val baseDestination = navState.baseDestination
    val media = mediaState.media
    val hostContext = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    // Re-lock the vault whenever the app moves to the background (Home / app switch / screen off).
    DisposableEffect(lifecycleOwner, navState.isLockedFolderUnlocked, navState.destination, baseDestination) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && navState.isLockedFolderUnlocked) {
                viewModel.navigation.setLockedFolderUnlocked(false)
                if (navState.destination == Destination.VIEWER && baseDestination == Destination.LOCKED_FOLDER) {
                    onBack()
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Prevent screenshots and Recents thumbnails while viewing Locked Folder or unlocked vault media.
    val isVaultSurfaceActive =
        baseDestination == Destination.LOCKED_FOLDER ||
            navState.destination == Destination.LOCKED_FOLDER ||
            navState.isLockedFolderUnlocked
    DisposableEffect(hostContext, isVaultSurfaceActive) {
        val window = (hostContext as? Activity)?.window
        if (isVaultSurfaceActive) {
            window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        onDispose {
            if (isVaultSurfaceActive) {
                window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        }
    }

    val isHomeCollectionOverlay = baseDestination == Destination.HOME && navState.albumFilter != null
    val albumsActive = baseDestination == Destination.ALBUMS
    val filesActive = baseDestination == Destination.FILES
    val peopleActive = baseDestination == Destination.PEOPLE
    val homeActive = baseDestination == Destination.HOME && !isHomeCollectionOverlay

    // Retain AlbumsScreen off-screen once visited to preserve scroll and remembered UI state.
    if (navState.hasOpenedAlbumsScreen || albumsActive) {
        PersistentAlbumsHost(
            albumsVisible = albumsActive,
            isPeekUnderlay = !albumsActive && predictivePeekDestination == Destination.ALBUMS,
            isPredictiveForeground = albumsActive && isPredictiveBackActive,
            predictiveBackProgress = predictiveBackProgress,
            predictiveBackEdge = predictiveBackEdge,
            media = media,
            lockedVaultCount = mediaState.lockedVaultItems.size,
            isRefreshing = mediaState.isRefreshing,
            scrollStates = scrollStates,
            topContentPadding = topContentPadding,
            bottomContentPadding = bottomContentPadding,
            viewModel = viewModel,
            modalState = modalState,
            onOpenInViewer = onOpenInViewer
        )
    }

    // Retain FilesScreen off-screen once visited to preserve directory path, clipboard, and scroll state.
    if (navState.hasOpenedFilesScreen || filesActive) {
        val filesBackEnabled = navState.destination == Destination.FILES &&
            !navState.showSidePanel &&
            !navState.isAlbumBrowserVisible
        PersistentFilesHost(
            filesVisible = filesActive,
            isPeekUnderlay = !filesActive && predictivePeekDestination == Destination.FILES,
            isPredictiveForeground = filesActive && isPredictiveBackActive,
            predictiveBackProgress = predictiveBackProgress,
            predictiveBackEdge = predictiveBackEdge,
            filesBackEnabled = filesBackEnabled,
            externalRefreshNonce = navState.filesRefreshNonce,
            scrollToTopNonce = filesScrollToTopNonce,
            revealFilePath = navState.pendingRevealFilePath,
            revealFileNonce = navState.pendingRevealFileNonce,
            onConsumeRevealFile = { viewModel.navigation.consumePendingRevealFile() },
            bottomContentPadding = bottomContentPadding,
            viewModel = viewModel,
            actions = actions,
            onOpenInViewer = onOpenInViewer,
            onBack = onBack
        )
    }

    // Retain face-index and People UI state after the first visit.
    if (navState.hasOpenedPeopleScreen || peopleActive) {
        PersistentPeopleHost(
            peopleVisible = peopleActive,
            isPeekUnderlay = !peopleActive && predictivePeekDestination == Destination.PEOPLE,
            isPredictiveForeground = peopleActive && isPredictiveBackActive,
            predictiveBackProgress = predictiveBackProgress,
            predictiveBackEdge = predictiveBackEdge,
            peopleMedia = visibleMediaState.peopleMedia.ifEmpty { visibleMediaState.homeVisibleMedia },
            isMediaCatalogReady = visibleMediaState.peopleMediaReady,
            activePersonId = navState.activePersonId,
            isRefreshing = mediaState.isRefreshing,
            viewModel = viewModel,
            onOpenInViewer = onOpenInViewer,
            onBack = onBack
        )
    }

    // Keep the main Home grid permanently mounted and untouched by folder/album filters so
    // navigating away and back preserves its exact LazyListState index and pixel offset.
    PersistentHomeHost(
        homeVisible = homeActive,
        isPeekUnderlay = !homeActive && predictivePeekDestination == Destination.HOME,
        isPredictiveForeground = homeActive && isPredictiveBackActive,
        predictiveBackProgress = predictiveBackProgress,
        predictiveBackEdge = predictiveBackEdge,
        navState = navState,
        mediaState = mediaState,
        visibleMediaState = visibleMediaState,
        scrollStates = scrollStates,
        topContentPadding = topContentPadding,
        bottomContentPadding = bottomContentPadding,
        viewModel = viewModel,
        actions = actions,
        modalState = modalState,
        onOpenInViewer = onOpenInViewer
    )

    if (isHomeCollectionOverlay) {
        CollectionMediaHost(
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
            onBack = onBack,
            isPredictiveForeground = isPredictiveBackActive,
            predictiveBackProgress = predictiveBackProgress,
            predictiveBackEdge = predictiveBackEdge
        )
    }

    if (baseDestination !in setOf(Destination.HOME, Destination.ALBUMS, Destination.FILES, Destination.VIEWER, Destination.PEOPLE)) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .zIndex(if (isPredictiveBackActive) 3f else 2f)
                .predictiveBackForegroundLayer(
                    active = isPredictiveBackActive,
                    progressProvider = predictiveBackProgress,
                    edgeProvider = predictiveBackEdge
                )
                .background(MaterialTheme.colorScheme.background)
        ) {
    when (baseDestination) {
        Destination.HOME,
        Destination.ALBUMS,
        Destination.FILES,
        Destination.VIEWER,
        Destination.PEOPLE -> Unit

        Destination.FILE_VIEWER -> {
            val request = navState.fileViewerRequest
            if (request != null) {
                FileViewerScreen(
                    request = request,
                    onBack = onBack,
                    onShowMessage = { actions.showMessage(it) },
                    onFilesChanged = { affectedPaths ->
                        if (affectedPaths.isNotEmpty()) {
                            FileExplorerEngine.notifyMediaScanner(hostContext, affectedPaths)
                            FileExplorerEngine.invalidatePersistentPaths(hostContext, affectedPaths)
                            viewModel.refreshMedia()
                        }
                        FileExplorerToolsEngine.invalidateToolScanCache()
                        viewModel.navigation.notifyFilesChanged()
                    }
                )
            } else {
                LaunchedEffect(Unit) { onBack() }
            }
        }

        Destination.FAVOURITES -> {
            val collections by viewModel.prefsSlices.collections.collectAsStateWithLifecycle()
            val favouritesPresentation by viewModel.prefsSlices.favourites.collectAsStateWithLifecycle()
            val favouriteItems by produceState(initialValue = emptyList(), media, collections.favourites, collections.hidden, collections.inBin, collections.archive) {
                value = if (media.size <= 150) {
                    EmreMediaFilter.filterFavourites(media, collections.favourites, collections.hidden, collections.inBin, collections.archive)
                } else {
                    withContext(Dispatchers.Default) {
                        EmreMediaFilter.filterFavourites(media, collections.favourites, collections.hidden, collections.inBin, collections.archive)
                    }
                }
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
            val binItems by produceState(initialValue = emptyList(), media, collections.inBin) {
                value = if (media.size <= 150) {
                    EmreMediaFilter.filterBin(media, collections.inBin)
                } else {
                    withContext(Dispatchers.Default) {
                        EmreMediaFilter.filterBin(media, collections.inBin)
                    }
                }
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
            val homeAndCollections by viewModel.prefsSlices.homeAndCollections.collectAsStateWithLifecycle()
            val generalPrefs by viewModel.prefsSlices.general.collectAsStateWithLifecycle()
            val baseVisible = visibleMediaState.homeVisibleMedia
            val videoItems by produceState(initialValue = emptyList(), baseVisible) {
                value = if (baseVisible.size <= 150) {
                    baseVisible.filter { it.isVideo }
                } else {
                    withContext(Dispatchers.Default) { baseVisible.filter { it.isVideo } }
                }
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
                selectedUris = navState.homeSelectedUris,
                onSelectionChange = { viewModel.navigation.setHomeSelectedUris(it) },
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
            val recentItems by produceState(initialValue = emptyList(), media, collections.hidden, collections.inBin, collections.archive) {
                value = if (media.size <= 150) {
                    EmreMediaFilter.filterRecentlyAdded(media, collections.hidden, collections.inBin, collections.archive)
                } else {
                    withContext(Dispatchers.Default) {
                        EmreMediaFilter.filterRecentlyAdded(media, collections.hidden, collections.inBin, collections.archive)
                    }
                }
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
                selectedUris = navState.homeSelectedUris,
                onSelectionChange = { viewModel.navigation.setHomeSelectedUris(it) },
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
            val needsLegacyPinMigration by viewModel.needsLegacyPinMigration.collectAsStateWithLifecycle(initialValue = false)
            val lockoutUntilMillis by viewModel.lockedFolderLockoutUntilMillis.collectAsStateWithLifecycle(initialValue = 0L)
            val legacyLocked by produceState(initialValue = emptyList(), media, collections.hidden, collections.inBin) {
                value = if (media.size <= 150) {
                    EmreMediaFilter.filterLegacyLocked(media, collections.hidden, collections.inBin)
                } else {
                    withContext(Dispatchers.Default) {
                        EmreMediaFilter.filterLegacyLocked(media, collections.hidden, collections.inBin)
                    }
                }
            }
            val allLockedItems = remember(mediaState.lockedVaultItems, legacyLocked) {
                (mediaState.lockedVaultItems + legacyLocked).distinctBy { it.id }
            }
            val availableGalleryMedia = visibleMediaState.homeVisibleMedia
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
                needsLegacyPinMigration = needsLegacyPinMigration,
                lockoutUntilMillis = lockoutUntilMillis,
                onGetLockoutRemainingMillis = { viewModel.getPinLockoutRemainingMillis() },
                onResetPinLockout = { viewModel.resetPinLockout() },
                sortOrder = lockedPresentation.sortOrder,
                groupBy = lockedPresentation.groupBy,
                gridColumns = lockedPresentation.gridColumns,
                gridStyle = lockedPresentation.gridStyle,
                listViewSelected = lockedPresentation.listView,
                onOpenViewOptions = { viewModel.navigation.setHomeViewOptionsVisible(true) },
                isRefreshing = mediaState.isRefreshing,
                onRefresh = { viewModel.refreshMedia(userInitiated = true) }
            )
        }

        Destination.ARCHIVE -> {
            val collections by viewModel.prefsSlices.collections.collectAsStateWithLifecycle()
            val archivePresentation by viewModel.prefsSlices.archive.collectAsStateWithLifecycle()
            val archiveItems by produceState(initialValue = emptyList(), media, collections.archive, collections.inBin, collections.hidden) {
                value = if (media.size <= 150) {
                    EmreMediaFilter.filterArchive(media, collections.archive, collections.inBin, collections.hidden)
                } else {
                    withContext(Dispatchers.Default) {
                        EmreMediaFilter.filterArchive(media, collections.archive, collections.inBin, collections.hidden)
                    }
                }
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
            val mapMedia = visibleMediaState.homeVisibleMedia
            PhotoMapScreen(
                media = mapMedia,
                focusItem = navState.mapFocusItem,
                onBack = onBack,
                onOpen = { photo -> onOpenInViewer(photo, mapMedia) }
            )
        }

        Destination.GALLERY_3D -> {
            val constellationMedia = visibleMediaState.homeVisibleMedia
            Gallery3DScreen(
                media = constellationMedia,
                onBack = onBack,
                onOpenMedia = { item, list -> onOpenInViewer(item, list) }
            )
        }

        Destination.CONNECTIONS -> {
            val visualMedia = visibleMediaState.homeVisibleMedia
            ConnectionsScreen(
                media = visualMedia,
                onBack = onBack,
                onOpenMedia = { item, list -> onOpenInViewer(item, list) }
            )
        }

        Destination.IMAGE_STUDIO -> {
            val toolboxRequest = navState.imageStudioRequest ?: ImageStudioRequest()
            ImageStudioScreen(
                request = toolboxRequest,
                allGalleryMedia = visibleMediaState.homeVisibleMedia,
                onBack = onBack,
                onShowMessage = { actions.showMessage(it) },
                onSaved = { result, returnToViewer ->
                    if (result.savedPaths.isNotEmpty()) {
                        FileExplorerEngine.notifyMediaScanner(hostContext, result.savedPaths)
                    }
                    viewModel.refreshMedia(userInitiated = true)
                    viewModel.navigation.notifyFilesChanged()
                    if (returnToViewer && !result.primarySavedUri.isNullOrBlank()) {
                        val savedUri = result.primarySavedUri
                        val existingMatch = media.firstOrNull { it.uri == savedUri }
                        val savedItem = existingMatch ?: MediaItem(
                            id = System.currentTimeMillis(),
                            uri = savedUri,
                            name = result.savedPaths.firstOrNull()?.substringAfterLast('/') ?: "Edited Image",
                            mimeType = result.savedMimeType,
                            dateAddedSeconds = System.currentTimeMillis() / 1000L,
                            dateTakenMillis = System.currentTimeMillis(),
                            sizeBytes = result.totalOutputBytes,
                            width = result.savedWidth,
                            height = result.savedHeight,
                            relativePath = "Pictures/Emre/ImageStudio",
                            isVideo = false
                        )
                        onBack()
                        onOpenInViewer(savedItem, listOf(savedItem) + visibleMediaState.homeVisibleMedia)
                    }
                }
            )
        }

        Destination.BATCH_ORGANIZER -> {
            val batchRequest = navState.batchOrganizerRequest
                ?: com.amresalehin.emre.batchorganizer.BatchOrganizerRequest()
            BatchOrganizerScreen(
                request = batchRequest,
                onBack = onBack,
                onShowMessage = { actions.showMessage(it) },
                onFilesChanged = {
                    viewModel.refreshMedia(userInitiated = true)
                    viewModel.navigation.notifyFilesChanged()
                }
            )
        }

        Destination.DATE_FIXER -> {
            val dateFixerRequest = navState.dateFixerRequest
                ?: com.amresalehin.emre.datefixer.DateFixerRequest()
            DateFixerScreen(
                request = dateFixerRequest,
                onBack = onBack,
                onShowMessage = { actions.showMessage(it) },
                onFilesChanged = {
                    viewModel.refreshMedia(userInitiated = true)
                    viewModel.navigation.notifyFilesChanged()
                }
            )
        }

        Destination.VIDEO_EDITOR -> {
            val videoRequest = navState.videoEditorRequest ?: VideoEditorRequest()
            VideoEditorScreen(
                request = videoRequest,
                allGalleryMedia = visibleMediaState.homeVisibleMedia,
                onBack = {
                    viewModel.refreshMedia(userInitiated = false)
                    viewModel.navigation.notifyFilesChanged()
                    onBack()
                },
                onShowMessage = { actions.showMessage(it) },
                onSaved = { saved, returnToViewer ->
                    viewModel.refreshMedia(userInitiated = true)
                    viewModel.navigation.notifyFilesChanged()
                    val savedUri = saved.uri.toString()
                    if (returnToViewer && savedUri.isNotBlank()) {
                        val existingMatch = media.firstOrNull { it.uri == savedUri }
                        val savedItem = existingMatch ?: MediaItem(
                            id = System.currentTimeMillis(),
                            uri = savedUri,
                            name = saved.displayName.ifBlank { "Edited Video" },
                            mimeType = "video/mp4",
                            dateAddedSeconds = System.currentTimeMillis() / 1000L,
                            dateTakenMillis = System.currentTimeMillis(),
                            sizeBytes = saved.sizeBytes,
                            width = 0,
                            height = 0,
                            relativePath = "Movies/Emre/VideoEditor",
                            isVideo = true
                        )
                        onBack()
                        onOpenInViewer(savedItem, listOf(savedItem) + visibleMediaState.homeVisibleMedia)
                    }
                }
            )
        }

        Destination.DEVICE_FOLDERS, Destination.HIDDEN_FOLDERS -> {
            val generalPrefs by viewModel.prefsSlices.general.collectAsStateWithLifecycle()
            val collections by viewModel.prefsSlices.collections.collectAsStateWithLifecycle()
            val foldersPresentation by viewModel.prefsSlices.deviceFoldersCatalogue.collectAsStateWithLifecycle()
            val deviceFolderMedia = remember(media, collections.hidden, collections.inBin, collections.archive) {
                EmreMediaFilter.filterStandardVisible(
                    media = media,
                    hidden = collections.hidden,
                    inBin = collections.inBin,
                    archive = collections.archive,
                    hiddenFolders = emptySet()
                )
            }
            val folderPaths = remember(media) {
                media.asSequence()
                    .map { normalizeDeviceFolderPath(it.relativePath) }
                    .distinct()
                    .sortedBy { it.lowercase(java.util.Locale.ROOT) }
                    .toList()
            }
            DeviceFoldersScreen(
                media = deviceFolderMedia,
                isRefreshing = mediaState.isRefreshing,
                onRefresh = { viewModel.refreshMedia(userInitiated = true) },
                onBack = onBack,
                onOpenFolder = { folderPath -> viewModel.openDeviceFolder(folderPath, navState.destination) },
                folderSortOrder = foldersPresentation.sortOrder,
                groupBy = foldersPresentation.groupBy,
                gridColumns = foldersPresentation.gridColumns,
                gridStyle = foldersPresentation.gridStyle,
                listViewSelected = foldersPresentation.listView,
                onOpenViewOptions = { viewModel.navigation.setHomeViewOptionsVisible(true) },
                folderPaths = folderPaths,
                hiddenFolders = generalPrefs.hiddenFolders,
                visibleHiddenFolders = generalPrefs.visibleHiddenFolders,
                onFolderVisibilityChange = { path, visible ->
                    viewModel.setGalleryFolderVisible(path, visible)
                },
                onHiddenFolderVisibilityChange = { path, visible ->
                    viewModel.setHiddenGalleryFolderVisible(path, visible)
                },
                showHiddenFoldersOnly = navState.destination == Destination.HIDDEN_FOLDERS,
                onSelectFolderDestination = { viewModel.navigation.navigateTo(it, rememberPrevious = false) }
            )
        }

        Destination.ALBUM_CATALOG -> {
            val collections by viewModel.prefsSlices.collections.collectAsStateWithLifecycle()
            val albumCatalogue by viewModel.prefsSlices.albumCatalogue.collectAsStateWithLifecycle()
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
                onAiCreateAlbum = { parentPath -> viewModel.navigation.openAiAlbumCreator(parentPath) },
                onOpenAlbum = { album -> viewModel.openCollection(album.id, Destination.ALBUM_CATALOG) },
                onRenameAlbum = { id, newName -> viewModel.renameCustomAlbum(id, newName) },
                onDeleteAlbum = { id -> viewModel.deleteCustomAlbum(id) },
                onAddPhotosToAlbum = { album -> modalState.showAddPhotosPickerForAlbum = album },
                folderSortOrder = albumCatalogue.sortOrder,
                groupBy = albumCatalogue.groupBy,
                gridColumns = albumCatalogue.gridColumns,
                gridStyle = albumCatalogue.gridStyle,
                listViewSelected = albumCatalogue.listView,
                onOpenViewOptions = { viewModel.navigation.setHomeViewOptionsVisible(true) }
            )
        }

        Destination.AI_ALBUM_CREATOR -> {
            val collections by viewModel.prefsSlices.collections.collectAsStateWithLifecycle()
            val prefs = remember(hostContext) { PreferencesRepository.getInstance(hostContext.applicationContext) }
            val aiAlbumScope = rememberCoroutineScope()
            val request = navState.aiAlbumCreatorRequest
            val eligibleMedia = remember(media, collections.hidden, collections.inBin, collections.archive) {
                media.filter {
                    it.uri !in collections.hidden &&
                        !it.isTrashed &&
                        it.uri !in collections.inBin &&
                        it.uri !in collections.archive
                }
            }
            val liveSyncTarget = request?.targetAlbum?.let { target ->
                collections.customAlbums.firstOrNull { it.id == target.id } ?: target
            }
            AiAlbumCreatorScreen(
                presetParent = request?.presetParent.orEmpty(),
                targetAlbum = liveSyncTarget,
                allMedia = eligibleMedia,
                existingAlbums = collections.customAlbums,
                customTagsMap = collections.customTagsMap,
                customPeopleMap = collections.customPeopleMap,
                favourites = collections.favourites,
                onBack = onBack,
                onOpenMedia = { item, list -> onOpenInViewer(item, list) },
                onCreateAlbum = { name, parentPath, selectedUris, aiDescription, autoSync, rejectedUris, strictnessKey ->
                    onBack()
                    aiAlbumScope.launch {
                        val newAlbum = prefs.createCustomAlbum(
                            name = name,
                            parentPath = parentPath,
                            aiDescription = aiDescription,
                            autoSync = autoSync,
                            excludedUris = rejectedUris,
                            matchStrictness = strictnessKey
                        )
                        if (newAlbum.id.isNotBlank() && selectedUris.isNotEmpty()) {
                            prefs.addMediaBatchToCustomAlbum(newAlbum.id, selectedUris)
                            actions.showMessage("Created ${newAlbum.name} with ${formatItemCount(selectedUris.size)}")
                        }
                    }
                },
                onUpdateSmartAlbum = { albumId, aiDescription, autoSync, newUrisToAdd, rejectedUris, strictnessKey ->
                    onBack()
                    aiAlbumScope.launch {
                        prefs.updateCustomAlbumSmartRule(
                            albumId = albumId,
                            aiDescription = aiDescription,
                            autoSync = autoSync,
                            excludedUris = rejectedUris,
                            matchStrictness = strictnessKey
                        )
                        if (newUrisToAdd.isNotEmpty()) {
                            prefs.addMediaBatchToCustomAlbum(albumId, newUrisToAdd)
                            actions.showMessage(
                                "Added ${formatItemCount(newUrisToAdd.size)} to ${liveSyncTarget?.name.orEmpty().ifBlank { "album" }}"
                            )
                        } else {
                            actions.showMessage("Updated smart album rule")
                        }
                    }
                }
            )
        }

        Destination.TAG_TREE -> {
            val collections by viewModel.prefsSlices.collections.collectAsStateWithLifecycle()
            val tagTreeOptions by viewModel.prefsSlices.tagTree.collectAsStateWithLifecycle()
            TagTreeScreen(
                media = visibleMediaState.homeVisibleMedia,
                customTagsMap = collections.customTagsMap,
                isRefreshing = mediaState.isRefreshing,
                onRefresh = { viewModel.refreshMedia(userInitiated = true) },
                onOpenTag = { tagPath, uris -> viewModel.openTagCollection(tagPath, uris, Destination.TAG_TREE) },
                onBack = onBack,
                onAddPhotosToTag = { tagPath, uris -> viewModel.addTagForMediaBatch(uris, tagPath) },
                onRenameTag = { oldPath, newPath -> viewModel.renameTagPath(oldPath, newPath) },
                onDeleteTag = { path, includeDescendants -> viewModel.deleteTagPath(path, includeDescendants) },
                tagSortOrder = tagTreeOptions.sortOrder,
                groupBy = tagTreeOptions.groupBy,
                gridColumns = tagTreeOptions.gridColumns,
                gridStyle = tagTreeOptions.gridStyle,
                listViewSelected = tagTreeOptions.listView,
                onOpenViewOptions = { viewModel.navigation.setHomeViewOptionsVisible(true) }
            )
        }

        Destination.SETTINGS,
        Destination.LIBRARY_OVERVIEW,
        Destination.INDEXING_STATUS,
        Destination.OCR_SETTINGS,
        Destination.AI_SETTINGS,
        Destination.BACKUP_RESTORE,
        Destination.STORAGE_DATA,
        Destination.METADATA_SETTINGS,
        Destination.SEARCH_SETTINGS,
        Destination.SPEECH_TO_TEXT,
        Destination.ABOUT,
        Destination.MEDIA_INBOX,
        Destination.BOOKMARKS,
        Destination.ASK_EMRE,
        Destination.EMRE_RESEARCH,
        Destination.SEARCH -> EmreUtilityDestinationHost(
            baseDestination = baseDestination,
            navState = navState,
            mediaState = mediaState,
            visibleMediaState = visibleMediaState,
            bottomContentPadding = bottomContentPadding,
            settingsTopPadding = settingsTopPadding,
            viewModel = viewModel,
            actions = actions,
            modalState = modalState,
            onOpenInViewer = onOpenInViewer,
            onBack = onBack,
            externalAskEmreRequest = externalAskEmreRequest,
            onExternalAskEmreRequestConsumed = onExternalAskEmreRequestConsumed
        )
    }
        }
    }
}

@Composable
private fun PersistentAlbumsHost(
    albumsVisible: Boolean,
    isPeekUnderlay: Boolean = false,
    isPredictiveForeground: Boolean = false,
    predictiveBackProgress: () -> Float = { 0f },
    predictiveBackEdge: () -> Int = { BackEventCompat.EDGE_LEFT },
    media: List<MediaItem>,
    lockedVaultCount: Int,
    isRefreshing: Boolean,
    scrollStates: EmreScrollStateHolder,
    topContentPadding: Dp,
    bottomContentPadding: Dp,
    viewModel: EmreViewModel,
    modalState: EmreModalState,
    onOpenInViewer: (MediaItem, List<MediaItem>) -> Unit
) {
    val collections by viewModel.prefsSlices.collections.collectAsStateWithLifecycle()
    val generalPrefs by viewModel.prefsSlices.general.collectAsStateWithLifecycle()
    val showLayer = albumsVisible || isPeekUnderlay
    Box(
        modifier = Modifier
            .fillMaxSize()
            .zIndex(when {
                isPredictiveForeground -> 3f
                albumsVisible -> 1f
                isPeekUnderlay -> 0.5f
                else -> -1f
            })
            .graphicsLayer {
                alpha = if (showLayer) 1f else 0f
                translationX = if (showLayer) 0f else size.width * 2f
            }
            .predictiveBackForegroundLayer(
                active = isPredictiveForeground,
                progressProvider = predictiveBackProgress,
                edgeProvider = predictiveBackEdge
            )
            .background(MaterialTheme.colorScheme.background)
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
            onOpen = { onOpenInViewer(it, listOf(it)) },
            onOpenPerson = { personId -> viewModel.navigation.openPerson(personId) },
            onOpenBrowser = { viewModel.navigation.openBrowser() },
            onOpenAlbum = { album -> viewModel.openCollection(album.id, Destination.ALBUMS) },
            lockedVaultCount = lockedVaultCount,
            isVisible = albumsVisible,
            hiddenFolders = generalPrefs.hiddenFolders,
            listState = scrollStates.albumsListState,
            onCreateAlbumClick = { parentPreset -> modalState.openCreateAlbum(parentPreset) },
            onAiCreateAlbumClick = { parentPreset -> viewModel.navigation.openAiAlbumCreator(parentPreset) },
            onDeleteAlbum = { id -> viewModel.deleteCustomAlbum(id) },
            onRenameAlbum = { id, newName -> viewModel.renameCustomAlbum(id, newName) }
        )
    }
}

@Composable
private fun PersistentFilesHost(
    filesVisible: Boolean,
    isPeekUnderlay: Boolean = false,
    isPredictiveForeground: Boolean = false,
    predictiveBackProgress: () -> Float = { 0f },
    predictiveBackEdge: () -> Int = { BackEventCompat.EDGE_LEFT },
    filesBackEnabled: Boolean,
    externalRefreshNonce: Int,
    scrollToTopNonce: Int,
    revealFilePath: String?,
    revealFileNonce: Int,
    onConsumeRevealFile: () -> Unit,
    bottomContentPadding: Dp,
    viewModel: EmreViewModel,
    actions: MediaActionsController,
    onOpenInViewer: (MediaItem, List<MediaItem>) -> Unit,
    onBack: () -> Unit
) {
    val showLayer = filesVisible || isPeekUnderlay
    Box(
        modifier = Modifier
            .fillMaxSize()
            .zIndex(when {
                isPredictiveForeground -> 3f
                filesVisible -> 1f
                isPeekUnderlay -> 0.5f
                else -> -1f
            })
            .graphicsLayer {
                alpha = if (showLayer) 1f else 0f
                translationX = if (showLayer) 0f else size.width * 2f
            }
            .predictiveBackForegroundLayer(
                active = isPredictiveForeground,
                progressProvider = predictiveBackProgress,
                edgeProvider = predictiveBackEdge
            )
            .background(MaterialTheme.colorScheme.background)
    ) {
        FilesScreen(
            isVisible = filesVisible,
            isBackActive = filesBackEnabled,
            externalRefreshNonce = externalRefreshNonce,
            scrollToTopNonce = scrollToTopNonce,
            revealFilePath = revealFilePath,
            revealFileNonce = revealFileNonce,
            onConsumeRevealFile = onConsumeRevealFile,
            bottomContentPadding = bottomContentPadding,
            onOpenMenu = { viewModel.navigation.setSidePanelVisible(true) },
            onGlobalNavigationVisibilityChanged = { viewModel.navigation.setFilesGlobalNavigation(it) },
            onOpenMediaInViewer = onOpenInViewer,
            onOpenFileInViewer = { entry, mode -> viewModel.navigation.openFileInViewer(entry, mode) },
            onNotifyMediaStoreChanged = { viewModel.refreshMedia() },
            onOpenBatchOrganizer = { viewModel.navigation.openBatchOrganizer(it) },
            onOpenDateFixer = { viewModel.navigation.openDateFixer(it) },
            onShowMessage = { actions.showMessage(it) },
            onBack = onBack
        )
    }
}

@Composable
private fun PersistentPeopleHost(
    peopleVisible: Boolean,
    isPeekUnderlay: Boolean = false,
    isPredictiveForeground: Boolean = false,
    predictiveBackProgress: () -> Float = { 0f },
    predictiveBackEdge: () -> Int = { BackEventCompat.EDGE_LEFT },
    peopleMedia: List<MediaItem>,
    isMediaCatalogReady: Boolean,
    activePersonId: String?,
    isRefreshing: Boolean,
    viewModel: EmreViewModel,
    onOpenInViewer: (MediaItem, List<MediaItem>) -> Unit,
    onBack: () -> Unit
) {
    val homeAndCollections by viewModel.prefsSlices.homeAndCollections.collectAsStateWithLifecycle()
    val showLayer = peopleVisible || isPeekUnderlay
    Box(
        modifier = Modifier
            .fillMaxSize()
            .zIndex(when {
                isPredictiveForeground -> 3f
                peopleVisible -> 1f
                isPeekUnderlay -> 0.5f
                else -> -1f
            })
            .graphicsLayer {
                alpha = if (showLayer) 1f else 0f
                translationX = if (showLayer) 0f else size.width * 2f
            }
            .predictiveBackForegroundLayer(
                active = isPredictiveForeground,
                progressProvider = predictiveBackProgress,
                edgeProvider = predictiveBackEdge
            )
            .background(MaterialTheme.colorScheme.background)
    ) {
        PeopleScreen(
            media = peopleMedia,
            initialPersonId = activePersonId,
            isVisible = peopleVisible,
            isMediaCatalogReady = isMediaCatalogReady,
            gridColumns = homeAndCollections.home.gridColumns,
            gridStyle = homeAndCollections.home.gridStyle,
            onBack = {
                viewModel.navigation.setActivePersonId(null)
                onBack()
            },
            onOpenMedia = { item -> onOpenInViewer(item, peopleMedia) },
            onOpenPersonMedia = { item, personOrderedMedia -> onOpenInViewer(item, personOrderedMedia) },
            onOpenIndexStatus = { viewModel.navigation.navigateTo(Destination.INDEXING_STATUS) },
            isRefreshing = isRefreshing,
            onRefresh = { viewModel.refreshMedia(userInitiated = true) }
        )
    }
}

@Composable
private fun PersistentHomeHost(
    homeVisible: Boolean,
    isPeekUnderlay: Boolean = false,
    isPredictiveForeground: Boolean = false,
    predictiveBackProgress: () -> Float = { 0f },
    predictiveBackEdge: () -> Int = { BackEventCompat.EDGE_LEFT },
    navState: EmreNavigationState,
    mediaState: MediaLibraryState,
    visibleMediaState: VisibleMediaUiState,
    scrollStates: EmreScrollStateHolder,
    topContentPadding: Dp,
    bottomContentPadding: Dp,
    viewModel: EmreViewModel,
    actions: MediaActionsController,
    modalState: EmreModalState,
    onOpenInViewer: (MediaItem, List<MediaItem>) -> Unit
) {
    val homeAndCollections by viewModel.prefsSlices.homeAndCollections.collectAsStateWithLifecycle()
    val media = mediaState.media
    val homePresentation = homeAndCollections.home
    val showLayer = homeVisible || isPeekUnderlay
    Box(
        modifier = Modifier
            .fillMaxSize()
            .zIndex(when {
                isPredictiveForeground -> 3f
                homeVisible -> 1f
                isPeekUnderlay -> 0.5f
                else -> -1f
            })
            .graphicsLayer {
                alpha = if (showLayer) 1f else 0f
                translationX = if (showLayer) 0f else size.width * 2f
            }
            .predictiveBackForegroundLayer(
                active = isPredictiveForeground,
                progressProvider = predictiveBackProgress,
                edgeProvider = predictiveBackEdge
            )
            .background(MaterialTheme.colorScheme.background)
    ) {
        HomeScreen(
            isVisible = homeVisible,
            listState = scrollStates.homeListState,
            gridState = scrollStates.homeGridState,
            media = visibleMediaState.homeVisibleMedia,
            loading = (mediaState.loading || !visibleMediaState.homeVisibleMediaReady) && visibleMediaState.homeVisibleMedia.isEmpty(),
            collectionLoading = false,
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
            albumTitle = null,
            sortOrder = homePresentation.sortOrder,
            folderSortOrder = homeAndCollections.folderSortOrder,
            groupBy = homePresentation.groupBy,
            gridColumns = homePresentation.gridColumns,
            gridStyle = homePresentation.gridStyle,
            collectionMediaType = null,
            collectionListView = homePresentation.listView,
            onCollectionListViewChange = { viewModel.setCollectionListView(null, it) },
            onCollectionSortOrderChange = { viewModel.setCollectionSortOrder(null, it) },
            onCollectionFolderSortOrderChange = { viewModel.setFolderSortOrder(it) },
            onCollectionGroupByChange = { viewModel.setCollectionGroupBy(null, it) },
            onCollectionGridColumnsChange = { viewModel.setCollectionGridColumns(null, it) },
            onCollectionGridStyleChange = { viewModel.setCollectionGridStyle(null, it) },
            topContentPadding = topContentPadding,
            bottomContentPadding = bottomContentPadding,
            onClearAlbumFilter = {},
            onAddPhotosToAlbum = null,
            onMoveToBin = { uris -> actions.moveToDeviceTrash(media.filter { it.uri in uris }) },
            onMoveToLocked = { uris ->
                actions.moveItemsToLocked(uris, viewModel.prefsSlices.general.value.lockedFolderPinHash) {
                    modalState.showLockedFolderSetupPrompt = true
                }
            },
            onShareItems = { uris -> actions.shareItems(media.filter { it.uri in uris }) },
            onAddToAlbum = { uris ->
                val selected = media.filter { it.uri in uris }
                if (selected.isNotEmpty()) modalState.openAddToAlbum(selected)
            },
            selectedUris = if (homeVisible) navState.homeSelectedUris else emptySet(),
            onSelectionChange = { viewModel.navigation.setHomeSelectedUris(it) },
            enableSlideSelection = homeVisible,
            onOpen = onOpenInViewer
        )
    }
}

@Composable
private fun CollectionMediaHost(
    navState: EmreNavigationState,
    mediaState: MediaLibraryState,
    visibleMediaState: VisibleMediaUiState,
    scrollStates: EmreScrollStateHolder,
    activeCustomAlbum: CustomAlbum?,
    activeCollectionMediaType: String?,
    activeAlbumTitle: String?,
    topContentPadding: Dp,
    bottomContentPadding: Dp,
    viewModel: EmreViewModel,
    actions: MediaActionsController,
    modalState: EmreModalState,
    onOpenInViewer: (MediaItem, List<MediaItem>) -> Unit,
    onBack: () -> Unit,
    isPredictiveForeground: Boolean = false,
    predictiveBackProgress: () -> Float = { 0f },
    predictiveBackEdge: () -> Int = { BackEventCompat.EDGE_LEFT }
) {
    val homeAndCollections by viewModel.prefsSlices.homeAndCollections.collectAsStateWithLifecycle()
    val media = mediaState.media
    Box(
        modifier = Modifier
            .fillMaxSize()
            .zIndex(if (isPredictiveForeground) 3f else 2f)
            .predictiveBackForegroundLayer(
                active = isPredictiveForeground,
                progressProvider = predictiveBackProgress,
                edgeProvider = predictiveBackEdge
            )
            .background(MaterialTheme.colorScheme.background)
    ) {
        key(
            activeCollectionMediaType ?: "collection-grid",
            navState.albumFilter,
            if (activeCollectionMediaType == "folder") navState.folderOpenGeneration else navState.collectionOpenGeneration
        ) {
            val activePresentation = when (activeCollectionMediaType) {
                "album", "tag" -> homeAndCollections.albumContent
                "folder" -> homeAndCollections.folderContent
                else -> homeAndCollections.home
            }
            HomeScreen(
                isVisible = true,
                listState = when (activeCollectionMediaType) {
                    "folder" -> scrollStates.folderListState
                    else -> scrollStates.albumCollectionListState
                },
                gridState = when (activeCollectionMediaType) {
                    "folder" -> scrollStates.folderGridState
                    else -> scrollStates.albumCollectionGridState
                },
                media = visibleMediaState.visibleMediaForCurrentFilter,
                loading = mediaState.loading || visibleMediaState.visibleMediaLoading,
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
                onAiSyncAlbum = if (activeCustomAlbum != null && activeCollectionMediaType == "album") {
                    { viewModel.navigation.openAiAlbumSync(activeCustomAlbum) }
                } else null,
                onMoveToBin = { uris -> actions.moveToDeviceTrash(media.filter { it.uri in uris }) },
                onMoveToLocked = { uris ->
                    actions.moveItemsToLocked(uris, viewModel.prefsSlices.general.value.lockedFolderPinHash) {
                        modalState.showLockedFolderSetupPrompt = true
                    }
                },
                onShareItems = { uris -> actions.shareItems(media.filter { it.uri in uris }) },
                onAddToAlbum = { uris ->
                    val selected = media.filter { it.uri in uris }
                    if (selected.isNotEmpty()) modalState.openAddToAlbum(selected)
                },
                selectedUris = navState.homeSelectedUris,
                onSelectionChange = { viewModel.navigation.setHomeSelectedUris(it) },
                enableSlideSelection = true,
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
    selectedUris: Set<String>,
    onSelectionChange: (Set<String>) -> Unit,
    viewModel: EmreViewModel,
    actions: MediaActionsController,
    modalState: EmreModalState,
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
        onAddToAlbum = { uris ->
            val selected = allMedia.filter { it.uri in uris }
            if (selected.isNotEmpty()) modalState.openAddToAlbum(selected)
        },
        selectedUris = selectedUris,
        onSelectionChange = onSelectionChange,
        enableSlideSelection = true,
        onOpen = onOpenInViewer
    )
}

private val ALBUM_SHORTCUT_FILTERS = setOf(
    "Map",
    "Folders",
    "Albums",
    "Tag Tree",
    "3D Gallery",
    "Connections",
    "Image Studio",
    "Video Editor",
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
    "Inbox",
    "Bookmarks"
)
