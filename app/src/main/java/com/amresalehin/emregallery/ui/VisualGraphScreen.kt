package com.amresalehin.emregallery.ui

import android.content.Intent
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.util.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.unit.IntOffset
import com.amresalehin.emregallery.semantic.VisualGraphBounds
import com.amresalehin.emregallery.semantic.VisualGraphCluster
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DateRange
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Fullscreen
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Photo
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.FullscreenExit
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ripple
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import com.amresalehin.emregallery.AskEmreIntent
import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.pkm.AssociativeRecallHit
import com.amresalehin.emregallery.pkm.GraphNodeKind
import com.amresalehin.emregallery.pkm.GraphRelationType
import com.amresalehin.emregallery.pkm.KnowledgeUri
import com.amresalehin.emregallery.pkm.SuggestedGraphLink
import com.amresalehin.emregallery.semantic.VisualGraphEdge
import com.amresalehin.emregallery.semantic.VisualGraphLayout
import com.amresalehin.emregallery.semantic.VisualGraphNode
import com.amresalehin.emregallery.semantic.VisualGraphScope
import com.amresalehin.emregallery.semantic.VisualKnowledgeGraphEngine
import com.amresalehin.emregallery.semantic.VisualLinkFilter
import androidx.compose.ui.window.Dialog
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.File
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

private const val VISUAL_MIN_ZOOM = 0.015f
private const val VISUAL_MAX_ZOOM = 8.0f

@Composable
fun VisualGraphScreen(
    media: List<MediaItem>,
    onBack: () -> Unit,
    onOpenMedia: (MediaItem, List<MediaItem>) -> Unit,
    viewModel: VisualGraphViewModel = viewModel()
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val uiState by viewModel.uiState.collectAsState()

    var searchExpanded by remember { mutableStateOf(false) }
    var activeNoteFile by remember { mutableStateOf<File?>(null) }
    var showSuggestionsSheet by remember { mutableStateOf(false) }
    var showTuneSheet by remember { mutableStateOf(false) }

    val mediaByUri by produceState(initialValue = emptyMap<String, MediaItem>(), key1 = media) {
        value = withContext(Dispatchers.Default) {
            val map = HashMap<String, MediaItem>((media.size * 1.4f).toInt().coerceAtLeast(16))
            for (item in media) map[item.uri] = item
            map
        }
    }

    val camX = remember { Animatable(0f) }
    val camY = remember { Animatable(0f) }
    val camZoom = remember { Animatable(1f) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }

    fun fitToBounds(animated: Boolean = true) {
        val w = canvasSize.width.toFloat()
        val h = canvasSize.height.toFloat()
        if (w <= 0f || h <= 0f) return
        val b = uiState.bounds
        val targetZoom = min(
            (w * 0.84f) / b.width.coerceAtLeast(120f),
            (h * 0.76f) / b.height.coerceAtLeast(120f)
        ).coerceIn(VISUAL_MIN_ZOOM, 1.85f)
        scope.launch {
            if (animated) {
                launch { camX.animateTo(b.centerX, tween(340, easing = FastOutSlowInEasing)) }
                launch { camY.animateTo(b.centerY, tween(340, easing = FastOutSlowInEasing)) }
                launch { camZoom.animateTo(targetZoom, tween(340, easing = FastOutSlowInEasing)) }
            } else {
                camX.snapTo(b.centerX)
                camY.snapTo(b.centerY)
                camZoom.snapTo(targetZoom)
            }
        }
    }

    fun flyToNode(node: VisualGraphNode) {
        scope.launch {
            val targetZoom = camZoom.value.coerceIn(1.15f, 2.2f)
            launch { camX.animateTo(node.x, tween(320, easing = FastOutSlowInEasing)) }
            launch { camY.animateTo(node.y, tween(320, easing = FastOutSlowInEasing)) }
            launch { camZoom.animateTo(targetZoom, tween(320, easing = FastOutSlowInEasing)) }
        }
    }

    fun openNodeTarget(node: VisualGraphNode) {
        if (node.kind == GraphNodeKind.PHOTO) {
            val match = mediaByUri[node.id] ?: mediaByUri[node.sourceUri]
            if (match != null) {
                onOpenMedia(match, media)
                return
            }
        }
        val uriCandidate = node.sourceUri.ifBlank { node.id }
        val localPath = KnowledgeUri.extractLocalPath(uriCandidate)
            ?: KnowledgeUri.extractLocalPath(node.id)
        val webUrl = KnowledgeUri.extractWebUrl(uriCandidate)
            ?: KnowledgeUri.extractWebUrl(node.id)
        when {
            !localPath.isNullOrBlank() -> {
                val file = File(localPath)
                if (file.exists()) {
                    if (isInAppEditableTextFile(file)) {
                        activeNoteFile = file
                    } else {
                        runCatching {
                            val contentUri = FileProvider.getUriForFile(
                                context,
                                "${context.packageName}.fileprovider",
                                file
                            )
                            val intent = Intent(Intent.ACTION_VIEW).apply {
                                setDataAndType(contentUri, "*/*")
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            context.startActivity(intent)
                        }
                    }
                }
            }
            !webUrl.isNullOrBlank() -> {
                runCatching {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(webUrl)))
                }
            }
        }
    }

    LaunchedEffect(uiState.cameraFocus, canvasSize) {
        val req = uiState.cameraFocus ?: return@LaunchedEffect
        if (canvasSize.width <= 0 || canvasSize.height <= 0) return@LaunchedEffect
        if (req.fitAll) {
            fitToBounds(animated = true)
        } else if (req.nodeId != null) {
            val target = uiState.nodes.firstOrNull { it.id == req.nodeId }
            if (target != null) flyToNode(target)
        }
        viewModel.consumeCameraFocus()
    }

    BackHandler(enabled = searchExpanded || uiState.isLinkingTarget || uiState.isPickingPathTarget || uiState.pathNodeIds.size >= 2 || uiState.selectedNodeId != null) {
        when {
            searchExpanded -> {
                searchExpanded = false
                viewModel.updateSearchQuery("")
                focusManager.clearFocus()
            }
            uiState.isLinkingTarget || uiState.isPickingPathTarget || uiState.pathNodeIds.size >= 2 -> {
                viewModel.clearPath()
            }
            uiState.selectedNodeId != null -> {
                viewModel.selectNode(null)
            }
        }
    }

    val selectedNode = remember(uiState.selectedNodeId, uiState.nodes) {
        uiState.selectedNodeId?.let { id -> uiState.nodes.firstOrNull { it.id == id } }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            // Main Peer View: Graph / List / Timeline over the exact same scoped dataset
            if (!uiState.isLoading && uiState.nodes.isNotEmpty()) {
                when (uiState.viewMode) {
                    VisualViewMode.LIST -> VisualNodesListView(
                        displayNodes = uiState.sortedListNodes,
                        mediaByUri = mediaByUri,
                        openableLocalNodeIds = uiState.openableLocalNodeIds,
                        onFocusInGraph = { node ->
                            viewModel.setViewMode(VisualViewMode.GRAPH)
                            viewModel.selectNode(node.id, flyTo = true)
                        },
                        onOpen = { node -> openNodeTarget(node) },
                        onAsk = { node ->
                            viewModel.selectNode(node.id, flyTo = false)
                            val prompt = viewModel.buildAskEmrePromptForSelected()
                            if (!prompt.isNullOrBlank()) {
                                runCatching {
                                    context.startActivity(
                                        AskEmreIntent.create(context, initialPrompt = prompt, autoSend = false)
                                    )
                                }
                            }
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                    VisualViewMode.TIMELINE -> VisualNodesTimelineView(
                        buckets = uiState.timelineBuckets,
                        mediaByUri = mediaByUri,
                        openableLocalNodeIds = uiState.openableLocalNodeIds,
                        onFocusInGraph = { node ->
                            viewModel.setViewMode(VisualViewMode.GRAPH)
                            viewModel.selectNode(node.id, flyTo = true)
                        },
                        onOpen = { node -> openNodeTarget(node) },
                        modifier = Modifier.fillMaxSize()
                    )
                    VisualViewMode.GRAPH -> VisualGraphCanvas(
                    nodes = uiState.nodes,
                    edges = uiState.edges,
                    clusters = uiState.clusters,
                    selectedNodeId = uiState.selectedNodeId,
                    pathNodeIds = uiState.pathNodeIds,
                    searchMatchIds = remember(uiState.searchMatchIds) { uiState.searchMatchIds.toSet() },
                    showEdgeLabels = uiState.showEdgeLabels,
                    camXProvider = { camX.value },
                    camYProvider = { camY.value },
                    camZoomProvider = { camZoom.value },
                    onSizeChanged = { canvasSize = it },
                    onPanAndZoom = { dxWorld, dyWorld, zoomFactor, pivotScreen ->
                        scope.launch {
                            val oldZoom = camZoom.value
                            val newZoom = (oldZoom * zoomFactor).coerceIn(VISUAL_MIN_ZOOM, VISUAL_MAX_ZOOM)
                            val cx = canvasSize.width * 0.5f
                            val cy = canvasSize.height * 0.5f
                            val pivotWorldX = camX.value + (pivotScreen.x - cx) / oldZoom
                            val pivotWorldY = camY.value + (pivotScreen.y - cy) / oldZoom
                            val nextCamX = pivotWorldX - (pivotScreen.x - cx) / newZoom - dxWorld
                            val nextCamY = pivotWorldY - (pivotScreen.y - cy) / newZoom - dyWorld
                            camZoom.snapTo(newZoom)
                            camX.snapTo(nextCamX)
                            camY.snapTo(nextCamY)
                        }
                    },
                    onSelectNode = { nodeId ->
                        viewModel.selectNode(nodeId, flyTo = false)
                    },
                    onDoubleTapNode = { node ->
                        openNodeTarget(node)
                    },
                    onDragNode = { nodeId, newX, newY ->
                        viewModel.moveNode(nodeId, newX, newY)
                    },
                    modifier = Modifier.fillMaxSize()
                )
                }
            }

            // Loading / Empty state
            if (uiState.isLoading) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(strokeWidth = 2.5.dp)
                }
            } else if (uiState.nodes.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Layers,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(36.dp)
                        )
                        Text(
                            text = if (uiState.totalEntityCount == 0) "No graph entities yet" else "No matching nodes",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            textAlign = TextAlign.Center
                        )
                        if (uiState.enabledKinds.isNotEmpty() || uiState.selectedFolder != null) {
                            VisualChoicePill(
                                label = "Show all",
                                selected = true,
                                onClick = { viewModel.clearAllFilters() }
                            )
                        }
                    }
                }
            }

            // Top Chrome: Floating Search Pill Top Bar + Outlined Choice Pill Rows
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                VisualFloatingTopBar(
                    nodeCount = uiState.nodes.size,
                    edgeCount = uiState.edges.size,
                    searchExpanded = searchExpanded,
                    query = uiState.searchQuery,
                    matchCount = uiState.searchMatchIds.size,
                    activeIndex = uiState.activeSearchIndex,
                    onBack = {
                        if (searchExpanded) {
                            searchExpanded = false
                            viewModel.updateSearchQuery("")
                            focusManager.clearFocus()
                        } else {
                            onBack()
                        }
                    },
                    onToggleSearch = {
                        searchExpanded = !searchExpanded
                        if (!searchExpanded) {
                            viewModel.updateSearchQuery("")
                            focusManager.clearFocus()
                        }
                    },
                    onQueryChange = { viewModel.updateSearchQuery(it) },
                    onPrev = { viewModel.stepSearchMatch(-1) },
                    onNext = { viewModel.stepSearchMatch(1) },
                    onClearQuery = { viewModel.updateSearchQuery("") },
                    modifier = Modifier.padding(horizontal = 16.dp)
                )

                // Compact Suggested badge pill only when pending suggestions exist (Layout & Link filter live in Tune sheet)
                if (uiState.viewMode == VisualViewMode.GRAPH && uiState.suggestedLinks.isNotEmpty() && !searchExpanded) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Surface(
                            onClick = { showSuggestionsSheet = true },
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                            shadowElevation = 4.dp
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.AutoAwesome,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = "${uiState.suggestedLinks.size} Suggested",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }

                // Outlined Row of Choice Pills: Kind & Project/Folder Scope Filter
                val availableKinds = remember(uiState.kindCounts) {
                    GraphNodeKind.entries.filter { (uiState.kindCounts[it] ?: 0) > 0 }
                }
                if (availableKinds.size > 1 || uiState.availableFolders.isNotEmpty()) {
                    CenteredScrollablePillRow(
                        rowModifier = Modifier.testTag("visual_filter_pills_row"),
                        spacing = 4.dp,
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        outlinedRow = true
                    ) {
                        VisualChoicePill(
                            label = "All",
                            selected = uiState.enabledKinds.isEmpty() && uiState.selectedFolder == null,
                            onClick = { viewModel.clearAllFilters() }
                        )
                        availableKinds.forEach { kind ->
                            val count = uiState.kindCounts[kind] ?: 0
                            VisualChoicePill(
                                label = "${VisualKnowledgeGraphEngine.formatKindLabel(kind)} $count",
                                selected = kind in uiState.enabledKinds,
                                onClick = { viewModel.toggleKindFilter(kind) }
                            )
                        }
                        uiState.availableFolders.forEach { (folder, count) ->
                            VisualChoicePill(
                                label = "$folder $count",
                                selected = uiState.selectedFolder.equals(folder, ignoreCase = true),
                                onClick = { viewModel.selectFolder(folder) }
                            )
                        }
                    }
                }

                // Path-Finder / Status Pill
                val statusBanner = when {
                    uiState.isLinkingTarget -> "Tap another node to link"
                    uiState.isPickingPathTarget -> "Tap another node to trace path"
                    uiState.pathNodeIds.size >= 2 -> "Path · ${uiState.pathNodeIds.size - 1} hops"
                    !uiState.enrichStatusMessage.isNullOrBlank() -> uiState.enrichStatusMessage
                    else -> null
                }
                if (statusBanner != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.inverseSurface,
                            contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                            tonalElevation = 4.dp,
                            shadowElevation = 6.dp,
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable { viewModel.clearPath() }
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                            ) {
                                Text(
                                    text = statusBanner,
                                    style = MaterialTheme.typography.labelMedium,
                                    textAlign = TextAlign.Center
                                )
                                Icon(
                                    imageVector = Icons.Outlined.Close,
                                    contentDescription = "Clear",
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                        }
                    }
                }

                if (uiState.isComputingLayout || uiState.isEnrichingNode || uiState.isDiscoveringLinks) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp)
                            .height(2.dp)
                    )
                }
            }

            // Minimal Floating Right Controls (Outlined Icons Only)
            if (uiState.viewMode == VisualViewMode.GRAPH && uiState.nodes.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .padding(end = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    VisualControlButton(
                        icon = Icons.Outlined.Tune,
                        contentDescription = "Layout & Links",
                        onClick = { showTuneSheet = true }
                    )
                    VisualControlButton(
                        icon = Icons.Outlined.Star,
                        contentDescription = "Suggested Links",
                        onClick = {
                            if (uiState.suggestedLinks.isEmpty() && !uiState.isDiscoveringLinks) {
                                viewModel.runIntelligentDiscovery()
                            }
                            showSuggestionsSheet = true
                        }
                    )
                    VisualControlButton(
                        icon = Icons.Outlined.Fullscreen,
                        contentDescription = "Fit graph",
                        onClick = { fitToBounds(animated = true) }
                    )
                    VisualControlButton(
                        icon = Icons.Outlined.Add,
                        contentDescription = "Zoom in",
                        onClick = {
                            scope.launch {
                                camZoom.animateTo(
                                    (camZoom.value * 1.35f).coerceIn(VISUAL_MIN_ZOOM, VISUAL_MAX_ZOOM),
                                    tween(200)
                                )
                            }
                        }
                    )
                    VisualControlButton(
                        icon = Icons.Outlined.FullscreenExit,
                        contentDescription = "Zoom out",
                        onClick = {
                            scope.launch {
                                camZoom.animateTo(
                                    (camZoom.value / 1.35f).coerceIn(VISUAL_MIN_ZOOM, VISUAL_MAX_ZOOM),
                                    tween(200)
                                )
                            }
                        }
                    )
                    VisualControlButton(
                        icon = Icons.Outlined.Refresh,
                        contentDescription = if (uiState.pinnedCount > 0) "Reset layout & pins" else "Relayout",
                        onClick = {
                            if (uiState.pinnedCount > 0) viewModel.clearAllPins() else viewModel.relayout()
                        }
                    )
                    VisualControlButton(
                        icon = Icons.Outlined.AutoAwesome,
                        contentDescription = "Ask Graph",
                        onClick = {
                            val prompt = viewModel.buildGlobalAskEmrePrompt()
                            if (!prompt.isNullOrBlank()) {
                                runCatching {
                                    context.startActivity(
                                        AskEmreIntent.create(context, initialPrompt = prompt, autoSend = false)
                                    )
                                }
                            }
                        }
                    )
                }
            }

            // Compact Monochrome Wireframe Mini-Map (bottom-right above floating nav bar, zero recomposition)
            if (uiState.viewMode == VisualViewMode.GRAPH &&
                uiState.nodes.size >= 8 &&
                selectedNode == null &&
                canvasSize.width > 0 &&
                canvasSize.height > 0
            ) {
                VisualGraphMiniMap(
                    nodes = uiState.nodes,
                    bounds = uiState.bounds,
                    viewportSize = canvasSize,
                    camXProvider = { camX.value },
                    camYProvider = { camY.value },
                    camZoomProvider = { camZoom.value },
                    onTapFit = { fitToBounds(animated = true) },
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .navigationBarsPadding()
                        .padding(end = 16.dp, bottom = 92.dp)
                )
            }

            // Bottom Soft Gradient Scrim behind Floating Bottom Navigation Bar
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(104.dp)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Transparent,
                                MaterialTheme.colorScheme.background.copy(alpha = 0.55f),
                                MaterialTheme.colorScheme.background.copy(alpha = 0.96f)
                            )
                        )
                    )
            )

            // Bottom Selected Node Inspector Card (positioned cleanly above Floating Bottom Navigation Bar)
            AnimatedVisibility(
                visible = uiState.viewMode == VisualViewMode.GRAPH && selectedNode != null,
                enter = expandVertically(expandFrom = Alignment.Bottom) + fadeIn(),
                exit = shrinkVertically(shrinkTowards = Alignment.Bottom) + fadeOut(),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(start = 16.dp, end = 16.dp, bottom = 88.dp)
            ) {
                selectedNode?.let { node ->
                    VisualNodeInspectorCard(
                        node = node,
                        mediaItem = mediaByUri[node.id] ?: mediaByUri[node.sourceUri],
                        neighbors = uiState.selectedNeighbors,
                        recalls = uiState.selectedRecalls,
                        scope = uiState.scope,
                        canOpen = canOpenVisualNode(node, mediaByUri, uiState.openableLocalNodeIds),
                        canEnrich = canEnrichVisualNode(node),
                        isEnriching = uiState.isEnrichingNode,
                        isPathActive = uiState.isPickingPathTarget || uiState.pathNodeIds.size >= 2,
                        isLinking = uiState.isLinkingTarget,
                        onScopeChange = { viewModel.setScope(it) },
                        onToggleLink = { viewModel.startLinkFromSelected() },
                        onUnpin = { viewModel.unpinSelectedNode() },
                        onOpen = { openNodeTarget(node) },
                        onAskEmre = {
                            val prompt = viewModel.buildAskEmrePromptForSelected()
                            if (!prompt.isNullOrBlank()) {
                                runCatching {
                                    context.startActivity(
                                        AskEmreIntent.create(
                                            context = context,
                                            initialPrompt = prompt,
                                            autoSend = false
                                        )
                                    )
                                }
                            }
                        },
                        onTogglePath = {
                            if (uiState.isPickingPathTarget || uiState.pathNodeIds.size >= 2) {
                                viewModel.clearPath()
                            } else {
                                viewModel.startPathFinder()
                            }
                        },
                        onEnrich = { viewModel.enrichSelectedNode() },
                        onSelectNeighbor = { neighbor ->
                            viewModel.selectNode(neighbor.node.id, flyTo = true)
                        },
                        onSelectRecall = { recall ->
                            viewModel.selectNode(recall.nodeId, flyTo = true)
                        },
                        onClose = { viewModel.selectNode(null) }
                    )
                }
            }

            // Floating Bottom Navigation Bar matching FloatingNavigationBar & PeopleFloatingNavigationBar
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                VisualFloatingNavigationBar(
                    current = uiState.viewMode,
                    onSelect = { mode ->
                        focusManager.clearFocus()
                        viewModel.setViewMode(mode)
                    }
                )
            }
        }
    }

    activeNoteFile?.let { noteFile ->
        InAppMarkdownNoteDialog(
            file = noteFile,
            onDismiss = { activeNoteFile = null },
            onSaved = { viewModel.reloadFromStore(fitAfter = false) }
        )
    }

    val pendingTargetId = uiState.pendingLinkTargetId
    if (pendingTargetId != null && selectedNode != null) {
        val targetNode = remember(pendingTargetId, uiState.nodes) {
            uiState.nodes.firstOrNull { it.id == pendingTargetId }
        }
        if (targetNode != null) {
            VisualTypedManualLinkDialog(
                sourceNode = selectedNode,
                targetNode = targetNode,
                onDismiss = { viewModel.cancelPendingManualLink() },
                onConfirm = { relType, reason ->
                    viewModel.confirmTypedManualLink(pendingTargetId, relType, reason)
                }
            )
        }
    }

    if (showTuneSheet) {
        VisualGraphTuneSheet(
            layout = uiState.layout,
            linkFilter = uiState.linkFilter,
            onSelectLayout = { viewModel.setLayout(it) },
            onSelectLinkFilter = { viewModel.setLinkFilter(it) },
            onDiscover = {
                showTuneSheet = false
                viewModel.runIntelligentDiscovery()
                showSuggestionsSheet = true
            },
            onDismiss = { showTuneSheet = false }
        )
    }

    if (showSuggestionsSheet) {
        val nodeById = remember(uiState.nodes) { uiState.nodes.associateBy { it.id } }
        VisualSuggestedLinksSheet(
            suggestions = uiState.suggestedLinks,
            nodeById = nodeById,
            mediaByUri = mediaByUri,
            isDiscovering = uiState.isDiscoveringLinks,
            onRunDiscovery = { viewModel.runIntelligentDiscovery() },
            onAccept = { link, overrideType -> viewModel.acceptSuggestion(link, overrideType) },
            onDismissSuggestion = { viewModel.dismissSuggestion(it) },
            onFocusNode = { nodeId ->
                showSuggestionsSheet = false
                viewModel.setViewMode(VisualViewMode.GRAPH)
                viewModel.selectNode(nodeId, flyTo = true)
            },
            onClose = { showSuggestionsSheet = false }
        )
    }
}

private fun canOpenVisualNode(
    node: VisualGraphNode,
    mediaByUri: Map<String, MediaItem>,
    openableLocalNodeIds: Set<String>
): Boolean {
    if (node.kind == GraphNodeKind.PHOTO) {
        return mediaByUri.containsKey(node.id) || mediaByUri.containsKey(node.sourceUri)
    }
    if (node.id in openableLocalNodeIds) return true
    val candidate = node.sourceUri.ifBlank { node.id }
    val webUrl = KnowledgeUri.extractWebUrl(candidate) ?: KnowledgeUri.extractWebUrl(node.id)
    return !webUrl.isNullOrBlank()
}

private fun canEnrichVisualNode(node: VisualGraphNode): Boolean =
    node.kind == GraphNodeKind.NOTE ||
        node.kind == GraphNodeKind.FILE ||
        node.kind == GraphNodeKind.WEB_CLIP

@Composable
private fun VisualFloatingTopBar(
    nodeCount: Int,
    edgeCount: Int,
    searchExpanded: Boolean,
    query: String,
    matchCount: Int,
    activeIndex: Int,
    onBack: () -> Unit,
    onToggleSearch: () -> Unit,
    onQueryChange: (String) -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onClearQuery: () -> Unit,
    modifier: Modifier = Modifier
) {
    val focusRequester = remember { FocusRequester() }
    val voiceController = rememberVoiceInputController(
        onPartialResult = { partial -> onQueryChange(partial) },
        onFinalResult = { finalText -> onQueryChange(finalText) },
        onError = {}
    )
    LaunchedEffect(searchExpanded) {
        if (searchExpanded) {
            runCatching { focusRequester.requestFocus() }
        }
    }

    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 4.dp,
        shadowElevation = 8.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier = modifier
            .fillMaxWidth()
            .height(52.dp)
            .testTag("visual_floating_top_bar")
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
                    imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                    contentDescription = if (searchExpanded) "Close search" else "Back",
                    tint = MaterialTheme.colorScheme.onSurface
                )
            }

            if (searchExpanded) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 6.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    if (query.isEmpty()) {
                        Text(
                            text = "Search nodes",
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
                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                            color = MaterialTheme.colorScheme.onSurface
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { onNext() }),
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(focusRequester)
                    )
                }

                if (query.isNotEmpty() && matchCount > 0) {
                    Text(
                        text = "${activeIndex + 1}/$matchCount",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 4.dp)
                    )
                    IconButton(
                        onClick = onPrev,
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.KeyboardArrowUp,
                            contentDescription = "Previous match",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    IconButton(
                        onClick = onNext,
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.KeyboardArrowDown,
                            contentDescription = "Next match",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                IconButton(
                    onClick = voiceController.toggleListening,
                    modifier = Modifier
                        .size(38.dp)
                        .testTag("visual_search_voice_button")
                ) {
                    if (voiceController.isTranscribing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    } else {
                        Icon(
                            imageVector = EmreMicIcon,
                            contentDescription = if (voiceController.isListening) "Stop listening" else "Voice search",
                            tint = if (voiceController.isListening) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }

                if (query.isNotEmpty()) {
                    IconButton(
                        onClick = onClearQuery,
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = "Clear search",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            } else {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(16.dp))
                        .clickable(onClick = onToggleSearch)
                        .padding(horizontal = 6.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Visual",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (nodeCount > 0) {
                        Text(
                            text = "$nodeCount · $edgeCount",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                }
                IconButton(
                    onClick = onToggleSearch,
                    modifier = Modifier.size(44.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Search,
                        contentDescription = "Search",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

private fun VisualViewMode.icon(): androidx.compose.ui.graphics.vector.ImageVector = when (this) {
    VisualViewMode.GRAPH -> Icons.Outlined.Layers
    VisualViewMode.LIST -> Icons.Outlined.Description
    VisualViewMode.TIMELINE -> Icons.Outlined.Schedule
}

/**
 * Floating monochrome bottom navigation bar for Visual Screen.
 * Mirrors [FloatingNavigationBar] and [PeopleFloatingNavigationBar] dimensions, shape, border, and animation physics.
 */
@Composable
private fun VisualFloatingNavigationBar(
    current: VisualViewMode,
    onSelect: (VisualViewMode) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 6.dp,
        shadowElevation = 10.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier = modifier
            .fillMaxWidth()
            .height(64.dp)
            .testTag("visual_floating_navigation_bar")
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            VisualViewMode.entries.forEach { mode ->
                val selected = current == mode
                val interactionSource = remember { MutableInteractionSource() }
                val isPressed by interactionSource.collectIsPressedAsState()
                val pillWidth by animateDpAsState(
                    targetValue = if (selected) 52.dp else 36.dp,
                    animationSpec = snap(),
                    label = "visual_nav_pill_width"
                )
                val pillColor by animateColorAsState(
                    targetValue = if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
                    animationSpec = snap(),
                    label = "visual_nav_pill_color"
                )
                val iconTint by animateColorAsState(
                    targetValue = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                    animationSpec = snap(),
                    label = "visual_nav_icon_tint"
                )
                val scale by animateFloatAsState(
                    targetValue = if (isPressed) 0.94f else 1.0f,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessHigh
                    ),
                    label = "visual_nav_item_press"
                )

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                        }
                        .clip(RoundedCornerShape(20.dp))
                        .clickable(
                            interactionSource = interactionSource,
                            indication = ripple(bounded = true, radius = 32.dp),
                            onClick = { onSelect(mode) }
                        )
                        .padding(vertical = 4.dp)
                        .testTag("visual_nav_item_${mode.label.lowercase()}"),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = pillColor,
                            modifier = Modifier
                                .height(30.dp)
                                .width(pillWidth)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = mode.icon(),
                                    contentDescription = mode.label,
                                    tint = iconTint,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = mode.label,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun VisualChoicePill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (selected) MaterialTheme.colorScheme.inverseSurface else Color.Transparent,
        modifier = modifier.height(34.dp)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 12.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = if (selected) {
                    MaterialTheme.colorScheme.inverseOnSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun VisualControlButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.94f),
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 4.dp,
        shadowElevation = 6.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier = Modifier.size(42.dp)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
private fun VisualNodeInspectorCard(
    node: VisualGraphNode,
    mediaItem: MediaItem?,
    neighbors: List<VisualGraphNeighbor>,
    recalls: List<AssociativeRecallHit>,
    scope: VisualGraphScope,
    canOpen: Boolean,
    canEnrich: Boolean,
    isEnriching: Boolean,
    isPathActive: Boolean,
    isLinking: Boolean,
    onScopeChange: (VisualGraphScope) -> Unit,
    onToggleLink: () -> Unit,
    onUnpin: () -> Unit,
    onOpen: () -> Unit,
    onAskEmre: () -> Unit,
    onTogglePath: () -> Unit,
    onEnrich: () -> Unit,
    onSelectNeighbor: (VisualGraphNeighbor) -> Unit,
    onSelectRecall: (AssociativeRecallHit) -> Unit,
    onClose: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(26.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                VisualNodeThumbnail(
                    node = node,
                    mediaItem = mediaItem,
                    size = 44.dp
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = node.label,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val subtitle = buildString {
                        append(VisualKnowledgeGraphEngine.formatKindSingular(node.kind))
                        if (!node.folderScope.isNullOrBlank()) {
                            append(" · ")
                            append(node.folderScope)
                        }
                        append(" · ")
                        append("${neighbors.size} links")
                    }
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(
                    onClick = onClose,
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "Dismiss",
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            // Outlined Choice Pill Row: Primary Actions
            CenteredScrollablePillRow(
                rowModifier = Modifier.testTag("visual_inspector_actions_row"),
                spacing = 4.dp,
                outlinedRow = true
            ) {
                if (canOpen) {
                    VisualChoicePill(label = "Open", selected = true, onClick = onOpen)
                }
                VisualChoicePill(label = "Ask", selected = false, onClick = onAskEmre)
                VisualChoicePill(label = "Link", selected = isLinking, onClick = onToggleLink)
                VisualChoicePill(label = "Path", selected = isPathActive, onClick = onTogglePath)
                if (node.isPinned) {
                    VisualChoicePill(label = "Unpin", selected = false, onClick = onUnpin)
                }
                if (canEnrich) {
                    VisualChoicePill(
                        label = if (isEnriching) "Enriching…" else "Enrich",
                        selected = isEnriching,
                        onClick = { if (!isEnriching) onEnrich() }
                    )
                }
            }

            // Outlined Choice Pill Row: Focus Scope
            FileToolScrollableChoicePillRow(
                options = VisualGraphScope.entries,
                selectedOption = scope,
                labelFor = { it.label },
                onSelect = onScopeChange
            )

            // Expandable per-link Reasons strip showing WHY neighbors connect
            val evidencedNeighbors = remember(neighbors) {
                neighbors.filter { it.description.isNotBlank() && it.description != "Manual link" }
            }
            var showAllReasons by remember(node.id) { mutableStateOf(false) }
            if (evidencedNeighbors.isNotEmpty()) {
                Surface(
                    onClick = { if (evidencedNeighbors.size > 1) showAllReasons = !showAllReasons },
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        val shown = if (showAllReasons) evidencedNeighbors.take(5) else evidencedNeighbors.take(1)
                        shown.forEach { ev ->
                            Text(
                                text = "${VisualKnowledgeGraphEngine.formatRelationLabel(ev.relationType)} ${ev.node.label}: ${ev.description}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (evidencedNeighbors.size > 1) {
                            Text(
                                text = if (showAllReasons) "Less" else "+${evidencedNeighbors.size - 1} reasons",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }

            // Outlined Choice Pill Row: Quick-jump Neighbors (uncapped via inline expand pill)
            if (neighbors.isNotEmpty()) {
                var showAllNeighbors by remember(node.id) { mutableStateOf(false) }
                val visibleNeighbors = if (showAllNeighbors || neighbors.size <= 18) {
                    neighbors
                } else {
                    neighbors.take(18)
                }
                CenteredScrollablePillRow(
                    rowModifier = Modifier.testTag("visual_inspector_neighbors_row"),
                    spacing = 4.dp,
                    outlinedRow = true
                ) {
                    visibleNeighbors.forEach { nb ->
                        val rel = VisualKnowledgeGraphEngine.formatRelationLabel(nb.relationType)
                        VisualChoicePill(
                            label = "$rel · ${nb.node.label.take(20)}",
                            selected = false,
                            onClick = { onSelectNeighbor(nb) }
                        )
                    }
                    if (!showAllNeighbors && neighbors.size > 18) {
                        VisualChoicePill(
                            label = "+${neighbors.size - 18} more",
                            selected = true,
                            onClick = { showAllNeighbors = true }
                        )
                    }
                }
            }

            // HippoRAG 2 Spreading Activation: distinct AI associative memory recalls strip
            if (recalls.isNotEmpty()) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            modifier = Modifier.padding(start = 2.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.AutoAwesome,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = "Recalls",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        CenteredScrollablePillRow(
                            rowModifier = Modifier.testTag("visual_inspector_recalls_row"),
                            spacing = 4.dp,
                            outlinedRow = false
                        ) {
                            recalls.forEach { hit ->
                                val viaSuffix = hit.viaLabel?.take(14)?.let { " · via $it" }.orEmpty()
                                VisualChoicePill(
                                    label = "${hit.label.take(18)}$viaSuffix",
                                    selected = false,
                                    onClick = { onSelectRecall(hit) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private val MANUAL_LINK_TYPES = listOf(
    GraphRelationType.SUPPORTS,
    GraphRelationType.CONTRADICTS,
    GraphRelationType.SUPERSEDES,
    GraphRelationType.PART_OF,
    GraphRelationType.CAUSES,
    GraphRelationType.DEPENDS_ON,
    GraphRelationType.RELATES_TO
)

@Composable
private fun VisualTypedManualLinkDialog(
    sourceNode: VisualGraphNode,
    targetNode: VisualGraphNode,
    onDismiss: () -> Unit,
    onConfirm: (GraphRelationType, String) -> Unit
) {
    var selectedType by remember { mutableStateOf(GraphRelationType.SUPPORTS) }
    var reason by remember { mutableStateOf("") }

    Dialog(onDismissRequest = onDismiss) {
        Card(
            shape = RoundedCornerShape(26.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Link",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "${sourceNode.label} → ${targetNode.label}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                FileToolScrollableChoicePillRow(
                    options = MANUAL_LINK_TYPES,
                    selectedOption = selectedType,
                    labelFor = { VisualKnowledgeGraphEngine.formatRelationLabel(it).replaceFirstChar { c -> c.uppercase() } },
                    onSelect = { selectedType = it }
                )
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                    ) {
                        if (reason.isEmpty()) {
                            Text(
                                text = "Why are these connected? (optional)",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                            )
                        }
                        BasicTextField(
                            value = reason,
                            onValueChange = { reason = it.take(160) },
                            textStyle = MaterialTheme.typography.bodyMedium.copy(
                                color = MaterialTheme.colorScheme.onSurface
                            ),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.onSurface),
                            maxLines = 2,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    VisualChoicePill(label = "Cancel", selected = false, onClick = onDismiss)
                    Spacer(Modifier.width(8.dp))
                    VisualChoicePill(
                        label = "Save",
                        selected = true,
                        onClick = { onConfirm(selectedType, reason) }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VisualGraphTuneSheet(
    layout: VisualGraphLayout,
    linkFilter: VisualLinkFilter,
    onSelectLayout: (VisualGraphLayout) -> Unit,
    onSelectLinkFilter: (VisualLinkFilter) -> Unit,
    onDiscover: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                text = "Graph",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Layout",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FileToolScrollableChoicePillRow(
                    options = VisualGraphLayout.entries,
                    selectedOption = layout,
                    labelFor = { it.label },
                    onSelect = onSelectLayout
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Links",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FileToolScrollableChoicePillRow(
                    options = VisualLinkFilter.entries,
                    selectedOption = linkFilter,
                    labelFor = { it.label },
                    onSelect = onSelectLinkFilter
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp, bottom = 8.dp),
                horizontalArrangement = Arrangement.End
            ) {
                VisualChoicePill(
                    label = "Discover",
                    selected = true,
                    onClick = onDiscover
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VisualSuggestedLinksSheet(
    suggestions: List<SuggestedGraphLink>,
    nodeById: Map<String, VisualGraphNode>,
    mediaByUri: Map<String, MediaItem>,
    isDiscovering: Boolean,
    onRunDiscovery: () -> Unit,
    onAccept: (SuggestedGraphLink, GraphRelationType) -> Unit,
    onDismissSuggestion: (SuggestedGraphLink) -> Unit,
    onFocusNode: (String) -> Unit,
    onClose: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .height(520.dp)
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Suggested",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
                VisualChoicePill(
                    label = if (isDiscovering) "Scanning…" else "Discover",
                    selected = !isDiscovering,
                    onClick = { if (!isDiscovering) onRunDiscovery() }
                )
            }

            if (isDiscovering) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(2.dp))
            }

            if (suggestions.isEmpty() && !isDiscovering) {
                Box(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "No pending suggestions. Tap Discover to synthesize events and find cross-modal bridges.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            } else {
                val listState = rememberLazyListState()
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        items(suggestions, key = { "${it.sourceId}|${it.targetId}" }) { item ->
                            val srcNode = nodeById[item.sourceId]
                            val dstNode = nodeById[item.targetId]
                            val srcLabel = srcNode?.label ?: item.sourceId.substringAfterLast('/')
                            val dstLabel = dstNode?.label ?: item.targetId.substringAfterLast('/')
                            var chosenType by remember(item.sourceId, item.targetId) {
                                mutableStateOf(item.relationType)
                            }
                            var editingType by remember(item.sourceId, item.targetId) {
                                mutableStateOf(false)
                            }
                            val pct = (item.confidence * 100f).toInt().coerceIn(1, 99)

                            Card(
                                shape = RoundedCornerShape(22.dp),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        if (srcNode != null) {
                                            VisualNodeThumbnail(
                                                node = srcNode,
                                                mediaItem = mediaByUri[srcNode.id] ?: mediaByUri[srcNode.sourceUri],
                                                size = 40.dp,
                                                modifier = Modifier.clickable { onFocusNode(srcNode.id) }
                                            )
                                        }
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "$srcLabel → $dstLabel",
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.clickable { onFocusNode(item.sourceId) }
                                            )
                                            Text(
                                                text = "${VisualKnowledgeGraphEngine.formatRelationLabel(chosenType)} · $pct%",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.clickable { editingType = !editingType }
                                            )
                                        }
                                        if (dstNode != null) {
                                            VisualNodeThumbnail(
                                                node = dstNode,
                                                mediaItem = mediaByUri[dstNode.id] ?: mediaByUri[dstNode.sourceUri],
                                                size = 40.dp,
                                                modifier = Modifier.clickable { onFocusNode(dstNode.id) }
                                            )
                                        }
                                    }

                                    if (editingType) {
                                        FileToolScrollableChoicePillRow(
                                            options = MANUAL_LINK_TYPES,
                                            selectedOption = chosenType,
                                            labelFor = { VisualKnowledgeGraphEngine.formatRelationLabel(it).replaceFirstChar { c -> c.uppercase() } },
                                            onSelect = {
                                                chosenType = it
                                                editingType = false
                                            }
                                        )
                                    }

                                    if (item.reason.isNotBlank()) {
                                        Text(
                                            text = item.reason,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 3,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }

                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        VisualChoicePill(
                                            label = "Accept",
                                            selected = true,
                                            onClick = { onAccept(item, chosenType) }
                                        )
                                        VisualChoicePill(
                                            label = "Dismiss",
                                            selected = false,
                                            onClick = { onDismissSuggestion(item) }
                                        )
                                        VisualChoicePill(
                                            label = if (editingType) "Done" else "Type",
                                            selected = editingType,
                                            onClick = { editingType = !editingType }
                                        )
                                    }
                                }
                            }
                        }
                    }
                    HomeFastScrollbar(
                        listState = listState,
                        topContentPadding = 0.dp,
                        bottomContentPadding = 16.dp,
                        thumbColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                    )
                }
            }
        }
    }
}

private data class ResolvedVisualEdge(
    val edge: VisualGraphEdge,
    val src: VisualGraphNode,
    val dst: VisualGraphNode
)

@Composable
private fun VisualGraphCanvas(
    nodes: List<VisualGraphNode>,
    edges: List<VisualGraphEdge>,
    clusters: List<VisualGraphCluster>,
    selectedNodeId: String?,
    pathNodeIds: List<String>,
    searchMatchIds: Set<String>,
    showEdgeLabels: Boolean,
    camXProvider: () -> Float,
    camYProvider: () -> Float,
    camZoomProvider: () -> Float,
    onSizeChanged: (IntSize) -> Unit,
    onPanAndZoom: (dxWorld: Float, dyWorld: Float, zoomFactor: Float, pivotScreen: Offset) -> Unit,
    onSelectNode: (String?) -> Unit,
    onDoubleTapNode: (VisualGraphNode) -> Unit,
    onDragNode: (String, Float, Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val densityPx = density.density

    val latestNodes by rememberUpdatedState(nodes)
    val latestSelectedId by rememberUpdatedState(selectedNodeId)

    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    var lastTapTime by remember { mutableLongStateOf(0L) }
    var lastTapNodeId by remember { mutableStateOf<String?>(null) }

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
    val pathNodeSet = remember(pathNodeIds) { pathNodeIds.toSet() }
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
    val context = LocalContext.current
    val reusableArrowPath = remember { Path() }
    val reusableEdgePath = remember { Path() }
    val reusableHullPath = remember { Path() }
    val reusableClipPath = remember { Path() }
    val dashedEdgeEffect = remember(densityPx) {
        PathEffect.dashPathEffect(floatArrayOf(8f * densityPx, 5f * densityPx), 0f)
    }
    val dottedEdgeEffect = remember(densityPx) {
        PathEffect.dashPathEffect(floatArrayOf(2.5f * densityPx, 4.5f * densityPx), 0f)
    }
    val photoThumbs = remember { androidx.compose.runtime.mutableStateMapOf<String, ImageBitmap>() }
    val photoThumbOrder = remember { ArrayDeque<String>() }
    val photoNodes = remember(nodes) {
        nodes.filter { it.kind == GraphNodeKind.PHOTO }
    }
    @Suppress("OPT_IN_USAGE")
    LaunchedEffect(photoNodes) {
        if (photoNodes.isEmpty()) return@LaunchedEffect
        val appCtx = context.applicationContext
        val maxCachedThumbs = 240
        val decodeSem = Semaphore(4)
        snapshotFlow {
            Triple(camXProvider(), camYProvider(), camZoomProvider()) to viewportSize
        }
            .debounce(90L)
            .collectLatest { (cam, vp) ->
                val (cx, cy, zoom) = cam
                val w = vp.width.toFloat()
                val h = vp.height.toFloat()
                val halfW = if (w > 0f && zoom > 0f) (w * 0.65f) / zoom else Float.MAX_VALUE
                val halfH = if (h > 0f && zoom > 0f) (h * 0.65f) / zoom else Float.MAX_VALUE
                val candidates = photoNodes
                    .asSequence()
                    .filter { pn ->
                        !photoThumbs.containsKey(pn.id) &&
                            abs(pn.x - cx) <= halfW &&
                            abs(pn.y - cy) <= halfH
                    }
                    .sortedBy { pn ->
                        val dx = pn.x - cx
                        val dy = pn.y - cy
                        dx * dx + dy * dy
                    }
                    .take(64)
                    .toList()
                if (candidates.isEmpty()) return@collectLatest

                val decoded = withContext(Dispatchers.IO) {
                    coroutineScope {
                        candidates.map { pn ->
                            async {
                                decodeSem.withPermit {
                                    val uriStr = pn.sourceUri.ifBlank { pn.id }
                                    if (!uriStr.startsWith("content://")) return@withPermit null
                                    val bmp = runCatching {
                                        val uri = Uri.parse(uriStr)
                                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                            appCtx.contentResolver.loadThumbnail(uri, Size(96, 96), null)
                                        } else {
                                            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                                            appCtx.contentResolver.openInputStream(uri)?.use { ins ->
                                                BitmapFactory.decodeStream(ins, null, bounds)
                                            }
                                            var sample = 1
                                            val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
                                            while (maxDim / (sample * 2) >= 96) sample *= 2
                                            appCtx.contentResolver.openInputStream(uri)?.use { ins ->
                                                val opts = BitmapFactory.Options().apply {
                                                    inSampleSize = sample.coerceAtLeast(1)
                                                    inPreferredConfig = Bitmap.Config.RGB_565
                                                }
                                                BitmapFactory.decodeStream(ins, null, opts)
                                            }
                                        }
                                    }.getOrNull()
                                    bmp?.let { pn.id to it.asImageBitmap() }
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
                    while (photoThumbs.size > maxCachedThumbs && photoThumbOrder.isNotEmpty()) {
                        val oldest = photoThumbOrder.removeFirst()
                        photoThumbs.remove(oldest)
                    }
                }
            }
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

                    while (true) {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.filter { it.pressed }
                        if (pressed.isEmpty()) break
                        if (pressed.size >= 2) {
                            isMultiTouch = true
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
                                val curZoom = camZoomProvider().coerceAtLeast(VISUAL_MIN_ZOOM)
                                if (draggingSelected && hitOnDown != null && !isMultiTouch) {
                                    val w = viewportSize.width.toFloat()
                                    val h = viewportSize.height.toFloat()
                                    val wx = camXProvider() + (change.position.x - w * 0.5f) / curZoom
                                    val wy = camYProvider() + (change.position.y - h * 0.5f) / curZoom
                                    onDragNode(hitOnDown.id, wx, wy)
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

        fun worldToScreenX(wx: Float): Float = (wx - camX) * camZoom + halfW
        fun worldToScreenY(wy: Float): Float = (wy - camY) * camZoom + halfH

        drawSubtleGrid(
            camX = camX,
            camY = camY,
            camZoom = camZoom,
            dotColor = colorOutline.copy(alpha = 0.22f)
        )

        // 0. Draw Soft Translucent Community Cluster Hulls (monochrome macro-structure)
        if (clusters.isNotEmpty() && !hasPath) {
            val hullFill = colorSurfaceHigh.copy(alpha = if (hasFocus) 0.16f else 0.34f)
            val hullStroke = colorOutline.copy(alpha = if (hasFocus) 0.14f else 0.30f)
            for (ci in clusters.indices) {
                val cluster = clusters[ci]
                val pts = cluster.hullPoints
                if (pts.size < 3) continue
                var minSX = Float.POSITIVE_INFINITY
                var maxSX = Float.NEGATIVE_INFINITY
                var minSY = Float.POSITIVE_INFINITY
                var maxSY = Float.NEGATIVE_INFINITY
                for (p in pts) {
                    val px = worldToScreenX(p.first)
                    val py = worldToScreenY(p.second)
                    if (px < minSX) minSX = px
                    if (px > maxSX) maxSX = px
                    if (py < minSY) minSY = py
                    if (py > maxSY) maxSY = py
                }
                if (maxSX < -40f || minSX > w + 40f || maxSY < -40f || minSY > h + 40f) continue

                reusableHullPath.reset()
                val last = pts[pts.lastIndex]
                val first = pts[0]
                reusableHullPath.moveTo(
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
                    reusableHullPath.quadraticTo(cx, cy, mx, my)
                }
                reusableHullPath.close()
                drawPath(reusableHullPath, color = hullFill)
                drawPath(
                    reusableHullPath,
                    color = hullStroke,
                    style = Stroke(width = 1f * densityPx, pathEffect = dashedEdgeEffect)
                )
                if (camZoom >= 0.42f && (maxSX - minSX) > 76f * densityPx) {
                    val labelX = (minSX + maxSX) * 0.5f
                    val labelY = minSY + 15f * densityPx
                    val titleText = "${cluster.label.uppercase()} · ${cluster.nodeCount}"
                    drawIntoCanvas { canvas ->
                        canvas.nativeCanvas.drawText(titleText, labelX, labelY, clusterLabelPaint)
                    }
                }
            }
        }

        // 1. Draw Edges (viewport-culled + adaptive LOD stride + solid-stroke fast path when zoomed out)
        val baseEdgeAlpha = if (hasPath || hasFocus) 0.10f else 0.34f
        val baseEdgeColor = colorOutline.copy(alpha = baseEdgeAlpha)
        val similarEdgeColor = colorOnSurfaceVar.copy(alpha = if (hasPath || hasFocus) 0.12f else 0.42f)
        val baseStrokeW = (1.1f * densityPx).coerceAtMost(2.2f)
        val maxBaseEdgesBudget = if (camZoom < 0.35f) 2400 else 5000
        val edgeStep = (baseEdges.size / maxBaseEdgesBudget).coerceAtLeast(1)
        val allowDashEffects = camZoom >= 0.55f && baseEdges.size <= 6000
        val minEdgeLenPx = 2.5f * densityPx
        var edgeIdx = 0
        while (edgeIdx < baseEdges.size) {
            val re = baseEdges[edgeIdx]
            edgeIdx += edgeStep
            val x1 = worldToScreenX(re.src.x)
            val y1 = worldToScreenY(re.src.y)
            val x2 = worldToScreenX(re.dst.x)
            val y2 = worldToScreenY(re.dst.y)
            if (maxOf(x1, x2) < -40f || minOf(x1, x2) > w + 40f ||
                maxOf(y1, y2) < -40f || minOf(y1, y2) > h + 40f
            ) continue
            if (abs(x2 - x1) + abs(y2 - y1) < minEdgeLenPx) continue

            val relType = re.edge.relationType
            if (camZoom < 0.45f && baseEdges.size > 1200 &&
                (relType == GraphRelationType.CO_OCCURS || relType == GraphRelationType.TAGGED_WITH)
            ) continue
            val effect = if (!allowDashEffects) {
                null
            } else when (relType) {
                GraphRelationType.SIMILAR_TO -> dashedEdgeEffect
                GraphRelationType.CO_OCCURS,
                GraphRelationType.TAGGED_WITH,
                GraphRelationType.MENTIONS_DATE,
                GraphRelationType.APPEARS_IN -> dottedEdgeEffect
                else -> null
            }
            val edgeW = if (relType == GraphRelationType.SIMILAR_TO) {
                (baseStrokeW * (0.85f + re.edge.weight * 0.7f)).coerceAtMost(2.6f * densityPx)
            } else {
                baseStrokeW
            }
            drawLine(
                color = if (relType == GraphRelationType.SIMILAR_TO) similarEdgeColor else baseEdgeColor,
                start = Offset(x1, y1),
                end = Offset(x2, y2),
                strokeWidth = edgeW,
                cap = StrokeCap.Round,
                pathEffect = effect
            )
        }

        val focusEdgeColor = colorOnSurface.copy(alpha = 0.76f)
        for (i in highlightedEdges.indices) {
            val (re, isOnPath) = highlightedEdges[i]
            val edge = re.edge
            val src = re.src
            val dst = re.dst
            val x1 = worldToScreenX(src.x)
            val y1 = worldToScreenY(src.y)
            val x2 = worldToScreenX(dst.x)
            val y2 = worldToScreenY(dst.y)
            val dx = x2 - x1
            val dy = y2 - y1
            val dist = hypot(dx, dy).coerceAtLeast(1f)
            val invDist = 1f / dist
            val ux = dx * invDist
            val uy = dy * invDist
            val endR = (dst.radius * camZoom).coerceIn(7f, 44f) + 3f * densityPx
            val endX = x2 - ux * endR
            val endY = y2 - uy * endR

            val edgeColor = if (isOnPath) colorPrimary else focusEdgeColor
            val edgeWidth = (if (isOnPath) 2.6f else 1.8f) * densityPx
            val hlEffect = if (!isOnPath && (
                    edge.relationType == GraphRelationType.SIMILAR_TO ||
                    edge.relationType == GraphRelationType.CONTRADICTS ||
                    edge.relationType == GraphRelationType.SUPERSEDES
                )
            ) {
                dashedEdgeEffect
            } else {
                null
            }

            // Gentle quadratic Bezier curve so dense hubs and bidirectional links stay legible
            val curveOffset = (dist * 0.08f).coerceAtMost(24f * densityPx)
            val ctrlX = (x1 + endX) * 0.5f - uy * curveOffset
            val ctrlY = (y1 + endY) * 0.5f + ux * curveOffset
            reusableEdgePath.reset()
            reusableEdgePath.moveTo(x1, y1)
            reusableEdgePath.quadraticTo(ctrlX, ctrlY, endX, endY)
            drawPath(
                path = reusableEdgePath,
                color = edgeColor,
                style = Stroke(width = edgeWidth, cap = StrokeCap.Round, pathEffect = hlEffect)
            )

            val arrowLen = (if (isOnPath) 8.5f else 7f) * densityPx
            val angle = atan2(endY - ctrlY, endX - ctrlX)
            val a1 = angle - 2.65f
            val a2 = angle + 2.65f
            reusableArrowPath.reset()
            reusableArrowPath.moveTo(endX, endY)
            reusableArrowPath.lineTo(endX + cos(a1) * arrowLen, endY + sin(a1) * arrowLen)
            reusableArrowPath.lineTo(endX + cos(a2) * arrowLen, endY + sin(a2) * arrowLen)
            reusableArrowPath.close()
            drawPath(reusableArrowPath, color = edgeColor)

            if (showEdgeLabels && dist > 60f * densityPx) {
                val mx = 0.25f * x1 + 0.5f * ctrlX + 0.25f * endX
                val my = 0.25f * y1 + 0.5f * ctrlY + 0.25f * endY
                val relText = VisualKnowledgeGraphEngine.formatRelationLabel(edge.relationType)
                drawIntoCanvas { canvas ->
                    val tw = edgeLabelPaint.measureText(relText)
                    val padH = 5f * densityPx
                    val padV = 2.5f * densityPx
                    canvas.nativeCanvas.drawRoundRect(
                        mx - tw * 0.5f - padH,
                        my - edgeLabelPaint.textSize * 0.5f - padV,
                        mx + tw * 0.5f + padH,
                        my + edgeLabelPaint.textSize * 0.5f + padV,
                        6f * densityPx,
                        6f * densityPx,
                        labelBgPaint
                    )
                    canvas.nativeCanvas.drawText(
                        relText,
                        mx,
                        my + edgeLabelPaint.textSize * 0.34f,
                        edgeLabelPaint
                    )
                }
            }
        }

        // 2. Draw Nodes
        val labelCandidates = ArrayList<Triple<VisualGraphNode, Float, Float>>(64)
        for (node in nodes) {
            val sx = worldToScreenX(node.x)
            val sy = worldToScreenY(node.y)
            val sr = (node.radius * camZoom).coerceIn(1.8f * densityPx, 48f * densityPx)
            if (sx + sr < -32f || sx - sr > w + 32f || sy + sr < -32f || sy - sr > h + 32f) continue

            val isSelected = node.id == selectedNodeId
            val isOnPath = hasPath && node.id in pathNodeSet
            val isNeighbor = node.id in focusedNeighborIds
            val isSearchHit = node.id in searchMatchIds
            val dimmed = when {
                hasPath -> !isOnPath
                hasFocus -> !isNeighbor
                hasSearch -> !isSearchHit && !isSelected
                else -> false
            }
            val alpha = if (dimmed) 0.22f else 1f

            val kindAccent = when (node.kind) {
                GraphNodeKind.PERSON -> colorPrimary
                GraphNodeKind.LOCATION -> colorTertiary
                GraphNodeKind.DATE, GraphNodeKind.EVENT -> colorSecondary
                GraphNodeKind.NOTE, GraphNodeKind.CONCEPT -> colorOnSurface
                else -> colorOnSurfaceVar
            }

            val fillColor = when {
                isSelected -> colorInverseSurface
                isOnPath || isSearchHit -> colorPrimary
                node.isHub -> colorSurfaceHigh
                else -> colorSurface
            }.copy(alpha = alpha)

            val strokeColor = when {
                isSelected -> colorInverseSurface
                isOnPath || isSearchHit -> colorPrimary
                else -> kindAccent
            }.copy(alpha = if (dimmed) 0.22f else 0.85f)

            val strokeW = (if (isSelected || isOnPath || node.isHub) 2.2f else 1.4f) * densityPx

            // Concentric monochrome outer halo for episodic EVENT hubs and high-betweenness bridge nodes
            if (node.kind == GraphNodeKind.EVENT && !dimmed) {
                drawCircle(
                    color = strokeColor.copy(alpha = 0.55f),
                    radius = sr + 4.0f * densityPx,
                    center = Offset(sx, sy),
                    style = Stroke(width = 1.5f * densityPx)
                )
            } else if (node.isBridge && !dimmed) {
                drawCircle(
                    color = strokeColor.copy(alpha = 0.32f),
                    radius = sr + 4.5f * densityPx,
                    center = Offset(sx, sy),
                    style = Stroke(width = 1.1f * densityPx)
                )
            }

            val photoThumb = if (node.kind == GraphNodeKind.PHOTO && camZoom >= 0.72f && sr >= 10f * densityPx) {
                photoThumbs[node.id]
            } else {
                null
            }

            if (photoThumb != null && !node.isHub) {
                reusableClipPath.reset()
                reusableClipPath.addOval(
                    androidx.compose.ui.geometry.Rect(
                        left = sx - sr,
                        top = sy - sr,
                        right = sx + sr,
                        bottom = sy + sr
                    )
                )
                clipPath(reusableClipPath) {
                    val dstSize = (sr * 2f).toInt().coerceAtLeast(1)
                    drawImage(
                        image = photoThumb,
                        dstOffset = IntOffset((sx - sr).toInt(), (sy - sr).toInt()),
                        dstSize = IntSize(dstSize, dstSize),
                        alpha = alpha
                    )
                }
                drawCircle(
                    color = strokeColor,
                    radius = sr,
                    center = Offset(sx, sy),
                    style = Stroke(width = strokeW)
                )
            } else if (node.isHub) {
                drawHexagonNode(
                    center = Offset(sx, sy),
                    radius = sr,
                    fill = fillColor,
                    stroke = strokeColor,
                    strokeWidth = strokeW
                )
            } else {
                drawCircle(color = fillColor, radius = sr, center = Offset(sx, sy))
                drawCircle(
                    color = strokeColor,
                    radius = sr,
                    center = Offset(sx, sy),
                    style = Stroke(width = strokeW)
                )
            }

            if (photoThumb == null && (isSelected || isOnPath || isSearchHit || (!dimmed && sr >= 9f * densityPx))) {
                drawCircle(
                    color = if (isSelected || isOnPath) colorInverseOnSurface else kindAccent.copy(alpha = alpha * 0.8f),
                    radius = (sr * 0.28f).coerceIn(2f * densityPx, 6f * densityPx),
                    center = Offset(sx, sy)
                )
            }
            if (node.isPinned && !dimmed) {
                val pinOff = sr * 0.72f
                drawCircle(
                    color = colorSurface,
                    radius = 3.2f * densityPx,
                    center = Offset(sx + pinOff, sy - pinOff)
                )
                drawCircle(
                    color = colorOnSurface,
                    radius = 2.0f * densityPx,
                    center = Offset(sx + pinOff, sy - pinOff)
                )
            }

            val shouldLabel = isSelected || isOnPath || isSearchHit || isNeighbor || node.isHub || camZoom >= 0.72f
            if (shouldLabel && !dimmed) {
                labelCandidates.add(Triple(node, sx, sy + sr + 12f * densityPx))
            }
        }

        // 3. Decluttered Labels
        labelCandidates.sortWith(
            compareByDescending<Triple<VisualGraphNode, Float, Float>> { it.first.id == selectedNodeId }
                .thenByDescending { hasPath && it.first.id in pathNodeSet }
                .thenByDescending { it.first.id in searchMatchIds }
                .thenByDescending { it.first.id in focusedNeighborIds }
                .thenByDescending { it.first.isHub }
                .thenByDescending { it.first.degree }
        )
        val placedLabels = ArrayList<Pair<Float, Float>>(48)
        val minLabelDx = 78f * densityPx
        val minLabelDy = 20f * densityPx

        drawIntoCanvas { canvas ->
            for ((node, lx, ly) in labelCandidates) {
                if (placedLabels.size >= 48) break
                val isPriority = node.id == selectedNodeId || (hasPath && node.id in pathNodeSet) || node.id in searchMatchIds
                if (!isPriority) {
                    val collides = placedLabels.any { (px, py) ->
                        abs(lx - px) < minLabelDx && abs(ly - py) < minLabelDy
                    }
                    if (collides) continue
                }
                placedLabels.add(lx to ly)

                val text = if (node.label.length > 20) node.label.take(19) + "…" else node.label
                val paint = if (node.isHub || isPriority) hubLabelPaint else labelPaint
                val tw = paint.measureText(text)
                val padH = 6f * densityPx
                val padV = 3f * densityPx
                canvas.nativeCanvas.drawRoundRect(
                    lx - tw * 0.5f - padH,
                    ly - paint.textSize + 1f * densityPx - padV,
                    lx + tw * 0.5f + padH,
                    ly + 3f * densityPx + padV,
                    8f * densityPx,
                    8f * densityPx,
                    labelBgPaint
                )
                canvas.nativeCanvas.drawText(text, lx, ly, paint)
            }
        }
    }
}

private fun DrawScope.drawSubtleGrid(
    camX: Float,
    camY: Float,
    camZoom: Float,
    dotColor: Color
) {
    val worldStep = when {
        camZoom < 0.08f -> 900f
        camZoom < 0.22f -> 400f
        camZoom < 0.45f -> 180f
        camZoom < 1.1f -> 90f
        else -> 48f
    }
    val screenStep = worldStep * camZoom
    if (screenStep < 18f) return
    val halfW = size.width * 0.5f
    val halfH = size.height * 0.5f
    val startWorldX = kotlin.math.floor((camX - halfW / camZoom) / worldStep) * worldStep
    val endWorldX = camX + halfW / camZoom
    val startWorldY = kotlin.math.floor((camY - halfH / camZoom) / worldStep) * worldStep
    val endWorldY = camY + halfH / camZoom

    val cols = (((endWorldX - startWorldX) / worldStep).toInt() + 2).coerceAtLeast(1)
    val rows = (((endWorldY - startWorldY) / worldStep).toInt() + 2).coerceAtLeast(1)
    val pts = ArrayList<Offset>(cols * rows)
    var wx = startWorldX
    while (wx <= endWorldX) {
        val sx = (wx - camX) * camZoom + halfW
        var wy = startWorldY
        while (wy <= endWorldY) {
            val sy = (wy - camY) * camZoom + halfH
            pts.add(Offset(sx, sy))
            wy += worldStep
        }
        wx += worldStep
    }
    if (pts.isNotEmpty()) {
        drawPoints(
            points = pts,
            pointMode = androidx.compose.ui.graphics.PointMode.Points,
            color = dotColor,
            strokeWidth = 2.8f,
            cap = StrokeCap.Round
        )
    }
}

private fun DrawScope.drawHexagonNode(
    center: Offset,
    radius: Float,
    fill: Color,
    stroke: Color,
    strokeWidth: Float
) {
    val path = Path()
    for (i in 0 until 6) {
        val angle = (i * 60f - 30f) * (PI.toFloat() / 180f)
        val px = center.x + cos(angle) * radius
        val py = center.y + sin(angle) * radius
        if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
    }
    path.close()
    drawPath(path, color = fill)
    drawPath(path, color = stroke, style = Stroke(width = strokeWidth))
}

@Composable
private fun VisualNodesListView(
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
            verticalArrangement = Arrangement.spacedBy(12.dp)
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
private fun VisualNodesTimelineView(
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
            verticalArrangement = Arrangement.spacedBy(12.dp)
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

private val VISUAL_THUMB_IMAGE_EXTS = setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "gif", "bmp")
private val VISUAL_THUMB_VIDEO_EXTS = setOf("mp4", "mkv", "mov", "webm", "3gp", "avi")

@Composable
private fun VisualNodeThumbnail(
    node: VisualGraphNode,
    mediaItem: MediaItem?,
    size: androidx.compose.ui.unit.Dp = 44.dp,
    modifier: Modifier = Modifier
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
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)),
        modifier = modifier.size(size)
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
            Icon(
                imageVector = fallbackIcon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                modifier = Modifier.size(20.dp)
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
private fun VisualPeerNodeRow(
    node: VisualGraphNode,
    mediaItem: MediaItem?,
    canOpen: Boolean,
    onFocusInGraph: () -> Unit,
    onOpen: () -> Unit,
    onAsk: (() -> Unit)?
) {
    Card(
        shape = RoundedCornerShape(26.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(26.dp))
            .clickable(onClick = onFocusInGraph)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            VisualNodeThumbnail(
                node = node,
                mediaItem = mediaItem,
                size = 44.dp
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = node.label,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                val meta = buildString {
                    append(VisualKnowledgeGraphEngine.formatKindSingular(node.kind))
                    if (!node.folderScope.isNullOrBlank()) {
                        append(" · ")
                        append(node.folderScope)
                    }
                    append(" · ")
                    append("${node.degree} links")
                }
                Text(
                    text = meta,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (onAsk != null) {
                Surface(
                    onClick = onAsk,
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                    modifier = Modifier.height(34.dp)
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.padding(horizontal = 12.dp)
                    ) {
                        Text(
                            text = "Ask",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
            if (canOpen) {
                Surface(
                    onClick = onOpen,
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                    modifier = Modifier.height(34.dp)
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.padding(horizontal = 12.dp)
                    ) {
                        Text(
                            text = "Open",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun VisualGraphMiniMap(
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
    val sampledNodes = remember(nodes) {
        if (nodes.size <= 600) nodes
        else {
            val out = ArrayList<VisualGraphNode>(640)
            val step = (nodes.size / 500).coerceAtLeast(2)
            for (i in nodes.indices) {
                val n = nodes[i]
                if (n.isHub || i % step == 0) out.add(n)
            }
            out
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
        ) {
            val bw = bounds.width.coerceAtLeast(1f)
            val bh = bounds.height.coerceAtLeast(1f)
            val scale = minOf(size.width / bw, size.height / bh)
            val offX = (size.width - bw * scale) * 0.5f
            val offY = (size.height - bh * scale) * 0.5f

            for (i in sampledNodes.indices) {
                val n = sampledNodes[i]
                val nx = (n.x - bounds.minX) * scale + offX
                val ny = (n.y - bounds.minY) * scale + offY
                drawCircle(
                    color = if (n.isHub) hubColor else dotColor,
                    radius = if (n.isHub) 2.0f else 1.15f,
                    center = Offset(nx, ny)
                )
            }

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
