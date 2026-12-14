package com.amresalehin.emregallery.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.knowledge.MediaSimilarityGraph
import com.amresalehin.emregallery.knowledge.MediaSimilarityGraphEngine
import com.amresalehin.emregallery.semantic.MediaKnowledgeEvents
import com.amresalehin.emregallery.semantic.SemanticStoreEvents
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sqrt

@Composable
fun KnowledgeScreen(
    media: List<MediaItem>,
    onBack: () -> Unit,
    onOpenMedia: (MediaItem, List<MediaItem>) -> Unit
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val mediaByUri = remember(media) { media.associateBy { it.uri } }

    var graph by remember { mutableStateOf<MediaSimilarityGraph?>(null) }
    var isLoading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var refreshKey by remember { mutableIntStateOf(0) }
    var vectorRevision by remember { mutableIntStateOf(0) }
    var searchQuery by remember { mutableStateOf("") }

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

    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navigationBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val contentTop = statusBarTop + 68.dp

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = contentTop, bottom = navigationBarBottom + 12.dp)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            when {
                graph != null && graph!!.indexedMediaCount > 0 -> {
                    val snapshot = graph!!
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "Knowledge",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                "${snapshot.indexedMediaCount} of ${snapshot.totalMediaCount} indexed · ${snapshot.clusters.size} clusters",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (isLoading) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp
                            )
                        }
                    }
                    MediaSimilarityConstellation(
                        modifier = Modifier.weight(1f),
                        graph = snapshot,
                        mediaByUri = mediaByUri,
                        searchQuery = searchQuery,
                        onOpenMedia = onOpenMedia
                    )
                }
                isLoading -> EmptyKnowledgeState(
                    modifier = Modifier.weight(1f),
                    title = "Building your knowledge map",
                    description = "Comparing the visual and text embeddings already indexed on this device.",
                    isLoading = true,
                    onRetry = { refreshKey++ }
                )
                error != null -> EmptyKnowledgeState(
                    modifier = Modifier.weight(1f),
                    title = "Couldn't build the knowledge map",
                    description = error.orEmpty(),
                    onRetry = { refreshKey++ }
                )
                else -> EmptyKnowledgeState(
                    modifier = Modifier.weight(1f),
                    title = "No embeddings available yet",
                    description = "Run Semantic Search indexing to create visual, caption and text embeddings. Knowledge will be built from those existing indexes.",
                    onRetry = { refreshKey++ }
                )
            }
        }

        KnowledgeFloatingSearchBar(
            modifier = Modifier.align(Alignment.TopCenter),
            query = searchQuery,
            isRefreshing = isLoading,
            onQueryChange = { searchQuery = it },
            onBack = {
                keyboardController?.hide()
                focusManager.clearFocus()
                onBack()
            },
            onClearSearch = {
                searchQuery = ""
                keyboardController?.hide()
                focusManager.clearFocus()
            },
            onRefresh = {
                keyboardController?.hide()
                focusManager.clearFocus()
                refreshKey++
            },
            onSearch = {
                keyboardController?.hide()
                focusManager.clearFocus()
            }
        )
    }
}

@Composable
private fun KnowledgeFloatingSearchBar(
    modifier: Modifier = Modifier,
    query: String,
    isRefreshing: Boolean,
    onQueryChange: (String) -> Unit,
    onBack: () -> Unit,
    onClearSearch: () -> Unit,
    onRefresh: () -> Unit,
    onSearch: () -> Unit
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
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
                    modifier = Modifier.size(20.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.width(10.dp))
                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.CenterStart
                ) {
                    if (query.isEmpty()) {
                        Text(
                            text = "Search in selected cluster…",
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
                        keyboardActions = KeyboardActions(onSearch = { onSearch() }),
                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                            color = MaterialTheme.colorScheme.onSurface
                        ),
                        cursorBrush = androidx.compose.ui.graphics.SolidColor(MaterialTheme.colorScheme.primary),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (query.isNotEmpty()) {
                    IconButton(
                        onClick = onClearSearch,
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Clear search",
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                IconButton(
                    onClick = onRefresh,
                    enabled = !isRefreshing,
                    modifier = Modifier.size(40.dp)
                ) {
                    if (isRefreshing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Rebuild knowledge map",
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
    isLoading: Boolean = false,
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
            if (isLoading) {
                CircularProgressIndicator()
            } else {
                Icon(
                    imageVector = Icons.Default.Search,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(36.dp)
                )
            }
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
            if (!isLoading) {
                Spacer(Modifier.height(12.dp))
                OutlinedButton(onClick = onRetry) {
                    Text("Try again")
                }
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
    onOpenMedia: (MediaItem, List<MediaItem>) -> Unit
) {
    var selectedClusterId by remember(graph) {
        mutableIntStateOf(graph.clusters.maxByOrNull { it.size }?.id ?: -1)
    }
    var selectedUri by remember(graph) { mutableStateOf<String?>(null) }
    var scale by remember(graph) { mutableFloatStateOf(0.72f) }
    var pan by remember(graph) { mutableStateOf(Offset.Zero) }
    var graphExpanded by remember { mutableStateOf(false) }
    var drawerExpanded by remember { mutableStateOf(false) }

    val selectedCluster = graph.clusters.firstOrNull { it.id == selectedClusterId }
    val clusterMedia = remember(selectedCluster, mediaByUri, searchQuery) {
        selectedCluster?.mediaUris.orEmpty()
            .mapNotNull { mediaByUri[it] }
            .filterNot { it.isTrashed }
            .filter {
                searchQuery.isBlank() ||
                    it.name.contains(searchQuery, ignoreCase = true) ||
                    it.relativePath.contains(searchQuery, ignoreCase = true)
            }
    }

    val graphWeight = if (graphExpanded) 4f else if (drawerExpanded) 0.9f else 1.4f
    val drawerWeight = if (drawerExpanded) 4f else if (graphExpanded) 0.72f else 1.05f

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
    val nodeOutlineArgb = nodeOutlineColor.toArgb()
    val nodeByUri = remember(graph.nodes) { graph.nodes.associateBy { it.mediaUri } }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .weight(graphWeight),
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(
                1.dp,
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
            )
        ) {
            Box(Modifier.fillMaxSize()) {
                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(8.dp)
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

                    graph.clusters.forEach { cluster ->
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
                            drawContext.canvas.nativeCanvas.drawText(
                                cluster.size.toString(),
                                centerPoint.x + 10f,
                                centerPoint.y - 8f,
                                android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                                    color = nodeOutlineArgb
                                    textSize = 11.sp.toPx()
                                    typeface = android.graphics.Typeface.create(
                                        "sans-serif-medium",
                                        android.graphics.Typeface.NORMAL
                                    )
                                }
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

                    if (scale >= 0.72f) {
                        val visibleNodes = if (scale < 1.15f && selectedClusterId >= 0) {
                            graph.nodes.filter { it.clusterId == selectedClusterId }
                        } else {
                            graph.nodes
                        }
                        val visibleIds = visibleNodes.mapTo(HashSet()) { it.mediaUri }
                        graph.edges.forEach { edge ->
                            if (edge.sourceUri !in visibleIds || edge.targetUri !in visibleIds) return@forEach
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

                Surface(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(12.dp),
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.94f),
                    border = BorderStroke(
                        1.dp,
                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                    )
                ) {
                    Text(
                        "MEDIA CONSTELLATION",
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                Surface(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp),
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.96f),
                    border = BorderStroke(
                        1.dp,
                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                    )
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(
                            onClick = { scale = (scale / 1.25f).coerceAtLeast(0.35f) },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                        ) { Text("−") }
                        TextButton(
                            onClick = { scale = (scale * 1.25f).coerceAtMost(5f) },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                        ) { Text("+") }
                        TextButton(
                            onClick = {
                                graphExpanded = !graphExpanded
                                if (graphExpanded) drawerExpanded = false
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text(if (graphExpanded) "Restore" else "Expand")
                        }
                    }
                }

                Surface(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(12.dp),
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.94f),
                    border = BorderStroke(
                        1.dp,
                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                    )
                ) {
                    Text(
                        text = selectedCluster?.let {
                            "Cluster ${it.id + 1} · ${it.size} items"
                        } ?: "Select a cluster to explore",
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .weight(drawerWeight),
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
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            selectedCluster?.let { "Cluster ${it.id + 1}" } ?: "Media",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            when {
                                selectedUri != null -> "Selected item · ${clusterMedia.size} items in this cluster"
                                selectedCluster != null -> "${clusterMedia.size} items · Select a thumbnail to preview"
                                else -> "Select a cluster on the map to explore its media"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    TextButton(
                        onClick = {
                            drawerExpanded = !drawerExpanded
                            if (drawerExpanded) graphExpanded = false
                        },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text(if (drawerExpanded) "Collapse" else "Expand")
                    }
                }

                if (selectedCluster != null) {
                    if (drawerExpanded) {
                        LazyVerticalGrid(
                            columns = GridCells.Adaptive(104.dp),
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(bottom = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(clusterMedia, key = { it.uri }) { item ->
                                MediaDrawerTile(
                                    item = item,
                                    selected = item.uri == selectedUri,
                                    expanded = true,
                                    onClick = { selectedUri = item.uri }
                                )
                            }
                        }
                    } else {
                        LazyRow(
                            modifier = Modifier.weight(1f),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            contentPadding = PaddingValues(end = 4.dp)
                        ) {
                            items(clusterMedia, key = { it.uri }) { item ->
                                MediaDrawerTile(
                                    item = item,
                                    selected = item.uri == selectedUri,
                                    expanded = false,
                                    onClick = { selectedUri = item.uri }
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            if (searchQuery.isBlank()) "${clusterMedia.size} media" else "${clusterMedia.size} matches",
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        TextButton(
                            onClick = {
                                val selected = clusterMedia.firstOrNull { it.uri == selectedUri }
                                    ?: clusterMedia.firstOrNull()
                                if (selected != null) onOpenMedia(selected, clusterMedia)
                            },
                            enabled = clusterMedia.isNotEmpty(),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text("Open in gallery")
                        }
                    }
                } else {
                    Box(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            "Your indexed media will appear here, grouped by embedding similarity.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MediaDrawerTile(
    item: MediaItem,
    selected: Boolean,
    expanded: Boolean,
    onClick: () -> Unit
) {
    val width = if (expanded) 104.dp else 92.dp
    Column(
        modifier = Modifier
            .width(width)
            .clip(RoundedCornerShape(14.dp))
            .background(
                if (selected) MaterialTheme.colorScheme.secondaryContainer
                else MaterialTheme.colorScheme.surfaceContainerHigh
            )
            .clickable(onClick = onClick)
            .padding(4.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        AsyncImage(
            model = item.uri,
            contentDescription = item.name,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxWidth()
                .height(if (expanded) 82.dp else 74.dp)
                .clip(RoundedCornerShape(10.dp))
        )
        Text(
            item.name,
            modifier = Modifier.padding(horizontal = 3.dp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}
