package com.amresalehin.emre.navigation

import android.content.Context
import android.os.Build
import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.amresalehin.emre.AppNotifications
import com.amresalehin.emre.BrowserTabOpenRequest
import com.amresalehin.emre.AskEmreOpenRequest
import com.amresalehin.emre.LaunchState
import com.amresalehin.emre.NotificationTargetOpenRequest
import com.amresalehin.emre.core.catalog.MediaItem
import com.amresalehin.emre.gallery.map.TimelineImportManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import com.amresalehin.emre.browser.downloader.DownloaderViewMode
import com.amresalehin.emre.core.catalog.EmreMediaFilter
import com.amresalehin.emre.core.catalog.MediaStoreObserverEffect
import com.amresalehin.emre.core.media.ThumbnailUtils
import com.amresalehin.emre.core.media.hasAllFilesAccess
import com.amresalehin.emre.core.media.hasMediaPermission
import com.amresalehin.emre.core.media.hasNotificationPermission
import com.amresalehin.emre.core.ui.rememberMediaActionsController
import com.amresalehin.emre.core.ui.resolvePredictivePeekDestination
import com.amresalehin.emre.core.ui.shouldEnableRootPredictiveBack
import com.amresalehin.emre.gallery.albums.formatItemCount
import com.amresalehin.emre.gallery.home.EmreViewModel
import com.amresalehin.emre.settings.WelcomeScreen
import com.amresalehin.emre.widgets.EmreWidgetUpdater
import com.amresalehin.emre.widgets.WidgetTarget
import com.amresalehin.emre.widgets.WidgetTargetOpenRequest

val LocalViewerCoordinatedProgress = compositionLocalOf<() -> Float> { { 0f } }

@Composable
fun EmreApp(
    externalBrowserOpenRequest: BrowserTabOpenRequest? = null,
    onExternalBrowserOpenRequestConsumed: ((Long) -> Unit)? = null,
    externalNotificationTargetRequest: NotificationTargetOpenRequest? = null,
    onExternalNotificationTargetConsumed: ((Long) -> Unit)? = null,
    externalAskEmreRequest: AskEmreOpenRequest? = null,
    onExternalAskEmreRequestConsumed: ((Long) -> Unit)? = null,
    externalWidgetTargetRequest: WidgetTargetOpenRequest? = null,
    onExternalWidgetTargetConsumed: ((Long) -> Unit)? = null,
    viewModel: EmreViewModel = viewModel()
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var permissionCheckVersion by remember { mutableIntStateOf(0) }
    var isLifecycleStarted by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> isLifecycleStarted = true
                Lifecycle.Event.ON_RESUME -> permissionCheckVersion++
                Lifecycle.Event.ON_STOP -> isLifecycleStarted = false
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            com.amresalehin.emre.ai.documents.KnowledgeFileWatcher.stop()
        }
    }
    val knowledgeLinkVersion by com.amresalehin.emre.notes.KnowledgeLinkEvents.version.collectAsStateWithLifecycle()

    val scope = rememberCoroutineScope()

    val mediaState by viewModel.mediaState.collectAsStateWithLifecycle()
    val generalPrefs by viewModel.prefsSlices.general.collectAsStateWithLifecycle()
    val customAlbums by viewModel.prefsSlices.customAlbums.collectAsStateWithLifecycle()
    val navState by viewModel.navigationState.collectAsStateWithLifecycle()
    val visibleMediaState by viewModel.visibleMediaState.collectAsStateWithLifecycle()

    val scrollStates = rememberEmreScrollStateHolder(navState)
    var filesScrollToTopNonce by remember { mutableIntStateOf(0) }
    val modalState = rememberEmreModalState()
    val snackbarHostState = remember { SnackbarHostState() }
    val viewerTransitionProgress = remember { Animatable(0f) }
    LaunchedEffect(navState.destination) {
        if (navState.destination != Destination.VIEWER && viewerTransitionProgress.value != 0f) {
            viewerTransitionProgress.snapTo(0f)
        }
    }
    val viewerSaveableStateHolder = rememberSaveableStateHolder()

    val hasCompletedWelcome = generalPrefs.hasCompletedWelcomeFlow || LaunchState.welcomeCompleted
    val hasMediaPerm = remember(context, permissionCheckVersion) { hasMediaPermission(context) }
    val hasNotifPerm = remember(context, permissionCheckVersion) { hasNotificationPermission(context) }
    val hasAllFilesPerm = remember(permissionCheckVersion) { hasAllFilesAccess() }
    val allRequiredPermissions = hasMediaPerm &&
        (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || hasNotifPerm) &&
        hasAllFilesPerm
    val isAppReady = hasCompletedWelcome && allRequiredPermissions

    LaunchedEffect(isAppReady, isLifecycleStarted) {
        if (isAppReady && isLifecycleStarted) {
            com.amresalehin.emre.ai.documents.KnowledgeFileWatcher.start(context)
            (context.applicationContext as? com.amresalehin.emre.EmreApplication)
                ?.startDeferredWarmups()
        } else {
            com.amresalehin.emre.ai.documents.KnowledgeFileWatcher.stop()
        }
    }

    LaunchedEffect(knowledgeLinkVersion) {
        if (knowledgeLinkVersion > 0L && isAppReady && isLifecycleStarted) {
            com.amresalehin.emre.ai.documents.KnowledgeFileWatcher.refreshRoots(context)
        }
    }

    LaunchedEffect(externalBrowserOpenRequest?.requestId, isAppReady) {
        if (!isAppReady) return@LaunchedEffect
        val request = externalBrowserOpenRequest ?: return@LaunchedEffect
        viewModel.navigation.openBrowser(request.url)
        onExternalBrowserOpenRequestConsumed?.invoke(request.requestId)
    }

    LaunchedEffect(externalNotificationTargetRequest?.requestId, isAppReady) {
        if (!isAppReady) return@LaunchedEffect
        val request = externalNotificationTargetRequest ?: return@LaunchedEffect
        when (request.target) {
            AppNotifications.TARGET_INDEXING_STATUS -> {
                viewModel.navigation.navigateTo(Destination.INDEXING_STATUS)
            }
            AppNotifications.TARGET_DOWNLOAD_ACTIVITY -> {
                viewModel.navigation.navigateTo(
                    dest = Destination.MEDIA_INBOX,
                    newInboxInitialViewMode = DownloaderViewMode.ACTIVITY_PAGE
                )
            }
            AppNotifications.TARGET_BACKUP_RESTORE -> {
                viewModel.navigation.navigateTo(Destination.BACKUP_RESTORE)
            }
            AppNotifications.TARGET_OCR_SETTINGS -> {
                viewModel.navigation.navigateTo(Destination.OCR_SETTINGS)
            }
            AppNotifications.TARGET_LOCKED_FOLDER -> {
                viewModel.navigation.navigateTo(Destination.LOCKED_FOLDER)
            }
        }
        onExternalNotificationTargetConsumed?.invoke(request.requestId)
    }

    var activeAskEmrePayload by remember { mutableStateOf<AskEmreOpenRequest?>(null) }
    LaunchedEffect(externalAskEmreRequest?.requestId, isAppReady) {
        if (!isAppReady) return@LaunchedEffect
        val request = externalAskEmreRequest ?: return@LaunchedEffect
        activeAskEmrePayload = request
        viewModel.navigation.navigateTo(Destination.ASK_EMRE)
        onExternalAskEmreRequestConsumed?.invoke(request.requestId)
    }

    var pendingWidgetMediaUri by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(externalWidgetTargetRequest?.requestId, isAppReady) {
        if (!isAppReady) return@LaunchedEffect
        val request = externalWidgetTargetRequest ?: return@LaunchedEffect
        when (request.target) {
            WidgetTarget.HOME -> viewModel.navigation.navigateTo(Destination.HOME)
            WidgetTarget.SEARCH -> viewModel.navigation.navigateTo(Destination.SEARCH)
            WidgetTarget.ASK_EMRE -> viewModel.navigation.navigateTo(Destination.ASK_EMRE)
            WidgetTarget.FILES -> viewModel.navigation.navigateTo(Destination.FILES)
            WidgetTarget.NOTES -> viewModel.navigation.navigateTo(Destination.TAG_TREE)
            WidgetTarget.PEOPLE -> viewModel.navigation.navigateTo(Destination.PEOPLE)
            WidgetTarget.FAVOURITES -> viewModel.navigation.navigateTo(Destination.FAVOURITES)
            WidgetTarget.VIDEOS -> viewModel.navigation.navigateTo(Destination.VIDEOS)
            WidgetTarget.MAP -> viewModel.navigation.navigateTo(Destination.MAP)
            WidgetTarget.BOOKMARKS -> viewModel.navigation.navigateTo(Destination.BOOKMARKS)
            WidgetTarget.INDEXING_STATUS -> viewModel.navigation.navigateTo(Destination.INDEXING_STATUS)
            WidgetTarget.MEDIA_VIEWER -> {
                val targetUri = request.mediaUri
                if (targetUri != null) {
                    val matched = mediaState.media.firstOrNull { it.uri == targetUri }
                    if (matched != null) {
                        viewModel.navigation.openMediaInViewer(matched, mediaState.media)
                    } else {
                        pendingWidgetMediaUri = targetUri
                    }
                } else {
                    viewModel.navigation.navigateTo(Destination.HOME)
                }
            }
        }
        onExternalWidgetTargetConsumed?.invoke(request.requestId)
    }

    LaunchedEffect(pendingWidgetMediaUri, mediaState.media) {
        val targetUri = pendingWidgetMediaUri ?: return@LaunchedEffect
        if (mediaState.media.isEmpty()) return@LaunchedEffect
        val matched = mediaState.media.firstOrNull { it.uri == targetUri }
        if (matched != null) {
            viewModel.navigation.openMediaInViewer(matched, mediaState.media)
        }
        pendingWidgetMediaUri = null
    }

    MediaStoreObserverEffect(
        context = context,
        onMediaStoreChanged = {
            viewModel.refreshMedia()
            EmreWidgetUpdater.refreshAllWidgets(context)
        }
    )

    val actions = rememberMediaActionsController(
        context = context,
        prefs = viewModel.prefs,
        lockedVaultManager = viewModel.lockedVaultManager,
        snackbarHostState = snackbarHostState,
        mediaProvider = { mediaState.media },
        onRefreshMedia = { viewModel.refreshMedia() },
        onRefreshVault = { viewModel.refreshVaultItems() }
    )

    fun openMediaInViewer(item: MediaItem, list: List<MediaItem>) {
        val targetIndex = list.indexOfFirst { it.uri == item.uri }.coerceAtLeast(0)
        ThumbnailUtils.prefetchViewerItems(
            context = context,
            items = if (list.isNotEmpty()) list else listOf(item),
            centerIndex = targetIndex,
            radius = 0
        )
        viewModel.navigation.openMediaInViewer(item, list)
    }

    fun handleBackNavigation() {
        val leavingViewer = viewModel.navigation.current.let {
            it.destination == Destination.VIEWER && !it.showDetails && !it.showSidePanel && it.homeSelectedUris.isEmpty()
        }
        if (leavingViewer && viewerTransitionProgress.value > 0.01f) {
            scope.launch { viewerTransitionProgress.snapTo(0f) }
        }
        viewModel.performBackNavigation()
    }

    var isPredictiveBackActive by remember { mutableStateOf(false) }
    val predictiveBackProgress = remember { Animatable(0f) }
    var predictiveBackEdge by remember { mutableIntStateOf(BackEventCompat.EDGE_LEFT) }

    PredictiveBackHandler(
        enabled = shouldEnableRootPredictiveBack(
            hasCompletedWelcome = hasCompletedWelcome,
            allRequiredPermissions = allRequiredPermissions,
            canGoBack = navState.canGoBack,
            isAlbumBrowserVisible = navState.isAlbumBrowserVisible,
            showSidePanel = navState.showSidePanel,
            destination = navState.destination
        )
    ) { progress: Flow<BackEventCompat> ->
        var cancelled = false
        try {
            isPredictiveBackActive = true
            progress.collect { backEvent ->
                predictiveBackEdge = backEvent.swipeEdge
                predictiveBackProgress.snapTo(backEvent.progress)
            }
            handleBackNavigation()
        } catch (e: CancellationException) {
            cancelled = true
            scope.launch {
                try {
                    predictiveBackProgress.animateTo(
                        targetValue = 0f,
                        animationSpec = spring(dampingRatio = 0.85f, stiffness = 500f)
                    )
                } finally {
                    isPredictiveBackActive = false
                }
            }
            throw e
        } finally {
            if (!cancelled) {
                isPredictiveBackActive = false
                scope.launch { predictiveBackProgress.snapTo(0f) }
            }
        }
    }

    if (!hasCompletedWelcome || !allRequiredPermissions) {
        WelcomeScreen(
            initialStep = if (hasCompletedWelcome) 2 else 0,
            onComplete = { viewModel.completeWelcome() }
        )
        return
    }

    val activeCustomAlbum = remember(
        navState.albumFilter,
        navState.isDeviceFolderCollection,
        navState.albumFilterReturnDestination,
        customAlbums
    ) {
        val filter = navState.albumFilter
        if (filter == null ||
            navState.isDeviceFolderCollection ||
            EmreMediaFilter.extractTagFilterPath(filter) != null ||
            navState.albumFilterReturnDestination == Destination.DEVICE_FOLDERS ||
            navState.albumFilterReturnDestination == Destination.HIDDEN_FOLDERS
        ) {
            null
        } else {
            customAlbums.firstOrNull {
                it.id == filter || it.fullPath == filter || it.name == filter
            }
        }
    }
    val activeCollectionMediaType = remember(
        navState.albumFilter,
        navState.albumFilterReturnDestination,
        activeCustomAlbum,
        navState.isDeviceFolderCollection
    ) {
        EmreMediaFilter.resolveCollectionMediaType(
            albumFilter = navState.albumFilter,
            albumFilterReturnDestination = navState.albumFilterReturnDestination,
            activeCustomAlbum = activeCustomAlbum,
            isDeviceFolderCollection = navState.isDeviceFolderCollection
        )
    }
    val activeAlbumTitle = remember(
        navState.albumFilter,
        activeCustomAlbum,
        navState.albumFilterReturnDestination,
        navState.isDeviceFolderCollection
    ) {
        EmreMediaFilter.resolveCollectionTitle(
            albumFilter = navState.albumFilter,
            activeCustomAlbum = activeCustomAlbum,
            albumFilterReturnDestination = navState.albumFilterReturnDestination,
            isDeviceFolderCollection = navState.isDeviceFolderCollection
        )
    }

    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val topContentPadding = statusBarTop + 68.dp
    val bottomContentPadding = navBarBottom + 88.dp

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            if (isPredictiveBackActive) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                )
            }

            val predictivePeekDestination = resolvePredictivePeekDestination(
                navState = navState,
                isPredictiveBackActive = isPredictiveBackActive
            )

            CompositionLocalProvider(
                LocalViewerCoordinatedProgress provides {
                    if (navState.destination == Destination.VIEWER) viewerTransitionProgress.value else 0f
                }
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    EmreDestinationHost(
                        navState = navState,
                        mediaState = mediaState,
                        visibleMediaState = visibleMediaState,
                        scrollStates = scrollStates,
                        filesScrollToTopNonce = filesScrollToTopNonce,
                        activeCustomAlbum = activeCustomAlbum,
                        activeCollectionMediaType = activeCollectionMediaType,
                        activeAlbumTitle = activeAlbumTitle,
                        topContentPadding = topContentPadding,
                        bottomContentPadding = bottomContentPadding,
                        settingsTopPadding = statusBarTop + 14.dp,
                        viewModel = viewModel,
                        actions = actions,
                        modalState = modalState,
                        onOpenInViewer = ::openMediaInViewer,
                        onBack = ::handleBackNavigation,
                        isPredictiveBackActive = isPredictiveBackActive,
                        predictiveBackProgress = { predictiveBackProgress.value },
                        predictiveBackEdge = { predictiveBackEdge },
                        predictivePeekDestination = predictivePeekDestination,
                        externalAskEmreRequest = activeAskEmrePayload,
                        onExternalAskEmreRequestConsumed = { id ->
                            if (activeAskEmrePayload?.requestId == id) activeAskEmrePayload = null
                        }
                    )
                }
            }

            EmreViewerHost(
                navState = navState,
                lockedVaultItems = mediaState.lockedVaultItems,
                viewerTransitionProgress = viewerTransitionProgress,
                viewerSaveableStateHolder = viewerSaveableStateHolder,
                viewModel = viewModel,
                actions = actions,
                modalState = modalState,
                onBack = ::handleBackNavigation
            )

            GalleryChromeAndOverlays(
                navState = navState,
                activeCollectionMediaType = activeCollectionMediaType,
                visibleMediaForCurrentFilter = visibleMediaState.visibleMediaForCurrentFilter,
                bottomContentPadding = bottomContentPadding,
                viewerTransitionProgress = viewerTransitionProgress,
                predictiveBackProgress = { if (isPredictiveBackActive) predictiveBackProgress.value else 0f },
                snackbarHostState = snackbarHostState,
                onOpenSidePanel = { viewModel.navigation.setSidePanelVisible(true) },
                onCloseSidePanel = { viewModel.navigation.setSidePanelVisible(false) },
                onOpenViewOptions = { viewModel.navigation.setHomeViewOptionsVisible(true) },
                onOpenSearch = { viewModel.navigation.openSearchFromPill() },
                onSelectBottomNav = { viewModel.navigation.selectBottomNavDestination(it) },
                onScrollHomeToTop = { scope.launch { scrollStates.homeListState.scrollToItem(0) } },
                onScrollAlbumsToTop = { scope.launch { scrollStates.albumsListState.scrollToItem(0) } },
                onScrollFilesToTop = { filesScrollToTopNonce++ },
                onNavigateFromDrawer = { viewModel.navigation.navigateFromDrawer(it) },
                onOpenBrowser = { viewModel.navigation.openBrowser() },
                onCloseBrowser = { viewModel.navigation.closeBrowser() },
                onBrowserDownloadComplete = { count ->
                    actions.showMessage("Downloaded $count media items to Inbox")
                },
                onSelectionChange = { viewModel.navigation.setHomeSelectedUris(it) },
                onShareSelected = { actions.shareItems(it) },
                onMoveSelectedToLocked = { uris ->
                    actions.moveItemsToLocked(uris, generalPrefs.lockedFolderPinHash) {
                        modalState.showLockedFolderSetupPrompt = true
                    }
                },
                onMoveSelectedToBin = { actions.moveToDeviceTrash(it) },
                onAddSelectedToAlbum = { modalState.openAddToAlbum(it) },
                onOpenImageStudioSelected = { selectedImages ->
                    viewModel.navigation.openImageStudio(items = selectedImages)
                },
                onOpenVideoEditorSelected = { selectedMedia ->
                    viewModel.navigation.openVideoEditor(items = selectedMedia)
                },
                onRemoveSelectedFromAlbum = if (activeCustomAlbum != null && activeCollectionMediaType == "album") {
                    { uris ->
                        viewModel.removeMediaBatchFromCustomAlbum(activeCustomAlbum.id, uris)
                        actions.showMessage("Removed ${formatItemCount(uris.size)} from ${activeCustomAlbum.name}")
                    }
                } else null
            )

            val timelineSession by TimelineImportManager.state.collectAsStateWithLifecycle()
            if (
                navState.destination != Destination.MAP &&
                (timelineSession.isLoading || timelineSession.isApplying || timelineSession.isReconstructingPolylines)
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.96f),
                    tonalElevation = 6.dp,
                    shadowElevation = 6.dp,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .statusBarsPadding()
                        .padding(top = 12.dp)
                        .clickable { viewModel.navigation.navigateTo(Destination.MAP) }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp
                        )
                        Text(
                            text = timelineSession.statusMessage
                                ?: if (timelineSession.isApplying) "Applying GPS…" else "Processing Timeline…",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }
    }

    EmreModalsHost(
        modalState = modalState,
        navState = navState,
        prefsSlices = viewModel.prefsSlices,
        allMedia = mediaState.media,
        prefs = viewModel.prefs,
        snackbarHostState = snackbarHostState,
        onSetupLockedPin = { viewModel.navigation.navigateTo(Destination.LOCKED_FOLDER) },
        onDismissViewOptions = { viewModel.navigation.setHomeViewOptionsVisible(false) },
        onSortOrderChange = { dest, value -> viewModel.updateViewOptionsSortOrder(dest, value) },
        onGroupByChange = { dest, value -> viewModel.updateViewOptionsGroupBy(dest, value) },
        onFolderSortOrderChange = { dest, value -> viewModel.updateViewOptionsFolderSortOrder(dest, value) },
        onGridColumnsChange = { dest, value -> viewModel.updateViewOptionsGridColumns(dest, value) },
        onGridStyleChange = { dest, value -> viewModel.updateViewOptionsGridStyle(dest, value) },
        onListViewSelected = { dest, value -> viewModel.updateViewOptionsListView(dest, value) },
    )
}

