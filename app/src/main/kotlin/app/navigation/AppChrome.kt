package com.amresalehin.emre.navigation

import androidx.compose.animation.AnimatedVisibility
import com.amresalehin.emre.gallery.collections.GalleryBatchGradeBottomSheet
import com.amresalehin.emre.gallery.collections.GalleryBatchExportBottomSheet
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.amresalehin.emre.core.catalog.MediaItem
import com.amresalehin.emre.browser.downloader.FullScreenBrowserView
import com.amresalehin.emre.metadata.MetadataEditorBottomSheet

/**
 * Renders the top/bottom floating chrome, edge gradient blurs, multi-select toolbar,
 * side navigation drawer, persistent web browser host, and snackbar host.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BoxScope.GalleryChromeAndOverlays(
    navState: EmreNavigationState,
    activeCollectionMediaType: String?,
    visibleMediaForCurrentFilter: List<MediaItem>,
    bottomContentPadding: Dp,
    viewerTransitionProgress: Animatable<Float, AnimationVector1D>,
    predictiveBackProgress: () -> Float = { 0f },
    snackbarHostState: SnackbarHostState,
    onOpenSidePanel: () -> Unit,
    onCloseSidePanel: () -> Unit,
    onOpenViewOptions: () -> Unit,
    onOpenSearch: () -> Unit,
    onSelectBottomNav: (Destination) -> Unit,
    onScrollHomeToTop: () -> Unit,
    onScrollAlbumsToTop: () -> Unit = {},
    onScrollFilesToTop: () -> Unit = {},
    onNavigateFromDrawer: (Destination) -> Unit,
    onOpenBrowser: () -> Unit,
    onCloseBrowser: () -> Unit,
    onBrowserDownloadComplete: (Int) -> Unit,
    onSelectionChange: (Set<String>) -> Unit,
    onShareSelected: (List<MediaItem>) -> Unit,
    onMoveSelectedToLocked: (Set<String>) -> Unit,
    onMoveSelectedToBin: (List<MediaItem>) -> Unit,
    onAddSelectedToAlbum: (List<MediaItem>) -> Unit,
    onOpenImageStudioSelected: (List<MediaItem>) -> Unit = {},
    onOpenVideoEditorSelected: (List<MediaItem>) -> Unit = {},
    onRemoveSelectedFromAlbum: ((Set<String>) -> Unit)? = null
) {
    val destination = navState.destination
    var bulkMetadataEditItems by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    var batchExportItems by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    var batchGradeItems by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    val overlayContext = androidx.compose.ui.platform.LocalContext.current
    val baseDestination = navState.baseDestination

    val showEdgeBlurs by remember(destination) {
        derivedStateOf { (destination != Destination.VIEWER) || viewerTransitionProgress.value < 0.99f }
    }
    if (showEdgeBlurs) {
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .fillMaxHeight(0.045f)
                .graphicsLayer {
                    val cp = if (destination == Destination.VIEWER) viewerTransitionProgress.value else 0f
                    val pp = maxOf(cp, predictiveBackProgress().coerceIn(0f, 1f))
                    alpha = (1f - pp).coerceIn(0f, 1f)
                }
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            MaterialTheme.colorScheme.background.copy(alpha = 0.95f),
                            MaterialTheme.colorScheme.background.copy(alpha = 0.45f),
                            Color.Transparent
                        )
                    )
                )
        )

        if (baseDestination != Destination.ASK_EMRE) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .fillMaxHeight(0.045f)
                    .graphicsLayer {
                        val cp = if (destination == Destination.VIEWER) viewerTransitionProgress.value else 0f
                        val pp = maxOf(cp, predictiveBackProgress().coerceIn(0f, 1f))
                        alpha = (1f - pp).coerceIn(0f, 1f)
                    }
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Transparent,
                                MaterialTheme.colorScheme.background.copy(alpha = 0.45f),
                                MaterialTheme.colorScheme.background.copy(alpha = 0.95f)
                            )
                        )
                    )
            )
        }
    }

    val isHomeSelectionMode = navState.homeSelectedUris.isNotEmpty()
    val showSearchBar = baseDestination in setOf(Destination.HOME, Destination.ALBUMS) &&
        showEdgeBlurs &&
        activeCollectionMediaType == null
    val showTopBarContainer = (showSearchBar || isHomeSelectionMode) && showEdgeBlurs
    if (showTopBarContainer) {
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .clipToBounds()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .graphicsLayer {
                        val cp = if (destination == Destination.VIEWER) viewerTransitionProgress.value else 0f
                        val pp = maxOf(cp, predictiveBackProgress().coerceIn(0f, 1f))
                        translationY = -(size.height + 60.dp.toPx()) * pp
                        alpha = (1f - pp * 1.15f).coerceIn(0f, 1f)
                    }
            ) {
                AnimatedVisibility(
                    visible = showSearchBar && !isHomeSelectionMode,
                    enter = fadeIn(tween(160)) + slideInVertically(tween(180)) { -it / 2 },
                    exit = fadeOut(tween(120)) + slideOutVertically(tween(140)) { -it / 2 }
                ) {
                    FloatingSearchPill(
                        label = when (baseDestination) {
                            Destination.ALBUMS -> "Search folders, albums…"
                            else -> "Search photos, people, places…"
                        },
                        showMoreOptions = baseDestination == Destination.HOME,
                        onMenuClick = onOpenSidePanel,
                        onOptionsClick = onOpenViewOptions,
                        onClick = onOpenSearch
                    )
                }

                AnimatedVisibility(
                    visible = isHomeSelectionMode,
                    enter = fadeIn(tween(180)) + slideInVertically(tween(220)) { -it / 2 },
                    exit = fadeOut(tween(160)) + slideOutVertically(tween(180)) { -it / 2 }
                ) {
                    HomeSelectionTopBar(
                        selectedCount = navState.homeSelectedUris.size,
                        allSelected = navState.homeSelectedUris.size == visibleMediaForCurrentFilter.size &&
                            visibleMediaForCurrentFilter.isNotEmpty(),
                        onClose = { onSelectionChange(emptySet()) },
                        onSelectAllToggle = {
                            val updated = if (navState.homeSelectedUris.size == visibleMediaForCurrentFilter.size) {
                                emptySet()
                            } else {
                                visibleMediaForCurrentFilter.map { it.uri }.toSet()
                            }
                            onSelectionChange(updated)
                        },
                        onEditMetadata = {
                            val selected = visibleMediaForCurrentFilter.filter { it.uri in navState.homeSelectedUris }
                            if (selected.isNotEmpty()) {
                                bulkMetadataEditItems = selected
                            }
                        }
                    )
                }
            }
        }
    }

    val isImeVisible = WindowInsets.isImeVisible
    val supportsMainNavigation = baseDestination in setOf(
        Destination.HOME,
        Destination.ALBUMS,
        Destination.FILES,
        Destination.ASK_EMRE,
        Destination.SETTINGS
    )
    val shouldShowMainNavigation = supportsMainNavigation &&
        (baseDestination != Destination.MEDIA_INBOX || navState.showInboxGlobalNavigation) &&
        (baseDestination != Destination.FILES || navState.showFilesGlobalNavigation) &&
        (baseDestination != Destination.ASK_EMRE || (navState.showAskEmreGlobalNavigation && !isImeVisible))
    val showBottomBarContainer = ((shouldShowMainNavigation && navState.albumFilter == null) ||
        navState.homeSelectedUris.isNotEmpty()) && showEdgeBlurs

    if (showBottomBarContainer) {
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .clipToBounds()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
                    .graphicsLayer {
                        val cp = if (destination == Destination.VIEWER) viewerTransitionProgress.value else 0f
                        val pp = maxOf(cp, predictiveBackProgress().coerceIn(0f, 1f))
                        translationY = (size.height + 60.dp.toPx()) * pp
                        alpha = (1f - pp * 1.15f).coerceIn(0f, 1f)
                    }
            ) {
                AnimatedVisibility(
                    visible = navState.albumFilter == null && shouldShowMainNavigation && !isHomeSelectionMode,
                    enter = fadeIn(tween(160)) + slideInVertically(tween(180)) { it / 2 },
                    exit = fadeOut(tween(120)) + slideOutVertically(tween(140)) { it / 2 }
                ) {
                    FloatingNavigationBar(
                        current = baseDestination,
                        onSelect = { dest ->
                            if (dest == destination) {
                                when (dest) {
                                    Destination.HOME -> onScrollHomeToTop()
                                    Destination.ALBUMS -> onScrollAlbumsToTop()
                                    Destination.FILES -> onScrollFilesToTop()
                                    else -> Unit
                                }
                            } else {
                                onSelectBottomNav(dest)
                            }
                        }
                    )
                }

                AnimatedVisibility(
                    visible = navState.homeSelectedUris.isNotEmpty(),
                    enter = fadeIn(tween(180)) + slideInVertically(tween(220)) { it / 2 },
                    exit = fadeOut(tween(160)) + slideOutVertically(tween(180)) { it / 2 }
                ) {
                    HomeSelectionToolbar(
                        onBatchGrade = if (visibleMediaForCurrentFilter.any { it.uri in navState.homeSelectedUris && !it.isVideo }) {
                            {
                                val selectedImages = visibleMediaForCurrentFilter.filter { it.uri in navState.homeSelectedUris && !it.isVideo }
                                if (selectedImages.isNotEmpty()) {
                                    batchGradeItems = selectedImages
                                }
                            }
                        } else null,
                        onExportPdfOrCollage = if (visibleMediaForCurrentFilter.any { it.uri in navState.homeSelectedUris && !it.isVideo }) {
                            {
                                val selectedImages = visibleMediaForCurrentFilter.filter { it.uri in navState.homeSelectedUris && !it.isVideo }
                                if (selectedImages.isNotEmpty()) {
                                    batchExportItems = selectedImages
                                }
                            }
                        } else null,
                        onOpenImageStudio = if (visibleMediaForCurrentFilter.any { it.uri in navState.homeSelectedUris && !it.isVideo }) {
                            {
                                val selectedImages = visibleMediaForCurrentFilter.filter { it.uri in navState.homeSelectedUris && !it.isVideo }
                                if (selectedImages.isNotEmpty()) {
                                    onSelectionChange(emptySet())
                                    onOpenImageStudioSelected(selectedImages)
                                }
                            }
                        } else null,
                        onOpenVideoEditor = if (visibleMediaForCurrentFilter.any { it.uri in navState.homeSelectedUris && it.isVideo }) {
                            {
                                val selectedVideos = visibleMediaForCurrentFilter.filter { it.uri in navState.homeSelectedUris && it.isVideo }
                                if (selectedVideos.isNotEmpty()) {
                                    onSelectionChange(emptySet())
                                    onOpenVideoEditorSelected(selectedVideos)
                                }
                            }
                        } else null,
                        onShare = {
                            onShareSelected(visibleMediaForCurrentFilter.filter { it.uri in navState.homeSelectedUris })
                        },
                        onMoveToLocked = {
                            val targets = navState.homeSelectedUris
                            onSelectionChange(emptySet())
                            onMoveSelectedToLocked(targets)
                        },
                        onMoveToBin = {
                            val targets = navState.homeSelectedUris
                            onSelectionChange(emptySet())
                            onMoveSelectedToBin(visibleMediaForCurrentFilter.filter { it.uri in targets })
                        },
                        onAddToAlbum = {
                            val targets = navState.homeSelectedUris
                            onSelectionChange(emptySet())
                            val selected = visibleMediaForCurrentFilter.filter { it.uri in targets }
                            if (selected.isNotEmpty()) {
                                onAddSelectedToAlbum(selected)
                            }
                        },
                        onRemoveFromAlbum = if (activeCollectionMediaType == "album" && onRemoveSelectedFromAlbum != null) {
                            {
                                val targets = navState.homeSelectedUris
                                onSelectionChange(emptySet())
                                if (targets.isNotEmpty()) {
                                    onRemoveSelectedFromAlbum(targets)
                                }
                            }
                        } else null
                    )
                }
            }
        }
    }

    SideNavigationDrawer(
        visible = navState.showSidePanel,
        destination = destination,
        albumFilter = navState.albumFilter,
        onNavigate = onNavigateFromDrawer,
        onOpenBrowser = onOpenBrowser,
        onClose = onCloseSidePanel
    )

    if (navState.hasOpenedAlbumBrowser) {
        val isBrowserActive = navState.isAlbumBrowserVisible
        Box(
            modifier = Modifier
                .fillMaxSize()
                .zIndex(if (isBrowserActive) 100f else -1f)
                .graphicsLayer {
                    alpha = if (isBrowserActive) 1f else 0f
                    translationX = if (isBrowserActive) 0f else size.width * 2f
                }
        ) {
            FullScreenBrowserView(
                initialUrl = navState.albumBrowserInitialUrl,
                navigationRequestId = navState.albumBrowserNavigationRequestId,
                isActive = isBrowserActive,
                onClose = onCloseBrowser,
                onDownloadComplete = onBrowserDownloadComplete,
                onOpenSidePanel = onOpenSidePanel,
                modifier = Modifier.fillMaxSize()
            )
        }
    }

    GalleryFloatingSnackbarHost(
        hostState = snackbarHostState,
        modifier = Modifier.align(Alignment.BottomCenter)
    )

    if (bulkMetadataEditItems.isNotEmpty()) {
        MetadataEditorBottomSheet(
            items = bulkMetadataEditItems,
            onDismiss = { bulkMetadataEditItems = emptyList() },
            onApplied = { _, summary ->
                onSelectionChange(emptySet())
                bulkMetadataEditItems = emptyList()
                android.widget.Toast.makeText(overlayContext, "Applied: $summary", android.widget.Toast.LENGTH_SHORT).show()
            }
        )
    }

    if (batchExportItems.isNotEmpty()) {
        GalleryBatchExportBottomSheet(
            selectedItems = batchExportItems,
            onDismiss = { batchExportItems = emptyList() },
            onExportCompleted = { summary ->
                onSelectionChange(emptySet())
                android.widget.Toast.makeText(overlayContext, summary, android.widget.Toast.LENGTH_SHORT).show()
            }
        )
    }

    if (batchGradeItems.isNotEmpty()) {
        GalleryBatchGradeBottomSheet(
            selectedItems = batchGradeItems,
            onDismiss = { batchGradeItems = emptyList() },
            onCompleted = { summary ->
                onSelectionChange(emptySet())
                batchGradeItems = emptyList()
                android.widget.Toast.makeText(overlayContext, summary, android.widget.Toast.LENGTH_SHORT).show()
            }
        )
    }
}
