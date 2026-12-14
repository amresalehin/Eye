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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Expand
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.UnfoldLess
import androidx.compose.material.icons.filled.UnfoldMore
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
import androidx.compose.ui.text.font.FontWeight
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
import kotlin.math.max
import kotlin.math.min

@Composable
fun KnowledgeScreen(
    media: List<MediaItem>,
    onBack: () -> Unit,
    onOpenMedia: (MediaItem, List<MediaItem>) -> Unit
) {
    val context = LocalContext.current
    val mediaByUri = remember(media) { media.associateBy { it.uri } }
    var graph by remember { mutableStateOf<MediaSimilarityGraph?>(null) }
    var isLoading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var refreshKey by remember { mutableIntStateOf(0) }
    var vectorRevision by remember { mutableIntStateOf(0) }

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
                MediaSimilarityGraphEngine.buildGraph(context.applicationContext, media, forceRefresh = vectorRevision > 0)
            }
        } catch (t: Throwable) {
            error = t.localizedMessage ?: "Unable to build the similarity map."
        } finally {
            isLoading = false
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            Column(modifier = Modifier.weight(1f)) {
                Text("Knowledge", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                val snapshot = graph
                Text(
                    text = when {
                        isLoading -> "Building your media map…"
                        snapshot == null -> "Visual and semantic similarity"
                        else -> "\${snapshot.indexedMediaCount} indexed · \${snapshot.clusters.size} clusters"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(onClick = { refreshKey++ }, enabled = !isLoading) {
                Icon(Icons.Default.Refresh, contentDescription = "Rebuild map")
            }
        }

        when {
            graph != null -> MediaSimilarityConstellation(
                graph = graph!!,
                mediaByUri = mediaByUri,
                isRefreshing = isLoading,
                onOpenMedia = onOpenMedia
            )
            isLoading -> {
                Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        CircularProgressIndicator()
                        Text("Comparing visual and text embeddings", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            error != null -> {
                EmptySimilarityState(
                    title = "Couldn't build the media map",
                    description = error.orEmpty(),
                    modifier = Modifier.weight(1f),
                    onRetry = { refreshKey++ }
                )
            }
            graph == null || graph!!.indexedMediaCount == 0 -> {
                EmptySimilarityState(
                    title = "No embeddings available yet",
                    description = "Run Semantic Search indexing to create visual, caption and text embeddings. The map will be generated from those existing indexes.",
                    modifier = Modifier.weight(1f),
                    onRetry = { refreshKey++ }
                )
            }
        }
    }
}

@Composable
private fun EmptySimilarityState(
    title: String,
    description: String,
    modifier: Modifier = Modifier,
    onRetry: () -> Unit
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(Icons.Default.Search, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(42.dp))
        Spacer(Modifier.height(14.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        Text(description, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(14.dp))
        OutlinedButton(onClick = onRetry) { Text("Try again") }
    }
}

@Composable
private fun MediaSimilarityConstellation(
    graph: MediaSimilarityGraph,
    mediaByUri: Map<String, MediaItem>,
    isRefreshing: Boolean = false,
    onOpenMedia: (MediaItem, List<MediaItem>) -> Unit
) {
    var selectedClusterId by remember(graph) { mutableIntStateOf(graph.clusters.maxByOrNull { it.size }?.id ?: -1) }
    var selectedUri by remember(graph) { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var scale by remember(graph) { mutableFloatStateOf(0.72f) }
    var pan by remember(graph) { mutableStateOf(Offset.Zero) }
    var graphExpanded by remember { mutableStateOf(false) }
    var drawerExpanded by remember { mutableStateOf(false) }

    val selectedCluster = graph.clusters.firstOrNull { it.id == selectedClusterId }
    val clusterMedia = remember(selectedCluster, mediaByUri, query) {
        selectedCluster?.mediaUris.orEmpty()
            .mapNotNull { mediaByUri[it] }
            .filterNot { it.isTrashed }
            .filter {
                query.isBlank() ||
                    it.name.contains(query, ignoreCase = true) ||
                    it.relativePath.contains(query, ignoreCase = true)
            }
    }

    val graphWeight = if (graphExpanded) 4.0f else if (drawerExpanded) 0.9f else 1.55f
    val drawerWeight = if (drawerExpanded) 4.0f else if (graphExpanded) 0.75f else 1.0f

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            "\${graph.totalMediaCount} media · \${graph.indexedMediaCount} embedded",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            IconButton(onClick = { scale = (scale / 1.25f).coerceAtLeast(0.35f) }) {
                Icon(Icons.Default.UnfoldLess, contentDescription = "Zoom out")
            }
            IconButton(onClick = { scale = (scale * 1.25f).coerceAtMost(5f) }) {
                Icon(Icons.Default.UnfoldMore, contentDescription = "Zoom in")
            }
            IconButton(onClick = { graphExpanded = !graphExpanded; if (graphExpanded) drawerExpanded = false }) {
                Icon(Icons.Default.Expand, contentDescription = "Expand graph")
            }
        }
    }

    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .weight(graphWeight)
            .clip(RoundedCornerShape(22.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .pointerInput(graph) {
                detectTransformGestures { _, panChange, zoomChange, _ ->
                    scale = (scale * zoomChange).coerceIn(0.35f, 5f)
                    pan += panChange
                }
            }
            .pointerInput(graph, scale, pan) {
                detectTapGestures { tap ->
                    fun project(x: Float, y: Float): Offset =
                        Offset(size.width / 2f + x * minOf(size.width.toFloat(), size.height.toFloat()) * 0.43f * scale + pan.x,
                               size.height / 2f + y * minOf(size.width.toFloat(), size.height.toFloat()) * 0.43f * scale + pan.y)
                    if (scale < 0.9f) {
                        graph.clusters.minByOrNull { cluster ->
                            val p = project(cluster.centerX, cluster.centerY)
                            hypot(p.x - tap.x, p.y - tap.y)
                        }?.let {
                            selectedClusterId = it.id
                            selectedUri = null
                            scale = (scale * 1.35f).coerceAtMost(1.8f)
                        }
                    } else {
                        graph.nodes.minByOrNull { node ->
                            val p = project(node.x, node.y)
                            hypot(p.x - tap.x, p.y - tap.y)
                        }?.let {
                            selectedClusterId = it.clusterId
                            selectedUri = it.mediaUri
                        }
                    }
                }
            }
    ) {
        val center = Offset(size.width / 2f + pan.x, size.height / 2f + pan.y)
        val radius = minOf(size.width.toFloat(), size.height.toFloat()) * 0.43f * scale
        fun point(x: Float, y: Float) = Offset(center.x + x * radius, center.y + y * radius)
        val colors = listOf(
            Color(0xFF6C8EF5), Color(0xFF22A699), Color(0xFFB07BEA),
            Color(0xFFE39A56), Color(0xFFDF7191), Color(0xFF65A5D2),
            Color(0xFF9AAB55), Color(0xFFB28A75)
        )
        val nodeByUri = graph.nodes.associateBy { it.mediaUri }

        graph.clusters.forEach { cluster ->
            val c = point(cluster.centerX, cluster.centerY)
            val selected = cluster.id == selectedClusterId
            val clusterRadius = (16f + kotlin.math.sqrt(cluster.size.toFloat()) * 2.4f).coerceIn(18f, 76f) * scale.coerceAtMost(1.8f)
            drawCircle(
                color = colors[cluster.id % colors.size].copy(alpha = if (selected) 0.16f else 0.075f),
                radius = clusterRadius,
                center = c
            )
            if (scale < 0.95f) {
                drawCircle(
                    color = colors[cluster.id % colors.size].copy(alpha = 0.9f),
                    radius = 5f + kotlin.math.sqrt(cluster.size.toFloat()).coerceAtMost(14f),
                    center = c
                )
                drawContext.canvas.nativeCanvas.drawText(
                    cluster.size.toString(),
                    c.x + 10f,
                    c.y - 8f,
                    android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                        color = MaterialTheme.colorScheme.onSurface.toArgb()
                        textSize = 11.sp.toPx()
                        typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
                    }
                )
            }
            if (selected) drawCircle(
                color = colors[cluster.id % colors.size],
                radius = clusterRadius + 5f,
                center = c,
                style = Stroke(width = 2f)
            )
        }

        if (scale >= 0.72f) {
            val visibleNodes = if (scale < 1.15f && selectedClusterId >= 0) {
                graph.nodes.filter { it.clusterId == selectedClusterId }
            } else graph.nodes
            val visibleIds = visibleNodes.mapTo(HashSet()) { it.mediaUri }
            graph.edges.forEach { edge ->
                if (edge.sourceUri !in visibleIds || edge.targetUri !in visibleIds) return@forEach
                val a = nodeByUri[edge.sourceUri] ?: return@forEach
                val b = nodeByUri[edge.targetUri] ?: return@forEach
                drawLine(
                    color = colors[a.clusterId % colors.size].copy(alpha = (edge.similarity * 0.27f).coerceIn(0.06f, 0.23f)),
                    start = point(a.x, a.y),
                    end = point(b.x, b.y),
                    strokeWidth = (0.7f + edge.similarity * 1.2f).coerceIn(0.7f, 2f)
                )
            }
            visibleNodes.forEach { node ->
                val p = point(node.x, node.y)
                val selected = node.mediaUri == selectedUri
                val nodeRadius = if (scale >= 1.8f) 4.2f else 2.8f
                drawCircle(
                    color = colors[node.clusterId % colors.size].copy(alpha = 0.88f),
                    radius = if (selected) nodeRadius + 2f else nodeRadius,
                    center = p
                )
                if (selected) drawCircle(
                    color = MaterialTheme.colorScheme.onSurface,
                    radius = nodeRadius + 5f,
                    center = p,
                    style = Stroke(width = 2f)
                )
            }
        }
    }

    Surface(
        modifier = Modifier.fillMaxWidth().weight(drawerWeight),
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
    ) {
        Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        selectedCluster?.let { "Cluster \${it.id + 1} · \${it.size} items" } ?: "Media",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        if (selectedUri != null) "Selected media · cluster items below" else "Select a cluster to explore its media",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = { drawerExpanded = !drawerExpanded; if (drawerExpanded) graphExpanded = false }) {
                    Icon(if (drawerExpanded) Icons.Default.Close else Icons.Default.UnfoldMore, contentDescription = "Expand media drawer")
                }
            }
            if (selectedCluster != null) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text("Filter this cluster") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    trailingIcon = {
                        if (query.isNotEmpty()) IconButton(onClick = { query = "" }) {
                            Icon(Icons.Default.Close, contentDescription = "Clear")
                        }
                    }
                )
                if (drawerExpanded) {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(92.dp),
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(clusterMedia, key = { it.uri }) { item ->
                            MediaDrawerTile(item = item, selected = item.uri == selectedUri) {
                                selectedUri = item.uri
                            }
                        }
                    }
                } else {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                        items(clusterMedia, key = { it.uri }) { item ->
                            MediaDrawerTile(item = item, selected = item.uri == selectedUri) {
                                selectedUri = item.uri
                            }
                        }
                    }
                }
                if (clusterMedia.isEmpty()) Text("No media match this filter.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(
                    onClick = {
                        val selected = clusterMedia.firstOrNull { it.uri == selectedUri } ?: clusterMedia.firstOrNull()
                        if (selected != null) onOpenMedia(selected, clusterMedia)
                    },
                    enabled = clusterMedia.isNotEmpty()
                ) { Text("Open in gallery") }
            } else {
                Text("Your indexed media will appear here, grouped by embedding similarity.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun MediaDrawerTile(
    item: MediaItem,
    selected: Boolean,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .width(88.dp)
            .clip(RoundedCornerShape(13.dp))
            .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable(onClick = onClick)
            .padding(3.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        AsyncImage(
            model = item.uri,
            contentDescription = item.name,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxWidth().height(76.dp).clip(RoundedCornerShape(10.dp))
        )
        Text(
            item.name,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}
