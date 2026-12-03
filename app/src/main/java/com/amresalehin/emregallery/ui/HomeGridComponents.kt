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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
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
private data class FastScrollbarMetrics(
    val thumbTopPx: Float = 0f,
    val thumbHeightPx: Float = 0f,
    val canScroll: Boolean = false
)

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

private fun fastScrollbarMetrics(
    listState: LazyListState,
    viewportHeightPx: Float,
    minThumbPx: Float
): FastScrollbarMetrics {
    val layout = listState.layoutInfo
    val totalItems = layout.totalItemsCount
    val visibleItems = layout.visibleItemsInfo
    if (totalItems <= 0 || visibleItems.isEmpty() || viewportHeightPx <= 0f) {
        return FastScrollbarMetrics()
    }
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
    return FastScrollbarMetrics(
        thumbTopPx = maxThumbTravel * scrollFraction,
        thumbHeightPx = thumbHeight,
        canScroll = listState.canScrollBackward || listState.canScrollForward
    )
}

// Ignore tiny touch/scroll nudges. Two list-item boundaries are a useful
// threshold for meaningful movement without delaying the pill through a long fling.
internal const val NORMAL_SCROLL_DATE_PILL_REVEAL_ITEM_DELTA = 2

internal fun hasReachedNormalScrollDatePillThreshold(
    startingItemIndex: Int,
    currentItemIndex: Int
): Boolean = abs(currentItemIndex - startingItemIndex) >= NORMAL_SCROLL_DATE_PILL_REVEAL_ITEM_DELTA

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
    val minThumbPx = remember(density) { with(density) { 36.dp.toPx() } }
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

    // Dragging reveals the date pill immediately. During ordinary scrolling,
    // wait for two item boundaries. Keep the same scroll session across brief idle
    // gaps so a short pause/resume cannot hide and flash the pill again.
    LaunchedEffect(dragging, listState) {
        var sessionStartItemIndex: Int? = null
        var pillRevealedForSession = false
        var hideJob: Job? = null

        snapshotFlow {
            listState.isScrollInProgress to listState.firstVisibleItemIndex
        }.collect { (isScrolling, currentItemIndex) ->
            when {
                dragging -> {
                    hideJob?.cancel()
                    hideJob = null
                    normalScrollPillVisible = false
                    sessionStartItemIndex = null
                    pillRevealedForSession = false
                }

                isScrolling -> {
                    // Cancel a pending hide, but preserve the session's original
                    // starting index and reveal state across brief interruptions.
                    hideJob?.cancel()
                    hideJob = null
                    if (sessionStartItemIndex == null) {
                        sessionStartItemIndex = currentItemIndex
                        pillRevealedForSession = false
                    }
                    val startingItemIndex = sessionStartItemIndex
                    if (
                        !pillRevealedForSession &&
                        startingItemIndex != null &&
                        hasReachedNormalScrollDatePillThreshold(
                            startingItemIndex,
                            currentItemIndex
                        )
                    ) {
                        normalScrollPillVisible = true
                        pillRevealedForSession = true
                    }
                }

                else -> {
                    // Only a full 300 ms idle period ends the current session.
                    hideJob?.cancel()
                    hideJob = launch {
                        delay(300)
                        if (!dragging && !listState.isScrollInProgress) {
                            normalScrollPillVisible = false
                            sessionStartItemIndex = null
                            pillRevealedForSession = false
                        }
                    }
                }
            }
        }
    }

    val scrollbarAlpha by animateFloatAsState(
        targetValue = if (scrollbarVisible) 1f else 0f,
        animationSpec = tween(durationMillis = 180),
        label = "fast scrollbar visibility"
    )
    val activePreviewSection by remember(listState, previewSections) {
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
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val viewportHeightPx = with(density) { maxHeight.toPx() }
            // Only the boolean is read during composition. Thumb position is sampled
            // in draw so a fling does not recompose this overlay on every frame.
            val canScroll by remember(listState) {
                derivedStateOf { listState.canScrollBackward || listState.canScrollForward }
            }

            Box(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight()
                    .width(36.dp)
                    .pointerInput(listState, sections) {
                        var grabOffsetPx = 0f
                        var scrollJob: Job? = null
                        detectDragGestures(
                            onDragStart = { offset ->
                                dragging = true
                                val current = fastScrollbarMetrics(listState, size.height.toFloat(), minThumbPx)
                                val thumbBottom = current.thumbTopPx + current.thumbHeightPx
                                grabOffsetPx = if (
                                    current.canScroll &&
                                    offset.y >= current.thumbTopPx &&
                                    offset.y <= thumbBottom
                                ) {
                                    offset.y - current.thumbTopPx
                                } else {
                                    current.thumbHeightPx / 2f
                                }
                            },
                            onDragEnd = {
                                dragging = false
                                scrollJob?.cancel()
                            },
                            onDragCancel = {
                                dragging = false
                                scrollJob?.cancel()
                            },
                            onDrag = { change, _ ->
                                change.consume()
                                val layout = listState.layoutInfo
                                val totalItems = layout.totalItemsCount
                                val visibleCount = layout.visibleItemsInfo.size
                                val trackHeight = size.height.toFloat()
                                if (totalItems > visibleCount && visibleCount > 0 && trackHeight > 0f) {
                                    val current = fastScrollbarMetrics(listState, trackHeight, minThumbPx)
                                    val thumbHeight = current.thumbHeightPx.coerceIn(minThumbPx, trackHeight)
                                    val maxThumbTravel = (trackHeight - thumbHeight).coerceAtLeast(1f)
                                    val desiredThumbTop = (change.position.y - grabOffsetPx)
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
                                    scrollJob?.cancel()
                                    scrollJob = scope.launch { listState.scrollToItem(target) }
                                }
                            }
                        )
                    }
            ) {
                Canvas(
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer { alpha = scrollbarAlpha }
                ) {
                    val metrics = fastScrollbarMetrics(listState, size.height, minThumbPx)
                    val totalItems = listState.layoutInfo.totalItemsCount
                    val visibleItems = listState.layoutInfo.visibleItemsInfo
                    if (!metrics.canScroll || totalItems <= 0 || visibleItems.isEmpty()) return@Canvas

                    // Show section dots only while the scrollbar is visible.
                    // Their positions use the same normalized list geometry as the thumb.
                    val thumbHeight = metrics.thumbHeightPx.coerceAtMost(size.height)
                    val maxThumbTravel = (size.height - thumbHeight).coerceAtLeast(1f)
                    val maxItemIndex = (totalItems - visibleItems.size).coerceAtLeast(1).toFloat()
                    val markerX = size.width - 4.dp.toPx()
                    val activeItemIndex = findActiveFastScrollSection(
                        sectionSnapshot,
                        listState.firstVisibleItemIndex
                    )?.itemIndex
                    // A day-grouped library can have hundreds of sections. Drawing every
                    // marker on each frame costs more than the thumb itself, so keep a cap.
                    sectionSnapshot.forEachIndexed { index, section ->
                        val drawMarker = shouldDrawFastScrollMarker(
                            index = index,
                            markerCount = sectionSnapshot.size,
                            sectionItemIndex = section.itemIndex,
                            activeItemIndex = activeItemIndex
                        )
                        if (drawMarker && section.itemIndex in 0 until totalItems) {
                            val markerTop = (
                                section.itemIndex.toFloat() / maxItemIndex
                            ).coerceIn(0f, 1f) * maxThumbTravel
                            val markerY = (markerTop + thumbHeight / 2f).coerceIn(0f, size.height)
                            val isActive = activeItemIndex == section.itemIndex
                            drawCircle(
                                color = thumbColor.copy(alpha = if (isActive) 0.98f else 0.58f),
                                radius = if (isActive) 2.25.dp.toPx() else 1.6.dp.toPx(),
                                center = Offset(markerX, markerY)
                            )
                        }
                    }

                    val thumbWidth = if (dragging || scrollInProgress) 7.dp.toPx() else 4.dp.toPx()
                    val thumbTop = metrics.thumbTopPx.coerceIn(0f, size.height - thumbHeight)
                    drawRoundRect(
                        color = thumbColor.copy(alpha = if (dragging || scrollInProgress) 0.98f else 0.78f),
                        topLeft = Offset(size.width - thumbWidth, thumbTop),
                        size = androidx.compose.ui.geometry.Size(thumbWidth, thumbHeight),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(thumbWidth / 2f)
                    )
                }
            }

            val previewSection = activePreviewSection
            val pillAlpha = scrollbarAlpha
            if ((dragging || normalScrollPillVisible) && canScroll && previewSection != null) {
                Surface(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = (-44).dp)
                        .offset {
                            val metrics = fastScrollbarMetrics(listState, viewportHeightPx, minThumbPx)
                            val bubbleHeightPx = 42.dp.toPx()
                            val bubbleTopPx = (
                                metrics.thumbTopPx + metrics.thumbHeightPx / 2f - bubbleHeightPx / 2f
                            ).coerceIn(0f, (viewportHeightPx - bubbleHeightPx).coerceAtLeast(0f))
                            IntOffset(0, bubbleTopPx.roundToInt())
                        }
                        .widthIn(min = 112.dp, max = 184.dp)
                        .heightIn(min = 42.dp)
                        .graphicsLayer { alpha = pillAlpha },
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
fun HomeGroupHeader(
    group: DayGroup,
    isExpanded: Boolean,
    onToggleExpand: () -> Unit
) {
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
        Spacer(Modifier.weight(1f))
        IconButton(
            onClick = onToggleExpand,
            modifier = Modifier.size(36.dp)
        ) {
            Icon(
                imageVector = if (isExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                contentDescription = if (isExpanded) "Collapse group" else "Expand group",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(22.dp)
            )
        }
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
    onOpen: (MediaItem) -> Unit,
    onThumbnailSettled: (String) -> Unit = {}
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
                onOpen = onOpen,
                onThumbnailSettled = onThumbnailSettled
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
    onOpen: (MediaItem) -> Unit,
    onThumbnailSettled: (String) -> Unit = {}
) {
    val context = LocalContext.current
    var videoRetryAttempt by remember(item.uri) { mutableIntStateOf(0) }
    var videoRetryScheduled by remember(item.uri) { mutableStateOf(false) }
    var videoPreviewUnavailable by remember(item.uri) { mutableStateOf(false) }
    var hasReportedThumbnailResult by remember(item.uri) { mutableStateOf(false) }
    val reportThumbnailResult = {
        if (!hasReportedThumbnailResult) {
            hasReportedThumbnailResult = true
            onThumbnailSettled(item.uri)
        }
    }

    LaunchedEffect(item.uri, videoRetryScheduled, videoRetryAttempt) {
        if (videoRetryScheduled && item.isVideo) {
            delay(500L * (videoRetryAttempt + 1))
            videoRetryScheduled = false
            videoRetryAttempt = (videoRetryAttempt + 1).coerceAtMost(2)
        }
    }

    val imageRequest = remember(item.uri, context, videoRetryAttempt) {
        val request = ThumbnailUtils.buildThumbnailRequest(context, item.uri)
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

    Box(
        modifier = modifier
            .trackThumbnailBounds(item.uri)
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .border(
                width = 1.5.dp,
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                shape = RoundedCornerShape(10.dp)
            )
            .combinedClickable(
                interactionSource = interactionSource,
                indication = ripple(bounded = true, color = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                onClick = { if (selected) onToggleSelection() else onOpen(item) },
                onLongClick = { onLongPress() }
            )
    ) {
        AsyncImage(
            model = imageRequest,
            contentDescription = item.name,
            modifier = Modifier.fillMaxSize().graphicsLayer {
                alpha = if (ThumbnailBoundsTracker.activeViewerUri == item.uri) 0f else 1f
            },
            contentScale = ContentScale.Crop,
            onSuccess = {
                videoPreviewUnavailable = false
                reportThumbnailResult()
            },
            onError = {
                if (item.isVideo) {
                    if (videoRetryAttempt < 2 && !videoRetryScheduled) {
                        videoRetryScheduled = true
                    } else if (videoRetryAttempt >= 2) {
                        videoPreviewUnavailable = true
                        reportThumbnailResult()
                    }
                } else {
                    reportThumbnailResult()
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
                    .graphicsLayer {
                        alpha = if (ThumbnailBoundsTracker.activeViewerUri == item.uri) 0f else 1f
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
