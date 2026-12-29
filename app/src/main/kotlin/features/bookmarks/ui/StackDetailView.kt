package com.amresalehin.emre.bookmarks

import androidx.compose.runtime.collectAsState
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Interactive card-stack detail screen for Bookmarks, paired with a swipe-up peeking drawer
 * that expands smoothly to full screen into [WebClipReaderOverlay].
 *
 * UI building blocks live in [StackDetailComponents.kt].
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

    val clipsVersion by WebClipperEngine.clipsVersion.collectAsState()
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

    LaunchedEffect(clip.file.absolutePath, clip.sizeBytes, clip.thumbnailUrl, clipsVersion) {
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
            try {
                context.startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (_: Throwable) {
                // Ignore if no external viewer is installed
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

        // LAYER 1: Upper Card-Stack Stage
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
            StackDetailTopBar(
                clip = clip,
                isTrashed = isTrashed,
                activeVisual = activeVisual,
                menuExpanded = menuExpanded,
                onMenuExpandedChange = { menuExpanded = it },
                onBack = onDismiss,
                onOpenReader = { animateSheet(true) },
                onOpenVisual = ::openVisualInViewer,
                onOpenUrl = ::openExternalUrl,
                onRefresh = ::triggerRefresh,
                onScreenshot = ::triggerScreenshot,
                onTogglePin = {
                    scope.launch(Dispatchers.IO) { WebClipperEngine.togglePin(context, clip.file) }
                    onUpdated()
                },
                onToggleArchive = {
                    scope.launch(Dispatchers.IO) { WebClipperEngine.toggleArchive(context, clip.file) }
                    onUpdated()
                },
                onMoveToTrash = { onMoveToTrash(clip) },
                onRestoreFromTrash = { onRestoreFromTrash(clip) },
                onDeleteForever = { onDeleteForever(clip) }
            )

            StackCardDeck(
                clip = clip,
                faviconUrl = faviconUrl,
                visualItems = visualItems,
                activeIndex = activeIndex,
                isCapturingScreenshot = isCapturingScreenshot,
                dragOffsetX = dragOffsetX,
                dragOffsetY = dragOffsetY,
                sheetOffsetPx = sheetOffsetPx,
                collapsedOffsetPx = collapsedOffsetPx,
                expandedOffsetPx = expandedOffsetPx,
                onIndexChange = { currentIndex = it },
                onOpenVisual = ::openVisualInViewer,
                onReadClick = { animateSheet(true) },
                onCaptureScreenshot = if (!clip.url.isNullOrBlank()) ({ triggerScreenshot() }) else null,
                onSettleSheet = ::settleSheet,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            )
        }

        // Subtle scrim as the bottom Reader sheet rises toward full screen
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

        // LAYER 2: Swipe-Up Peeking Drawer -> Full-Screen Reader
        val topCornerRadius = (28f * (1f - expandFraction)).dp
        val showFullReader = isReaderExpanded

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
                StackPeekDrawer(
                    clip = clip,
                    faviconUrl = faviconUrl,
                    formattedDateTime = formattedDateTime,
                    isRefreshing = isRefreshing,
                    isCapturingScreenshot = isCapturingScreenshot,
                    isEnrichingAi = isEnrichingAi,
                    onExpandReader = { animateSheet(true) },
                    onOpenUrl = ::openExternalUrl,
                    onRefresh = ::triggerRefresh,
                    onScreenshot = ::triggerScreenshot,
                    onAiEnrich = ::triggerAiEnrich,
                    onTagClick = { tag ->
                        onTagClick?.invoke(tag)
                        if (onTagClick != null) onDismiss()
                    }
                )
            }
        }
    }
}
