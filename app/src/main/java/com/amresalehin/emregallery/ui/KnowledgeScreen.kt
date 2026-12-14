package com.amresalehin.emregallery.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.style.TextOverflow
import coil.compose.AsyncImage
import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.knowledge.MediaSimilarityGraph
import com.amresalehin.emregallery.knowledge.MediaSimilarityGraphEngine
import com.amresalehin.emregallery.semantic.MediaKnowledgeEvents
import com.amresalehin.emregallery.semantic.MediaKnowledgeStore
import com.amresalehin.emregallery.semantic.SemanticStoreEvents
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.math.roundToInt

private data class KnowledgeClusterPreview(
    val clusterId: Int,
    val centerX: Float,
    val centerY: Float,
    val itemCount: Int,
    val label: String,
    val coverItems: List<MediaItem>
)

private data class PositionedKnowledgeClusterPreview(
    val preview: KnowledgeClusterPreview,
    val topLeft: IntOffset
)

@Composable
fun KnowledgeScreen(
    media: List<MediaItem>,
    onBack: () -> Unit,
    onOpenMedia: (MediaItem, List<MediaItem>) -> Unit
) {
    val context = LocalContext.current
    val mediaByUri = remember(media) { media.associateBy { it.uri } }

    var graph by remember { mutableStateOf<MediaSimilarityGraph?>(null) }
    var isLoading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var refreshKey by remember { mutableIntStateOf(0) }
    var vectorRevision by remember { mutableIntStateOf(0) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var showSearch by rememberSaveable { mutableStateOf(false) }
    var graphExpanded by rememberSaveable { mutableStateOf(false) }
    var drawerExpanded by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        var pendingRefresh: Job? = null
        fun scheduleGraphRefresh() {
            pendingRefresh?.cancel()
            pendingRefresh = launch {
                delay(1_200L)
                vectorRevision++
            }
        }
        launch { SemanticStoreEvents.updates.collect { scheduleGraphRefresh() } }
        launch { MediaKnowledgeEvents.updates.collect { scheduleGraphRefresh() } }
    }

    LaunchedEffect(media, refreshKey, vectorRevision) {
        isLoading = true
        error = null
        try {
            graph = withContext(Dispatchers.IO) {
                MediaSimilarityGraphEngine.buildGraph(
                    context.applicationContext,
                    media,
                    forceRefresh = vectorRevision > 0
                )
            }
        } catch (t: Throwable) {
            error = t.localizedMessage ?: "Unable to build the media similarity map."
        } finally {
            isLoading = false
        }
    }

    BackHandler(enabled = graphExpanded || drawerExpanded) {
        graphExpanded = false
        drawerExpanded = false
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Column(Modifier.fillMaxSize()) {
            KnowledgeTopBar(
                mediaSelected = drawerExpanded,
                searchVisible = showSearch,
                isRefreshing = isLoading,
                onBack = onBack,
                onSelectExplore = {
                    if (graphExpanded) {
                        graphExpanded = false
                    } else {
                        graphExpanded = true
                        drawerExpanded = false
                    }
                },
                onSelectMedia = {
                    if (drawerExpanded) {
                        drawerExpanded = false
                    } else {
                        drawerExpanded = true
                        graphExpanded = false
                    }
                },
                onToggleSearch = {
                    showSearch = !showSearch
                    if (showSearch) {
                        drawerExpanded = true
                        graphExpanded = false
                    }
                },
                onRefresh = { refreshKey++ }
            )

            Box(Modifier.weight(1f).fillMaxWidth()) {
                when {
                    graph != null && graph!!.indexedMediaCount > 0 -> {
                        MediaSimilarityConstellation(
                            modifier = Modifier.fillMaxSize(),
                            graph = graph!!,
                            mediaByUri = mediaByUri,
                            searchQuery = searchQuery,
                            showSearch = showSearch,
                            graphExpanded = graphExpanded,
                            drawerExpanded = drawerExpanded,
                            onSearchQueryChange = { searchQuery = it },
                            onToggleGraphExpanded = {
                                graphExpanded = !graphExpanded
                                if (graphExpanded) drawerExpanded = false
                            },
                            onToggleDrawerExpanded = {
                                drawerExpanded = !drawerExpanded
                                if (drawerExpanded) graphExpanded = false
                            },
                            onOpenMedia = onOpenMedia
                        )
                    }
                    isLoading -> Unit
                    error != null -> EmptyKnowledgeState(
                        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 6.dp),
                        title = "Couldn't build the knowledge map",
                        description = error.orEmpty(),
                        onRetry = { refreshKey++ }
                    )
                    else -> EmptyKnowledgeState(
                        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 6.dp),
                        title = "No embeddings available yet",
                        description = "Run Semantic Search indexing to create visual, caption and text embeddings. Knowledge will be built from those existing indexes.",
                        onRetry = { refreshKey++ }
                    )
                }
            }
        }
    }
}

@Composable
private fun KnowledgeTopBar(
    mediaSelected: Boolean,
    searchVisible: Boolean,
    isRefreshing: Boolean,
    onBack: () -> Unit,
    onSelectExplore: () -> Unit,
    onSelectMedia: () -> Unit,
    onToggleSearch: () -> Unit,
    onRefresh: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Surface(
            onClick = onBack,
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
            modifier = Modifier
                .align(Alignment.CenterStart)
                .size(42.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    tint = MaterialTheme.colorScheme.onSurface
                )
            }
        }

        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(
                1.dp,
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
            ),
            modifier = Modifier
                .align(Alignment.Center)
                .height(40.dp)
        ) {
            Row(
                modifier = Modifier.padding(3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                listOf("Explore" to !mediaSelected, "Media" to mediaSelected).forEach { (label, selected) ->
                    Surface(
                        onClick = if (label == "Explore") onSelectExplore else onSelectMedia,
                        shape = CircleShape,
                        color = if (selected) MaterialTheme.colorScheme.inverseSurface else Color.Transparent,
                        modifier = Modifier.fillMaxHeight()
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.padding(horizontal = 14.dp)
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (selected) MaterialTheme.colorScheme.inverseOnSurface
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }

        Row(
            modifier = Modifier.align(Alignment.CenterEnd),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Surface(
                onClick = onToggleSearch,
                shape = CircleShape,
                color = if (searchVisible) MaterialTheme.colorScheme.secondaryContainer
                else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                modifier = Modifier.size(38.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (searchVisible) Icons.Default.Close else Icons.Default.Search,
                        contentDescription = if (searchVisible) "Close search" else "Search media",
                        modifier = Modifier.size(19.dp),
                        tint = if (searchVisible) MaterialTheme.colorScheme.onSecondaryContainer
                        else MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            Surface(
                onClick = onRefresh,
                enabled = !isRefreshing,
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                modifier = Modifier.size(38.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    if (isRefreshing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(17.dp),
                            strokeWidth = 2.dp
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Rebuild knowledge map",
                            modifier = Modifier.size(19.dp),
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyKnowledgeState(
    modifier: Modifier = Modifier,
    title: String,
    description: String,
    onRetry: () -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = Icons.Default.Search,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(36.dp)
            )
            Spacer(Modifier.height(16.dp))
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(12.dp))
            OutlinedButton(onClick = onRetry) {
                Text("Try again")
            }
        }
    }
}

@Composable
private fun MediaSimilarityConstellation(
    modifier: Modifier = Modifier,
    graph: MediaSimilarityGraph,
    mediaByUri: Map<String, MediaItem>,
    searchQuery: String,
    showSearch: Boolean,
    graphExpanded: Boolean,
    drawerExpanded: Boolean,
    onSearchQueryChange: (String) -> Unit,
    onToggleGraphExpanded: () -> Unit,
    onToggleDrawerExpanded: () -> Unit,
    onOpenMedia: (MediaItem, List<MediaItem>) -> Unit
) {
    val context = LocalContext.current.applicationContext
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val density = LocalDensity.current
    val dragThresholdPx = with(density) { 40.dp.toPx() }

    var selectedClusterId by remember(graph) { mutableIntStateOf(-1) }
    var selectedUri by remember(graph) { mutableStateOf<String?>(null) }
    var scale by remember(graph) { mutableFloatStateOf(0.72f) }
    var pan by remember(graph) { mutableStateOf(Offset.Zero) }
    var canvasSize by remember(graph) { mutableStateOf(IntSize.Zero) }

    // Keep the drawer synchronized with the clusters whose visual bounds intersect
    // the actual graph viewport. Panning and zooming therefore reveal/hide media
    // from every visible cluster instead of forcing a single selected cluster.
    val visibleClusters = remember(graph, canvasSize, scale, pan) {
        if (canvasSize.width <= 0 || canvasSize.height <= 0) {
            graph.clusters
        } else {
            val width = canvasSize.width.toFloat()
            val height = canvasSize.height.toFloat()
            val graphRadius = min(width, height) * 0.43f * scale
            val centerX = width / 2f + pan.x
            val centerY = height / 2f + pan.y

            graph.clusters.filter { cluster ->
                val x = centerX + cluster.centerX * graphRadius
                val y = centerY + cluster.centerY * graphRadius
                val clusterRadius = (17f + sqrt(cluster.size.toFloat()) * 2.2f)
                    .coerceIn(19f, 72f) * scale.coerceAtMost(1.8f)
                x + clusterRadius >= 0f &&
                    x - clusterRadius <= width &&
                    y + clusterRadius >= 0f &&
                    y - clusterRadius <= height
            }
        }
    }
    val visibleClusterIds = remember(visibleClusters) {
        visibleClusters.mapTo(HashSet()) { it.id }
    }
    val visibleNodes = remember(graph.nodes, visibleClusterIds) {
        graph.nodes.filter { it.clusterId in visibleClusterIds }
    }
    val visibleNodeIds = remember(visibleNodes) {
        visibleNodes.mapTo(HashSet()) { it.mediaUri }
    }
    val viewportMedia = remember(visibleClusters, mediaByUri, searchQuery) {
        visibleClusters.asSequence()
            .flatMap { it.mediaUris.asSequence() }
            .distinct()
            .mapNotNull { mediaByUri[it] }
            .filterNot { it.isTrashed }
            .filter {
                searchQuery.isBlank() ||
                    it.name.contains(searchQuery, ignoreCase = true) ||
                    it.relativePath.contains(searchQuery, ignoreCase = true)
            }
            .toList()
    }

    val representativeMediaByCluster = remember(graph, mediaByUri) {
        graph.clusters.associate { cluster ->
            val uris = cluster.mediaUris
            val sampleIndices = if (uris.size <= 3) {
                uris.indices.toList()
            } else {
                listOf(0, uris.size / 2, uris.lastIndex).distinct()
            }
            cluster.id to sampleIndices.mapNotNull { index ->
                mediaByUri[uris[index]]?.takeUnless { it.isTrashed }
            }
        }
    }
    var clusterLabels by remember(graph) { mutableStateOf(emptyMap<Int, String>()) }

    LaunchedEffect(graph, visibleClusters, representativeMediaByCluster) {
        val targets = visibleClusters
            .sortedByDescending { it.size }
            .filter { it.id !in clusterLabels }
            .take(24)
        if (targets.isEmpty()) return@LaunchedEffect

        // Fallback labels are available immediately; document-backed labels replace
        // them after a short idle delay so panning does not cause repeated DB reads.
        val fallbacks = targets.associate { cluster ->
            cluster.id to fallbackKnowledgeClusterLabel(
                representativeMediaByCluster[cluster.id].orEmpty()
            )
        }
        clusterLabels = clusterLabels + fallbacks

        delay(180L)
        val sampleUris = targets.flatMap { cluster ->
            representativeMediaByCluster[cluster.id].orEmpty().map { it.uri }
        }.distinct()
        val documents = withContext(Dispatchers.IO) {
            runCatching {
                MediaKnowledgeStore.getInstance(context).getDocumentTexts(sampleUris)
            }.getOrDefault(emptyMap())
        }
        if (documents.isNotEmpty()) {
            val enriched = targets.associate { cluster ->
                val sampleTexts = representativeMediaByCluster[cluster.id].orEmpty()
                    .mapNotNull { documents[it.uri] }
                cluster.id to (
                    extractKnowledgeClusterLabel(sampleTexts)
                        ?: fallbacks[cluster.id]
                        ?: "Media"
                    )
            }
            clusterLabels = clusterLabels + enriched
        }
    }

    val clusterPreviews = remember(visibleClusters, representativeMediaByCluster, clusterLabels) {
        visibleClusters.map { cluster ->
            KnowledgeClusterPreview(
                clusterId = cluster.id,
                centerX = cluster.centerX,
                centerY = cluster.centerY,
                itemCount = cluster.size,
                label = clusterLabels[cluster.id]
                    ?: fallbackKnowledgeClusterLabel(representativeMediaByCluster[cluster.id].orEmpty()),
                coverItems = representativeMediaByCluster[cluster.id].orEmpty()
            )
        }
    }

    val colors = MaterialTheme.colorScheme
    val clusterColors = remember(colors) {
        listOf(
            colors.primary,
            colors.secondary,
            colors.tertiary,
            colors.primaryContainer,
            colors.secondaryContainer,
            colors.tertiaryContainer
        )
    }
    val nodeOutlineColor = colors.onSurface
    val nodeByUri = remember(graph.nodes) { graph.nodes.associateBy { it.mediaUri } }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val expansionFraction by animateFloatAsState(
            targetValue = if (drawerExpanded) 1f else 0f,
            animationSpec = spring(dampingRatio = 1f, stiffness = 420f),
            label = "knowledge_drawer_expansion"
        )
        val graphCardHeight = if (graphExpanded) maxHeight else maxHeight * 0.53f
        val drawerCardHeight = androidx.compose.ui.unit.lerp(
            maxHeight * 0.46f,
            maxHeight,
            expansionFraction.coerceIn(0f, 1f)
        )
        val graphOuterPadding = if (graphExpanded) 0.dp else 16.dp
        val drawerHorizontalPadding = androidx.compose.ui.unit.lerp(16.dp, 0.dp, expansionFraction)
        val drawerTopPadding = androidx.compose.ui.unit.lerp(6.dp, 0.dp, expansionFraction)
        val drawerBottomPadding = androidx.compose.ui.unit.lerp(12.dp, 0.dp, expansionFraction)
        val drawerCornerRadius = androidx.compose.ui.unit.lerp(20.dp, 0.dp, expansionFraction)
        val positionedClusterPreviews = remember(
            clusterPreviews, canvasSize, scale, pan, density
        ) {
            if (canvasSize.width <= 0 || canvasSize.height <= 0) {
                emptyList()
            } else {
                val markerWidth = with(density) { 92.dp.toPx() }
                val markerHeight = with(density) { 80.dp.toPx() }
                val minimumSpacing = with(density) { 98.dp.toPx() }
                val canvasInset = with(density) { 8.dp.toPx() }
                val controlAvoidance = with(density) { 58.dp.toPx() }
                val graphRadius = min(canvasSize.width.toFloat(), canvasSize.height.toFloat()) * 0.43f * scale
                val centerX = canvasSize.width / 2f + pan.x
                val centerY = canvasSize.height / 2f + pan.y
                val maxMarkers = when {
                    scale < 0.85f -> 8
                    scale < 1.35f -> 11
                    scale < 2.2f -> 13
                    else -> 8
                }
                val placedCenters = ArrayList<Offset>(maxMarkers)
                val markers = ArrayList<PositionedKnowledgeClusterPreview>(maxMarkers)

                clusterPreviews.sortedByDescending { it.itemCount }.forEach { preview ->
                    if (markers.size >= maxMarkers) return@forEach
                    val x = canvasInset + centerX + preview.centerX * graphRadius
                    val y = canvasInset + centerY + preview.centerY * graphRadius
                    val left = x - markerWidth / 2f
                    val top = y - markerHeight / 2f
                    val right = left + markerWidth
                    val bottom = top + markerHeight
                    if (left < canvasInset || top < canvasInset ||
                        right > canvasInset + canvasSize.width ||
                        bottom > canvasInset + canvasSize.height
                    ) return@forEach

                    // Keep the zoom/fullscreen control stack visually clear.
                    if (right > canvasInset + canvasSize.width - controlAvoidance &&
                        top < canvasInset + markerHeight
                    ) return@forEach

                    if (placedCenters.any { hypot(it.x - x, it.y - y) < minimumSpacing }) {
                        return@forEach
                    }
                    placedCenters.add(Offset(x, y))
                    markers.add(
                        PositionedKnowledgeClusterPreview(
                            preview = preview,
                            topLeft = IntOffset(
                                (x - markerWidth / 2f).roundToInt(),
                                (y - markerHeight / 2f).roundToInt()
                            )
                        )
                    )
                }
                markers
            }
        }

        Box(Modifier.fillMaxSize()) {
            Card(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .height(graphCardHeight)
                        .padding(horizontal = graphOuterPadding, vertical = if (graphExpanded) 0.dp else 6.dp),
                    shape = RoundedCornerShape(if (graphExpanded) 0.dp else 20.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    ),
                    border = if (graphExpanded) null else BorderStroke(
                        1.dp,
                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
                    ),
                    elevation = CardDefaults.cardElevation(defaultElevation = if (graphExpanded) 0.dp else 2.dp)
                ) {
                    Box(Modifier.fillMaxSize()) {
                        Canvas(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(8.dp)
                                .onSizeChanged { canvasSize = it }
                                .pointerInput(graph) {
                                    detectTransformGestures { _, panChange, zoomChange, _ ->
                                        scale = (scale * zoomChange).coerceIn(0.35f, 5f)
                                        pan += panChange
                                    }
                                }
                                .pointerInput(graph, scale, pan) {
                                    detectTapGestures { tap ->
                                        val graphRadius = min(size.width.toFloat(), size.height.toFloat()) * 0.43f * scale
                                        val center = Offset(size.width / 2f + pan.x, size.height / 2f + pan.y)
                                        fun point(x: Float, y: Float) =
                                            Offset(center.x + x * graphRadius, center.y + y * graphRadius)

                                        if (scale < 0.95f) {
                                            val nearest = graph.clusters.minByOrNull { cluster ->
                                                val p = point(cluster.centerX, cluster.centerY)
                                                hypot(p.x - tap.x, p.y - tap.y)
                                            }
                                            nearest?.let { cluster ->
                                                val p = point(cluster.centerX, cluster.centerY)
                                                if (hypot(p.x - tap.x, p.y - tap.y) <= min(size.width, size.height) * 0.18f) {
                                                    selectedClusterId = cluster.id
                                                    selectedUri = null
                                                    scale = (scale * 1.35f).coerceAtMost(1.8f)
                                                }
                                            }
                                        } else {
                                            val nearest = graph.nodes.minByOrNull { node ->
                                                val p = point(node.x, node.y)
                                                hypot(p.x - tap.x, p.y - tap.y)
                                            }
                                            nearest?.let { node ->
                                                val p = point(node.x, node.y)
                                                if (hypot(p.x - tap.x, p.y - tap.y) <= 42f) {
                                                    selectedClusterId = node.clusterId
                                                    selectedUri = node.mediaUri
                                                }
                                            }
                                        }
                                    }
                                }
                        ) {
                            val center = Offset(size.width / 2f + pan.x, size.height / 2f + pan.y)
                            val radius = min(size.width.toFloat(), size.height.toFloat()) * 0.43f * scale
                            fun point(x: Float, y: Float) =
                                Offset(center.x + x * radius, center.y + y * radius)

                            visibleClusters.forEach { cluster ->
                                val clusterColor = clusterColors[cluster.id % clusterColors.size]
                                val centerPoint = point(cluster.centerX, cluster.centerY)
                                val selected = cluster.id == selectedClusterId
                                val clusterRadius = (17f + sqrt(cluster.size.toFloat()) * 2.2f)
                                    .coerceIn(19f, 72f) * scale.coerceAtMost(1.8f)

                                drawCircle(
                                    color = clusterColor.copy(alpha = if (selected) 0.16f else 0.075f),
                                    radius = clusterRadius,
                                    center = centerPoint
                                )
                                if (scale < 0.95f) {
                                    drawCircle(
                                        color = clusterColor.copy(alpha = 0.92f),
                                        radius = (5f + sqrt(cluster.size.toFloat()).coerceAtMost(13f)),
                                        center = centerPoint
                                    )
                                }
                                if (selected) {
                                    drawCircle(
                                        color = clusterColor,
                                        radius = clusterRadius + 5f,
                                        center = centerPoint,
                                        style = Stroke(width = 2f)
                                    )
                                }
                            }

                            if (scale >= 0.95f) {
                                graph.edges.forEach { edge ->
                                    if (edge.sourceUri !in visibleNodeIds || edge.targetUri !in visibleNodeIds) return@forEach
                                    val a = nodeByUri[edge.sourceUri] ?: return@forEach
                                    val b = nodeByUri[edge.targetUri] ?: return@forEach
                                    drawLine(
                                        color = clusterColors[a.clusterId % clusterColors.size]
                                            .copy(alpha = (edge.similarity * 0.26f).coerceIn(0.05f, 0.20f)),
                                        start = point(a.x, a.y),
                                        end = point(b.x, b.y),
                                        strokeWidth = (0.7f + edge.similarity * 1.1f).coerceIn(0.7f, 1.8f)
                                    )
                                }
                                visibleNodes.forEach { node ->
                                    val p = point(node.x, node.y)
                                    val selected = node.mediaUri == selectedUri
                                    val nodeRadius = if (scale >= 1.8f) 4.1f else 2.7f
                                    drawCircle(
                                        color = clusterColors[node.clusterId % clusterColors.size]
                                            .copy(alpha = 0.9f),
                                        radius = if (selected) nodeRadius + 2f else nodeRadius,
                                        center = p
                                    )
                                    if (selected) {
                                        drawCircle(
                                            color = nodeOutlineColor,
                                            radius = nodeRadius + 5f,
                                            center = p,
                                            style = Stroke(width = 2f)
                                        )
                                    }
                                }
                            }
                        }

                        positionedClusterPreviews.forEach { positioned ->
                            KnowledgeClusterMarker(
                                preview = positioned.preview,
                                selected = positioned.preview.clusterId == selectedClusterId,
                                modifier = Modifier.offset {
                                    positioned.topLeft
                                },
                                onClick = {
                                    val targetScale = scale.coerceAtLeast(1.2f)
                                    val targetRadius = min(
                                        canvasSize.width.toFloat(),
                                        canvasSize.height.toFloat()
                                    ) * 0.43f * targetScale
                                    selectedClusterId = positioned.preview.clusterId
                                    selectedUri = null
                                    scale = targetScale
                                    pan = Offset(
                                        -positioned.preview.centerX * targetRadius,
                                        -positioned.preview.centerY * targetRadius
                                    )
                                }
                            )
                        }

                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                            border = BorderStroke(
                                1.dp,
                                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
                            ),
                            shadowElevation = 4.dp,
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(top = 12.dp, end = 12.dp)
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.padding(2.dp)
                            ) {
                                IconButton(
                                    onClick = { scale = (scale * 1.25f).coerceAtMost(5f) },
                                    modifier = Modifier.size(38.dp)
                                ) {
                                    Icon(
                                        Icons.Default.Add,
                                        contentDescription = "Zoom in",
                                        modifier = Modifier.size(20.dp),
                                        tint = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                                HorizontalDivider(
                                    modifier = Modifier.width(22.dp),
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                                )
                                IconButton(
                                    onClick = { scale = (scale / 1.25f).coerceAtLeast(0.35f) },
                                    modifier = Modifier.size(38.dp)
                                ) {
                                    Icon(
                                        Icons.Default.Remove,
                                        contentDescription = "Zoom out",
                                        modifier = Modifier.size(20.dp),
                                        tint = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                                HorizontalDivider(
                                    modifier = Modifier.width(22.dp),
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                                )
                                IconButton(
                                    onClick = onToggleGraphExpanded,
                                    modifier = Modifier.size(38.dp)
                                ) {
                                    Icon(
                                        imageVector = if (graphExpanded) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                                        contentDescription = if (graphExpanded) "Restore graph size" else "Expand graph",
                                        modifier = Modifier.size(19.dp),
                                        tint = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                        }

                    }
                }

            if (!graphExpanded) {
                Card(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(drawerCardHeight)
                        .padding(
                            start = drawerHorizontalPadding,
                            end = drawerHorizontalPadding,
                            top = drawerTopPadding,
                            bottom = drawerBottomPadding
                        ),
                    shape = RoundedCornerShape(drawerCornerRadius),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    ),
                    border = if (drawerExpanded) null else BorderStroke(
                        1.dp,
                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                    ),
                    elevation = CardDefaults.cardElevation(
                        defaultElevation = if (drawerExpanded) 0.dp else 2.dp
                    )
                ) {
                    Column(Modifier.fillMaxSize()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(38.dp)
                                .pointerInput(drawerExpanded) {
                                    var cumulativeDrag = 0f
                                    detectVerticalDragGestures(
                                        onDragStart = { cumulativeDrag = 0f },
                                        onDragEnd = {
                                            if (!drawerExpanded && cumulativeDrag < -dragThresholdPx) {
                                                onToggleDrawerExpanded()
                                            } else if (drawerExpanded && cumulativeDrag > dragThresholdPx) {
                                                onToggleDrawerExpanded()
                                            }
                                            cumulativeDrag = 0f
                                        },
                                        onDragCancel = { cumulativeDrag = 0f },
                                        onVerticalDrag = { _, dragAmount ->
                                            cumulativeDrag += dragAmount
                                        }
                                    )
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(36.dp)
                                    .height(4.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.32f))
                            )
                            IconButton(
                                onClick = onToggleDrawerExpanded,
                                modifier = Modifier
                                    .align(Alignment.CenterEnd)
                                    .padding(end = 8.dp)
                                    .size(36.dp)
                            ) {
                                Icon(
                                    imageVector = if (drawerExpanded) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                                    contentDescription = if (drawerExpanded) "Collapse media" else "Expand media",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }

                        if (showSearch) {
                            OutlinedTextField(
                                value = searchQuery,
                                onValueChange = onSearchQueryChange,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp)
                                    .padding(bottom = 8.dp),
                                singleLine = true,
                                shape = CircleShape,
                                placeholder = {
                                    Text(
                                        "Search visible media",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        Icons.Default.Search,
                                        contentDescription = null,
                                        modifier = Modifier.size(19.dp)
                                    )
                                },
                                trailingIcon = {
                                    if (searchQuery.isNotEmpty()) {
                                        IconButton(onClick = { onSearchQueryChange("") }) {
                                            Icon(
                                                Icons.Default.Close,
                                                contentDescription = "Clear search",
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                },
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                keyboardActions = KeyboardActions(
                                    onSearch = {
                                        keyboardController?.hide()
                                        focusManager.clearFocus()
                                    }
                                )
                            )
                        }

                        LazyVerticalGrid(
                            columns = GridCells.Adaptive(104.dp),
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            contentPadding = PaddingValues(
                                start = 12.dp,
                                end = 12.dp,
                                top = 10.dp,
                                bottom = 4.dp
                            ),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(viewportMedia, key = { it.uri }) { item ->
                                MediaDrawerTile(
                                    item = item,
                                    onClick = { onOpenMedia(item, viewportMedia) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun fallbackKnowledgeClusterLabel(items: List<MediaItem>): String {
    if (items.isEmpty()) return "Media"

    val screenshotCount = items.count {
        it.name.contains("screenshot", ignoreCase = true) ||
            it.relativePath.contains("screenshot", ignoreCase = true)
    }
    if (screenshotCount >= maxOf(1, (items.size + 1) / 2)) return "Screenshots"

    val genericFolders = setOf(
        "dcim", "camera", "pictures", "picture", "photos", "photo", "images", "image",
        "videos", "video", "movies", "media", "download", "downloads", "screenshots",
        "whatsapp", "whatsapp images", "whatsapp video", "telegram", "instagram"
    )
    val folderLabels = items.mapNotNull { item ->
        item.relativePath.trim().trim('/')
            .split('/')
            .asReversed()
            .firstOrNull { segment ->
                segment.isNotBlank() && segment.lowercase() !in genericFolders
            }
            ?.replace('_', ' ')
            ?.replace('-', ' ')
            ?.trim()
            ?.takeIf { it.length >= 3 }
    }
    val commonFolder = folderLabels.groupingBy { it.lowercase() }
        .eachCount()
        .maxByOrNull { it.value }
    if (commonFolder != null && commonFolder.value >= maxOf(2, (items.size * 0.34f).toInt())) {
        return folderLabels.first { it.equals(commonFolder.key, ignoreCase = true) }
            .split(' ')
            .joinToString(" ") { it.replaceFirstChar { char -> char.uppercase() } }
            .take(28)
    }

    val videoCount = items.count { it.isVideo }
    return when {
        videoCount == items.size -> "Videos"
        videoCount > 0 -> "Photos + videos"
        else -> "Photos"
    }
}

private fun extractKnowledgeClusterLabel(documents: List<String>): String? {
    val fieldPriority = listOf("Title", "Collections", "Location", "People", "Tags", "Description")
    val extracted = documents.mapNotNull { document ->
        fieldPriority.firstNotNullOfOrNull { field ->
            val match = Regex(
                "(?i)\\b$field:\\s*([^\\n]{3,120})"
            ).find(document) ?: return@firstNotNullOfOrNull null
            val value = match.groupValues[1]
                .substringBefore(". ")
                .substringBefore("\\n")
                .trim()
                .trim(',', '.', ';', ':')
            value.takeIf {
                it.length >= 3 &&
                    !it.startsWith("IMG_", ignoreCase = true) &&
                    !it.startsWith("VID_", ignoreCase = true) &&
                    !it.startsWith("DSC", ignoreCase = true)
            }?.take(32)
        }
    }
    if (extracted.isEmpty()) return null
    val counts = extracted.groupingBy { it.lowercase() }.eachCount()
    val mostCommon = counts.maxByOrNull { it.value } ?: return extracted.first()
    return extracted.first { it.equals(mostCommon.key, ignoreCase = true) }
}

@Composable
private fun KnowledgeClusterMarker(
    preview: KnowledgeClusterPreview,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(14.dp)
    Surface(
        onClick = onClick,
        shape = shape,
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
        border = BorderStroke(
            if (selected) 1.75.dp else 1.dp,
            if (selected) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.72f)
        ),
        shadowElevation = if (selected) 7.dp else 4.dp,
        modifier = modifier.size(width = 92.dp, height = 80.dp)
    ) {
        Column(
            modifier = Modifier.padding(4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                horizontalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                if (preview.coverItems.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(8.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Default.Photo,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    preview.coverItems.take(3).forEach { item ->
                        AsyncImage(
                            model = item.uri,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(7.dp))
                        )
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = preview.label,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = compactKnowledgeCount(preview.itemCount),
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
        }
    }
}

private fun compactKnowledgeCount(count: Int): String = when {
    count >= 10_000 -> "${count / 1_000}k"
    count >= 1_000 -> "${count / 1_000}.${(count % 1_000) / 100}k"
    else -> count.toString()
}

@Composable
private fun MediaDrawerTile(
    item: MediaItem,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(12.dp)
    Surface(
        onClick = onClick,
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
        ),
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
    ) {
        Box(Modifier.fillMaxSize()) {
            AsyncImage(
                model = item.uri,
                contentDescription = item.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .clip(shape)
            )

            if (item.isVideo) {
                Surface(
                    shape = CircleShape,
                    color = Color.Black.copy(alpha = 0.62f),
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(34.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = "Video",
                            tint = Color.White,
                            modifier = Modifier.size(23.dp)
                        )
                    }
                }
            }

        }
    }
}
