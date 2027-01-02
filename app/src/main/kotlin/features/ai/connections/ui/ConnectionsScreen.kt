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
                        if (uiState.enabledKinds.isNotEmpty() ||
                            uiState.selectedClusterId != null ||
                            uiState.selectedKindLabel != null ||
                            uiState.selectedFolder != null
                        ) {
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

                // Outlined Row of Choice Pills: Emergent Community Clusters, Emergent Types, Concrete Sources & Folders
                val availableConcreteKinds = remember(uiState.kindCounts) {
                    GraphNodeKind.entries.filter { it != GraphNodeKind.CONCEPT && (uiState.kindCounts[it] ?: 0) > 0 }
                }
                val hasEmergentFilters = uiState.availableClusters.size > 1 ||
                    uiState.availableKindLabels.isNotEmpty() ||
                    availableConcreteKinds.size > 1 ||
                    uiState.availableFolders.isNotEmpty()
                if (displayOptions.showFilters && hasEmergentFilters) {
                    val isAllSelected = uiState.enabledKinds.isEmpty() &&
                        uiState.selectedClusterId == null &&
                        uiState.selectedKindLabel == null &&
                        uiState.selectedFolder == null
                    CenteredScrollablePillRow(
                        rowModifier = Modifier.testTag("visual_filter_pills_row"),
                        spacing = 4.dp,
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        outlinedRow = true
                    ) {
                        VisualChoicePill(
                            label = "All",
                            selected = isAllSelected,
                            onClick = { viewModel.clearAllFilters() }
                        )
                        if (uiState.availableClusters.size > 1) {
                            uiState.availableClusters.forEach { cluster ->
                                VisualChoicePill(
                                    label = "${cluster.label} ${cluster.nodeCount}",
                                    selected = uiState.selectedClusterId == cluster.id,
                                    onClick = { viewModel.selectCluster(cluster.id) }
                                )
                            }
                        }
                        uiState.availableKindLabels.forEach { (kindLabel, count) ->
                            VisualChoicePill(
                                label = "$kindLabel $count",
                                selected = uiState.selectedKindLabel.equals(kindLabel, ignoreCase = true),
                                onClick = { viewModel.selectKindLabel(kindLabel) }
                            )
                        }
                        availableConcreteKinds.forEach { kind ->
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
            linkFilter = uiState.linkFilter,
            displayOptions = displayOptions,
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
