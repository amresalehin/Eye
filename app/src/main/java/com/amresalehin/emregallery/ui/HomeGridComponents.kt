package com.amresalehin.emregallery.ui

import android.net.Uri
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Size
import coil.size.Precision
import com.amresalehin.emregallery.data.MediaItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Fast scrollbar with an idle-hidden rail, a live section preview, and magnetic
 * section landing. The caller prepares section boundaries alongside its LazyColumn
 * data so no media collection work is performed in pointer or draw callbacks.
 */
private val TileShape = RoundedCornerShape(10.dp)

private data class FastScrollbarMetrics(
    val thumbTopPx: Float = 0f,
    val thumbHeightPx: Float = 0f,
    val canScroll: Boolean = false
)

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
    showMonthBoundaryLabels: Boolean = false,
    dateMarkers: List<FastScrollDateMarker> = emptyList()
) {
    val scope = rememberCoroutineScope()
    var dragging by remember { mutableStateOf(false) }
    var scrollbarVisible by remember { mutableStateOf(false) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val minThumbPx = remember(density) { with(density) { 36.dp.toPx() } }
    val markerHeightPx = remember(density) { with(density) { 26.dp.toPx() } }
    val minGapPx = remember(density) { with(density) { 30.dp.toPx() } }
    val handleHeightPx = remember(density) { with(density) { 48.dp.toPx() } }
    val bubbleHeightPx = remember(density) { with(density) { 38.dp.toPx() } }
    val topContentPaddingPx = remember(density, topContentPadding) {
        with(density) { topContentPadding.toPx() }
    }
    val sectionSnapshot by rememberUpdatedState(sections)
    val scrollInProgress = listState.isScrollInProgress

    // Keep the control visible through the fling/settle phase, then fade it away when idle.
    LaunchedEffect(dragging, scrollInProgress) {
        if (dragging || scrollInProgress) {
            scrollbarVisible = true
        } else {
            delay(300)
            if (!dragging && !listState.isScrollInProgress) {
                scrollbarVisible = false
            }
        }
    }
    val scrollbarAlphaState = animateFloatAsState(
        targetValue = if (scrollbarVisible) 1f else 0f,
        animationSpec = tween(durationMillis = 180),
        label = "fast scrollbar visibility"
    )
    val isOverlayActive by remember {
        derivedStateOf { scrollbarVisible || scrollbarAlphaState.value > 0f }
    }
    val canScroll by remember(listState) {
        derivedStateOf { listState.canScrollBackward || listState.canScrollForward }
    }

    val activeSection by remember(listState, sections) {
        derivedStateOf {
            findActiveFastScrollSection(sections, listState.firstVisibleItemIndex)
        }
    }
    val activeYearMonth by remember(activeSection) {
        derivedStateOf { resolveSectionYearMonth(activeSection) }
    }
    val activeDateMarker by remember(listState, dateMarkers) {
        derivedStateOf {
            findActiveFastScrollDateMarker(dateMarkers, listState.firstVisibleItemIndex)
        }
    }
    val yearMarkers = remember(sections) { buildFastScrollYearMarkers(sections) }
    val yearMarkerByIndex = remember(yearMarkers) { yearMarkers.associateBy { it.itemIndex } }
    val monthMarkers = remember(sections, showMonthBoundaryLabels) {
        if (showMonthBoundaryLabels) buildFastScrollMonthMarkers(sections) else emptyList()
    }
    val monthMarkerByIndex = remember(monthMarkers) { monthMarkers.associateBy { it.itemIndex } }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(top = topContentPadding, bottom = bottomContentPadding)
    ) {
        // The interaction rail remains narrow, but the floating section label is a
        // sibling in this full-width parent so it can measure to the width of its text.
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val viewportHeightPx = with(density) { maxHeight.toPx() }
            // Keep as State and read only inside graphicsLayer / pointerInput lambdas so
            // per-pixel scroll updates stay in the draw phase without recomposing the overlay.
            val metricsState = remember(listState, viewportHeightPx, minThumbPx) {
                derivedStateOf {
                    val layout = listState.layoutInfo
                    val totalItems = layout.totalItemsCount
                    val visibleItems = layout.visibleItemsInfo
                    if (totalItems <= 0 || visibleItems.isEmpty() || viewportHeightPx <= 0f) {
                        FastScrollbarMetrics()
                    } else {
                        val thumbHeight = (viewportHeightPx * visibleItems.size / totalItems.toFloat())
                            .coerceIn(minThumbPx, viewportHeightPx)
                        val maxThumbTravel = (viewportHeightPx - thumbHeight).coerceAtLeast(1f)
                        val firstItem = visibleItems.first()
                        val itemHeight = firstItem.size.coerceAtLeast(1).toFloat()
                        val subItemFraction = (
                            listState.firstVisibleItemScrollOffset.toFloat() / itemHeight
                        ).coerceIn(0f, 1f)
                        val continuousIndex = listState.firstVisibleItemIndex.toFloat() + subItemFraction
                        val maxIndex = (totalItems - visibleItems.size).coerceAtLeast(1).toFloat()
                        val scrollFraction = (continuousIndex / maxIndex).coerceIn(0f, 1f)
                        FastScrollbarMetrics(
                            thumbTopPx = maxThumbTravel * scrollFraction,
                            thumbHeightPx = thumbHeight,
                            canScroll = listState.canScrollBackward || listState.canScrollForward
                        )
                    }
                }
            }

            // Year/month marker lists exclude pixel offsets so derivedStateOf only
            // recomposes when a boundary header enters or leaves the viewport.
            val visibleYearMarkers by remember(
                listState,
                yearMarkerByIndex,
                activeYearMonth,
                viewportHeightPx,
                topContentPaddingPx,
                isOverlayActive
            ) {
                derivedStateOf {
                    if (!isOverlayActive || yearMarkerByIndex.isEmpty()) {
                        emptyList()
                    } else {
                        val maxTop = (viewportHeightPx - markerHeightPx).coerceAtLeast(0f)
                        val activeYearLabel = activeYearMonth?.first?.toString()
                        val spaced = ArrayList<FastScrollYearMarker>()
                        var lastTop = Float.NEGATIVE_INFINITY
                        // visibleItemsInfo is already ordered top-to-bottom by viewport offset.
                        for (item in listState.layoutInfo.visibleItemsInfo) {
                            val marker = yearMarkerByIndex[item.index] ?: continue
                            if (marker.label == activeYearLabel) continue
                            val markerTop = item.offset.toFloat() - topContentPaddingPx
                            if (markerTop < 0f || markerTop > maxTop) continue
                            if (spaced.isEmpty() || markerTop - lastTop >= minGapPx) {
                                spaced += marker
                                lastTop = markerTop
                            }
                        }
                        spaced
                    }
                }
            }

            val visibleMonthBoundaryMarkers by remember(
                listState,
                monthMarkerByIndex,
                activeYearMonth,
                viewportHeightPx,
                topContentPaddingPx,
                showMonthBoundaryLabels,
                isOverlayActive
            ) {
                derivedStateOf {
                    if (!isOverlayActive || !showMonthBoundaryLabels || monthMarkerByIndex.isEmpty()) {
                        emptyList()
                    } else {
                        val maxTop = (viewportHeightPx - markerHeightPx).coerceAtLeast(0f)
                        val activeYear = activeYearMonth?.first
                        val activeMonth = activeYearMonth?.second
                        val spaced = ArrayList<FastScrollMonthMarker>()
                        var lastTop = Float.NEGATIVE_INFINITY
                        // visibleItemsInfo is already ordered top-to-bottom by viewport offset.
                        for (item in listState.layoutInfo.visibleItemsInfo) {
                            val marker = monthMarkerByIndex[item.index] ?: continue
                            if (marker.year == activeYear && marker.month == activeMonth) continue
                            val markerTop = item.offset.toFloat() - topContentPaddingPx
                            if (markerTop < 0f || markerTop > maxTop) continue
                            if (spaced.isEmpty() || markerTop - lastTop >= minGapPx) {
                                spaced += marker
                                lastTop = markerTop
                            }
                        }
                        spaced
                    }
                }
            }

            if (isOverlayActive) {
                if (showMonthBoundaryLabels) {
                    visibleMonthBoundaryMarkers.forEach { marker ->
                        key(marker.itemIndex) {
                        Surface(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .offset(x = (-44).dp)
                                .widthIn(min = 44.dp, max = 88.dp)
                                .graphicsLayer {
                                    val visibleItem = listState.layoutInfo.visibleItemsInfo
                                        .firstOrNull { it.index == marker.itemIndex }
                                    if (visibleItem != null) {
                                        val maxTop = (viewportHeightPx - markerHeightPx).coerceAtLeast(0f)
                                        translationY = (visibleItem.offset.toFloat() - topContentPaddingPx)
                                            .coerceIn(0f, maxTop)
                                        alpha = scrollbarAlphaState.value
                                    } else {
                                        alpha = 0f
                                    }
                                },
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            contentColor = MaterialTheme.colorScheme.onSurface,
                            shadowElevation = 2.dp
                        ) {
                            Text(
                                text = marker.label,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Medium,
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        }
                    }
                } else {
                    visibleYearMarkers.forEach { marker ->
                        key(marker.itemIndex) {
                        Surface(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .offset(x = (-44).dp)
                                .widthIn(min = 48.dp)
                                .graphicsLayer {
                                    val visibleItem = listState.layoutInfo.visibleItemsInfo
                                        .firstOrNull { it.index == marker.itemIndex }
                                    if (visibleItem != null) {
                                        val maxTop = (viewportHeightPx - markerHeightPx).coerceAtLeast(0f)
                                        translationY = (visibleItem.offset.toFloat() - topContentPaddingPx)
                                            .coerceIn(0f, maxTop)
                                        alpha = scrollbarAlphaState.value
                                    } else {
                                        alpha = 0f
                                    }
                                },
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            contentColor = MaterialTheme.colorScheme.onSurface,
                            shadowElevation = 2.dp
                        ) {
                            Text(
                                text = marker.label,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Medium,
                                textAlign = TextAlign.Center,
                                maxLines = 1
                            )
                        }
                        }
                    }
                }

                // Compact two-arrow fast-scroll grip at the current thumb position.
                if (canScroll) {
                    Surface(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .width(34.dp)
                            .height(48.dp)
                            .graphicsLayer {
                                val currentMetrics = metricsState.value
                                translationY = (
                                    currentMetrics.thumbTopPx + currentMetrics.thumbHeightPx / 2f - handleHeightPx / 2f
                                ).coerceIn(0f, (viewportHeightPx - handleHeightPx).coerceAtLeast(0f))
                                alpha = scrollbarAlphaState.value
                            },
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = thumbColor,
                        shadowElevation = 4.dp
                    ) {
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.KeyboardArrowUp,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Icon(
                                imageVector = Icons.Default.KeyboardArrowDown,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }

                val previewDate = activeDateMarker?.label
                if (canScroll && !previewDate.isNullOrBlank()) {
                    Surface(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .offset(x = (-44).dp)
                            .widthIn(max = 168.dp)
                            .wrapContentWidth()
                            .graphicsLayer {
                                val currentMetrics = metricsState.value
                                translationY = (
                                    currentMetrics.thumbTopPx + currentMetrics.thumbHeightPx / 2f - bubbleHeightPx / 2f
                                ).coerceIn(0f, (viewportHeightPx - bubbleHeightPx).coerceAtLeast(0f))
                                alpha = scrollbarAlphaState.value
                            },
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        shadowElevation = 4.dp
                    ) {
                        Text(
                            text = previewDate,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // Keep hit testing local to the visible grip. The empty track and the rest
            // of the right edge must remain part of the gallery's normal touch surface.
            val thumbTouchTargetHeightPx = remember(density) { with(density) { 56.dp.toPx() } }
            val thumbTouchTargetTop: (FastScrollbarMetrics) -> Float = { current ->
                val visualThumbTop = (
                    current.thumbTopPx + current.thumbHeightPx / 2f - handleHeightPx / 2f
                ).coerceIn(0f, (viewportHeightPx - handleHeightPx).coerceAtLeast(0f))
                (
                    visualThumbTop - (thumbTouchTargetHeightPx - handleHeightPx) / 2f
                ).coerceIn(0f, (viewportHeightPx - thumbTouchTargetHeightPx).coerceAtLeast(0f))
            }

            if (isOverlayActive && canScroll) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .width(48.dp)
                        .height(56.dp)
                        .graphicsLayer {
                            translationY = thumbTouchTargetTop(metricsState.value)
                        }
                        .pointerInput(
                            listState,
                            sections,
                            metricsState,
                            viewportHeightPx,
                            handleHeightPx,
                            thumbTouchTargetHeightPx
                        ) {
                            var grabOffsetPx = 0f
                            var targetChannel: Channel<Int>? = null
                            var scrollJob: Job? = null
                            var lastQueuedTarget = Int.MIN_VALUE

                            detectDragGestures(
                                onDragStart = { offset ->
                                    dragging = true
                                    val current = metricsState.value
                                    val pointerTrackY = thumbTouchTargetTop(current) + offset.y
                                    grabOffsetPx = (pointerTrackY - current.thumbTopPx)
                                        .coerceIn(0f, current.thumbHeightPx)

                                    // One conflated consumer handles the drag. Pointer updates
                                    // replace stale targets instead of cancelling/restarting a
                                    // scroll coroutine for every motion event.
                                    val channel = Channel<Int>(capacity = Channel.CONFLATED)
                                    targetChannel = channel
                                    lastQueuedTarget = Int.MIN_VALUE
                                    scrollJob = scope.launch {
                                        for (target in channel) {
                                            listState.scrollToItem(target)
                                        }
                                    }
                                },
                                onDragEnd = {
                                    dragging = false
                                    targetChannel?.close()
                                    targetChannel = null
                                    scrollJob = null
                                },
                                onDragCancel = {
                                    dragging = false
                                    targetChannel?.close()
                                    targetChannel = null
                                    scrollJob?.cancel()
                                    scrollJob = null
                                },
                                onDrag = { change, _ ->
                                    change.consume()
                                    val layout = listState.layoutInfo
                                    val totalItems = layout.totalItemsCount
                                    val visibleCount = layout.visibleItemsInfo.size
                                    val trackHeight = size.height.toFloat()
                                    val current = metricsState.value
                                    if (totalItems > visibleCount && visibleCount > 0 && trackHeight > 0f) {
                                        val thumbHeight = current.thumbHeightPx.coerceIn(minThumbPx, trackHeight)
                                        val maxThumbTravel = (trackHeight - thumbHeight).coerceAtLeast(1f)
                                        val pointerTrackY = thumbTouchTargetTop(current) + change.position.y
                                        val desiredThumbTop = (pointerTrackY - grabOffsetPx)
                                            .coerceIn(0f, maxThumbTravel)
                                        val maxItemIndex = (totalItems - visibleCount).coerceAtLeast(1)
                                        var targetIndex = (
                                            desiredThumbTop / maxThumbTravel * maxItemIndex
                                        ).roundToInt()

                                        // Magnetic landing: gently pull the thumb onto nearby section starts.
                                        val magnetRadiusPx = with(density) { 22.dp.toPx() }
                                        val nearestSection = sectionSnapshot.minByOrNull { section ->
                                            val sectionTop = (
                                                section.itemIndex.toFloat() / maxItemIndex.toFloat()
                                            ).coerceIn(0f, 1f) * maxThumbTravel
                                            abs(sectionTop - desiredThumbTop)
                                        }
                                        if (nearestSection != null) {
                                            val sectionTop = (
                                                nearestSection.itemIndex.toFloat() / maxItemIndex.toFloat()
                                            ).coerceIn(0f, 1f) * maxThumbTravel
                                            if (abs(sectionTop - desiredThumbTop) <= magnetRadiusPx) {
                                                targetIndex = nearestSection.itemIndex
                                            }
                                        }

                                        val target = targetIndex.coerceIn(0, totalItems - 1)
                                        if (target != lastQueuedTarget) {
                                            lastQueuedTarget = target
                                            targetChannel?.trySend(target)
                                        }
                                    }
                                }
                            )
                        }
                )
            }
        }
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

@Composable
fun HomeGroupHeader(group: DayGroup) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 6.dp)
    ) {
        Text(
            text = group.dayLabel,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(Modifier.width(10.dp))
        Text(
            text = group.items.size.toString() + (if (group.items.size == 1) " item" else " items"),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
fun JustifiedMosaicRow(
    items: List<MediaItem>,
    containerWidth: Dp,
    rowIndex: Int,
    isSquare: Boolean,
    selectedUris: Set<String> = emptySet(),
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
                onLongPress = { onLongPress(item) },
                onToggleSelection = { onToggleSelection(item) },
                onOpen = onOpen
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MosaicMediaItem(
    item: MediaItem,
    modifier: Modifier,
    selected: Boolean = false,
    onLongPress: () -> Unit = {},
    onToggleSelection: () -> Unit = {},
    onOpen: (MediaItem) -> Unit
) {
    val context = LocalContext.current
    val imageRequest = remember(item.uri, context) {
        ThumbnailUtils.buildThumbnailRequest(context, item.uri)
    }

    val interactionSource = remember { MutableInteractionSource() }
    val primaryColor = MaterialTheme.colorScheme.primary
    val tileRipple = remember(primaryColor) {
        ripple(bounded = true, color = primaryColor.copy(alpha = 0.35f))
    }
    val isHiddenForViewer by remember(item.uri) {
        derivedStateOf { ThumbnailBoundsTracker.activeViewerUri == item.uri }
    }

    Box(
        modifier = modifier
            .trackThumbnailBounds(item.uri)
            .clip(TileShape)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .border(
                width = 1.5.dp,
                color = if (selected) primaryColor else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                shape = TileShape
            )
            .combinedClickable(
                interactionSource = interactionSource,
                indication = tileRipple,
                onClick = { if (selected) onToggleSelection() else onOpen(item) },
                onLongClick = { onLongPress() }
            )
    ) {
        AsyncImage(
            model = imageRequest,
            contentDescription = item.name,
            modifier = if (isHiddenForViewer) {
                Modifier.fillMaxSize().graphicsLayer { alpha = 0f }
            } else {
                Modifier.fillMaxSize()
            },
            contentScale = ContentScale.Crop
        )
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
        if (item.isVideo && !isHiddenForViewer) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(6.dp)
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
