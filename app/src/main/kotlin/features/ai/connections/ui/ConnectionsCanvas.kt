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
internal fun VisualGraphCanvas(
    nodes: List<VisualGraphNode>,
    edges: List<VisualGraphEdge>,
    clusters: List<VisualGraphCluster>,
    selectedNodeId: String?,
    pathNodeIds: List<String>,
    searchMatchIds: Set<String>,
    displayOptions: VisualGraphDisplayOptions,
    isInteracting: Boolean,
    camXProvider: () -> Float,
    camYProvider: () -> Float,
    camZoomProvider: () -> Float,
    onSizeChanged: (IntSize) -> Unit,
    onInteractionChanged: (Boolean) -> Unit,
    onPanAndZoom: (dxWorld: Float, dyWorld: Float, zoomFactor: Float, pivotScreen: Offset) -> Unit,
    onSelectNode: (String?) -> Unit,
    onDoubleTapNode: (VisualGraphNode) -> Unit,
    onDragNode: (String, Float, Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val densityPx = density.density
    val context = LocalContext.current

    val latestNodes by rememberUpdatedState(nodes)
    val latestSelectedId by rememberUpdatedState(selectedNodeId)

    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    var lastTapTime by remember { mutableLongStateOf(0L) }
    var lastTapNodeId by remember { mutableStateOf<String?>(null) }

    // Local drag override so dragging a node never copies state.nodes or rebuilds edges every frame
    var draggingNodeId by remember { mutableStateOf<String?>(null) }
    var dragWorldX by remember { mutableFloatStateOf(0f) }
    var dragWorldY by remember { mutableFloatStateOf(0f) }

    val scratch = remember { VisualCanvasScratch() }

    val resolvedEdges = remember(nodes, edges) {
        val byId = HashMap<String, VisualGraphNode>(nodes.size * 2)
        for (n in nodes) byId[n.id] = n
        val out = ArrayList<ResolvedVisualEdge>(edges.size)
        for (e in edges) {
            val src = byId[e.sourceId] ?: continue
            val dst = byId[e.targetId] ?: continue
            out.add(ResolvedVisualEdge(edge = e, src = src, dst = dst))
        }
        out
    }

    val pathNodeSet = remember(pathNodeIds) {
        if (pathNodeIds.isEmpty()) emptySet() else pathNodeIds.toHashSet()
    }

    val partitionedEdges = remember(resolvedEdges, selectedNodeId, pathNodeIds) {
        val hasPath = pathNodeIds.size >= 2
        val hasFocus = selectedNodeId != null
        val pathPairs = if (hasPath) {
            HashSet<String>(pathNodeIds.size * 2).apply {
                for (i in 0 until pathNodeIds.size - 1) {
                    val a = pathNodeIds[i]
                    val b = pathNodeIds[i + 1]
                    add("$a|$b")
                    add("$b|$a")
                }
            }
        } else {
            emptySet()
        }
        val base = ArrayList<ResolvedVisualEdge>(resolvedEdges.size)
        val highlighted = ArrayList<Pair<ResolvedVisualEdge, Boolean>>(32)
        for (re in resolvedEdges) {
            val isOnPath = hasPath && "${re.edge.sourceId}|${re.edge.targetId}" in pathPairs
            val isFocusEdge = !hasPath && hasFocus &&
                (re.edge.sourceId == selectedNodeId || re.edge.targetId == selectedNodeId)
            if (isOnPath || isFocusEdge) {
                highlighted.add(re to isOnPath)
            } else {
                base.add(re)
            }
        }
        base to highlighted
    }
    val baseEdges = partitionedEdges.first
    val highlightedEdges = partitionedEdges.second

    // Pre-sort node indices by label priority ONCE when nodes change (zero per-frame sorting!)
    val nodesByLabelPriority = remember(nodes) {
        val indices = (nodes.indices).sortedWith(
            compareByDescending<Int> { nodes[it].isHub }
                .thenByDescending { nodes[it].degree }
        )
        IntArray(indices.size) { indices[it] }
    }

    val focusedNeighborIds = remember(selectedNodeId, edges) {
        if (selectedNodeId == null) emptySet()
        else {
            val set = HashSet<String>()
            set.add(selectedNodeId)
            for (e in edges) {
                if (e.sourceId == selectedNodeId) set.add(e.targetId)
                else if (e.targetId == selectedNodeId) set.add(e.sourceId)
            }
            set
        }
    }

    // Pre-clipped circular Bitmaps (eliminates expensive per-node clipPath in Canvas)
    val photoThumbs = remember { mutableStateMapOf<String, Bitmap>() }
    val photoThumbOrder = remember { ArrayDeque<String>() }
    val photoNodes = remember(nodes) {
        nodes.filter { it.kind == GraphNodeKind.PHOTO }
    }

    DisposableEffect(Unit) {
        onDispose {
            photoThumbs.clear()
            photoThumbOrder.clear()
        }
    }

    @Suppress("OPT_IN_USAGE")
    LaunchedEffect(photoNodes, displayOptions.showThumbnails) {
        if (!displayOptions.showThumbnails || photoNodes.isEmpty()) {
            photoThumbs.clear()
            photoThumbOrder.clear()
            return@LaunchedEffect
        }
        val appCtx = context.applicationContext
        // Dynamic heap-aware budget (~3% of JVM max heap for 72x72 ARGB_8888 circular thumbs)
        val dynamicThumbBudget = ((Runtime.getRuntime().maxMemory() * 3L / 100L) / (72L * 72L * 4L))
            .toInt()
            .coerceAtLeast(120)
        val decodeSem = Semaphore(3)
        snapshotFlow {
            Triple(camXProvider(), camYProvider(), camZoomProvider()) to viewportSize
        }
            .debounce(140L)
            .collectLatest { (cam, vp) ->
                val (cx, cy, zoom) = cam
                // Reclaim thumbnail RAM when zoomed far out where thumbnails aren't drawn
                if (zoom < 0.30f) {
                    if (photoThumbs.isNotEmpty()) {
                        photoThumbs.clear()
                        photoThumbOrder.clear()
                    }
                    return@collectLatest
                }
                if (zoom < 0.42f) return@collectLatest
                val w = vp.width.toFloat()
                val h = vp.height.toFloat()
                if (w <= 0f || h <= 0f) return@collectLatest
                val halfW = (w * 0.65f) / zoom
                val halfH = (h * 0.65f) / zoom
                val visiblePhotoNodes = photoNodes.filter { pn ->
                    abs(pn.x - cx) <= halfW && abs(pn.y - cy) <= halfH
                }
                val visibleIds = visiblePhotoNodes.mapTo(HashSet(visiblePhotoNodes.size * 2)) { it.id }

                fun evictOffViewportIfNeeded() {
                    if (photoThumbs.size <= dynamicThumbBudget) return
                    var inspected = 0
                    val maxScan = photoThumbOrder.size
                    while (photoThumbs.size > dynamicThumbBudget && inspected < maxScan && photoThumbOrder.isNotEmpty()) {
                        val id = photoThumbOrder.removeFirst()
                        inspected++
                        if (id !in visibleIds) {
                            photoThumbs.remove(id)
                        } else {
                            photoThumbOrder.addLast(id)
                        }
                    }
                }

                // Stream ALL visible viewport thumbnails in 16-item decode waves (zero fixed visible cap)
                val candidates = visiblePhotoNodes
                    .asSequence()
                    .filter { pn -> !photoThumbs.containsKey(pn.id) }
                    .sortedBy { pn ->
                        val dx = pn.x - cx
                        val dy = pn.y - cy
                        dx * dx + dy * dy
                    }
                    .toList()
                if (candidates.isEmpty()) {
                    evictOffViewportIfNeeded()
                    return@collectLatest
                }

                for (wave in candidates.chunked(16)) {
                    val decoded = withContext(Dispatchers.IO) {
                        coroutineScope {
                            wave.map { pn ->
                                async {
                                    decodeSem.withPermit {
                                        val uriStr = pn.sourceUri.ifBlank { pn.id }
                                        if (!uriStr.startsWith("content://")) return@withPermit null
                                        val bmp = runCatching {
                                            val uri = Uri.parse(uriStr)
                                            val raw = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                                appCtx.contentResolver.loadThumbnail(uri, Size(72, 72), null)
                                            } else {
                                                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                                                appCtx.contentResolver.openInputStream(uri)?.use { ins ->
                                                    BitmapFactory.decodeStream(ins, null, bounds)
                                                }
                                                var sample = 1
                                                val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
                                                while (maxDim / (sample * 2) >= 72) sample *= 2
                                                appCtx.contentResolver.openInputStream(uri)?.use { ins ->
                                                    val opts = BitmapFactory.Options().apply {
                                                        inSampleSize = sample.coerceAtLeast(1)
                                                        inPreferredConfig = Bitmap.Config.RGB_565
                                                    }
                                                    BitmapFactory.decodeStream(ins, null, opts)
                                                }
                                            }
                                            raw?.let { cropCircularBitmap(it) }
                                        }.getOrNull()
                                        bmp?.let { pn.id to it }
                                    }
                                }
                            }.awaitAll().filterNotNull()
                        }
                    }
                    if (decoded.isNotEmpty()) {
                        for ((id, img) in decoded) {
                            if (!photoThumbs.containsKey(id)) {
                                photoThumbOrder.addLast(id)
                            }
                            photoThumbs[id] = img
                        }
                        evictOffViewportIfNeeded()
                    }
                }
            }
    }

    val colorOnSurface = MaterialTheme.colorScheme.onSurface
    val colorOnSurfaceVar = MaterialTheme.colorScheme.onSurfaceVariant
    val colorPrimary = MaterialTheme.colorScheme.primary
    val colorSecondary = MaterialTheme.colorScheme.secondary
    val colorTertiary = MaterialTheme.colorScheme.tertiary
    val colorSurface = MaterialTheme.colorScheme.surface
    val colorSurfaceHigh = MaterialTheme.colorScheme.surfaceContainerHigh
    val colorInverseSurface = MaterialTheme.colorScheme.inverseSurface
    val colorInverseOnSurface = MaterialTheme.colorScheme.inverseOnSurface
    val colorOutline = MaterialTheme.colorScheme.outlineVariant

    // Preallocated native Paints (zero per-frame object allocations)
    val dashEffect = remember(densityPx) {
        DashPathEffect(floatArrayOf(8f * densityPx, 5f * densityPx), 0f)
    }

    val gridDotPaint = remember(colorOutline, densityPx) {
        Paint().apply {
            color = colorOutline.copy(alpha = 0.22f).toArgb()
            strokeWidth = 2.6f
            strokeCap = Paint.Cap.ROUND
            isAntiAlias = false
        }
    }
    val hullFillPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    }
    val hullStrokePaint = remember(densityPx, dashEffect) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1f * densityPx
            pathEffect = dashEffect
        }
    }
    val baseEdgePaint = remember(densityPx) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = (1.05f * densityPx).coerceAtMost(2.0f)
            strokeCap = Paint.Cap.BUTT
        }
    }
    val similarEdgePaint = remember(densityPx) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = (1.35f * densityPx).coerceAtMost(2.4f)
            strokeCap = Paint.Cap.BUTT
        }
    }
    val highlightEdgePaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
    }
    val arrowFillPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    }
    val nodeFillPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    }
    val nodeStrokePaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    }
    val tinyNodePaint = remember(densityPx) {
        Paint().apply {
            strokeCap = Paint.Cap.ROUND
            isAntiAlias = false
        }
    }
    val tinyHubPaint = remember(densityPx) {
        Paint().apply {
            strokeCap = Paint.Cap.ROUND
            isAntiAlias = false
        }
    }
    val isDarkTheme = remember(colorSurface) {
        (colorSurface.red * 0.299f + colorSurface.green * 0.587f + colorSurface.blue * 0.114f) < 0.5f
    }
    val kindAccentPalette = remember(isDarkTheme) {
        IntArray(VISUAL_KIND_COUNT) { idx ->
            visualKindColorArgb(GraphNodeKind.entries[idx], isDarkTheme)
        }
    }
    val kindFillPalette = remember(isDarkTheme, colorSurface) {
        val surfaceArgb = colorSurface.toArgb()
        val ratio = if (isDarkTheme) 0.26f else 0.16f
        IntArray(VISUAL_KIND_COUNT) { idx ->
            blendArgb(surfaceArgb, kindAccentPalette[idx], ratio)
        }
    }
    val kindHubFillPalette = remember(isDarkTheme, colorSurface) {
        val surfaceArgb = colorSurface.toArgb()
        val ratio = if (isDarkTheme) 0.38f else 0.24f
        IntArray(VISUAL_KIND_COUNT) { idx ->
            blendArgb(surfaceArgb, kindAccentPalette[idx], ratio)
        }
    }
    val clusterPalette = remember(isDarkTheme) {
        if (isDarkTheme) VISUAL_CLUSTER_PALETTE_DARK else VISUAL_CLUSTER_PALETTE_LIGHT
    }
    val bitmapPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    }
    val nodeGlyphPaint = remember(densityPx) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
    }

    val labelPaint = remember(colorOnSurface, densityPx) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = colorOnSurface.toArgb()
            textAlign = Paint.Align.CENTER
            textSize = 11f * densityPx
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
    }
    val hubLabelPaint = remember(colorOnSurface, densityPx) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = colorOnSurface.toArgb()
            textAlign = Paint.Align.CENTER
            textSize = 12f * densityPx
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
    }
    val edgeLabelPaint = remember(colorOnSurfaceVar, densityPx) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = colorOnSurfaceVar.toArgb()
            textAlign = Paint.Align.CENTER
            textSize = 9.5f * densityPx
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
    }
    val labelBgPaint = remember(colorSurface) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = colorSurface.copy(alpha = 0.86f).toArgb()
            style = Paint.Style.FILL
        }
    }
    val clusterLabelPaint = remember(colorOnSurfaceVar, densityPx) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = colorOnSurfaceVar.copy(alpha = 0.62f).toArgb()
            textAlign = Paint.Align.CENTER
            textSize = 10f * densityPx
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            letterSpacing = 0.08f
        }
    }

    // Cached truncated label + text width to avoid repeated measureText() calls per frame
    val labelWidthCache = remember(nodes, densityPx) { HashMap<String, Pair<String, Float>>(128) }
    val edgeLabelWidthCache = remember(densityPx) { HashMap<String, Pair<String, Float>>(64) }

    fun hitTestNode(screenPos: Offset): VisualGraphNode? {
        val w = viewportSize.width.toFloat()
        val h = viewportSize.height.toFloat()
        if (w <= 0f || h <= 0f) return null
        val zoom = camZoomProvider().coerceAtLeast(VISUAL_MIN_ZOOM)
        val wx = camXProvider() + (screenPos.x - w * 0.5f) / zoom
        val wy = camYProvider() + (screenPos.y - h * 0.5f) / zoom
        var best: VisualGraphNode? = null
        var bestDistSq = Float.POSITIVE_INFINITY
        val minTouchWorld = (22f * densityPx) / zoom.coerceAtLeast(VISUAL_MIN_ZOOM)
        for (node in latestNodes) {
            val hitR = maxOf(node.radius * 1.25f, minTouchWorld)
            val dx = wx - node.x
            val dy = wy - node.y
            val dSq = dx * dx + dy * dy
            if (dSq <= hitR * hitR && dSq < bestDistSq) {
                bestDistSq = dSq
                best = node
            }
        }
        return best
    }

    Canvas(
        modifier = modifier
            .onSizeChanged {
                viewportSize = it
                onSizeChanged(it)
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val downPos = down.position
                    val hitOnDown = hitTestNode(downPos)
                    val draggingSelected = hitOnDown != null && hitOnDown.id == latestSelectedId
                    var totalMoved = 0f
                    var isMultiTouch = false
                    var startedInteraction = false
                    var didDragNode = false

                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val pressed = event.changes.filter { it.pressed }
                            if (pressed.isEmpty()) break
                            if (pressed.size >= 2) {
                                isMultiTouch = true
                                if (!startedInteraction) {
                                    startedInteraction = true
                                    onInteractionChanged(true)
                                }
                                val zoom = event.calculateZoom()
                                val pan = event.calculatePan()
                                val centroid = event.calculateCentroid(useCurrent = true)
                                if (zoom != 1f || pan != Offset.Zero) {
                                    val curZoom = camZoomProvider().coerceAtLeast(VISUAL_MIN_ZOOM)
                                    onPanAndZoom(pan.x / curZoom, pan.y / curZoom, zoom, centroid)
                                    event.changes.forEach { it.consume() }
                                }
                            } else {
                                val change = pressed.first()
                                val delta = change.position - change.previousPosition
                                totalMoved += hypot(delta.x, delta.y)
                                if (totalMoved > 6f) {
                                    if (!startedInteraction) {
                                        startedInteraction = true
                                        onInteractionChanged(true)
                                    }
                                    val curZoom = camZoomProvider().coerceAtLeast(VISUAL_MIN_ZOOM)
                                    if (draggingSelected && hitOnDown != null && !isMultiTouch) {
                                        val w = viewportSize.width.toFloat()
                                        val h = viewportSize.height.toFloat()
                                        val wx = camXProvider() + (change.position.x - w * 0.5f) / curZoom
                                        val wy = camYProvider() + (change.position.y - h * 0.5f) / curZoom
                                        draggingNodeId = hitOnDown.id
                                        dragWorldX = wx
                                        dragWorldY = wy
                                        didDragNode = true
                                    } else {
                                        onPanAndZoom(
                                            delta.x / curZoom,
                                            delta.y / curZoom,
                                            1f,
                                            change.position
                                        )
                                    }
                                    change.consume()
                                }
                            }
                        }
                    } finally {
                        if (startedInteraction) {
                            onInteractionChanged(false)
                        }
                        if (didDragNode && hitOnDown != null) {
                            val finalX = dragWorldX
                            val finalY = dragWorldY
                            draggingNodeId = null
                            onDragNode(hitOnDown.id, finalX, finalY)
                        } else if (draggingNodeId != null) {
                            draggingNodeId = null
                        }
                    }

                    if (!isMultiTouch && totalMoved <= 12f) {
                        val now = System.currentTimeMillis()
                        if (hitOnDown != null) {
                            if (hitOnDown.id == lastTapNodeId && (now - lastTapTime) < 340L) {
                                lastTapNodeId = null
                                lastTapTime = 0L
                                onDoubleTapNode(hitOnDown)
                            } else {
                                lastTapNodeId = hitOnDown.id
                                lastTapTime = now
                                onSelectNode(hitOnDown.id)
                            }
                        } else {
                            lastTapNodeId = null
                            onSelectNode(null)
                        }
                    }
                }
            }
    ) {
        val camX = camXProvider()
        val camY = camYProvider()
        val camZoom = camZoomProvider()
        val w = size.width
        val h = size.height
        val halfW = w * 0.5f
        val halfH = h * 0.5f
        val hasPath = pathNodeIds.size >= 2
        val hasFocus = selectedNodeId != null
        val hasSearch = searchMatchIds.isNotEmpty()
        val dragId = draggingNodeId

        fun worldToScreenX(wx: Float): Float = (wx - camX) * camZoom + halfW
        fun worldToScreenY(wy: Float): Float = (wy - camY) * camZoom + halfH
        fun nodeScreenX(n: VisualGraphNode): Float = worldToScreenX(if (n.id == dragId) dragWorldX else n.x)
        fun nodeScreenY(n: VisualGraphNode): Float = worldToScreenY(if (n.id == dragId) dragWorldY else n.y)

        drawIntoCanvas { composeCanvas ->
            val nc = composeCanvas.nativeCanvas

            // 0a. Optional Subtle Dot Grid (batched FloatArray drawPoints — zero allocations)
            if (displayOptions.showGrid) {
                val worldStep = when {
                    camZoom < 0.08f -> 900f
                    camZoom < 0.22f -> 400f
                    camZoom < 0.45f -> 180f
                    camZoom < 1.1f -> 90f
                    else -> 48f
                }
                val screenStep = worldStep * camZoom
                if (screenStep >= 18f) {
                    val startWorldX = floor((camX - halfW / camZoom) / worldStep) * worldStep
                    val endWorldX = camX + halfW / camZoom
                    val startWorldY = floor((camY - halfH / camZoom) / worldStep) * worldStep
                    val endWorldY = camY + halfH / camZoom
                    val cols = (((endWorldX - startWorldX) / worldStep).toInt() + 2).coerceAtLeast(1)
                    val rows = (((endWorldY - startWorldY) / worldStep).toInt() + 2).coerceAtLeast(1)
                    scratch.ensureGridCap(cols * rows * 2)
                    val buf = scratch.gridBuf
                    var idx = 0
                    var wx = startWorldX
                    while (wx <= endWorldX) {
                        val sx = (wx - camX) * camZoom + halfW
                        var wy = startWorldY
                        while (wy <= endWorldY) {
                            val sy = (wy - camY) * camZoom + halfH
                            if (idx + 1 < buf.size) {
                                buf[idx++] = sx
                                buf[idx++] = sy
                            }
                            wy += worldStep
                        }
                        wx += worldStep
                    }
                    if (idx > 0) {
                        nc.drawPoints(buf, 0, idx, gridDotPaint)
                    }
                }
            }

            // 0b. Optional Community Cluster Hulls (distinct soft-tinted cluster colors)
            if (displayOptions.showClusters && clusters.isNotEmpty() && !hasPath) {
                val hullFillAlpha = if (hasFocus) 14 else (if (isDarkTheme) 30 else 22)
                val hullStrokeAlpha = if (hasFocus) 36 else (if (isDarkTheme) 92 else 78)
                val hullLabelAlpha = if (hasFocus) 100 else 195
                val hullPath = scratch.hullPath
                for (ci in clusters.indices) {
                    val cluster = clusters[ci]
                    val pts = cluster.hullPoints
                    if (pts.size < 3) continue
                    val clusterArgb = clusterPalette[(cluster.id.coerceAtLeast(0)) % clusterPalette.size]
                    var minSX = Float.POSITIVE_INFINITY
                    var maxSX = Float.NEGATIVE_INFINITY
                    var minSY = Float.POSITIVE_INFINITY
                    var maxSY = Float.NEGATIVE_INFINITY
                    for (pi in pts.indices) {
                        val p = pts[pi]
                        val px = worldToScreenX(p.first)
                        val py = worldToScreenY(p.second)
                        if (px < minSX) minSX = px
                        if (px > maxSX) maxSX = px
                        if (py < minSY) minSY = py
                        if (py > maxSY) maxSY = py
                    }
                    if (maxSX < -40f || minSX > w + 40f || maxSY < -40f || minSY > h + 40f) continue

                    hullPath.rewind()
                    val last = pts[pts.lastIndex]
                    val first = pts[0]
                    hullPath.moveTo(
                        (worldToScreenX(last.first) + worldToScreenX(first.first)) * 0.5f,
                        (worldToScreenY(last.second) + worldToScreenY(first.second)) * 0.5f
                    )
                    for (pi in pts.indices) {
                        val curr = pts[pi]
                        val next = pts[(pi + 1) % pts.size]
                        val cx = worldToScreenX(curr.first)
                        val cy = worldToScreenY(curr.second)
                        val mx = (cx + worldToScreenX(next.first)) * 0.5f
                        val my = (cy + worldToScreenY(next.second)) * 0.5f
                        hullPath.quadTo(cx, cy, mx, my)
                    }
                    hullPath.close()
                    hullFillPaint.color = withArgbAlpha(clusterArgb, hullFillAlpha)
                    nc.drawPath(hullPath, hullFillPaint)
                    if (!isInteracting) {
                        hullStrokePaint.color = withArgbAlpha(clusterArgb, hullStrokeAlpha)
                        nc.drawPath(hullPath, hullStrokePaint)
                    }
                    if (displayOptions.showLabels && !isInteracting && camZoom >= 0.42f && (maxSX - minSX) > 76f * densityPx) {
                        val labelX = (minSX + maxSX) * 0.5f
                        val labelY = minSY + 15f * densityPx
                        val titleText = "${cluster.label.uppercase()} · ${cluster.nodeCount}"
                        clusterLabelPaint.color = withArgbAlpha(clusterArgb, hullLabelAlpha)
                        nc.drawText(titleText, labelX, labelY, clusterLabelPaint)
                    }
                }
            }

            // 1. Batched Base Edges (1–2 native drawLines calls instead of thousands of drawLine calls!)
            if (displayOptions.showEdges && baseEdges.isNotEmpty()) {
                val baseEdgeAlpha = if (hasPath || hasFocus) 0.10f else 0.30f
                baseEdgePaint.color = colorOutline.copy(alpha = baseEdgeAlpha).toArgb()
                baseEdgePaint.pathEffect = null
                val simBaseArgb = if (isDarkTheme) 0xFFA8A8A8.toInt() else 0xFF5C5C5C.toInt()
                val simAlphaInt = if (hasPath || hasFocus) 32 else (if (isDarkTheme) 118 else 102)
                similarEdgePaint.color = withArgbAlpha(simBaseArgb, simAlphaInt)
                similarEdgePaint.pathEffect = if (!isInteracting && camZoom >= 0.65f && baseEdges.size <= 3500) dashEffect else null

                val maxBudget = when {
                    isInteracting && camZoom < 0.35f -> 1000
                    isInteracting -> 2200
                    camZoom < 0.35f -> 2200
                    else -> 4600
                }
                val edgeStep = (baseEdges.size / maxBudget).coerceAtLeast(1)
                val minEdgeLenPx = if (isInteracting) 4f * densityPx else 2.5f * densityPx

                scratch.ensureBaseEdgeCap(maxBudget * 4 + 16)
                scratch.ensureSimilarEdgeCap((maxBudget / 2).coerceAtLeast(64) * 4)
                val baseBuf = scratch.baseEdgeBuf
                val simBuf = scratch.similarEdgeBuf
                var basePos = 0
                var simPos = 0

                var edgeIdx = 0
                while (edgeIdx < baseEdges.size) {
                    val re = baseEdges[edgeIdx]
                    edgeIdx += edgeStep
                    val x1 = nodeScreenX(re.src)
                    val y1 = nodeScreenY(re.src)
                    val x2 = nodeScreenX(re.dst)
                    val y2 = nodeScreenY(re.dst)
                    if (maxOf(x1, x2) < -40f || minOf(x1, x2) > w + 40f ||
                        maxOf(y1, y2) < -40f || minOf(y1, y2) > h + 40f
                    ) continue
                    if (abs(x2 - x1) + abs(y2 - y1) < minEdgeLenPx) continue

                    val relType = re.edge.relationType
                    if (camZoom < 0.45f && baseEdges.size > 1200 &&
                        (relType == GraphRelationType.CO_OCCURS || relType == GraphRelationType.TAGGED_WITH)
                    ) continue

                    if (relType == GraphRelationType.SIMILAR_TO) {
                        if (simPos + 4 <= simBuf.size) {
                            simBuf[simPos++] = x1
                            simBuf[simPos++] = y1
                            simBuf[simPos++] = x2
                            simBuf[simPos++] = y2
                        }
                    } else {
                        if (basePos + 4 <= baseBuf.size) {
                            baseBuf[basePos++] = x1
                            baseBuf[basePos++] = y1
                            baseBuf[basePos++] = x2
                            baseBuf[basePos++] = y2
                        }
                    }
                }
                if (basePos > 0) {
                    nc.drawLines(baseBuf, 0, basePos, baseEdgePaint)
                }
                if (simPos > 0) {
                    nc.drawLines(simBuf, 0, simPos, similarEdgePaint)
                }
            }

            // 1b. Highlighted Focus / Path Edges
            if (highlightedEdges.isNotEmpty() && (displayOptions.showEdges || hasPath || hasFocus)) {
                val pathEdgeArgb = if (isDarkTheme) 0xFFEDEDED.toInt() else 0xFF141414.toInt()
                val edgePath = scratch.edgePath
                val arrowPath = scratch.arrowPath

                for (i in highlightedEdges.indices) {
                    val (re, isOnPath) = highlightedEdges[i]
                    val edge = re.edge
                    val x1 = nodeScreenX(re.src)
                    val y1 = nodeScreenY(re.src)
                    val x2 = nodeScreenX(re.dst)
                    val y2 = nodeScreenY(re.dst)
                    val dx = x2 - x1
                    val dy = y2 - y1
                    val dist = hypot(dx, dy).coerceAtLeast(1f)
                    val invDist = 1f / dist
                    val ux = dx * invDist
                    val uy = dy * invDist
                    val endR = (re.dst.radius * camZoom).coerceIn(7f, 44f) + 3f * densityPx
                    val endX = x2 - ux * endR
                    val endY = y2 - uy * endR

                    val edgeArgb = if (isOnPath) {
                        pathEdgeArgb
                    } else {
                        val targetKindArgb = kindAccentPalette[re.dst.kind.ordinal]
                        withArgbAlpha(targetKindArgb, 215)
                    }
                    highlightEdgePaint.color = edgeArgb
                    highlightEdgePaint.strokeWidth = (if (isOnPath) 2.5f else 1.7f) * densityPx
                    highlightEdgePaint.pathEffect = if (!isOnPath && (
                            edge.relationType == GraphRelationType.SIMILAR_TO ||
                            edge.relationType == GraphRelationType.CONTRADICTS ||
                            edge.relationType == GraphRelationType.SUPERSEDES
                        )
                    ) dashEffect else null

                    val curveOffset = (dist * 0.08f).coerceAtMost(24f * densityPx)
                    val ctrlX = (x1 + endX) * 0.5f - uy * curveOffset
                    val ctrlY = (y1 + endY) * 0.5f + ux * curveOffset
                    edgePath.rewind()
                    edgePath.moveTo(x1, y1)
                    edgePath.quadTo(ctrlX, ctrlY, endX, endY)
                    nc.drawPath(edgePath, highlightEdgePaint)

                    val arrowLen = (if (isOnPath) 8.5f else 7f) * densityPx
                    val angle = atan2(endY - ctrlY, endX - ctrlX)
                    val a1 = angle - 2.65f
                    val a2 = angle + 2.65f
                    arrowPath.rewind()
                    arrowPath.moveTo(endX, endY)
                    arrowPath.lineTo(endX + cos(a1) * arrowLen, endY + sin(a1) * arrowLen)
                    arrowPath.lineTo(endX + cos(a2) * arrowLen, endY + sin(a2) * arrowLen)
                    arrowPath.close()
                    arrowFillPaint.color = edgeArgb
                    nc.drawPath(arrowPath, arrowFillPaint)

                    if (displayOptions.showEdgeLabels && !isInteracting && dist > 60f * densityPx) {
                        val mx = 0.25f * x1 + 0.5f * ctrlX + 0.25f * endX
                        val my = 0.25f * y1 + 0.5f * ctrlY + 0.25f * endY
                        val rawLabel = VisualKnowledgeGraphEngine.formatEdgeLabel(edge)
                        val (relText, tw) = edgeLabelWidthCache.getOrPut(rawLabel) {
                            val t = if (rawLabel.length > 26) rawLabel.take(25) + "…" else rawLabel
                            t to edgeLabelPaint.measureText(t)
                        }
                        val padH = 5f * densityPx
                        val padV = 2.5f * densityPx
                        nc.drawRoundRect(
                            mx - tw * 0.5f - padH,
                            my - edgeLabelPaint.textSize * 0.5f - padV,
                            mx + tw * 0.5f + padH,
                            my + edgeLabelPaint.textSize * 0.5f + padV,
                            6f * densityPx,
                            6f * densityPx,
                            labelBgPaint
                        )
                        nc.drawText(relText, mx, my + edgeLabelPaint.textSize * 0.34f, edgeLabelPaint)
                    }
                }
            }

            // 2. Draw Nodes (color-coded batched drawPoints when zoomed out + zero-allocation tinted circles/hexagons/bitmaps)
            val tinyThreshold = 3.2f * densityPx
            scratch.tinyNodeByKindPos.fill(0)
            scratch.tinyHubByKindPos.fill(0)

            val colorOnSurfaceArgb = colorOnSurface.toArgb()
            val colorSurfaceArgb = colorSurface.toArgb()
            val selectedRingArgb = if (isDarkTheme) 0xFFFFFFFF.toInt() else 0xFF141414.toInt()
            val selectedGlyphArgb = if (isDarkTheme) 0xFF101010.toInt() else 0xFFFFFFFF.toInt()
            val hexPath = scratch.hexPath
            val dstRect = scratch.dstRect
            val showThumbs = displayOptions.showThumbnails && camZoom >= 0.42f

            for (i in nodes.indices) {
                val node = nodes[i]
                val sx = nodeScreenX(node)
                val sy = nodeScreenY(node)
                val sr = (node.radius * camZoom).coerceIn(1.8f * densityPx, 48f * densityPx)
                if (sx + sr < -32f || sx - sr > w + 32f || sy + sr < -32f || sy - sr > h + 32f) continue

                val isSelected = hasFocus && node.id == selectedNodeId
                val isOnPath = hasPath && node.id in pathNodeSet
                val isNeighbor = hasFocus && node.id in focusedNeighborIds
                val isSearchHit = hasSearch && node.id in searchMatchIds
                val dimmed = when {
                    hasPath -> !isOnPath
                    hasFocus -> !isNeighbor
                    hasSearch -> !isSearchHit && !isSelected
                    else -> false
                }

                val kindIdx = node.kind.ordinal

                // Ultra-fast color-coded batched dot path when zoomed far out
                if (sr < tinyThreshold && !isSelected && !isOnPath && !isSearchHit && !isNeighbor) {
                    if (node.isHub) {
                        scratch.pushTinyHub(kindIdx, sx, sy)
                    } else {
                        scratch.pushTinyNode(kindIdx, sx, sy)
                    }
                    continue
                }

                val alphaInt = if (dimmed) 54 else 255
                val strokeAlphaInt = if (dimmed) 64 else 235

                val kindAccentArgb = kindAccentPalette[kindIdx]
                val strokeBaseArgb = when {
                    isSelected -> selectedRingArgb
                    else -> kindAccentArgb
                }
                val strokeW = (if (isSelected || isOnPath) 2.4f else if (node.isHub) 2.0f else 1.5f) * densityPx

                val rawPhotoBmp = if (showThumbs && node.kind == GraphNodeKind.PHOTO && !node.isHub && sr >= 7.5f * densityPx) {
                    photoThumbs[node.id]
                } else {
                    null
                }
                val photoBmp = if (rawPhotoBmp != null && !rawPhotoBmp.isRecycled) rawPhotoBmp else null

                val visualRadius: Float
                if (photoBmp != null) {
                    visualRadius = sr
                    if (!dimmed && !isInteracting && (isSelected || isOnPath || isSearchHit)) {
                        nodeFillPaint.color = withArgbAlpha(kindAccentArgb, if (isDarkTheme) 56 else 44)
                        nc.drawCircle(sx, sy, sr + 5.0f * densityPx, nodeFillPaint)
                    }
                    dstRect.set(sx - sr, sy - sr, sx + sr, sy + sr)
                    bitmapPaint.alpha = alphaInt
                    nc.drawBitmap(photoBmp, null, dstRect, bitmapPaint)
                    nodeStrokePaint.color = strokeBaseArgb
                    nodeStrokePaint.alpha = strokeAlphaInt
                    nodeStrokePaint.strokeWidth = strokeW
                    nc.drawCircle(sx, sy, sr, nodeStrokePaint)
                } else {
                    // Nodes without a real thumbnail render as a clean solid point (no icon, no outer circle/shell)
                    val dotR = (when {
                        isSelected || isOnPath || isSearchHit -> 5.5f
                        node.isHub -> 4.4f
                        else -> 3.2f
                    }) * densityPx
                    visualRadius = dotR
                    if (!dimmed && !isInteracting && (isSelected || isOnPath || isSearchHit)) {
                        nodeFillPaint.color = withArgbAlpha(selectedRingArgb, if (isDarkTheme) 56 else 44)
                        nc.drawCircle(sx, sy, dotR + 4.5f * densityPx, nodeFillPaint)
                    }
                    nodeFillPaint.color = if (isSelected || isOnPath || isSearchHit) selectedRingArgb else kindAccentArgb
                    nodeFillPaint.alpha = if (dimmed) 54 else if (isSelected || isOnPath || isSearchHit || node.isHub) 255 else 225
                    nc.drawCircle(sx, sy, dotR, nodeFillPaint)
                }

                if (node.isPinned && !dimmed) {
                    val pinOff = if (photoBmp != null) visualRadius * 0.72f else visualRadius + 2.6f * densityPx
                    nodeFillPaint.color = colorSurfaceArgb
                    nodeFillPaint.alpha = 255
                    nc.drawCircle(sx + pinOff, sy - pinOff, 3.2f * densityPx, nodeFillPaint)
                    nodeFillPaint.color = colorOnSurfaceArgb
                    nodeFillPaint.alpha = 255
                    nc.drawCircle(sx + pinOff, sy - pinOff, 2.0f * densityPx, nodeFillPaint)
                }
            }

            // Flush batched zoomed-out tiny nodes per kind (at most 11 fast drawPoints calls)
            val tinyNodeAlpha = if (hasPath || hasFocus || hasSearch) 52 else 210
            val tinyHubAlpha = if (hasPath || hasFocus || hasSearch) 68 else 242
            tinyNodePaint.strokeWidth = (3.8f * densityPx).coerceAtLeast(4.5f)
            tinyHubPaint.strokeWidth = (5.6f * densityPx).coerceAtLeast(6.5f)
            for (k in 0 until VISUAL_KIND_COUNT) {
                val nPos = scratch.tinyNodeByKindPos[k]
                if (nPos > 0) {
                    tinyNodePaint.color = withArgbAlpha(kindAccentPalette[k], tinyNodeAlpha)
                    nc.drawPoints(scratch.tinyNodeByKindBuf[k], 0, nPos, tinyNodePaint)
                }
                val hPos = scratch.tinyHubByKindPos[k]
                if (hPos > 0) {
                    tinyHubPaint.color = withArgbAlpha(kindAccentPalette[k], tinyHubAlpha)
                    nc.drawPoints(scratch.tinyHubByKindBuf[k], 0, hPos, tinyHubPaint)
                }
            }

            // 3. Zero-Allocation Decluttered Labels (pre-sorted priority order, cached text widths)
            if (displayOptions.showLabels) {
                val maxLabels = if (isInteracting) 12 else 36
                val placedX = scratch.placedLabelX
                val placedY = scratch.placedLabelY
                var placedCount = 0
                val minLabelDx = 78f * densityPx
                val minLabelDy = 20f * densityPx
                val padH = 6f * densityPx
                val padV = 3f * densityPx
                val cornerR = 8f * densityPx

                fun tryDrawLabel(node: VisualGraphNode, forcePriority: Boolean) {
                    if (placedCount >= maxLabels) return
                    val sx = nodeScreenX(node)
                    val sy = nodeScreenY(node)
                    val sr = (node.radius * camZoom).coerceIn(1.8f * densityPx, 48f * densityPx)
                    if (sx + sr < -32f || sx - sr > w + 32f || sy + sr < -32f || sy - sr > h + 32f) return
                    val lx = sx
                    val ly = sy + sr + 12f * densityPx
                    if (!forcePriority) {
                        for (p in 0 until placedCount) {
                            if (abs(lx - placedX[p]) < minLabelDx && abs(ly - placedY[p]) < minLabelDy) {
                                return
                            }
                        }
                    }
                    placedX[placedCount] = lx
                    placedY[placedCount] = ly
                    placedCount++

                    val paint = if (node.isHub || forcePriority) hubLabelPaint else labelPaint
                    val cacheKey = if (node.isHub || forcePriority) "H:${node.id}" else "N:${node.id}"
                    val (text, tw) = labelWidthCache.getOrPut(cacheKey) {
                        val truncated = if (node.label.length > 20) node.label.take(19) + "…" else node.label
                        truncated to paint.measureText(truncated)
                    }
                    nc.drawRoundRect(
                        lx - tw * 0.5f - padH,
                        ly - paint.textSize + 1f * densityPx - padV,
                        lx + tw * 0.5f + padH,
                        ly + 3f * densityPx + padV,
                        cornerR,
                        cornerR,
                        labelBgPaint
                    )
                    nc.drawText(text, lx, ly, paint)
                }

                // Pass A: High-priority nodes (selected, path, search hits, focused neighbors)
                if (hasFocus || hasPath || hasSearch) {
                    for (i in nodes.indices) {
                        if (placedCount >= maxLabels) break
                        val node = nodes[i]
                        val isPriority = (hasFocus && node.id == selectedNodeId) ||
                            (hasPath && node.id in pathNodeSet) ||
                            (hasSearch && node.id in searchMatchIds)
                        if (isPriority) {
                            tryDrawLabel(node, forcePriority = true)
                        }
                    }
                    if (hasFocus && !hasPath && !isInteracting) {
                        for (i in nodes.indices) {
                            if (placedCount >= maxLabels) break
                            val node = nodes[i]
                            if (node.id != selectedNodeId && node.id in focusedNeighborIds) {
                                tryDrawLabel(node, forcePriority = false)
                            }
                        }
                    }
                }

                // Pass B: Pre-sorted hubs & zoomed-in nodes (zero per-frame sorting!)
                if (!hasPath && !hasFocus && !hasSearch) {
                    val allowNonHubs = !isInteracting && camZoom >= 0.72f
                    for (k in nodesByLabelPriority.indices) {
                        if (placedCount >= maxLabels) break
                        val node = nodes[nodesByLabelPriority[k]]
                        if (!node.isHub && !allowNonHubs) break
                        tryDrawLabel(node, forcePriority = false)
                    }
                }
            }
        }
    }
}
