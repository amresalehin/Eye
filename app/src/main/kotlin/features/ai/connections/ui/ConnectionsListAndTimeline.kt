package com.amresalehin.emre.ai.connections

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas as AndroidCanvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path as AndroidPath
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect as AndroidRect
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.util.Size
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DateRange
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Fullscreen
import androidx.compose.material.icons.outlined.FullscreenExit
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Photo
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.core.content.FileProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import com.amresalehin.emre.AskEmreIntent
import com.amresalehin.emre.core.catalog.MediaItem
import com.amresalehin.emre.notes.KnowledgeUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin
import com.amresalehin.emre.core.ui.EmreMicIcon
import com.amresalehin.emre.core.ui.rememberVoiceInputController
import com.amresalehin.emre.files.explorer.CenteredScrollablePillRow
import com.amresalehin.emre.files.explorer.FileToolScrollableChoicePillRow
import com.amresalehin.emre.gallery.home.FastScrollSection
import com.amresalehin.emre.gallery.home.HomeFastScrollbar
import com.amresalehin.emre.notes.InAppMarkdownNoteDialog
import com.amresalehin.emre.notes.isInAppEditableTextFile
import com.amresalehin.emre.batchorganizer.FileToolTextField


@Composable
internal fun VisualNodesListView(
    displayNodes: List<VisualGraphNode>,
    mediaByUri: Map<String, MediaItem>,
    openableLocalNodeIds: Set<String>,
    onFocusInGraph: (VisualGraphNode) -> Unit,
    onOpen: (VisualGraphNode) -> Unit,
    onAsk: (VisualGraphNode) -> Unit,
    modifier: Modifier = Modifier
) {
    val listState = rememberLazyListState()
    Box(modifier = modifier.statusBarsPadding().navigationBarsPadding()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = 124.dp, bottom = 96.dp, start = 16.dp, end = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(displayNodes, key = { it.id }, contentType = { it.kind }) { node ->
                VisualPeerNodeRow(
                    node = node,
                    mediaItem = mediaByUri[node.id] ?: mediaByUri[node.sourceUri],
                    canOpen = canOpenVisualNode(node, mediaByUri, openableLocalNodeIds),
                    onFocusInGraph = { onFocusInGraph(node) },
                    onOpen = { onOpen(node) },
                    onAsk = { onAsk(node) }
                )
            }
        }
        HomeFastScrollbar(
            listState = listState,
            topContentPadding = 124.dp,
            bottomContentPadding = 96.dp,
            thumbColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
        )
    }
}

@Composable
internal fun VisualNodesTimelineView(
    buckets: List<VisualTimelineBucket>,
    mediaByUri: Map<String, MediaItem>,
    openableLocalNodeIds: Set<String>,
    onFocusInGraph: (VisualGraphNode) -> Unit,
    onOpen: (VisualGraphNode) -> Unit,
    modifier: Modifier = Modifier
) {
    val listState = rememberLazyListState()
    val fastScrollSections = remember(buckets) {
        var idx = 0
        buckets.map { bucket ->
            val section = FastScrollSection(itemIndex = idx, label = bucket.label)
            idx += 1 + bucket.nodes.size
            section
        }
    }

    Box(modifier = modifier.statusBarsPadding().navigationBarsPadding()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = 124.dp, bottom = 96.dp, start = 16.dp, end = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            buckets.forEach { bucket ->
                item(key = "hdr_${bucket.label}", contentType = "timeline_header") {
                    Text(
                        text = "${bucket.label} · ${bucket.nodes.size}",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 6.dp, bottom = 2.dp, start = 6.dp)
                    )
                }
                items(bucket.nodes, key = { "tl_${it.id}" }, contentType = { it.kind }) { node ->
                    VisualPeerNodeRow(
                        node = node,
                        mediaItem = mediaByUri[node.id] ?: mediaByUri[node.sourceUri],
                        canOpen = canOpenVisualNode(node, mediaByUri, openableLocalNodeIds),
                        onFocusInGraph = { onFocusInGraph(node) },
                        onOpen = { onOpen(node) },
                        onAsk = null
                    )
                }
            }
        }
        HomeFastScrollbar(
            listState = listState,
            topContentPadding = 124.dp,
            bottomContentPadding = 96.dp,
            thumbColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
            sections = fastScrollSections
        )
    }
}

internal val VISUAL_THUMB_IMAGE_EXTS = setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "gif", "bmp")
internal val VISUAL_THUMB_VIDEO_EXTS = setOf("mp4", "mkv", "mov", "webm", "3gp", "avi")

@Composable
internal fun VisualNodeThumbnail(
    node: VisualGraphNode,
    mediaItem: MediaItem?,
    size: androidx.compose.ui.unit.Dp = 44.dp,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(12.dp),
    iconSize: androidx.compose.ui.unit.Dp = 20.dp
) {
    val context = LocalContext.current
    val mediaModel: Any? = remember(node.id, node.sourceUri, node.kind, mediaItem?.uri) {
        when {
            mediaItem != null -> Uri.parse(mediaItem.uri)
            node.kind == GraphNodeKind.PHOTO -> {
                val raw = node.sourceUri.ifBlank { node.id }
                if (raw.startsWith("content://") || raw.startsWith("file://")) Uri.parse(raw) else null
            }
            node.kind == GraphNodeKind.FILE -> {
                val raw = node.sourceUri.ifBlank { node.id }
                val localPath = KnowledgeUri.extractLocalPath(raw) ?: KnowledgeUri.extractLocalPath(node.id)
                val ext = localPath?.substringAfterLast('.', "")?.lowercase(Locale.ROOT).orEmpty()
                if (!localPath.isNullOrBlank() && (ext in VISUAL_THUMB_IMAGE_EXTS || ext in VISUAL_THUMB_VIDEO_EXTS)) {
                    File(localPath)
                } else {
                    null
                }
            }
            else -> null
        }
    }
    val isVideo = remember(mediaItem?.isVideo, node.sourceUri) {
        if (mediaItem != null) {
            mediaItem.isVideo
        } else {
            val ext = node.sourceUri.substringAfterLast('.', "").lowercase(Locale.ROOT)
            ext in VISUAL_THUMB_VIDEO_EXTS
        }
    }
    val imageRequest = remember(mediaModel) {
        if (mediaModel == null) null
        else ImageRequest.Builder(context)
            .data(mediaModel)
            .size(96)
            .precision(Precision.INEXACT)
            .memoryCacheKey("visual_thumb:$mediaModel:96")
            .diskCacheKey("visual_thumb:$mediaModel:96")
            .allowRgb565(true)
            .allowHardware(true)
            .crossfade(false)
            .build()
    }
    val fallbackIcon = when (node.kind) {
        GraphNodeKind.PHOTO -> Icons.Outlined.Photo
        GraphNodeKind.NOTE -> Icons.Outlined.Description
        GraphNodeKind.PERSON -> Icons.Outlined.Person
        GraphNodeKind.LOCATION -> Icons.Outlined.LocationOn
        GraphNodeKind.DATE -> Icons.Outlined.DateRange
        GraphNodeKind.CAMERA -> Icons.Outlined.Image
        GraphNodeKind.EVENT -> Icons.Outlined.Schedule
        GraphNodeKind.CONCEPT -> Icons.Outlined.AutoAwesome
        GraphNodeKind.TAG -> Icons.Outlined.Star
        GraphNodeKind.WEB_CLIP -> Icons.Outlined.Language
        GraphNodeKind.FILE -> Icons.Outlined.Folder
    }

    Surface(
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
        modifier = modifier.size(size)
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
            Icon(
                imageVector = fallbackIcon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(iconSize)
            )
            if (imageRequest != null) {
                AsyncImage(
                    model = imageRequest,
                    contentDescription = node.label,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                if (isVideo) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.scrim.copy(alpha = 0.55f),
                        modifier = Modifier.size(18.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Outlined.PlayArrow,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(12.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun VisualPeerNodeRow(
    node: VisualGraphNode,
    mediaItem: MediaItem?,
    canOpen: Boolean,
    onFocusInGraph: () -> Unit,
    onOpen: () -> Unit,
    onAsk: (() -> Unit)?
) {
    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .clickable(onClick = onFocusInGraph)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
        ) {
            VisualNodeThumbnail(
                node = node,
                mediaItem = mediaItem,
                size = 40.dp,
                modifier = if (canOpen) {
                    Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(onClick = onOpen)
                } else {
                    Modifier
                }
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = node.label,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "${VisualKnowledgeGraphEngine.formatNodeKindLabel(node)} · ${node.degree} links",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                )
            }
            if (onAsk != null) {
                VisualChoicePill(
                    label = "Ask",
                    selected = false,
                    filledUnselected = true,
                    onClick = onAsk
                )
            }
            if (canOpen) {
                VisualChoicePill(
                    label = "Open",
                    selected = true,
                    onClick = onOpen
                )
            }
        }
    }
}

@Composable
internal fun VisualGraphMiniMap(
    nodes: List<VisualGraphNode>,
    bounds: VisualGraphBounds,
    viewportSize: IntSize,
    camXProvider: () -> Float,
    camYProvider: () -> Float,
    camZoomProvider: () -> Float,
    onTapFit: () -> Unit,
    modifier: Modifier = Modifier
) {
    val dotColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
    val hubColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f)
    val viewportStroke = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f)
    val viewportFill = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
    var miniSize by remember { mutableStateOf(IntSize.Zero) }

    val sampledNodes = remember(nodes) {
        if (nodes.size <= 500) nodes
        else {
            val out = ArrayList<VisualGraphNode>(520)
            val step = (nodes.size / 450).coerceAtLeast(2)
            for (i in nodes.indices) {
                val n = nodes[i]
                if (n.isHub || i % step == 0) out.add(n)
            }
            out
        }
    }

    // Precompute static dot coordinates once when nodes/bounds/size change
    val precomputedDots = remember(sampledNodes, bounds, miniSize) {
        val mw = miniSize.width.toFloat()
        val mh = miniSize.height.toFloat()
        if (mw <= 0f || mh <= 0f) {
            FloatArray(0) to FloatArray(0)
        } else {
            val bw = bounds.width.coerceAtLeast(1f)
            val bh = bounds.height.coerceAtLeast(1f)
            val scale = minOf(mw / bw, mh / bh)
            val offX = (mw - bw * scale) * 0.5f
            val offY = (mh - bh * scale) * 0.5f
            var regularCount = 0
            var hubCount = 0
            for (i in sampledNodes.indices) {
                if (sampledNodes[i].isHub) hubCount++ else regularCount++
            }
            val regPts = FloatArray(regularCount * 2)
            val hubPts = FloatArray(hubCount * 2)
            var ri = 0
            var hi = 0
            for (i in sampledNodes.indices) {
                val n = sampledNodes[i]
                val nx = (n.x - bounds.minX) * scale + offX
                val ny = (n.y - bounds.minY) * scale + offY
                if (n.isHub) {
                    hubPts[hi++] = nx
                    hubPts[hi++] = ny
                } else {
                    regPts[ri++] = nx
                    regPts[ri++] = ny
                }
            }
            regPts to hubPts
        }
    }

    val regPaint = remember(dotColor) {
        Paint().apply {
            color = dotColor.toArgb()
            strokeWidth = 2.3f
            strokeCap = Paint.Cap.ROUND
            isAntiAlias = false
        }
    }
    val hubPaint = remember(hubColor) {
        Paint().apply {
            color = hubColor.toArgb()
            strokeWidth = 4.0f
            strokeCap = Paint.Cap.ROUND
            isAntiAlias = false
        }
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.90f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        shadowElevation = 2.dp,
        modifier = modifier
            .size(width = 88.dp, height = 62.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onTapFit)
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .padding(6.dp)
                .onSizeChanged { miniSize = it }
        ) {
            val (regPts, hubPts) = precomputedDots
            drawIntoCanvas { canvas ->
                val nc = canvas.nativeCanvas
                if (regPts.isNotEmpty()) nc.drawPoints(regPts, regPaint)
                if (hubPts.isNotEmpty()) nc.drawPoints(hubPts, hubPaint)
            }

            val bw = bounds.width.coerceAtLeast(1f)
            val bh = bounds.height.coerceAtLeast(1f)
            val scale = minOf(size.width / bw, size.height / bh)
            val offX = (size.width - bw * scale) * 0.5f
            val offY = (size.height - bh * scale) * 0.5f

            val zoom = camZoomProvider().coerceAtLeast(VISUAL_MIN_ZOOM)
            val halfWorldW = (viewportSize.width * 0.5f) / zoom
            val halfWorldH = (viewportSize.height * 0.5f) / zoom
            val cx = camXProvider()
            val cy = camYProvider()
            val left = ((cx - halfWorldW - bounds.minX) * scale + offX).coerceIn(0f, size.width)
            val top = ((cy - halfWorldH - bounds.minY) * scale + offY).coerceIn(0f, size.height)
            val right = ((cx + halfWorldW - bounds.minX) * scale + offX).coerceIn(0f, size.width)
            val bottom = ((cy + halfWorldH - bounds.minY) * scale + offY).coerceIn(0f, size.height)
            val rw = (right - left).coerceAtLeast(4f)
            val rh = (bottom - top).coerceAtLeast(4f)

            drawRect(
                color = viewportFill,
                topLeft = Offset(left, top),
                size = androidx.compose.ui.geometry.Size(rw, rh)
            )
            drawRect(
                color = viewportStroke,
                topLeft = Offset(left, top),
                size = androidx.compose.ui.geometry.Size(rw, rh),
                style = Stroke(width = 1.2f)
            )
        }
    }
}
