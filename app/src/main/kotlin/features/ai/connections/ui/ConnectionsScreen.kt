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

private const val VISUAL_MIN_ZOOM = 0.015f
private const val VISUAL_MAX_ZOOM = 8.0f

private val HEX_UNIT_COS = FloatArray(6) { i ->
    cos((i * 60f - 30f) * (PI.toFloat() / 180f))
}
private val HEX_UNIT_SIN = FloatArray(6) { i ->
    sin((i * 60f - 30f) * (PI.toFloat() / 180f))
}

@Composable
fun ConnectionsScreen(
    media: List<MediaItem>,
    onBack: () -> Unit,
    onOpenMedia: (MediaItem, List<MediaItem>) -> Unit,
    viewModel: ConnectionsViewModel = viewModel()
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val uiState by viewModel.uiState.collectAsState()
    val displayOptions = uiState.displayOptions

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

    var camX by remember { mutableFloatStateOf(0f) }
    var camY by remember { mutableFloatStateOf(0f) }
    var camZoom by remember { mutableFloatStateOf(1f) }
    var cameraAnimJob by remember { mutableStateOf<Job?>(null) }
    var isCanvasInteracting by remember { mutableStateOf(false) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }

    fun animateCameraTo(targetX: Float, targetY: Float, targetZoom: Float, animated: Boolean = true, durationMs: Int = 280) {
        cameraAnimJob?.cancel()
        if (!animated) {
            cameraAnimJob = null
            camX = targetX
            camY = targetY
            camZoom = targetZoom
            return
        }
        val startX = camX
        val startY = camY
        val startZoom = camZoom
        cameraAnimJob = scope.launch {
            animate(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec = tween(durationMs, easing = FastOutSlowInEasing)
            ) { t, _ ->
                camX = startX + (targetX - startX) * t
                camY = startY + (targetY - startY) * t
                camZoom = startZoom + (targetZoom - startZoom) * t
            }
        }
    }

    fun fitToBounds(animated: Boolean = true) {
        val w = canvasSize.width.toFloat()
        val h = canvasSize.height.toFloat()
        if (w <= 0f || h <= 0f) return
        val b = uiState.bounds
        val targetZoom = min(
            (w * 0.84f) / b.width.coerceAtLeast(120f),
            (h * 0.76f) / b.height.coerceAtLeast(120f)
        ).coerceIn(VISUAL_MIN_ZOOM, 1.85f)
        animateCameraTo(b.centerX, b.centerY, targetZoom, animated = animated, durationMs = 300)
    }

    fun flyToNode(node: VisualGraphNode) {
        val targetZoom = camZoom.coerceIn(1.15f, 2.2f)
        animateCameraTo(node.x, node.y, targetZoom, animated = true, durationMs = 280)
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

    val nodeById = remember(uiState.nodes) {
        val map = HashMap<String, VisualGraphNode>(uiState.nodes.size * 2)
        for (n in uiState.nodes) map[n.id] = n
        map
    }
    val selectedNode = uiState.selectedNodeId?.let { nodeById[it] }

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
                        searchMatchIds = uiState.searchMatchSet,
                        displayOptions = displayOptions,
                        isInteracting = isCanvasInteracting,
                        camXProvider = { camX },
                        camYProvider = { camY },
                        camZoomProvider = { camZoom },
                        onSizeChanged = { canvasSize = it },
                        onInteractionChanged = { isCanvasInteracting = it },
                        onPanAndZoom = { dxWorld, dyWorld, zoomFactor, pivotScreen ->
                            cameraAnimJob?.cancel()
                            cameraAnimJob = null
                            val oldZoom = camZoom
                            val newZoom = (oldZoom * zoomFactor).coerceIn(VISUAL_MIN_ZOOM, VISUAL_MAX_ZOOM)
                            val cx = canvasSize.width * 0.5f
                            val cy = canvasSize.height * 0.5f
                            val pivotWorldX = camX + (pivotScreen.x - cx) / oldZoom
                            val pivotWorldY = camY + (pivotScreen.y - cy) / oldZoom
                            camZoom = newZoom
                            camX = pivotWorldX - (pivotScreen.x - cx) / newZoom - dxWorld
                            camY = pivotWorldY - (pivotScreen.y - cy) / newZoom - dyWorld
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

            // Top Chrome: Floating Search Pill Top Bar + Optional Filter Pill Row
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

                // Compact Suggested badge pill only when pending suggestions exist
                if (uiState.viewMode == VisualViewMode.GRAPH &&
                    displayOptions.showFilters &&
                    uiState.suggestedLinks.isNotEmpty() &&
                    !searchExpanded
                ) {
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
                if (displayOptions.showFilters && (availableKinds.size > 1 || uiState.availableFolders.isNotEmpty())) {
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
                    uiState.pathNodeIds.size >= 2 -> if (uiState.isExplainingPath) "Path · ${uiState.pathNodeIds.size - 1} hops · Explaining…" else "Path · ${uiState.pathNodeIds.size - 1} hops"
                    uiState.semanticSearchMatchSet.isNotEmpty() && uiState.searchQuery.isNotBlank() -> "${uiState.searchMatchIds.size} matches · ${uiState.semanticSearchMatchSet.size} AI semantic"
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
                        contentDescription = "Display & Layout",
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
                            val nextZoom = (camZoom * 1.35f).coerceIn(VISUAL_MIN_ZOOM, VISUAL_MAX_ZOOM)
                            animateCameraTo(camX, camY, nextZoom, animated = true, durationMs = 180)
                        }
                    )
                    VisualControlButton(
                        icon = Icons.Outlined.FullscreenExit,
                        contentDescription = "Zoom out",
                        onClick = {
                            val nextZoom = (camZoom / 1.35f).coerceIn(VISUAL_MIN_ZOOM, VISUAL_MAX_ZOOM)
                            animateCameraTo(camX, camY, nextZoom, animated = true, durationMs = 180)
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

            // Compact Monochrome Wireframe Mini-Map (toggleable, batched drawPoints)
            if (uiState.viewMode == VisualViewMode.GRAPH &&
                displayOptions.showMiniMap &&
                uiState.nodes.size >= 8 &&
                selectedNode == null &&
                canvasSize.width > 0 &&
                canvasSize.height > 0
            ) {
                VisualGraphMiniMap(
                    nodes = uiState.nodes,
                    bounds = uiState.bounds,
                    viewportSize = canvasSize,
                    camXProvider = { camX },
                    camYProvider = { camY },
                    camZoomProvider = { camZoom },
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

            // Bottom Selected Node Inspector Card (compact by default, expandable details)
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
                        nodeById = nodeById,
                        mediaByUri = mediaByUri,
                        neighbors = uiState.selectedNeighbors,
                        recalls = uiState.selectedRecalls,
                        scope = uiState.scope,
                        canOpen = canOpenVisualNode(node, mediaByUri, uiState.openableLocalNodeIds),
                        canEnrich = canEnrichVisualNode(node),
                        isEnriching = uiState.isEnrichingNode,
                        isPathActive = uiState.isPickingPathTarget || uiState.pathNodeIds.size >= 2,
                        isLinking = uiState.isLinkingTarget,
                        nodeInsight = uiState.selectedNodeInsight,
                        isGeneratingInsight = uiState.isGeneratingNodeInsight,
                        pathInsight = if (uiState.pathNodeIds.size >= 2) uiState.pathInsight else null,
                        isExplainingPath = uiState.pathNodeIds.size >= 2 && uiState.isExplainingPath,
                        onGenerateInsight = { viewModel.generateSelectedNodeInsight() },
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
            displayOptions = displayOptions,
            onSelectLayout = { viewModel.setLayout(it) },
            onSelectLinkFilter = { viewModel.setLinkFilter(it) },
            onUpdateDisplayOptions = { viewModel.updateDisplayOptions(it) },
            onSetDisplayOptions = { viewModel.setDisplayOptions(it) },
            onDiscover = {
                showTuneSheet = false
                viewModel.runIntelligentDiscovery()
                showSuggestionsSheet = true
            },
            onDismiss = { showTuneSheet = false }
        )
    }

    if (showSuggestionsSheet) {
        EpisodicAndSuggestionsSheet(
            nodes = uiState.nodes,
            edges = uiState.edges,
            suggestions = uiState.suggestedLinks,
            nodeById = nodeById,
            isDiscovering = uiState.isDiscoveringLinks,
            resynthesizingEpisodeId = uiState.resynthesizingEpisodeId,
            graphHealth = uiState.graphHealth,
            onRunDiscovery = { viewModel.runIntelligentDiscovery() },
            onResynthesizeEpisode = { eventId -> viewModel.resynthesizeEpisode(eventId) },
            onAccept = { link, overrideType -> viewModel.acceptSuggestion(link, overrideType) },
            onAcceptBatch = { batch -> viewModel.acceptSuggestionsBatch(batch) },
            onDismissSuggestion = { viewModel.dismissSuggestion(it) },
            onFocusNode = { nodeId ->
                showSuggestionsSheet = false
                viewModel.setViewMode(VisualViewMode.GRAPH)
                viewModel.selectNode(nodeId, flyTo = true)
            },
            onShowMessage = { msg ->
                android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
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
                        text = "Connections",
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
                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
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
    modifier: Modifier = Modifier,
    filledUnselected: Boolean = false
) {
    val containerColor = when {
        selected -> MaterialTheme.colorScheme.inverseSurface
        filledUnselected -> MaterialTheme.colorScheme.surfaceContainerHigh
        else -> Color.Transparent
    }
    val contentColor = when {
        selected -> MaterialTheme.colorScheme.inverseOnSurface
        filledUnselected -> MaterialTheme.colorScheme.onSurface
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = containerColor,
        modifier = modifier
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = contentColor,
                textAlign = TextAlign.Center,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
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

/**
 * Compact, decluttered inspector card for the selected node.
 * Shows only Header + Primary Actions by default; Scope, Links, and Related nodes stay neatly collapsed until expanded.
 */
@Composable
private fun VisualNodeChipPill(
    label: String,
    node: VisualGraphNode?,
    mediaItem: MediaItem?,
    onClick: () -> Unit,
    filledUnselected: Boolean = false
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (filledUnselected) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent,
        modifier = Modifier.height(34.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(
                start = if (node != null) 6.dp else 14.dp,
                end = 12.dp
            )
        ) {
            if (node != null) {
                VisualNodeThumbnail(
                    node = node,
                    mediaItem = mediaItem,
                    size = 22.dp,
                    shape = CircleShape,
                    iconSize = 13.dp
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                color = if (filledUnselected) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
            )
        }
    }
}

@Composable
private fun VisualNodeInspectorCard(
    node: VisualGraphNode,
    mediaItem: MediaItem?,
    nodeById: Map<String, VisualGraphNode>,
    mediaByUri: Map<String, MediaItem>,
    neighbors: List<VisualGraphNeighbor>,
    recalls: List<AssociativeRecallHit>,
    scope: VisualGraphScope,
    canOpen: Boolean,
    canEnrich: Boolean,
    isEnriching: Boolean,
    isPathActive: Boolean,
    isLinking: Boolean,
    nodeInsight: String?,
    isGeneratingInsight: Boolean,
    pathInsight: String?,
    isExplainingPath: Boolean,
    onGenerateInsight: () -> Unit,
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
    var detailsExpanded by remember(node.id) { mutableStateOf(false) }
    val hasExpandableDetails = neighbors.isNotEmpty() || recalls.isNotEmpty() || scope != VisualGraphScope.ALL

    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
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
                    Text(
                        text = "${VisualKnowledgeGraphEngine.formatNodeKindLabel(node)} · ${neighbors.size} links",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                    )
                }
                if (hasExpandableDetails) {
                    IconButton(
                        onClick = { detailsExpanded = !detailsExpanded },
                        modifier = Modifier
                            .size(32.dp)
                            .testTag("visual_inspector_expand_button")
                    ) {
                        Icon(
                            imageVector = if (detailsExpanded) Icons.Outlined.KeyboardArrowDown else Icons.Outlined.KeyboardArrowUp,
                            contentDescription = if (detailsExpanded) "Hide links" else "Show links",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                IconButton(
                    onClick = onClose,
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "Dismiss",
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            // Single Compact Action Row
            CenteredScrollablePillRow(
                rowModifier = Modifier.testTag("visual_inspector_actions_row"),
                spacing = 4.dp,
                outlinedRow = true
            ) {
                if (canOpen) {
                    VisualChoicePill(label = "Open", selected = true, onClick = onOpen)
                }
                VisualChoicePill(
                    label = if (isGeneratingInsight) "Thinking…" else "AI Insight",
                    selected = isGeneratingInsight || !nodeInsight.isNullOrBlank(),
                    onClick = { if (!isGeneratingInsight) onGenerateInsight() }
                )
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

            if (!pathInsight.isNullOrBlank() || isExplainingPath) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = if (isExplainingPath) "Analyzing connection path with AI…" else pathInsight.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
                    )
                }
            }

            if (!nodeInsight.isNullOrBlank() || isGeneratingInsight) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = if (isGeneratingInsight) "Synthesizing AI insight…" else nodeInsight.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
                    )
                }
            }

            // Collapsible Secondary Details: Scope + Connected Neighbors + Related Recalls
            AnimatedVisibility(visible = detailsExpanded && hasExpandableDetails) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FileToolScrollableChoicePillRow(
                        options = VisualGraphScope.entries,
                        selectedOption = scope,
                        labelFor = { it.label },
                        onSelect = onScopeChange
                    )

                    if (neighbors.isNotEmpty()) {
                        var showAllNeighbors by remember(node.id) { mutableStateOf(false) }
                        val visibleNeighbors = if (showAllNeighbors || neighbors.size <= 12) {
                            neighbors
                        } else {
                            neighbors.take(12)
                        }
                        CenteredScrollablePillRow(
                            rowModifier = Modifier.testTag("visual_inspector_neighbors_row"),
                            spacing = 4.dp,
                            outlinedRow = true
                        ) {
                            visibleNeighbors.forEach { nb ->
                                VisualNodeChipPill(
                                    label = nb.node.label.take(20),
                                    node = nb.node,
                                    mediaItem = mediaByUri[nb.node.id] ?: mediaByUri[nb.node.sourceUri],
                                    onClick = { onSelectNeighbor(nb) }
                                )
                            }
                            if (!showAllNeighbors && neighbors.size > 12) {
                                VisualChoicePill(
                                    label = "+${neighbors.size - 12}",
                                    selected = true,
                                    onClick = { showAllNeighbors = true }
                                )
                            }
                        }
                    }

                    if (recalls.isNotEmpty()) {
                        CenteredScrollablePillRow(
                            rowModifier = Modifier.testTag("visual_inspector_recalls_row"),
                            spacing = 6.dp,
                            outlinedRow = false
                        ) {
                            recalls.forEach { hit ->
                                val recallNode = nodeById[hit.nodeId]
                                VisualNodeChipPill(
                                    label = hit.label.take(20),
                                    node = recallNode,
                                    mediaItem = recallNode?.let { mediaByUri[it.id] ?: mediaByUri[it.sourceUri] },
                                    filledUnselected = true,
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
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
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
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                )
                FileToolScrollableChoicePillRow(
                    options = MANUAL_LINK_TYPES,
                    selectedOption = selectedType,
                    labelFor = { VisualKnowledgeGraphEngine.formatRelationLabel(it).replaceFirstChar { c -> c.uppercase() } },
                    onSelect = { selectedType = it }
                )
                FileToolTextField(
                    value = reason,
                    onValueChange = { reason = it.take(160) },
                    placeholder = {
                        Text(
                            text = "Reason (optional)",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    },
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        color = MaterialTheme.colorScheme.onSurface
                    ),
                    singleLine = false,
                    minLines = 1,
                    maxLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    VisualChoicePill(label = "Cancel", selected = false, filledUnselected = true, onClick = onDismiss)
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

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun VisualGraphTuneSheet(
    layout: VisualGraphLayout,
    linkFilter: VisualLinkFilter,
    displayOptions: VisualGraphDisplayOptions,
    onSelectLayout: (VisualGraphLayout) -> Unit,
    onSelectLinkFilter: (VisualLinkFilter) -> Unit,
    onUpdateDisplayOptions: ((VisualGraphDisplayOptions) -> VisualGraphDisplayOptions) -> Unit,
    onSetDisplayOptions: (VisualGraphDisplayOptions) -> Unit,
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
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Display",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
                VisualChoicePill(
                    label = if (displayOptions.isAllVisible) "Minimal" else "Show all",
                    selected = false,
                    filledUnselected = true,
                    onClick = {
                        onSetDisplayOptions(
                            if (displayOptions.isAllVisible) VisualGraphDisplayOptions.MINIMAL
                            else VisualGraphDisplayOptions()
                        )
                    }
                )
            }

            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Elements",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("visual_elements_toggle_row")
                    ) {
                        VisualChoicePill(
                            label = "Labels",
                            selected = displayOptions.showLabels,
                            filledUnselected = true,
                            onClick = { onUpdateDisplayOptions { it.copy(showLabels = !it.showLabels) } }
                        )
                        VisualChoicePill(
                            label = "Edges",
                            selected = displayOptions.showEdges,
                            filledUnselected = true,
                            onClick = { onUpdateDisplayOptions { it.copy(showEdges = !it.showEdges) } }
                        )
                        VisualChoicePill(
                            label = "Edge labels",
                            selected = displayOptions.showEdgeLabels,
                            filledUnselected = true,
                            onClick = { onUpdateDisplayOptions { it.copy(showEdgeLabels = !it.showEdgeLabels) } }
                        )
                        VisualChoicePill(
                            label = "Groups",
                            selected = displayOptions.showClusters,
                            filledUnselected = true,
                            onClick = { onUpdateDisplayOptions { it.copy(showClusters = !it.showClusters) } }
                        )
                        VisualChoicePill(
                            label = "Thumbnails",
                            selected = displayOptions.showThumbnails,
                            filledUnselected = true,
                            onClick = { onUpdateDisplayOptions { it.copy(showThumbnails = !it.showThumbnails) } }
                        )
                        VisualChoicePill(
                            label = "Grid",
                            selected = displayOptions.showGrid,
                            filledUnselected = true,
                            onClick = { onUpdateDisplayOptions { it.copy(showGrid = !it.showGrid) } }
                        )
                        VisualChoicePill(
                            label = "Mini-map",
                            selected = displayOptions.showMiniMap,
                            filledUnselected = true,
                            onClick = { onUpdateDisplayOptions { it.copy(showMiniMap = !it.showMiniMap) } }
                        )
                        VisualChoicePill(
                            label = "Filters",
                            selected = displayOptions.showFilters,
                            filledUnselected = true,
                            onClick = { onUpdateDisplayOptions { it.copy(showFilters = !it.showFilters) } }
                        )
                    }
                }
            }

            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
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
            }

            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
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
                    filledUnselected = true,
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
                        text = "No suggested links",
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
                                                size = 38.dp,
                                                modifier = Modifier.clickable { onFocusNode(srcNode.id) }
                                            )
                                        }
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "$srcLabel → $dstLabel",
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                softWrap = false,
                                                modifier = Modifier.clickable { onFocusNode(item.sourceId) }.basicMarquee(iterations = Int.MAX_VALUE)
                                            )
                                            Text(
                                                text = "${VisualKnowledgeGraphEngine.formatPredicateOrType(if (chosenType == item.relationType) item.predicateLabel else "", chosenType)} · $pct%",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.clickable { editingType = !editingType }
                                            )
                                        }
                                        if (dstNode != null) {
                                            VisualNodeThumbnail(
                                                node = dstNode,
                                                mediaItem = mediaByUri[dstNode.id] ?: mediaByUri[dstNode.sourceUri],
                                                size = 38.dp,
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
                                            filledUnselected = true,
                                            onClick = { onDismissSuggestion(item) }
                                        )
                                        VisualChoicePill(
                                            label = if (editingType) "Done" else "Type",
                                            selected = editingType,
                                            filledUnselected = true,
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

private val VISUAL_KIND_COUNT = GraphNodeKind.entries.size

// Strictly monochrome neutral palettes aligned with Theme.kt (pure grays, R == G == B).
internal val VISUAL_CLUSTER_PALETTE_DARK = intArrayOf(
    0xFFE2E2E2.toInt(),
    0xFFD0D0D0.toInt(),
    0xFFBEBEBE.toInt(),
    0xFFACACAC.toInt(),
    0xFF9A9A9A.toInt(),
    0xFFD8D8D8.toInt(),
    0xFFC6C6C6.toInt(),
    0xFFB4B4B4.toInt()
)

internal val VISUAL_CLUSTER_PALETTE_LIGHT = intArrayOf(
    0xFF242424.toInt(),
    0xFF383838.toInt(),
    0xFF4C4C4C.toInt(),
    0xFF606060.toInt(),
    0xFF747474.toInt(),
    0xFF2E2E2E.toInt(),
    0xFF424242.toInt(),
    0xFF565656.toInt()
)

internal fun visualKindColorArgb(kind: GraphNodeKind, isDark: Boolean): Int = if (isDark) {
    when (kind) {
        GraphNodeKind.PHOTO -> 0xFFEDEDED.toInt()
        GraphNodeKind.NOTE -> 0xFFE0E0E0.toInt()
        GraphNodeKind.PERSON -> 0xFFD4D4D4.toInt()
        GraphNodeKind.LOCATION -> 0xFFC8C8C8.toInt()
        GraphNodeKind.WEB_CLIP -> 0xFFBCBCBC.toInt()
        GraphNodeKind.FILE -> 0xFFB0B0B0.toInt()
        GraphNodeKind.CONCEPT -> 0xFFDADADA.toInt()
        GraphNodeKind.EVENT -> 0xFFC2C2C2.toInt()
        GraphNodeKind.DATE -> 0xFFA4A4A4.toInt()
        GraphNodeKind.TAG -> 0xFF989898.toInt()
        GraphNodeKind.CAMERA -> 0xFF8C8C8C.toInt()
    }
} else {
    when (kind) {
        GraphNodeKind.PHOTO -> 0xFF141414.toInt()
        GraphNodeKind.NOTE -> 0xFF202020.toInt()
        GraphNodeKind.PERSON -> 0xFF2C2C2C.toInt()
        GraphNodeKind.LOCATION -> 0xFF383838.toInt()
        GraphNodeKind.WEB_CLIP -> 0xFF444444.toInt()
        GraphNodeKind.FILE -> 0xFF505050.toInt()
        GraphNodeKind.CONCEPT -> 0xFF262626.toInt()
        GraphNodeKind.EVENT -> 0xFF3E3E3E.toInt()
        GraphNodeKind.DATE -> 0xFF585858.toInt()
        GraphNodeKind.TAG -> 0xFF626262.toInt()
        GraphNodeKind.CAMERA -> 0xFF6C6C6C.toInt()
    }
}

private fun blendArgb(baseArgb: Int, overlayArgb: Int, ratio: Float): Int {
    val inv = 1f - ratio
    val r = (((baseArgb ushr 16) and 0xFF) * inv + ((overlayArgb ushr 16) and 0xFF) * ratio).toInt()
    val g = (((baseArgb ushr 8) and 0xFF) * inv + ((overlayArgb ushr 8) and 0xFF) * ratio).toInt()
    val b = ((baseArgb and 0xFF) * inv + (overlayArgb and 0xFF) * ratio).toInt()
    return (0xFF shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)
}

private fun withArgbAlpha(argb: Int, alpha: Int): Int =
    ((alpha.coerceIn(0, 255)) shl 24) or (argb and 0x00FFFFFF)

private fun visualKindGlyph(kind: GraphNodeKind): String = when (kind) {
    GraphNodeKind.PHOTO -> "P"
    GraphNodeKind.NOTE -> "N"
    GraphNodeKind.PERSON -> "@"
    GraphNodeKind.LOCATION -> "L"
    GraphNodeKind.DATE -> "D"
    GraphNodeKind.CAMERA -> "C"
    GraphNodeKind.EVENT -> "E"
    GraphNodeKind.CONCEPT -> "✦"
    GraphNodeKind.TAG -> "#"
    GraphNodeKind.WEB_CLIP -> "W"
    GraphNodeKind.FILE -> "F"
}

private class VisualCanvasScratch {
    var gridBuf = FloatArray(1024)
    var baseEdgeBuf = FloatArray(8192)
    var similarEdgeBuf = FloatArray(2048)
    val tinyNodeByKindBuf = Array(VISUAL_KIND_COUNT) { FloatArray(512) }
    val tinyNodeByKindPos = IntArray(VISUAL_KIND_COUNT)
    val tinyHubByKindBuf = Array(VISUAL_KIND_COUNT) { FloatArray(256) }
    val tinyHubByKindPos = IntArray(VISUAL_KIND_COUNT)
    val placedLabelX = FloatArray(48)
    val placedLabelY = FloatArray(48)
    val hexPath = AndroidPath()
    val hullPath = AndroidPath()
    val edgePath = AndroidPath()
    val arrowPath = AndroidPath()
    val dstRect = RectF()

    fun ensureGridCap(needed: Int) {
        if (gridBuf.size < needed) gridBuf = FloatArray(needed.coerceAtLeast(gridBuf.size * 2))
    }

    fun ensureBaseEdgeCap(needed: Int) {
        if (baseEdgeBuf.size < needed) baseEdgeBuf = FloatArray(needed.coerceAtLeast(baseEdgeBuf.size * 2))
    }

    fun ensureSimilarEdgeCap(needed: Int) {
        if (similarEdgeBuf.size < needed) similarEdgeBuf = FloatArray(needed.coerceAtLeast(similarEdgeBuf.size * 2))
    }

    fun pushTinyNode(kindIdx: Int, x: Float, y: Float) {
        val pos = tinyNodeByKindPos[kindIdx]
        var buf = tinyNodeByKindBuf[kindIdx]
        if (pos + 2 > buf.size) {
            buf = buf.copyOf(buf.size * 2)
            tinyNodeByKindBuf[kindIdx] = buf
        }
        buf[pos] = x
        buf[pos + 1] = y
        tinyNodeByKindPos[kindIdx] = pos + 2
    }

    fun pushTinyHub(kindIdx: Int, x: Float, y: Float) {
        val pos = tinyHubByKindPos[kindIdx]
        var buf = tinyHubByKindBuf[kindIdx]
        if (pos + 2 > buf.size) {
            buf = buf.copyOf(buf.size * 2)
            tinyHubByKindBuf[kindIdx] = buf
        }
        buf[pos] = x
        buf[pos + 1] = y
        tinyHubByKindPos[kindIdx] = pos + 2
    }
}

private fun cropCircularBitmap(src: Bitmap): Bitmap {
    val size = min(src.width, src.height).coerceAtLeast(1)
    val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = AndroidCanvas(out)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    val r = size * 0.5f
    canvas.drawCircle(r, r, r, paint)
    paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
    val srcLeft = (src.width - size) / 2
    val srcTop = (src.height - size) / 2
    val srcRect = AndroidRect(srcLeft, srcTop, srcLeft + size, srcTop + size)
    val dstRect = AndroidRect(0, 0, size, size)
    canvas.drawBitmap(src, srcRect, dstRect, paint)
    if (src !== out) src.recycle()
    return out
}

@Composable
private fun VisualGraphCanvas(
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
                val fillBaseArgb = when {
                    isSelected || isOnPath || isSearchHit -> kindAccentArgb
                    node.isHub -> kindHubFillPalette[kindIdx]
                    else -> kindFillPalette[kindIdx]
                }
                val strokeBaseArgb = when {
                    isSelected -> selectedRingArgb
                    else -> kindAccentArgb
                }
                val strokeW = (if (isSelected || isOnPath) 2.4f else if (node.isHub) 2.0f else 1.5f) * densityPx

                // Subtle outer halo for selected / hub / event / bridge nodes (skipped during active pan for max FPS)
                if (!dimmed && !isInteracting) {
                    if (isSelected || isOnPath || isSearchHit) {
                        nodeFillPaint.color = withArgbAlpha(kindAccentArgb, if (isDarkTheme) 56 else 44)
                        nc.drawCircle(sx, sy, sr + 5.5f * densityPx, nodeFillPaint)
                    } else if (node.isHub) {
                        nodeFillPaint.color = withArgbAlpha(kindAccentArgb, if (isDarkTheme) 34 else 24)
                        nc.drawCircle(sx, sy, sr + 4.5f * densityPx, nodeFillPaint)
                    } else if (node.kind == GraphNodeKind.EVENT) {
                        nodeStrokePaint.color = strokeBaseArgb
                        nodeStrokePaint.alpha = 145
                        nodeStrokePaint.strokeWidth = 1.4f * densityPx
                        nc.drawCircle(sx, sy, sr + 4.0f * densityPx, nodeStrokePaint)
                    } else if (node.isBridge) {
                        nodeStrokePaint.color = strokeBaseArgb
                        nodeStrokePaint.alpha = 96
                        nodeStrokePaint.strokeWidth = 1.1f * densityPx
                        nc.drawCircle(sx, sy, sr + 4.2f * densityPx, nodeStrokePaint)
                    }
                }

                val rawPhotoBmp = if (showThumbs && node.kind == GraphNodeKind.PHOTO && !node.isHub && sr >= 7.5f * densityPx) {
                    photoThumbs[node.id]
                } else {
                    null
                }
                val photoBmp = if (rawPhotoBmp != null && !rawPhotoBmp.isRecycled) rawPhotoBmp else null

                if (photoBmp != null) {
                    dstRect.set(sx - sr, sy - sr, sx + sr, sy + sr)
                    bitmapPaint.alpha = alphaInt
                    nc.drawBitmap(photoBmp, null, dstRect, bitmapPaint)
                    nodeStrokePaint.color = strokeBaseArgb
                    nodeStrokePaint.alpha = strokeAlphaInt
                    nodeStrokePaint.strokeWidth = strokeW
                    nc.drawCircle(sx, sy, sr, nodeStrokePaint)
                } else if (node.isHub) {
                    hexPath.rewind()
                    for (k in 0 until 6) {
                        val px = sx + HEX_UNIT_COS[k] * sr
                        val py = sy + HEX_UNIT_SIN[k] * sr
                        if (k == 0) hexPath.moveTo(px, py) else hexPath.lineTo(px, py)
                    }
                    hexPath.close()
                    nodeFillPaint.color = fillBaseArgb
                    nodeFillPaint.alpha = alphaInt
                    nc.drawPath(hexPath, nodeFillPaint)
                    nodeStrokePaint.color = strokeBaseArgb
                    nodeStrokePaint.alpha = strokeAlphaInt
                    nodeStrokePaint.strokeWidth = strokeW
                    nc.drawPath(hexPath, nodeStrokePaint)
                } else {
                    nodeFillPaint.color = fillBaseArgb
                    nodeFillPaint.alpha = alphaInt
                    nc.drawCircle(sx, sy, sr, nodeFillPaint)
                    nodeStrokePaint.color = strokeBaseArgb
                    nodeStrokePaint.alpha = strokeAlphaInt
                    nodeStrokePaint.strokeWidth = strokeW
                    nc.drawCircle(sx, sy, sr, nodeStrokePaint)
                }

                if (photoBmp == null && !dimmed) {
                    if (!isInteracting && sr >= 10.5f * densityPx) {
                        nodeGlyphPaint.color = if (isSelected || isOnPath || isSearchHit) selectedGlyphArgb else kindAccentArgb
                        nodeGlyphPaint.alpha = 235
                        nodeGlyphPaint.textSize = (sr * 0.82f).coerceIn(8.5f * densityPx, 16f * densityPx)
                        nc.drawText(
                            visualKindGlyph(node.kind),
                            sx,
                            sy + nodeGlyphPaint.textSize * 0.35f,
                            nodeGlyphPaint
                        )
                    } else if (isSelected || isOnPath || isSearchHit || sr >= 5.5f * densityPx) {
                        nodeFillPaint.color = if (isSelected || isOnPath || isSearchHit) selectedGlyphArgb else kindAccentArgb
                        nodeFillPaint.alpha = if (isSelected || isOnPath || isSearchHit) 255 else 210
                        nc.drawCircle(sx, sy, (sr * 0.32f).coerceIn(2f * densityPx, 5.5f * densityPx), nodeFillPaint)
                    }
                }

                if (node.isPinned && !dimmed) {
                    val pinOff = sr * 0.72f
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

private val VISUAL_THUMB_IMAGE_EXTS = setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "gif", "bmp")
private val VISUAL_THUMB_VIDEO_EXTS = setOf("mp4", "mkv", "mov", "webm", "3gp", "avi")

@Composable
private fun VisualNodeThumbnail(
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
private fun VisualPeerNodeRow(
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
