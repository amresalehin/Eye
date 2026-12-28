package com.amresalehin.emre.gallery.home

import android.net.Uri
import androidx.compose.animation.core.*
import androidx.compose.animation.rememberSplineBasedDecay
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitVerticalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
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
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Photo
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
import androidx.compose.ui.node.LayoutAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.InspectorInfo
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
import com.amresalehin.emre.core.catalog.MediaItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import com.amresalehin.emre.core.media.ThumbnailBoundsTracker
import com.amresalehin.emre.core.media.ThumbnailUtils
import com.amresalehin.emre.core.media.trackThumbnailBounds
import com.amresalehin.emre.core.ui.UiResponsivenessCoordinator

val LocalPhotoStackCounts = androidx.compose.runtime.compositionLocalOf<Map<String, Int>> { emptyMap() }
val LocalPhotoStackBadgeClick = androidx.compose.runtime.compositionLocalOf<((String) -> Unit)?> { null }

internal const val GALLERY_FLING_BOOST_START_VELOCITY = 900f
internal const val GALLERY_FLING_BOOST_FULL_VELOCITY = 2_800f
internal const val GALLERY_FLING_MAX_MULTIPLIER = 1.45f
internal const val GALLERY_FLING_MAX_ABS_VELOCITY = 22_000f

/**
 * Computes a responsive gallery fling velocity from the gesture's release velocity.
 * Gentle nudges remain 1:1 for precise row positioning, while purposeful flicks smoothly
 * scale up to 1.45x so scrolling through large photo timelines feels fast and effortless.
 */
internal fun computeGalleryFlingVelocity(
    initialVelocity: Float,
    density: Float = 3f
): Float {
    if (!initialVelocity.isFinite()) return 0f
    val densityScale = (if (density.isFinite() && density > 0f) density else 3f) / 3f
    val startVelocity = GALLERY_FLING_BOOST_START_VELOCITY * densityScale
    val fullVelocity = GALLERY_FLING_BOOST_FULL_VELOCITY * densityScale
    val maxVelocity = GALLERY_FLING_MAX_ABS_VELOCITY * densityScale
    val absVelocity = abs(initialVelocity)
    if (absVelocity <= startVelocity) return initialVelocity
    val progress = (
        (absVelocity - startVelocity) /
            (fullVelocity - startVelocity).coerceAtLeast(1f)
        ).coerceIn(0f, 1f)
    val multiplier = 1f + (GALLERY_FLING_MAX_MULTIPLIER - 1f) * progress
    val boosted = (absVelocity * multiplier).coerceAtMost(maxVelocity)
    return if (initialVelocity < 0f) -boosted else boosted
}

@Composable
internal fun rememberGalleryFlingBehavior(): FlingBehavior {
    val decaySpec = rememberSplineBasedDecay<Float>()
    val density = LocalDensity.current.density
    return remember(decaySpec, density) {
        object : FlingBehavior {
            override suspend fun ScrollScope.performFling(initialVelocity: Float): Float {
                val targetVelocity = computeGalleryFlingVelocity(initialVelocity, density)
                if (abs(targetVelocity) <= 1f) return initialVelocity
                var velocityLeft = targetVelocity
                var lastValue = 0f
                val animationState = AnimationState(
                    initialValue = 0f,
                    initialVelocity = targetVelocity
                )
                animationState.animateDecay(decaySpec) {
                    val delta = value - lastValue
                    val consumed = scrollBy(delta)
                    lastValue = value
                    velocityLeft = this.velocity
                    if (abs(delta - consumed) > 0.5f) cancelAnimation()
                }
                return velocityLeft
            }
        }
    }
}

/**
 * Tracks a scrollable container's scroll state and reports busy/idle to
 * [UiResponsivenessCoordinator] so background disk writes and indexers yield
 * cleanly during active scrolling across every screen in the app.
 */
@Composable
internal fun ObserveScrollBusy(
    tag: String,
    isScrollInProgress: () -> Boolean
) {
    LaunchedEffect(tag) {
        snapshotFlow { isScrollInProgress() }
            .distinctUntilChanged()
            .collect { busy ->
                UiResponsivenessCoordinator.setUiBusy(tag, busy)
            }
    }
    DisposableEffect(tag) {
        onDispose {
            UiResponsivenessCoordinator.setUiBusy(tag, false)
        }
    }
}

/**
 * Rolling RAM thumbnail prefetcher for any media screen, warming up to [prefetchCount]
 * upcoming thumbnails ahead of the viewport in 4-item parallel batches while skipping
 * cold uncached files so visible tiles never contend with speculative decoding.
 */
@Composable
internal fun PrefetchUpcomingMediaThumbnails(
    media: List<MediaItem>,
    visibleLastIndexProvider: () -> Int,
    prefetchCount: Int = 24,
    tileWidthPx: Int = 360
) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val currentMedia by rememberUpdatedState(media)
    LaunchedEffect(appContext, tileWidthPx, prefetchCount) {
        val imageLoader = coil.Coil.imageLoader(appContext)
        val prefetchedUris = LinkedHashSet<String>(128)
        var previousLastIdx = -1
        snapshotFlow {
            val lastIdx = visibleLastIndexProvider()
            lastIdx to currentMedia.size
        }
            .distinctUntilChanged()
            .collectLatest { (lastIdx, _) ->
                val list = currentMedia
                if (list.isEmpty() || lastIdx < 0) return@collectLatest

                val delta = if (previousLastIdx >= 0) lastIdx - previousLastIdx else 0
                val scrollingBackward = delta < 0
                val fastJump = previousLastIdx >= 0 && abs(delta) > 12
                previousLastIdx = lastIdx

                // During rapid jumps or while visible tiles are actively decoding, yield
                // briefly so speculative prefetch never steals Coil fetcher slots from the viewport.
                if (fastJump) {
                    delay(80)
                } else if (com.amresalehin.emre.core.media.ThumbnailPrewarmManager.hasActiveVisibleRequests()) {
                    delay(40)
                }
                val effectiveAhead = if (fastJump) minOf(prefetchCount, 12) else prefetchCount
                val lookBehind = if (fastJump) 0 else minOf(8, effectiveAhead / 3)

                val window = buildList {
                    if (scrollingBackward) {
                        val backStart = (lastIdx - effectiveAhead).coerceAtLeast(0)
                        val backEnd = lastIdx.coerceAtMost(list.size)
                        for (i in (backEnd - 1) downTo backStart) add(list[i])
                        val fwdStart = (lastIdx + 1).coerceAtMost(list.size)
                        val fwdEnd = (fwdStart + lookBehind).coerceAtMost(list.size)
                        for (i in fwdStart until fwdEnd) add(list[i])
                    } else {
                        val fwdStart = (lastIdx + 1).coerceAtMost(list.size)
                        val fwdEnd = (fwdStart + effectiveAhead).coerceAtMost(list.size)
                        for (i in fwdStart until fwdEnd) add(list[i])
                        val backStart = (lastIdx - lookBehind).coerceAtLeast(0)
                        val backEnd = lastIdx.coerceAtMost(list.size)
                        for (i in (backEnd - 1) downTo backStart) add(list[i])
                    }
                }
                if (window.isEmpty()) return@collectLatest

                // Move filesystem stat / SHA-256 / MIME checks off the main thread.
                val toWarm = withContext(Dispatchers.Default) {
                    val hasVisible = com.amresalehin.emre.core.media.ThumbnailPrewarmManager.hasActiveVisibleRequests()
                    window.filter { item ->
                        val version = ThumbnailUtils.thumbnailVersionToken(item)
                        val cacheId = "${item.uri}|$version"
                        cacheId !in prefetchedUris &&
                            !ThumbnailUtils.isThumbnailInMemoryCache(appContext, item.uri, version) &&
                            (!hasVisible || com.amresalehin.emre.core.media.PreparedThumbnailCache.hasPreparedFileFast(
                                context = appContext,
                                uri = item.uri,
                                widthPx = tileWidthPx,
                                heightPx = tileWidthPx,
                                cacheVersion = version
                            ))
                    }
                }
                if (toWarm.isEmpty()) return@collectLatest

                for (batch in toWarm.chunked(4)) {
                    val succeeded = supervisorScope {
                        batch.map { item ->
                            async(Dispatchers.IO) {
                                val version = ThumbnailUtils.thumbnailVersionToken(item)
                                val req = ThumbnailUtils.buildThumbnailRequest(
                                    context = appContext,
                                    uri = item.uri,
                                    widthPx = tileWidthPx,
                                    heightPx = tileWidthPx,
                                    isPrefetch = true,
                                    cacheVersion = version
                                )
                                try {
                                    val result = imageLoader.execute(req)
                                    if (result is coil.request.SuccessResult) "${item.uri}|$version" else null
                                } catch (cancelled: CancellationException) {
                                    if (!currentCoroutineContext().isActive) throw cancelled
                                    null
                                } catch (_: Throwable) {
                                    null
                                }
                            }
                        }.awaitAll().filterNotNull()
                    }
                    // Only mark items as prefetched after a confirmed decode success.
                    for (cacheId in succeeded) {
                        prefetchedUris.add(cacheId)
                        if (prefetchedUris.size > 320) {
                            val iter = prefetchedUris.iterator()
                            if (iter.hasNext()) {
                                iter.next()
                                iter.remove()
                            }
                        }
                    }
                    delay(16)
                }
            }
    }
}

/**
 * Fast scrollbar with an idle-hidden rail and a live section preview.
 * The thumb tracks the finger continuously without section snapping.
 */
internal data class FastScrollbarMetrics(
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

internal data class FastScrollbarGeometry(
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
internal fun fastScrollbarMetrics(
    geometry: FastScrollbarGeometry,
    firstVisibleItemIndex: Int,
    firstVisibleItemScrollOffset: Int,
    currentFirstVisibleItemSizePx: Float = geometry.firstVisibleItemSizePx,
    columns: Int = 1
): FastScrollbarMetrics {
    if (!geometry.canScroll || geometry.totalItemsCount <= 0) return FastScrollbarMetrics()

    val safeColumns = columns.coerceAtLeast(1)
    val subRowFraction = (
        firstVisibleItemScrollOffset.toFloat() / currentFirstVisibleItemSizePx.coerceAtLeast(1f)
    ).coerceIn(0f, 1f)
    // In multi-column grids, firstVisibleItemIndex advances by `columns` per row while
    // firstVisibleItemScrollOffset spans one full row height.
    val continuousIndex = firstVisibleItemIndex.toFloat() + subRowFraction * safeColumns
    val scrollFraction = (continuousIndex / geometry.maxIndex).coerceIn(0f, 1f)

    return FastScrollbarMetrics(
        thumbTopPx = geometry.maxThumbTravelPx * scrollFraction,
        thumbHeightPx = geometry.thumbHeightPx,
        canScroll = true
    )
}

internal fun fastScrollbarSectionMarkerFraction(
    sectionItemIndex: Int,
    totalItemsCount: Int
): Float {
    val denominator = (totalItemsCount - 1).coerceAtLeast(1).toFloat()
    return (sectionItemIndex.toFloat() / denominator).coerceIn(0f, 1f)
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
            val markerTop = fastScrollbarSectionMarkerFraction(
                sectionItemIndex = section.itemIndex,
                totalItemsCount = geometry.totalItemsCount
            ) * geometry.maxThumbTravelPx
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

    // Show the current grouping pill during fast-scroll drag and once normal scrolling
    // moves past the reveal threshold, hiding cleanly after scroll settles.
    LaunchedEffect(dragging, listState) {
        if (dragging) {
            normalScrollPillVisible = true
            return@LaunchedEffect
        }
        snapshotFlow { listState.isScrollInProgress }
            .distinctUntilChanged()
            .collectLatest { scrolling ->
                if (scrolling) {
                    if (!normalScrollPillVisible) {
                        val startIndex = listState.firstVisibleItemIndex
                        snapshotFlow { listState.firstVisibleItemIndex }
                            .first { currentIndex ->
                                hasReachedNormalScrollDatePillThreshold(startIndex, currentIndex)
                            }
                        normalScrollPillVisible = true
                    }
                } else {
                    delay(650)
                    if (!dragging && !listState.isScrollInProgress) {
                        normalScrollPillVisible = false
                    }
                }
            }
    }

    val scrollbarAlpha by animateFloatAsState(
        targetValue = if (scrollbarVisible) 1f else 0f,
        animationSpec = tween(durationMillis = if (scrollbarVisible) 0 else 180),
        label = "fast scrollbar visibility"
    )
    // The large highlighted dot belongs to the active Group by section.
    // The pill independently follows the active media row's selected sort value.
    val activeGroupSectionState = remember(listState, sections) {
        derivedStateOf {
            findActiveFastScrollSection(sections, listState.firstVisibleItemIndex)
        }
    }
    val activeSortPreviewSectionState = remember(listState, previewSections) {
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
                    val layout = listState.layoutInfo
                    layout.totalItemsCount to layout.visibleItemsInfo.isNotEmpty()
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
            val dragTargetItemIndexState = remember(listState) {
                mutableIntStateOf(-1)
            }
            val currentDragging by rememberUpdatedState(dragging)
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
                    if (currentDragging) return@collect
                    withFrameNanos { }
                    if (currentDragging) return@collect
                    val liveFirstItemSize = listState.layoutInfo.visibleItemsInfo
                        .firstOrNull()
                        ?.size
                        ?.takeIf { it > 0 }
                        ?.toFloat()
                        ?: geometry.firstVisibleItemSizePx
                    scrollbarMetricsState.value = fastScrollbarMetrics(
                        geometry = geometry,
                        firstVisibleItemIndex = index,
                        firstVisibleItemScrollOffset = offset,
                        currentFirstVisibleItemSizePx = liveFirstItemSize
                    )
                }
            }

            val thumbCenterX = remember(density) { with(density) { 44.dp.toPx() } }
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
                    .width(48.dp)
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
                    val activeGroup = activeGroupSectionState.value
                    if (
                        activeGroup != null &&
                        activeGroup.itemIndex in 0 until geometry.totalItemsCount
                    ) {
                        val activeMarkerTop = fastScrollbarSectionMarkerFraction(
                            sectionItemIndex = activeGroup.itemIndex,
                            totalItemsCount = geometry.totalItemsCount
                        ) * geometry.maxThumbTravelPx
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
                // Only compose the pointer-input hit box while the scrollbar is visible so
                // hidden thumbs never intercept sibling touches on underlying gallery tiles.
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
                        }
                        .width(48.dp)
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
                                            dragTargetItemIndexState.intValue = target.itemIndex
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
                                            dragTargetItemIndexState.intValue = -1
                                        }
                                    } finally {
                                        if (!deferScrollCleanup) {
                                            scrollTargets.close()
                                            scrollJob.cancel()
                                            dragging = false
                                            dragThumbTopState.floatValue = Float.NaN
                                            dragTargetItemIndexState.intValue = -1
                                        }
                                    }
                                }
                            }
                        }
                ) {
                }
                }
            }
            val liveGroupSectionProvider: () -> FastScrollSection? = {
                val dragIdx = dragTargetItemIndexState.intValue
                if (dragging && dragIdx >= 0) {
                    findActiveFastScrollSection(sections, dragIdx)
                } else {
                    activeGroupSectionState.value
                }
            }
            val livePreviewSectionProvider: () -> FastScrollSection? = {
                val dragIdx = dragTargetItemIndexState.intValue
                if (dragging && dragIdx >= 0) {
                    findActiveFastScrollSection(previewSections, dragIdx)
                        ?: findActiveFastScrollSection(sections, dragIdx)
                } else {
                    activeSortPreviewSectionState.value ?: activeGroupSectionState.value
                }
            }
            if (dragging && scrollbarGeometry.canScroll && sections.isNotEmpty()) {
                FastScrollbarMilestoneLabels(
                    sections = sections,
                    geometry = scrollbarGeometry,
                    activeSectionProvider = liveGroupSectionProvider,
                    viewportHeightPx = viewportHeightPx
                )
            }
            FastScrollbarPreviewPill(
                visible = dragging || normalScrollPillVisible,
                isFastScrollDragging = dragging,
                canScroll = scrollbarGeometry.canScroll,
                activeSectionProvider = livePreviewSectionProvider,
                scrollbarMetricsState = scrollbarMetricsState,
                dragThumbTopState = dragThumbTopState,
                viewportHeightPx = viewportHeightPx,
                pillAlphaProvider = { if (dragging) 1f else scrollbarAlpha }
            )
        }
    }
}


/**
 * [androidx.compose.foundation.ScrollState] counterpart to [HomeFastScrollbar] for vertically
 * scrollable [Column] and text containers. Reuses the exact same thumb width, fixed thumb height,
 * idle fade timing, and draggable thumb hitbox.
 */
@Composable
internal fun HomeFastScrollStateScrollbar(
    scrollState: androidx.compose.foundation.ScrollState,
    topContentPadding: Dp = 0.dp,
    bottomContentPadding: Dp = 0.dp,
    thumbColor: Color
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    var dragging by remember(scrollState) { mutableStateOf(false) }
    var scrollbarVisible by remember(scrollState) { mutableStateOf(false) }
    var viewportHeightPx by remember(scrollState) { mutableFloatStateOf(0f) }
    val dragThumbTopState = remember(scrollState) { mutableFloatStateOf(Float.NaN) }

    LaunchedEffect(dragging, scrollState) {
        if (dragging) {
            scrollbarVisible = true
            return@LaunchedEffect
        }
        snapshotFlow { scrollState.isScrollInProgress }
            .distinctUntilChanged()
            .collectLatest { scrolling ->
                if (scrolling) {
                    scrollbarVisible = true
                } else {
                    delay(650)
                    if (!dragging && !scrollState.isScrollInProgress) {
                        scrollbarVisible = false
                    }
                }
            }
    }

    val scrollbarAlpha by animateFloatAsState(
        targetValue = if (scrollbarVisible) 1f else 0f,
        animationSpec = tween(durationMillis = if (scrollbarVisible) 0 else 180),
        label = "fast scrollstate scrollbar visibility"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(top = topContentPadding, bottom = bottomContentPadding)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .onSizeChanged { size -> viewportHeightPx = size.height.toFloat() }
        ) {
            val maxScroll = scrollState.maxValue
            val canScroll = maxScroll > 0 && maxScroll < Int.MAX_VALUE && viewportHeightPx > 0f
            val thumbHeightPx = if (canScroll) {
                calculateFixedFastScrollbarThumbHeightPx(viewportHeightPx, density.density)
                    .coerceAtMost(viewportHeightPx)
            } else {
                0f
            }
            val maxThumbTravel = (viewportHeightPx - thumbHeightPx).coerceAtLeast(1f)
            val thumbCenterX = remember(density) { with(density) { 32.dp.toPx() } }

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
                    val liveMax = scrollState.maxValue
                    if (liveMax <= 0 || liveMax == Int.MAX_VALUE || thumbHeightPx <= 0f) return@Canvas
                    val thumbHeight = thumbHeightPx.coerceAtMost(size.height)
                    val travel = (size.height - thumbHeight).coerceAtLeast(1f)
                    val fraction = (scrollState.value.toFloat() / liveMax.toFloat()).coerceIn(0f, 1f)
                    val liveDragTop = dragThumbTopState.floatValue
                    val effectiveThumbTop = if (!liveDragTop.isNaN()) liveDragTop else (fraction * travel)
                    val thumbTop = effectiveThumbTop.coerceIn(0f, size.height - thumbHeight)
                    val thumbWidth = FAST_SCROLLBAR_THUMB_WIDTH_DP.dp.toPx()
                    drawRoundRect(
                        color = thumbColor.copy(alpha = if (dragging) 1f else 0.92f),
                        topLeft = Offset(calculateFastScrollbarThumbLeftPx(thumbCenterX, thumbWidth), thumbTop),
                        size = androidx.compose.ui.geometry.Size(thumbWidth, thumbHeight),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(thumbWidth / 2f)
                    )
                }

                val thumbHeightDp = remember(thumbHeightPx, density) {
                    with(density) { thumbHeightPx.coerceAtLeast(0f).toDp() }
                }
                val currentViewportHeightPx by rememberUpdatedState(viewportHeightPx)
                val currentThumbHeightPx by rememberUpdatedState(thumbHeightPx)
                val currentScrollbarVisible by rememberUpdatedState(scrollbarVisible)
                val thumbCoordinatesRef = remember(scrollState) {
                    java.util.concurrent.atomic.AtomicReference<LayoutCoordinates?>(null)
                }

                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .graphicsLayer {
                            val liveMax = scrollState.maxValue
                            val liveDragTop = dragThumbTopState.floatValue
                            translationY = if (!liveDragTop.isNaN()) {
                                liveDragTop
                            } else if (liveMax > 0 && liveMax < Int.MAX_VALUE) {
                                ((scrollState.value.toFloat() / liveMax.toFloat()).coerceIn(0f, 1f)) * maxThumbTravel
                            } else {
                                0f
                            }
                        }
                        .fillMaxWidth()
                        .height(thumbHeightDp)
                        .onGloballyPositioned { thumbCoordinatesRef.set(it) }
                        .pointerInput(scrollState) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                if (!currentScrollbarVisible && !dragging) {
                                    return@awaitEachGesture
                                }
                                val initialMax = scrollState.maxValue
                                val trackHeight = currentViewportHeightPx
                                val thumbHeight = currentThumbHeightPx.coerceAtMost(trackHeight)
                                if (initialMax <= 0 || initialMax == Int.MAX_VALUE || thumbHeight <= 0f) {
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
                                    val initialTravel = (trackHeight - thumbHeight).coerceAtLeast(1f)
                                    val dragStartThumbTop = (
                                        (scrollState.value.toFloat() / initialMax.toFloat()).coerceIn(0f, 1f) * initialTravel
                                    )
                                    var currentThumbTop = dragStartThumbTop

                                    val scrollTargets = Channel<Int>(Channel.CONFLATED)
                                    val scrollJob = scope.launch {
                                        var lastTarget = -1
                                        for (target in scrollTargets) {
                                            if (target != lastTarget) {
                                                lastTarget = target
                                                scrollState.scrollTo(target)
                                            }
                                        }
                                    }

                                    fun updateDragPosition(position: Offset) {
                                        val liveMax = scrollState.maxValue
                                        val liveTrackHeight = currentViewportHeightPx
                                        if (liveMax <= 0 || liveMax == Int.MAX_VALUE || liveTrackHeight <= 0f) return
                                        val liveThumbHeight = currentThumbHeightPx.coerceAtMost(liveTrackHeight).coerceAtLeast(1f)
                                        val liveTravel = (liveTrackHeight - liveThumbHeight).coerceAtLeast(1f)

                                        val currentWindowY = thumbCoordinatesRef.get()
                                            ?.takeIf { it.isAttached }
                                            ?.localToWindow(position)
                                            ?.y
                                        val desiredThumbTop = if (downWindowY != null && currentWindowY != null) {
                                            (dragStartThumbTop + (currentWindowY - downWindowY))
                                                .coerceIn(0f, liveTravel)
                                        } else {
                                            val pointerYInTrack = currentThumbTop + position.y
                                            (pointerYInTrack - grabOffsetPx).coerceIn(0f, liveTravel)
                                        }
                                        currentThumbTop = desiredThumbTop
                                        dragThumbTopState.floatValue = desiredThumbTop
                                        val targetScrollPx = ((desiredThumbTop / liveTravel) * liveMax)
                                            .roundToInt()
                                            .coerceIn(0, liveMax)
                                        scrollTargets.trySend(targetScrollPx)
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
                )
            }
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
                // Store the full row height so fastScrollbarMetrics scales
                // firstVisibleItemScrollOffset across the full row without early saturation.
                firstVisibleItemSizePx = (visible.firstOrNull()?.size?.height ?: 1).coerceAtLeast(1),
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
    val currentGridDragging by rememberUpdatedState(dragging)
    LaunchedEffect(gridState) {
        snapshotFlow {
            Triple(
                scrollbarGeometry,
                gridState.firstVisibleItemIndex,
                gridState.firstVisibleItemScrollOffset
            )
        }.conflate().collect { (geometry, index, offset) ->
            if (currentGridDragging) return@collect
            withFrameNanos { }
            if (currentGridDragging) return@collect
            scrollbarMetricsState.value = fastScrollbarMetrics(
                geometry = geometry,
                firstVisibleItemIndex = index,
                firstVisibleItemScrollOffset = offset,
                columns = estimatedGridColumns
            )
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
                val activeMarkerTop = fastScrollbarSectionMarkerFraction(
                    sectionItemIndex = activeGroup.itemIndex,
                    totalItemsCount = geometry.totalItemsCount
                ) * geometry.maxThumbTravelPx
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
                                            itemSizePx = (geometry.firstVisibleItemSizePx / currentEstimatedGridColumns.coerceAtLeast(1)).coerceAtLeast(1f),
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
                                            geometry = currentScrollbarGeometry,
                                            firstVisibleItemIndex = gridState.firstVisibleItemIndex,
                                            firstVisibleItemScrollOffset = gridState.firstVisibleItemScrollOffset,
                                            columns = currentEstimatedGridColumns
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
            visible = dragging || scrollbarVisible,
            isFastScrollDragging = dragging,
            canScroll = scrollbarGeometry.canScroll,
            activeSectionProvider = { activePreviewSection ?: activeGroupSection },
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
                firstVisibleItemSizePx = avgHeight.coerceAtLeast(1),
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
    val currentStaggeredDragging by rememberUpdatedState(dragging)
    LaunchedEffect(staggeredGridState) {
        snapshotFlow {
            Triple(
                scrollbarGeometry,
                staggeredGridState.firstVisibleItemIndex,
                staggeredGridState.firstVisibleItemScrollOffset
            )
        }.conflate().collect { (geometry, index, offset) ->
            if (currentStaggeredDragging) return@collect
            withFrameNanos { }
            if (currentStaggeredDragging) return@collect
            scrollbarMetricsState.value = fastScrollbarMetrics(
                geometry = geometry,
                firstVisibleItemIndex = index,
                firstVisibleItemScrollOffset = offset,
                columns = currentLaneCount
            )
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
                val activeMarkerTop = fastScrollbarSectionMarkerFraction(
                    sectionItemIndex = activeGroup.itemIndex,
                    totalItemsCount = geometry.totalItemsCount
                ) * geometry.maxThumbTravelPx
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
                                            itemSizePx = (geometry.firstVisibleItemSizePx / currentLaneCount.coerceAtLeast(1)).coerceAtLeast(1f),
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
                                            geometry = currentScrollbarGeometry,
                                            firstVisibleItemIndex = staggeredGridState.firstVisibleItemIndex,
                                            firstVisibleItemScrollOffset = staggeredGridState.firstVisibleItemScrollOffset,
                                            columns = currentLaneCount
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

        if (dragging && scrollbarGeometry.canScroll && sections.isNotEmpty()) {
            FastScrollbarMilestoneLabels(
                sections = sections,
                geometry = scrollbarGeometry,
                activeSectionProvider = { activeGroupSection },
                viewportHeightPx = viewportHeightPx
            )
        }
        FastScrollbarPreviewPill(
            visible = dragging || scrollbarVisible,
            isFastScrollDragging = dragging,
            canScroll = scrollbarGeometry.canScroll,
            activeSectionProvider = { activePreviewSection ?: activeGroupSection },
            scrollbarMetricsState = scrollbarMetricsState,
            dragThumbTopState = dragThumbTopState,
            viewportHeightPx = viewportHeightPx,
            pillAlphaProvider = { if (dragging) 1f else scrollbarAlpha }
        )
    }
}

/**
 * Displays non-overlapping grouping labels beside the major fast-scroll track dots while
 * the user drags the thumb, so they can jump straight to a target group without guessing.
 */
@Composable
private fun BoxScope.FastScrollbarMilestoneLabels(
    sections: List<FastScrollSection>,
    geometry: FastScrollbarGeometry,
    activeSectionProvider: () -> FastScrollSection?,
    viewportHeightPx: Float
) {
    if (sections.isEmpty() || !geometry.canScroll || geometry.totalItemsCount <= 0 || viewportHeightPx <= 0f) return
    val density = LocalDensity.current
    val minSpacingPx = with(density) { 44.dp.toPx() }
    val labelHeightPx = with(density) { 24.dp.toPx() }

    val milestones = remember(sections, geometry.totalItemsCount, geometry.maxIndex, geometry.thumbHeightPx, geometry.maxThumbTravelPx, viewportHeightPx, minSpacingPx) {
        val placed = ArrayList<Pair<FastScrollSection, Float>>()
        var lastY = -minSpacingPx
        for (section in sections) {
            if (section.label.isBlank() || section.itemIndex !in 0 until geometry.totalItemsCount) continue
            val markerTop = fastScrollbarSectionMarkerFraction(section.itemIndex, geometry.totalItemsCount) * geometry.maxThumbTravelPx
            val markerY = (markerTop + geometry.thumbHeightPx / 2f).coerceIn(labelHeightPx / 2f, (viewportHeightPx - labelHeightPx / 2f).coerceAtLeast(labelHeightPx / 2f))
            if (markerY - lastY >= minSpacingPx) {
                placed.add(section to markerY)
                lastY = markerY
            }
        }
        placed
    }
    val activeLabel = activeSectionProvider()?.label

    milestones.forEach { (section, markerY) ->
        val isActive = section.label == activeLabel
        Surface(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .widthIn(max = 128.dp)
                .graphicsLayer {
                    translationX = -38.dp.toPx()
                    translationY = (markerY - labelHeightPx / 2f).coerceIn(0f, (viewportHeightPx - labelHeightPx).coerceAtLeast(0f))
                    alpha = if (isActive) 0f else 0.88f
                },
            shape = RoundedCornerShape(8.dp),
            color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.90f),
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant
        ) {
            Text(
                text = section.label,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp).basicMarquee(iterations = Int.MAX_VALUE),
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

@Composable
private fun BoxScope.FastScrollbarPreviewPill(
    visible: Boolean,
    isFastScrollDragging: Boolean,
    canScroll: Boolean,
    activeSectionProvider: () -> FastScrollSection?,
    scrollbarMetricsState: State<FastScrollbarMetrics>,
    dragThumbTopState: FloatState,
    viewportHeightPx: Float,
    pillAlphaProvider: () -> Float
) {
    if (!visible || !canScroll) return
    val previewSection = activeSectionProvider() ?: return
    if (previewSection.label.isBlank()) return
    Surface(
        modifier = Modifier
            .align(if (isFastScrollDragging) Alignment.TopEnd else Alignment.TopCenter)
            .widthIn(min = 112.dp, max = 184.dp)
            .heightIn(min = 42.dp)
            .graphicsLayer {
                if (isFastScrollDragging) {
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
                } else {
                    translationX = 0f
                    translationY = 8.dp.toPx()
                }
                alpha = pillAlphaProvider()
            },
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shadowElevation = 4.dp
    ) {
        Text(
            text = previewSection.label,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp).basicMarquee(iterations = Int.MAX_VALUE),
            style = MaterialTheme.typography.labelLarge.copy(
                fontSize = 15.sp,
                lineHeight = 20.sp
            ),
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            maxLines = 1,
            softWrap = false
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

internal data class TrueMosaicTilePlacement(
    val item: MediaItem,
    val x: Dp,
    val y: Dp,
    val width: Dp,
    val height: Dp,
    val trueAspectRatio: Float,
    val thumbnailSizePx: Int
)

internal data class TrueMosaicQuiltLayout(
    val tiles: List<TrueMosaicTilePlacement>,
    val blockHeight: Dp
)

private sealed interface MosaicBspNode {
    val aspectRatio: Float

    data class Leaf(
        val item: MediaItem,
        override val aspectRatio: Float
    ) : MosaicBspNode

    data class Horizontal(
        val left: MosaicBspNode,
        val right: MosaicBspNode,
        override val aspectRatio: Float
    ) : MosaicBspNode

    data class Vertical(
        val top: MosaicBspNode,
        val bottom: MosaicBspNode,
        override val aspectRatio: Float
    ) : MosaicBspNode
}

private fun buildMosaicBspTree(
    items: List<MediaItem>,
    aspects: List<Float>,
    start: Int,
    end: Int,
    targetAspect: Float,
    preferHorizontal: Boolean,
    memo: HashMap<Int, MosaicBspNode>
): MosaicBspNode {
    val count = end - start
    if (count == 1) {
        return MosaicBspNode.Leaf(items[start], aspects[start])
    }
    val key = ((start * 31 + end) * 2) + if (preferHorizontal) 1 else 0
    memo[key]?.let { return it }

    if (count == 2) {
        val left = MosaicBspNode.Leaf(items[start], aspects[start])
        val right = MosaicBspNode.Leaf(items[start + 1], aspects[start + 1])
        val hRatio = left.aspectRatio + right.aspectRatio
        val vRatio = (left.aspectRatio * right.aspectRatio) / (left.aspectRatio + right.aspectRatio)
        val hCost = kotlin.math.abs(kotlin.math.ln((hRatio / targetAspect).coerceAtLeast(0.05f))) +
            if (!preferHorizontal) 0.06f else 0f
        val vCost = kotlin.math.abs(kotlin.math.ln((vRatio / targetAspect).coerceAtLeast(0.05f))) +
            if (preferHorizontal) 0.06f else 0f
        val node = if (hCost <= vCost) {
            MosaicBspNode.Horizontal(left, right, hRatio)
        } else {
            MosaicBspNode.Vertical(left, right, vRatio)
        }
        memo[key] = node
        return node
    }

    var bestNode: MosaicBspNode? = null
    var bestCost = Float.POSITIVE_INFINITY

    for (split in (start + 1) until end) {
        val leftFraction = (split - start).toFloat() / count.toFloat()
        val rightFraction = 1f - leftFraction

        // Candidate 1: Horizontal split (left | right) with alternating child preference
        val hLeft = buildMosaicBspTree(
            items, aspects, start, split,
            targetAspect = (targetAspect * leftFraction).coerceIn(0.45f, 3.0f),
            preferHorizontal = false,
            memo = memo
        )
        val hRight = buildMosaicBspTree(
            items, aspects, split, end,
            targetAspect = (targetAspect * rightFraction).coerceIn(0.45f, 3.0f),
            preferHorizontal = false,
            memo = memo
        )
        val hRatio = hLeft.aspectRatio + hRight.aspectRatio
        val hCost = kotlin.math.abs(kotlin.math.ln((hRatio / targetAspect).coerceAtLeast(0.05f))) +
            if (!preferHorizontal) 0.08f else 0f
        if (hCost < bestCost) {
            bestCost = hCost
            bestNode = MosaicBspNode.Horizontal(hLeft, hRight, hRatio)
        }

        // Candidate 2: Vertical split (top / bottom) with alternating child preference
        val vTop = buildMosaicBspTree(
            items, aspects, start, split,
            targetAspect = (targetAspect / leftFraction).coerceIn(0.55f, 3.5f),
            preferHorizontal = true,
            memo = memo
        )
        val vBottom = buildMosaicBspTree(
            items, aspects, split, end,
            targetAspect = (targetAspect / rightFraction).coerceIn(0.55f, 3.5f),
            preferHorizontal = true,
            memo = memo
        )
        val vRatio = (vTop.aspectRatio * vBottom.aspectRatio) / (vTop.aspectRatio + vBottom.aspectRatio)
        val vCost = kotlin.math.abs(kotlin.math.ln((vRatio / targetAspect).coerceAtLeast(0.05f))) +
            if (preferHorizontal) 0.08f else 0f
        if (vCost < bestCost) {
            bestCost = vCost
            bestNode = MosaicBspNode.Vertical(vTop, vBottom, vRatio)
        }
    }

    val resolved = bestNode ?: MosaicBspNode.Leaf(items[start], aspects[start])
    memo[key] = resolved
    return resolved
}

private fun placeMosaicBspNode(
    node: MosaicBspNode,
    x: Float,
    y: Float,
    width: Float,
    height: Float,
    gap: Float,
    out: MutableList<TrueMosaicTilePlacement>
) {
    when (node) {
        is MosaicBspNode.Leaf -> {
            val safeW = width.coerceAtLeast(16f)
            val safeH = height.coerceAtLeast(16f)
            val maxDim = maxOf(safeW, safeH)
            val thumbPx = when {
                maxDim >= 150f -> ThumbnailUtils.THUMBNAIL_DIMENSION
                maxDim >= 95f -> 360
                else -> 256
            }
            out.add(
                TrueMosaicTilePlacement(
                    item = node.item,
                    x = x.dp,
                    y = y.dp,
                    width = safeW.dp,
                    height = safeH.dp,
                    trueAspectRatio = node.aspectRatio,
                    thumbnailSizePx = thumbPx
                )
            )
        }

        is MosaicBspNode.Horizontal -> {
            val availW = (width - gap).coerceAtLeast(32f)
            val sumR = (node.left.aspectRatio + node.right.aspectRatio).coerceAtLeast(0.1f)
            val leftW = availW * (node.left.aspectRatio / sumR)
            val rightW = (availW - leftW).coerceAtLeast(16f)
            placeMosaicBspNode(node.left, x, y, leftW, height, gap, out)
            placeMosaicBspNode(node.right, x + leftW + gap, y, rightW, height, gap, out)
        }

        is MosaicBspNode.Vertical -> {
            val availH = (height - gap).coerceAtLeast(32f)
            val invTop = 1f / node.top.aspectRatio.coerceAtLeast(0.1f)
            val invBot = 1f / node.bottom.aspectRatio.coerceAtLeast(0.1f)
            val topH = availH * (invTop / (invTop + invBot))
            val botH = (availH - topH).coerceAtLeast(16f)
            placeMosaicBspNode(node.top, x, y, width, topH, gap, out)
            placeMosaicBspNode(node.bottom, x, y + topH + gap, width, botH, gap, out)
        }
    }
}

/**
 * Computes a true 2D aspect-ratio-preserving Binary Space Partitioning (BSP) quilt layout.
 * Neither uniform horizontal row seams nor uniform vertical column lanes are enforced:
 * subtrees split both horizontally and vertically so every photo retains its exact natural
 * aspect ratio edge-to-edge without cropping.
 */
internal fun computeTrueMosaicQuiltLayout(
    items: List<MediaItem>,
    containerWidth: Dp,
    columns: Int,
    blockIndex: Int,
    isLastBlockInGroup: Boolean,
    gap: Dp = 4.dp
): TrueMosaicQuiltLayout {
    if (items.isEmpty()) return TrueMosaicQuiltLayout(emptyList(), 0.dp)
    val columnCount = columns.coerceIn(1, 6)
    val aspects = items.map(::trueMediaAspectRatio)
    val widthDp = containerWidth.value.coerceAtLeast(120f)
    val gapDp = gap.value

    if (columnCount == 1) {
        val aspect = aspects[0]
        val h = (widthDp / aspect).coerceIn(72f, (widthDp * 2.2f).coerceAtLeast(220f))
        return TrueMosaicQuiltLayout(
            tiles = listOf(
                TrueMosaicTilePlacement(
                    item = items[0],
                    x = 0.dp,
                    y = 0.dp,
                    width = widthDp.dp,
                    height = h.dp,
                    trueAspectRatio = aspect,
                    thumbnailSizePx = ThumbnailUtils.THUMBNAIL_DIMENSION
                )
            ),
            blockHeight = h.dp
        )
    }

    // Single trailing item in a multi-column group: preserve exact aspect ratio without stretching.
    if (items.size == 1 && isLastBlockInGroup) {
        val aspect = aspects[0]
        val targetH = (widthDp / columnCount.toFloat()).coerceAtLeast(96f)
        val tileW = (targetH * aspect).coerceAtMost(widthDp)
        val tileH = (tileW / aspect).coerceAtLeast(64f)
        return TrueMosaicQuiltLayout(
            tiles = listOf(
                TrueMosaicTilePlacement(
                    item = items[0],
                    x = 0.dp,
                    y = 0.dp,
                    width = tileW.dp,
                    height = tileH.dp,
                    trueAspectRatio = aspect,
                    thumbnailSizePx = ThumbnailUtils.THUMBNAIL_DIMENSION
                )
            ),
            blockHeight = tileH.dp
        )
    }

    val targetBlockAspect = when (columnCount) {
        2 -> 1.15f
        3 -> 1.30f
        4 -> 1.45f
        5 -> 1.60f
        else -> 1.75f
    }
    val memo = HashMap<Int, MosaicBspNode>(items.size * items.size * 2)
    val rootNode = buildMosaicBspTree(
        items = items,
        aspects = aspects,
        start = 0,
        end = items.size,
        targetAspect = targetBlockAspect,
        preferHorizontal = (blockIndex % 2 == 0),
        memo = memo
    )

    val compositeAspect = rootNode.aspectRatio.coerceAtLeast(0.35f)
    val maxBlockHeight = (widthDp * 1.45f).coerceAtLeast(260f)
    val idealHeight = widthDp / compositeAspect
    val blockW: Float
    val blockH: Float
    if (isLastBlockInGroup && idealHeight > maxBlockHeight) {
        blockH = maxBlockHeight
        blockW = (blockH * compositeAspect).coerceAtMost(widthDp)
    } else {
        blockW = widthDp
        blockH = idealHeight.coerceIn(72f, maxBlockHeight)
    }

    val placements = ArrayList<TrueMosaicTilePlacement>(items.size)
    placeMosaicBspNode(rootNode, 0f, 0f, blockW, blockH, gapDp, placements)
    return TrueMosaicQuiltLayout(tiles = placements, blockHeight = blockH.dp)
}

@Composable
fun GroupSelectAllCheckbox(
    allSelected: Boolean,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .size(36.dp)
            .clip(CircleShape)
            .clickable(role = Role.Checkbox, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            modifier = Modifier.size(22.dp),
            shape = CircleShape,
            color = if (allSelected) MaterialTheme.colorScheme.primary else Color.Transparent,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            border = BorderStroke(
                width = 1.5.dp,
                color = if (allSelected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
                }
            )
        ) {
            if (allSelected) {
                Icon(
                    imageVector = Icons.Outlined.Check,
                    contentDescription = contentDescription,
                    modifier = Modifier.padding(3.dp)
                )
            }
        }
    }
}

@Composable
fun SectionSelectAllHeader(
    title: String,
    itemCount: Int,
    allSelected: Boolean,
    onToggleSelectGroup: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier.fillMaxWidth()
    ) {
        GroupSelectAllCheckbox(
            allSelected = allSelected,
            contentDescription = if (allSelected) "Deselect all in $title" else "Select all in $title",
            onClick = onToggleSelectGroup
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.weight(1f).basicMarquee(iterations = Int.MAX_VALUE)
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = if (itemCount == 1) "1 item" else "$itemCount items",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1
        )
    }
}

@Composable
fun HomeGroupHeader(
    group: DayGroup,
    isExpanded: Boolean,
    onToggleExpand: () -> Unit,
    allSelected: Boolean = false,
    onToggleSelectGroup: (() -> Unit)? = null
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
        if (onToggleSelectGroup != null) {
            GroupSelectAllCheckbox(
                allSelected = allSelected,
                contentDescription = if (allSelected) {
                    "Deselect all in ${group.dayLabel}"
                } else {
                    "Select all in ${group.dayLabel}"
                },
                onClick = onToggleSelectGroup
            )
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text = group.dayLabel,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier
                .weight(1f)
                .basicMarquee(iterations = Int.MAX_VALUE)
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
                imageVector = if (isExpanded) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown,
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
    listState: LazyListState
): Modifier {
    val density = LocalDensity.current
    var listCoordinates by remember(listState, controller) {
        mutableStateOf<LayoutCoordinates?>(null)
    }
    val latestListCoordinates = rememberUpdatedState(listCoordinates)

    return Modifier
        .onGloballyPositioned { coordinates ->
            listCoordinates = coordinates
            controller.updateViewport(
                bounds = coordinates.boundsInRoot(),
                edgeZonePx = with(density) { 160.dp.toPx() },
                maxEdgeVelocityPxPerSecond = with(density) { 2_400.dp.toPx() }
            )
        }
        .pointerInput(controller, listState) {
            coroutineScope {
                awaitEachGesture {
                    val down = awaitFirstDown(
                        requireUnconsumed = false,
                        pass = PointerEventPass.Initial
                    )
                    if (listState.isScrollInProgress) {
                        return@awaitEachGesture
                    }
                    val startCoordinates = latestListCoordinates.value
                        ?: return@awaitEachGesture
                    val startPositionInRoot = startCoordinates.localToRoot(down.position)
                    val startItem = controller.itemAt(startPositionInRoot)
                        ?: return@awaitEachGesture

                    val longPress = awaitLongPressOrCancellation(down.id)
                    if (longPress == null) {
                        val upChange = currentEvent.changes.firstOrNull { it.id == down.id }
                        val singlePointer = currentEvent.changes.size == 1
                        if (upChange != null &&
                            !upChange.pressed &&
                            !upChange.isConsumed &&
                            !down.isConsumed &&
                            singlePointer &&
                            !listState.isScrollInProgress
                        ) {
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
                                    listState.scrollBy(scrollDelta)
                                    controller.selectAt(pointerPositionInRoot)
                                }
                            }
                        }

                        try {
                            drag(longPress.id) { change ->
                                val activeCoordinates = latestListCoordinates.value ?: startCoordinates
                                pointerPositionInRoot = activeCoordinates.localToRoot(change.position)
                                controller.selectAt(pointerPositionInRoot)
                                change.consume()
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
                    // Never open media or start long-press selection when tapping to stop an active scroll/fling.
                    if (gridState.isScrollInProgress) {
                        return@awaitEachGesture
                    }
                    val startCoordinates = latestGridCoordinates.value
                        ?: return@awaitEachGesture
                    val startPositionInRoot = startCoordinates.localToRoot(down.position)
                    val startItem = controller.itemAt(startPositionInRoot)
                        ?: return@awaitEachGesture

                    val longPress = awaitLongPressOrCancellation(down.id)
                    if (longPress == null) {
                        val upChange = currentEvent.changes.firstOrNull { it.id == down.id }
                        val singlePointer = currentEvent.changes.size == 1
                        if (upChange != null &&
                            !upChange.pressed &&
                            !upChange.isConsumed &&
                            !down.isConsumed &&
                            singlePointer &&
                            !gridState.isScrollInProgress
                        ) {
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
): Modifier = if (controller == null) {
    Modifier
} else {
    Modifier.registerSlideSelectionCoordinates(item, controller)
}

@Stable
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
        val existing = positionedMedia[item.uri]
        if (existing != null && existing.coordinates === coordinates && existing.item.uri == item.uri) return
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
                onLongPress = onLongPress,
                onToggleSelection = onToggleSelection,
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
    blockIndex: Int = 0,
    isLastRowInGroup: Boolean,
    selectedUris: Set<String> = emptySet(),
    dragSelectionController: HomeSlideSelectionController? = null,
    onLongPress: (MediaItem) -> Unit = {},
    onToggleSelection: (MediaItem) -> Unit = {},
    onOpen: (MediaItem) -> Unit
) {
    if (items.isEmpty()) return

    val gap = 4.dp
    val quilt = remember(items, containerWidth, columns, blockIndex, isLastRowInGroup) {
        computeTrueMosaicQuiltLayout(
            items = items,
            containerWidth = containerWidth,
            columns = columns,
            blockIndex = blockIndex,
            isLastBlockInGroup = isLastRowInGroup,
            gap = gap
        )
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            .height(quilt.blockHeight)
    ) {
        quilt.tiles.forEach { tile ->
            MosaicMediaItem(
                item = tile.item,
                modifier = Modifier
                    .offset(x = tile.x, y = tile.y)
                    .width(tile.width)
                    .height(tile.height),
                selected = tile.item.uri in selectedUris,
                thumbnailSizePx = tile.thumbnailSizePx,
                dragSelectionController = dragSelectionController,
                onLongPress = onLongPress,
                onToggleSelection = onToggleSelection,
                onOpen = onOpen
            )
        }
    }
}

private val MosaicTileShape = RoundedCornerShape(10.dp)
private val SkeletonInnerOutlineShape = RoundedCornerShape(6.dp)

private fun Modifier.registerSlideSelectionCoordinates(
    item: MediaItem,
    controller: HomeSlideSelectionController
): Modifier = this then SlideSelectionCoordinatesElement(item, controller)

private data class SlideSelectionCoordinatesElement(
    val item: MediaItem,
    val controller: HomeSlideSelectionController
) : ModifierNodeElement<SlideSelectionCoordinatesNode>() {
    override fun create(): SlideSelectionCoordinatesNode = SlideSelectionCoordinatesNode(item, controller)
    override fun update(node: SlideSelectionCoordinatesNode) {
        node.update(item, controller)
    }
    override fun InspectorInfo.inspectableProperties() {
        name = "registerSlideSelectionCoordinates"
        properties["uri"] = item.uri
    }
}

private class SlideSelectionCoordinatesNode(
    private var item: MediaItem,
    private var controller: HomeSlideSelectionController
) : Modifier.Node(), LayoutAwareModifierNode {
    private var lastCoordinates: LayoutCoordinates? = null
    private var registeredUri: String? = null

    fun update(newItem: MediaItem, newController: HomeSlideSelectionController) {
        if (item.uri == newItem.uri && controller === newController) return
        controller.unregister(item.uri)
        registeredUri = null
        item = newItem
        controller = newController
        val coords = lastCoordinates
        if (coords != null && coords.isAttached) {
            controller.registerCoordinates(item, coords)
            registeredUri = item.uri
        }
    }

    override fun onPlaced(coordinates: LayoutCoordinates) {
        if (lastCoordinates === coordinates && registeredUri == item.uri) return
        lastCoordinates = coordinates
        if (coordinates.isAttached) {
            controller.registerCoordinates(item, coordinates)
            registeredUri = item.uri
        }
    }

    override fun onDetach() {
        controller.unregister(item.uri)
        lastCoordinates = null
        registeredUri = null
    }
}

@Stable
private class VideoRetryState {
    var attempt by mutableIntStateOf(0)
    var scheduled by mutableStateOf(false)
    var unavailable by mutableStateOf(false)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MosaicMediaItem(
    item: MediaItem,
    modifier: Modifier,
    selected: Boolean = false,
    thumbnailSizePx: Int = ThumbnailUtils.THUMBNAIL_DIMENSION,
    dragSelectionController: HomeSlideSelectionController? = null,
    onLongPress: (MediaItem) -> Unit = {},
    onToggleSelection: (MediaItem) -> Unit = {},
    onOpen: (MediaItem) -> Unit
) {
    val context = LocalContext.current
    val cacheVersion = remember(item.dateModifiedSeconds, item.sizeBytes, item.durationMillis, item.isVideo) {
        ThumbnailUtils.thumbnailVersionToken(item)
    }
    var stillImageFailed by remember(item.uri, cacheVersion) { mutableStateOf(false) }
    val videoRetryState = if (item.isVideo) {
        remember(item.uri, cacheVersion) { VideoRetryState() }
    } else {
        null
    }

    if (videoRetryState != null && videoRetryState.scheduled) {
        LaunchedEffect(item.uri, cacheVersion, videoRetryState.attempt) {
            run {
                delay(500L * (videoRetryState.attempt + 1))
                // Evict any bad prepared WebP before retrying so the extractor regenerates it.
                withContext(Dispatchers.IO) {
                    com.amresalehin.emre.core.media.PreparedThumbnailCache.invalidatePrepared(
                        context = context,
                        uri = item.uri,
                        widthPx = thumbnailSizePx,
                        heightPx = thumbnailSizePx,
                        cacheVersion = cacheVersion
                    )
                }
                videoRetryState.scheduled = false
                videoRetryState.attempt = (videoRetryState.attempt + 1).coerceAtMost(2)
            }
        }
    }

    val retryAttempt = videoRetryState?.attempt ?: 0
    val imageRequest = remember(item.uri, cacheVersion, context, thumbnailSizePx, retryAttempt) {
        val request = ThumbnailUtils.buildThumbnailRequest(
            context = context,
            uri = item.uri,
            widthPx = thumbnailSizePx,
            heightPx = thumbnailSizePx,
            cacheVersion = cacheVersion
        )
        if (item.isVideo && retryAttempt > 0) {
            request.newBuilder()
                .memoryCachePolicy(CachePolicy.DISABLED)
                .diskCachePolicy(CachePolicy.DISABLED)
                .build()
        } else {
            request
        }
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
                    Modifier.registerSlideSelectionCoordinates(item, dragSelectionController)
                } else {
                    Modifier
                }
            )
            .then(
                if (dragSelectionController == null) {
                    Modifier.combinedClickable(
                        interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                        indication = ripple(bounded = true, color = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                        onClick = { if (selected) onToggleSelection(item) else onOpen(item) },
                        onLongClick = { onLongPress(item) }
                    )
                } else {
                    Modifier.semantics {
                        onClick {
                            if (selected) onToggleSelection(item) else onOpen(item)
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
                if (videoRetryState != null) {
                    if (videoRetryState.unavailable) videoRetryState.unavailable = false
                } else if (stillImageFailed) {
                    stillImageFailed = false
                }
            },
            onError = {
                if (videoRetryState != null) {
                    if (videoRetryState.attempt < 2 && !videoRetryState.scheduled) {
                        videoRetryState.scheduled = true
                    } else if (videoRetryState.attempt >= 2) {
                        videoRetryState.unavailable = true
                    }
                } else {
                    stillImageFailed = true
                }
            }
        )
        if (!item.isVideo && stillImageFailed) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.6f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Outlined.Photo,
                    contentDescription = "Thumbnail unavailable",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                    modifier = Modifier.size(24.dp)
                )
            }
        }
        if (videoRetryState != null && videoRetryState.unavailable) {
            // Do not leave an unexplained empty tile if every decoder rejects the file.
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.28f)),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        Icons.Outlined.PlayArrow,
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
                Icon(Icons.Outlined.Check, contentDescription = "Selected", modifier = Modifier.padding(4.dp))
            }
        }
        val stackCount = LocalPhotoStackCounts.current[item.uri] ?: 0
        val onStackBadgeClick = LocalPhotoStackBadgeClick.current
        if (stackCount > 1 && !selected) {
            Surface(
                onClick = { onStackBadgeClick?.invoke(item.uri) },
                enabled = onStackBadgeClick != null,
                shape = RoundedCornerShape(10.dp),
                color = Color.Black.copy(alpha = 0.62f),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Layers,
                        contentDescription = "Photo stack",
                        tint = Color.White,
                        modifier = Modifier.size(12.dp)
                    )
                    Text(
                        text = stackCount.toString(),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                }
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
                    Icons.Outlined.PlayArrow,
                    contentDescription = "Video",
                    modifier = Modifier.size(16.dp),
                    tint = Color.White
                )
            }
        }
    }
}
