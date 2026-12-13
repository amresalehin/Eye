package com.amresalehin.emregallery.ui

import android.graphics.Paint
import android.graphics.Typeface
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.positionChange
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sqrt
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.knowledge.KnowledgeEdge
import com.amresalehin.emregallery.knowledge.KnowledgeEvolutionEvent
import com.amresalehin.emregallery.knowledge.KnowledgeEvolutionType
import com.amresalehin.emregallery.knowledge.KnowledgeInsight
import com.amresalehin.emregallery.knowledge.KnowledgeInsightCategory
import com.amresalehin.emregallery.knowledge.KnowledgeMemoryDynamics
import com.amresalehin.emregallery.knowledge.KnowledgeNode
import com.amresalehin.emregallery.knowledge.KnowledgeNodeType
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

@OptIn(ExperimentalMaterial3Api::class)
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
    var showAddNoteDialog by remember { mutableStateOf(false) }
    var showConstellationScreen by remember { mutableStateOf(false) }
    var showInsightsScreen by remember { mutableStateOf(false) }
    var showTimelineScreen by remember { mutableStateOf(false) }
    var showPeoplePlacesScreen by remember { mutableStateOf(false) }
    var showNotesScreen by remember { mutableStateOf(false) }

    val lightAppearance = MaterialTheme.colorScheme.background.luminance() > 0.5f
    val pageBackground = if (lightAppearance) Color(0xFFF7F7F7) else MaterialTheme.colorScheme.background
    val cardBackground = if (lightAppearance) Color.White else MaterialTheme.colorScheme.surfaceContainer
    val cardBorder = BorderStroke(
        1.dp,
        if (lightAppearance) Color(0xFFE5E7EB) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
    )

    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val statusMsg = uiState.consolidationStatus ?: uiState.statusMessage
    val synthesisInsights = remember(uiState.insights) {
        uiState.insights.filter {
            it.category == KnowledgeInsightCategory.AI_SYNTHESIS ||
                (it.isPinned && it.category != KnowledgeInsightCategory.NOTE)
        }
    }
    val overviewReady = uiState.hasLoadedInitialSnapshot || uiState.cachedOverview != null
    val cached = uiState.cachedOverview
    val constellationNodeCount = if (uiState.hasLoadedInitialSnapshot) uiState.constellationNodes.size else (cached?.constellationNodeCount ?: 0)
    val constellationEdgeCount = if (uiState.hasLoadedInitialSnapshot) uiState.constellationEdges.size else (cached?.constellationEdgeCount ?: 0)
    val conceptCount = if (uiState.hasLoadedInitialSnapshot) uiState.summary.conceptCount else (cached?.conceptCount ?: 0)
    val synthesisCount = if (uiState.hasLoadedInitialSnapshot) synthesisInsights.size else (cached?.synthesisCount ?: 0)
    val episodeCount = if (uiState.hasLoadedInitialSnapshot) uiState.summary.episodeCount else (cached?.episodeCount ?: 0)
    val eventCount = if (uiState.hasLoadedInitialSnapshot) uiState.evolutionEvents.size else (cached?.eventCount ?: 0)
    val peopleCount = if (uiState.hasLoadedInitialSnapshot) uiState.summary.personCount else (cached?.peopleCount ?: 0)
    val placeCount = if (uiState.hasLoadedInitialSnapshot) uiState.summary.placeCount else (cached?.placeCount ?: 0)
    val noteCount = if (uiState.hasLoadedInitialSnapshot) uiState.summary.noteCount else (cached?.noteCount ?: 0)
    val effectiveAiConfigured = if (uiState.hasLoadedInitialSnapshot) uiState.aiConfigured else (cached?.aiConfigured ?: uiState.aiConfigured)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(pageBackground)
    ) {
        // Main Content scrolling seamlessly beneath the wide floating top search bar
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = statusBarTop + 68.dp,
                bottom = navBarBottom + 24.dp
            ),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
                val recall = uiState.recallResult
                if (uiState.searchQuery.isNotBlank() && recall != null) {
                    if (recall.activatedConcepts.isEmpty() && recall.activatedMedia.isEmpty()) {
                        item {
                            EmptyKnowledgeCard(
                                title = "No matches",
                                cardBackground = cardBackground,
                                cardBorder = cardBorder
                            )
                        }
                    } else {
                        if (recall.activatedConcepts.isNotEmpty()) {
                            item {
                                Text(
                                    text = "Concepts",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 4.dp)
                                )
                            }
                            items(recall.activatedConcepts, key = { it.node.id }) { hit ->
                                KnowledgeNodeRowCard(
                                    node = hit.node,
                                    subtitleOverride = hit.reason,
                                    cardBackground = cardBackground,
                                    cardBorder = cardBorder,
                                    onClick = { viewModel.inspectNode(hit.node.id) }
                                )
                            }
                        }
                        val matchedMediaItems = recall.activatedMedia.mapNotNull { mediaByUri[it.node.canonicalKey] }
                        if (matchedMediaItems.isNotEmpty()) {
                            item {
                                Text(
                                    text = "Memories (${matchedMediaItems.size})",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                                )
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    items(matchedMediaItems, key = { it.uri }) { item ->
                                        AsyncImage(
                                            model = item.uri,
                                            contentDescription = item.name,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier
                                                .size(96.dp)
                                                .clip(RoundedCornerShape(14.dp))
                                                .clickable {
                                                    KnowledgeEvidenceHighlightBus.clear()
                                                    onOpenMedia(item, matchedMediaItems)
                                                }
                                        )
                                    }
                                }
                            }
                        }
                    }
                } else if (overviewReady) {
                    // Constellation Entry Card -> opens dedicated full-screen ConstellationScreen
                    item(key = "constellation_card") {
                        KnowledgeConstellationEntryCard(
                            nodeCount = constellationNodeCount,
                            edgeCount = constellationEdgeCount,
                            cardBackground = cardBackground,
                            cardBorder = cardBorder,
                            onClick = { showConstellationScreen = true }
                        )
                    }

                    // 1. Unified Insights (Concepts + AI Synthesis)
                    if (conceptCount > 0 || synthesisCount > 0 || effectiveAiConfigured) {
                        val insightSubtitle = buildList {
                            if (conceptCount > 0) {
                                add("$conceptCount ${if (conceptCount == 1) "concept" else "concepts"}")
                            }
                            if (synthesisCount > 0) {
                                add("$synthesisCount ${if (synthesisCount == 1) "synthesis" else "syntheses"}")
                            } else if (uiState.isSynthesizingAi) {
                                add("Synthesizing…")
                            } else if (effectiveAiConfigured && conceptCount == 0) {
                                add("Ready to synthesize")
                            }
                        }.joinToString(" · ").ifBlank { "Empty" }

                        item(key = "unified_insights_card") {
                            KnowledgeOverviewEntryCard(
                                icon = Icons.Default.AutoAwesome,
                                title = "Insights",
                                subtitle = insightSubtitle,
                                cardBackground = cardBackground,
                                cardBorder = cardBorder,
                                onClick = { showInsightsScreen = true }
                            )
                        }
                    }

                    // 2. Unified Timeline (Chronological Chapters/Episodes + Activity Log)
                    if (episodeCount > 0 || eventCount > 0) {
                        val timelineSubtitle = buildList {
                            if (episodeCount > 0) {
                                add("$episodeCount ${if (episodeCount == 1) "chapter" else "chapters"}")
                            }
                            if (eventCount > 0) {
                                add("$eventCount ${if (eventCount == 1) "event" else "events"}")
                            }
                        }.joinToString(" · ")

                        item(key = "timeline_card") {
                            KnowledgeOverviewEntryCard(
                                icon = Icons.Default.History,
                                title = "Timeline",
                                subtitle = timelineSubtitle,
                                cardBackground = cardBackground,
                                cardBorder = cardBorder,
                                onClick = { showTimelineScreen = true }
                            )
                        }
                    }

                    // 3. People & Places (merged knowledge hubs)
                    if (peopleCount > 0 || placeCount > 0) {
                        val ppSubtitle = buildList {
                            if (peopleCount > 0) {
                                add("$peopleCount ${if (peopleCount == 1) "person" else "people"}")
                            }
                            if (placeCount > 0) {
                                add("$placeCount ${if (placeCount == 1) "place" else "places"}")
                            }
                        }.joinToString(" · ")

                        item(key = "people_places_card") {
                            KnowledgeOverviewEntryCard(
                                icon = Icons.Default.Face,
                                title = "People & Places",
                                subtitle = ppSubtitle,
                                cardBackground = cardBackground,
                                cardBorder = cardBorder,
                                onClick = { showPeoplePlacesScreen = true }
                            )
                        }
                    }

                    // 4. Personal Notes
                    item(key = "notes_card") {
                        KnowledgeOverviewEntryCard(
                            icon = Icons.Default.Notes,
                            title = "Notes",
                            subtitle = if (noteCount > 0) "$noteCount ${if (noteCount == 1) "note" else "notes"}" else "Empty",
                            cardBackground = cardBackground,
                            cardBorder = cardBorder,
                            onClick = { showNotesScreen = true }
                        )
                    }
                }
        }

        // Wide floating top search bar matching SettingsScreen, DeviceFoldersScreen, ArchiveScreen, and FavouritesScreen
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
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
                        if (uiState.searchQuery.isEmpty()) {
                            Text(
                                text = "Search knowledge…",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        BasicTextField(
                            value = uiState.searchQuery,
                            onValueChange = viewModel::updateSearchQuery,
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(
                                onSearch = {
                                    keyboardController?.hide()
                                    focusManager.clearFocus()
                                }
                            ),
                            textStyle = MaterialTheme.typography.bodyMedium.copy(
                                color = MaterialTheme.colorScheme.onSurface
                            ),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    if (uiState.searchQuery.isNotEmpty()) {
                        IconButton(
                            onClick = { viewModel.updateSearchQuery("") },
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
                    val isBusy = uiState.isExtracting || uiState.isConsolidating || uiState.isSynthesizingAi
                    val activeStage = uiState.extractionStage
                        .takeIf {
                            it.isNotBlank() &&
                                !it.equals("Extracting", ignoreCase = true) &&
                                !it.equals("downloading", ignoreCase = true)
                        }
                    val pillText = when {
                        uiState.isExtracting && uiState.extractionPaused -> "Paused"
                        uiState.isExtracting && activeStage != null -> activeStage
                        uiState.isExtracting -> "${uiState.extractionPercent}%"
                        uiState.isSynthesizingAi -> "Thinking"
                        uiState.isConsolidating -> "Syncing"
                        !statusMsg.isNullOrBlank() -> statusMsg
                        else -> null
                    }
                    Surface(
                        onClick = {
                            when {
                                !statusMsg.isNullOrBlank() && !isBusy -> viewModel.clearStatusMessage()
                                !isBusy && media.isNotEmpty() -> viewModel.syncAndConsolidate(media)
                            }
                        },
                        enabled = (!isBusy && (media.isNotEmpty() || !statusMsg.isNullOrBlank())),
                        shape = CircleShape,
                        color = when {
                            uiState.isExtracting && uiState.extractionPaused -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.85f)
                            isBusy -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f)
                            !pillText.isNullOrBlank() -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.85f)
                            else -> Color.Transparent
                        },
                        modifier = Modifier
                            .padding(end = 4.dp)
                            .height(36.dp)
                            .animateContentSize()
                            .testTag("knowledge_sync_pill")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = if (pillText != null) 10.dp else 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            when {
                                uiState.isExtracting && uiState.extractionPaused -> {
                                    Icon(
                                        imageVector = Icons.Default.PlayArrow,
                                        contentDescription = "Paused",
                                        modifier = Modifier.size(14.dp),
                                        tint = MaterialTheme.colorScheme.secondary
                                    )
                                }
                                isBusy -> {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(14.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                !pillText.isNullOrBlank() -> {
                                    Icon(
                                        imageVector = Icons.Default.Check,
                                        contentDescription = "Status",
                                        modifier = Modifier.size(14.dp),
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                                else -> {
                                    Icon(
                                        imageVector = Icons.Default.Refresh,
                                        contentDescription = "Extract knowledge",
                                        modifier = Modifier.size(20.dp),
                                        tint = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                            if (!pillText.isNullOrBlank()) {
                                Text(
                                    text = pillText,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = when {
                                        uiState.isExtracting && uiState.extractionPaused -> MaterialTheme.colorScheme.secondary
                                        isBusy -> MaterialTheme.colorScheme.primary
                                        else -> MaterialTheme.colorScheme.onSurface
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.widthIn(max = 112.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // Dedicated full-screen Constellation Screen
    if (showConstellationScreen) {
        BackHandler { showConstellationScreen = false }
        ConstellationScreen(
            nodes = uiState.constellationNodes,
            edges = uiState.constellationEdges,
            pageBackground = pageBackground,
            cardBackground = cardBackground,
            cardBorder = cardBorder,
            onNodeTap = { viewModel.inspectNode(it.id) },
            onBack = { showConstellationScreen = false },
            nodePreviewUris = uiState.nodePreviewUris,
            mediaByUri = mediaByUri
        )
    }

    // Dedicated full-screen Unified Insights Screen (Concepts + AI Synthesis)
    if (showInsightsScreen) {
        BackHandler { showInsightsScreen = false }
        KnowledgeUnifiedInsightsScreen(
            concepts = uiState.concepts,
            syntheses = synthesisInsights,
            nodePreviewUris = uiState.nodePreviewUris,
            insightPreviewUris = uiState.insightPreviewUris,
            mediaByUri = mediaByUri,
            pageBackground = pageBackground,
            cardBackground = cardBackground,
            cardBorder = cardBorder,
            showSynthesizeAction = true,
            isSynthesizingAi = uiState.isSynthesizingAi,
            statusMessage = uiState.statusMessage,
            onDismissStatus = { viewModel.clearStatusMessage() },
            onSynthesizeAi = { viewModel.synthesizeWithAi() },
            onConceptClick = { node -> viewModel.inspectNode(node.id) },
            onTogglePin = { viewModel.toggleInsightPin(it) },
            onDeleteInsight = { viewModel.deleteInsight(it) },
            onEditInsight = { id, title, body -> viewModel.editInsight(id, title, body) },
            onMuteInsight = { viewModel.muteInsight(it) },
            onInspectFirstNode = { insight ->
                insight.relatedNodeIds.firstOrNull()?.let { viewModel.inspectNode(it) }
            },
            onOpenMedia = onOpenMedia,
            onBack = { showInsightsScreen = false }
        )
    }

    // Dedicated full-screen Timeline Screen (Chapters/Episodes + Activity Log)
    if (showTimelineScreen) {
        BackHandler { showTimelineScreen = false }
        KnowledgeTimelineDetailScreen(
            episodes = uiState.episodes,
            nodePreviewUris = uiState.nodePreviewUris,
            mediaByUri = mediaByUri,
            events = uiState.evolutionEvents,
            people = uiState.people,
            places = uiState.places,
            concepts = uiState.concepts,
            pageBackground = pageBackground,
            cardBackground = cardBackground,
            cardBorder = cardBorder,
            onEpisodeClick = { ep -> viewModel.inspectNode(ep.id) },
            onEventClick = { ev -> ev.nodeId?.let { viewModel.inspectNode(it) } },
            onBack = { showTimelineScreen = false }
        )
    }

    // Dedicated full-screen People & Places Screen
    if (showPeoplePlacesScreen) {
        BackHandler { showPeoplePlacesScreen = false }
        KnowledgePeoplePlacesScreen(
            people = uiState.people,
            places = uiState.places,
            nodePreviewUris = uiState.nodePreviewUris,
            mediaByUri = mediaByUri,
            pageBackground = pageBackground,
            cardBackground = cardBackground,
            cardBorder = cardBorder,
            onNodeClick = { node -> viewModel.inspectNode(node.id) },
            onBack = { showPeoplePlacesScreen = false }
        )
    }

    // Dedicated full-screen Personal Notes Screen
    if (showNotesScreen) {
        BackHandler { showNotesScreen = false }
        KnowledgeNodeCollectionDetailScreen(
            title = "Notes",
            nodes = uiState.notes,
            nodePreviewUris = uiState.nodePreviewUris,
            mediaByUri = mediaByUri,
            pageBackground = pageBackground,
            cardBackground = cardBackground,
            cardBorder = cardBorder,
            onNodeClick = { node -> viewModel.inspectNode(node.id) },
            onBack = { showNotesScreen = false },
            onAddNote = { showAddNoteDialog = true }
        )
    }

    // Dedicated full-screen Node Stack Detail Screen (matches Saved Library swipeable stack UX)
    val inspected = uiState.inspectedNode
    if (inspected != null) {
        BackHandler { viewModel.closeNodeInspector() }
        val nodeMedia = remember(inspected.node.id, inspected.linkedMediaUris, mediaByUri) {
            inspected.linkedMediaUris.mapNotNull { mediaByUri[it] }.take(20)
        }
        val mergeCandidates = remember(inspected.node.id, inspected.node.type, uiState.concepts, uiState.people, uiState.places) {
            val pool = when (inspected.node.type) {
                KnowledgeNodeType.CONCEPT -> uiState.concepts
                KnowledgeNodeType.PERSON -> uiState.people
                KnowledgeNodeType.PLACE -> uiState.places
                else -> emptyList()
            }
            pool.filter { it.id != inspected.node.id }.take(40)
        }
        KnowledgeNodeStackDetailScreen(
            state = inspected,
            previewMedia = nodeMedia,
            mediaByUri = mediaByUri,
            mergeCandidates = mergeCandidates,
            pageBackground = pageBackground,
            onClose = { viewModel.closeNodeInspector() },
            onJumpToNode = { viewModel.inspectNode(it) },
            onOpenMedia = { item ->
                viewModel.closeNodeInspector()
                val playlist = if (item in nodeMedia) nodeMedia else listOf(item)
                onOpenMedia(item, playlist)
            },
            onRenameNode = { newLabel, newSummary ->
                viewModel.renameNode(inspected.node.id, newLabel, newSummary)
            },
            onMergeInto = { targetId ->
                viewModel.mergeNodeInto(inspected.node.id, targetId)
            },
            onDeleteNode = {
                viewModel.deleteNode(inspected.node.id)
            }
        )
    }

    // Add Personal Knowledge Note Dialog
    if (showAddNoteDialog) {
        var noteTitle by remember { mutableStateOf("") }
        var noteBody by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAddNoteDialog = false },
            title = { Text("New Note") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = noteTitle,
                        onValueChange = { noteTitle = it },
                        label = { Text("Title") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = noteBody,
                        onValueChange = { noteBody = it },
                        label = { Text("Note") },
                        minLines = 3,
                        maxLines = 6,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.addUserNote(noteTitle, noteBody)
                        showAddNoteDialog = false
                    },
                    enabled = noteTitle.isNotBlank() || noteBody.isNotBlank()
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { showAddNoteDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

