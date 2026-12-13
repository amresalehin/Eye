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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.graphics.drawscope.Stroke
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
import java.util.Locale
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

private const val CONSTELLATION_MIN_SCALE = 0.45f
private const val CONSTELLATION_MAX_SCALE = 4.0f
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
    mediaByUri: Map<String, MediaItem> = emptyMap()
) {
    val focusManager = LocalFocusManager.current
    val density = LocalDensity.current
    val clusterCellSizePx = with(density) { 72.dp.toPx() }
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

    // Presentation-only semantic zoom. These aggregates never enter the persisted graph.
    val renderItems = remember(
        visibleNodes, positions, scale, panOffset, canvasSize, clusterCellSizePx, nodeSalience
    ) {
        buildConstellationRenderItems(
            nodes = visibleNodes,
            positions = positions,
            canvasWidth = canvasSize.width.toFloat(),
            canvasHeight = canvasSize.height.toFloat(),
            scale = scale,
            panOffset = panOffset,
            cellSizePx = clusterCellSizePx
        ).sortedByDescending { item ->
            item.members.maxOfOrNull { nodeSalience[it.id] ?: 0f } ?: 0f
        }
    }

    fun fitToContainer(targetIds: Set<String>? = null) {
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
        scale = fit.scale
        panOffset = fit.panOffset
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

            // Rounded Constellation Container matching PhotoMapViewContainer
            ConstellationGraphContainer(
                visibleNodes = visibleNodes,
                visibleEdges = visibleEdges,
                positions = positions,
                nodeSalience = nodeSalience,
                renderItems = renderItems,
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
                    // Obsidian-style zoom around gesture centroid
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
                        fitToContainer(branchIds)
                    }
                },
                onTapCluster = { members ->
                    focusedNodeId = null
                    fitToContainer(members.mapTo(LinkedHashSet()) { it.id })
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
                visibleEdgeCount = visibleEdges.size,
                selectedTypeFilter = selectedTypeFilter,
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
                    fitToContainer(branchIds)
                },
                onClearFocus = {
                    focusedNodeId = null
                    fitToContainer()
                },
                onNodeTap = onNodeTap,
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

@Composable
private fun ConstellationGraphContainer(
    visibleNodes: List<KnowledgeNode>,
    visibleEdges: List<KnowledgeEdge>,
    positions: Map<String, Offset>,
    nodeSalience: Map<String, Float>,
    renderItems: List<ConstellationRenderItem>,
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
    onTapCluster: (List<KnowledgeNode>) -> Unit,
    onTapEmpty: () -> Unit,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val tapRadiusPx = with(density) { 32.dp.toPx() }
    val labelTextSizePx = with(density) { 11.sp.toPx() }
    val initialTextSizePx = with(density) { 12.sp.toPx() }
    val primaryColor = MaterialTheme.colorScheme.primary
    val secondaryColor = MaterialTheme.colorScheme.secondary
    val tertiaryColor = MaterialTheme.colorScheme.tertiary
    val outlineColor = MaterialTheme.colorScheme.outlineVariant
    val surfaceColor = MaterialTheme.colorScheme.surface
    val labelColorArgb = MaterialTheme.colorScheme.onSurface.toArgb()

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
    val initialPaint = remember(initialTextSizePx) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            textSize = initialTextSizePx
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
    }
    Card(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .testTag("constellation_graph_card"),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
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
                        .pointerInput(visibleNodes, positions, renderItems, scale, panOffset, canvasSize, focusedNodeId) {
                            detectTapGestures { tap ->
                                val cx = canvasSize.width / 2f
                                val cy = canvasSize.height / 2f
                                val graphX = (tap.x - cx - panOffset.x) / scale + cx
                                val graphY = (tap.y - cy - panOffset.y) / scale + cy
                                val hit = renderItems.minByOrNull { item ->
                                    hypot(item.center.x - graphX, item.center.y - graphY)
                                }
                                if (hit != null) {
                                    val threshold = (tapRadiusPx + if (hit.isCluster) 8f else 0f) /
                                        scale.coerceAtLeast(0.75f)
                                    if (hypot(hit.center.x - graphX, hit.center.y - graphY) <= threshold) {
                                        if (hit.isCluster) onTapCluster(hit.members)
                                        else onTapNode(hit.representative)
                                        return@detectTapGestures
                                    }
                                }
                                onTapEmpty()
                            }
                        }
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val cx = size.width / 2f
                        val cy = size.height / 2f
                        val hasFocus = focusedNodeId != null
                        fun toScreen(pt: Offset): Offset = Offset(
                            x = (pt.x - cx) * scale + cx + panOffset.x,
                            y = (pt.y - cy) * scale + cy + panOffset.y
                        )

                        fun nodeAlpha(id: String): Float = when {
                            hasFocus -> if (id in subBranchNodeIds) 1f else 0.16f
                            searchQueryActive -> if (id in searchMatchIds) 1f else 0.16f
                            else -> 1f
                        }

                        // Edges are rendered only when the current semantic zoom level can display them.

                        // Render semantic nodes or temporary clusters at the current zoom level.
                        val occupiedLabelRects = ArrayList<RectF>()
                        val screenCenters = renderItems.associate { item -> item to toScreen(item.center) }
                        val showEdges = scale >= 0.82f && renderItems.none { it.isCluster }

                        if (showEdges) {
                            for (edge in visibleEdges) {
                                val p1 = positions[edge.sourceId] ?: continue
                                val p2 = positions[edge.targetId] ?: continue
                                val start = toScreen(p1)
                                val end = toScreen(p2)
                                val projected = edge.contextNote == PROJECTED_TWO_HOP_MARKER
                                val focusedEdge = focusedNodeId != null &&
                                    (edge.sourceId == focusedNodeId || edge.targetId == focusedNodeId)
                                val edgeAlpha = when {
                                    focusedEdge -> 0.78f
                                    focusedNodeId != null -> 0.06f
                                    searchQueryActive &&
                                        edge.sourceId in searchMatchIds && edge.targetId in searchMatchIds -> 0.68f
                                    searchQueryActive -> 0.07f
                                    projected -> 0.16f
                                    else -> 0.27f
                                }
                                drawLine(
                                    color = (if (focusedEdge || projected) primaryColor else outlineColor)
                                        .copy(alpha = edgeAlpha),
                                    start = start,
                                    end = end,
                                    strokeWidth = if (focusedEdge) 2.6f else 1.25f
                                )
                            }
                        }

                        for (item in renderItems) {
                            val node = item.representative
                            val center = screenCenters[item] ?: continue
                            if (center.x < -80f || center.x > size.width + 80f ||
                                center.y < -80f || center.y > size.height + 80f
                            ) continue
                            val alpha = if (item.isCluster && searchQueryActive &&
                                item.members.any { it.id in searchMatchIds }) 1f else nodeAlpha(node.id)
                            val isFocused = !item.isCluster && node.id == focusedNodeId
                            val salience = item.members.maxOfOrNull { nodeSalience[it.id] ?: 0.5f } ?: 0.5f
                            val nodeColor = constellationNodeColor(
                                type = node.type,
                                primaryColor = primaryColor,
                                secondaryColor = secondaryColor,
                                tertiaryColor = tertiaryColor
                            )

                            if (item.isCluster) {
                                val radius = (17f + kotlin.math.min(item.members.size, 16) * 1.05f)
                                    .coerceIn(20f, 31f)
                                drawCircle(nodeColor.copy(alpha = 0.16f * alpha), radius + 5f, center)
                                drawCircle(nodeColor.copy(alpha = alpha), radius, center)
                                drawCircle(
                                    surfaceColor.copy(alpha = 0.92f),
                                    radius,
                                    center,
                                    style = Stroke(width = 1.5f)
                                )
                                initialPaint.textSize = initialTextSizePx * 0.95f
                                initialPaint.alpha = (alpha * 255f).toInt().coerceIn(0, 255)
                                val yOffset = (initialPaint.descent() + initialPaint.ascent()) / 2f
                                drawContext.canvas.nativeCanvas.drawText(
                                    item.members.size.toString(),
                                    center.x,
                                    center.y - yOffset,
                                    initialPaint
                                )
                                continue
                            }

                            val radius = (14f + salience * 12f) * scale.coerceIn(0.70f, 1.75f) *
                                (if (isFocused) 1.18f else 1f)
                            if (isFocused || alpha > 0.5f) {
                                drawCircle(
                                    nodeColor.copy(alpha = if (isFocused) 0.30f else 0.12f * alpha),
                                    radius + (if (isFocused) 8f else 4f),
                                    center
                                )
                            }
                            drawCircle(nodeColor.copy(alpha = alpha), radius, center)
                            drawCircle(
                                surfaceColor.copy(alpha = alpha),
                                radius,
                                center,
                                style = Stroke(width = if (isFocused) 3f else 1.5f)
                            )

                            val initial = node.label.firstOrNull()?.uppercaseChar()?.toString().orEmpty()
                            if (initial.isNotEmpty() && radius >= 12f) {
                                initialPaint.textSize = initialTextSizePx
                                initialPaint.alpha = (alpha * 255f).toInt().coerceIn(0, 255)
                                val yOffset = (initialPaint.descent() + initialPaint.ascent()) / 2f
                                drawContext.canvas.nativeCanvas.drawText(
                                    initial,
                                    center.x,
                                    center.y - yOffset,
                                    initialPaint
                                )
                            }

                            val labelAlpha = when {
                                isFocused || (focusedNodeId != null && node.id in subBranchNodeIds) -> 1f
                                searchQueryActive && node.id in searchMatchIds -> 1f
                                focusedNodeId != null || searchQueryActive -> 0.14f
                                scale < 0.88f && salience < 0.72f -> 0f
                                scale < 0.88f -> 0.55f
                                else -> ((scale - 0.72f) / 0.48f).coerceIn(0.30f, 1f)
                            }
                            if (labelAlpha > 0.05f) {
                                val paint = if (isFocused) focusedLabelPaint else labelPaint
                                val label = if (node.label.length > 18) node.label.take(17) + "…" else node.label
                                val textWidth = paint.measureText(label)
                                val baseline = center.y + radius + labelTextSizePx + 5f
                                val labelRect = RectF(
                                    center.x - textWidth / 2f - 4f,
                                    baseline - paint.textSize - 2f,
                                    center.x + textWidth / 2f + 4f,
                                    baseline + 4f
                                )
                                val overlapsLabel = occupiedLabelRects.any { RectF.intersects(it, labelRect) }
                                val overlapsAnotherNode = renderItems.any { other ->
                                    if (other === item || other.isCluster) return@any false
                                    val otherCenter = screenCenters[other] ?: return@any false
                                    val closestX = labelRect.left.coerceIn(otherCenter.x - 25f, otherCenter.x + 25f)
                                    val closestY = labelRect.top.coerceIn(otherCenter.y - 25f, otherCenter.y + 25f)
                                    hypot(closestX - otherCenter.x, closestY - otherCenter.y) < 25f
                                }
                                if (!overlapsLabel && !overlapsAnotherNode &&
                                    labelRect.left >= 2f && labelRect.right <= size.width - 2f
                                ) {
                                    paint.alpha = (labelAlpha * 255f).toInt().coerceIn(0, 255)
                                    drawContext.canvas.nativeCanvas.drawText(label, center.x, baseline, paint)
                                    occupiedLabelRects.add(labelRect)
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
                            imageVector = if (isExpanded) Icons.Default.ChevronRight else Icons.Default.ChevronRight,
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
 * Shows either the tapped node's sub-branch (with Open & Clear controls) or all nodes in the visible viewport.
 */
@Composable
private fun ConstellationDetailsCard(
    totalNodes: Int,
    filteredTotal: Int,
    viewportNodes: List<KnowledgeNode>,
    visibleEdgeCount: Int,
    selectedTypeFilter: KnowledgeNodeType?,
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
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val primaryColor = MaterialTheme.colorScheme.primary
    val secondaryColor = MaterialTheme.colorScheme.secondary
    val tertiaryColor = MaterialTheme.colorScheme.tertiary

    val displayNodes = if (focusedNode != null) subBranchNodes else viewportNodes
    val groupedNodes = remember(displayNodes, selectedTypeFilter, focusedNode) {
        if (selectedTypeFilter != null || focusedNode != null) {
            listOf(null to displayNodes)
        } else {
            val typeOrder = listOf(
                KnowledgeNodeType.PERSON,
                KnowledgeNodeType.PLACE,
                KnowledgeNodeType.CONCEPT,
                KnowledgeNodeType.EPISODE,
                KnowledgeNodeType.NOTE,
                KnowledgeNodeType.ALBUM
            )
            val byType = displayNodes.groupBy { it.type }
            typeOrder.mapNotNull { type ->
                val list = byType[type]
                if (list.isNullOrEmpty()) null else (type to list)
            }
        }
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
                        Text(
                            text = "${subBranchNodes.size} connected · ${focusedNode.evidenceCount} ${if (focusedNode.evidenceCount == 1) "memory" else "memories"}",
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
                            contentDescription = "Close sub-branch",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                } else {
                    Text(
                        text = when {
                            totalNodes == 0 -> "No knowledge nodes"
                            filteredTotal == 0 -> "No matching nodes"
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
                    if (filteredTotal > 0) {
                        val secondaryText = when {
                            viewportNodes.size != filteredTotal -> "of $filteredTotal shown"
                            visibleEdgeCount > 0 -> "$visibleEdgeCount ${if (visibleEdgeCount == 1) "link" else "links"}"
                            else -> null
                        }
                        if (secondaryText != null) {
                            Text(
                                text = secondaryText,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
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

                focusedNode != null && subBranchNodes.isEmpty() -> {
                    ConstellationEmptySheetState(
                        icon = Icons.Default.Explore,
                        title = "No direct connections",
                        subtitle = "Tap Open above to inspect this node's memories."
                    )
                }

                displayNodes.isEmpty() -> {
                    ConstellationEmptySheetState(
                        icon = Icons.Default.Explore,
                        title = if (searchQuery.isNotEmpty()) "No matching nodes" else "No nodes in this area",
                        subtitle = if (searchQuery.isNotEmpty()) "Try a different keyword." else "Pan or zoom out to see nodes."
                    )
                }

                else -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        groupedNodes.forEach { (groupType, entries) ->
                            if (groupType != null) {
                                item(key = "group_${groupType.id}") {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 4.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = groupLabelForNodeType(groupType),
                                            modifier = Modifier.weight(1f),
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Medium
                                        )
                                        Text(
                                            text = "${entries.size}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                            items(entries, key = { it.id }) { node ->
                                val previewUri = nodePreviewUris[node.id]?.firstOrNull { it.isNotBlank() }
                                val previewItem = previewUri?.let { mediaByUri[it] }
                                val isVideo = previewItem?.isVideo == true ||
                                    (previewUri?.contains("/video/", ignoreCase = true) == true)
                                val nodeColor = constellationNodeColor(
                                    type = node.type,
                                    primaryColor = primaryColor,
                                    secondaryColor = secondaryColor,
                                    tertiaryColor = tertiaryColor
                                )
                                val degree = nodeDegrees[node.id] ?: 0
                                val subtitle = buildString {
                                    append("${node.evidenceCount} ${if (node.evidenceCount == 1) "memory" else "memories"}")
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
                                        .clickable {
                                            if (focusedNode != null) {
                                                onSelectSubBranchNode(node)
                                            } else {
                                                onSelectSubBranchNode(node)
                                            }
                                        }
                                        .padding(horizontal = 6.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    if (previewUri != null) {
                                        Box(
                                            modifier = Modifier
                                                .size(42.dp)
                                                .clip(CircleShape)
                                        ) {
                                            AsyncImage(
                                                model = remember(previewUri, context) {
                                                    ThumbnailUtils.buildThumbnailRequest(context, previewUri)
                                                },
                                                contentDescription = node.label,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize()
                                            )
                                            if (isVideo) {
                                                Surface(
                                                    modifier = Modifier
                                                        .align(Alignment.Center)
                                                        .size(20.dp),
                                                    shape = CircleShape,
                                                    color = Color.Black.copy(alpha = 0.58f)
                                                ) {
                                                    Box(contentAlignment = Alignment.Center) {
                                                        Icon(
                                                            imageVector = Icons.Default.PlayArrow,
                                                            contentDescription = "Video",
                                                            tint = Color.White,
                                                            modifier = Modifier.size(14.dp)
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    } else {
                                        Surface(
                                            shape = CircleShape,
                                            color = nodeColor.copy(alpha = 0.14f),
                                            modifier = Modifier.size(42.dp)
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(
                                                    imageVector = iconForNodeType(node.type),
                                                    contentDescription = null,
                                                    tint = nodeColor,
                                                    modifier = Modifier.size(20.dp)
                                                )
                                            }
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

private fun groupLabelForNodeType(type: KnowledgeNodeType): String = when (type) {
    KnowledgeNodeType.EPISODE -> "Chapters"
    else -> type.displayLabel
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
