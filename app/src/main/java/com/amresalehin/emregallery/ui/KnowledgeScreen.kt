package com.amresalehin.emregallery.ui

import android.graphics.Paint
import android.graphics.RectF
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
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
import androidx.compose.material.icons.filled.FilterCenterFocus
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.semantic.EmbeddingCluster
import com.amresalehin.emregallery.semantic.EmbeddingGraphEdge
import com.amresalehin.emregallery.semantic.EmbeddingGraphEngine
import com.amresalehin.emregallery.semantic.EmbeddingGraphNode
import com.amresalehin.emregallery.semantic.ProjectedPoint3D
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

private const val EMBEDDING_MIN_SCALE = ConstellationHeatmapRenderer.MIN_SCALE
private const val EMBEDDING_MAX_SCALE = 5.5f
private const val EMBEDDING_ZOOM_STEP = 1.32f
private const val MAX_RENDERED_THUMBNAIL_NODES = 110
private const val MAX_RENDERED_CLUSTER_BUBBLES = 36

private val CLUSTER_ACCENT_PALETTE = listOf(
    Color(0xFF7C6CF0),
    Color(0xFFE06CA8),
    Color(0xFF4CA7E8),
    Color(0xFF3FB98F),
    Color(0xFFF2A45E),
    Color(0xFFBA73E8),
    Color(0xFF56B7C6),
    Color(0xFFE87872),
    Color(0xFF8AB85C),
    Color(0xFFD88DC8)
)

private fun clusterAccentColor(clusterId: Int): Color =
    CLUSTER_ACCENT_PALETTE[(clusterId.coerceAtLeast(0)) % CLUSTER_ACCENT_PALETTE.size]

/**
 * Multi-dimensional Visual Embedding Space screen.
 *
 * Projects CLIP / SigLIP 2 image embeddings directly into an interactive 2D zoomable map
 * (with Gaussian density heatmap + cluster covers -> individual photo thumbnails) and an
 * optional 3D orbital cloud, backed by an expandable visual photo drawer.
 */
@Composable
fun KnowledgeScreen(
    media: List<MediaItem>,
    onBack: () -> Unit,
    onOpenMedia: (MediaItem, List<MediaItem>) -> Unit,
    viewModel: KnowledgeViewModel = viewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val mediaByUri = remember(media) { media.associateBy { it.uri } }
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    LaunchedEffect(media) {
        viewModel.syncVisibleMedia(media)
    }

    var is3DMode by remember { mutableStateOf(false) }
    var selectedClusterId by remember { mutableStateOf<Int?>(null) }
    var focusedUri by remember { mutableStateOf<String?>(null) }
    var scale by remember { mutableFloatStateOf(1f) }
    var panOffset by remember { mutableStateOf(Offset.Zero) }
    var yawRad by remember { mutableFloatStateOf(0.42f) }
    var pitchRad by remember { mutableFloatStateOf(-0.28f) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    var graphExpanded by remember { mutableStateOf(false) }
    var drawerExpanded by remember { mutableStateOf(false) }

    LaunchedEffect(focusedUri) {
        viewModel.loadSimilarNeighbors(focusedUri)
    }

    BackHandler(enabled = focusedUri != null || selectedClusterId != null || uiState.searchQuery.isNotEmpty()) {
        when {
            focusedUri != null -> focusedUri = null
            selectedClusterId != null -> {
                selectedClusterId = null
                scale = 1f
                panOffset = Offset.Zero
            }
            uiState.searchQuery.isNotEmpty() -> {
                viewModel.updateSearchQuery("", mediaByUri)
                scale = 1f
                panOffset = Offset.Zero
            }
        }
    }

    val graphPanelWeight by animateFloatAsState(
        targetValue = when {
            graphExpanded -> 4.2f
            drawerExpanded -> 0.8f
            else -> 1.35f
        },
        animationSpec = tween(durationMillis = 280),
        label = "embeddingGraphWeight"
    )
    val drawerPanelWeight by animateFloatAsState(
        targetValue = when {
            drawerExpanded -> 4.2f
            graphExpanded -> 0.8f
            else -> 1.0f
        },
        animationSpec = tween(durationMillis = 280),
        label = "embeddingDrawerWeight"
    )

    val trimmedQuery = uiState.searchQuery.trim()
    val searchActive = trimmedQuery.isNotEmpty()
    val searchMatchUris = uiState.searchMatchScores.keys

    // Filter nodes by active cluster selection
    val visibleNodes = remember(uiState.nodes, selectedClusterId) {
        val cid = selectedClusterId
        if (cid == null) uiState.nodes else uiState.nodes.filter { it.clusterId == cid }
    }
    val visibleUriSet = remember(visibleNodes) {
        visibleNodes.mapTo(HashSet(visibleNodes.size)) { it.uri }
    }
    val visibleEdges = remember(uiState.edges, visibleUriSet) {
        uiState.edges.filter { it.sourceUri in visibleUriSet && it.targetUri in visibleUriSet }
    }
    val focusedNeighborUriSet = remember(focusedUri, uiState.focusedNeighbors, visibleEdges) {
        val f = focusedUri ?: return@remember emptySet<String>()
        val set = LinkedHashSet<String>()
        set.add(f)
        for (nbr in uiState.focusedNeighbors) set.add(nbr.uri)
        for (edge in visibleEdges) {
            if (edge.sourceUri == f) set.add(edge.targetUri)
            else if (edge.targetUri == f) set.add(edge.sourceUri)
        }
        set
    }

    // Clear focus if filtered out
    LaunchedEffect(visibleUriSet) {
        if (focusedUri != null && focusedUri !in visibleUriSet) {
            focusedUri = null
        }
    }

    // Map normalized [-1, 1] 2D coordinates to canvas pixels
    val basePositions2D = remember(visibleNodes, canvasSize) {
        if (canvasSize.width <= 0 || canvasSize.height <= 0 || visibleNodes.isEmpty()) {
            emptyMap()
        } else {
            val w = canvasSize.width.toFloat()
            val h = canvasSize.height.toFloat()
            val cx = w * 0.5f
            val cy = h * 0.5f
            val span = min(w, h) * 0.41f
            val map = HashMap<String, Offset>(visibleNodes.size)
            for (node in visibleNodes) {
                map[node.uri] = Offset(cx + node.x * span, cy + node.y * span)
            }
            map
        }
    }

    fun fitToUris(targetUris: Set<String>?, minScale: Float = 1.0f) {
        if (is3DMode) {
            scale = 1.05f
            panOffset = Offset.Zero
            yawRad = 0.42f
            pitchRad = -0.28f
            return
        }
        val w = canvasSize.width.toFloat()
        val h = canvasSize.height.toFloat()
        if (w <= 0f || h <= 0f || basePositions2D.isEmpty()) {
            scale = 1f
            panOffset = Offset.Zero
            return
        }
        val pts = if (targetUris.isNullOrEmpty()) {
            basePositions2D.values
        } else {
            basePositions2D.filterKeys { it in targetUris }.values
        }
        if (pts.isEmpty()) {
            scale = 1f
            panOffset = Offset.Zero
            return
        }
        var minX = Float.POSITIVE_INFINITY; var maxX = Float.NEGATIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY; var maxY = Float.NEGATIVE_INFINITY
        for (p in pts) {
            if (p.x < minX) minX = p.x; if (p.x > maxX) maxX = p.x
            if (p.y < minY) minY = p.y; if (p.y > maxY) maxY = p.y
        }
        val boxW = (maxX - minX).coerceAtLeast(40f)
        val boxH = (maxY - minY).coerceAtLeast(40f)
        val targetScale = min((w * 0.78f) / boxW, (h * 0.78f) / boxH)
            .coerceIn(minScale, EMBEDDING_MAX_SCALE)
        val midX = (minX + maxX) * 0.5f
        val midY = (minY + maxY) * 0.5f
        scale = targetScale
        panOffset = Offset(
            x = (w * 0.5f - midX) * targetScale,
            y = (h * 0.5f - midY) * targetScale
        )
    }

    // Auto-frame when cluster filter or search matches change
    LaunchedEffect(selectedClusterId) {
        if (selectedClusterId != null) {
            fitToUris(visibleUriSet, minScale = 1.45f)
        } else {
            scale = 1f
            panOffset = Offset.Zero
        }
    }
    LaunchedEffect(searchMatchUris) {
        if (searchActive && searchMatchUris.isNotEmpty()) {
            fitToUris(searchMatchUris, minScale = 1.35f)
        }
    }

    // Determine which photos to show in the bottom drawer
    val drawerItems = remember(
        visibleNodes,
        basePositions2D,
        scale,
        panOffset,
        canvasSize,
        is3DMode,
        focusedUri,
        uiState.focusedNeighbors,
        searchActive,
        uiState.searchMatchScores,
        mediaByUri
    ) {
        val uris: List<String> = when {
            focusedUri != null -> {
                val list = ArrayList<String>(1 + uiState.focusedNeighbors.size)
                list.add(focusedUri!!)
                for (n in uiState.focusedNeighbors) {
                    if (n.uri != focusedUri) list.add(n.uri)
                }
                list
            }
            searchActive -> {
                uiState.searchMatchScores.entries
                    .sortedByDescending { it.value }
                    .map { it.key }
                    .filter { it in visibleUriSet }
            }
            is3DMode || canvasSize.width <= 0 || canvasSize.height <= 0 -> {
                visibleNodes.sortedByDescending { it.degree }.map { it.uri }
            }
            else -> {
                val cx = canvasSize.width * 0.5f
                val cy = canvasSize.height * 0.5f
                val inView = visibleNodes.filter { node ->
                    val pt = basePositions2D[node.uri] ?: return@filter false
                    val sx = (pt.x - cx) * scale + cx + panOffset.x
                    val sy = (pt.y - cy) * scale + cy + panOffset.y
                    sx in -32f..(canvasSize.width + 32f) && sy in -32f..(canvasSize.height + 32f)
                }
                (if (inView.isNotEmpty()) inView else visibleNodes)
                    .sortedByDescending { it.degree }
                    .map { it.uri }
            }
        }
        uris.mapNotNull { mediaByUri[it] }
    }

    val similarityBadgeByUri = remember(focusedUri, uiState.focusedNeighbors, searchActive, uiState.searchMatchScores) {
        when {
            focusedUri != null -> uiState.focusedNeighbors.associate { it.uri to it.similarity }
            searchActive -> uiState.searchMatchScores
            else -> emptyMap()
        }
    }

    val pageBackground = MaterialTheme.colorScheme.background
    val cardBackground = MaterialTheme.colorScheme.surfaceContainer
    val cardBorder = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

    // Top visual clusters for filter pills
    val clusterPills = remember(uiState.clusters) {
        val multi = uiState.clusters.filter { it.memberUris.size >= 2 }
        (if (multi.isNotEmpty()) multi else uiState.clusters).take(24)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(pageBackground)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            EmbeddingGraphTopBar(
                query = uiState.searchQuery,
                isSearching = uiState.isSearching,
                is3DMode = is3DMode,
                onQueryChange = { viewModel.updateSearchQuery(it, mediaByUri) },
                onClearQuery = {
                    viewModel.updateSearchQuery("", mediaByUri)
                    scale = 1f
                    panOffset = Offset.Zero
                },
                onSearchSubmit = {
                    keyboardController?.hide()
                    focusManager.clearFocus()
                },
                onToggle3D = {
                    is3DMode = !is3DMode
                    scale = 1f
                    panOffset = Offset.Zero
                },
                onFitToContainer = {
                    focusedUri = null
                    fitToUris(
                        targetUris = when {
                            searchActive && searchMatchUris.isNotEmpty() -> searchMatchUris
                            selectedClusterId != null -> visibleUriSet
                            else -> null
                        },
                        minScale = 1.0f
                    )
                },
                onBack = onBack
            )

            if (uiState.nodes.isEmpty() && !uiState.isLoading && !uiState.isComputingLayout) {
                EmbeddingEmptyState(
                    modelInstalled = uiState.modelInstalled,
                    profileName = uiState.activeProfile.displayName,
                    isIndexing = uiState.isSemanticIndexing,
                    indexPercent = uiState.semanticIndexPercent,
                    isDownloading = uiState.isModelDownloading,
                    downloadPercent = uiState.modelDownloadPercent,
                    onStartIndexing = { viewModel.startVisualIndexing() },
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                )
            } else {
                // Visual Cluster Pills Row (thumbnail + count, zero hallucinated text labels)
                if (clusterPills.isNotEmpty()) {
                    EmbeddingClusterPillsRow(
                        totalPhotos = uiState.nodes.size,
                        clusters = clusterPills,
                        selectedClusterId = selectedClusterId,
                        cardBackground = cardBackground,
                        cardBorder = cardBorder,
                        onSelectCluster = { cid ->
                            focusedUri = null
                            selectedClusterId = if (selectedClusterId == cid) null else cid
                        }
                    )
                }

                // Multi-Dimensional Visual Embedding Graph Container
                EmbeddingGraphCanvasCard(
                    nodes = visibleNodes,
                    edges = visibleEdges,
                    clusters = if (selectedClusterId == null) uiState.clusters else uiState.clusters.filter { it.id == selectedClusterId },
                    basePositions2D = basePositions2D,
                    isLoading = uiState.isLoading || uiState.isComputingLayout,
                    is3DMode = is3DMode,
                    focusedUri = focusedUri,
                    focusedNeighborUris = focusedNeighborUriSet,
                    searchActive = searchActive,
                    searchMatchUris = searchMatchUris,
                    selectedClusterId = selectedClusterId,
                    scale = scale,
                    panOffset = panOffset,
                    yawRad = yawRad,
                    pitchRad = pitchRad,
                    canvasSize = canvasSize,
                    isExpanded = graphExpanded,
                    isCompact = drawerExpanded,
                    onCanvasSizeChanged = { canvasSize = it },
                    onTransform2D = { centroid, pan, zoom ->
                        val oldScale = scale
                        val newScale = (oldScale * zoom).coerceIn(EMBEDDING_MIN_SCALE, EMBEDDING_MAX_SCALE)
                        val cx = canvasSize.width * 0.5f
                        val cy = canvasSize.height * 0.5f
                        val ratio = newScale / oldScale
                        val dx = centroid.x - cx - panOffset.x
                        val dy = centroid.y - cy - panOffset.y
                        panOffset = Offset(
                            x = panOffset.x + pan.x - dx * (ratio - 1f),
                            y = panOffset.y + pan.y - dy * (ratio - 1f)
                        )
                        scale = newScale
                    },
                    onOrbit3D = { dragX, dragY ->
                        yawRad += dragX * 0.0085f
                        pitchRad = (pitchRad + dragY * 0.0085f).coerceIn(-1.42f, 1.42f)
                    },
                    onZoomIn = {
                        val oldScale = scale
                        val newScale = (oldScale * EMBEDDING_ZOOM_STEP).coerceIn(EMBEDDING_MIN_SCALE, EMBEDDING_MAX_SCALE)
                        if (!is3DMode) {
                            val ratio = newScale / oldScale
                            panOffset = Offset(panOffset.x * ratio, panOffset.y * ratio)
                        }
                        scale = newScale
                    },
                    onZoomOut = {
                        val oldScale = scale
                        val newScale = (oldScale / EMBEDDING_ZOOM_STEP).coerceIn(EMBEDDING_MIN_SCALE, EMBEDDING_MAX_SCALE)
                        if (!is3DMode) {
                            val ratio = newScale / oldScale
                            panOffset = Offset(panOffset.x * ratio, panOffset.y * ratio)
                        }
                        scale = newScale
                    },
                    onTapPhoto = { uri ->
                        if (focusedUri == uri) {
                            val item = mediaByUri[uri]
                            if (item != null) {
                                onOpenMedia(item, drawerItems.ifEmpty { listOf(item) })
                            }
                        } else {
                            focusedUri = uri
                            if (!is3DMode) {
                                val target = LinkedHashSet<String>().apply {
                                    add(uri)
                                    for (edge in visibleEdges) {
                                        if (edge.sourceUri == uri) add(edge.targetUri)
                                        else if (edge.targetUri == uri) add(edge.sourceUri)
                                    }
                                }
                                fitToUris(target, minScale = 1.65f)
                            }
                        }
                    },
                    onTapClusterBubble = { cluster ->
                        focusedUri = null
                        selectedClusterId = cluster.id
                    },
                    onTapEmpty = {
                        if (focusedUri != null) {
                            focusedUri = null
                        }
                    },
                    onToggleExpanded = {
                        if (graphExpanded) {
                            graphExpanded = false
                        } else {
                            graphExpanded = true
                            drawerExpanded = false
                        }
                    },
                    modifier = Modifier.weight(graphPanelWeight)
                )

                // Expandable Bottom Photo Drawer
                EmbeddingMediaDrawerCard(
                    items = drawerItems,
                    totalIndexed = uiState.nodes.size,
                    clusterCount = uiState.clusters.size,
                    focusedItem = focusedUri?.let { mediaByUri[it] },
                    selectedClusterId = selectedClusterId,
                    searchQuery = trimmedQuery,
                    similarityByUri = similarityBadgeByUri,
                    isExpanded = drawerExpanded,
                    onToggleExpanded = {
                        if (drawerExpanded) {
                            drawerExpanded = false
                        } else {
                            drawerExpanded = true
                            graphExpanded = false
                        }
                    },
                    onClearFocus = {
                        focusedUri = null
                        if (selectedClusterId == null && !searchActive) {
                            scale = 1f
                            panOffset = Offset.Zero
                        }
                    },
                    onOpenMedia = onOpenMedia,
                    modifier = Modifier.weight(drawerPanelWeight)
                )
            }
        }
    }
}

@Composable
private fun EmbeddingGraphTopBar(
    query: String,
    isSearching: Boolean,
    is3DMode: Boolean,
    onQueryChange: (String) -> Unit,
    onClearQuery: () -> Unit,
    onSearchSubmit: () -> Unit,
    onToggle3D: () -> Unit,
    onFitToContainer: () -> Unit,
    onBack: () -> Unit
) {
    Box(
        modifier = Modifier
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
                .testTag("embedding_graph_search_bar")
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
                Spacer(Modifier.width(8.dp))
                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.CenterStart
                ) {
                    if (query.isEmpty()) {
                        Text(
                            text = "Search visual space…",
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
                if (isSearching) {
                    CircularProgressIndicator(
                        strokeWidth = 2.dp,
                        modifier = Modifier
                            .padding(end = 6.dp)
                            .size(16.dp)
                    )
                } else if (query.isNotEmpty()) {
                    IconButton(
                        onClick = onClearQuery,
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Clear search",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                Surface(
                    onClick = onToggle3D,
                    shape = CircleShape,
                    color = if (is3DMode) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHighest,
                    modifier = Modifier
                        .padding(end = 2.dp)
                        .testTag("embedding_graph_3d_toggle")
                ) {
                    Text(
                        text = if (is3DMode) "3D" else "2D",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (is3DMode) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
                IconButton(
                    onClick = onFitToContainer,
                    modifier = Modifier
                        .size(38.dp)
                        .testTag("embedding_graph_fit_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.FilterCenterFocus,
                        contentDescription = "Reset view",
                        modifier = Modifier.size(20.dp),
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
    }
}

@Composable
private fun EmbeddingClusterPillsRow(
    totalPhotos: Int,
    clusters: List<EmbeddingCluster>,
    selectedClusterId: Int?,
    cardBackground: Color,
    cardBorder: BorderStroke,
    onSelectCluster: (Int?) -> Unit
) {
    val context = LocalContext.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .testTag("embedding_cluster_pills_row"),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val allSelected = selectedClusterId == null
        Surface(
            onClick = { onSelectCluster(null) },
            shape = CircleShape,
            color = if (allSelected) MaterialTheme.colorScheme.inverseSurface else cardBackground,
            border = if (allSelected) null else cardBorder,
            shadowElevation = 1.dp
        ) {
            Text(
                text = "All · $totalPhotos",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (allSelected) FontWeight.SemiBold else FontWeight.Medium,
                color = if (allSelected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = 13.dp, vertical = 6.dp)
            )
        }

        clusters.forEach { cluster ->
            val selected = selectedClusterId == cluster.id
            Surface(
                onClick = { onSelectCluster(cluster.id) },
                shape = CircleShape,
                color = if (selected) MaterialTheme.colorScheme.inverseSurface else cardBackground,
                border = if (selected) null else cardBorder,
                shadowElevation = 1.dp
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(start = 4.dp, end = 10.dp, top = 3.dp, bottom = 3.dp)
                ) {
                    AsyncImage(
                        model = remember(cluster.coverUri, context) {
                            ThumbnailUtils.buildThumbnailRequest(context, cluster.coverUri)
                        },
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(22.dp)
                            .clip(CircleShape)
                    )
                    Text(
                        text = "${cluster.memberUris.size}",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
    }
}

@Composable
private fun EmbeddingGraphCanvasCard(
    nodes: List<EmbeddingGraphNode>,
    edges: List<EmbeddingGraphEdge>,
    clusters: List<EmbeddingCluster>,
    basePositions2D: Map<String, Offset>,
    isLoading: Boolean,
    is3DMode: Boolean,
    focusedUri: String?,
    focusedNeighborUris: Set<String>,
    searchActive: Boolean,
    searchMatchUris: Set<String>,
    selectedClusterId: Int?,
    scale: Float,
    panOffset: Offset,
    yawRad: Float,
    pitchRad: Float,
    canvasSize: IntSize,
    isExpanded: Boolean,
    isCompact: Boolean,
    onCanvasSizeChanged: (IntSize) -> Unit,
    onTransform2D: (centroid: Offset, pan: Offset, zoom: Float) -> Unit,
    onOrbit3D: (dragX: Float, dragY: Float) -> Unit,
    onZoomIn: () -> Unit,
    onZoomOut: () -> Unit,
    onTapPhoto: (String) -> Unit,
    onTapClusterBubble: (EmbeddingCluster) -> Unit,
    onTapEmpty: () -> Unit,
    onToggleExpanded: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val densityPxPerDp = density.density
    val tapRadiusPx = with(density) { 28.dp.toPx() }
    val clusterTapRadiusPx = with(density) { 36.dp.toPx() }
    val primaryColor = MaterialTheme.colorScheme.primary
    val outlineColor = MaterialTheme.colorScheme.outlineVariant
    val surfaceColor = MaterialTheme.colorScheme.surface

    val bitmapPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            isFilterBitmap = true
            isDither = true
        }
    }

    val hasFocus = focusedUri != null
    val showClusterBubbles2D = !is3DMode &&
        !hasFocus &&
        !searchActive &&
        selectedClusterId == null &&
        scale < 0.96f &&
        clusters.size > 1 &&
        nodes.size > 24

    // Off-thread Gaussian density heatmap (2D mode only)
    var renderedHeatmap by remember { mutableStateOf<RenderedConstellationHeatmap?>(null) }
    DisposableEffect(Unit) {
        onDispose {
            renderedHeatmap?.bitmap?.recycle()
            renderedHeatmap = null
        }
    }

    val heatmapSignature = remember(nodes, basePositions2D, focusedUri, searchMatchUris, is3DMode) {
        var h = nodes.size
        h = 31 * h + basePositions2D.size
        h = 31 * h + (focusedUri?.hashCode() ?: 0)
        h = 31 * h + searchMatchUris.hashCode()
        h = 31 * h + if (is3DMode) 1 else 0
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

    LaunchedEffect(heatmapKey, is3DMode) {
        if (is3DMode || canvasSize.width <= 0 || canvasSize.height <= 0 || basePositions2D.isEmpty()) {
            val prev = renderedHeatmap
            renderedHeatmap = null
            prev?.bitmap?.recycle()
            return@LaunchedEffect
        }
        if (renderedHeatmap != null) {
            delay(65L)
        }
        val captureW = canvasSize.width
        val captureH = canvasSize.height
        val captureScale = scale
        val capturePan = panOffset
        val cx = captureW * 0.5f
        val cy = captureH * 0.5f

        val pts = ArrayList<ConstellationHeatmapPoint>(nodes.size)
        for (node in nodes) {
            val base = basePositions2D[node.uri] ?: continue
            val sx = (base.x - cx) * captureScale + cx + capturePan.x
            val sy = (base.y - cy) * captureScale + cy + capturePan.y
            val baseW = (1.1f + node.degree * 0.14f).coerceIn(1f, 2.8f)
            val w = when {
                hasFocus -> if (node.uri in focusedNeighborUris) baseW * 1.25f else baseW * 0.14f
                searchActive -> if (node.uri in searchMatchUris) baseW * 1.25f else baseW * 0.14f
                else -> baseW
            }
            pts.add(ConstellationHeatmapPoint(x = sx, y = sy, weight = w))
        }

        val newBitmap = withContext(Dispatchers.Default) {
            ConstellationHeatmapRenderer.renderBitmap(
                width = captureW,
                height = captureH,
                scale = captureScale.coerceAtMost(ConstellationHeatmapRenderer.MAX_SCALE),
                densityPxPerDp = densityPxPerDp,
                points = pts,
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
            if (prev?.bitmap !== newBitmap) prev?.bitmap?.recycle()
        } else {
            newBitmap?.recycle()
        }
    }

    // 3D projections (computed only when in 3D mode)
    val projected3D = remember(nodes, is3DMode, yawRad, pitchRad, scale, canvasSize) {
        if (!is3DMode || canvasSize.width <= 0 || canvasSize.height <= 0) {
            emptyMap()
        } else {
            val w = canvasSize.width.toFloat()
            val h = canvasSize.height.toFloat()
            val map = HashMap<String, ProjectedPoint3D>(nodes.size)
            for (node in nodes) {
                map[node.uri] = EmbeddingGraphEngine.project3D(
                    x = node.x,
                    y = node.y,
                    z = node.z,
                    yawRad = yawRad,
                    pitchRad = pitchRad,
                    canvasWidth = w,
                    canvasHeight = h,
                    scale = scale
                )
            }
            map
        }
    }

    // Prioritized photo thumbnails to render as Compose AsyncImages (capped for 60fps)
    val renderedPhotoNodes = remember(
        nodes,
        basePositions2D,
        projected3D,
        is3DMode,
        showClusterBubbles2D,
        scale,
        panOffset,
        canvasSize,
        focusedUri,
        focusedNeighborUris,
        searchActive,
        searchMatchUris
    ) {
        if (showClusterBubbles2D || canvasSize.width <= 0 || canvasSize.height <= 0) {
            emptyList()
        } else {
            val w = canvasSize.width.toFloat()
            val h = canvasSize.height.toFloat()
            val cx = w * 0.5f
            val cy = h * 0.5f
            val margin = 56f

            val inViewport = nodes.filter { node ->
                if (is3DMode) {
                    val p = projected3D[node.uri] ?: return@filter false
                    p.screenX in -margin..(w + margin) && p.screenY in -margin..(h + margin)
                } else {
                    val base = basePositions2D[node.uri] ?: return@filter false
                    val sx = (base.x - cx) * scale + cx + panOffset.x
                    val sy = (base.y - cy) * scale + cy + panOffset.y
                    sx in -margin..(w + margin) && sy in -margin..(h + margin)
                }
            }

            val prioritized = inViewport.sortedWith(
                compareByDescending<EmbeddingGraphNode> { it.uri == focusedUri }
                    .thenByDescending { hasFocus && it.uri in focusedNeighborUris }
                    .thenByDescending { searchActive && it.uri in searchMatchUris }
                    .thenByDescending { if (is3DMode) (projected3D[it.uri]?.depth ?: 0f) else it.degree.toFloat() }
            ).take(MAX_RENDERED_THUMBNAIL_NODES)

            // In 3D mode, draw back-to-front (painter's algorithm)
            if (is3DMode) {
                prioritized.sortedBy { projected3D[it.uri]?.depth ?: 0f }
            } else {
                prioritized
            }
        }
    }

    // Cluster cover bubbles for 2D overview mode
    val overviewClusterBubbles = remember(clusters, showClusterBubbles2D, canvasSize) {
        if (!showClusterBubbles2D || canvasSize.width <= 0 || canvasSize.height <= 0) {
            emptyList()
        } else {
            val w = canvasSize.width.toFloat()
            val h = canvasSize.height.toFloat()
            val cx = w * 0.5f
            val cy = h * 0.5f
            val span = min(w, h) * 0.41f
            clusters.take(MAX_RENDERED_CLUSTER_BUBBLES).map { cluster ->
                cluster to Offset(cx + cluster.centerX * span, cy + cluster.centerY * span)
            }
        }
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .testTag("embedding_graph_card"),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(20.dp))
        ) {
            if (isLoading && nodes.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(strokeWidth = 2.5.dp, modifier = Modifier.size(28.dp))
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = "Mapping visual space…",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .onSizeChanged(onCanvasSizeChanged)
                        .pointerInput(is3DMode) {
                            if (is3DMode) {
                                detectDragGestures { change, dragAmount ->
                                    change.consume()
                                    onOrbit3D(dragAmount.x, dragAmount.y)
                                }
                            } else {
                                detectTransformGestures { centroid, pan, zoom, _ ->
                                    onTransform2D(centroid, pan, zoom)
                                }
                            }
                        }
                        .pointerInput(
                            is3DMode,
                            showClusterBubbles2D,
                            overviewClusterBubbles,
                            renderedPhotoNodes,
                            basePositions2D,
                            projected3D,
                            scale,
                            panOffset,
                            canvasSize
                        ) {
                            detectTapGestures { tap ->
                                val cx = canvasSize.width * 0.5f
                                val cy = canvasSize.height * 0.5f
                                if (showClusterBubbles2D) {
                                    val hitCluster = overviewClusterBubbles.minByOrNull { (_, base) ->
                                        val sx = (base.x - cx) * scale + cx + panOffset.x
                                        val sy = (base.y - cy) * scale + cy + panOffset.y
                                        hypot(sx - tap.x, sy - tap.y)
                                    }
                                    if (hitCluster != null) {
                                        val sx = (hitCluster.second.x - cx) * scale + cx + panOffset.x
                                        val sy = (hitCluster.second.y - cy) * scale + cy + panOffset.y
                                        if (hypot(sx - tap.x, sy - tap.y) <= clusterTapRadiusPx) {
                                            onTapClusterBubble(hitCluster.first)
                                            return@detectTapGestures
                                        }
                                    }
                                    onTapEmpty()
                                    return@detectTapGestures
                                }

                                // Hit test rendered photo nodes (front-to-back in 3D)
                                val candidates = if (is3DMode) renderedPhotoNodes.asReversed() else renderedPhotoNodes
                                var bestUri: String? = null
                                var bestDist = tapRadiusPx
                                for (node in candidates) {
                                    val sx: Float
                                    val sy: Float
                                    if (is3DMode) {
                                        val p = projected3D[node.uri] ?: continue
                                        sx = p.screenX
                                        sy = p.screenY
                                    } else {
                                        val base = basePositions2D[node.uri] ?: continue
                                        sx = (base.x - cx) * scale + cx + panOffset.x
                                        sy = (base.y - cy) * scale + cy + panOffset.y
                                    }
                                    val d = hypot(sx - tap.x, sy - tap.y)
                                    if (d <= bestDist) {
                                        bestDist = d
                                        bestUri = node.uri
                                    }
                                }
                                if (bestUri != null) {
                                    onTapPhoto(bestUri)
                                } else {
                                    onTapEmpty()
                                }
                            }
                        }
                ) {
                    // Layer 1: Heatmap (2D) + k-NN Similarity Edges + Background Dots
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val cx = size.width * 0.5f
                        val cy = size.height * 0.5f

                        if (!is3DMode) {
                            // 1a. Cached density heatmap with zero-flicker reprojection
                            val hm = renderedHeatmap
                            if (hm != null && !hm.bitmap.isRecycled) {
                                val ratio = scale / hm.capturedScale.coerceAtLeast(0.01f)
                                val left = (-cx - hm.capturedPan.x) * ratio + cx + panOffset.x
                                val top = (-cy - hm.capturedPan.y) * ratio + cy + panOffset.y
                                val dst = RectF(left, top, left + size.width * ratio, top + size.height * ratio)
                                drawContext.canvas.nativeCanvas.drawBitmap(hm.bitmap, null, dst, bitmapPaint)
                            }
                        }

                        // 1b. Cosine-similarity k-NN edges
                        val edgeFade = when {
                            is3DMode -> 0.55f
                            hasFocus || searchActive || selectedClusterId != null -> 1f
                            else -> ((scale - 0.85f) / 0.55f).coerceIn(0f, 1f)
                        }
                        if (edgeFade > 0.03f) {
                            for (edge in edges) {
                                val start: Offset
                                val end: Offset
                                var depthFactor = 1f
                                if (is3DMode) {
                                    val p1 = projected3D[edge.sourceUri] ?: continue
                                    val p2 = projected3D[edge.targetUri] ?: continue
                                    start = Offset(p1.screenX, p1.screenY)
                                    end = Offset(p2.screenX, p2.screenY)
                                    depthFactor = ((p1.perspectiveScale + p2.perspectiveScale) * 0.5f).coerceIn(0.35f, 1.15f)
                                } else {
                                    val b1 = basePositions2D[edge.sourceUri] ?: continue
                                    val b2 = basePositions2D[edge.targetUri] ?: continue
                                    start = Offset((b1.x - cx) * scale + cx + panOffset.x, (b1.y - cy) * scale + cy + panOffset.y)
                                    end = Offset((b2.x - cx) * scale + cx + panOffset.x, (b2.y - cy) * scale + cy + panOffset.y)
                                }
                                if ((start.x < -80f && end.x < -80f) || (start.x > size.width + 80f && end.x > size.width + 80f) ||
                                    (start.y < -80f && end.y < -80f) || (start.y > size.height + 80f && end.y > size.height + 80f)
                                ) continue

                                val isFocusedEdge = hasFocus && (edge.sourceUri == focusedUri || edge.targetUri == focusedUri)
                                val isSearchEdge = searchActive && edge.sourceUri in searchMatchUris && edge.targetUri in searchMatchUris
                                val alpha = when {
                                    isFocusedEdge -> 0.82f
                                    hasFocus -> 0.04f
                                    isSearchEdge -> 0.65f
                                    searchActive -> 0.05f
                                    else -> (0.14f + (edge.similarity - 0.5f).coerceIn(0f, 0.5f) * 0.45f) * depthFactor
                                }
                                drawLine(
                                    color = (if (isFocusedEdge || isSearchEdge) primaryColor else outlineColor)
                                        .copy(alpha = (alpha * edgeFade).coerceIn(0f, 1f)),
                                    start = start,
                                    end = end,
                                    strokeWidth = if (isFocusedEdge) (1.6f + edge.similarity * 2.0f) else 1.1f
                                )
                            }
                        }

                        // 1c. Lightweight point dots for all nodes (ensures large galleries remain visually dense even beyond 110 thumbnails)
                        for (node in nodes) {
                            val sx: Float
                            val sy: Float
                            val dotRadius: Float
                            var alpha = 0.55f
                            if (is3DMode) {
                                val p = projected3D[node.uri] ?: continue
                                sx = p.screenX
                                sy = p.screenY
                                dotRadius = (3.2f * p.perspectiveScale).coerceIn(1.8f, 6.5f)
                                alpha = (0.28f + 0.58f * ((p.depth + 1f) * 0.5f)).coerceIn(0.18f, 0.86f)
                            } else {
                                val base = basePositions2D[node.uri] ?: continue
                                sx = (base.x - cx) * scale + cx + panOffset.x
                                sy = (base.y - cy) * scale + cy + panOffset.y
                                dotRadius = (2.8f * scale.coerceIn(0.7f, 1.6f))
                            }
                            if (sx < -16f || sx > size.width + 16f || sy < -16f || sy > size.height + 16f) continue
                            val dimmed = (hasFocus && node.uri !in focusedNeighborUris) ||
                                (searchActive && node.uri !in searchMatchUris)
                            drawCircle(
                                color = clusterAccentColor(node.clusterId).copy(alpha = if (dimmed) 0.12f else alpha),
                                radius = dotRadius,
                                center = Offset(sx, sy)
                            )
                        }
                    }

                    // Layer 2a: Overview Cluster Cover Bubbles (2D zoomed out)
                    if (showClusterBubbles2D && canvasSize.width > 0 && canvasSize.height > 0) {
                        val cx = canvasSize.width * 0.5f
                        val cy = canvasSize.height * 0.5f
                        for ((cluster, base) in overviewClusterBubbles) {
                            val sx = (base.x - cx) * scale + cx + panOffset.x
                            val sy = (base.y - cy) * scale + cy + panOffset.y
                            val sizeDp = (34f + min(cluster.memberUris.size.toFloat(), 40f) * 0.45f).dp
                            val radiusPx = with(density) { (sizeDp / 2f).toPx() }
                            if (sx < -radiusPx * 2f || sx > canvasSize.width + radiusPx * 2f ||
                                sy < -radiusPx * 2f || sy > canvasSize.height + radiusPx * 2f
                            ) continue

                            key("cluster_${cluster.id}") {
                                Box(
                                    modifier = Modifier
                                        .offset {
                                            IntOffset(
                                                x = (sx - radiusPx).roundToInt(),
                                                y = (sy - radiusPx).roundToInt()
                                            )
                                        }
                                        .size(sizeDp)
                                ) {
                                    Surface(
                                        shape = CircleShape,
                                        color = surfaceColor,
                                        border = BorderStroke(2.dp, clusterAccentColor(cluster.id)),
                                        shadowElevation = 3.dp,
                                        modifier = Modifier.fillMaxSize()
                                    ) {
                                        AsyncImage(
                                            model = remember(cluster.coverUri, context) {
                                                ThumbnailUtils.buildThumbnailRequest(context, cluster.coverUri)
                                            },
                                            contentDescription = null,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    }
                                    Surface(
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.inverseSurface,
                                        modifier = Modifier
                                            .align(Alignment.BottomEnd)
                                            .offset(x = 3.dp, y = 3.dp)
                                    ) {
                                        Text(
                                            text = "${cluster.memberUris.size}",
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.inverseOnSurface,
                                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Layer 2b: Individual Photo Thumbnail Nodes (2D zoomed in OR 3D orbit)
                    if (!showClusterBubbles2D && canvasSize.width > 0 && canvasSize.height > 0) {
                        val cx = canvasSize.width * 0.5f
                        val cy = canvasSize.height * 0.5f
                        for (node in renderedPhotoNodes) {
                            val isFocused = node.uri == focusedUri
                            val isHighlighted = isFocused ||
                                (hasFocus && node.uri in focusedNeighborUris) ||
                                (searchActive && node.uri in searchMatchUris)
                            val sx: Float
                            val sy: Float
                            val diameterDpVal: Float
                            val nodeAlpha: Float

                            if (is3DMode) {
                                val p = projected3D[node.uri] ?: continue
                                sx = p.screenX
                                sy = p.screenY
                                val baseDp = if (isFocused) 44f else 28f
                                diameterDpVal = (baseDp * p.perspectiveScale).coerceIn(16f, 54f)
                                val depthAlpha = (0.38f + 0.62f * ((p.depth + 1f) * 0.5f)).coerceIn(0.32f, 1f)
                                nodeAlpha = when {
                                    hasFocus -> if (isHighlighted) 1f else 0.14f
                                    searchActive -> if (isHighlighted) 1f else 0.14f
                                    else -> depthAlpha
                                }
                            } else {
                                val base = basePositions2D[node.uri] ?: continue
                                sx = (base.x - cx) * scale + cx + panOffset.x
                                sy = (base.y - cy) * scale + cy + panOffset.y
                                val zoomScale = scale.coerceIn(0.85f, 1.75f)
                                diameterDpVal = (if (isFocused) 46f else 30f) * (0.72f + 0.28f * zoomScale)
                                nodeAlpha = when {
                                    hasFocus -> if (isHighlighted) 1f else 0.14f
                                    searchActive -> if (isHighlighted) 1f else 0.14f
                                    else -> 1f
                                }
                            }

                            val diameterDp = diameterDpVal.dp
                            val radiusPx = with(density) { (diameterDp / 2f).toPx() }
                            val ringColor = if (isFocused) primaryColor else clusterAccentColor(node.clusterId)

                            key("photo_${node.uri}") {
                                Box(
                                    modifier = Modifier
                                        .offset {
                                            IntOffset(
                                                x = (sx - radiusPx).roundToInt(),
                                                y = (sy - radiusPx).roundToInt()
                                            )
                                        }
                                        .size(diameterDp)
                                        .graphicsLayer { alpha = nodeAlpha }
                                ) {
                                    Surface(
                                        shape = CircleShape,
                                        color = surfaceColor,
                                        border = BorderStroke(
                                            width = if (isFocused) 2.5.dp else 1.5.dp,
                                            color = if (isFocused || isHighlighted) ringColor else surfaceColor
                                        ),
                                        shadowElevation = if (isFocused) 5.dp else 1.5.dp,
                                        modifier = Modifier.fillMaxSize()
                                    ) {
                                        AsyncImage(
                                            model = remember(node.uri, context) {
                                                ThumbnailUtils.buildThumbnailRequest(context, node.uri)
                                            },
                                            contentDescription = null,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Minimal Top-Right Controls: Expand/Restore, Zoom In, Zoom Out
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 4.dp, end = 4.dp)
                ) {
                    IconButton(
                        onClick = onToggleExpanded,
                        modifier = Modifier
                            .size(36.dp)
                            .testTag("embedding_graph_expand_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.ChevronRight,
                            contentDescription = if (isExpanded) "Restore graph" else "Expand graph",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier
                                .size(21.dp)
                                .rotate(if (isExpanded) -90f else 90f)
                        )
                    }
                    if (!isCompact) {
                        IconButton(
                            onClick = onZoomIn,
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Add,
                                contentDescription = "Zoom in",
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        IconButton(
                            onClick = onZoomOut,
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Remove,
                                contentDescription = "Zoom out",
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EmbeddingMediaDrawerCard(
    items: List<MediaItem>,
    totalIndexed: Int,
    clusterCount: Int,
    focusedItem: MediaItem?,
    selectedClusterId: Int?,
    searchQuery: String,
    similarityByUri: Map<String, Float>,
    isExpanded: Boolean,
    onToggleExpanded: () -> Unit,
    onClearFocus: () -> Unit,
    onOpenMedia: (MediaItem, List<MediaItem>) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current

    Card(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 12.dp)
            .testTag("embedding_media_drawer_card"),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (focusedItem != null) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = focusedItem.name,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val simCount = (items.size - 1).coerceAtLeast(0)
                        Text(
                            text = if (simCount == 1) "1 visually similar" else "$simCount visually similar",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                    Surface(
                        onClick = { onOpenMedia(focusedItem, items) },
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
                            contentDescription = "Clear focus",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                } else {
                    Column(modifier = Modifier.weight(1f)) {
                        val title = when {
                            searchQuery.isNotEmpty() -> "Matches (${items.size})"
                            selectedClusterId != null -> "Cluster (${items.size})"
                            else -> "${items.size} in view"
                        }
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                        Text(
                            text = "$totalIndexed embedded · $clusterCount clusters",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                }

                IconButton(
                    onClick = onToggleExpanded,
                    modifier = Modifier
                        .size(32.dp)
                        .testTag("embedding_drawer_expand_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.ChevronRight,
                        contentDescription = if (isExpanded) "Restore drawer" else "Expand drawer",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier
                            .size(20.dp)
                            .rotate(if (isExpanded) 90f else -90f)
                    )
                }
            }

            if (items.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (searchQuery.isNotEmpty()) "No matching images" else "No images in view",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(4),
                    contentPadding = PaddingValues(start = 10.dp, end = 10.dp, bottom = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(items = items, key = { it.uri }) { item ->
                        val sim = similarityByUri[item.uri]
                        val isFocusedCard = focusedItem?.uri == item.uri
                        Box(
                            modifier = Modifier
                                .aspectRatio(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                .pointerInput(item.uri, items) {
                                    detectTapGestures(
                                        onTap = { onOpenMedia(item, items) }
                                    )
                                }
                        ) {
                            AsyncImage(
                                model = remember(item.uri, context) {
                                    ThumbnailUtils.buildThumbnailRequest(context, item.uri)
                                },
                                contentDescription = item.name,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                            if (item.isVideo) {
                                Surface(
                                    shape = CircleShape,
                                    color = Color.Black.copy(alpha = 0.55f),
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(4.dp)
                                        .size(18.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Default.PlayArrow,
                                            contentDescription = null,
                                            tint = Color.White,
                                            modifier = Modifier.size(12.dp)
                                        )
                                    }
                                }
                            }
                            if (sim != null && !isFocusedCard) {
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = Color.Black.copy(alpha = 0.62f),
                                    modifier = Modifier
                                        .align(Alignment.BottomEnd)
                                        .padding(4.dp)
                                ) {
                                    Text(
                                        text = "${(sim * 100f).roundToInt().coerceIn(1, 99)}%",
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = Color.White,
                                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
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

@Composable
private fun EmbeddingEmptyState(
    modelInstalled: Boolean,
    profileName: String,
    isIndexing: Boolean,
    indexPercent: Int,
    isDownloading: Boolean,
    downloadPercent: Int,
    onStartIndexing: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier.padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = RoundedCornerShape(26.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 28.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    modifier = Modifier.size(48.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.AutoAwesome,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
                Text(
                    text = "Visual Embedding Space",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = if (modelInstalled) {
                        "Index your gallery with $profileName to explore clusters of visually similar photos."
                    } else {
                        "Download $profileName and index your gallery to map visually similar photos."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(18.dp))
                if (isDownloading || isIndexing) {
                    val pct = if (isDownloading) downloadPercent else indexPercent
                    LinearProgressIndicator(
                        progress = { (pct / 100f).coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(CircleShape)
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = if (isDownloading) "Downloading model · $pct%" else "Indexing visuals · $pct%",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Surface(
                        onClick = onStartIndexing,
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.inverseSurface
                    ) {
                        Text(
                            text = if (modelInstalled) "Index visuals" else "Download model",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.inverseOnSurface,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp)
                        )
                    }
                }
            }
        }
    }
}
