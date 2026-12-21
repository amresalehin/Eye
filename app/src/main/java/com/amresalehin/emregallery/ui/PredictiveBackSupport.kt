package com.amresalehin.emregallery.ui

import androidx.activity.BackEventCompat
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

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
    currentViewMode == DownloaderViewMode.BOOKMARKS ||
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
