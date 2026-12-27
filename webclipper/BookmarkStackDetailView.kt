package com.amresalehin.emregallery.pkm.webclipper

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.CalendarToday
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Fullscreen
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.filled.MenuBook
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Saved-Library-style interactive card-stack detail screen for Bookmarks, paired with a
 * swipe-up bottom sheet that expands smoothly to full screen into [WebClipReaderOverlay].
 *
 * Edge cases handled:
 * - Tapping any image in the card stack OR inside the expanded Reader opens full-screen Gallery Viewer.
 * - Text-only bookmarks (0 images/screenshots) auto-expand the Reader on first open while still
 *   allowing the user to pull the sheet down to inspect a typographic preview card & metadata.
 * - NestedScrollConnection prevents scroll-vs-drag conflicts in long articles (sheet only pulls
 *   down when scrolled to the top or dragged by the Reader top bar/handle).
 * - State (`currentIndex`, `isReaderExpanded`) survives navigating out to `Destination.VIEWER` and back.
 */
@Composable
internal fun BookmarkStackDetailOverlay(
    clip: WebClipRecord,
    isTrashed: Boolean = false,
    onDismiss: () -> Unit,
    onOpenBrowser: ((String) -> Unit)?,
    onOpenMedia: ((String, List<String>) -> Unit)? = null,
    onTagClick: ((String) -> Unit)? = null,
    onUpdated: () -> Unit,
    onMoveToTrash: (WebClipRecord) -> Unit = {},
    onRestoreFromTrash: (WebClipRecord) -> Unit = {},
    onDeleteForever: (WebClipRecord) -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current.density

    var bodyMarkdown by remember(clip.file.absolutePath) { mutableStateOf("") }
    var bodyLoaded by remember(clip.file.absolutePath) { mutableStateOf(false) }
    var liveThumbnailUrl by remember(clip.file.absolutePath, clip.thumbnailUrl) {
        mutableStateOf(clip.thumbnailUrl)
    }

    var isRefreshing by remember(clip.file.absolutePath) { mutableStateOf(false) }
    var isCapturingScreenshot by remember(clip.file.absolutePath) { mutableStateOf(false) }
    var isEnrichingAi by remember(clip.file.absolutePath) { mutableStateOf(false) }
    var menuExpanded by remember { mutableStateOf(false) }

    var currentIndex by rememberSaveable(clip.file.absolutePath) { mutableIntStateOf(0) }
    var isReaderExpanded by rememberSaveable(clip.file.absolutePath) { mutableStateOf(false) }
    var didRunInitialAutoExpand by rememberSaveable(clip.file.absolutePath) { mutableStateOf(false) }
    var wasAutoExpandedTextOnly by rememberSaveable(clip.file.absolutePath) { mutableStateOf(false) }

    val readerScrollState = rememberScrollState()

    LaunchedEffect(clip.file.absolutePath, clip.sizeBytes, clip.thumbnailUrl) {
        val loadedBody = withContext(Dispatchers.IO) {
            runCatching { WebClipperEngine.readClipBody(clip.file) }.getOrDefault("")
        }
        bodyMarkdown = loadedBody
        bodyLoaded = true
    }

    val visualItems = remember(clip.file.absolutePath, liveThumbnailUrl, bodyMarkdown) {
        extractBookmarkVisualMedia(clip, bodyMarkdown, liveThumbnailUrl)
    }
    val allViewerUris = remember(visualItems) { visualItems.map { it.viewerUri } }

    // Clamp currentIndex safely whenever visualItems changes (e.g. after refresh)
    LaunchedEffect(visualItems.size) {
        if (visualItems.isEmpty()) {
            currentIndex = 0
        } else if (currentIndex >= visualItems.size) {
            currentIndex = visualItems.lastIndex
        }
    }

    // Auto-expand Reader on first open for text-only bookmarks with zero visual assets
    LaunchedEffect(bodyLoaded, visualItems.isEmpty(), clip.file.absolutePath) {
        if (bodyLoaded && !didRunInitialAutoExpand) {
            didRunInitialAutoExpand = true
            if (visualItems.isEmpty()) {
                isReaderExpanded = true
                wasAutoExpandedTextOnly = true
            }
        }
    }

    fun openExternalUrl(url: String) {
        if (onOpenBrowser != null) {
            onOpenBrowser(url)
        } else {
            runCatching {
                context.startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }
    }

    fun openVisualInViewer(item: BookmarkVisualMedia) {
        if (onOpenMedia != null) {
            val list = allViewerUris.ifEmpty { listOf(item.viewerUri) }
            onOpenMedia(item.viewerUri, list)
        } else {
            val targetUrl = item.source.takeIf {
                it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)
            } ?: clip.url
            if (!targetUrl.isNullOrBlank()) openExternalUrl(targetUrl)
        }
    }

    fun triggerRefresh() {
        val url = clip.url ?: return
        if (isRefreshing) return
        isRefreshing = true
        scope.launch {
            val res = WebClipperEngine.clipUrl(
                context = context,
                url = url,
                fallbackTitle = clip.title,
                existingFileOverride = clip.file,
                forceRefresh = true
            )
            isRefreshing = false
            when (res) {
                is WebClipResult.Saved -> {
                    bodyMarkdown = withContext(Dispatchers.IO) { WebClipperEngine.readClipBody(clip.file) }
                    res.record.thumbnailUrl?.takeIf { it.isNotBlank() }?.let { liveThumbnailUrl = it }
                    Toast.makeText(context, "Refreshed (highlights preserved)", Toast.LENGTH_SHORT).show()
                    onUpdated()
                }
                is WebClipResult.DuplicateSkipped -> {
                    Toast.makeText(context, "Already up to date", Toast.LENGTH_SHORT).show()
                }
                is WebClipResult.Failed -> {
                    Toast.makeText(context, res.message, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    fun triggerScreenshot() {
        if (clip.url.isNullOrBlank() || isCapturingScreenshot) return
        isCapturingScreenshot = true
        scope.launch {
            val res = WebClipperEngine.captureManualScreenshot(context, clip)
            isCapturingScreenshot = false
            when (res) {
                is WebClipResult.Saved -> {
                    liveThumbnailUrl = res.record.thumbnailUrl
                    wasAutoExpandedTextOnly = false
                    Toast.makeText(context, "Screenshot saved", Toast.LENGTH_SHORT).show()
                    onUpdated()
                }
                is WebClipResult.DuplicateSkipped -> {
                    Toast.makeText(context, "Screenshot unchanged", Toast.LENGTH_SHORT).show()
                }
                is WebClipResult.Failed -> {
                    Toast.makeText(context, res.message, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    fun triggerAiEnrich() {
        if (isEnrichingAi) return
        isEnrichingAi = true
        scope.launch {
            val outcome = WebClipperEngine.enrichClipWithAiDetailed(context, clip)
            isEnrichingAi = false
            when (outcome) {
                is WebClipperEngine.AiEnrichmentOutcome.Success -> {
                    Toast.makeText(context, "AI description & tags updated", Toast.LENGTH_SHORT).show()
                    onUpdated()
                }
                is WebClipperEngine.AiEnrichmentOutcome.Failure -> {
                    Toast.makeText(context, "AI enrichment: ${outcome.reason}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    val activeIndex = currentIndex.coerceIn(0, (visualItems.size - 1).coerceAtLeast(0))
    val activeVisual = visualItems.getOrNull(activeIndex)

    val formattedDateTime = remember(clip.createdMillis, clip.publishedIso) {
        val millis = clip.createdMillis.takeIf { it > 0L } ?: System.currentTimeMillis()
        SimpleDateFormat("MMM d, yyyy · h:mm a", Locale.getDefault()).format(Date(millis))
    }
    val faviconUrl = remember(clip.domain) {
        val d = clip.domain.trim()
        if (d.isNotBlank() && d != "note" && d != "local") {
            "https://www.google.com/s2/favicons?domain=$d&sz=64"
        } else {
            null
        }
    }

    val dragOffsetX = remember { Animatable(0f) }
    val dragOffsetY = remember { Animatable(0f) }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        val fullHeightPx = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        val collapsedOffsetPx = (fullHeightPx * 0.74f).coerceIn(220f, fullHeightPx - 180f)
        val expandedOffsetPx = 0f

        val sheetOffsetPx = remember(clip.file.absolutePath, fullHeightPx) {
            Animatable(if (isReaderExpanded) expandedOffsetPx else collapsedOffsetPx)
        }

        fun animateSheet(expand: Boolean) {
            isReaderExpanded = expand
            if (!expand) wasAutoExpandedTextOnly = false
            scope.launch {
                sheetOffsetPx.animateTo(
                    targetValue = if (expand) expandedOffsetPx else collapsedOffsetPx,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMediumLow
                    )
                )
            }
        }

        fun settleSheet(lastDeltaOrVelocity: Float) {
            val fractionExpanded = 1f - ((sheetOffsetPx.value - expandedOffsetPx) /
                (collapsedOffsetPx - expandedOffsetPx).coerceAtLeast(1f)).coerceIn(0f, 1f)
            val shouldExpand = when {
                lastDeltaOrVelocity < -18f -> true
                lastDeltaOrVelocity > 18f -> false
                isReaderExpanded -> fractionExpanded > 0.78f
                else -> fractionExpanded > 0.22f
            }
            animateSheet(shouldExpand)
        }

        LaunchedEffect(isReaderExpanded, collapsedOffsetPx) {
            val target = if (isReaderExpanded) expandedOffsetPx else collapsedOffsetPx
            if (abs(sheetOffsetPx.value - target) > 2f) {
                sheetOffsetPx.animateTo(
                    targetValue = target,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMediumLow
                    )
                )
            }
        }

        // Two-stage BackHandler: collapse Reader back to stack if expanded from stack; else dismiss
        BackHandler(enabled = true) {
            when {
                menuExpanded -> menuExpanded = false
                isReaderExpanded && visualItems.isNotEmpty() && !wasAutoExpandedTextOnly -> animateSheet(false)
                else -> onDismiss()
            }
        }

        val expandFraction = (1f - ((sheetOffsetPx.value - expandedOffsetPx) /
            (collapsedOffsetPx - expandedOffsetPx).coerceAtLeast(1f))).coerceIn(0f, 1f)

        // NestedScrollConnection so dragging down inside the expanded Reader pulls the sheet down
        // ONLY when the Reader is already scrolled to the very top (scrollState.value == 0).
        val readerNestedScroll = remember(collapsedOffsetPx, expandedOffsetPx) {
            object : NestedScrollConnection {
                override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                    if (source != NestedScrollSource.UserInput) return Offset.Zero
                    val deltaY = available.y
                    if (sheetOffsetPx.value > expandedOffsetPx + 0.5f && deltaY != 0f) {
                        val next = (sheetOffsetPx.value + deltaY).coerceIn(expandedOffsetPx, collapsedOffsetPx)
                        val consumed = next - sheetOffsetPx.value
                        scope.launch { sheetOffsetPx.snapTo(next) }
                        return Offset(0f, consumed)
                    }
                    return Offset.Zero
                }

                override fun onPostScroll(
                    consumed: Offset,
                    available: Offset,
                    source: NestedScrollSource
                ): Offset {
                    if (source != NestedScrollSource.UserInput) return Offset.Zero
                    val deltaY = available.y
                    if (deltaY > 0f && readerScrollState.value == 0) {
                        val next = (sheetOffsetPx.value + deltaY).coerceIn(expandedOffsetPx, collapsedOffsetPx)
                        val consumedY = next - sheetOffsetPx.value
                        scope.launch { sheetOffsetPx.snapTo(next) }
                        return Offset(0f, consumedY)
                    }
                    return Offset.Zero
                }

                override suspend fun onPreFling(available: Velocity): Velocity {
                    if (sheetOffsetPx.value > expandedOffsetPx + 1f && sheetOffsetPx.value < collapsedOffsetPx - 1f) {
                        settleSheet(available.y / 60f)
                        return available
                    }
                    return Velocity.Zero
                }
            }
        }

        // -----------------------------------------------------------------------
        // LAYER 1: Upper Card-Stack Stage (matches MediaStackDetailTab)
        // -----------------------------------------------------------------------
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .height(with(LocalDensity.current) { (collapsedOffsetPx + 28f * density).toDp() })
                .statusBarsPadding()
                .graphicsLayer {
                    val scale = 1f - (0.04f * expandFraction)
                    scaleX = scale
                    scaleY = scale
                    alpha = (1f - expandFraction * 0.45f).coerceIn(0.4f, 1f)
                }
        ) {
            // 1. Top Bar: Circular Back + Circular More
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surface,
                    shadowElevation = 3.dp,
                    tonalElevation = 2.dp,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
                    modifier = Modifier.size(44.dp)
                ) {
                    IconButton(onClick = onDismiss) {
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
                        color = MaterialTheme.colorScheme.surface,
                        shadowElevation = 3.dp,
                        tonalElevation = 2.dp,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
                        modifier = Modifier.size(44.dp)
                    ) {
                        IconButton(onClick = { menuExpanded = true }) {
                            Icon(
                                imageVector = Icons.Filled.MoreVert,
                                contentDescription = "More options",
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }

                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("Open Reader") },
                            leadingIcon = { Icon(Icons.Filled.MenuBook, null) },
                            onClick = {
                                menuExpanded = false
                                animateSheet(true)
                            }
                        )
                        if (activeVisual != null) {
                            DropdownMenuItem(
                                text = { Text("View Image Full Screen") },
                                leadingIcon = { Icon(Icons.Outlined.Fullscreen, null) },
                                onClick = {
                                    menuExpanded = false
                                    openVisualInViewer(activeVisual)
                                }
                            )
                        }
                        if (!clip.url.isNullOrBlank()) {
                            DropdownMenuItem(
                                text = { Text("Open in Browser") },
                                leadingIcon = { Icon(Icons.AutoMirrored.Filled.OpenInNew, null) },
                                onClick = {
                                    menuExpanded = false
                                    openExternalUrl(clip.url)
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Refresh Preview") },
                                leadingIcon = { Icon(Icons.Outlined.Refresh, null) },
                                onClick = {
                                    menuExpanded = false
                                    triggerRefresh()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Capture Screenshot") },
                                leadingIcon = { Icon(Icons.Filled.CameraAlt, null) },
                                onClick = {
                                    menuExpanded = false
                                    triggerScreenshot()
                                }
                            )
                        }
                        HorizontalDivider()
                        DropdownMenuItem(
                            text = { Text(if (clip.isPinned) "Unpin Bookmark" else "Pin Bookmark") },
                            leadingIcon = { Icon(Icons.Filled.PushPin, null) },
                            onClick = {
                                menuExpanded = false
                                scope.launch(Dispatchers.IO) { WebClipperEngine.togglePin(context, clip.file) }
                                onUpdated()
                            }
                        )
                        if (isTrashed) {
                            DropdownMenuItem(
                                text = { Text("Restore") },
                                leadingIcon = { Icon(Icons.Outlined.Refresh, null) },
                                onClick = {
                                    menuExpanded = false
                                    onRestoreFromTrash(clip)
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Delete Forever", color = MaterialTheme.colorScheme.error) },
                                leadingIcon = {
                                    Icon(Icons.Outlined.Delete, null, tint = MaterialTheme.colorScheme.error)
                                },
                                onClick = {
                                    menuExpanded = false
                                    onDeleteForever(clip)
                                }
                            )
                        } else {
                            DropdownMenuItem(
                                text = { Text(if (clip.isArchived) "Unarchive" else "Archive") },
                                leadingIcon = { Icon(Icons.Outlined.Archive, null) },
                                onClick = {
                                    menuExpanded = false
                                    scope.launch(Dispatchers.IO) { WebClipperEngine.toggleArchive(context, clip.file) }
                                    onUpdated()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Move to Trash", color = MaterialTheme.colorScheme.error) },
                                leadingIcon = {
                                    Icon(Icons.Outlined.Delete, null, tint = MaterialTheme.colorScheme.error)
                                },
                                onClick = {
                                    menuExpanded = false
                                    onMoveToTrash(clip)
                                }
                            )
                        }
                    }
                }
            }

            // 2. Functional Stacked Photo Deck Area
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(bottom = 24.dp),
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
                            onReadClick = { animateSheet(true) },
                            onCaptureScreenshot = if (!clip.url.isNullOrBlank()) ({ triggerScreenshot() }) else null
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
                                                    // Clean tap without drag -> open image in Gallery Viewer
                                                    openVisualInViewer(item)
                                                } else if (gestureAxis == 2) {
                                                    // Upward drag -> settle the Bookmark Reader sheet
                                                    settleSheet(lastVerticalDelta)
                                                } else {
                                                    val offsetX = dragOffsetX.value
                                                    if (offsetX < -120f && activeIndex < visualItems.size - 1) {
                                                        scope.launch {
                                                            launch { dragOffsetX.animateTo(-1300f, tween(160)) }
                                                            launch { dragOffsetY.animateTo(0f, tween(160)) }
                                                            delay(160)
                                                            currentIndex = (activeIndex + 1).coerceAtMost(visualItems.size - 1)
                                                            dragOffsetX.snapTo(0f)
                                                            dragOffsetY.snapTo(0f)
                                                        }
                                                    } else if (offsetX > 120f && activeIndex > 0) {
                                                        scope.launch {
                                                            launch { dragOffsetX.animateTo(1300f, tween(160)) }
                                                            launch { dragOffsetY.animateTo(0f, tween(160)) }
                                                            delay(160)
                                                            currentIndex = (activeIndex - 1).coerceAtLeast(0)
                                                            dragOffsetX.snapTo(0f)
                                                            dragOffsetY.snapTo(0f)
                                                        }
                                                    } else {
                                                        // Below swipe threshold -> always snap back (never accidentally open viewer)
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
                                                currentIndex = i
                                            }
                                        }
                                    }
                                )
                            }
                        }
                    }
                }

                // Numeric Page Indicator (matches MediaStackDetailTab)
                if (visualItems.isNotEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.92f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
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
                                color = MaterialTheme.colorScheme.primary,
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

        // Subtle scrim as the bottom Reader sheet rises toward full screen; consumes taps so Layer 1 never triggers behind it
        if (expandFraction > 0.02f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.32f * expandFraction))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {
                        if (isReaderExpanded && visualItems.isNotEmpty() && !wasAutoExpandedTextOnly) {
                            animateSheet(false)
                        }
                    }
            )
        }

        // -----------------------------------------------------------------------
        // LAYER 2: Swipe-Up Bottom Sheet -> Full-Screen Reader
        // -----------------------------------------------------------------------
        val topCornerRadius = (32f * (1f - expandFraction)).dp
        // Only swap between Peek and Full Reader on settled state so mid-drag transitions never cancel pointerInput
        val showFullReader = isReaderExpanded

        // Outer sheet drag handler when peeking so dragging anywhere vertically expands the sheet cleanly
        val peekSheetDragModifier = if (!showFullReader) {
            Modifier.pointerInput(collapsedOffsetPx, expandedOffsetPx) {
                var lastDelta = 0f
                detectVerticalDragGestures(
                    onVerticalDrag = { change, dragAmount ->
                        change.consume()
                        lastDelta = dragAmount
                        val next = (sheetOffsetPx.value + dragAmount).coerceIn(expandedOffsetPx, collapsedOffsetPx)
                        scope.launch { sheetOffsetPx.snapTo(next) }
                    },
                    onDragEnd = {
                        settleSheet(lastDelta)
                        lastDelta = 0f
                    },
                    onDragCancel = {
                        settleSheet(0f)
                        lastDelta = 0f
                    }
                )
            }
        } else {
            Modifier
        }

        Surface(
            shape = RoundedCornerShape(topStart = topCornerRadius, topEnd = topCornerRadius),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = (6f * (1f - expandFraction)).dp,
            shadowElevation = (20f * (1f - expandFraction)).dp,
            border = if (expandFraction < 0.95f) {
                BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f * (1f - expandFraction)))
            } else {
                null
            },
            modifier = Modifier
                .fillMaxSize()
                .offset { IntOffset(0, sheetOffsetPx.value.roundToInt()) }
                // Block pointer pass-through to Layer 1 stack cards behind the sheet
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
                .then(peekSheetDragModifier)
        ) {
            if (showFullReader) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .nestedScroll(readerNestedScroll)
                ) {
                    WebClipReaderOverlay(
                        clip = clip,
                        isTrashed = isTrashed,
                        onDismiss = onDismiss,
                        onOpenBrowser = onOpenBrowser,
                        onTagClick = onTagClick,
                        onUpdated = onUpdated,
                        onMoveToTrash = onMoveToTrash,
                        onRestoreFromTrash = onRestoreFromTrash,
                        onDeleteForever = onDeleteForever,
                        externalScrollState = readerScrollState,
                        onOpenMedia = onOpenMedia,
                        isEmbeddedInSheet = true,
                        onCollapseToStack = if (visualItems.isNotEmpty() && !wasAutoExpandedTextOnly) {
                            { animateSheet(false) }
                        } else {
                            null
                        },
                        onHeaderVerticalDrag = { deltaY ->
                            val next = (sheetOffsetPx.value + deltaY).coerceIn(expandedOffsetPx, collapsedOffsetPx)
                            scope.launch { sheetOffsetPx.snapTo(next) }
                        },
                        onHeaderVerticalDragEnd = { lastDelta ->
                            settleSheet(lastDelta)
                        }
                    )
                }
            } else {
                // Peeking Lower Drawer Sheet (no competing inner verticalScroll — dragging up expands the Reader)
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .navigationBarsPadding()
                ) {
                    // Drag handle + Swipe-up to Read header
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { animateSheet(true) }
                            .padding(horizontal = 20.dp, vertical = 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(
                            modifier = Modifier
                                .width(44.dp)
                                .height(4.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.42f))
                        )
                        Spacer(Modifier.height(8.dp))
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
                                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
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
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable { animateSheet(true) }
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.KeyboardArrowUp,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onPrimary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = "Read",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onPrimary
                                    )
                                }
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
                            modifier = Modifier.clickable { animateSheet(true) }
                        )

                        if (!clip.summary.isNullOrBlank()) {
                            Text(
                                text = clip.summary,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.clickable { animateSheet(true) }
                            )
                        }

                        // Quick Action Pills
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
                                    onClick = { openExternalUrl(clip.url) }
                                )
                                BookmarkPeekActionPill(
                                    label = if (isRefreshing) "Refreshing…" else "Refresh",
                                    icon = Icons.Outlined.Refresh,
                                    onClick = { triggerRefresh() }
                                )
                                BookmarkPeekActionPill(
                                    label = if (isCapturingScreenshot) "Capturing…" else "Screenshot",
                                    icon = Icons.Filled.CameraAlt,
                                    onClick = { triggerScreenshot() }
                                )
                            }
                            BookmarkPeekActionPill(
                                label = if (isEnrichingAi) "Enriching…" else "AI",
                                icon = Icons.Outlined.AutoAwesome,
                                onClick = { triggerAiEnrich() }
                            )
                        }

                        // Saved Date Row (matches MediaStackDetailTab lower drawer card style)
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.CalendarToday,
                                    contentDescription = "Saved date",
                                    tint = MaterialTheme.colorScheme.primary,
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

                        // Tags Row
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
                                        border = BorderStroke(
                                            1.dp,
                                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                                        ),
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .clickable {
                                                onTagClick?.invoke(tag)
                                                if (onTagClick != null) onDismiss()
                                            }
                                    ) {
                                        Text(
                                            text = if (isAiTag) "✦ #$tag" else "#$tag",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BookmarkDeckVisualCard(
    item: BookmarkVisualMedia,
    refererUrl: String?,
    elevation: Dp,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var loadFailed by remember(item.source) { mutableStateOf(false) }

    Surface(
        shape = RoundedCornerShape(32.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        tonalElevation = 8.dp,
        shadowElevation = elevation,
        border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)),
        modifier = Modifier
            .fillMaxWidth(0.84f)
            .fillMaxHeight(0.94f)
            .clip(RoundedCornerShape(32.dp))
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
                        imageVector = Icons.Filled.Language,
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
private fun BookmarkTypographicDeckCard(
    clip: WebClipRecord,
    faviconUrl: String?,
    isCapturingScreenshot: Boolean,
    onReadClick: () -> Unit,
    onCaptureScreenshot: (() -> Unit)?
) {
    Surface(
        shape = RoundedCornerShape(32.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        tonalElevation = 8.dp,
        shadowElevation = 16.dp,
        border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)),
        modifier = Modifier
            .fillMaxWidth(0.82f)
            .fillMaxHeight(0.94f)
            .clip(RoundedCornerShape(32.dp))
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
                        color = MaterialTheme.colorScheme.surface,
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
                        label = if (isCapturingScreenshot) "Capturing…" else "Capture Screenshot",
                        icon = Icons.Filled.CameraAlt,
                        onClick = onCaptureScreenshot
                    )
                }
                BookmarkPeekActionPill(
                    label = "Read Article",
                    icon = Icons.Filled.MenuBook,
                    onClick = onReadClick
                )
            }
        }
    }
}

@Composable
private fun BookmarkPeekActionPill(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit
) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
        modifier = Modifier
            .clip(CircleShape)
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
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
