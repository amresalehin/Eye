package com.amresalehin.emregallery.ui

import android.graphics.Paint
import android.graphics.RectF
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.runtime.rememberUpdatedState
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
import com.amresalehin.emregallery.semantic.EmbeddingSpatialGrid2D
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.roundToInt

private const val EMBEDDING_MIN_SCALE = ConstellationHeatmapRenderer.MIN_SCALE
private const val EMBEDDING_MAX_SCALE = 8.0f
private const val EMBEDDING_ZOOM_STEP = 1.35f
private const val MAX_RENDERED_THUMBNAIL_NODES = 110
private const val MAX_RENDERED_CLUSTER_BUBBLES = 40
private const val MAX_RENDERED_DOTS_2D = 1200
private const val MAX_RENDERED_NODES_3D = 900
private const val MAX_RENDERED_EDGES_PER_FRAME = 700
private const val MAX_DRAWER_OVERVIEW_ITEMS = 400

private fun clampEmbeddingPan(pan: Offset, scale: Float, canvasSize: IntSize): Offset {
    if (canvasSize.width <= 0 || canvasSize.height <= 0) return pan
    val maxX = canvasSize.width * (0.45f * scale + 0.25f)
    val maxY = canvasSize.height * (0.45f * scale + 0.25f)
    return Offset(
        x = pan.x.coerceIn(-maxX, maxX),
        y = pan.y.coerceIn(-maxY, maxY)
    )
}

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
 * Reusable primitive-array holder for zero-allocation 60fps 3D projection.
 */
private class Projection3DBuffers(capacity: Int) {
    val xs = FloatArray(capacity)
    val ys = FloatArray(capacity)
    val zs = FloatArray(capacity)
    val screenX = FloatArray(capacity)
    val screenY = FloatArray(capacity)
    val depth = FloatArray(capacity)
    val scale = FloatArray(capacity)
}

/**
 * Multi-dimensional Visual Embedding Space screen built for small to 50k-200k+ photo libraries.
 *
 * Uses [EmbeddingSpatialGrid2D] for O(visible cells) 2D viewport culling, cluster-weighted
 * overview heatmaps, and zero-allocation batch 3D projection so panning, zooming, and orbiting
 * stay locked at 60fps regardless of library size.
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

    DisposableEffect(viewModel) {
        viewModel.setScreenActive(true)
        onDispose { viewModel.setScreenActive(false) }
    }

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
    val visibleIndexByUri = remember(visibleNodes) {
        val map = HashMap<String, Int>(visibleNodes.size)
        for (i in visibleNodes.indices) map[visibleNodes[i].uri] = i
        map
    }
    val spatialGrid = remember(visibleNodes) {
        EmbeddingSpatialGrid2D(visibleNodes)
    }
    val visibleEdges = remember(uiState.edges, visibleIndexByUri) {
        uiState.edges.filter { it.sourceUri in visibleIndexByUri && it.targetUri in visibleIndexByUri }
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

    LaunchedEffect(visibleIndexByUri) {
        if (focusedUri != null && focusedUri !in visibleIndexByUri) {
            focusedUri = null
        }
    }

    fun fitToNormalizedUris(targetUris: Set<String>?, minScale: Float = 1.0f) {
        if (is3DMode) {
            scale = 1.05f
            panOffset = Offset.Zero
            yawRad = 0.42f
            pitchRad = -0.28f
            return
        }
        val w = canvasSize.width.toFloat()
        val h = canvasSize.height.toFloat()
        if (w <= 0f || h <= 0f || visibleNodes.isEmpty()) {
            scale = 1f
            panOffset = Offset.Zero
            return
        }
        val cx = w * 0.5f
        val cy = h * 0.5f
        val span = min(w, h) * 0.41f
        var minX = Float.POSITIVE_INFINITY; var maxX = Float.NEGATIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY; var maxY = Float.NEGATIVE_INFINITY
        var found = 0

        if (targetUris.isNullOrEmpty()) {
            for (n in visibleNodes) {
                val px = cx + n.x * span
                val py = cy + n.y * span
                if (px < minX) minX = px; if (px > maxX) maxX = px
                if (py < minY) minY = py; if (py > maxY) maxY = py
                found++
            }
        } else {
            for (uri in targetUris) {
                val idx = visibleIndexByUri[uri] ?: continue
                val n = visibleNodes[idx]
                val px = cx + n.x * span
                val py = cy + n.y * span
                if (px < minX) minX = px; if (px > maxX) maxX = px
                if (py < minY) minY = py; if (py > maxY) maxY = py
                found++
            }
        }
        if (found == 0) {
            scale = 1f
            panOffset = Offset.Zero
            return
        }
        val boxW = (maxX - minX).coerceAtLeast(36f)
        val boxH = (maxY - minY).coerceAtLeast(36f)
        val targetScale = min((w * 0.78f) / boxW, (h * 0.78f) / boxH)
            .coerceIn(minScale, EMBEDDING_MAX_SCALE)
        val midX = (minX + maxX) * 0.5f
        val midY = (minY + maxY) * 0.5f
        scale = targetScale
        panOffset = Offset(
            x = (cx - midX) * targetScale,
            y = (cy - midY) * targetScale
        )
    }

    LaunchedEffect(selectedClusterId) {
        if (selectedClusterId != null) {
            fitToNormalizedUris(null, minScale = 1.45f)
        } else {
            scale = 1f
            panOffset = Offset.Zero
        }
    }
    LaunchedEffect(searchMatchUris) {
        if (searchActive && searchMatchUris.isNotEmpty()) {
            fitToNormalizedUris(searchMatchUris, minScale = 1.35f)
        }
    }

    // Spatial-grid-backed bottom drawer items (O(visible cells) even at 50k+ photos)
    val drawerItems = remember(
        visibleNodes,
        spatialGrid,
        scale,
        panOffset,
        canvasSize,
        is3DMode,
        focusedUri,
        uiState.focusedNeighbors,
        searchActive,
        uiState.searchMatchScores,
        selectedClusterId,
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
                    .filter { it in visibleIndexByUri }
            }
            selectedClusterId != null -> {
                visibleNodes.map { it.uri }
            }
            is3DMode || canvasSize.width <= 0 || canvasSize.height <= 0 -> {
                visibleNodes.take(MAX_DRAWER_OVERVIEW_ITEMS).map { it.uri }
            }
            else -> {
                val w = canvasSize.width.toFloat()
                val h = canvasSize.height.toFloat()
                val cx = w * 0.5f
                val cy = h * 0.5f
                val span = (min(w, h) * 0.41f).coerceAtLeast(1f)
                val minNormX = (((-32f - panOffset.x - cx) / scale) / span).coerceIn(-1f, 1f)
                val maxNormX = (((w + 32f - panOffset.x - cx) / scale) / span).coerceIn(-1f, 1f)
                val minNormY = (((-32f - panOffset.y - cy) / scale) / span).coerceIn(-1f, 1f)
                val maxNormY = (((h + 32f - panOffset.y - cy) / scale) / span).coerceIn(-1f, 1f)
                val idxs = spatialGrid.queryIndices(
                    minNormX = minNormX,
                    maxNormX = maxNormX,
                    minNormY = minNormY,
                    maxNormY = maxNormY,
                    maxResults = MAX_DRAWER_OVERVIEW_ITEMS
                )
                if (idxs.isNotEmpty()) {
                    List(idxs.size) { k -> visibleNodes[idxs[k]].uri }
                } else {
                    visibleNodes.take(MAX_DRAWER_OVERVIEW_ITEMS).map { it.uri }
                }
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

    val clusterPills = remember(uiState.clusters) {
        val multi = uiState.clusters.filter { it.memberUris.size >= 2 }
        (if (multi.isNotEmpty()) multi else uiState.clusters).take(32)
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
                    fitToNormalizedUris(
                        targetUris = when {
                            searchActive && searchMatchUris.isNotEmpty() -> searchMatchUris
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

                EmbeddingGraphCanvasCard(
                    nodes = visibleNodes,
                    nodeIndexByUri = visibleIndexByUri,
                    spatialGrid = spatialGrid,
                    edges = visibleEdges,
                    clusters = if (selectedClusterId == null) uiState.clusters else uiState.clusters.filter { it.id == selectedClusterId },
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
                        panOffset = clampEmbeddingPan(
                            Offset(
                                x = panOffset.x + pan.x - dx * (ratio - 1f),
                                y = panOffset.y + pan.y - dy * (ratio - 1f)
                            ),
                            newScale,
                            canvasSize
                        )
                        scale = newScale
                    },
                    onOrbit3D = { dragX, dragY ->
                        val sensitivity = 0.0085f / scale.coerceIn(0.8f, 2.2f)
                        yawRad += dragX * sensitivity
                        pitchRad = (pitchRad + dragY * sensitivity).coerceIn(-1.42f, 1.42f)
                    },
                    onZoom3D = { zoom ->
                        scale = (scale * zoom).coerceIn(EMBEDDING_MIN_SCALE, EMBEDDING_MAX_SCALE)
                    },
                    onDoubleTap = { tap ->
                        if (is3DMode) {
                            if (scale > 1.35f) {
                                scale = 1f
                                yawRad = 0.42f
                                pitchRad = -0.28f
                            } else {
                                scale = 2.2f
                            }
                        } else {
                            if (scale > 1.35f) {
                                scale = 1f
                                panOffset = Offset.Zero
                            } else {
                                val oldScale = scale
                                val newScale = 2.4f.coerceIn(EMBEDDING_MIN_SCALE, EMBEDDING_MAX_SCALE)
                                val cx = canvasSize.width * 0.5f
                                val cy = canvasSize.height * 0.5f
                                val ratio = newScale / oldScale
                                val dx = tap.x - cx - panOffset.x
                                val dy = tap.y - cy - panOffset.y
                                panOffset = clampEmbeddingPan(
                                    Offset(
                                        x = panOffset.x - dx * (ratio - 1f),
                                        y = panOffset.y - dy * (ratio - 1f)
                                    ),
                                    newScale,
                                    canvasSize
                                )
                                scale = newScale
                            }
                        }
                    },
                    onZoomIn = {
                        val oldScale = scale
                        val newScale = (oldScale * EMBEDDING_ZOOM_STEP).coerceIn(EMBEDDING_MIN_SCALE, EMBEDDING_MAX_SCALE)
                        if (!is3DMode) {
                            val ratio = newScale / oldScale
                            panOffset = clampEmbeddingPan(
                                Offset(panOffset.x * ratio, panOffset.y * ratio),
                                newScale,
                                canvasSize
                            )
                        }
                        scale = newScale
                    },
                    onZoomOut = {
                        val oldScale = scale
                        val newScale = (oldScale / EMBEDDING_ZOOM_STEP).coerceIn(EMBEDDING_MIN_SCALE, EMBEDDING_MAX_SCALE)
                        if (!is3DMode) {
                            val ratio = newScale / oldScale
                            panOffset = clampEmbeddingPan(
                                Offset(panOffset.x * ratio, panOffset.y * ratio),
                                newScale,
                                canvasSize
                            )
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
                                fitToNormalizedUris(target, minScale = 1.65f)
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
    nodeIndexByUri: Map<String, Int>,
    spatialGrid: EmbeddingSpatialGrid2D,
    edges: List<EmbeddingGraphEdge>,
    clusters: List<EmbeddingCluster>,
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
    onZoom3D: (zoom: Float) -> Unit,
    onDoubleTap: (Offset) -> Unit,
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

    // Bounded 3D node subset (<= 900 prioritized nodes so 3D stays 60fps even on 100k+ libraries)
    val nodes3D = remember(nodes, clusters, is3DMode, focusedUri, focusedNeighborUris, searchActive, searchMatchUris) {
        if (!is3DMode || nodes.isEmpty()) {
            emptyList()
        } else if (nodes.size <= MAX_RENDERED_NODES_3D) {
            nodes
        } else {
            val coverSet = clusters.mapTo(HashSet(clusters.size)) { it.coverUri }
            nodes.sortedWith(
                compareByDescending<EmbeddingGraphNode> { it.uri == focusedUri }
                    .thenByDescending { hasFocus && it.uri in focusedNeighborUris }
                    .thenByDescending { searchActive && it.uri in searchMatchUris }
                    .thenByDescending { it.uri in coverSet }
                    .thenByDescending { it.degree }
            ).take(MAX_RENDERED_NODES_3D)
        }
    }
    val node3DIndexByUri = remember(nodes3D) {
        val map = HashMap<String, Int>(nodes3D.size)
        for (i in nodes3D.indices) map[nodes3D[i].uri] = i
        map
    }
    // Zero-allocation primitive buffers for 3D projection
    val buffers3D = remember(nodes3D) {
        Projection3DBuffers(nodes3D.size).also { buf ->
            for (i in nodes3D.indices) {
                val n = nodes3D[i]
                buf.xs[i] = n.x
                buf.ys[i] = n.y
                buf.zs[i] = n.z
            }
        }
    }
    // Project 3D batch in-place whenever camera angles or zoom change (zero object allocations)
    val projected3DReady = remember(nodes3D, is3DMode, yawRad, pitchRad, scale, canvasSize) {
        if (!is3DMode || nodes3D.isEmpty() || canvasSize.width <= 0 || canvasSize.height <= 0) {
            false
        } else {
            EmbeddingGraphEngine.project3DBatch(
                xs = buffers3D.xs,
                ys = buffers3D.ys,
                zs = buffers3D.zs,
                count = nodes3D.size,
                yawRad = yawRad,
                pitchRad = pitchRad,
                canvasWidth = canvasSize.width.toFloat(),
                canvasHeight = canvasSize.height.toFloat(),
                scale = scale,
                outScreenX = buffers3D.screenX,
                outScreenY = buffers3D.screenY,
                outDepth = buffers3D.depth,
                outScale = buffers3D.scale
            )
            true
        }
    }

    // Spatial-grid-queried 2D viewport nodes (O(visible cells) even for 50k-200k photos)
    val viewportIndices2D = remember(
        nodes,
        spatialGrid,
        is3DMode,
        scale,
        panOffset,
        canvasSize,
        focusedUri,
        focusedNeighborUris,
        searchActive,
        searchMatchUris
    ) {
        if (is3DMode || nodes.isEmpty() || canvasSize.width <= 0 || canvasSize.height <= 0) {
            IntArray(0)
        } else {
            val w = canvasSize.width.toFloat()
            val h = canvasSize.height.toFloat()
            val cx = w * 0.5f
            val cy = h * 0.5f
            val span = (min(w, h) * 0.41f).coerceAtLeast(1f)
            val minNormX = (((-48f - panOffset.x - cx) / scale) / span).coerceIn(-1f, 1f)
            val maxNormX = (((w + 48f - panOffset.x - cx) / scale) / span).coerceIn(-1f, 1f)
            val minNormY = (((-48f - panOffset.y - cy) / scale) / span).coerceIn(-1f, 1f)
            val maxNormY = (((h + 48f - panOffset.y - cy) / scale) / span).coerceIn(-1f, 1f)
            val base = spatialGrid.queryIndices(
                minNormX = minNormX,
                maxNormX = maxNormX,
                minNormY = minNormY,
                maxNormY = maxNormY,
                maxResults = MAX_RENDERED_DOTS_2D
            )
            if (!hasFocus && !searchActive) {
                base
            } else {
                // Ensure focused/search nodes are always included even in ultra-dense galleries
                val merged = LinkedHashSet<Int>(base.size + 64)
                if (focusedUri != null) nodeIndexByUri[focusedUri]?.let { merged.add(it) }
                for (u in focusedNeighborUris) nodeIndexByUri[u]?.let { merged.add(it) }
                if (searchActive) {
                    for (u in searchMatchUris) nodeIndexByUri[u]?.let { merged.add(it) }
                }
                for (idx in base) merged.add(idx)
                val arr = IntArray(merged.size)
                var k = 0
                for (idx in merged) arr[k++] = idx
                arr
            }
        }
    }

    // Off-thread Gaussian density heatmap (2D mode only; uses cluster centroids when > 1,500 photos!)
    var renderedHeatmap by remember { mutableStateOf<RenderedConstellationHeatmap?>(null) }
    DisposableEffect(Unit) {
        onDispose {
            renderedHeatmap?.bitmap?.recycle()
            renderedHeatmap = null
        }
    }

    val heatmapSignature = remember(nodes.size, clusters.size, focusedUri, searchMatchUris, is3DMode, selectedClusterId) {
        var h = nodes.size
        h = 31 * h + clusters.size
        h = 31 * h + (focusedUri?.hashCode() ?: 0)
        h = 31 * h + searchMatchUris.hashCode()
        h = 31 * h + (selectedClusterId ?: -1)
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
        if (is3DMode || canvasSize.width <= 0 || canvasSize.height <= 0 || nodes.isEmpty()) {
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
        val span = min(captureW.toFloat(), captureH.toFloat()) * 0.41f

        val pts = ArrayList<ConstellationHeatmapPoint>()
        if (nodes.size > 1500 && !hasFocus && !searchActive && selectedClusterId == null && clusters.isNotEmpty()) {
            // 200x faster cluster-weighted heatmap for 50k+ libraries
            for (c in clusters) {
                val sx = c.centerX * span * captureScale + cx + capturePan.x
                val sy = c.centerY * span * captureScale + cy + capturePan.y
                val w = (1.2f + ln(c.memberUris.size.toFloat().coerceAtLeast(1f)) * 0.85f).coerceIn(1.2f, 5.0f)
                pts.add(ConstellationHeatmapPoint(x = sx, y = sy, weight = w))
            }
        } else {
            for (idx in viewportIndices2D) {
                val node = nodes[idx]
                val sx = node.x * span * captureScale + cx + capturePan.x
                val sy = node.y * span * captureScale + cy + capturePan.y
                val baseW = (1.1f + node.degree * 0.14f).coerceIn(1f, 2.8f)
                val w = when {
                    hasFocus -> if (node.uri in focusedNeighborUris) baseW * 1.25f else baseW * 0.14f
                    searchActive -> if (node.uri in searchMatchUris) baseW * 1.25f else baseW * 0.14f
                    else -> baseW
                }
                pts.add(ConstellationHeatmapPoint(x = sx, y = sy, weight = w))
            }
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

    // Prioritized photo thumbnails to render as Compose AsyncImages (capped at 110 for 60fps)
    val renderedPhotoNodes = remember(
        nodes,
        nodes3D,
        viewportIndices2D,
        projected3DReady,
        is3DMode,
        showClusterBubbles2D,
        yawRad,
        pitchRad,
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
        } else if (is3DMode) {
            if (!projected3DReady) {
                emptyList()
            } else {
                val w = canvasSize.width.toFloat()
                val h = canvasSize.height.toFloat()
                val margin = 56f
                val candidates = ArrayList<Int>(min(nodes3D.size, 256))
                for (i in nodes3D.indices) {
                    val sx = buffers3D.screenX[i]
                    val sy = buffers3D.screenY[i]
                    if (sx in -margin..(w + margin) && sy in -margin..(h + margin)) {
                        candidates.add(i)
                    }
                }
                candidates.sortWith(
                    compareByDescending<Int> { nodes3D[it].uri == focusedUri }
                        .thenByDescending { hasFocus && nodes3D[it].uri in focusedNeighborUris }
                        .thenByDescending { searchActive && nodes3D[it].uri in searchMatchUris }
                        .thenByDescending { buffers3D.depth[it] }
                )
                val top = candidates.take(MAX_RENDERED_THUMBNAIL_NODES)
                // Painter's algorithm: draw back-to-front
                top.sortedBy { buffers3D.depth[it] }.map { nodes3D[it] }
            }
        } else {
            val candidates = ArrayList<EmbeddingGraphNode>(viewportIndices2D.size)
            for (idx in viewportIndices2D) candidates.add(nodes[idx])
            candidates.sortedWith(
                compareByDescending<EmbeddingGraphNode> { it.uri == focusedUri }
                    .thenByDescending { hasFocus && it.uri in focusedNeighborUris }
                    .thenByDescending { searchActive && it.uri in searchMatchUris }
                    .thenByDescending { it.degree }
            ).take(MAX_RENDERED_THUMBNAIL_NODES)
        }
    }

    // Bounded edge list for Canvas drawing (never loops over 200k edges per frame)
    val drawnEdges = remember(edges, focusedUri, searchActive, searchMatchUris, is3DMode, node3DIndexByUri) {
        if (edges.isEmpty()) {
            emptyList()
        } else if (hasFocus) {
            edges.filter { it.sourceUri == focusedUri || it.targetUri == focusedUri }
                .take(MAX_RENDERED_EDGES_PER_FRAME)
        } else if (searchActive) {
            edges.filter { it.sourceUri in searchMatchUris && it.targetUri in searchMatchUris }
                .take(MAX_RENDERED_EDGES_PER_FRAME)
        } else if (is3DMode) {
            edges.asSequence()
                .filter { it.sourceUri in node3DIndexByUri && it.targetUri in node3DIndexByUri }
                .take(MAX_RENDERED_EDGES_PER_FRAME)
                .toList()
        } else {
            edges.take(MAX_RENDERED_EDGES_PER_FRAME)
        }
    }

    // Cluster cover bubbles for 2D overview mode
    val overviewClusterBubbles = remember(clusters, showClusterBubbles2D) {
        if (!showClusterBubbles2D) emptyList() else clusters.take(MAX_RENDERED_CLUSTER_BUBBLES)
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
                val currentIs3D by rememberUpdatedState(is3DMode)
                val currentShowClusterBubbles2D by rememberUpdatedState(showClusterBubbles2D)
                val currentOverviewClusterBubbles by rememberUpdatedState(overviewClusterBubbles)
                val currentRenderedPhotoNodes by rememberUpdatedState(renderedPhotoNodes)
                val currentNodes by rememberUpdatedState(nodes)
                val currentViewportIndices2D by rememberUpdatedState(viewportIndices2D)
                val currentNodes3D by rememberUpdatedState(nodes3D)
                val currentNode3DIndexByUri by rememberUpdatedState(node3DIndexByUri)
                val currentBuffers3D by rememberUpdatedState(buffers3D)
                val currentProjected3DReady by rememberUpdatedState(projected3DReady)
                val currentFocusedUri by rememberUpdatedState(focusedUri)
                val currentScale by rememberUpdatedState(scale)
                val currentPanOffset by rememberUpdatedState(panOffset)
                val currentCanvasSize by rememberUpdatedState(canvasSize)
                val currentOnTransform2D by rememberUpdatedState(onTransform2D)
                val currentOnOrbit3D by rememberUpdatedState(onOrbit3D)
                val currentOnZoom3D by rememberUpdatedState(onZoom3D)
                val currentOnDoubleTap by rememberUpdatedState(onDoubleTap)
                val currentOnTapPhoto by rememberUpdatedState(onTapPhoto)
                val currentOnTapClusterBubble by rememberUpdatedState(onTapClusterBubble)
                val currentOnTapEmpty by rememberUpdatedState(onTapEmpty)
                val dotTapRadiusPx = with(density) { 20.dp.toPx() }
                val tapPadPx = with(density) { 6.dp.toPx() }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .onSizeChanged(onCanvasSizeChanged)
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = false)
                                val touchSlop = viewConfiguration.touchSlop
                                var pastTouchSlop = false
                                var zoomAccum = 1f
                                var panAccum = Offset.Zero

                                do {
                                    val event = awaitPointerEvent()
                                    val canceled = event.changes.any { it.isConsumed }
                                    if (canceled) break

                                    val pressedCount = event.changes.count { it.pressed }
                                    val zoomChange = event.calculateZoom()
                                    val panChange = event.calculatePan()
                                    val centroid = event.calculateCentroid(useCurrent = true)

                                    if (!pastTouchSlop) {
                                        zoomAccum *= zoomChange
                                        panAccum += panChange
                                        val isMultiTouchZoom = pressedCount >= 2 && abs(1f - zoomAccum) > 0.04f
                                        if (panAccum.getDistance() > touchSlop || isMultiTouchZoom) {
                                            pastTouchSlop = true
                                        }
                                    }

                                    if (pastTouchSlop) {
                                        if (currentIs3D) {
                                            if (pressedCount >= 2 && zoomChange != 1f) {
                                                currentOnZoom3D(zoomChange)
                                            } else if (pressedCount == 1 && panChange != Offset.Zero) {
                                                currentOnOrbit3D(panChange.x, panChange.y)
                                            }
                                        } else {
                                            if (zoomChange != 1f || panChange != Offset.Zero) {
                                                currentOnTransform2D(centroid, panChange, zoomChange)
                                            }
                                        }
                                        event.changes.forEach { change ->
                                            if (change.pressed) change.consume()
                                        }
                                    }
                                } while (event.changes.any { it.pressed })
                            }
                        }
                        .pointerInput(Unit) {
                            detectTapGestures(
                                onDoubleTap = { tap ->
                                    currentOnDoubleTap(tap)
                                },
                                onTap = { tap ->
                                    val cSize = currentCanvasSize
                                    val w = cSize.width.toFloat()
                                    val h = cSize.height.toFloat()
                                    if (w <= 0f || h <= 0f) return@detectTapGestures
                                    val cx = w * 0.5f
                                    val cy = h * 0.5f
                                    val span = min(w, h) * 0.41f
                                    val sc = currentScale
                                    val pan = currentPanOffset

                                    if (currentShowClusterBubbles2D) {
                                        var bestCluster: EmbeddingCluster? = null
                                        var bestDist = Float.MAX_VALUE
                                        for (cluster in currentOverviewClusterBubbles) {
                                            val sx = cluster.centerX * span * sc + cx + pan.x
                                            val sy = cluster.centerY * span * sc + cy + pan.y
                                            val bubbleHalfPx = (34f + min(cluster.memberUris.size.toFloat(), 40f) * 0.45f) * 0.5f * densityPxPerDp
                                            val hitRadius = max(bubbleHalfPx + tapPadPx, clusterTapRadiusPx)
                                            val d = hypot(sx - tap.x, sy - tap.y)
                                            if (d <= hitRadius && d < bestDist) {
                                                bestDist = d
                                                bestCluster = cluster
                                            }
                                        }
                                        if (bestCluster != null) {
                                            currentOnTapClusterBubble(bestCluster)
                                        } else {
                                            currentOnTapEmpty()
                                        }
                                        return@detectTapGestures
                                    }

                                    if (currentIs3D) {
                                        if (!currentProjected3DReady) {
                                            currentOnTapEmpty()
                                            return@detectTapGestures
                                        }
                                        val buf = currentBuffers3D
                                        val idxMap = currentNode3DIndexByUri
                                        val focused = currentFocusedUri
                                        // Front-to-back depth-aware hit test: foreground photos win over occluded ones
                                        for (node in currentRenderedPhotoNodes.asReversed()) {
                                            val i3 = idxMap[node.uri] ?: continue
                                            val sx = buf.screenX[i3]
                                            val sy = buf.screenY[i3]
                                            val baseDp = if (node.uri == focused) 44f else 28f
                                            val cardHalfPx = (baseDp * buf.scale[i3]).coerceIn(16f, 54f) * 0.5f * densityPxPerDp
                                            val hitRadius = max(cardHalfPx + tapPadPx, tapRadiusPx * 0.85f)
                                            if (hypot(sx - tap.x, sy - tap.y) <= hitRadius) {
                                                currentOnTapPhoto(node.uri)
                                                return@detectTapGestures
                                            }
                                        }
                                        // Fallback: front-most visible 3D dot near tap
                                        var bestDotUri: String? = null
                                        var bestDepth = Float.NEGATIVE_INFINITY
                                        val n3d = currentNodes3D
                                        for (i in n3d.indices) {
                                            val d = hypot(buf.screenX[i] - tap.x, buf.screenY[i] - tap.y)
                                            if (d <= dotTapRadiusPx && buf.depth[i] > bestDepth) {
                                                bestDepth = buf.depth[i]
                                                bestDotUri = n3d[i].uri
                                            }
                                        }
                                        if (bestDotUri != null) currentOnTapPhoto(bestDotUri) else currentOnTapEmpty()
                                    } else {
                                        val zoomScale = sc.coerceIn(0.85f, 1.75f)
                                        val focused = currentFocusedUri
                                        var bestUri: String? = null
                                        var bestDist = Float.MAX_VALUE
                                        for (node in currentRenderedPhotoNodes) {
                                            val sx = node.x * span * sc + cx + pan.x
                                            val sy = node.y * span * sc + cy + pan.y
                                            val cardHalfPx = ((if (node.uri == focused) 46f else 30f) * (0.72f + 0.28f * zoomScale)) * 0.5f * densityPxPerDp
                                            val hitRadius = max(cardHalfPx + tapPadPx, tapRadiusPx)
                                            val d = hypot(sx - tap.x, sy - tap.y)
                                            if (d <= hitRadius && d < bestDist) {
                                                bestDist = d
                                                bestUri = node.uri
                                            }
                                        }
                                        if (bestUri != null) {
                                            currentOnTapPhoto(bestUri)
                                            return@detectTapGestures
                                        }
                                        // Fallback: nearest visible 2D dot near tap
                                        val allNodes = currentNodes
                                        var bestDotUri: String? = null
                                        var bestDotDist = dotTapRadiusPx
                                        for (idx in currentViewportIndices2D) {
                                            val node = allNodes[idx]
                                            val sx = node.x * span * sc + cx + pan.x
                                            val sy = node.y * span * sc + cy + pan.y
                                            val d = hypot(sx - tap.x, sy - tap.y)
                                            if (d <= bestDotDist) {
                                                bestDotDist = d
                                                bestDotUri = node.uri
                                            }
                                        }
                                        if (bestDotUri != null) currentOnTapPhoto(bestDotUri) else currentOnTapEmpty()
                                    }
                                }
                            )
                        }
                ) {
                    // Layer 1: Heatmap (2D) + Bounded Similarity Edges + Viewport/3D Dots
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val cx = size.width * 0.5f
                        val cy = size.height * 0.5f
                        val span = min(size.width, size.height) * 0.41f

                        if (!is3DMode) {
                            val hm = renderedHeatmap
                            if (hm != null && !hm.bitmap.isRecycled) {
                                val ratio = scale / hm.capturedScale.coerceAtLeast(0.01f)
                                val left = (-cx - hm.capturedPan.x) * ratio + cx + panOffset.x
                                val top = (-cy - hm.capturedPan.y) * ratio + cy + panOffset.y
                                val dst = RectF(left, top, left + size.width * ratio, top + size.height * ratio)
                                drawContext.canvas.nativeCanvas.drawBitmap(hm.bitmap, null, dst, bitmapPaint)
                            }
                        }

                        val edgeFade = when {
                            is3DMode -> 0.55f
                            hasFocus || searchActive || selectedClusterId != null -> 1f
                            else -> ((scale - 0.85f) / 0.55f).coerceIn(0f, 1f)
                        }
                        if (edgeFade > 0.03f && drawnEdges.isNotEmpty()) {
                            for (edge in drawnEdges) {
                                val startX: Float
                                val startY: Float
                                val endX: Float
                                val endY: Float
                                var depthFactor = 1f
                                if (is3DMode) {
                                    if (!projected3DReady) continue
                                    val i1 = node3DIndexByUri[edge.sourceUri] ?: continue
                                    val i2 = node3DIndexByUri[edge.targetUri] ?: continue
                                    startX = buffers3D.screenX[i1]; startY = buffers3D.screenY[i1]
                                    endX = buffers3D.screenX[i2]; endY = buffers3D.screenY[i2]
                                    depthFactor = ((buffers3D.scale[i1] + buffers3D.scale[i2]) * 0.5f).coerceIn(0.35f, 1.15f)
                                } else {
                                    val i1 = nodeIndexByUri[edge.sourceUri] ?: continue
                                    val i2 = nodeIndexByUri[edge.targetUri] ?: continue
                                    val n1 = nodes[i1]; val n2 = nodes[i2]
                                    startX = n1.x * span * scale + cx + panOffset.x
                                    startY = n1.y * span * scale + cy + panOffset.y
                                    endX = n2.x * span * scale + cx + panOffset.x
                                    endY = n2.y * span * scale + cy + panOffset.y
                                }
                                if ((startX < -80f && endX < -80f) || (startX > size.width + 80f && endX > size.width + 80f) ||
                                    (startY < -80f && endY < -80f) || (startY > size.height + 80f && endY > size.height + 80f)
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
                                    start = Offset(startX, startY),
                                    end = Offset(endX, endY),
                                    strokeWidth = if (isFocusedEdge) (1.6f + edge.similarity * 2.0f) else 1.1f
                                )
                            }
                        }

                        // Background dots (spatially culled in 2D, bounded <= 900 in 3D)
                        if (is3DMode && projected3DReady) {
                            for (i in nodes3D.indices) {
                                val sx = buffers3D.screenX[i]
                                val sy = buffers3D.screenY[i]
                                if (sx < -16f || sx > size.width + 16f || sy < -16f || sy > size.height + 16f) continue
                                val node = nodes3D[i]
                                val dimmed = (hasFocus && node.uri !in focusedNeighborUris) ||
                                    (searchActive && node.uri !in searchMatchUris)
                                val alpha = (0.28f + 0.58f * ((buffers3D.depth[i] + 1f) * 0.5f)).coerceIn(0.18f, 0.86f)
                                drawCircle(
                                    color = clusterAccentColor(node.clusterId).copy(alpha = if (dimmed) 0.12f else alpha),
                                    radius = (3.2f * buffers3D.scale[i]).coerceIn(1.8f, 6.5f),
                                    center = Offset(sx, sy)
                                )
                            }
                        } else if (!is3DMode) {
                            val dotRadius = (2.8f * scale.coerceIn(0.7f, 1.6f))
                            for (idx in viewportIndices2D) {
                                val node = nodes[idx]
                                val sx = node.x * span * scale + cx + panOffset.x
                                val sy = node.y * span * scale + cy + panOffset.y
                                if (sx < -16f || sx > size.width + 16f || sy < -16f || sy > size.height + 16f) continue
                                val dimmed = (hasFocus && node.uri !in focusedNeighborUris) ||
                                    (searchActive && node.uri !in searchMatchUris)
                                drawCircle(
                                    color = clusterAccentColor(node.clusterId).copy(alpha = if (dimmed) 0.12f else 0.55f),
                                    radius = dotRadius,
                                    center = Offset(sx, sy)
                                )
                            }
                        }
                    }

                    // Layer 2a: Overview Cluster Cover Bubbles (2D zoomed out)
                    if (showClusterBubbles2D && canvasSize.width > 0 && canvasSize.height > 0) {
                        val cx = canvasSize.width * 0.5f
                        val cy = canvasSize.height * 0.5f
                        val span = min(canvasSize.width.toFloat(), canvasSize.height.toFloat()) * 0.41f
                        for (cluster in overviewClusterBubbles) {
                            val sx = cluster.centerX * span * scale + cx + panOffset.x
                            val sy = cluster.centerY * span * scale + cy + panOffset.y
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
                        val span = min(canvasSize.width.toFloat(), canvasSize.height.toFloat()) * 0.41f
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
                                val i3 = node3DIndexByUri[node.uri] ?: continue
                                sx = buffers3D.screenX[i3]
                                sy = buffers3D.screenY[i3]
                                val baseDp = if (isFocused) 44f else 28f
                                diameterDpVal = (baseDp * buffers3D.scale[i3]).coerceIn(16f, 54f)
                                val depthAlpha = (0.38f + 0.62f * ((buffers3D.depth[i3] + 1f) * 0.5f)).coerceIn(0.32f, 1f)
                                nodeAlpha = when {
                                    hasFocus -> if (isHighlighted) 1f else 0.14f
                                    searchActive -> if (isHighlighted) 1f else 0.14f
                                    else -> depthAlpha
                                }
                            } else {
                                sx = node.x * span * scale + cx + panOffset.x
                                sy = node.y * span * scale + cy + panOffset.y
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
