package com.amresalehin.emregallery.core.ui

import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import com.amresalehin.emregallery.browser.downloader.DownloaderViewMode
import com.amresalehin.emregallery.navigation.Destination
import com.amresalehin.emregallery.navigation.GalleryNavigationState
import com.amresalehin.emregallery.navigation.SearchStage
import com.amresalehin.emregallery.people.ui.PeopleTab
import com.amresalehin.emregallery.search.shouldExitSearchToOriginOnBack

/**
 * Propagates whether the enclosing persistent screen host is currently eligible to
 * intercept back gestures (false when retained off-screen behind another destination).
 */
internal val LocalScreenBackActive = compositionLocalOf { true }

internal data class PredictiveBackTransform(
    val scale: Float,
    val translationX: Float,
    val cornerRadiusDp: Float,
    val shadowElevationDp: Float
)

/**
 * Pure gating predicate for the root [GalleryApp] PredictiveBackHandler.
 * Keeps Android 14+ predictive back-to-home intact during onboarding / permission gates
 * and avoids racing with side-drawer, album-browser, or viewer handlers.
 */
internal fun shouldEnableRootPredictiveBack(
    hasCompletedWelcome: Boolean,
    allRequiredPermissions: Boolean,
    canGoBack: Boolean,
    isAlbumBrowserVisible: Boolean,
    showSidePanel: Boolean,
    destination: Destination
): Boolean {
    if (!hasCompletedWelcome || !allRequiredPermissions) return false
    if (!canGoBack) return false
    if (isAlbumBrowserVisible || showSidePanel) return false
    return destination != Destination.VIEWER
}

/**
 * Resolves the underlying destination that should peek behind the foreground screen
 * while a root predictive back gesture is in progress.
 */
internal fun resolvePredictivePeekDestination(
    navState: GalleryNavigationState,
    isPredictiveBackActive: Boolean
): Destination? {
    if (!isPredictiveBackActive) return null
    val base = navState.baseDestination
    if (base == Destination.HOME && navState.albumFilter != null) {
        return navState.albumFilterReturnDestination
    }
    val candidate = navState.backStack.lastOrNull()?.destination ?: Destination.HOME
    return candidate.takeIf { it != base }
}

/**
 * Pure transform calculation for predictive back foreground motion.
 */
internal fun computePredictiveBackTransform(
    progress: Float,
    swipeEdge: Int,
    maxShiftPx: Float
): PredictiveBackTransform {
    val p = progress.coerceIn(0f, 1f)
    val scale = 1f - (p * 0.12f)
    val shift = if (swipeEdge == BackEventCompat.EDGE_LEFT) {
        p * maxShiftPx
    } else {
        -p * maxShiftPx
    }
    return PredictiveBackTransform(
        scale = scale,
        translationX = shift,
        cornerRadiusDp = p * 28f,
        shadowElevationDp = p * 20f
    )
}

/**
 * Quantized shape cache (0..28 dp) so predictive back ticks do not allocate a new
 * [RoundedCornerShape] object on every gesture frame.
 */
private val PredictiveCornerShapeCache: Array<RoundedCornerShape> = Array(29) { dpVal ->
    RoundedCornerShape(dpVal.dp)
}

internal fun predictiveRoundedShapeForDp(cornerRadiusDp: Float): RoundedCornerShape {
    val idx = cornerRadiusDp.roundToInt().coerceIn(0, PredictiveCornerShapeCache.lastIndex)
    return PredictiveCornerShapeCache[idx]
}

internal fun Modifier.predictiveBackForegroundLayer(
    active: Boolean,
    progressProvider: () -> Float,
    edgeProvider: () -> Int
): Modifier = this.graphicsLayer {
    if (!active) return@graphicsLayer
    val p = progressProvider().coerceIn(0f, 1f)
    if (p <= 0.001f) return@graphicsLayer
    val t = computePredictiveBackTransform(
        progress = p,
        swipeEdge = edgeProvider(),
        maxShiftPx = 48.dp.toPx()
    )
    scaleX = t.scale
    scaleY = t.scale
    translationX = t.translationX
    shape = predictiveRoundedShapeForDp(t.cornerRadiusDp)
    clip = true
    shadowElevation = t.shadowElevationDp.dp.toPx()
}

/** Pure gating predicate for SearchScreen's internal BackHandler. */
internal fun shouldInterceptSearchBack(
    returnToOriginOnActiveFilter: Boolean,
    hasActiveFilter: Boolean,
    stage: SearchStage,
    query: String
): Boolean {
    val exitsToOrigin = shouldExitSearchToOriginOnBack(
        returnToOriginOnActiveFilter = returnToOriginOnActiveFilter,
        hasActiveFilter = hasActiveFilter
    )
    if (exitsToOrigin) return false
    return hasActiveFilter ||
        (stage == SearchStage.RESULTS && query.isNotBlank()) ||
        (stage == SearchStage.TYPING && query.isNotEmpty())
}

/** Pure gating predicate for LockedFolderScreen's internal BackHandler. */
internal fun shouldInterceptLockedFolderBack(
    isUnlocked: Boolean,
    hasSelection: Boolean,
    isSearchFocused: Boolean,
    searchQuery: String
): Boolean = isUnlocked && (hasSelection || isSearchFocused || searchQuery.isNotEmpty())

/** Pure gating predicate for MediaInboxScreen's internal BackHandler. */
internal fun shouldInterceptMediaInboxBack(
    isSelectionMode: Boolean,
    isSearchFocused: Boolean,
    searchQuery: String,
    hasSelectedStackDetail: Boolean,
    showFilterSheet: Boolean,
    currentViewMode: DownloaderViewMode,
    initialViewMode: DownloaderViewMode
): Boolean = isSelectionMode ||
    isSearchFocused ||
    searchQuery.isNotEmpty() ||
    hasSelectedStackDetail ||
    showFilterSheet ||
    currentViewMode == DownloaderViewMode.DOWNLOADER_PAGE ||
    currentViewMode == DownloaderViewMode.ACTIVITY_PAGE ||
    currentViewMode == DownloaderViewMode.SEARCH_HISTORY_PAGE ||
    (currentViewMode == DownloaderViewMode.SAVED_LIBRARY && initialViewMode != DownloaderViewMode.SAVED_LIBRARY)

/** Pure gating predicate for PeopleScreen's internal BackHandler. */
internal fun shouldInterceptPeopleBack(
    isVisible: Boolean,
    isBulkManagingPersonFaces: Boolean,
    selectedPersonId: String?,
    initialPersonId: String?,
    isDetailSearchFocused: Boolean,
    hasActiveDetailFilters: Boolean,
    activeTab: PeopleTab,
    isMainSearchFocused: Boolean,
    searchQuery: String,
    isMainPhotoSearchActive: Boolean
): Boolean {
    if (!isVisible) return false
    val exitsDirectlyFromDetail = selectedPersonId != null &&
        initialPersonId != null &&
        selectedPersonId == initialPersonId &&
        !isBulkManagingPersonFaces &&
        !isDetailSearchFocused &&
        !hasActiveDetailFilters
    if (exitsDirectlyFromDetail) return false
    return isBulkManagingPersonFaces ||
        selectedPersonId != null ||
        activeTab != PeopleTab.HOME ||
        isMainSearchFocused ||
        searchQuery.isNotEmpty() ||
        isMainPhotoSearchActive
}

/**
 * Wraps a full-screen sub-screen with native Android 14+ predictive back animation
 * matching [GalleryApp]'s root predictive back physics.
 * When [enabled] is false (for example, a standalone tool at destination root),
 * back gestures pass through directly to the enclosing [GalleryApp] PredictiveBackHandler.
 */
@Composable
internal fun PredictiveBackSubScreenContainer(
    enabled: Boolean = true,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val scope = rememberCoroutineScope()
    val isBackActive = LocalScreenBackActive.current && enabled
    var isPredictiveBackActive by remember { mutableStateOf(false) }
    val predictiveBackProgress = remember { Animatable(0f) }
    var predictiveBackEdge by remember { mutableIntStateOf(BackEventCompat.EDGE_LEFT) }

    PredictiveBackHandler(enabled = isBackActive) { progress: Flow<BackEventCompat> ->
        var cancelled = false
        try {
            isPredictiveBackActive = true
            progress.collect { backEvent ->
                predictiveBackEdge = backEvent.swipeEdge
                predictiveBackProgress.snapTo(backEvent.progress)
            }
            onBack()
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

    Box(
        modifier = modifier
            .fillMaxSize()
            .predictiveBackForegroundLayer(
                active = isPredictiveBackActive,
                progressProvider = { predictiveBackProgress.value },
                edgeProvider = { predictiveBackEdge }
            )
    ) {
        content()
    }
}
