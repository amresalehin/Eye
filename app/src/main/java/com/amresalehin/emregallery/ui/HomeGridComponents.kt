package com.amresalehin.emregallery.ui

import android.net.Uri
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitVerticalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.verticalDrag
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Size
import coil.size.Precision
import com.amresalehin.emregallery.data.MediaItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Fast scrollbar with an idle-hidden rail and a live section preview.
 * The thumb tracks the finger continuously without section snapping.
 */
private data class FastScrollbarMetrics(
    val thumbTopPx: Float = 0f,
    val thumbHeightPx: Float = 0f,
    val canScroll: Boolean = false
)

internal const val FAST_SCROLLBAR_THUMB_HEIGHT_DP = 56f
internal const val FAST_SCROLLBAR_THUMB_WIDTH_DP = 5f

/** Places the thumb symmetrically around the scrollbar rail centerline. */
internal fun calculateFastScrollbarThumbLeftPx(
    thumbCenterPx: Float,
    thumbWidthPx: Float
): Float = thumbCenterPx - thumbWidthPx.coerceAtLeast(0f) / 2f

/** Maps thumb displacement to continuous content-pixel displacement during a drag. */
internal fun calculateFastScrollbarDragScrollOffsetPx(
    thumbTopPx: Float,
    dragStartThumbTopPx: Float,
    maxThumbTravelPx: Float,
    estimatedScrollRangePx: Float
): Float {
    if (
        !thumbTopPx.isFinite() ||
        !dragStartThumbTopPx.isFinite() ||
        !maxThumbTravelPx.isFinite() ||
        maxThumbTravelPx <= 0f ||
        !estimatedScrollRangePx.isFinite() ||
        estimatedScrollRangePx <= 0f
    ) {
        return 0f
    }
    return ((thumbTopPx - dragStartThumbTopPx) / maxThumbTravelPx) * estimatedScrollRangePx
}

internal data class FastScrollbarDragTarget(
    val itemIndex: Int = 0,
    val scrollOffsetPx: Int = 0
)

/**
 * Maps a thumb top position on the track directly to a continuous (itemIndex, scrollOffsetPx)
 * target so fast scrolling jumps in O(1) via scrollToItem() without walking intermediate items.
 */
internal fun calculateFastScrollbarDragTarget(
    thumbTopPx: Float,
    maxThumbTravelPx: Float,
    maxIndex: Float,
    itemSizePx: Float,
    maxValidIndex: Int,
    columns: Int = 1
): FastScrollbarDragTarget {
    if (
        !thumbTopPx.isFinite() ||
        !maxThumbTravelPx.isFinite() ||
        maxThumbTravelPx <= 0f ||
        !maxIndex.isFinite() ||
        maxIndex <= 0f ||
        !itemSizePx.isFinite() ||
        itemSizePx <= 0f ||
        maxValidIndex <= 0
    ) {
        return FastScrollbarDragTarget()
    }
    val safeColumns = columns.coerceAtLeast(1)
    val fraction = (thumbTopPx / maxThumbTravelPx).coerceIn(0f, 1f)
    val continuousIndex = fraction * maxIndex
    val continuousRow = continuousIndex / safeColumns
    val rowIndex = continuousRow.toInt().coerceAtLeast(0)
    val itemIndex = (rowIndex * safeColumns).coerceIn(0, maxValidIndex)
    val rowFraction = (continuousRow - rowIndex).coerceIn(0f, 1f)
    val rowHeightPx = itemSizePx * safeColumns
    val scrollOffsetPx = (rowFraction * rowHeightPx).roundToInt().coerceAtLeast(0)
    return FastScrollbarDragTarget(
        itemIndex = itemIndex,
        scrollOffsetPx = scrollOffsetPx
    )
}

/**
 * Returns the fixed 56 dp thumb height in pixels, capped to the available track.
 * Content size affects thumb travel, never its visual length.
 */
internal fun calculateFixedFastScrollbarThumbHeightPx(
    viewportHeightPx: Float,
    density: Float
): Float {
    if (
        !viewportHeightPx.isFinite() ||
        viewportHeightPx <= 0f ||
        !density.isFinite() ||
        density <= 0f
    ) {
        return 0f
    }
    return (FAST_SCROLLBAR_THUMB_HEIGHT_DP * density).coerceAtMost(viewportHeightPx)
}

/** Converts the grid's cell-based LazyGrid index into an estimated pixel scroll position. */
internal fun gridFastScrollbarPositionPx(
    firstVisibleItemIndex: Int,
    firstVisibleItemScrollOffset: Int,
    gridColumns: Int,
    estimatedRowHeightPx: Float
): Float {
    val columns = gridColumns.coerceAtLeast(1)
    val rowIndex = firstVisibleItemIndex.coerceAtLeast(0) / columns
    return rowIndex * estimatedRowHeightPx.coerceAtLeast(1f) +
        firstVisibleItemScrollOffset.coerceAtLeast(0)
}

/**
 * Layout values used to calculate the scrollbar's static geometry. Deliberately excludes
 * scrollOffset: that value changes for every pixel and must not invalidate marker geometry.
 */
private data class FastScrollbarLayoutSnapshot(
    val totalItemsCount: Int,
    val visibleItemsCount: Int,
    val firstVisibleItemSizePx: Int,
    val canScroll: Boolean
)

private data class FastScrollbarGeometry(
    val totalItemsCount: Int = 0,
    val visibleItemsCount: Int = 0,
    val thumbHeightPx: Float = 0f,
    val maxThumbTravelPx: Float = 0f,
    val maxIndex: Float = 1f,
    val firstVisibleItemSizePx: Float = 1f,
    val canScroll: Boolean = false
)

/** Rebuilt only when the list's item window or viewport dimensions change. */
private fun calculateFastScrollbarGeometry(
    snapshot: FastScrollbarLayoutSnapshot,
    viewportHeightPx: Float,
    density: Float
): FastScrollbarGeometry {
    if (
        snapshot.totalItemsCount <= 0 ||
        snapshot.visibleItemsCount <= 0 ||
        viewportHeightPx <= 0f
    ) {
        return FastScrollbarGeometry(
            totalItemsCount = snapshot.totalItemsCount,
            visibleItemsCount = snapshot.visibleItemsCount,
            canScroll = snapshot.canScroll
        )
    }

    // Keep the draggable thumb visually consistent; only its available travel changes.
    val thumbHeight = calculateFixedFastScrollbarThumbHeightPx(
        viewportHeightPx = viewportHeightPx,
        density = density
    )

    return FastScrollbarGeometry(
        totalItemsCount = snapshot.totalItemsCount,
        visibleItemsCount = snapshot.visibleItemsCount,
        thumbHeightPx = thumbHeight,
        maxThumbTravelPx = (viewportHeightPx - thumbHeight).coerceAtLeast(1f),
        maxIndex = (snapshot.totalItemsCount - snapshot.visibleItemsCount)
            .coerceAtLeast(1).toFloat(),
        firstVisibleItemSizePx = snapshot.firstVisibleItemSizePx.coerceAtLeast(1).toFloat(),
        canScroll = snapshot.canScroll
    )
}

/**
 * The continuous scroll offset is the only per-frame input. All list-size and thumb geometry
 * calculations are cached in FastScrollbarGeometry and refreshed at item/layout boundaries.
 */
private fun fastScrollbarMetrics(
    geometry: FastScrollbarGeometry,
    firstVisibleItemIndex: Int,
    firstVisibleItemScrollOffset: Int
): FastScrollbarMetrics {
    if (!geometry.canScroll || geometry.totalItemsCount <= 0) return FastScrollbarMetrics()

    val subItemFraction = (
        firstVisibleItemScrollOffset.toFloat() / geometry.firstVisibleItemSizePx
    ).coerceIn(0f, 1f)
    val continuousIndex = firstVisibleItemIndex.toFloat() + subItemFraction
    val scrollFraction = (continuousIndex / geometry.maxIndex).coerceIn(0f, 1f)

    return FastScrollbarMetrics(
        thumbTopPx = geometry.maxThumbTravelPx * scrollFraction,
        thumbHeightPx = geometry.thumbHeightPx,
        canScroll = true
    )
}

// Ignore tiny touch/scroll nudges. Two list-item boundaries are a useful
// threshold for meaningful movement without delaying the pill through a long fling.
internal const val NORMAL_SCROLL_DATE_PILL_REVEAL_ITEM_DELTA = 2

internal fun hasReachedNormalScrollDatePillThreshold(
    startingItemIndex: Int,
    currentItemIndex: Int
): Boolean = abs(currentItemIndex - startingItemIndex) >= NORMAL_SCROLL_DATE_PILL_REVEAL_ITEM_DELTA

/** Keep group markers legible on long timelines without drawing an excessive number of dots. */
internal fun shouldDrawFastScrollMarker(
    index: Int,
    markerCount: Int,
    sectionItemIndex: Int,
    activeItemIndex: Int?,
    maxMarkers: Int = 48
): Boolean {
    if (markerCount <= 0 || maxMarkers <= 0 || index !in 0 until markerCount) return false
    val stride = ((markerCount + maxMarkers - 1) / maxMarkers).coerceAtLeast(1)
    return index % stride == 0 || sectionItemIndex == activeItemIndex
}

/** Build marker geometry only when section/layout geometry changes, not on every scroll pixel. */
private fun buildFastScrollbarMarkerPath(
    sections: List<FastScrollSection>,
    geometry: FastScrollbarGeometry,
    markerCenterX: Float,
    markerRadius: Float
): Path = Path().apply {
    if (!geometry.canScroll || geometry.totalItemsCount <= 0 || geometry.visibleItemsCount <= 0) {
        return@apply
    }

    sections.forEachIndexed { index, section ->
        if (
            shouldDrawFastScrollMarker(
                index = index,
                markerCount = sections.size,
                sectionItemIndex = section.itemIndex,
                activeItemIndex = null
            ) &&
            section.itemIndex in 0 until geometry.totalItemsCount
        ) {
            val markerTop = (
                section.itemIndex.toFloat() / geometry.maxIndex
            ).coerceIn(0f, 1f) * geometry.maxThumbTravelPx
            val markerY = (
                markerTop + geometry.thumbHeightPx / 2f
            ).coerceIn(0f, geometry.maxThumbTravelPx + geometry.thumbHeightPx)
            addOval(
                Rect(
                    left = markerCenterX - markerRadius,
                    top = markerY - markerRadius,
                    right = markerCenterX + markerRadius,
                    bottom = markerY + markerRadius
                )
            )
        }
    }
}

private fun findActiveFastScrollSection(
    sections: List<FastScrollSection>,
    firstVisibleItemIndex: Int
): FastScrollSection? {
    if (sections.isEmpty()) return null
    var low = 0
    var high = sections.lastIndex
    var candidate = -1
    while (low <= high) {
        val middle = (low + high) ushr 1
        if (sections[middle].itemIndex <= firstVisibleItemIndex) {
            candidate = middle
            low = middle + 1
        } else {
            high = middle - 1
        }
    }
    return if (candidate >= 0) sections[candidate] else sections.firstOrNull()
}


@Composable
internal fun HomeFastScrollbar(
    listState: androidx.compose.foundation.lazy.LazyListState,
    topContentPadding: Dp,
    bottomContentPadding: Dp,
    thumbColor: Color,
    sections: List<FastScrollSection> = emptyList(),
    previewSections: List<FastScrollSection> = sections
) {
    val scope = rememberCoroutineScope()
    var dragging by remember { mutableStateOf(false) }
    var scrollbarVisible by remember { mutableStateOf(false) }
    var normalScrollPillVisible by remember(listState) { mutableStateOf(false) }
    val density = androidx.compose.ui.platform.LocalDensity.current


    // Show the scrollbar immediately when scrolling starts. Keep it visible
    // through short fling gaps, then hide it after the existing idle delay.
    LaunchedEffect(dragging, listState) {
        if (dragging) {
            scrollbarVisible = true
            return@LaunchedEffect
        }
        snapshotFlow { listState.isScrollInProgress }
            .distinctUntilChanged()
            .collectLatest { scrolling ->
                if (scrolling) {
                    scrollbarVisible = true
                } else {
                    delay(650)
                    if (!dragging && !listState.isScrollInProgress) {
                        scrollbarVisible = false
                    }
                }
            }
    }

    // The sort-value pill is a fast-scroll affordance, not a normal-scroll
    // indicator. Keep it hidden during touch scrolling and show it only while the
    // user is actively dragging the scrollbar thumb.
    LaunchedEffect(dragging) {
        normalScrollPillVisible = dragging
    }

    val scrollbarAlpha by animateFloatAsState(
        targetValue = if (scrollbarVisible) 1f else 0f,
        animationSpec = tween(durationMillis = if (scrollbarVisible) 0 else 180),
        label = "fast scrollbar visibility"
    )
    // The large highlighted dot belongs to the active Group by section.
    // The pill independently follows the active media row's selected sort value.
    val activeGroupSection by remember(listState, sections) {
        derivedStateOf {
            findActiveFastScrollSection(sections, listState.firstVisibleItemIndex)
        }
    }
    val activeSortPreviewSection by remember(listState, previewSections) {
        derivedStateOf {
            findActiveFastScrollSection(previewSections, listState.firstVisibleItemIndex)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(top = topContentPadding, bottom = bottomContentPadding)
    ) {
        // The interaction rail remains narrow, but the floating section label is a
        // sibling in this full-width parent so it can measure to the width of its text.
        var viewportHeightPx by remember { mutableFloatStateOf(0f) }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .onSizeChanged { size -> viewportHeightPx = size.height.toFloat() }
        ) {
            // Only discrete layout values feed this geometry cache. Scroll-offset changes are
            // kept out of composition and consumed as a scalar by the drawing callback.
            var scrollbarGeometry by remember(listState) {
                mutableStateOf(FastScrollbarGeometry())
            }
            val currentScrollbarGeometry by rememberUpdatedState(scrollbarGeometry)
            LaunchedEffect(listState, viewportHeightPx, density.density) {
                // Visible-item count and first-row height can fluctuate as partially clipped
                // variable-height rows cross the viewport. Do not feed those pixel-by-pixel
                // layout changes, or top/bottom edge transitions, back into thumb dimensions.
                // Re-measure only when the backing LazyColumn item count changes.
                snapshotFlow {
                    listState.layoutInfo.totalItemsCount
                }.distinctUntilChanged().collect {
                    val layout = listState.layoutInfo
                    val visible = layout.visibleItemsInfo
                    val snapshot = FastScrollbarLayoutSnapshot(
                        totalItemsCount = layout.totalItemsCount,
                        visibleItemsCount = visible.size,
                        firstVisibleItemSizePx = visible.firstOrNull()?.size ?: 1,
                        canScroll = listState.canScrollBackward || listState.canScrollForward
                    )
                    scrollbarGeometry = calculateFastScrollbarGeometry(
                        snapshot = snapshot,
                        viewportHeightPx = viewportHeightPx,
                        density = density.density
                    )
                }
            }

            // Do not recalculate/redraw thumb geometry for every one-pixel scroll delta.
            // Conflate raw LazyList positions and calculate only once per display frame. This
            // adapts to 60/90/120 Hz displays while leaving the LazyColumn frame-synchronous.
            val scrollbarMetricsState = remember(listState) {
                mutableStateOf(FastScrollbarMetrics())
            }
            // Synchronous draw/layer-phase thumb position while dragging so the thumb
            // tracks finger movement 1:1 without waiting for LazyListState round-trips.
            val dragThumbTopState = remember(listState) {
                mutableFloatStateOf(Float.NaN)
            }
            LaunchedEffect(listState) {
                // Geometry and scroll position share one frame-coalesced stream. Updating
                // cached layout geometry no longer cancels/restarts the scroll collector,
                // which previously caused a one-frame thumb reset at row boundaries.
                snapshotFlow {
                    Triple(
                        scrollbarGeometry,
                        listState.firstVisibleItemIndex,
                        listState.firstVisibleItemScrollOffset
                    )
                }.conflate().collect { (geometry, index, offset) ->
                    withFrameNanos { }
                    scrollbarMetricsState.value = fastScrollbarMetrics(geometry, index, offset)
                }
            }

            val thumbCenterX = remember(density) { with(density) { 32.dp.toPx() } }
            val markerRadiusPx = remember(density) { with(density) { 1.6.dp.toPx() } }
            val activeMarkerRadiusPx = remember(density) { with(density) { 2.25.dp.toPx() } }
            val markerPath = remember(
                sections,
                scrollbarGeometry.totalItemsCount,
                scrollbarGeometry.maxIndex,
                scrollbarGeometry.thumbHeightPx,
                scrollbarGeometry.maxThumbTravelPx,
                scrollbarGeometry.canScroll,
                thumbCenterX,
                markerRadiusPx
            ) {
                buildFastScrollbarMarkerPath(
                    sections = sections,
                    geometry = scrollbarGeometry,
                    markerCenterX = thumbCenterX,
                    markerRadius = markerRadiusPx
                )
            }

            Box(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight()
                    .width(36.dp)
            ) {
                Canvas(
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer { alpha = scrollbarAlpha }
                ) {
                    val geometry = scrollbarGeometry
                    val metrics = scrollbarMetricsState.value
                    if (!metrics.canScroll || geometry.totalItemsCount <= 0) return@Canvas

                    // Group dots stay on the scrollbar's centerline; the active group is
                    // emphasized separately. Neither indicator affects thumb drag behavior.
                    drawPath(markerPath, thumbColor.copy(alpha = 0.58f))
                    val activeGroup = activeGroupSection
                    if (
                        activeGroup != null &&
                        activeGroup.itemIndex in 0 until geometry.totalItemsCount
                    ) {
                        val activeMarkerTop = (
                            activeGroup.itemIndex.toFloat() / geometry.maxIndex
                        ).coerceIn(0f, 1f) * geometry.maxThumbTravelPx
                        val activeMarkerY = (
                            activeMarkerTop + geometry.thumbHeightPx / 2f
                        ).coerceIn(0f, size.height)
                        drawCircle(
                            color = thumbColor.copy(alpha = 0.98f),
                            radius = activeMarkerRadiusPx,
                            center = Offset(thumbCenterX, activeMarkerY)
                        )
                    }

                    val thumbHeight = metrics.thumbHeightPx.coerceAtMost(size.height)
                    val thumbWidth = FAST_SCROLLBAR_THUMB_WIDTH_DP.dp.toPx()
                    val liveDragTop = dragThumbTopState.floatValue
                    val effectiveThumbTop = if (!liveDragTop.isNaN()) liveDragTop else metrics.thumbTopPx
                    val thumbTop = effectiveThumbTop.coerceIn(0f, size.height - thumbHeight)
                    drawRoundRect(
                        color = thumbColor.copy(alpha = if (dragging) 1f else 0.92f),
                        topLeft = Offset(calculateFastScrollbarThumbLeftPx(thumbCenterX, thumbWidth), thumbTop),
                        size = androidx.compose.ui.geometry.Size(thumbWidth, thumbHeight),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(thumbWidth / 2f)
                    )
                }

                // This is the only pointer-input node: its hitbox follows the thumb,
                // not the full-height rail. Empty rail space remains transparent to touches.
                // Read thumbHeightPx from scrollbarGeometry (layout-boundary state) instead of
                // per-frame scrollbarMetricsState so scrolling never recomposes this Box.
                val thumbHeightDp = remember(scrollbarGeometry.thumbHeightPx, density) {
                    with(density) { scrollbarGeometry.thumbHeightPx.coerceAtLeast(0f).toDp() }
                }
                val currentViewportHeightPx by rememberUpdatedState(viewportHeightPx)
                val currentScrollbarVisible by rememberUpdatedState(scrollbarVisible)
                val thumbCoordinatesRef = remember(listState) {
                    java.util.concurrent.atomic.AtomicReference<LayoutCoordinates?>(null)
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .graphicsLayer {
                            val liveDragTop = dragThumbTopState.floatValue
                            translationY = if (!liveDragTop.isNaN()) {
                                liveDragTop
                            } else {
                                scrollbarMetricsState.value.thumbTopPx
                            }
                        }
                        .fillMaxWidth()
                        .height(thumbHeightDp)
                        .onGloballyPositioned { thumbCoordinatesRef.set(it) }
                        .pointerInput(listState) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                if (!currentScrollbarVisible && !dragging) {
                                    return@awaitEachGesture
                                }
                                val initialMetrics = scrollbarMetricsState.value
                                if (!initialMetrics.canScroll || initialMetrics.thumbHeightPx <= 0f) {
                                    return@awaitEachGesture
                                }

                                // Capture the finger's window-space Y at touch-down. Because
                                // localToWindow() uses the exact same committed graphicsLayer
                                // matrix that produced change.position, the layer translation
                                // cancels out and never drifts when frames are busy.
                                val grabOffsetPx = down.position.y
                                val downWindowY = thumbCoordinatesRef.get()
                                    ?.takeIf { it.isAttached }
                                    ?.localToWindow(down.position)
                                    ?.y
                                val dragStart = awaitVerticalTouchSlopOrCancellation(down.id) { change, _ ->
                                    change.consume()
                                }

                                if (dragStart != null) {
                                    dragging = true
                                    val dragStartThumbTop = initialMetrics.thumbTopPx
                                    var currentThumbTop = dragStartThumbTop

                                    // Jump directly via scrollToItem(index, offsetPx) in O(1)
                                    // instead of scrollBy(), which walks and measures every
                                    // skipped row on the main thread during fast drags.
                                    val scrollTargets = Channel<FastScrollbarDragTarget>(Channel.CONFLATED)
                                    val scrollJob = scope.launch {
                                        var lastTarget: FastScrollbarDragTarget? = null
                                        for (target in scrollTargets) {
                                            if (target != lastTarget) {
                                                lastTarget = target
                                                listState.scrollToItem(target.itemIndex, target.scrollOffsetPx)
                                            }
                                        }
                                    }

                                    fun updateDragPosition(position: Offset) {
                                        val geometry = currentScrollbarGeometry
                                        val totalItems = geometry.totalItemsCount
                                        val visibleCount = geometry.visibleItemsCount
                                        val trackHeight = currentViewportHeightPx
                                        if (
                                            totalItems > visibleCount &&
                                            visibleCount > 0 &&
                                            trackHeight > 0f
                                        ) {
                                            val thumbHeight = geometry.thumbHeightPx
                                                .coerceAtMost(trackHeight).coerceAtLeast(1f)
                                            val maxThumbTravel =
                                                (trackHeight - thumbHeight).coerceAtLeast(1f)

                                            val currentWindowY = thumbCoordinatesRef.get()
                                                ?.takeIf { it.isAttached }
                                                ?.localToWindow(position)
                                                ?.y
                                            val desiredThumbTop = if (downWindowY != null && currentWindowY != null) {
                                                (dragStartThumbTop + (currentWindowY - downWindowY))
                                                    .coerceIn(0f, maxThumbTravel)
                                            } else {
                                                val pointerYInTrack = currentThumbTop + position.y
                                                (pointerYInTrack - grabOffsetPx)
                                                    .coerceIn(0f, maxThumbTravel)
                                            }
                                            currentThumbTop = desiredThumbTop
                                            dragThumbTopState.floatValue = desiredThumbTop

                                            val target = calculateFastScrollbarDragTarget(
                                                thumbTopPx = desiredThumbTop,
                                                maxThumbTravelPx = maxThumbTravel,
                                                maxIndex = geometry.maxIndex,
                                                itemSizePx = geometry.firstVisibleItemSizePx,
                                                maxValidIndex = (totalItems - 1).coerceAtLeast(0)
                                            )
                                            scrollTargets.trySend(target)
                                        }
                                    }

                                    var deferScrollCleanup = false
                                    try {
                                        // Apply the touch-slop displacement immediately so the
                                        // thumb snaps right under the finger on drag start.
                                        updateDragPosition(dragStart.position)

                                        verticalDrag(down.id) { change ->
                                            change.consume()
                                            updateDragPosition(change.position)
                                        }

                                        scrollTargets.close()
                                        deferScrollCleanup = true
                                        scope.launch {
                                            // Let the worker drain the final finger-position target before
                                            // restoring the thumb to its LazyList-derived position.
                                            scrollJob.join()
                                            val settledGeometry = currentScrollbarGeometry
                                            scrollbarMetricsState.value = fastScrollbarMetrics(
                                                settledGeometry,
                                                listState.firstVisibleItemIndex,
                                                listState.firstVisibleItemScrollOffset
                                            )
                                            dragging = false
                                            dragThumbTopState.floatValue = Float.NaN
                                        }
                                    } finally {
                                        if (!deferScrollCleanup) {
                                            scrollTargets.close()
                                            scrollJob.cancel()
                                            dragging = false
                                            dragThumbTopState.floatValue = Float.NaN
                                        }
                                    }
                                }
                            }
                        }
                ) {
                }
            }
            FastScrollbarPreviewPill(
                visible = dragging || normalScrollPillVisible,
                canScroll = scrollbarGeometry.canScroll,
                activeSectionProvider = { activeSortPreviewSection },
                scrollbarMetricsState = scrollbarMetricsState,
                dragThumbTopState = dragThumbTopState,
                viewportHeightPx = viewportHeightPx,
                pillAlphaProvider = { scrollbarAlpha }
            )
        }
    }
}

/**
 * Grid counterpart to [HomeFastScrollbar]. It reuses the same thumb geometry and
 * idle visibility policy while accounting for multiple cells in each visible row.
 */
@Composable
internal fun HomeFastGridScrollbar(
    gridState: LazyGridState,
    thumbColor: Color,
    sections: List<FastScrollSection> = emptyList(),
    previewSections: List<FastScrollSection> = sections
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current

    var dragging by remember(gridState) { mutableStateOf(false) }
    var scrollbarVisible by remember(gridState) { mutableStateOf(false) }
    var viewportHeightPx by remember(gridState) { mutableFloatStateOf(0f) }

    LaunchedEffect(gridState, dragging) {
        if (dragging) {
            scrollbarVisible = true
            return@LaunchedEffect
        }
        snapshotFlow { gridState.isScrollInProgress }
            .distinctUntilChanged()
            .collectLatest { scrolling ->
                if (scrolling) {
                    scrollbarVisible = true
                } else {
                    delay(650)
                    if (!dragging && !gridState.isScrollInProgress) {
                        scrollbarVisible = false
                    }
                }
            }
    }

    var scrollbarGeometry by remember(gridState) {
        mutableStateOf(FastScrollbarGeometry())
    }
    var estimatedGridColumns by remember(gridState) { mutableIntStateOf(1) }
    val currentScrollbarGeometry by rememberUpdatedState(scrollbarGeometry)

    LaunchedEffect(gridState, viewportHeightPx, density.density) {
        // Re-measure only when the backing grid item count or initial visibility changes,
        // avoiding per-frame geometry churn and recompositions while scrolling.
        snapshotFlow {
            val layout = gridState.layoutInfo
            layout.totalItemsCount to layout.visibleItemsInfo.isNotEmpty()
        }.distinctUntilChanged().collect {
            val layout = gridState.layoutInfo
            val visible = layout.visibleItemsInfo
            var maxRowCount = 0
            var currentRowY = Int.MIN_VALUE
            var currentRowCount = 0
            for (i in visible.indices) {
                val itemY = visible[i].offset.y
                if (itemY == currentRowY) {
                    currentRowCount++
                } else {
                    if (currentRowCount > maxRowCount) maxRowCount = currentRowCount
                    currentRowY = itemY
                    currentRowCount = 1
                }
            }
            if (currentRowCount > maxRowCount) maxRowCount = currentRowCount
            val estimatedColumns = maxRowCount.coerceIn(1, 6)
            val snapshot = FastScrollbarLayoutSnapshot(
                totalItemsCount = layout.totalItemsCount,
                visibleItemsCount = visible.size,
                // Grid indices advance by cells, but the scroll offset advances by rows.
                // This shared geometry uses one logical index unit per cell.
                firstVisibleItemSizePx = (
                    (visible.firstOrNull()?.size?.height ?: 1).toFloat() / estimatedColumns
                ).roundToInt().coerceAtLeast(1),
                canScroll = gridState.canScrollBackward || gridState.canScrollForward
            )
            estimatedGridColumns = estimatedColumns
            scrollbarGeometry = calculateFastScrollbarGeometry(
                snapshot = snapshot,
                viewportHeightPx = viewportHeightPx,
                density = density.density
            )
        }
    }

    val scrollbarMetricsState = remember(gridState) {
        mutableStateOf(FastScrollbarMetrics())
    }
    val dragThumbTopState = remember(gridState) { mutableFloatStateOf(Float.NaN) }
    LaunchedEffect(gridState) {
        snapshotFlow {
            Triple(
                scrollbarGeometry,
                gridState.firstVisibleItemIndex,
                gridState.firstVisibleItemScrollOffset
            )
        }.conflate().collect { (geometry, index, offset) ->
            withFrameNanos { }
            scrollbarMetricsState.value = fastScrollbarMetrics(geometry, index, offset)
        }
    }

    val scrollbarAlpha by animateFloatAsState(
        targetValue = if (scrollbarVisible) 1f else 0f,
        animationSpec = tween(durationMillis = if (scrollbarVisible) 0 else 180),
        label = "grid fast scrollbar visibility"
    )
    val activeGroupSection by remember(gridState, sections) {
        derivedStateOf {
            findActiveFastScrollSection(sections, gridState.firstVisibleItemIndex)
        }
    }
    val activePreviewSection by remember(gridState, previewSections) {
        derivedStateOf {
            findActiveFastScrollSection(previewSections, gridState.firstVisibleItemIndex)
        }
    }
    val thumbCenterX = remember(density) { with(density) { 32.dp.toPx() } }
    val markerRadiusPx = remember(density) { with(density) { 1.6.dp.toPx() } }
    val activeMarkerRadiusPx = remember(density) { with(density) { 2.25.dp.toPx() } }
    val markerPath = remember(
        sections,
        scrollbarGeometry.totalItemsCount,
        scrollbarGeometry.maxIndex,
        scrollbarGeometry.thumbHeightPx,
        scrollbarGeometry.maxThumbTravelPx,
        scrollbarGeometry.canScroll,
        thumbCenterX,
        markerRadiusPx
    ) {
        buildFastScrollbarMarkerPath(
            sections = sections,
            geometry = scrollbarGeometry,
            markerCenterX = thumbCenterX,
            markerRadius = markerRadiusPx
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { viewportHeightPx = it.height.toFloat() }
    ) {
        Canvas(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight()
                .width(36.dp)
                .graphicsLayer { alpha = scrollbarAlpha }
        ) {
            val geometry = scrollbarGeometry
            val metrics = scrollbarMetricsState.value
            if (!metrics.canScroll || geometry.totalItemsCount <= 0) return@Canvas

            drawPath(markerPath, thumbColor.copy(alpha = 0.58f))
            val activeGroup = activeGroupSection
            if (
                activeGroup != null &&
                activeGroup.itemIndex in 0 until geometry.totalItemsCount
            ) {
                val activeMarkerTop = (
                    activeGroup.itemIndex.toFloat() / geometry.maxIndex
                ).coerceIn(0f, 1f) * geometry.maxThumbTravelPx
                val activeMarkerY = (
                    activeMarkerTop + geometry.thumbHeightPx / 2f
                ).coerceIn(0f, size.height)
                drawCircle(
                    color = thumbColor.copy(alpha = 0.98f),
                    radius = activeMarkerRadiusPx,
                    center = Offset(thumbCenterX, activeMarkerY)
                )
            }

            val thumbHeight = metrics.thumbHeightPx.coerceAtMost(size.height)
            val thumbWidth = FAST_SCROLLBAR_THUMB_WIDTH_DP.dp.toPx()
            val liveDragTop = dragThumbTopState.floatValue
            val thumbTop = (if (!liveDragTop.isNaN()) liveDragTop else metrics.thumbTopPx)
                .coerceIn(0f, (size.height - thumbHeight).coerceAtLeast(0f))
            drawRoundRect(
                color = thumbColor.copy(alpha = if (dragging) 1f else 0.92f),
                topLeft = Offset(calculateFastScrollbarThumbLeftPx(thumbCenterX, thumbWidth), thumbTop),
                size = androidx.compose.ui.geometry.Size(thumbWidth, thumbHeight),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(thumbWidth / 2f)
            )
        }

        val thumbHeightDp = remember(scrollbarGeometry.thumbHeightPx, density) {
            with(density) { scrollbarGeometry.thumbHeightPx.coerceAtLeast(0f).toDp() }
        }
        val currentViewportHeightPx by rememberUpdatedState(viewportHeightPx)
        val currentEstimatedGridColumns by rememberUpdatedState(estimatedGridColumns)
        val thumbCoordinatesRef = remember(gridState) {
            java.util.concurrent.atomic.AtomicReference<LayoutCoordinates?>(null)
        }
        if (scrollbarVisible && scrollbarGeometry.canScroll && thumbHeightDp > 0.dp) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .graphicsLayer {
                        val liveDragTop = dragThumbTopState.floatValue
                        translationY = if (!liveDragTop.isNaN()) {
                            liveDragTop
                        } else {
                            scrollbarMetricsState.value.thumbTopPx
                        }
                        alpha = scrollbarAlpha
                    }
                    .width(36.dp)
                    .height(thumbHeightDp)
                    .onGloballyPositioned { thumbCoordinatesRef.set(it) }
                    .pointerInput(gridState) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val initialMetrics = scrollbarMetricsState.value
                            if (!initialMetrics.canScroll || initialMetrics.thumbHeightPx <= 0f) {
                                return@awaitEachGesture
                            }
                            val grabOffsetPx = down.position.y
                            val downWindowY = thumbCoordinatesRef.get()
                                ?.takeIf { it.isAttached }
                                ?.localToWindow(down.position)
                                ?.y
                            val dragStart = awaitVerticalTouchSlopOrCancellation(down.id) { change, _ ->
                                change.consume()
                            }
                            if (dragStart != null) {
                                dragging = true
                                val dragStartThumbTop = initialMetrics.thumbTopPx
                                var currentThumbTop = dragStartThumbTop

                                // Jump directly via scrollToItem(index, offsetPx) in O(1)
                                // instead of scrollBy(), which walks and measures every
                                // skipped row on the main thread during fast drags.
                                val scrollTargets = Channel<FastScrollbarDragTarget>(Channel.CONFLATED)
                                val scrollJob = scope.launch {
                                    var lastTarget: FastScrollbarDragTarget? = null
                                    for (target in scrollTargets) {
                                        if (target != lastTarget) {
                                            lastTarget = target
                                            gridState.scrollToItem(target.itemIndex, target.scrollOffsetPx)
                                        }
                                    }
                                }

                                fun updateDragPosition(position: Offset) {
                                    val geometry = currentScrollbarGeometry
                                    val trackHeight = currentViewportHeightPx
                                    if (
                                        geometry.totalItemsCount > geometry.visibleItemsCount &&
                                        geometry.visibleItemsCount > 0 &&
                                        trackHeight > 0f
                                    ) {
                                        val thumbHeight = geometry.thumbHeightPx
                                            .coerceAtMost(trackHeight).coerceAtLeast(1f)
                                        val maxThumbTravel =
                                            (trackHeight - thumbHeight).coerceAtLeast(1f)
                                        val currentWindowY = thumbCoordinatesRef.get()
                                            ?.takeIf { it.isAttached }
                                            ?.localToWindow(position)
                                            ?.y
                                        val desiredThumbTop = if (downWindowY != null && currentWindowY != null) {
                                            (dragStartThumbTop + (currentWindowY - downWindowY))
                                                .coerceIn(0f, maxThumbTravel)
                                        } else {
                                            val pointerYInTrack = currentThumbTop + position.y
                                            (pointerYInTrack - grabOffsetPx)
                                                .coerceIn(0f, maxThumbTravel)
                                        }
                                        currentThumbTop = desiredThumbTop
                                        dragThumbTopState.floatValue = desiredThumbTop

                                        val target = calculateFastScrollbarDragTarget(
                                            thumbTopPx = desiredThumbTop,
                                            maxThumbTravelPx = maxThumbTravel,
                                            maxIndex = geometry.maxIndex,
                                            itemSizePx = geometry.firstVisibleItemSizePx,
                                            maxValidIndex = (geometry.totalItemsCount - 1).coerceAtLeast(0),
                                            columns = currentEstimatedGridColumns
                                        )
                                        scrollTargets.trySend(target)
                                    }
                                }

                                var deferScrollCleanup = false
                                try {
                                    updateDragPosition(dragStart.position)

                                    verticalDrag(down.id) { change ->
                                        change.consume()
                                        updateDragPosition(change.position)
                                    }

                                    // Drain the final finger-position target outside the restricted
                                    // pointer-gesture coroutine before restoring the thumb metrics.
                                    scrollTargets.close()
                                    deferScrollCleanup = true
                                    scope.launch {
                                        scrollJob.join()
                                        scrollbarMetricsState.value = fastScrollbarMetrics(
                                            currentScrollbarGeometry,
                                            gridState.firstVisibleItemIndex,
                                            gridState.firstVisibleItemScrollOffset
                                        )
                                        dragging = false
                                        dragThumbTopState.floatValue = Float.NaN
                                    }
                                } finally {
                                    if (!deferScrollCleanup) {
                                        scrollTargets.close()
                                        scrollJob.cancel()
                                        dragging = false
                                        dragThumbTopState.floatValue = Float.NaN
                                    }
                                }
                            }
                        }
                    }
            ) {
                // Keep the hit target wider than the visible 5 dp thumb.
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .width(5.dp)
                        .fillMaxHeight()
                        .background(thumbColor.copy(alpha = 0.001f), RoundedCornerShape(3.dp))
                )
            }
        }

        FastScrollbarPreviewPill(
            visible = dragging,
            canScroll = scrollbarGeometry.canScroll,
            activeSectionProvider = { activePreviewSection },
            scrollbarMetricsState = scrollbarMetricsState,
            dragThumbTopState = dragThumbTopState,
            viewportHeightPx = viewportHeightPx,
            pillAlphaProvider = { scrollbarAlpha }
        )
    }
}


/**
 * Staggered-grid counterpart to [HomeFastGridScrollbar] for True Mosaic mode.
 */
@Composable
internal fun HomeFastStaggeredGridScrollbar(
    staggeredGridState: LazyStaggeredGridState,
    columns: Int,
    thumbColor: Color,
    topContentPadding: Dp = 0.dp,
    bottomContentPadding: Dp = 0.dp,
    sections: List<FastScrollSection> = emptyList(),
    previewSections: List<FastScrollSection> = sections
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val laneCount = columns.coerceIn(1, 6)

    var dragging by remember(staggeredGridState) { mutableStateOf(false) }
    var scrollbarVisible by remember(staggeredGridState) { mutableStateOf(false) }
    var viewportHeightPx by remember(staggeredGridState) { mutableFloatStateOf(0f) }

    LaunchedEffect(staggeredGridState, dragging) {
        if (dragging) {
            scrollbarVisible = true
            return@LaunchedEffect
        }
        snapshotFlow { staggeredGridState.isScrollInProgress }
            .distinctUntilChanged()
            .collectLatest { scrolling ->
                if (scrolling) {
                    scrollbarVisible = true
                } else {
                    delay(650)
                    if (!dragging && !staggeredGridState.isScrollInProgress) {
                        scrollbarVisible = false
                    }
                }
            }
    }

    var scrollbarGeometry by remember(staggeredGridState) {
        mutableStateOf(FastScrollbarGeometry())
    }
    val currentScrollbarGeometry by rememberUpdatedState(scrollbarGeometry)
    val currentLaneCount by rememberUpdatedState(laneCount)

    LaunchedEffect(staggeredGridState, laneCount, viewportHeightPx, density.density) {
        snapshotFlow {
            val layout = staggeredGridState.layoutInfo
            layout.totalItemsCount to layout.visibleItemsInfo.isNotEmpty()
        }.distinctUntilChanged().collect {
            val layout = staggeredGridState.layoutInfo
            val visible = layout.visibleItemsInfo
            val avgHeight = if (visible.isNotEmpty()) {
                visible.sumOf { it.size.height } / visible.size
            } else {
                1
            }
            val snapshot = FastScrollbarLayoutSnapshot(
                totalItemsCount = layout.totalItemsCount,
                visibleItemsCount = visible.size,
                firstVisibleItemSizePx = (avgHeight.toFloat() / laneCount).roundToInt().coerceAtLeast(1),
                canScroll = staggeredGridState.canScrollBackward || staggeredGridState.canScrollForward
            )
            scrollbarGeometry = calculateFastScrollbarGeometry(
                snapshot = snapshot,
                viewportHeightPx = viewportHeightPx,
                density = density.density
            )
        }
    }

    val scrollbarMetricsState = remember(staggeredGridState) {
        mutableStateOf(FastScrollbarMetrics())
    }
    val dragThumbTopState = remember(staggeredGridState) { mutableFloatStateOf(Float.NaN) }
    LaunchedEffect(staggeredGridState) {
        snapshotFlow {
            Triple(
                scrollbarGeometry,
                staggeredGridState.firstVisibleItemIndex,
                staggeredGridState.firstVisibleItemScrollOffset
            )
        }.conflate().collect { (geometry, index, offset) ->
            withFrameNanos { }
            scrollbarMetricsState.value = fastScrollbarMetrics(geometry, index, offset)
        }
    }

    val scrollbarAlpha by animateFloatAsState(
        targetValue = if (scrollbarVisible) 1f else 0f,
        animationSpec = tween(durationMillis = if (scrollbarVisible) 0 else 180),
        label = "staggered grid fast scrollbar visibility"
    )
    val activeGroupSection by remember(staggeredGridState, sections) {
        derivedStateOf {
            findActiveFastScrollSection(sections, staggeredGridState.firstVisibleItemIndex)
        }
    }
    val activePreviewSection by remember(staggeredGridState, previewSections) {
        derivedStateOf {
            findActiveFastScrollSection(previewSections, staggeredGridState.firstVisibleItemIndex)
        }
    }
    val thumbCenterX = remember(density) { with(density) { 32.dp.toPx() } }
    val markerRadiusPx = remember(density) { with(density) { 1.6.dp.toPx() } }
    val activeMarkerRadiusPx = remember(density) { with(density) { 2.25.dp.toPx() } }
    val markerPath = remember(
        sections,
        scrollbarGeometry.totalItemsCount,
        scrollbarGeometry.maxIndex,
        scrollbarGeometry.thumbHeightPx,
        scrollbarGeometry.maxThumbTravelPx,
        scrollbarGeometry.canScroll,
        thumbCenterX,
        markerRadiusPx
    ) {
        buildFastScrollbarMarkerPath(
            sections = sections,
            geometry = scrollbarGeometry,
            markerCenterX = thumbCenterX,
            markerRadius = markerRadiusPx
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(top = topContentPadding, bottom = bottomContentPadding)
            .onSizeChanged { viewportHeightPx = it.height.toFloat() }
    ) {
        Canvas(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight()
                .width(36.dp)
                .graphicsLayer { alpha = scrollbarAlpha }
        ) {
            val geometry = scrollbarGeometry
            val metrics = scrollbarMetricsState.value
            if (!metrics.canScroll || geometry.totalItemsCount <= 0) return@Canvas

            drawPath(markerPath, thumbColor.copy(alpha = 0.58f))
            val activeGroup = activeGroupSection
            if (
                activeGroup != null &&
                activeGroup.itemIndex in 0 until geometry.totalItemsCount
            ) {
                val activeMarkerTop = (
                    activeGroup.itemIndex.toFloat() / geometry.maxIndex
                ).coerceIn(0f, 1f) * geometry.maxThumbTravelPx
                val activeMarkerY = (
                    activeMarkerTop + geometry.thumbHeightPx / 2f
                ).coerceIn(0f, size.height)
                drawCircle(
                    color = thumbColor.copy(alpha = 0.98f),
                    radius = activeMarkerRadiusPx,
                    center = Offset(thumbCenterX, activeMarkerY)
                )
            }

            val thumbHeight = metrics.thumbHeightPx.coerceAtMost(size.height)
            val thumbWidth = FAST_SCROLLBAR_THUMB_WIDTH_DP.dp.toPx()
            val liveDragTop = dragThumbTopState.floatValue
            val thumbTop = (if (!liveDragTop.isNaN()) liveDragTop else metrics.thumbTopPx)
                .coerceIn(0f, (size.height - thumbHeight).coerceAtLeast(0f))
            drawRoundRect(
                color = thumbColor.copy(alpha = if (dragging) 1f else 0.92f),
                topLeft = Offset(calculateFastScrollbarThumbLeftPx(thumbCenterX, thumbWidth), thumbTop),
                size = androidx.compose.ui.geometry.Size(thumbWidth, thumbHeight),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(thumbWidth / 2f)
            )
        }

        val thumbHeightDp = remember(scrollbarGeometry.thumbHeightPx, density) {
            with(density) { scrollbarGeometry.thumbHeightPx.coerceAtLeast(0f).toDp() }
        }
        val currentViewportHeightPx by rememberUpdatedState(viewportHeightPx)
        val thumbCoordinatesRef = remember(staggeredGridState) {
            java.util.concurrent.atomic.AtomicReference<LayoutCoordinates?>(null)
        }
        if (scrollbarVisible && scrollbarGeometry.canScroll && thumbHeightDp > 0.dp) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .graphicsLayer {
                        val liveDragTop = dragThumbTopState.floatValue
                        translationY = if (!liveDragTop.isNaN()) {
                            liveDragTop
                        } else {
                            scrollbarMetricsState.value.thumbTopPx
                        }
                        alpha = scrollbarAlpha
                    }
                    .width(36.dp)
                    .height(thumbHeightDp)
                    .onGloballyPositioned { thumbCoordinatesRef.set(it) }
                    .pointerInput(staggeredGridState) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val initialMetrics = scrollbarMetricsState.value
                            if (!initialMetrics.canScroll || initialMetrics.thumbHeightPx <= 0f) {
                                return@awaitEachGesture
                            }
                            val grabOffsetPx = down.position.y
                            val downWindowY = thumbCoordinatesRef.get()
                                ?.takeIf { it.isAttached }
                                ?.localToWindow(down.position)
                                ?.y
                            val dragStart = awaitVerticalTouchSlopOrCancellation(down.id) { change, _ ->
                                change.consume()
                            }
                            if (dragStart != null) {
                                dragging = true
                                val dragStartThumbTop = initialMetrics.thumbTopPx
                                var currentThumbTop = dragStartThumbTop

                                val scrollTargets = Channel<FastScrollbarDragTarget>(Channel.CONFLATED)
                                val scrollJob = scope.launch {
                                    var lastTarget: FastScrollbarDragTarget? = null
                                    for (target in scrollTargets) {
                                        if (target != lastTarget) {
                                            lastTarget = target
                                            staggeredGridState.scrollToItem(target.itemIndex, target.scrollOffsetPx)
                                        }
                                    }
                                }

                                fun updateDragPosition(position: Offset) {
                                    val geometry = currentScrollbarGeometry
                                    val trackHeight = currentViewportHeightPx
                                    if (
                                        geometry.totalItemsCount > geometry.visibleItemsCount &&
                                        geometry.visibleItemsCount > 0 &&
                                        trackHeight > 0f
                                    ) {
                                        val thumbHeight = geometry.thumbHeightPx
                                            .coerceAtMost(trackHeight).coerceAtLeast(1f)
                                        val maxThumbTravel =
                                            (trackHeight - thumbHeight).coerceAtLeast(1f)
                                        val currentWindowY = thumbCoordinatesRef.get()
                                            ?.takeIf { it.isAttached }
                                            ?.localToWindow(position)
                                            ?.y
                                        val desiredThumbTop = if (downWindowY != null && currentWindowY != null) {
                                            (dragStartThumbTop + (currentWindowY - downWindowY))
                                                .coerceIn(0f, maxThumbTravel)
                                        } else {
                                            val pointerYInTrack = currentThumbTop + position.y
                                            (pointerYInTrack - grabOffsetPx)
                                                .coerceIn(0f, maxThumbTravel)
                                        }
                                        currentThumbTop = desiredThumbTop
                                        dragThumbTopState.floatValue = desiredThumbTop

                                        val target = calculateFastScrollbarDragTarget(
                                            thumbTopPx = desiredThumbTop,
                                            maxThumbTravelPx = maxThumbTravel,
                                            maxIndex = geometry.maxIndex,
                                            itemSizePx = geometry.firstVisibleItemSizePx,
                                            maxValidIndex = (geometry.totalItemsCount - 1).coerceAtLeast(0),
                                            columns = currentLaneCount
                                        )
                                        scrollTargets.trySend(target)
                                    }
                                }

                                var deferScrollCleanup = false
                                try {
                                    updateDragPosition(dragStart.position)

                                    verticalDrag(down.id) { change ->
                                        change.consume()
                                        updateDragPosition(change.position)
                                    }

                                    scrollTargets.close()
                                    deferScrollCleanup = true
                                    scope.launch {
                                        scrollJob.join()
                                        scrollbarMetricsState.value = fastScrollbarMetrics(
                                            currentScrollbarGeometry,
                                            staggeredGridState.firstVisibleItemIndex,
                                            staggeredGridState.firstVisibleItemScrollOffset
                                        )
                                        dragging = false
                                        dragThumbTopState.floatValue = Float.NaN
                                    }
                                } finally {
                                    if (!deferScrollCleanup) {
                                        scrollTargets.close()
                                        scrollJob.cancel()
                                        dragging = false
                                        dragThumbTopState.floatValue = Float.NaN
                                    }
                                }
                            }
                        }
                    }
            ) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .width(5.dp)
                        .fillMaxHeight()
                        .background(thumbColor.copy(alpha = 0.001f), RoundedCornerShape(3.dp))
                )
            }
        }

        FastScrollbarPreviewPill(
            visible = dragging,
            canScroll = scrollbarGeometry.canScroll,
            activeSectionProvider = { activePreviewSection },
            scrollbarMetricsState = scrollbarMetricsState,
            dragThumbTopState = dragThumbTopState,
            viewportHeightPx = viewportHeightPx,
            pillAlphaProvider = { scrollbarAlpha }
        )
    }
}

@Composable
private fun BoxScope.FastScrollbarPreviewPill(
    visible: Boolean,
    canScroll: Boolean,
    activeSectionProvider: () -> FastScrollSection?,
    scrollbarMetricsState: State<FastScrollbarMetrics>,
    dragThumbTopState: FloatState,
    viewportHeightPx: Float,
    pillAlphaProvider: () -> Float
) {
    if (!visible || !canScroll) return
    val previewSection = activeSectionProvider() ?: return
    Surface(
        modifier = Modifier
            .align(Alignment.TopEnd)
            .widthIn(min = 112.dp, max = 184.dp)
            .heightIn(min = 42.dp)
            .graphicsLayer {
                val metrics = scrollbarMetricsState.value
                val liveDragTop = dragThumbTopState.floatValue
                val effectiveThumbTop = if (!liveDragTop.isNaN()) {
                    liveDragTop
                } else {
                    metrics.thumbTopPx
                }
                val bubbleHeightPx = 42.dp.toPx()
                val bubbleTopPx = (
                    effectiveThumbTop + metrics.thumbHeightPx / 2f - bubbleHeightPx / 2f
                ).coerceIn(0f, (viewportHeightPx - bubbleHeightPx).coerceAtLeast(0f))
                translationX = -44.dp.toPx()
                translationY = bubbleTopPx
                alpha = pillAlphaProvider()
            },
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shadowElevation = 4.dp
    ) {
        Text(
            text = previewSection.label,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            style = MaterialTheme.typography.labelLarge.copy(
                fontSize = 15.sp,
                lineHeight = 20.sp
            ),
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}


/**
 * Shared geometry for the real mosaic and its loading placeholders.
 * Keeping these calculations in one place prevents the skeleton from drifting away from
 * the actual cells as aspect-ratio rules or row constraints evolve.
 */
internal fun mosaicAspectRatios(
    items: List<MediaItem>,
    isSquare: Boolean,
    rowIndex: Int
): List<Float> = items.mapIndexed { index, item ->
    if (isSquare) {
        1f
    } else if (item.width > 0 && item.height > 0) {
        (item.width.toFloat() / item.height.toFloat()).coerceIn(0.55f, 1.8f)
    } else {
        when ((item.id.hashCode() + rowIndex + index).mod(4)) {
            0 -> 0.72f
            1 -> 0.9f
            2 -> 1.0f
            else -> 1.35f
        }
    }
}

internal fun mosaicRowHeight(
    containerWidth: Dp,
    itemCount: Int,
    aspectRatios: List<Float>
): Dp {
    val totalGap = 4.dp * (itemCount - 1).coerceAtLeast(0)
    val aspectSum = aspectRatios.sum().coerceAtLeast(0.1f)
    return ((containerWidth - totalGap) / aspectSum).coerceIn(72.dp, 220.dp)
}

internal data class TrueMosaicRowGeometry(
    val aspectRatios: List<Float>,
    val rowHeight: Dp,
    val fillWidth: Boolean
)

/**
 * Computes exact aspect-ratio-preserving row geometry for True Mosaic mode.
 * Full rows (and nearly-full final rows) justify edge-to-edge so every tile's rendered
 * width / height equals its true display aspect ratio. Sparse trailing rows stay at the
 * target row height and left-align so single trailing items are never stretched or cropped.
 */
internal fun computeTrueMosaicRowGeometry(
    items: List<MediaItem>,
    containerWidth: Dp,
    columns: Int,
    isLastRowInGroup: Boolean,
    gap: Dp = 4.dp
): TrueMosaicRowGeometry {
    if (items.isEmpty()) {
        return TrueMosaicRowGeometry(emptyList(), 0.dp, fillWidth = false)
    }
    val columnCount = columns.coerceIn(1, 6)
    val aspects = items.map(::trueMediaAspectRatio)
    val aspectSum = aspects.sum().coerceAtLeast(0.1f)
    val totalGap = gap * (items.size - 1).coerceAtLeast(0)
    val availableWidth = (containerWidth - totalGap).coerceAtLeast(48.dp)
    val targetAspectSum = columnCount.toFloat()

    if (columnCount == 1) {
        val maxSingleHeight = (containerWidth * 2.2f).coerceAtLeast(220.dp)
        val height = (availableWidth / aspectSum).coerceIn(72.dp, maxSingleHeight)
        return TrueMosaicRowGeometry(
            aspectRatios = aspects,
            rowHeight = height,
            fillWidth = true
        )
    }

    val shouldFillWidth = !isLastRowInGroup || aspectSum >= targetAspectSum * 0.72f
    val rowHeight = if (shouldFillWidth) {
        (availableWidth / aspectSum).coerceAtLeast(48.dp)
    } else {
        val targetGap = gap * (columnCount - 1).coerceAtLeast(0)
        val targetHeight = ((containerWidth - targetGap).coerceAtLeast(48.dp) / targetAspectSum)
            .coerceAtLeast(64.dp)
        val maxFittingHeight = (availableWidth / aspectSum).coerceAtLeast(48.dp)
        minOf(targetHeight, maxFittingHeight)
    }
    return TrueMosaicRowGeometry(
        aspectRatios = aspects,
        rowHeight = rowHeight,
        fillWidth = shouldFillWidth
    )
}

@Composable
fun HomeGroupHeader(
    group: DayGroup,
    isExpanded: Boolean,
    onToggleExpand: () -> Unit
) {
    val headerInteractionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = headerInteractionSource,
                indication = null,
                role = Role.Button,
                onClick = onToggleExpand
            )
            .semantics {
                stateDescription = if (isExpanded) "Expanded" else "Collapsed"
            }
            // Keep the whole header as the hit target, but inset the visual chevron
            // from the fast-scroll rail, which overlays the rightmost 36 dp.
            .padding(horizontal = 4.dp, vertical = 6.dp)
    ) {
        MiddleEllipsizedText(
            text = group.dayLabel,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f)
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = group.items.size.toString() + (if (group.items.size == 1) " item" else " items"),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1
        )
        Spacer(Modifier.width(8.dp))
        Box(
            modifier = Modifier
                .padding(end = 20.dp)
                .size(36.dp),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = if (isExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(22.dp)
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun rememberSlideSelectionGestureModifier(
    controller: HomeSlideSelectionController,
    gridState: LazyGridState
): Modifier {
    val density = LocalDensity.current
    var gridCoordinates by remember(gridState, controller) {
        mutableStateOf<LayoutCoordinates?>(null)
    }
    val latestGridCoordinates = rememberUpdatedState(gridCoordinates)

    return Modifier
        .onGloballyPositioned { coordinates ->
            gridCoordinates = coordinates
            controller.updateViewport(
                bounds = coordinates.boundsInRoot(),
                edgeZonePx = with(density) { 160.dp.toPx() },
                maxEdgeVelocityPxPerSecond = with(density) { 2_400.dp.toPx() }
            )
        }
        .pointerInput(controller, gridState) {
            coroutineScope {
                awaitEachGesture {
                    val down = awaitFirstDown(
                        requireUnconsumed = false,
                        pass = PointerEventPass.Initial
                    )
                    val startCoordinates = latestGridCoordinates.value
                        ?: return@awaitEachGesture
                    val startPositionInRoot = startCoordinates.localToRoot(down.position)
                    val startItem = controller.itemAt(startPositionInRoot)
                        ?: return@awaitEachGesture

                    val longPress = awaitLongPressOrCancellation(down.id)
                    if (longPress == null) {
                        val upChange = currentEvent.changes.firstOrNull { it.id == down.id }
                        if (upChange != null && !upChange.pressed && !upChange.isConsumed) {
                            val delta = upChange.position - down.position
                            val touchSlop = viewConfiguration.touchSlop
                            val distanceSquared = delta.x * delta.x + delta.y * delta.y
                            if (distanceSquared <= touchSlop * touchSlop) {
                                controller.tap(startItem)
                            }
                        }
                        return@awaitEachGesture
                    }

                    controller.begin(startItem)
                    try {
                        longPress.consume()
                        var pointerPositionInRoot = startCoordinates.localToRoot(longPress.position)
                        controller.selectAt(pointerPositionInRoot)

                        val autoScrollJob = launch {
                            var previousFrameNanos = 0L
                            while (isActive) {
                                val frameNanos = withFrameNanos { it }
                                val previous = previousFrameNanos
                                previousFrameNanos = frameNanos
                                val velocity = controller.edgeScrollVelocity(pointerPositionInRoot)
                                if (previous == 0L || velocity == 0f) continue

                                val frameSeconds = (
                                    (frameNanos - previous).coerceAtLeast(0L) /
                                        1_000_000_000f
                                    ).coerceAtMost(0.05f)
                                val scrollDelta = velocity * frameSeconds
                                if (kotlin.math.abs(scrollDelta) >= 0.25f) {
                                    gridState.scrollBy(scrollDelta)
                                    controller.selectAt(pointerPositionInRoot)
                                }
                            }
                        }

                        try {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                val change = event.changes.firstOrNull { it.id == down.id }
                                    ?: break
                                if (!change.pressed) break
                                if (event.changes.any { it.id != down.id && it.pressed }) break

                                val coordinates = latestGridCoordinates.value ?: break
                                pointerPositionInRoot = coordinates.localToRoot(change.position)
                                change.consume()
                                controller.selectAt(pointerPositionInRoot)
                            }
                        } finally {
                            autoScrollJob.cancel()
                        }
                    } finally {
                        controller.end()
                    }
                }
            }
        }
}


@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun rememberSlideSelectionGestureModifier(
    controller: HomeSlideSelectionController,
    staggeredGridState: LazyStaggeredGridState
): Modifier {
    val density = LocalDensity.current
    var gridCoordinates by remember(staggeredGridState, controller) {
        mutableStateOf<LayoutCoordinates?>(null)
    }
    val latestGridCoordinates = rememberUpdatedState(gridCoordinates)

    return Modifier
        .onGloballyPositioned { coordinates ->
            gridCoordinates = coordinates
            controller.updateViewport(
                bounds = coordinates.boundsInRoot(),
                edgeZonePx = with(density) { 160.dp.toPx() },
                maxEdgeVelocityPxPerSecond = with(density) { 2_400.dp.toPx() }
            )
        }
        .pointerInput(controller, staggeredGridState) {
            coroutineScope {
                awaitEachGesture {
                    val down = awaitFirstDown(
                        requireUnconsumed = false,
                        pass = PointerEventPass.Initial
                    )
                    val startCoordinates = latestGridCoordinates.value
                        ?: return@awaitEachGesture
                    val startPositionInRoot = startCoordinates.localToRoot(down.position)
                    val startItem = controller.itemAt(startPositionInRoot)
                        ?: return@awaitEachGesture

                    val longPress = awaitLongPressOrCancellation(down.id)
                    if (longPress == null) {
                        val upChange = currentEvent.changes.firstOrNull { it.id == down.id }
                        if (upChange != null && !upChange.pressed && !upChange.isConsumed) {
                            val delta = upChange.position - down.position
                            val touchSlop = viewConfiguration.touchSlop
                            val distanceSquared = delta.x * delta.x + delta.y * delta.y
                            if (distanceSquared <= touchSlop * touchSlop) {
                                controller.tap(startItem)
                            }
                        }
                        return@awaitEachGesture
                    }

                    controller.begin(startItem)
                    try {
                        longPress.consume()
                        var pointerPositionInRoot = startCoordinates.localToRoot(longPress.position)
                        controller.selectAt(pointerPositionInRoot)

                        val autoScrollJob = launch {
                            var previousFrameNanos = 0L
                            while (isActive) {
                                val frameNanos = withFrameNanos { it }
                                val previous = previousFrameNanos
                                previousFrameNanos = frameNanos
                                val velocity = controller.edgeScrollVelocity(pointerPositionInRoot)
                                if (previous == 0L || velocity == 0f) continue

                                val frameSeconds = (
                                    (frameNanos - previous).coerceAtLeast(0L) /
                                        1_000_000_000f
                                    ).coerceAtMost(0.05f)
                                val scrollDelta = velocity * frameSeconds
                                if (kotlin.math.abs(scrollDelta) >= 0.25f) {
                                    staggeredGridState.scrollBy(scrollDelta)
                                    controller.selectAt(pointerPositionInRoot)
                                }
                            }
                        }

                        try {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                val change = event.changes.firstOrNull { it.id == down.id }
                                    ?: break
                                if (!change.pressed) break
                                if (event.changes.any { it.id != down.id && it.pressed }) break

                                val coordinates = latestGridCoordinates.value ?: break
                                pointerPositionInRoot = coordinates.localToRoot(change.position)
                                change.consume()
                                controller.selectAt(pointerPositionInRoot)
                            }
                        } finally {
                            autoScrollJob.cancel()
                        }
                    } finally {
                        controller.end()
                    }
                }
            }
        }
}

@Composable
internal fun rememberSlideSelectionTargetModifier(
    item: MediaItem,
    controller: HomeSlideSelectionController?
): Modifier {
    DisposableEffect(item.uri, controller) {
        onDispose { controller?.unregister(item.uri) }
    }
    return if (controller == null) {
        Modifier
    } else {
        Modifier.onGloballyPositioned { coordinates ->
            controller.register(item, coordinates.boundsInRoot())
        }
    }
}

class HomeSlideSelectionController {
    private data class PositionedMedia(
        val item: MediaItem,
        val bounds: Rect? = null,
        val coordinates: LayoutCoordinates? = null
    ) {
        fun resolveBounds(): Rect? =
            bounds ?: coordinates?.takeIf { it.isAttached }?.boundsInRoot()
    }

    private val positionedMedia = linkedMapOf<String, PositionedMedia>()
    private var orderedMedia: List<MediaItem> = emptyList()
    private var orderedIndexByUri: Map<String, Int> = emptyMap()
    private var selectedUris: Set<String> = emptySet()
    private var selectionCallback: ((Set<String>) -> Unit)? = null
    private var tapCallback: (MediaItem) -> Unit = {}
    private var gestureSelection: MutableSet<String>? = null
    private var gestureAnchorUri: String? = null
    private var previousGesturePosition: Offset? = null
    private var viewportBounds: Rect? = null
    private var edgeZonePx: Float = 0f
    private var maxEdgeVelocityPxPerSecond: Float = 0f

    fun updateViewport(
        bounds: Rect,
        edgeZonePx: Float,
        maxEdgeVelocityPxPerSecond: Float
    ) {
        viewportBounds = bounds
        this.edgeZonePx = edgeZonePx.coerceAtLeast(1f)
        this.maxEdgeVelocityPxPerSecond = maxEdgeVelocityPxPerSecond.coerceAtLeast(0f)
    }

    fun itemAt(positionInRoot: Offset): MediaItem? =
        positionedMedia.values.lastOrNull { it.resolveBounds()?.contains(positionInRoot) == true }?.item

    fun edgeScrollVelocity(positionInRoot: Offset): Float {
        val bounds = viewportBounds ?: return 0f
        val zone = edgeZonePx
        if (zone <= 0f || maxEdgeVelocityPxPerSecond <= 0f) return 0f

        val distanceFromTop = positionInRoot.y - bounds.top
        if (distanceFromTop < zone) {
            val intensity = ((zone - distanceFromTop) / zone).coerceIn(0f, 1f)
            return -maxEdgeVelocityPxPerSecond * intensity * intensity
        }

        val distanceFromBottom = bounds.bottom - positionInRoot.y
        if (distanceFromBottom < zone) {
            val intensity = ((zone - distanceFromBottom) / zone).coerceIn(0f, 1f)
            return maxEdgeVelocityPxPerSecond * intensity * intensity
        }

        return 0f
    }

    fun updateSelection(
        selectedUris: Set<String>,
        onSelectionChange: (Set<String>) -> Unit,
        onTap: (MediaItem) -> Unit,
        orderedMedia: List<MediaItem>
    ) {
        this.selectedUris = selectedUris
        selectionCallback = onSelectionChange
        tapCallback = onTap
        if (this.orderedMedia !== orderedMedia) {
            this.orderedMedia = orderedMedia
            orderedIndexByUri = orderedMedia.mapIndexed { index, item -> item.uri to index }.toMap()
        }
    }

    fun tap(item: MediaItem) {
        tapCallback(item)
    }

    fun register(item: MediaItem, bounds: Rect) {
        positionedMedia[item.uri] = PositionedMedia(item = item, bounds = bounds)
    }

    fun registerCoordinates(item: MediaItem, coordinates: LayoutCoordinates) {
        positionedMedia[item.uri] = PositionedMedia(item = item, coordinates = coordinates)
    }

    fun unregister(uri: String) {
        positionedMedia.remove(uri)
    }

    fun begin(item: MediaItem) {
        gestureSelection = selectedUris.toMutableSet()
        gestureAnchorUri = item.uri
        previousGesturePosition = null
        addToGesture(item)
    }

    /**
     * Extend selection from the first touched media to every item through each
     * newly reached media in the current display order. Segment intersection still
     * catches tiles crossed between sparse pointer samples; range selection fills
     * every item between those endpoints, including off-screen items during autoscroll.
     */
    fun selectAt(positionInRoot: Offset) {
        val previous = previousGesturePosition
        val crossedItems = if (previous == null) {
            listOfNotNull(itemAt(positionInRoot))
        } else {
            positionedMedia.values
                .mapNotNull { positioned ->
                    val rect = positioned.resolveBounds() ?: return@mapNotNull null
                    segmentEntryFraction(previous, positionInRoot, rect)
                        ?.let { fraction -> fraction to positioned.item }
                }
                .sortedBy { it.first }
                .map { it.second }
        }
        crossedItems.forEach(::addRangeToGesture)
        itemAt(positionInRoot)?.let(::addRangeToGesture)
        previousGesturePosition = positionInRoot
    }

    fun end() {
        gestureSelection = null
        gestureAnchorUri = null
        previousGesturePosition = null
    }

    private fun addRangeToGesture(item: MediaItem) {
        val selection = gestureSelection ?: return
        val anchorIndex = gestureAnchorUri?.let(orderedIndexByUri::get)
        val targetIndex = orderedIndexByUri[item.uri]
        if (anchorIndex == null || targetIndex == null) {
            addToGesture(item)
            return
        }

        val range = inclusiveSelectionRange(anchorIndex, targetIndex, orderedMedia.size)
            ?: return
        range.forEach { index -> selection.add(orderedMedia[index].uri) }
        publishGestureSelection(selection)
    }

    private fun addToGesture(item: MediaItem) {
        val selection = gestureSelection ?: return
        if (selection.add(item.uri)) publishGestureSelection(selection)
    }

    private fun publishGestureSelection(selection: Set<String>) {
        val updatedSelection = selection.toSet()
        if (updatedSelection != selectedUris) {
            selectedUris = updatedSelection
            selectionCallback?.invoke(updatedSelection)
        }
    }
}

internal fun inclusiveSelectionRange(firstIndex: Int, lastIndex: Int, itemCount: Int): IntRange? {
    if (itemCount <= 0 || firstIndex !in 0 until itemCount || lastIndex !in 0 until itemCount) {
        return null
    }
    return minOf(firstIndex, lastIndex)..maxOf(firstIndex, lastIndex)
}

/**
 * Returns the first fraction along a segment that enters [rect], or null when
 * the segment does not intersect it. Liang-Barsky clipping avoids sampling gaps.
 */
internal fun segmentEntryFraction(
    start: Offset,
    end: Offset,
    rect: Rect
): Float? {
    val dx = end.x - start.x
    val dy = end.y - start.y
    val p = floatArrayOf(-dx, dx, -dy, dy)
    val q = floatArrayOf(
        start.x - rect.left,
        rect.right - start.x,
        start.y - rect.top,
        rect.bottom - start.y
    )

    var entering = 0f
    var leaving = 1f
    for (index in p.indices) {
        val direction = p[index]
        val distance = q[index]
        if (kotlin.math.abs(direction) < 0.0001f) {
            if (distance < 0f) return null
            continue
        }

        val fraction = distance / direction
        if (direction < 0f) {
            if (fraction > leaving) return null
            if (fraction > entering) entering = fraction
        } else {
            if (fraction < entering) return null
            if (fraction < leaving) leaving = fraction
        }
    }

    return entering.takeIf { entering <= leaving && leaving >= 0f && entering <= 1f }
}

@Composable
fun JustifiedMosaicRow(
    items: List<MediaItem>,
    containerWidth: Dp,
    rowIndex: Int,
    isSquare: Boolean,
    selectedUris: Set<String> = emptySet(),
    dragSelectionController: HomeSlideSelectionController? = null,
    onLongPress: (MediaItem) -> Unit = {},
    onToggleSelection: (MediaItem) -> Unit = {},
    onOpen: (MediaItem) -> Unit
) {
    if (items.isEmpty()) return

    val aspects = remember(items, isSquare, rowIndex) {
        mosaicAspectRatios(items, isSquare, rowIndex)
    }
    val gap = 4.dp
    val rowHeight = remember(containerWidth, items.size, aspects) {
        mosaicRowHeight(containerWidth, items.size, aspects)
    }

    val thumbnailSizePx = when {
        items.size >= 4 -> 256
        items.size == 3 -> 360
        else -> ThumbnailUtils.THUMBNAIL_DIMENSION
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(gap)
    ) {
        items.forEachIndexed { index, item ->
            MosaicMediaItem(
                item = item,
                modifier = Modifier
                    .weight(aspects[index])
                    .height(rowHeight),
                selected = item.uri in selectedUris,
                thumbnailSizePx = thumbnailSizePx,
                dragSelectionController = dragSelectionController,
                onLongPress = { onLongPress(item) },
                onToggleSelection = { onToggleSelection(item) },
                onOpen = onOpen
            )
        }
    }
}

@Composable
fun TrueMosaicRow(
    items: List<MediaItem>,
    containerWidth: Dp,
    columns: Int,
    isLastRowInGroup: Boolean,
    selectedUris: Set<String> = emptySet(),
    dragSelectionController: HomeSlideSelectionController? = null,
    onLongPress: (MediaItem) -> Unit = {},
    onToggleSelection: (MediaItem) -> Unit = {},
    onOpen: (MediaItem) -> Unit
) {
    if (items.isEmpty()) return

    val gap = 4.dp
    val geometry = remember(items, containerWidth, columns, isLastRowInGroup) {
        computeTrueMosaicRowGeometry(
            items = items,
            containerWidth = containerWidth,
            columns = columns,
            isLastRowInGroup = isLastRowInGroup,
            gap = gap
        )
    }

    val thumbnailSizePx = when {
        items.size >= 4 -> 256
        items.size == 3 -> 360
        else -> ThumbnailUtils.THUMBNAIL_DIMENSION
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(gap)
    ) {
        items.forEachIndexed { index, item ->
            val aspect = geometry.aspectRatios[index]
            val itemModifier = if (geometry.fillWidth) {
                Modifier
                    .weight(aspect)
                    .height(geometry.rowHeight)
            } else {
                Modifier
                    .width(geometry.rowHeight * aspect)
                    .height(geometry.rowHeight)
            }
            MosaicMediaItem(
                item = item,
                modifier = itemModifier,
                selected = item.uri in selectedUris,
                thumbnailSizePx = thumbnailSizePx,
                dragSelectionController = dragSelectionController,
                onLongPress = { onLongPress(item) },
                onToggleSelection = { onToggleSelection(item) },
                onOpen = onOpen
            )
        }
    }
}

private val MosaicTileShape = RoundedCornerShape(10.dp)
private val SkeletonInnerOutlineShape = RoundedCornerShape(6.dp)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MosaicMediaItem(
    item: MediaItem,
    modifier: Modifier,
    selected: Boolean = false,
    thumbnailSizePx: Int = ThumbnailUtils.THUMBNAIL_DIMENSION,
    dragSelectionController: HomeSlideSelectionController? = null,
    onLongPress: () -> Unit = {},
    onToggleSelection: () -> Unit = {},
    onOpen: (MediaItem) -> Unit
) {
    val context = LocalContext.current
    var videoRetryAttempt by remember(item.uri) { mutableIntStateOf(0) }
    var videoRetryScheduled by remember(item.uri) { mutableStateOf(false) }
    var videoPreviewUnavailable by remember(item.uri) { mutableStateOf(false) }

    if (item.isVideo) {
        LaunchedEffect(item.uri, videoRetryScheduled, videoRetryAttempt) {
            if (videoRetryScheduled) {
                delay(500L * (videoRetryAttempt + 1))
                videoRetryScheduled = false
                videoRetryAttempt = (videoRetryAttempt + 1).coerceAtMost(2)
            }
        }
    }

    val imageRequest = remember(item.uri, context, thumbnailSizePx, videoRetryAttempt) {
        val request = ThumbnailUtils.buildThumbnailRequest(
            context = context,
            uri = item.uri,
            widthPx = thumbnailSizePx,
            heightPx = thumbnailSizePx
        )
        if (item.isVideo && videoRetryAttempt > 0) {
            // A bounded retry must reach the fetcher again rather than reusing a failed
            // decoded result from Coil's caches. The prepared WebP cache remains independent.
            request.newBuilder()
                .memoryCachePolicy(CachePolicy.DISABLED)
                .diskCachePolicy(CachePolicy.DISABLED)
                .build()
        } else {
            request
        }
    }

    val interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    DisposableEffect(item.uri, dragSelectionController) {
        onDispose { dragSelectionController?.unregister(item.uri) }
    }

    Box(
        modifier = modifier
            .trackThumbnailBounds(item.uri)
            .clip(MosaicTileShape)
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .then(
                if (selected) {
                    Modifier.border(
                        width = 1.5.dp,
                        color = MaterialTheme.colorScheme.primary,
                        shape = MosaicTileShape
                    )
                } else {
                    Modifier
                }
            )
            .then(
                if (dragSelectionController != null) {
                    Modifier.onPlaced { coordinates ->
                        dragSelectionController.registerCoordinates(item, coordinates)
                    }
                } else {
                    Modifier
                }
            )
            .then(
                if (dragSelectionController == null) {
                    Modifier.combinedClickable(
                        interactionSource = interactionSource,
                        indication = ripple(bounded = true, color = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                        onClick = { if (selected) onToggleSelection() else onOpen(item) },
                        onLongClick = onLongPress
                    )
                } else {
                    Modifier.semantics {
                        onClick {
                            if (selected) onToggleSelection() else onOpen(item)
                            true
                        }
                    }
                }
            )
    ) {
        AsyncImage(
            model = imageRequest,
            contentDescription = item.name,
            modifier = Modifier.fillMaxSize().drawWithContent {
                if (ThumbnailBoundsTracker.activeViewerUri != item.uri) {
                    drawContent()
                }
            },
            contentScale = ContentScale.Crop,
            onSuccess = {
                if (videoPreviewUnavailable) videoPreviewUnavailable = false
            },
            onError = {
                if (item.isVideo) {
                    if (videoRetryAttempt < 2 && !videoRetryScheduled) {
                        videoRetryScheduled = true
                    } else if (videoRetryAttempt >= 2) {
                        videoPreviewUnavailable = true
                    }
                }
            }
        )
        if (item.isVideo && videoPreviewUnavailable) {
            // Do not leave an unexplained empty tile if every decoder rejects the file.
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.28f)),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        Icons.Default.PlayArrow,
                        contentDescription = "Video preview unavailable",
                        tint = Color.White.copy(alpha = 0.88f),
                        modifier = Modifier.size(32.dp)
                    )
                    Text(
                        text = "Preview unavailable",
                        color = Color.White.copy(alpha = 0.9f),
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            }
        }
        if (selected) {
            Box(
                modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.primary.copy(alpha = 0.22f))
            )
            Surface(
                modifier = Modifier.align(Alignment.TopEnd).padding(6.dp).size(24.dp),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.9f))
            ) {
                Icon(Icons.Default.Check, contentDescription = "Selected", modifier = Modifier.padding(4.dp))
            }
        }
        if (item.isVideo) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(6.dp)
                    .drawWithContent {
                        if (ThumbnailBoundsTracker.activeViewerUri != item.uri) {
                            drawContent()
                        }
                    }
                    .background(Color.Black.copy(alpha = 0.55f), CircleShape)
                    .padding(3.dp)
            ) {
                Icon(
                    Icons.Default.PlayArrow,
                    contentDescription = "Video",
                    modifier = Modifier.size(16.dp),
                    tint = Color.White
                )
            }
        }
    }
}
