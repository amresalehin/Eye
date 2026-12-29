package com.amresalehin.emre.bookmarks

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.filled.CalendarToday
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Fullscreen
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs
import kotlin.math.sqrt

@Composable
internal fun StackDetailTopBar(
    clip: WebClipRecord,
    isTrashed: Boolean,
    activeVisual: BookmarkVisualMedia?,
    menuExpanded: Boolean,
    onMenuExpandedChange: (Boolean) -> Unit,
    onBack: () -> Unit,
    onOpenReader: () -> Unit,
    onOpenVisual: (BookmarkVisualMedia) -> Unit,
    onOpenUrl: (String) -> Unit,
    onRefresh: () -> Unit,
    onScreenshot: () -> Unit,
    onTogglePin: () -> Unit,
    onToggleArchive: () -> Unit,
    onMoveToTrash: () -> Unit,
    onRestoreFromTrash: () -> Unit,
    onDeleteForever: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
            shadowElevation = 8.dp,
            tonalElevation = 6.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
            modifier = Modifier.size(44.dp)
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                    contentDescription = "Back",
                    tint = MaterialTheme.colorScheme.onSurface
                )
            }
        }

        Box {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                shadowElevation = 8.dp,
                tonalElevation = 6.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                modifier = Modifier.size(44.dp)
            ) {
                IconButton(onClick = { onMenuExpandedChange(true) }) {
                    Icon(
                        imageVector = Icons.Outlined.MoreVert,
                        contentDescription = "More options",
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { onMenuExpandedChange(false) }
            ) {
                DropdownMenuItem(
                    text = { Text("Reader") },
                    leadingIcon = { Icon(Icons.Filled.MenuBook, null) },
                    onClick = {
                        onMenuExpandedChange(false)
                        onOpenReader()
                    }
                )
                if (activeVisual != null) {
                    DropdownMenuItem(
                        text = { Text("Full Screen") },
                        leadingIcon = { Icon(Icons.Outlined.Fullscreen, null) },
                        onClick = {
                            onMenuExpandedChange(false)
                            onOpenVisual(activeVisual)
                        }
                    )
                }
                if (!clip.url.isNullOrBlank()) {
                    DropdownMenuItem(
                        text = { Text("Open") },
                        leadingIcon = { Icon(Icons.AutoMirrored.Filled.OpenInNew, null) },
                        onClick = {
                            onMenuExpandedChange(false)
                            onOpenUrl(clip.url)
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Refresh") },
                        leadingIcon = { Icon(Icons.Outlined.Refresh, null) },
                        onClick = {
                            onMenuExpandedChange(false)
                            onRefresh()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Screenshot") },
                        leadingIcon = { Icon(Icons.Filled.CameraAlt, null) },
                        onClick = {
                            onMenuExpandedChange(false)
                            onScreenshot()
                        }
                    )
                }
                HorizontalDivider()
                DropdownMenuItem(
                    text = { Text(if (clip.isPinned) "Unpin" else "Pin") },
                    leadingIcon = { Icon(Icons.Filled.PushPin, null) },
                    onClick = {
                        onMenuExpandedChange(false)
                        onTogglePin()
                    }
                )
                if (isTrashed) {
                    DropdownMenuItem(
                        text = { Text("Restore") },
                        leadingIcon = { Icon(Icons.Outlined.Refresh, null) },
                        onClick = {
                            onMenuExpandedChange(false)
                            onRestoreFromTrash()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Delete", color = MaterialTheme.colorScheme.error) },
                        leadingIcon = {
                            Icon(Icons.Outlined.Delete, null, tint = MaterialTheme.colorScheme.error)
                        },
                        onClick = {
                            onMenuExpandedChange(false)
                            onDeleteForever()
                        }
                    )
                } else {
                    DropdownMenuItem(
                        text = { Text(if (clip.isArchived) "Unarchive" else "Archive") },
                        leadingIcon = { Icon(Icons.Outlined.Archive, null) },
                        onClick = {
                            onMenuExpandedChange(false)
                            onToggleArchive()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Trash", color = MaterialTheme.colorScheme.error) },
                        leadingIcon = {
                            Icon(Icons.Outlined.Delete, null, tint = MaterialTheme.colorScheme.error)
                        },
                        onClick = {
                            onMenuExpandedChange(false)
                            onMoveToTrash()
                        }
                    )
                }
            }
        }
    }
}

@Composable
internal fun StackCardDeck(
    clip: WebClipRecord,
    faviconUrl: String?,
    visualItems: List<BookmarkVisualMedia>,
    activeIndex: Int,
    isCapturingScreenshot: Boolean,
    dragOffsetX: Animatable<Float, AnimationVector1D>,
    dragOffsetY: Animatable<Float, AnimationVector1D>,
    sheetOffsetPx: Animatable<Float, AnimationVector1D>,
    collapsedOffsetPx: Float,
    expandedOffsetPx: Float,
    onIndexChange: (Int) -> Unit,
    onOpenVisual: (BookmarkVisualMedia) -> Unit,
    onReadClick: () -> Unit,
    onCaptureScreenshot: (() -> Unit)?,
    onSettleSheet: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current.density

    Column(
        modifier = modifier.padding(bottom = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentAlignment = Alignment.Center
        ) {
            if (visualItems.isEmpty()) {
                BookmarkTypographicDeckCard(
                    clip = clip,
                    faviconUrl = faviconUrl,
                    isCapturingScreenshot = isCapturingScreenshot,
                    onReadClick = onReadClick,
                    onCaptureScreenshot = onCaptureScreenshot
                )
            } else {
                val maxDepth = 3
                val maxVisibleIndex = (activeIndex + maxDepth).coerceAtMost(visualItems.size - 1)
                val dragDistance = sqrt(
                    dragOffsetX.value * dragOffsetX.value + dragOffsetY.value * dragOffsetY.value
                )
                val swipeProgress = (dragDistance / 350f).coerceIn(0f, 1f)

                for (i in maxVisibleIndex downTo activeIndex) {
                    val depth = i - activeIndex
                    val item = visualItems[i]

                    val cardScale = when (depth) {
                        0 -> 1.0f
                        1 -> 0.93f + (1.0f - 0.93f) * swipeProgress
                        2 -> 0.86f + (0.93f - 0.86f) * swipeProgress
                        else -> 0.80f + (0.86f - 0.80f) * swipeProgress
                    }
                    val cardRotZ = when (depth) {
                        0 -> dragOffsetX.value * 0.04f
                        1 -> 3.5f * (1f - swipeProgress)
                        2 -> -4.5f + (3.5f - -4.5f) * swipeProgress
                        else -> 5.5f + (-4.5f - 5.5f) * swipeProgress
                    }
                    val cardTransX = when (depth) {
                        0 -> dragOffsetX.value
                        1 -> (14f * density) * (1f - swipeProgress)
                        2 -> (-16f * density) + ((14f * density) - (-16f * density)) * swipeProgress
                        else -> (18f * density) + ((-16f * density) - (18f * density)) * swipeProgress
                    }
                    val cardTransY = when (depth) {
                        0 -> dragOffsetY.value
                        1 -> (8f * density) * (1f - swipeProgress)
                        2 -> (16f * density) + ((8f * density) - (16f * density)) * swipeProgress
                        else -> (24f * density) + ((16f * density) - (24f * density)) * swipeProgress
                    }
                    val cardAlpha = when (depth) {
                        0 -> (1f - swipeProgress * 0.25f).coerceIn(0.75f, 1f)
                        else -> (0.88f + 0.12f * swipeProgress).coerceIn(0.88f, 1f)
                    }
                    val cardElevation = when (depth) {
                        0 -> 16.dp
                        1 -> 10.dp
                        2 -> 6.dp
                        else -> 3.dp
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                scaleX = cardScale
                                scaleY = cardScale
                                rotationZ = cardRotZ
                                translationX = cardTransX
                                translationY = cardTransY
                                alpha = cardAlpha
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        BookmarkDeckVisualCard(
                            item = item,
                            refererUrl = clip.url,
                            elevation = cardElevation,
                            modifier = if (depth == 0) {
                                Modifier.pointerInput(activeIndex, visualItems.size, collapsedOffsetPx, expandedOffsetPx) {
                                    awaitEachGesture {
                                        val down = awaitFirstDown(requireUnconsumed = true)
                                        var hasMoved = false
                                        // 0 = undecided, 1 = horizontal card swipe, 2 = vertical sheet drag
                                        var gestureAxis = 0
                                        var dragDeltaX = 0f
                                        var dragDeltaY = 0f
                                        var lastVerticalDelta = 0f
                                        val touchSlop = viewConfiguration.touchSlop
                                        val singleCardDamping = if (visualItems.size <= 1) 0.35f else 1f

                                        while (true) {
                                            val event = awaitPointerEvent()
                                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                            if (change.changedToUp()) {
                                                change.consume()
                                                break
                                            }
                                            val posDelta = change.positionChange()
                                            if (posDelta != Offset.Zero) {
                                                dragDeltaX += posDelta.x
                                                dragDeltaY += posDelta.y
                                                if (!hasMoved) {
                                                    val dist = sqrt(dragDeltaX * dragDeltaX + dragDeltaY * dragDeltaY)
                                                    if (dist > touchSlop) {
                                                        hasMoved = true
                                                        gestureAxis = if (abs(dragDeltaY) > abs(dragDeltaX) * 1.15f && dragDeltaY < 0f) {
                                                            2
                                                        } else {
                                                            1
                                                        }
                                                    }
                                                }
                                                if (hasMoved) {
                                                    change.consume()
                                                    if (gestureAxis == 2) {
                                                        lastVerticalDelta = posDelta.y
                                                        val next = (sheetOffsetPx.value + posDelta.y)
                                                            .coerceIn(expandedOffsetPx, collapsedOffsetPx)
                                                        scope.launch { sheetOffsetPx.snapTo(next) }
                                                    } else {
                                                        scope.launch {
                                                            dragOffsetX.snapTo(dragOffsetX.value + posDelta.x * singleCardDamping)
                                                            dragOffsetY.snapTo((dragOffsetY.value + posDelta.y * 0.2f * singleCardDamping).coerceIn(-60f, 60f))
                                                        }
                                                    }
                                                }
                                            }
                                        }

                                        if (!hasMoved) {
                                            onOpenVisual(item)
                                        } else if (gestureAxis == 2) {
                                            onSettleSheet(lastVerticalDelta)
                                        } else {
                                            val offsetX = dragOffsetX.value
                                            if (offsetX < -120f && activeIndex < visualItems.size - 1) {
                                                scope.launch {
                                                    launch { dragOffsetX.animateTo(-1300f, tween(160)) }
                                                    launch { dragOffsetY.animateTo(0f, tween(160)) }
                                                    delay(160)
                                                    onIndexChange((activeIndex + 1).coerceAtMost(visualItems.size - 1))
                                                    dragOffsetX.snapTo(0f)
                                                    dragOffsetY.snapTo(0f)
                                                }
                                            } else if (offsetX > 120f && activeIndex > 0) {
                                                scope.launch {
                                                    launch { dragOffsetX.animateTo(1300f, tween(160)) }
                                                    launch { dragOffsetY.animateTo(0f, tween(160)) }
                                                    delay(160)
                                                    onIndexChange((activeIndex - 1).coerceAtLeast(0))
                                                    dragOffsetX.snapTo(0f)
                                                    dragOffsetY.snapTo(0f)
                                                }
                                            } else {
                                                scope.launch {
                                                    launch {
                                                        dragOffsetX.animateTo(
                                                            0f,
                                                            spring(
                                                                dampingRatio = Spring.DampingRatioMediumBouncy,
                                                                stiffness = Spring.StiffnessMedium
                                                            )
                                                        )
                                                    }
                                                    launch {
                                                        dragOffsetY.animateTo(
                                                            0f,
                                                            spring(
                                                                dampingRatio = Spring.DampingRatioMediumBouncy,
                                                                stiffness = Spring.StiffnessMedium
                                                            )
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            } else {
                                Modifier.clickable {
                                    scope.launch {
                                        dragOffsetX.snapTo(0f)
                                        dragOffsetY.snapTo(0f)
                                        onIndexChange(i)
                                    }
                                }
                            }
                        )
                    }
                }
            }
        }

        // Numeric Page Indicator (monochrome pill)
        if (visualItems.isNotEmpty()) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.92f),
                modifier = Modifier.padding(top = 8.dp, bottom = 10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = "${activeIndex + 1}",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 13.sp
                    )
                    Text(
                        text = " / ${visualItems.size}",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 13.sp
                    )
                }
            }
        }
    }
}

@Composable
internal fun StackPeekDrawer(
    clip: WebClipRecord,
    faviconUrl: String?,
    formattedDateTime: String,
    isRefreshing: Boolean,
    isCapturingScreenshot: Boolean,
    isEnrichingAi: Boolean,
    onExpandReader: () -> Unit,
    onOpenUrl: (String) -> Unit,
    onRefresh: () -> Unit,
    onScreenshot: () -> Unit,
    onAiEnrich: () -> Unit,
    onTagClick: (String) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .navigationBarsPadding()
    ) {
        // Minimal centered drag handle + domain + monochrome Read pill (no expand/collapse arrows)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onExpandReader)
                .padding(horizontal = 20.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .width(40.dp)
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f))
            )
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    if (faviconUrl != null) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier.size(26.dp)
                        ) {
                            AsyncImage(
                                model = faviconUrl,
                                contentDescription = clip.domain,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(4.dp)
                            )
                        }
                    }
                    Text(
                        text = clip.siteName?.takeIf { it.isNotBlank() } ?: clip.domain,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.weight(1f).basicMarquee(iterations = Int.MAX_VALUE)
                    )
                }
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.inverseSurface,
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable(onClick = onExpandReader)
                ) {
                    Text(
                        text = "Read",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.inverseOnSurface,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                    )
                }
            }
        }

        // Peek Body (no nested verticalScroll so vertical drags cleanly expand the Reader sheet)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = clip.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clickable(onClick = onExpandReader)
            )

            if (!clip.summary.isNullOrBlank()) {
                Text(
                    text = clip.summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.clickable(onClick = onExpandReader)
                )
            }

            // Borderless Monochrome Quick Action Pills
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (!clip.url.isNullOrBlank()) {
                    BookmarkPeekActionPill(
                        label = "Open",
                        icon = Icons.AutoMirrored.Filled.OpenInNew,
                        onClick = { onOpenUrl(clip.url) }
                    )
                    BookmarkPeekActionPill(
                        label = if (isRefreshing) "Refreshing…" else "Refresh",
                        icon = Icons.Outlined.Refresh,
                        onClick = onRefresh
                    )
                    BookmarkPeekActionPill(
                        label = if (isCapturingScreenshot) "Capturing…" else "Screenshot",
                        icon = Icons.Filled.CameraAlt,
                        onClick = onScreenshot
                    )
                }
                BookmarkPeekActionPill(
                    label = if (isEnrichingAi) "Enriching…" else "AI",
                    icon = Icons.Outlined.AutoAwesome,
                    onClick = onAiEnrich
                )
            }

            // Saved Date Card (Emre 18.dp surfaceContainerLow monochrome card)
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Filled.CalendarToday,
                        contentDescription = "Saved date",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = formattedDateTime,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            // Borderless Tag Pills
            if (clip.tags.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val aiTagSet = clip.aiTags.map { it.lowercase(Locale.ROOT) }.toSet()
                    clip.tags.forEach { tag ->
                        val isAiTag = tag.lowercase(Locale.ROOT) in aiTagSet
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable { onTagClick(tag) }
                        ) {
                            Text(
                                text = if (isAiTag) "✦ #$tag" else "#$tag",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun BookmarkDeckVisualCard(
    item: BookmarkVisualMedia,
    refererUrl: String?,
    elevation: Dp,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var loadFailed by remember(item.source) { mutableStateOf(false) }

    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        tonalElevation = 8.dp,
        shadowElevation = elevation,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
        modifier = Modifier
            .fillMaxWidth(0.84f)
            .fillMaxHeight(0.94f)
            .clip(RoundedCornerShape(28.dp))
            .then(modifier)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
            contentAlignment = Alignment.Center
        ) {
            if (!loadFailed) {
                AsyncImage(
                    model = buildReaderImageRequest(context, item.source, refererUrl),
                    contentDescription = item.label,
                    contentScale = ContentScale.Fit,
                    alignment = Alignment.Center,
                    onError = { loadFailed = true },
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Column(
                    modifier = Modifier.padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Language,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(30.dp)
                    )
                    Text(
                        text = item.label.ifBlank { "Preview unavailable" },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "Tap to open",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
internal fun BookmarkTypographicDeckCard(
    clip: WebClipRecord,
    faviconUrl: String?,
    isCapturingScreenshot: Boolean,
    onReadClick: () -> Unit,
    onCaptureScreenshot: (() -> Unit)?
) {
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 6.dp,
        shadowElevation = 14.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier = Modifier
            .fillMaxWidth(0.82f)
            .fillMaxHeight(0.94f)
            .clip(RoundedCornerShape(28.dp))
            .clickable(onClick = onReadClick)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(20.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (faviconUrl != null) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.size(26.dp)
                    ) {
                        AsyncImage(
                            model = faviconUrl,
                            contentDescription = clip.domain,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(4.dp)
                        )
                    }
                }
                Text(
                    text = clip.siteName?.takeIf { it.isNotBlank() } ?: clip.domain,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = clip.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
                if (!clip.summary.isNullOrBlank()) {
                    Text(
                        text = clip.summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 8,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (onCaptureScreenshot != null) {
                    BookmarkPeekActionPill(
                        label = if (isCapturingScreenshot) "Capturing…" else "Screenshot",
                        icon = Icons.Filled.CameraAlt,
                        onClick = onCaptureScreenshot
                    )
                }
                BookmarkPeekActionPill(
                    label = "Read",
                    icon = Icons.Filled.MenuBook,
                    onClick = onReadClick
                )
            }
        }
    }
}

@Composable
internal fun BookmarkPeekActionPill(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit
) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier
            .clip(CircleShape)
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(15.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
            )
        }
    }
}
