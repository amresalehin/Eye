package com.amresalehin.emregallery.ui

import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.FilterCenterFocus
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.knowledge.KnowledgeEdge
import com.amresalehin.emregallery.knowledge.KnowledgeMemoryDynamics
import com.amresalehin.emregallery.knowledge.KnowledgeNode
import com.amresalehin.emregallery.knowledge.KnowledgeNodeType
import com.amresalehin.emregallery.knowledge.KnowledgeRelationType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

private const val CONSTELLATION_MIN_SCALE = ConstellationHeatmapRenderer.MIN_SCALE
private const val CONSTELLATION_MAX_SCALE = ConstellationHeatmapRenderer.MAX_SCALE
private const val CONSTELLATION_ZOOM_STEP = 1.28f

internal data class ConstellationFitTransform(
    val scale: Float,
    val panOffset: Offset
)

@Composable
internal fun ConstellationScreen(
    nodes: List<KnowledgeNode>,
    edges: List<KnowledgeEdge>,
    pageBackground: Color,
    cardBackground: Color,
    cardBorder: BorderStroke,
    onNodeTap: (KnowledgeNode) -> Unit,
    onBack: () -> Unit,
    nodePreviewUris: Map<String, List<String>> = emptyMap(),
    mediaByUri: Map<String, MediaItem> = emptyMap(),
    onOpenMedia: (MediaItem, List<MediaItem>) -> Unit = { _, _ -> }
) {
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    var selectedTypeFilter by remember { mutableStateOf<KnowledgeNodeType?>(null) }
    var searchQuery by remember { mutableStateOf("") }
    var focusedNodeId by remember { mutableStateOf<String?>(null) }
    var scale by remember { mutableFloatStateOf(1f) }
    var panOffset by remember { mutableStateOf(Offset.Zero) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    var graphExpanded by remember { mutableStateOf(false) }
    var drawerExpanded by remember { mutableStateOf(false) }
    var hasInitialGraphFit by remember { mutableStateOf(false) }

    val graphPanelWeight by animateFloatAsState(
        targetValue = when {
            graphExpanded -> 4.2f
            drawerExpanded -> 0.8f
            else -> 1.25f
        },
        animationSpec = tween(durationMillis = 320),
        label = "constellationGraphPanelWeight"
    )
    val drawerPanelWeight by animateFloatAsState(
        targetValue = when {
            drawerExpanded -> 4.2f
            graphExpanded -> 0.8f
            else -> 1.0f
        },
        animationSpec = tween(durationMillis = 320),
        label = "constellationDrawerPanelWeight"
    )

    val visibleNodes = remember(nodes, selectedTypeFilter) {
        val filter = selectedTypeFilter
        if (filter == null) nodes else nodes.filter { it.type == filter }
    }
    val visibleNodeIds = remember(visibleNodes) { visibleNodes.mapTo(HashSet(visibleNodes.size)) { it.id } }
    val visibleNodeMap = remember(visibleNodes) { visibleNodes.associateBy { it.id } }
    val visibleEdges = remember(edges, visibleNodeIds, selectedTypeFilter) {
        buildVisibleConstellationEdges(
            allEdges = edges,
            visibleNodeIds = visibleNodeIds,
            includeTwoHopProjection = selectedTypeFilter != null
        )
    }

    // Clear focus if the focused node is filtered out
    LaunchedEffect(visibleNodeIds) {
        if (focusedNodeId != null && focusedNodeId !in visibleNodeIds) {
            focusedNodeId = null
        }
    }

    // Search matching node IDs (highlights on graph and filters drawer)
    val trimmedQuery = searchQuery.trim()
    val searchMatchIds = remember(visibleNodes, trimmedQuery) {
        if (trimmedQuery.isEmpty()) {
            emptySet()
        } else {
            val q = trimmedQuery.lowercase(Locale.getDefault())
            visibleNodes.asSequence()
                .filter { node ->
                    node.label.lowercase(Locale.getDefault()).contains(q) ||
                        node.summary.lowercase(Locale.getDefault()).contains(q) ||
                        node.type.displayLabel.lowercase(Locale.getDefault()).contains(q)
                }
                .mapTo(HashSet()) { it.id }
        }
    }

    // Sub-branch adjacency for Obsidian-style focus & sub-branch exploration
    val adjacency = remember(visibleEdges) {
        val map = HashMap<String, MutableList<Pair<String, KnowledgeEdge>>>()
        for (edge in visibleEdges) {
            map.getOrPut(edge.sourceId) { ArrayList() }.add(edge.targetId to edge)
            map.getOrPut(edge.targetId) { ArrayList() }.add(edge.sourceId to edge)
        }
        map
    }
    val nodeDegrees = remember(adjacency) {
        adjacency.mapValues { it.value.size }
    }

    val focusedNode = focusedNodeId?.let { visibleNodeMap[it] }
    val subBranchNodeIds = remember(focusedNodeId, adjacency) {
        val fid = focusedNodeId ?: return@remember emptySet<String>()
        val set = LinkedHashSet<String>()
        set.add(fid)
        adjacency[fid].orEmpty().forEach { (neighborId, _) -> set.add(neighborId) }
        set
    }
    val subBranchNodes = remember(focusedNodeId, adjacency, visibleNodeMap) {
        val fid = focusedNodeId ?: return@remember emptyList<KnowledgeNode>()
        adjacency[fid].orEmpty()
            .sortedByDescending { it.second.weight }
            .mapNotNull { visibleNodeMap[it.first] }
            .distinctBy { it.id }
    }

    val nodeSalience = remember(visibleNodes) {
        val now = System.currentTimeMillis()
        visibleNodes.associate { it.id to KnowledgeMemoryDynamics.normalizedSalience(it.effectiveActivation(now)) }
    }
    val positions = remember(visibleNodes, visibleEdges, canvasSize) {
        val raw = computeConstellationPositions(
            visibleNodes,
            visibleEdges,
            canvasSize.width.toFloat(),
            canvasSize.height.toFloat()
        )
        resolveConstellationNodeCollisions(
            nodes = visibleNodes,
            positions = raw,
            canvasWidth = canvasSize.width.toFloat(),
            canvasHeight = canvasSize.height.toFloat()
        )
    }

    fun fitToContainer(targetIds: Set<String>? = null, minScale: Float = CONSTELLATION_MIN_SCALE) {
        val targetPositions = if (targetIds.isNullOrEmpty()) {
            positions
        } else {
            positions.filterKeys { it in targetIds }
        }
        val fit = computeFitToContainerTransform(
            positions = targetPositions,
            canvasWidth = canvasSize.width.toFloat(),
            canvasHeight = canvasSize.height.toFloat()
        )
        val clampedScale = fit.scale.coerceIn(minScale, CONSTELLATION_MAX_SCALE)
        val scaleRatio = if (fit.scale > 0.001f) clampedScale / fit.scale else 1f
        scale = clampedScale
        panOffset = Offset(fit.panOffset.x * scaleRatio, fit.panOffset.y * scaleRatio)
    }

    // Fit once on first measurement. Panel expansion changes canvas dimensions, but
    // must not reset the user's current zoom or pan transform.
    LaunchedEffect(positions, canvasSize) {
        if (!hasInitialGraphFit && positions.isNotEmpty() &&
            canvasSize.width > 0 && canvasSize.height > 0
        ) {
            fitToContainer()
            hasInitialGraphFit = true
        }
    }
    LaunchedEffect(visibleNodeIds, visibleEdges) {
        if (hasInitialGraphFit && positions.isNotEmpty() &&
            canvasSize.width > 0 && canvasSize.height > 0
        ) {
            fitToContainer()
        }
    }

    // Auto-frame search matches when user types a query
    LaunchedEffect(searchMatchIds) {
        if (trimmedQuery.isNotEmpty() && searchMatchIds.isNotEmpty()) {
            fitToContainer(searchMatchIds)
        }
    }

    val viewportNodes = remember(visibleNodes, positions, scale, panOffset, canvasSize, trimmedQuery, searchMatchIds) {
        val base = filterConstellationViewportNodes(
            nodes = visibleNodes,
            positions = positions,
            canvasWidth = canvasSize.width.toFloat(),
            canvasHeight = canvasSize.height.toFloat(),
            scale = scale,
            panOffset = panOffset
        )
        if (trimmedQuery.isNotEmpty()) {
            visibleNodes.filter { it.id in searchMatchIds }
        } else {
            base
        }
    }

    val typeFilters = remember {
        listOf(
            null to "All",
            KnowledgeNodeType.PERSON to "People",
            KnowledgeNodeType.PLACE to "Places",
            KnowledgeNodeType.CONCEPT to "Concepts",
            KnowledgeNodeType.EPISODE to "Chapters",
            KnowledgeNodeType.NOTE to "Notes"
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(pageBackground)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            ConstellationTopBar(
                query = searchQuery,
                onQueryChange = { searchQuery = it },
                onClearQuery = {
                    searchQuery = ""
                    fitToContainer()
                },
                onSearchSubmit = {
                    keyboardController?.hide()
                    focusManager.clearFocus()
                },
                onBack = onBack,
                onFitToContainer = {
                    focusedNodeId = null
                    fitToContainer(if (trimmedQuery.isNotEmpty() && searchMatchIds.isNotEmpty()) searchMatchIds else null)
                }
            )

            // Type Filter Pills
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                    .testTag("constellation_filter_pills_row"),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                typeFilters.forEach { (type, label) ->
                    val selected = selectedTypeFilter == type
                    Surface(
                        onClick = {
                            selectedTypeFilter = type
                            focusedNodeId = null
                        },
                        shape = CircleShape,
                        color = if (selected) MaterialTheme.colorScheme.inverseSurface else cardBackground,
                        border = if (selected) null else cardBorder,
                        shadowElevation = 2.dp
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                        )
                    }
                }
            }

            // Rounded Constellation Container with PhotoMap-style zoom-adaptive heatmap + thumbnails
            ConstellationGraphContainer(
                visibleNodes = visibleNodes,
                visibleEdges = visibleEdges,
                positions = positions,
                nodeSalience = nodeSalience,
                nodePreviewUris = nodePreviewUris,
                mediaByUri = mediaByUri,
                focusedNodeId = focusedNodeId,
                isExpanded = graphExpanded,
                isCompact = drawerExpanded,
                onToggleExpanded = {
                    if (graphExpanded) graphExpanded = false
                    else {
                        graphExpanded = true
                        drawerExpanded = false
                    }
                },
                subBranchNodeIds = subBranchNodeIds,
                searchQueryActive = trimmedQuery.isNotEmpty(),
                searchMatchIds = searchMatchIds,
                scale = scale,
                panOffset = panOffset,
                canvasSize = canvasSize,
                onCanvasSizeChanged = { canvasSize = it },
                onTransform = { centroid, pan, zoom ->
                    // Smooth zoom around gesture centroid
                    val oldScale = scale
                    val newScale = (oldScale * zoom).coerceIn(CONSTELLATION_MIN_SCALE, CONSTELLATION_MAX_SCALE)
                    val cx = canvasSize.width / 2f
                    val cy = canvasSize.height / 2f
                    val scaleRatio = newScale / oldScale
                    val dx = centroid.x - cx - panOffset.x
                    val dy = centroid.y - cy - panOffset.y
                    panOffset = Offset(
                        x = panOffset.x + pan.x - dx * (scaleRatio - 1f),
                        y = panOffset.y + pan.y - dy * (scaleRatio - 1f)
                    )
                    scale = newScale
                },
                onZoomIn = {
                    val oldScale = scale
                    val newScale = (oldScale * CONSTELLATION_ZOOM_STEP).coerceIn(CONSTELLATION_MIN_SCALE, CONSTELLATION_MAX_SCALE)
                    val ratio = newScale / oldScale
                    panOffset = Offset(panOffset.x * ratio, panOffset.y * ratio)
                    scale = newScale
                },
                onZoomOut = {
                    val oldScale = scale
                    val newScale = (oldScale / CONSTELLATION_ZOOM_STEP).coerceIn(CONSTELLATION_MIN_SCALE, CONSTELLATION_MAX_SCALE)
                    val ratio = newScale / oldScale
                    panOffset = Offset(panOffset.x * ratio, panOffset.y * ratio)
                    scale = newScale
                },
                onTapNode = { tapped ->
                    if (focusedNodeId == tapped.id) {
                        onNodeTap(tapped)
                    } else {
                        focusedNodeId = tapped.id
                        val branchIds = LinkedHashSet<String>().apply {
                            add(tapped.id)
                            adjacency[tapped.id].orEmpty().forEach { add(it.first) }
                        }
                        fitToContainer(branchIds, minScale = 1.25f)
                    }
                },
                onTapHotspot = { hotspotNodes ->
                    focusedNodeId = null
                    fitToContainer(
                        targetIds = hotspotNodes.mapTo(LinkedHashSet()) { it.id },
                        minScale = 1.45f
                    )
                },
                onTapEmpty = {
                    if (focusedNodeId != null) {
                        focusedNodeId = null
                    }
                },
                modifier = Modifier.weight(graphPanelWeight)
            )

            // Bottom drawer remains visible and independently expandable.
            ConstellationDetailsCard(
                totalNodes = nodes.size,
                filteredTotal = visibleNodes.size,
                viewportNodes = viewportNodes,
                focusedNode = focusedNode,
                subBranchNodes = subBranchNodes,
                searchQuery = trimmedQuery,
                nodeDegrees = nodeDegrees,
                nodePreviewUris = nodePreviewUris,
                mediaByUri = mediaByUri,
                onSelectSubBranchNode = { neighbor ->
                    focusedNodeId = neighbor.id
                    val branchIds = LinkedHashSet<String>().apply {
                        add(neighbor.id)
                        adjacency[neighbor.id].orEmpty().forEach { add(it.first) }
                    }
                    fitToContainer(branchIds, minScale = 1.25f)
                },
                onClearFocus = {
                    focusedNodeId = null
                    fitToContainer()
                },
                onNodeTap = onNodeTap,
                onOpenMedia = onOpenMedia,
                isExpanded = drawerExpanded,
                onToggleExpanded = {
                    if (drawerExpanded) drawerExpanded = false
                    else {
                        drawerExpanded = true
                        graphExpanded = false
                    }
                },
                modifier = Modifier.weight(drawerPanelWeight)
            )
        }
    }
}

@Composable
private fun ConstellationTopBar(
    query: String,
    onQueryChange: (String) -> Unit,
    onClearQuery: () -> Unit,
    onSearchSubmit: () -> Unit,
    onBack: () -> Unit,
    onFitToContainer: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 4.dp,
            shadowElevation = 8.dp,
            border = BorderStroke(
                1.dp,
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .testTag("constellation_search_bar")
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.size(44.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }
                Icon(
                    imageVector = Icons.Default.Search,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(10.dp))
                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.CenterStart
                ) {
                    if (query.isEmpty()) {
                        Text(
                            text = "Search constellation…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    BasicTextField(
                        value = query,
                        onValueChange = onQueryChange,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { onSearchSubmit() }),
                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                            color = MaterialTheme.colorScheme.onSurface
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (query.isNotEmpty()) {
                    IconButton(
                        onClick = onClearQuery,
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Clear search",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                IconButton(
                    onClick = onFitToContainer,
                    modifier = Modifier
                        .size(40.dp)
                        .testTag("constellation_fit_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.FilterCenterFocus,
                        contentDescription = "Fit to container",
                        modifier = Modifier.size(20.dp),
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
    }
}

private fun constellationNodeRadiusPx(
    salience: Float,
    scale: Float,
    isFocused: Boolean,
    densityPxPerDp: Float
): Float {
    val radiusDp = (15f + salience * 6.5f) * scale.coerceIn(0.80f, 1.50f) * (if (isFocused) 1.16f else 1f)
    return radiusDp * densityPxPerDp
}

@Composable
private fun ConstellationGraphContainer(
    visibleNodes: List<KnowledgeNode>,
    visibleEdges: List<KnowledgeEdge>,
    positions: Map<String, Offset>,
    nodeSalience: Map<String, Float>,
    nodePreviewUris: Map<String, List<String>>,
    mediaByUri: Map<String, MediaItem>,
    focusedNodeId: String?,
    isExpanded: Boolean,
    isCompact: Boolean,
    onToggleExpanded: () -> Unit,
    subBranchNodeIds: Set<String>,
    searchQueryActive: Boolean,
    searchMatchIds: Set<String>,
    scale: Float,
    panOffset: Offset,
    canvasSize: IntSize,
    onCanvasSizeChanged: (IntSize) -> Unit,
    onTransform: (centroid: Offset, pan: Offset, zoom: Float) -> Unit,
    onZoomIn: () -> Unit,
    onZoomOut: () -> Unit,
    onTapNode: (KnowledgeNode) -> Unit,
    onTapHotspot: (List<KnowledgeNode>) -> Unit,
    onTapEmpty: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val densityPxPerDp = density.density
    val tapRadiusPx = with(density) { 32.dp.toPx() }
    val hotspotTapRadiusPx = with(density) { 58.dp.toPx() }
    val labelTextSizePx = with(density) { 11.sp.toPx() }
    val primaryColor = MaterialTheme.colorScheme.primary
    val secondaryColor = MaterialTheme.colorScheme.secondary
    val tertiaryColor = MaterialTheme.colorScheme.tertiary
    val outlineColor = MaterialTheme.colorScheme.outlineVariant
    val surfaceColor = MaterialTheme.colorScheme.surface
    val labelColorArgb = MaterialTheme.colorScheme.onSurface.toArgb()

    val bitmapPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            isFilterBitmap = true
            isDither = true
        }
    }
    val labelPaint = remember(labelColorArgb, labelTextSizePx) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = labelColorArgb
            textSize = labelTextSizePx
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        }
    }
    val focusedLabelPaint = remember(labelColorArgb, labelTextSizePx) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = labelColorArgb
            textSize = labelTextSizePx * 1.06f
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
    }

    val orderedNodes = remember(visibleNodes, nodeSalience) {
        visibleNodes.sortedByDescending { nodeSalience[it.id] ?: 0f }
    }

    // Debounced off-thread Gaussian density heatmap matching PhotoHeatmapOverlay
    var renderedHeatmap by remember { mutableStateOf<RenderedConstellationHeatmap?>(null) }
    DisposableEffect(Unit) {
        onDispose {
            renderedHeatmap?.bitmap?.recycle()
            renderedHeatmap = null
        }
    }

    val heatmapSignature = remember(visibleNodes, positions, focusedNodeId, searchMatchIds, nodePreviewUris) {
        var h = visibleNodes.size
        h = 31 * h + positions.hashCode()
        h = 31 * h + (focusedNodeId?.hashCode() ?: 0)
        h = 31 * h + searchMatchIds.hashCode()
        h = 31 * h + nodePreviewUris.size
        h
    }
    val heatmapKey = remember(canvasSize, scale, panOffset, heatmapSignature) {
        ConstellationHeatmapRenderer.buildKey(
            width = canvasSize.width,
            height = canvasSize.height,
            scale = scale,
            panOffset = panOffset,
            contentSignature = heatmapSignature
        )
    }

    LaunchedEffect(heatmapKey) {
        if (canvasSize.width <= 0 || canvasSize.height <= 0 || positions.isEmpty()) {
            val prev = renderedHeatmap
            renderedHeatmap = null
            prev?.bitmap?.recycle()
            return@LaunchedEffect
        }
        // Debounce during active pinch/pan; render immediately on first load
        if (renderedHeatmap != null) {
            delay(75L)
        }
        val captureW = canvasSize.width
        val captureH = canvasSize.height
        val captureScale = scale
        val capturePan = panOffset
        val cx = captureW / 2f
        val cy = captureH / 2f
        val hasFocus = focusedNodeId != null

        val projectedPoints = ArrayList<ConstellationHeatmapPoint>(orderedNodes.size)
        for (node in orderedNodes) {
            val base = positions[node.id] ?: continue
            val sx = (base.x - cx) * captureScale + cx + capturePan.x
            val sy = (base.y - cy) * captureScale + cy + capturePan.y
            val baseWeight = ConstellationHeatmapRenderer.nodeHeatWeight(
                evidenceCount = node.evidenceCount,
                linkedMediaCount = nodePreviewUris[node.id]?.size ?: 0
            )
            val weight = when {
                hasFocus -> if (node.id in subBranchNodeIds) baseWeight else baseWeight * 0.14f
                searchQueryActive -> if (node.id in searchMatchIds) baseWeight else baseWeight * 0.14f
                else -> baseWeight
            }
            projectedPoints.add(ConstellationHeatmapPoint(x = sx, y = sy, weight = weight))
        }

        val newBitmap = withContext(Dispatchers.Default) {
            ConstellationHeatmapRenderer.renderBitmap(
                width = captureW,
                height = captureH,
                scale = captureScale,
                densityPxPerDp = densityPxPerDp,
                points = projectedPoints,
                isCancelled = { !coroutineContext.isActive }
            )
        }
        if (newBitmap != null && coroutineContext.isActive) {
            val prev = renderedHeatmap
            renderedHeatmap = RenderedConstellationHeatmap(
                key = heatmapKey,
                bitmap = newBitmap,
                capturedScale = captureScale,
                capturedPan = capturePan
            )
            if (prev?.bitmap !== newBitmap) {
                prev?.bitmap?.recycle()
            }
        } else {
            newBitmap?.recycle()
        }
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .testTag("constellation_graph_card"),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(20.dp))
        ) {
            if (visibleNodes.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "No nodes",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .onSizeChanged(onCanvasSizeChanged)
                        .pointerInput(Unit) {
                            detectTransformGestures { centroid, pan, zoom, _ ->
                                onTransform(centroid, pan, zoom)
                            }
                        }
                        .pointerInput(orderedNodes, positions, scale, panOffset, canvasSize, focusedNodeId, searchQueryActive) {
                            detectTapGestures { tap ->
                                val cx = canvasSize.width / 2f
                                val cy = canvasSize.height / 2f
                                fun toScreen(pt: Offset): Offset = Offset(
                                    x = (pt.x - cx) * scale + cx + panOffset.x,
                                    y = (pt.y - cy) * scale + cy + panOffset.y
                                )
                                val inOverviewHeatmapMode = focusedNodeId == null && !searchQueryActive && scale < 1.05f
                                if (inOverviewHeatmapMode) {
                                    val hotspotNodes = orderedNodes.filter { node ->
                                        val pt = positions[node.id] ?: return@filter false
                                        val sc = toScreen(pt)
                                        hypot(sc.x - tap.x, sc.y - tap.y) <= hotspotTapRadiusPx
                                    }
                                    if (hotspotNodes.size > 1) {
                                        onTapHotspot(hotspotNodes)
                                        return@detectTapGestures
                                    } else if (hotspotNodes.size == 1) {
                                        onTapNode(hotspotNodes.first())
                                        return@detectTapGestures
                                    }
                                    onTapEmpty()
                                    return@detectTapGestures
                                }

                                val hit = orderedNodes.minByOrNull { node ->
                                    val pt = positions[node.id] ?: return@minByOrNull Float.POSITIVE_INFINITY
                                    val sc = toScreen(pt)
                                    hypot(sc.x - tap.x, sc.y - tap.y)
                                }
                                if (hit != null) {
                                    val pt = positions[hit.id]
                                    if (pt != null) {
                                        val sc = toScreen(pt)
                                        if (hypot(sc.x - tap.x, sc.y - tap.y) <= tapRadiusPx) {
                                            onTapNode(hit)
                                            return@detectTapGestures
                                        }
                                    }
                                }
                                onTapEmpty()
                            }
                        }
                ) {
                    // Layer 1: Zoom-adaptive Gaussian Heatmap + Edges + Collision-free Labels
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val cx = size.width / 2f
                        val cy = size.height / 2f
                        val hasFocus = focusedNodeId != null
                        fun toScreen(pt: Offset): Offset = Offset(
                            x = (pt.x - cx) * scale + cx + panOffset.x,
                            y = (pt.y - cy) * scale + cy + panOffset.y
                        )

                        // 1a. Draw cached heatmap bitmap with zero-flicker live reprojection during pinch/pan
                        val hm = renderedHeatmap
                        if (hm != null && !hm.bitmap.isRecycled) {
                            val ratio = scale / hm.capturedScale.coerceAtLeast(0.01f)
                            val left = (-cx - hm.capturedPan.x) * ratio + cx + panOffset.x
                            val top = (-cy - hm.capturedPan.y) * ratio + cy + panOffset.y
                            val dstRect = RectF(left, top, left + size.width * ratio, top + size.height * ratio)
                            drawContext.canvas.nativeCanvas.drawBitmap(hm.bitmap, null, dstRect, bitmapPaint)
                        }

                        // 1b. Constellation edges smoothly fade in as the user zooms into detail
                        val edgeZoomFade = if (hasFocus || searchQueryActive) {
                            1f
                        } else {
                            ((scale - 0.90f) / 0.45f).coerceIn(0f, 1f)
                        }
                        if (edgeZoomFade > 0.02f) {
                            for (edge in visibleEdges) {
                                val p1 = positions[edge.sourceId] ?: continue
                                val p2 = positions[edge.targetId] ?: continue
                                val start = toScreen(p1)
                                val end = toScreen(p2)
                                val projected = edge.contextNote == PROJECTED_TWO_HOP_MARKER
                                val focusedEdge = focusedNodeId != null &&
                                    (edge.sourceId == focusedNodeId || edge.targetId == focusedNodeId)
                                val baseAlpha = when {
                                    focusedEdge -> 0.78f
                                    focusedNodeId != null -> 0.06f
                                    searchQueryActive &&
                                        edge.sourceId in searchMatchIds && edge.targetId in searchMatchIds -> 0.68f
                                    searchQueryActive -> 0.07f
                                    projected -> 0.16f
                                    else -> 0.28f
                                }
                                drawLine(
                                    color = (if (focusedEdge || projected) primaryColor else outlineColor)
                                        .copy(alpha = baseAlpha * edgeZoomFade),
                                    start = start,
                                    end = end,
                                    strokeWidth = if (focusedEdge) 2.6f else 1.25f
                                )
                            }
                        }

                        // 1c. Collision-free labels: major landmark hubs at overview zoom, all visible nodes when zoomed in
                        val occupiedLabelRects = ArrayList<RectF>()
                        val screenCenters = HashMap<String, Offset>(orderedNodes.size)
                        for (node in orderedNodes) {
                            val pt = positions[node.id] ?: continue
                            screenCenters[node.id] = toScreen(pt)
                        }

                        for (node in orderedNodes) {
                            val center = screenCenters[node.id] ?: continue
                            if (center.x < -60f || center.x > size.width + 60f ||
                                center.y < -60f || center.y > size.height + 60f
                            ) continue
                            val salience = nodeSalience[node.id] ?: 0.5f
                            val isFocused = node.id == focusedNodeId
                            val thumbAlpha = ConstellationHeatmapRenderer.thumbnailRevealAlpha(
                                scale = scale,
                                hasFocus = hasFocus,
                                isInSubBranch = node.id in subBranchNodeIds,
                                searchQueryActive = searchQueryActive,
                                isSearchMatch = node.id in searchMatchIds
                            )
                            val labelAlpha = when {
                                isFocused || (hasFocus && node.id in subBranchNodeIds) -> 1f
                                searchQueryActive && node.id in searchMatchIds -> 1f
                                hasFocus || searchQueryActive -> 0.14f
                                scale < 0.95f && salience >= 0.68f -> 0.80f
                                scale < 0.95f -> 0f
                                else -> ((scale - 0.90f) / 0.45f).coerceIn(0.35f, 1f)
                            }
                            if (labelAlpha <= 0.05f) continue

                            val radius = if (thumbAlpha > 0.05f) {
                                constellationNodeRadiusPx(salience, scale, isFocused, densityPxPerDp)
                            } else {
                                10f * densityPxPerDp
                            }
                            val paint = if (isFocused || (scale < 0.95f && salience >= 0.68f)) {
                                focusedLabelPaint
                            } else {
                                labelPaint
                            }
                            val label = if (node.label.length > 18) node.label.take(17) + "…" else node.label
                            val textWidth = paint.measureText(label)
                            val baseline = center.y + radius + labelTextSizePx + 5f * densityPxPerDp
                            val labelRect = RectF(
                                center.x - textWidth / 2f - 4f,
                                baseline - paint.textSize - 2f,
                                center.x + textWidth / 2f + 4f,
                                baseline + 4f
                            )
                            val overlapsLabel = occupiedLabelRects.any { RectF.intersects(it, labelRect) }
                            val overlapsVisibleNode = thumbAlpha > 0.2f && orderedNodes.any { other ->
                                if (other.id == node.id) return@any false
                                val otherCenter = screenCenters[other.id] ?: return@any false
                                val otherRadius = constellationNodeRadiusPx(
                                    salience = nodeSalience[other.id] ?: 0.5f,
                                    scale = scale,
                                    isFocused = other.id == focusedNodeId,
                                    densityPxPerDp = densityPxPerDp
                                )
                                val closestX = otherCenter.x.coerceIn(labelRect.left, labelRect.right)
                                val closestY = otherCenter.y.coerceIn(labelRect.top, labelRect.bottom)
                                hypot(closestX - otherCenter.x, closestY - otherCenter.y) < otherRadius + 3f
                            }
                            if (!overlapsLabel && !overlapsVisibleNode &&
                                labelRect.left >= 2f && labelRect.right <= size.width - 2f
                            ) {
                                paint.alpha = (labelAlpha * 255f).toInt().coerceIn(0, 255)
                                drawContext.canvas.nativeCanvas.drawText(label, center.x, baseline, paint)
                                occupiedLabelRects.add(labelRect)
                            }
                        }
                    }

                    // Layer 2: Zoom-adaptive circular thumbnail markers (fade in smoothly over tightened heatmap)
                    if (canvasSize.width > 0 && canvasSize.height > 0) {
                        val cx = canvasSize.width / 2f
                        val cy = canvasSize.height / 2f
                        val hasFocus = focusedNodeId != null

                        for (node in orderedNodes) {
                            val base = positions[node.id] ?: continue
                            val centerX = (base.x - cx) * scale + cx + panOffset.x
                            val centerY = (base.y - cy) * scale + cy + panOffset.y
                            val alpha = ConstellationHeatmapRenderer.thumbnailRevealAlpha(
                                scale = scale,
                                hasFocus = hasFocus,
                                isInSubBranch = node.id in subBranchNodeIds,
                                searchQueryActive = searchQueryActive,
                                isSearchMatch = node.id in searchMatchIds
                            )
                            if (alpha <= 0.04f) continue

                            val salience = nodeSalience[node.id] ?: 0.5f
                            val isFocused = node.id == focusedNodeId
                            val radiusPx = constellationNodeRadiusPx(
                                salience = salience,
                                scale = scale,
                                isFocused = isFocused,
                                densityPxPerDp = densityPxPerDp
                            )
                            if (centerX < -radiusPx * 2f || centerX > canvasSize.width + radiusPx * 2f ||
                                centerY < -radiusPx * 2f || centerY > canvasSize.height + radiusPx * 2f
                            ) continue

                            val nodeColor = constellationNodeColor(
                                type = node.type,
                                primaryColor = primaryColor,
                                secondaryColor = secondaryColor,
                                tertiaryColor = tertiaryColor
                            )
                            val diameterDp = with(density) { (radiusPx * 2f).toDp() }

                            key("node_${node.id}") {
                                val thumbUri = remember(node.id, nodePreviewUris, mediaByUri) {
                                    val uris = nodePreviewUris[node.id].orEmpty()
                                    uris.firstOrNull {
                                        it.isNotBlank() && (mediaByUri.isEmpty() || mediaByUri.containsKey(it))
                                    } ?: uris.firstOrNull { it.isNotBlank() }
                                }
                                Box(
                                    modifier = Modifier
                                        .offset {
                                            IntOffset(
                                                x = (centerX - radiusPx).roundToInt(),
                                                y = (centerY - radiusPx).roundToInt()
                                            )
                                        }
                                        .size(diameterDp)
                                        .graphicsLayer {
                                            this.alpha = alpha
                                            val pop = 0.78f + 0.22f * alpha
                                            scaleX = pop
                                            scaleY = pop
                                        }
                                ) {
                                    Surface(
                                        shape = CircleShape,
                                        color = if (thumbUri != null) surfaceColor else nodeColor,
                                        border = BorderStroke(
                                            width = if (isFocused) 2.5.dp else 1.5.dp,
                                            color = if (isFocused) nodeColor else surfaceColor
                                        ),
                                        shadowElevation = if (isFocused) 4.dp else 1.5.dp,
                                        modifier = Modifier.fillMaxSize()
                                    ) {
                                        if (thumbUri != null) {
                                            AsyncImage(
                                                model = remember(thumbUri, context) {
                                                    ThumbnailUtils.buildThumbnailRequest(context, thumbUri)
                                                },
                                                contentDescription = null,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize()
                                            )
                                        } else {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(
                                                    imageVector = iconForNodeType(node.type),
                                                    contentDescription = null,
                                                    tint = Color.White,
                                                    modifier = Modifier.size((diameterDp * 0.48f).coerceIn(14.dp, 24.dp))
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Icon-only overlay: the graph container is the sole rounded surface.
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.align(Alignment.TopEnd).padding(top = 4.dp, end = 4.dp)
                ) {
                    IconButton(
                        onClick = onToggleExpanded,
                        modifier = Modifier.size(36.dp).testTag("constellation_graph_expand_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.ChevronRight,
                            contentDescription = if (isExpanded) "Restore graph panel" else "Expand graph panel",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(21.dp).rotate(if (isExpanded) -90f else 90f)
                        )
                    }
                    if (!isCompact) {
                        IconButton(
                            onClick = onZoomIn,
                            modifier = Modifier.size(36.dp).testTag("constellation_zoom_in_button")
                        ) {
                            Icon(Icons.Default.Add, contentDescription = "Zoom in", tint = MaterialTheme.colorScheme.onSurface)
                        }
                        IconButton(
                            onClick = onZoomOut,
                            modifier = Modifier.size(36.dp).testTag("constellation_zoom_out_button")
                        ) {
                            Icon(Icons.Default.Remove, contentDescription = "Zoom out", tint = MaterialTheme.colorScheme.onSurface)
                        }
                    }
                }
            }
        }
    }
}

/**
 * Bottom drawer sheet card matching [PhotoMapDetailsCard].
 * Displays all images contained by the focused node or by the nodes in the visible constellation area.
 */
@Composable
private fun ConstellationDetailsCard(
    totalNodes: Int,
    filteredTotal: Int,
    viewportNodes: List<KnowledgeNode>,
    focusedNode: KnowledgeNode?,
    subBranchNodes: List<KnowledgeNode>,
    searchQuery: String,
    nodeDegrees: Map<String, Int>,
    nodePreviewUris: Map<String, List<String>>,
    mediaByUri: Map<String, MediaItem>,
    isExpanded: Boolean,
    onToggleExpanded: () -> Unit,
    onSelectSubBranchNode: (KnowledgeNode) -> Unit,
    onClearFocus: () -> Unit,
    onNodeTap: (KnowledgeNode) -> Unit,
    onOpenMedia: (MediaItem, List<MediaItem>) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val primaryColor = MaterialTheme.colorScheme.primary
    val secondaryColor = MaterialTheme.colorScheme.secondary
    val tertiaryColor = MaterialTheme.colorScheme.tertiary

    val targetNodes = remember(focusedNode, viewportNodes) {
        if (focusedNode != null) listOf(focusedNode) else viewportNodes
    }
    val drawerSections = remember(targetNodes, nodePreviewUris, mediaByUri) {
        buildConstellationDrawerSections(
            nodes = targetNodes,
            nodeMediaUris = nodePreviewUris,
            mediaByUri = mediaByUri
        )
    }
    val mediaSections = remember(drawerSections) {
        drawerSections.filter { it.entries.isNotEmpty() }
    }
    val emptyMediaNodes = remember(drawerSections) {
        drawerSections.filter { it.entries.isEmpty() }.map { it.node }
    }
    val totalUniqueMediaCount = remember(mediaSections) {
        mediaSections.asSequence()
            .flatMap { it.entries.asSequence() }
            .map { it.uri }
            .distinct()
            .count()
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 12.dp)
            .testTag("constellation_details_card"),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(Modifier.fillMaxSize()) {
            // Header row matching PhotoMapDetailsCard
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (focusedNode != null) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = focusedNode.label,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val itemWord = if (totalUniqueMediaCount == 1) "item" else "items"
                        Text(
                            text = "$totalUniqueMediaCount $itemWord · ${subBranchNodes.size} connected",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Surface(
                        onClick = { onNodeTap(focusedNode) },
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.inverseSurface
                    ) {
                        Text(
                            text = "Open",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.inverseOnSurface,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                    IconButton(
                        onClick = onClearFocus,
                        modifier = Modifier.size(30.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close focus",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                } else {
                    Text(
                        text = when {
                            totalNodes == 0 -> "No knowledge nodes"
                            filteredTotal == 0 -> "No matching nodes"
                            totalUniqueMediaCount > 0 && searchQuery.isNotEmpty() -> "%,d %s found".format(
                                Locale.getDefault(),
                                totalUniqueMediaCount,
                                if (totalUniqueMediaCount == 1) "item" else "items"
                            )
                            totalUniqueMediaCount > 0 -> "%,d %s in this area".format(
                                Locale.getDefault(),
                                totalUniqueMediaCount,
                                if (totalUniqueMediaCount == 1) "item" else "items"
                            )
                            searchQuery.isNotEmpty() -> "%,d %s found".format(
                                Locale.getDefault(),
                                viewportNodes.size,
                                if (viewportNodes.size == 1) "node" else "nodes"
                            )
                            else -> "%,d %s in this area".format(
                                Locale.getDefault(),
                                viewportNodes.size,
                                if (viewportNodes.size == 1) "node" else "nodes"
                            )
                        },
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (filteredTotal > 0 && viewportNodes.isNotEmpty()) {
                        val secondaryText = if (viewportNodes.size != filteredTotal) {
                            "${viewportNodes.size} of $filteredTotal nodes"
                        } else {
                            "${viewportNodes.size} ${if (viewportNodes.size == 1) "node" else "nodes"}"
                        }
                        Text(
                            text = secondaryText,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                IconButton(
                    onClick = onToggleExpanded,
                    modifier = Modifier.size(34.dp).testTag("constellation_drawer_expand_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.ChevronRight,
                        contentDescription = if (isExpanded) "Restore details drawer" else "Expand details drawer",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.rotate(if (isExpanded) -90f else 90f)
                    )
                }
            }

            // Connected sub-branch quick-hop chips when a node is focused
            if (focusedNode != null && subBranchNodes.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(start = 14.dp, end = 14.dp, bottom = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    subBranchNodes.forEach { neighbor ->
                        val chipThumbUri = remember(neighbor.id, nodePreviewUris, mediaByUri) {
                            val uris = nodePreviewUris[neighbor.id].orEmpty()
                            uris.firstOrNull { it.isNotBlank() && (mediaByUri.isEmpty() || mediaByUri.containsKey(it)) }
                                ?: uris.firstOrNull { it.isNotBlank() }
                        }
                        Surface(
                            onClick = { onSelectSubBranchNode(neighbor) },
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(
                                1.dp,
                                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                            )
                        ) {
                            Row(
                                modifier = Modifier.padding(start = 5.dp, end = 10.dp, top = 4.dp, bottom = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                if (chipThumbUri != null) {
                                    AsyncImage(
                                        model = remember(chipThumbUri, context) {
                                            ThumbnailUtils.buildThumbnailRequest(context, chipThumbUri)
                                        },
                                        contentDescription = null,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .size(20.dp)
                                            .clip(CircleShape)
                                    )
                                }
                                Text(
                                    text = neighbor.label,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

            when {
                totalNodes == 0 -> {
                    ConstellationEmptySheetState(
                        icon = Icons.Default.AutoAwesome,
                        title = "No knowledge nodes",
                        subtitle = "Run Knowledge extraction to build your constellation."
                    )
                }

                filteredTotal == 0 -> {
                    ConstellationEmptySheetState(
                        icon = Icons.Default.Explore,
                        title = "No nodes in this category",
                        subtitle = "Switch filters above to explore other nodes."
                    )
                }

                targetNodes.isEmpty() -> {
                    ConstellationEmptySheetState(
                        icon = Icons.Default.Explore,
                        title = if (searchQuery.isNotEmpty()) "No matching nodes" else "No nodes in this area",
                        subtitle = if (searchQuery.isNotEmpty()) "Try a different keyword." else "Pan or zoom out to see nodes."
                    )
                }

                focusedNode != null && mediaSections.isEmpty() -> {
                    ConstellationEmptySheetState(
                        icon = Icons.Default.Explore,
                        title = "No media linked",
                        subtitle = "Tap Open above to inspect this node's details."
                    )
                }

                else -> {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 104.dp),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        mediaSections.forEach { section ->
                            val node = section.node
                            val sectionMediaList = section.entries.mapNotNull { it.mediaItem }

                            if (focusedNode == null) {
                                item(
                                    key = "section_header_${node.id}",
                                    span = { GridItemSpan(maxLineSpan) }
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(10.dp))
                                            .clickable { onSelectSubBranchNode(node) }
                                            .padding(start = 4.dp, end = 2.dp, top = 4.dp, bottom = 2.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = node.label,
                                            modifier = Modifier.weight(1f),
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${section.entries.size}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        IconButton(
                                            onClick = { onNodeTap(node) },
                                            modifier = Modifier.size(28.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.ChevronRight,
                                                contentDescription = "Inspect ${node.label}",
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                }
                            }

                            items(
                                items = section.entries,
                                key = { entry -> "media_${node.id}_${entry.uri}" }
                            ) { entry ->
                                val isVideo = entry.mediaItem?.isVideo == true ||
                                    entry.uri.contains("/video/", ignoreCase = true)
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .aspectRatio(1f)
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable {
                                            val item = entry.mediaItem
                                            if (item != null) {
                                                onOpenMedia(
                                                    item,
                                                    sectionMediaList.ifEmpty { listOf(item) }
                                                )
                                            } else {
                                                onNodeTap(node)
                                            }
                                        }
                                ) {
                                    AsyncImage(
                                        model = remember(entry.uri, context) {
                                            ThumbnailUtils.buildThumbnailRequest(context, entry.uri)
                                        },
                                        contentDescription = entry.mediaItem?.name ?: node.label,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                    if (isVideo) {
                                        Surface(
                                            modifier = Modifier
                                                .align(Alignment.Center)
                                                .size(32.dp),
                                            shape = CircleShape,
                                            color = Color.Black.copy(alpha = 0.58f)
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(
                                                    imageVector = Icons.Default.PlayArrow,
                                                    contentDescription = "Video",
                                                    tint = Color.White,
                                                    modifier = Modifier.size(22.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // Nodes with no linked media (e.g., text-only Notes) remain accessible below the photo grid
                        if (focusedNode == null && emptyMediaNodes.isNotEmpty()) {
                            if (mediaSections.isNotEmpty()) {
                                item(
                                    key = "header_without_media",
                                    span = { GridItemSpan(maxLineSpan) }
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(start = 4.dp, end = 4.dp, top = 8.dp, bottom = 2.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "Other nodes",
                                            modifier = Modifier.weight(1f),
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Medium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Text(
                                            text = "${emptyMediaNodes.size}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                            items(
                                items = emptyMediaNodes,
                                key = { "empty_node_${it.id}" },
                                span = { GridItemSpan(maxLineSpan) }
                            ) { node ->
                                val nodeColor = constellationNodeColor(
                                    type = node.type,
                                    primaryColor = primaryColor,
                                    secondaryColor = secondaryColor,
                                    tertiaryColor = tertiaryColor
                                )
                                val degree = nodeDegrees[node.id] ?: 0
                                val subtitle = buildString {
                                    append(node.type.displayLabel)
                                    if (degree > 0) {
                                        append(" · $degree ${if (degree == 1) "link" else "links"}")
                                    }
                                    if (node.summary.isNotBlank()) {
                                        append(" · ${node.summary}")
                                    }
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(14.dp))
                                        .clickable { onSelectSubBranchNode(node) }
                                        .padding(horizontal = 6.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Surface(
                                        shape = CircleShape,
                                        color = nodeColor.copy(alpha = 0.14f),
                                        modifier = Modifier.size(38.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = iconForNodeType(node.type),
                                                contentDescription = null,
                                                tint = nodeColor,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                    Spacer(Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = node.label,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = subtitle,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    IconButton(
                                        onClick = { onNodeTap(node) },
                                        modifier = Modifier.size(32.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.ChevronRight,
                                            contentDescription = "Inspect ${node.label}",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(18.dp)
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
private fun ConstellationEmptySheetState(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(36.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = subtitle,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall
        )
    }
}

private fun constellationNodeColor(
    type: KnowledgeNodeType,
    primaryColor: Color,
    secondaryColor: Color,
    tertiaryColor: Color
): Color = when (type) {
    KnowledgeNodeType.PERSON -> primaryColor
    KnowledgeNodeType.PLACE -> tertiaryColor
    KnowledgeNodeType.EPISODE -> secondaryColor
    KnowledgeNodeType.NOTE -> Color(0xFFD97706)
    else -> primaryColor.copy(alpha = 0.80f)
}

/**
 * Computes the optimal scale and pan offset to frame [positions] cleanly inside the container.
 */
internal fun computeFitToContainerTransform(
    positions: Map<String, Offset>,
    canvasWidth: Float,
    canvasHeight: Float,
    paddingPx: Float = 56f
): ConstellationFitTransform {
    if (positions.isEmpty() || canvasWidth <= 10f || canvasHeight <= 10f) {
        return ConstellationFitTransform(1f, Offset.Zero)
    }
    val cx = canvasWidth / 2f
    val cy = canvasHeight / 2f
    if (positions.size == 1) {
        val pt = positions.values.first()
        val targetScale = 1.35f
        return ConstellationFitTransform(
            scale = targetScale,
            panOffset = Offset(
                x = (cx - pt.x) * targetScale,
                y = (cy - pt.y) * targetScale
            )
        )
    }
    var minX = Float.POSITIVE_INFINITY
    var maxX = Float.NEGATIVE_INFINITY
    var minY = Float.POSITIVE_INFINITY
    var maxY = Float.NEGATIVE_INFINITY
    for (pt in positions.values) {
        if (pt.x < minX) minX = pt.x
        if (pt.x > maxX) maxX = pt.x
        if (pt.y < minY) minY = pt.y
        if (pt.y > maxY) maxY = pt.y
    }
    val spanX = (maxX - minX).coerceAtLeast(1f)
    val spanY = (maxY - minY).coerceAtLeast(1f)
    val availW = (canvasWidth - paddingPx * 2f).coerceAtLeast(80f)
    val availH = (canvasHeight - paddingPx * 2f).coerceAtLeast(80f)
    val targetScale = minOf(availW / spanX, availH / spanY)
        .coerceIn(CONSTELLATION_MIN_SCALE, 2.2f)
    val midX = (minX + maxX) / 2f
    val midY = (minY + maxY) / 2f
    return ConstellationFitTransform(
        scale = targetScale,
        panOffset = Offset(
            x = (cx - midX) * targetScale,
            y = (cy - midY) * targetScale
        )
    )
}

/**
 * Returns the subset of [nodes] whose transformed screen coordinates fall inside the
 * constellation container viewport (with a small edge margin for node radius).
 * Before the canvas has been measured, all [nodes] are returned so the sheet renders immediately.
 */
internal fun filterConstellationViewportNodes(
    nodes: List<KnowledgeNode>,
    positions: Map<String, Offset>,
    canvasWidth: Float,
    canvasHeight: Float,
    scale: Float,
    panOffset: Offset,
    marginPx: Float = 24f
): List<KnowledgeNode> {
    if (nodes.isEmpty()) return emptyList()
    if (canvasWidth <= 0f || canvasHeight <= 0f || positions.isEmpty()) return nodes
    val cx = canvasWidth / 2f
    val cy = canvasHeight / 2f
    val minX = -marginPx
    val maxX = canvasWidth + marginPx
    val minY = -marginPx
    val maxY = canvasHeight + marginPx
    return nodes.filter { node ->
        val base = positions[node.id] ?: return@filter false
        val sx = (base.x - cx) * scale + cx + panOffset.x
        val sy = (base.y - cy) * scale + cy + panOffset.y
        sx in minX..maxX && sy in minY..maxY
    }
}

private fun computeConstellationPositions(
    nodes: List<KnowledgeNode>,
    edges: List<KnowledgeEdge>,
    width: Float,
    height: Float
): Map<String, Offset> {
    if (nodes.isEmpty() || width <= 10f || height <= 10f) return emptyMap()
    val cx = width / 2f
    val cy = height / 2f
    if (nodes.size == 1) return mapOf(nodes.first().id to Offset(cx, cy))

    val usableW = (width * 0.76f).coerceAtLeast(120f)
    val usableH = (height * 0.76f).coerceAtLeast(120f)
    val initialRadius = minOf(usableW, usableH) * 0.46f
    val n = nodes.size

    // Deterministic radial golden-angle initial placement so the constellation forms an
    // organic cloud rather than snapping to a hard rectangular boundary.
    val xs = FloatArray(n)
    val ys = FloatArray(n)
    val idToIdx = HashMap<String, Int>(n)
    val goldenAngle = 2.399963229728653
    for (i in 0 until n) {
        idToIdx[nodes[i].id] = i
        if (i == 0) {
            xs[i] = cx
            ys[i] = cy
        } else {
            val frac = sqrt(i.toFloat() / n.toFloat())
            val angle = i * goldenAngle
            xs[i] = cx + (cos(angle) * initialRadius * frac).toFloat()
            ys[i] = cy + (sin(angle) * initialRadius * frac).toFloat()
        }
    }

    val edgePairs = edges.mapNotNull { e ->
        val u = idToIdx[e.sourceId] ?: return@mapNotNull null
        val v = idToIdx[e.targetId] ?: return@mapNotNull null
        if (u == v) null else Triple(u, v, (1f + e.weight * 0.25f).coerceAtMost(2.5f))
    }

    // Fruchterman-Reingold force-directed relaxation (65 iterations)
    val area = usableW * usableH
    val k = sqrt(area / n.toFloat()) * 0.85f
    val kSq = k * k
    val dxArr = FloatArray(n)
    val dyArr = FloatArray(n)
    var temp = minOf(usableW, usableH) * 0.16f
    val iterations = 65

    repeat(iterations) {
        dxArr.fill(0f)
        dyArr.fill(0f)

        // Repulsive forces between all node pairs
        for (i in 0 until n) {
            for (j in i + 1 until n) {
                val dx = xs[i] - xs[j]
                val dy = ys[i] - ys[j]
                val dist = hypot(dx, dy).coerceAtLeast(1f)
                val rep = kSq / dist
                val fx = (dx / dist) * rep
                val fy = (dy / dist) * rep
                dxArr[i] += fx
                dyArr[i] += fy
                dxArr[j] -= fx
                dyArr[j] -= fy
            }
        }

        // Attractive forces along graph edges
        for ((u, v, w) in edgePairs) {
            val dx = xs[u] - xs[v]
            val dy = ys[u] - ys[v]
            val dist = hypot(dx, dy).coerceAtLeast(1f)
            val att = ((dist * dist) / k) * (0.45f * w)
            val fx = (dx / dist) * att
            val fy = (dy / dist) * att
            dxArr[u] -= fx
            dyArr[u] -= fy
            dxArr[v] += fx
            dyArr[v] += fy
        }

        // Gentle central gravity keeps disconnected components cohesive without
        // clamping outer nodes into a hard rectangular box.
        for (i in 0 until n) {
            dxArr[i] += (cx - xs[i]) * 0.12f
            dyArr[i] += (cy - ys[i]) * 0.12f
            val disp = hypot(dxArr[i], dyArr[i]).coerceAtLeast(0.001f)
            val step = minOf(disp, temp)
            xs[i] += (dxArr[i] / disp) * step
            ys[i] += (dyArr[i] / disp) * step
        }
        temp *= 0.94f
    }

    val result = LinkedHashMap<String, Offset>(n)
    for (i in 0 until n) {
        result[nodes[i].id] = Offset(xs[i], ys[i])
    }
    return result
}

internal const val PROJECTED_TWO_HOP_MARKER = "__projected_2hop__"

/**
 * Returns direct edges between [visibleNodeIds], and when [includeTwoHopProjection] is true
 * (e.g., when filtering the constellation to a single node type such as Concepts or People),
 * projects 2-hop co-occurrence edges between visible nodes that share intermediate neighbors.
 */
internal fun buildVisibleConstellationEdges(
    allEdges: List<KnowledgeEdge>,
    visibleNodeIds: Set<String>,
    includeTwoHopProjection: Boolean,
    maxProjectedEdges: Int = 60
): List<KnowledgeEdge> {
    if (visibleNodeIds.isEmpty()) return emptyList()
    val directEdges = allEdges.filter { it.sourceId in visibleNodeIds && it.targetId in visibleNodeIds }
    if (!includeTwoHopProjection || visibleNodeIds.size < 2) return directEdges

    val directPairs = HashSet<Pair<String, String>>(directEdges.size * 2)
    for (e in directEdges) {
        val a = if (e.sourceId <= e.targetId) e.sourceId else e.targetId
        val b = if (e.sourceId <= e.targetId) e.targetId else e.sourceId
        directPairs.add(a to b)
    }

    val byBridge = HashMap<String, MutableList<Pair<String, Float>>>()
    for (e in allEdges) {
        val srcVis = e.sourceId in visibleNodeIds
        val dstVis = e.targetId in visibleNodeIds
        if (srcVis && !dstVis) {
            byBridge.getOrPut(e.targetId) { ArrayList() }.add(e.sourceId to e.weight)
        } else if (dstVis && !srcVis) {
            byBridge.getOrPut(e.sourceId) { ArrayList() }.add(e.targetId to e.weight)
        }
    }

    data class Acc(var sharedCount: Int = 0, var weightSum: Float = 0f)
    val pairScores = HashMap<Pair<String, String>, Acc>()
    for ((_, attached) in byBridge) {
        val unique = attached.groupBy({ it.first }, { it.second })
            .map { (id, ws) -> id to (ws.maxOrNull() ?: 1f) }
            .take(18)
        for (i in 0 until unique.size) {
            val (u, wu) = unique[i]
            for (j in i + 1 until unique.size) {
                val (v, wv) = unique[j]
                val pair = if (u <= v) u to v else v to u
                if (pair in directPairs) continue
                val acc = pairScores.getOrPut(pair) { Acc() }
                acc.sharedCount += 1
                acc.weightSum += minOf(wu, wv).coerceIn(0.4f, 4f)
            }
        }
    }

    if (pairScores.isEmpty()) return directEdges

    val projected = pairScores.entries
        .sortedWith(compareByDescending<Map.Entry<Pair<String, String>, Acc>> { it.value.sharedCount }.thenByDescending { it.value.weightSum })
        .take(maxProjectedEdges)
        .map { (pair, acc) ->
            KnowledgeEdge(
                sourceId = pair.first,
                targetId = pair.second,
                relationType = KnowledgeRelationType.CO_OCCURS_WITH,
                weight = (acc.weightSum * 0.65f).coerceIn(0.6f, 6f),
                confidence = 0.72f,
                evidenceCount = acc.sharedCount,
                contextNote = PROJECTED_TWO_HOP_MARKER
            )
        }

    return directEdges + projected
}
