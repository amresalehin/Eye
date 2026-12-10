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
    var openedInsightCategory by remember { mutableStateOf<KnowledgeInsightCategory?>(null) }
    var showTimelineScreen by remember { mutableStateOf(false) }
    var openedNodeTab by remember { mutableStateOf<KnowledgeTab?>(null) }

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
                bottom = navBarBottom + 92.dp
            ),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Dismissible transient status card matching BackupRestoreScreen
            if (!statusMsg.isNullOrBlank()) {
                item(key = "knowledge_status_banner") {
                    Card(
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(containerColor = cardBackground),
                        border = cardBorder,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = statusMsg,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (!uiState.isConsolidating) {
                                IconButton(
                                    onClick = { viewModel.clearStatusMessage() },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = "Dismiss",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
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
                                                .clickable { onOpenMedia(item, matchedMediaItems) }
                                        )
                                    }
                                }
                            }
                        }
                    }
                } else {
                    // Constellation Entry Card -> opens dedicated full-screen ConstellationScreen
                    item(key = "constellation_card") {
                        KnowledgeConstellationEntryCard(
                            nodeCount = uiState.constellationNodes.size,
                            edgeCount = uiState.constellationEdges.size,
                            cardBackground = cardBackground,
                            cardBorder = cardBorder,
                            onClick = { showConstellationScreen = true }
                        )
                    }

                    // Core Knowledge Library Cards (previously floating tab pills) -> each opens a Saved-Library stacked deck screen
                    val nodeCollectionCards = listOf(
                        Triple(KnowledgeTab.CONCEPTS, Icons.Default.Tag, uiState.concepts.size),
                        Triple(KnowledgeTab.EPISODES, Icons.Default.CalendarMonth, uiState.episodes.size),
                        Triple(KnowledgeTab.PEOPLE, Icons.Default.Face, uiState.people.size),
                        Triple(KnowledgeTab.PLACES, Icons.Default.Place, uiState.places.size),
                        Triple(KnowledgeTab.NOTES, Icons.Default.Notes, uiState.notes.size)
                    )
                    nodeCollectionCards
                        .filter { (tab, _, count) -> count > 0 || tab == KnowledgeTab.NOTES }
                        .forEach { (tab, icon, count) ->
                            item(key = "node_collection_${tab.name}") {
                                KnowledgeOverviewEntryCard(
                                    icon = icon,
                                    title = tab.label,
                                    subtitle = if (count > 0) "$count ${if (count == 1) "item" else "items"}" else "Empty",
                                    cardBackground = cardBackground,
                                    cardBorder = cardBorder,
                                    onClick = { openedNodeTab = tab }
                                )
                            }
                        }

                    // Grouped Insight Category Cards -> each opens a Saved-Library stacked deck screen
                    val categoryOrder = listOf(
                        KnowledgeInsightCategory.THEME,
                        KnowledgeInsightCategory.CHAPTER,
                        KnowledgeInsightCategory.CONNECTION,
                        KnowledgeInsightCategory.TREND,
                        KnowledgeInsightCategory.AI_SYNTHESIS
                    )
                    val groupedInsights = categoryOrder.mapNotNull { category ->
                        val matching = uiState.insights.filter { it.category == category }
                        if (matching.isEmpty()) null else category to matching
                    }
                    val hasSynthesisSection = groupedInsights.any { it.first == KnowledgeInsightCategory.AI_SYNTHESIS }

                    groupedInsights.forEach { (category, categoryInsights) ->
                        item(key = "insight_section_${category.id}") {
                            KnowledgeOverviewEntryCard(
                                icon = sectionIconForInsightCategory(category),
                                title = sectionTitleForInsightCategory(category),
                                subtitle = "${categoryInsights.size} ${if (categoryInsights.size == 1) "item" else "items"}",
                                cardBackground = cardBackground,
                                cardBorder = cardBorder,
                                onClick = { openedInsightCategory = category }
                            )
                        }
                    }

                    // Synthesis entry card when AI is configured and no synthesis exists yet
                    if (uiState.aiConfigured && !hasSynthesisSection) {
                        item(key = "insight_section_synthesis_empty") {
                            KnowledgeOverviewEntryCard(
                                icon = sectionIconForInsightCategory(KnowledgeInsightCategory.AI_SYNTHESIS),
                                title = sectionTitleForInsightCategory(KnowledgeInsightCategory.AI_SYNTHESIS),
                                subtitle = if (uiState.isSynthesizingAi) "Synthesizing…" else "Ready to synthesize",
                                cardBackground = cardBackground,
                                cardBorder = cardBorder,
                                onClick = { openedInsightCategory = KnowledgeInsightCategory.AI_SYNTHESIS }
                            )
                        }
                    }

                    // Timeline Entry Card -> opens dedicated full-screen Timeline screen
                    if (uiState.evolutionEvents.isNotEmpty()) {
                        val eventCount = uiState.evolutionEvents.size
                        item(key = "timeline_card") {
                            KnowledgeOverviewEntryCard(
                                icon = Icons.Default.History,
                                title = "Timeline",
                                subtitle = "$eventCount ${if (eventCount == 1) "event" else "events"}",
                                cardBackground = cardBackground,
                                cardBorder = cardBorder,
                                onClick = { showTimelineScreen = true }
                            )
                        }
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
                    IconButton(
                        onClick = { viewModel.syncAndConsolidate(media) },
                        enabled = !uiState.isConsolidating && media.isNotEmpty(),
                        modifier = Modifier
                            .size(40.dp)
                            .testTag("knowledge_sync_pill")
                    ) {
                        if (uiState.isConsolidating) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.primary
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = "Evolve knowledge graph",
                                modifier = Modifier.size(20.dp),
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }
        }

        // Circular floating Add Note button consistent with app's circular floating controls
        Surface(
            onClick = { showAddNoteDialog = true },
            shape = CircleShape,
            color = MaterialTheme.colorScheme.inverseSurface,
            contentColor = MaterialTheme.colorScheme.inverseOnSurface,
            shadowElevation = 8.dp,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .navigationBarsPadding()
                .padding(16.dp)
                .size(52.dp)
                .testTag("knowledge_add_note_fab")
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Default.Add,
                    contentDescription = "Add knowledge note",
                    modifier = Modifier.size(24.dp)
                )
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
            onBack = { showConstellationScreen = false }
        )
    }

    // Dedicated full-screen Insight Category Screen
    val activeCategory = openedInsightCategory
    if (activeCategory != null) {
        BackHandler { openedInsightCategory = null }
        val categoryInsights = uiState.insights.filter { it.category == activeCategory }
        KnowledgeCategoryDetailScreen(
            category = activeCategory,
            insights = categoryInsights,
            insightPreviewUris = uiState.insightPreviewUris,
            mediaByUri = mediaByUri,
            pageBackground = pageBackground,
            cardBackground = cardBackground,
            cardBorder = cardBorder,
            showSynthesizeAction = activeCategory == KnowledgeInsightCategory.AI_SYNTHESIS && uiState.aiConfigured,
            isSynthesizingAi = uiState.isSynthesizingAi,
            onSynthesizeAi = { viewModel.synthesizeWithAi() },
            onTogglePin = { viewModel.toggleInsightPin(it) },
            onDelete = { viewModel.deleteInsight(it) },
            onInspectFirstNode = { insight ->
                insight.relatedNodeIds.firstOrNull()?.let { viewModel.inspectNode(it) }
            },
            onOpenMedia = onOpenMedia,
            onBack = { openedInsightCategory = null }
        )
    }

    // Dedicated full-screen Timeline Screen
    if (showTimelineScreen) {
        BackHandler { showTimelineScreen = false }
        KnowledgeTimelineDetailScreen(
            events = uiState.evolutionEvents,
            pageBackground = pageBackground,
            cardBackground = cardBackground,
            cardBorder = cardBorder,
            onEventClick = { ev -> ev.nodeId?.let { viewModel.inspectNode(it) } },
            onBack = { showTimelineScreen = false }
        )
    }

    // Dedicated full-screen Node Collection Screen (Concepts, Episodes, People, Places, Notes)
    val activeNodeTab = openedNodeTab
    if (activeNodeTab != null) {
        BackHandler { openedNodeTab = null }
        val tabNodes = when (activeNodeTab) {
            KnowledgeTab.CONCEPTS -> uiState.concepts
            KnowledgeTab.EPISODES -> uiState.episodes
            KnowledgeTab.PEOPLE -> uiState.people
            KnowledgeTab.PLACES -> uiState.places
            KnowledgeTab.NOTES -> uiState.notes
            KnowledgeTab.OVERVIEW -> emptyList()
        }
        KnowledgeNodeCollectionDetailScreen(
            title = activeNodeTab.label,
            nodes = tabNodes,
            nodePreviewUris = uiState.nodePreviewUris,
            mediaByUri = mediaByUri,
            pageBackground = pageBackground,
            cardBackground = cardBackground,
            cardBorder = cardBorder,
            onNodeClick = { node -> viewModel.inspectNode(node.id) },
            onBack = { openedNodeTab = null }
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

@Composable
private fun KnowledgeOverviewEntryCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    cardBackground: Color,
    cardBorder: BorderStroke,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        onClick = onClick,
        shape = RoundedCornerShape(26.dp),
        colors = CardDefaults.cardColors(containerColor = cardBackground),
        border = cardBorder,
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                modifier = Modifier.size(46.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
            Spacer(Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    ),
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
            Icon(
                imageVector = Icons.Default.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
private fun KnowledgeConstellationEntryCard(
    nodeCount: Int,
    edgeCount: Int,
    cardBackground: Color,
    cardBorder: BorderStroke,
    onClick: () -> Unit
) {
    KnowledgeOverviewEntryCard(
        icon = Icons.Default.AutoAwesome,
        title = "Constellation",
        subtitle = if (nodeCount > 0) "$nodeCount nodes · $edgeCount links" else "Empty",
        cardBackground = cardBackground,
        cardBorder = cardBorder,
        onClick = onClick,
        modifier = Modifier.testTag("knowledge_constellation_entry_card")
    )
}

@Composable
private fun ConstellationScreen(
    nodes: List<KnowledgeNode>,
    edges: List<KnowledgeEdge>,
    pageBackground: Color,
    cardBackground: Color,
    cardBorder: BorderStroke,
    onNodeTap: (KnowledgeNode) -> Unit,
    onBack: () -> Unit
) {
    var selectedTypeFilter by remember { mutableStateOf<KnowledgeNodeType?>(null) }
    var scale by remember { mutableFloatStateOf(1f) }
    var panOffset by remember { mutableStateOf(Offset.Zero) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }

    val visibleNodes = remember(nodes, selectedTypeFilter) {
        val filter = selectedTypeFilter
        if (filter == null) nodes else nodes.filter { it.type == filter }
    }
    val visibleNodeIds = remember(visibleNodes) { visibleNodes.mapTo(HashSet(visibleNodes.size)) { it.id } }
    val visibleEdges = remember(edges, visibleNodeIds) {
        edges.filter { it.sourceId in visibleNodeIds && it.targetId in visibleNodeIds }
    }

    val density = LocalDensity.current
    val tapRadiusPx = with(density) { 32.dp.toPx() }
    val labelTextSizePx = with(density) { 11.5.sp.toPx() }
    val primaryColor = MaterialTheme.colorScheme.primary
    val secondaryColor = MaterialTheme.colorScheme.secondary
    val tertiaryColor = MaterialTheme.colorScheme.tertiary
    val outlineColor = MaterialTheme.colorScheme.outlineVariant
    val labelColorArgb = MaterialTheme.colorScheme.onSurface.toArgb()

    val labelPaint = remember(labelColorArgb, labelTextSizePx) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = labelColorArgb
            textSize = labelTextSizePx
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        }
    }

    val nodeSalience = remember(visibleNodes) {
        val now = System.currentTimeMillis()
        visibleNodes.associate { it.id to KnowledgeMemoryDynamics.normalizedSalience(it.effectiveActivation(now)) }
    }
    val positions = remember(visibleNodes, visibleEdges, canvasSize) {
        computeConstellationPositions(
            visibleNodes,
            visibleEdges,
            canvasSize.width.toFloat(),
            canvasSize.height.toFloat()
        )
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
                    .onSizeChanged { canvasSize = it }
                    .pointerInput(Unit) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            scale = (scale * zoom).coerceIn(0.55f, 3.5f)
                            panOffset += pan
                        }
                    }
                    .pointerInput(visibleNodes, positions, scale, panOffset, canvasSize) {
                        detectTapGestures { tap ->
                            val cx = canvasSize.width / 2f
                            val cy = canvasSize.height / 2f
                            val graphX = (tap.x - cx - panOffset.x) / scale + cx
                            val graphY = (tap.y - cy - panOffset.y) / scale + cy
                            val hit = visibleNodes.minByOrNull { n ->
                                val p = positions[n.id] ?: Offset(-10_000f, -10_000f)
                                hypot(p.x - graphX, p.y - graphY)
                            }
                            if (hit != null) {
                                val p = positions[hit.id]
                                val threshold = tapRadiusPx / scale.coerceAtLeast(0.75f)
                                if (p != null && hypot(p.x - graphX, p.y - graphY) <= threshold) {
                                    onNodeTap(hit)
                                }
                            }
                        }
                    }
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val cx = size.width / 2f
                    val cy = size.height / 2f

                    fun toScreen(pt: Offset): Offset = Offset(
                        x = (pt.x - cx) * scale + cx + panOffset.x,
                        y = (pt.y - cy) * scale + cy + panOffset.y
                    )

                    // Draw associative edges first
                    for (edge in visibleEdges) {
                        val p1 = positions[edge.sourceId] ?: continue
                        val p2 = positions[edge.targetId] ?: continue
                        val alpha = (0.20f + (edge.weight / 8f).coerceAtMost(0.55f))
                        drawLine(
                            color = outlineColor.copy(alpha = alpha),
                            start = toScreen(p1),
                            end = toScreen(p2),
                            strokeWidth = (1.2f + edge.evidenceCount * 0.25f).coerceAtMost(3.2f)
                        )
                    }

                    // Draw nodes with readable labels underneath
                    for (node in visibleNodes) {
                        val base = positions[node.id] ?: continue
                        val center = toScreen(base)
                        val salience = nodeSalience[node.id] ?: 0.5f
                        val radius = (10f + salience * 13f) * scale.coerceIn(0.75f, 1.6f)
                        val nodeColor = when (node.type) {
                            KnowledgeNodeType.PERSON -> primaryColor
                            KnowledgeNodeType.PLACE -> tertiaryColor
                            KnowledgeNodeType.EPISODE -> secondaryColor
                            KnowledgeNodeType.NOTE -> Color(0xFFD97706)
                            else -> primaryColor.copy(alpha = 0.80f)
                        }
                        drawCircle(
                            color = nodeColor.copy(alpha = 0.20f),
                            radius = radius + 6f,
                            center = center
                        )
                        drawCircle(
                            color = nodeColor,
                            radius = radius,
                            center = center
                        )

                        val label = if (node.label.length > 16) node.label.take(15) + "…" else node.label
                        drawContext.canvas.nativeCanvas.drawText(
                            label,
                            center.x,
                            center.y + radius + labelTextSizePx + 6f,
                            labelPaint
                        )
                    }
                }
            }
        }

        // Floating Top Bar: Back, Title Pill, Reset View (matching IndexingStatusScreen & BackupRestoreScreen)
        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                onClick = onBack,
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                tonalElevation = 6.dp,
                shadowElevation = 8.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                modifier = Modifier.size(44.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }

            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                tonalElevation = 6.dp,
                shadowElevation = 8.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                modifier = Modifier.height(44.dp)
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.padding(horizontal = 16.dp)
                ) {
                    Text(
                        text = "Constellation",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            Surface(
                onClick = {
                    scale = 1f
                    panOffset = Offset.Zero
                },
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                tonalElevation = 6.dp,
                shadowElevation = 8.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                modifier = Modifier.size(44.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = "Reset view",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }

        // Bottom Floating Type Filter Pills (matching app's inverseSurface pill style)
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            typeFilters.forEach { (type, label) ->
                val selected = selectedTypeFilter == type
                Surface(
                    onClick = {
                        selectedTypeFilter = type
                        scale = 1f
                        panOffset = Offset.Zero
                    },
                    shape = CircleShape,
                    color = if (selected) MaterialTheme.colorScheme.inverseSurface else cardBackground.copy(alpha = 0.94f),
                    border = if (selected) null else cardBorder,
                    shadowElevation = 4.dp
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                    )
                }
            }
        }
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

    val padX = (width * 0.12f).coerceAtLeast(44f)
    val padY = (height * 0.16f).coerceAtLeast(88f)
    val usableW = (width - padX * 2f).coerceAtLeast(120f)
    val usableH = (height - padY * 2f).coerceAtLeast(120f)
    val n = nodes.size

    // Deterministic golden-angle initial placement so layout is stable across recompositions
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
            xs[i] = cx + (cos(angle) * usableW * 0.42f * frac).toFloat()
            ys[i] = cy + (sin(angle) * usableH * 0.42f * frac).toFloat()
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

        // Gentle gravity toward center so disconnected components stay framed
        for (i in 0 until n) {
            dxArr[i] += (cx - xs[i]) * 0.08f
            dyArr[i] += (cy - ys[i]) * 0.08f
            val disp = hypot(dxArr[i], dyArr[i]).coerceAtLeast(0.001f)
            val step = minOf(disp, temp)
            xs[i] = (xs[i] + (dxArr[i] / disp) * step).coerceIn(padX, width - padX)
            ys[i] = (ys[i] + (dyArr[i] / disp) * step).coerceIn(padY, height - padY)
        }
        temp *= 0.94f
    }

    val result = LinkedHashMap<String, Offset>(n)
    for (i in 0 until n) {
        result[nodes[i].id] = Offset(xs[i], ys[i])
    }
    return result
}

@Composable
private fun KnowledgeNodeRowCard(
    node: KnowledgeNode,
    subtitleOverride: String?,
    cardBackground: Color,
    cardBorder: BorderStroke,
    onClick: () -> Unit
) {
    val salience = remember(node) { KnowledgeMemoryDynamics.normalizedSalience(node.effectiveActivation()) }
    val dateFmt = remember { SimpleDateFormat("MMM d, yyyy", Locale.US) }
    val subtitle = subtitleOverride ?: buildString {
        append(node.type.displayLabel)
        append(" · ")
        append("${node.evidenceCount} ${if (node.evidenceCount == 1) "memory" else "memories"}")
        if (node.lastSeenMillis > 0L) {
            append(" · ")
            append(dateFmt.format(Date(node.lastSeenMillis)))
        }
    }

    Card(
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = cardBackground),
        border = cardBorder,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.size(40.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = iconForNodeType(node.type),
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = node.label,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (node.summary.isNotBlank()) {
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = node.summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(
                    progress = { salience },
                    modifier = Modifier
                        .fillMaxWidth(0.55f)
                        .height(3.dp)
                        .clip(CircleShape),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant
                )
            }
            Icon(
                Icons.Default.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
private fun SynthesizePillButton(
    isSynthesizing: Boolean,
    cardBorder: BorderStroke,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        enabled = !isSynthesizing,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = cardBorder
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (isSynthesizing) {
                CircularProgressIndicator(
                    modifier = Modifier.size(12.dp),
                    strokeWidth = 2.dp
                )
            } else {
                Icon(
                    Icons.Outlined.AutoAwesome,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp)
                )
            }
            Spacer(Modifier.width(5.dp))
            Text(
                text = if (isSynthesizing) "Synthesizing…" else "Synthesize",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

private fun sectionTitleForInsightCategory(category: KnowledgeInsightCategory): String = when (category) {
    KnowledgeInsightCategory.THEME -> "Clusters"
    KnowledgeInsightCategory.CHAPTER -> "Chapters"
    KnowledgeInsightCategory.CONNECTION -> "Connections"
    KnowledgeInsightCategory.TREND -> "Trends"
    KnowledgeInsightCategory.AI_SYNTHESIS -> "Synthesis"
    KnowledgeInsightCategory.NOTE -> "Notes"
}

private fun sectionIconForInsightCategory(category: KnowledgeInsightCategory): ImageVector = when (category) {
    KnowledgeInsightCategory.THEME -> Icons.Default.GridView
    KnowledgeInsightCategory.CHAPTER -> Icons.Default.CalendarMonth
    KnowledgeInsightCategory.CONNECTION -> Icons.Default.Explore
    KnowledgeInsightCategory.TREND -> Icons.Default.Bolt
    KnowledgeInsightCategory.AI_SYNTHESIS -> Icons.Default.AutoAwesome
    KnowledgeInsightCategory.NOTE -> Icons.Default.Notes
}

@Composable
private fun KnowledgeDetailFloatingTopBar(
    title: String,
    onBack: () -> Unit,
    trailing: (@Composable () -> Unit)? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            onClick = onBack,
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
            tonalElevation = 6.dp,
            shadowElevation = 8.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
            modifier = Modifier.size(44.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(22.dp)
                )
            }
        }

        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
            tonalElevation = 6.dp,
            shadowElevation = 8.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
            modifier = Modifier.height(44.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.padding(horizontal = 16.dp)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        if (trailing != null) {
            trailing()
        } else {
            Spacer(Modifier.size(44.dp))
        }
    }
}

private val KnowledgeDeckPalettesLight = listOf(
    listOf(Color(0xFFEDE9FE), Color(0xFFDDD6FE)), // Lavender
    listOf(Color(0xFFFEF3C7), Color(0xFFFFD1D8)), // Warm Amber / Peach
    listOf(Color(0xFFD1FAE5), Color(0xFFA7F3D0)), // Mint / Emerald
    listOf(Color(0xFFFCE7F3), Color(0xFFFBCFE8)), // Rose / Pink
    listOf(Color(0xFFCFFAFE), Color(0xFFA5F3FC)), // Cyan / Sky
    listOf(Color(0xFFE0E7FF), Color(0xFFC7D2FE))  // Periwinkle
)

private val KnowledgeDeckPalettesDark = listOf(
    listOf(Color(0xFF312E81).copy(alpha = 0.65f), Color(0xFF3730A3).copy(alpha = 0.45f)),
    listOf(Color(0xFF78350F).copy(alpha = 0.65f), Color(0xFF92400E).copy(alpha = 0.45f)),
    listOf(Color(0xFF064E3B).copy(alpha = 0.65f), Color(0xFF065F46).copy(alpha = 0.45f)),
    listOf(Color(0xFF831843).copy(alpha = 0.65f), Color(0xFF9D174D).copy(alpha = 0.45f)),
    listOf(Color(0xFF164E63).copy(alpha = 0.65f), Color(0xFF155E75).copy(alpha = 0.45f)),
    listOf(Color(0xFF1E3A8A).copy(alpha = 0.65f), Color(0xFF1D4ED8).copy(alpha = 0.45f))
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun KnowledgeCategoryDetailScreen(
    category: KnowledgeInsightCategory,
    insights: List<KnowledgeInsight>,
    insightPreviewUris: Map<String, List<String>>,
    mediaByUri: Map<String, MediaItem>,
    pageBackground: Color,
    cardBackground: Color,
    cardBorder: BorderStroke,
    showSynthesizeAction: Boolean,
    isSynthesizingAi: Boolean,
    onSynthesizeAi: () -> Unit,
    onTogglePin: (String) -> Unit,
    onDelete: (String) -> Unit,
    onInspectFirstNode: (KnowledgeInsight) -> Unit,
    onOpenMedia: (MediaItem, List<MediaItem>) -> Unit,
    onBack: () -> Unit
) {
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    var selectedInsightId by remember { mutableStateOf<String?>(null) }
    val selectedInsight = remember(selectedInsightId, insights) {
        insights.firstOrNull { it.id == selectedInsightId }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(pageBackground)
    ) {
        if (insights.isEmpty()) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = statusBarTop + 76.dp,
                    bottom = navBarBottom + 24.dp
                )
            ) {
                item(key = "category_empty") {
                    EmptyKnowledgeCard(
                        title = if (category == KnowledgeInsightCategory.AI_SYNTHESIS) {
                            "Tap Synthesize to generate grounded AI insights"
                        } else {
                            "No items in ${sectionTitleForInsightCategory(category)}"
                        },
                        cardBackground = cardBackground,
                        cardBorder = cardBorder
                    )
                }
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = 12.dp, end = 20.dp),
                contentPadding = PaddingValues(
                    top = statusBarTop + 74.dp,
                    bottom = navBarBottom + 28.dp
                ),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                itemsIndexed(insights, key = { _, ins -> ins.id }) { index, insight ->
                    val previewMedia = remember(insight.id, insightPreviewUris, mediaByUri) {
                        (insightPreviewUris[insight.id] ?: insight.sourceUris)
                            .mapNotNull { mediaByUri[it] }
                            .take(6)
                    }
                    KnowledgeDeckStackCard(
                        insight = insight,
                        category = category,
                        previewMedia = previewMedia,
                        accentIndex = index,
                        onClick = { selectedInsightId = insight.id }
                    )
                }
            }
        }

        KnowledgeDetailFloatingTopBar(
            title = sectionTitleForInsightCategory(category),
            onBack = onBack,
            trailing = if (showSynthesizeAction) {
                {
                    SynthesizePillButton(
                        isSynthesizing = isSynthesizingAi,
                        cardBorder = cardBorder,
                        onClick = onSynthesizeAi
                    )
                }
            } else null
        )
    }

    if (selectedInsight != null) {
        BackHandler { selectedInsightId = null }
        val previewMedia = remember(selectedInsight.id, insightPreviewUris, mediaByUri) {
            (insightPreviewUris[selectedInsight.id] ?: selectedInsight.sourceUris)
                .mapNotNull { mediaByUri[it] }
                .take(16)
        }
        KnowledgeInsightStackDetailScreen(
            insight = selectedInsight,
            category = category,
            previewMedia = previewMedia,
            pageBackground = pageBackground,
            onClose = { selectedInsightId = null },
            onOpenMedia = { item -> onOpenMedia(item, previewMedia) },
            onTogglePin = { onTogglePin(selectedInsight.id) },
            onExploreNode = {
                val target = selectedInsight
                selectedInsightId = null
                onInspectFirstNode(target)
            },
            onDelete = {
                val idToDelete = selectedInsight.id
                selectedInsightId = null
                onDelete(idToDelete)
            }
        )
    }
}

@Composable
private fun KnowledgeInsightStackDetailScreen(
    insight: KnowledgeInsight,
    category: KnowledgeInsightCategory,
    previewMedia: List<MediaItem>,
    pageBackground: Color,
    onClose: () -> Unit,
    onOpenMedia: (MediaItem) -> Unit,
    onTogglePin: () -> Unit,
    onExploreNode: () -> Unit,
    onDelete: () -> Unit
) {
    val isDark = isSystemInDarkTheme()
    var menuExpanded by remember { mutableStateOf(false) }
    var isDrawerExpanded by remember { mutableStateOf(true) }

    var currentIndex by remember(insight.id) { mutableIntStateOf(0) }
    val activeIndex = currentIndex.coerceIn(0, (previewMedia.size - 1).coerceAtLeast(0))
    val activeItem = previewMedia.getOrNull(activeIndex)

    val formattedDate = remember(insight.updatedAtMillis, insight.createdAtMillis) {
        val ts = if (insight.updatedAtMillis > 0L) insight.updatedAtMillis else insight.createdAtMillis
        if (ts > 0L) SimpleDateFormat("MMM dd, yyyy • hh:mm a", Locale.getDefault()).format(Date(ts)) else ""
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(pageBackground)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
        ) {
            // 1. Top Bar with Circular Back Button and Circular More Button (matches Saved Library)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surface,
                    shadowElevation = 3.dp,
                    tonalElevation = 2.dp,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
                    modifier = Modifier.size(44.dp)
                ) {
                    IconButton(onClick = onClose) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                Box {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surface,
                        shadowElevation = 3.dp,
                        tonalElevation = 2.dp,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
                        modifier = Modifier.size(44.dp)
                    ) {
                        IconButton(onClick = { menuExpanded = true }) {
                            Icon(
                                imageVector = Icons.Default.MoreHoriz,
                                contentDescription = "More",
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }

                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false }
                    ) {
                        if (activeItem != null) {
                            DropdownMenuItem(
                                text = { Text("Open photo") },
                                leadingIcon = { Icon(Icons.Default.Photo, null, modifier = Modifier.size(18.dp)) },
                                onClick = {
                                    menuExpanded = false
                                    onOpenMedia(activeItem)
                                }
                            )
                        }
                        if (insight.relatedNodeIds.isNotEmpty()) {
                            DropdownMenuItem(
                                text = { Text("Explore node") },
                                leadingIcon = { Icon(Icons.Default.Explore, null, modifier = Modifier.size(18.dp)) },
                                onClick = {
                                    menuExpanded = false
                                    onExploreNode()
                                }
                            )
                        }
                        DropdownMenuItem(
                            text = { Text(if (insight.isPinned) "Unpin" else "Pin") },
                            leadingIcon = { Icon(Icons.Default.PushPin, null, modifier = Modifier.size(18.dp)) },
                            onClick = {
                                menuExpanded = false
                                onTogglePin()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Delete") },
                            leadingIcon = { Icon(Icons.Default.DeleteOutline, null, modifier = Modifier.size(18.dp)) },
                            onClick = {
                                menuExpanded = false
                                onDelete()
                            }
                        )
                    }
                }
            }

            // 2. Upper Interactive Stacked Photo Deck (matches MediaStackDetailTab)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 28.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    if (previewMedia.isEmpty()) {
                        val palette = if (isDark) KnowledgeDeckPalettesDark[0] else KnowledgeDeckPalettesLight[0]
                        Surface(
                            shape = RoundedCornerShape(26.dp),
                            color = palette[0].copy(alpha = if (isDark) 0.6f else 0.85f),
                            shadowElevation = 10.dp,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                            modifier = Modifier
                                .fillMaxWidth(0.86f)
                                .aspectRatio(0.9f)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.surface.copy(alpha = if (isDark) 0.4f else 0.8f),
                                    modifier = Modifier.size(72.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = sectionIconForInsightCategory(category),
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.size(34.dp)
                                        )
                                    }
                                }
                            }
                        }
                    } else {
                        SwipeableMediaStack(
                            previewMedia = previewMedia,
                            activeIndex = activeIndex,
                            onIndexChange = { currentIndex = it },
                            onOpenMedia = onOpenMedia
                        )
                    }
                }

                // Numeric Page Indicator (matches Saved Library)
                if (previewMedia.isNotEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.92f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                        modifier = Modifier.padding(top = 8.dp, bottom = 10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = "${activeIndex + 1}",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                                fontSize = 13.sp
                            )
                            Text(
                                text = " / ${previewMedia.size}",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 13.sp
                            )
                        }
                    }
                }
            }

            // 3. Lower Collapsible Drawer Sheet (matches Saved Library)
            Surface(
                shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp),
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 6.dp,
                shadowElevation = 20.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 20.dp)
                        .padding(bottom = 20.dp)
                        .animateContentSize()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // Tappable drag handle pill to expand/collapse
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { isDrawerExpanded = !isDrawerExpanded }
                            .padding(top = 12.dp, bottom = 4.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .width(40.dp)
                                .height(4.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                            modifier = Modifier.size(34.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = sectionIconForInsightCategory(category),
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = insight.title,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = if (isDrawerExpanded) 3 else 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val sub = buildString {
                                append(sectionTitleForInsightCategory(category))
                                if (formattedDate.isNotBlank()) {
                                    append(" · ")
                                    append(formattedDate)
                                }
                            }
                            Text(
                                text = sub,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    if (isDrawerExpanded) {
                        if (insight.body.isNotBlank()) {
                            Text(
                                text = insight.body,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                lineHeight = 20.sp
                            )
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (insight.relatedNodeIds.isNotEmpty()) {
                                Surface(
                                    onClick = onExploreNode,
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.inverseSurface,
                                    modifier = Modifier.height(36.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 14.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Explore,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.inverseOnSurface,
                                            modifier = Modifier.size(15.dp)
                                        )
                                        Text(
                                            text = "Explore node",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.inverseOnSurface
                                        )
                                    }
                                }
                            }

                            Spacer(Modifier.weight(1f))

                            Surface(
                                onClick = onTogglePin,
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                                modifier = Modifier.size(36.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Default.PushPin,
                                        contentDescription = if (insight.isPinned) "Unpin" else "Pin",
                                        tint = if (insight.isPinned) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(17.dp)
                                    )
                                }
                            }

                            Surface(
                                onClick = onDelete,
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                                modifier = Modifier.size(36.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Default.DeleteOutline,
                                        contentDescription = "Delete",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(17.dp)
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
private fun KnowledgeDeckStackCard(
    insight: KnowledgeInsight,
    category: KnowledgeInsightCategory,
    previewMedia: List<MediaItem>,
    accentIndex: Int,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    val isDark = isSystemInDarkTheme()
    val layerColors = remember(accentIndex, isDark) {
        val list = if (isDark) KnowledgeDeckPalettesDark else KnowledgeDeckPalettesLight
        list[accentIndex % list.size]
    }
    val dateStr = remember(insight.updatedAtMillis, insight.createdAtMillis) {
        val ts = if (insight.updatedAtMillis > 0L) insight.updatedAtMillis else insight.createdAtMillis
        if (ts > 0L) SimpleDateFormat("MMM dd", Locale.US).format(Date(ts)) else ""
    }
    val coverUri = previewMedia.firstOrNull()?.uri
    val cardShape = RoundedCornerShape(22.dp)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(end = 8.dp, bottom = 8.dp)
    ) {
        // Layer 2 (Backmost stacked card - offset 8dp bottom-right)
        Box(
            modifier = Modifier
                .matchParentSize()
                .offset(x = 8.dp, y = 8.dp)
                .background(layerColors[1], shape = cardShape)
                .border(1.dp, layerColors[1].copy(alpha = 0.85f), shape = cardShape)
        )

        // Layer 1 (Middle stacked card - offset 4dp bottom-right)
        Box(
            modifier = Modifier
                .matchParentSize()
                .offset(x = 4.dp, y = 4.dp)
                .background(layerColors[0], shape = cardShape)
                .border(1.dp, layerColors[0].copy(alpha = 0.9f), shape = cardShape)
        )

        // Front Main Card
        Surface(
            onClick = onClick,
            modifier = Modifier.fillMaxWidth(),
            shape = cardShape,
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 2.dp,
            shadowElevation = if (isDark) 1.dp else 3.dp,
            border = BorderStroke(
                1.dp,
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (isDark) 0.35f else 0.45f)
            )
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // Hero Cover (Photo or Soft Pastel Category Canvas)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(148.dp)
                        .clip(RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp, bottomStart = 16.dp, bottomEnd = 16.dp))
                        .background(layerColors[0].copy(alpha = if (isDark) 0.55f else 0.72f))
                ) {
                    if (coverUri != null) {
                        AsyncImage(
                            model = ImageRequest.Builder(context)
                                .data(coverUri)
                                .crossfade(true)
                                .build(),
                            contentDescription = insight.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surface.copy(alpha = if (isDark) 0.35f else 0.75f),
                                modifier = Modifier.size(56.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = sectionIconForInsightCategory(category),
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f),
                                        modifier = Modifier.size(26.dp)
                                    )
                                }
                            }
                        }
                    }

                    if (insight.isPinned) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(8.dp)
                                .size(24.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.PushPin,
                                    contentDescription = "Pinned",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(13.dp)
                                )
                            }
                        }
                    }
                }

                // Info section beneath cover
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 11.dp, end = 11.dp, top = 9.dp, bottom = 11.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = insight.title,
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            lineHeight = 18.sp
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )

                    if (insight.body.isNotBlank()) {
                        Text(
                            text = insight.body,
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontSize = 11.5.sp,
                                lineHeight = 15.sp
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    val meta = buildString {
                        if (previewMedia.isNotEmpty()) {
                            append("${previewMedia.size} ${if (previewMedia.size == 1) "photo" else "photos"}")
                        }
                        if (dateStr.isNotBlank()) {
                            if (isNotEmpty()) append(" · ")
                            append(dateStr)
                        }
                    }
                    if (meta.isNotBlank()) {
                        Text(
                            text = meta,
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun KnowledgeTimelineDetailScreen(
    events: List<KnowledgeEvolutionEvent>,
    pageBackground: Color,
    cardBackground: Color,
    cardBorder: BorderStroke,
    onEventClick: (KnowledgeEvolutionEvent) -> Unit,
    onBack: () -> Unit
) {
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val isDark = isSystemInDarkTheme()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(pageBackground)
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 14.dp, end = 20.dp),
            contentPadding = PaddingValues(
                top = statusBarTop + 74.dp,
                bottom = navBarBottom + 28.dp
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (events.isEmpty()) {
                item(key = "timeline_empty") {
                    EmptyKnowledgeCard(
                        title = "No timeline events yet",
                        cardBackground = cardBackground,
                        cardBorder = cardBorder
                    )
                }
            } else {
                itemsIndexed(events, key = { idx, ev -> "${ev.id}_$idx" }) { index, ev ->
                    val layerColors = remember(index, isDark) {
                        val list = if (isDark) KnowledgeDeckPalettesDark else KnowledgeDeckPalettesLight
                        list[index % list.size]
                    }
                    val cardShape = RoundedCornerShape(22.dp)
                    val dateStr = remember(ev.timestampMillis) {
                        if (ev.timestampMillis > 0L) {
                            SimpleDateFormat("MMM dd, HH:mm", Locale.US).format(Date(ev.timestampMillis))
                        } else ""
                    }
                    val icon = when (ev.eventType) {
                        KnowledgeEvolutionType.CONCEPT_EMERGED -> Icons.Default.AutoAwesome
                        KnowledgeEvolutionType.CONNECTION_STRENGTHENED -> Icons.Default.Explore
                        KnowledgeEvolutionType.EPISODE_CONSOLIDATED -> Icons.Default.CalendarMonth
                        KnowledgeEvolutionType.INSIGHT_SYNTHESIZED -> Icons.Default.AutoAwesome
                        KnowledgeEvolutionType.NOTE_RECORDED -> Icons.Default.Notes
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(end = 6.dp, bottom = 6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .matchParentSize()
                                .offset(x = 5.dp, y = 5.dp)
                                .background(layerColors[0], shape = cardShape)
                                .border(1.dp, layerColors[0].copy(alpha = 0.85f), shape = cardShape)
                        )
                        Surface(
                            onClick = { onEventClick(ev) },
                            enabled = ev.nodeId != null,
                            shape = cardShape,
                            color = MaterialTheme.colorScheme.surface,
                            tonalElevation = 2.dp,
                            shadowElevation = if (isDark) 1.dp else 2.dp,
                            border = BorderStroke(
                                1.dp,
                                MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (isDark) 0.35f else 0.45f)
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Surface(
                                    shape = CircleShape,
                                    color = layerColors[0].copy(alpha = if (isDark) 0.85f else 0.9f),
                                    modifier = Modifier.size(40.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = icon,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.size(19.dp)
                                        )
                                    }
                                }
                                Spacer(Modifier.width(14.dp))
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Text(
                                        text = ev.summary,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 3,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (dateStr.isNotBlank()) {
                                        Text(
                                            text = dateStr,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                if (ev.nodeId != null) {
                                    Spacer(Modifier.width(8.dp))
                                    Icon(
                                        imageVector = Icons.Default.ChevronRight,
                                        contentDescription = null,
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

        KnowledgeDetailFloatingTopBar(
            title = "Timeline",
            onBack = onBack
        )
    }
}

@Composable
private fun KnowledgeNodeCollectionDetailScreen(
    title: String,
    nodes: List<KnowledgeNode>,
    nodePreviewUris: Map<String, List<String>>,
    mediaByUri: Map<String, MediaItem>,
    pageBackground: Color,
    cardBackground: Color,
    cardBorder: BorderStroke,
    onNodeClick: (KnowledgeNode) -> Unit,
    onBack: () -> Unit
) {
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(pageBackground)
    ) {
        if (nodes.isEmpty()) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = statusBarTop + 76.dp,
                    bottom = navBarBottom + 24.dp
                )
            ) {
                item(key = "node_collection_empty") {
                    EmptyKnowledgeCard(
                        title = "No ${title.lowercase()} yet",
                        cardBackground = cardBackground,
                        cardBorder = cardBorder
                    )
                }
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = 12.dp, end = 20.dp),
                contentPadding = PaddingValues(
                    top = statusBarTop + 74.dp,
                    bottom = navBarBottom + 28.dp
                ),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                itemsIndexed(nodes, key = { _, node -> node.id }) { index, node ->
                    val previewMedia = remember(node.id, nodePreviewUris, mediaByUri) {
                        nodePreviewUris[node.id].orEmpty().mapNotNull { mediaByUri[it] }.take(6)
                    }
                    KnowledgeNodeDeckCard(
                        node = node,
                        previewMedia = previewMedia,
                        accentIndex = index,
                        onClick = { onNodeClick(node) }
                    )
                }
            }
        }

        KnowledgeDetailFloatingTopBar(
            title = title,
            onBack = onBack
        )
    }
}

@Composable
private fun KnowledgeNodeDeckCard(
    node: KnowledgeNode,
    previewMedia: List<MediaItem>,
    accentIndex: Int,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    val isDark = isSystemInDarkTheme()
    val layerColors = remember(accentIndex, isDark) {
        val list = if (isDark) KnowledgeDeckPalettesDark else KnowledgeDeckPalettesLight
        list[accentIndex % list.size]
    }
    val dateStr = remember(node.lastSeenMillis, node.updatedAtMillis) {
        val ts = if (node.lastSeenMillis > 0L) node.lastSeenMillis else node.updatedAtMillis
        if (ts > 0L) SimpleDateFormat("MMM dd", Locale.US).format(Date(ts)) else ""
    }
    val coverUri = previewMedia.firstOrNull()?.uri
    val cardShape = RoundedCornerShape(22.dp)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(end = 8.dp, bottom = 8.dp)
    ) {
        Box(
            modifier = Modifier
                .matchParentSize()
                .offset(x = 8.dp, y = 8.dp)
                .background(layerColors[1], shape = cardShape)
                .border(1.dp, layerColors[1].copy(alpha = 0.85f), shape = cardShape)
        )
        Box(
            modifier = Modifier
                .matchParentSize()
                .offset(x = 4.dp, y = 4.dp)
                .background(layerColors[0], shape = cardShape)
                .border(1.dp, layerColors[0].copy(alpha = 0.9f), shape = cardShape)
        )
        Surface(
            onClick = onClick,
            modifier = Modifier.fillMaxWidth(),
            shape = cardShape,
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 2.dp,
            shadowElevation = if (isDark) 1.dp else 3.dp,
            border = BorderStroke(
                1.dp,
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (isDark) 0.35f else 0.45f)
            )
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(148.dp)
                        .clip(RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp, bottomStart = 16.dp, bottomEnd = 16.dp))
                        .background(layerColors[0].copy(alpha = if (isDark) 0.55f else 0.72f)),
                    contentAlignment = Alignment.Center
                ) {
                    if (coverUri != null) {
                        AsyncImage(
                            model = ImageRequest.Builder(context)
                                .data(coverUri)
                                .crossfade(true)
                                .build(),
                            contentDescription = node.label,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surface.copy(alpha = if (isDark) 0.38f else 0.78f),
                            modifier = Modifier.size(56.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = iconForNodeType(node.type),
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f),
                                    modifier = Modifier.size(26.dp)
                                )
                            }
                        }
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 11.dp, end = 11.dp, top = 9.dp, bottom = 11.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = node.label,
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            lineHeight = 18.sp
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )

                    if (node.summary.isNotBlank()) {
                        Text(
                            text = node.summary,
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontSize = 11.5.sp,
                                lineHeight = 15.sp
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    val meta = buildString {
                        val photoCount = previewMedia.size.coerceAtLeast(node.evidenceCount)
                        if (photoCount > 0) {
                            append("$photoCount ${if (photoCount == 1) "memory" else "memories"}")
                        }
                        if (dateStr.isNotBlank()) {
                            if (isNotEmpty()) append(" · ")
                            append(dateStr)
                        }
                    }
                    if (meta.isNotBlank()) {
                        Text(
                            text = meta,
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SwipeableMediaStack(
    previewMedia: List<MediaItem>,
    activeIndex: Int,
    onIndexChange: (Int) -> Unit,
    onOpenMedia: (MediaItem) -> Unit
) {
    val context = LocalContext.current
    val dragOffsetX = remember { Animatable(0f) }
    val dragOffsetY = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current.density

    val maxDepth = 3
    val maxVisibleIndex = (activeIndex + maxDepth).coerceAtMost(previewMedia.size - 1)
    val dragDistance = sqrt(dragOffsetX.value * dragOffsetX.value + dragOffsetY.value * dragOffsetY.value)
    val swipeProgress = (dragDistance / 350f).coerceIn(0f, 1f)

    for (i in maxVisibleIndex downTo activeIndex) {
        val depth = i - activeIndex
        val item = previewMedia[i]

        val cardScale = when (depth) {
            0 -> 1.0f
            1 -> 0.93f + (1.0f - 0.93f) * swipeProgress
            2 -> 0.86f + (0.93f - 0.86f) * swipeProgress
            else -> 0.80f + (0.86f - 0.80f) * swipeProgress
        }
        val cardRotZ = when (depth) {
            0 -> dragOffsetX.value * 0.04f
            1 -> 3.5f * (1f - swipeProgress)
            2 -> -4.5f + (3.5f - -4.5f) * swipeProgress
            else -> 5.5f + (-4.5f - 5.5f) * swipeProgress
        }
        val cardTransX = when (depth) {
            0 -> dragOffsetX.value
            1 -> (14f * density) * (1f - swipeProgress)
            2 -> (-16f * density) + ((14f * density) - (-16f * density)) * swipeProgress
            else -> (18f * density) + ((-16f * density) - (18f * density)) * swipeProgress
        }
        val cardTransY = when (depth) {
            0 -> dragOffsetY.value
            1 -> (8f * density) * (1f - swipeProgress)
            2 -> (16f * density) + ((8f * density) - (16f * density)) * swipeProgress
            else -> (24f * density) + ((16f * density) - (24f * density)) * swipeProgress
        }
        val cardAlpha = when (depth) {
            0 -> (1f - swipeProgress * 0.25f).coerceIn(0.75f, 1f)
            else -> (0.88f + 0.12f * swipeProgress).coerceIn(0.88f, 1f)
        }
        val cardElevation = when (depth) {
            0 -> 16.dp
            1 -> 10.dp
            2 -> 6.dp
            else -> 3.dp
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = cardScale
                    scaleY = cardScale
                    rotationZ = cardRotZ
                    translationX = cardTransX
                    translationY = cardTransY
                    alpha = cardAlpha
                },
            contentAlignment = Alignment.Center
        ) {
            val gestureMod = if (depth == 0) {
                Modifier.pointerInput(activeIndex, previewMedia.size) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        var hasMoved = false
                        var dragDeltaX = 0f
                        var dragDeltaY = 0f
                        val touchSlop = viewConfiguration.touchSlop

                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (change.changedToUp()) {
                                change.consume()
                                break
                            }
                            val posDelta = change.positionChange()
                            if (posDelta != Offset.Zero) {
                                dragDeltaX += posDelta.x
                                dragDeltaY += posDelta.y
                                if (sqrt(dragDeltaX * dragDeltaX + dragDeltaY * dragDeltaY) > touchSlop) {
                                    hasMoved = true
                                }
                                if (hasMoved) {
                                    change.consume()
                                    scope.launch {
                                        dragOffsetX.snapTo(dragOffsetX.value + posDelta.x)
                                        dragOffsetY.snapTo(dragOffsetY.value + posDelta.y)
                                    }
                                }
                            }
                        }

                        val offsetX = dragOffsetX.value
                        val offsetY = dragOffsetY.value
                        val totalDrag = sqrt(offsetX * offsetX + offsetY * offsetY)

                        if (!hasMoved || totalDrag < 45f) {
                            onOpenMedia(item)
                        } else if ((offsetX < -140f || offsetY < -150f) && activeIndex < previewMedia.size - 1) {
                            scope.launch {
                                val exitX = if (abs(offsetX) > 20f) (if (offsetX < 0) -1300f else 1300f) else 0f
                                val exitY = if (abs(offsetY) > 20f) (if (offsetY < 0) -1300f else 1300f) else 0f
                                launch { dragOffsetX.animateTo(exitX, tween(160)) }
                                launch { dragOffsetY.animateTo(exitY, tween(160)) }
                                delay(160)
                                onIndexChange((activeIndex + 1).coerceAtMost(previewMedia.size - 1))
                                dragOffsetX.snapTo(0f)
                                dragOffsetY.snapTo(0f)
                            }
                        } else if (offsetX > 140f && activeIndex > 0) {
                            scope.launch {
                                launch { dragOffsetX.animateTo(1300f, tween(160)) }
                                delay(160)
                                onIndexChange((activeIndex - 1).coerceAtLeast(0))
                                dragOffsetX.snapTo(0f)
                                dragOffsetY.snapTo(0f)
                            }
                        } else {
                            scope.launch {
                                launch { dragOffsetX.animateTo(0f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium)) }
                                launch { dragOffsetY.animateTo(0f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium)) }
                            }
                        }
                    }
                }
            } else {
                Modifier.clickable {
                    scope.launch {
                        dragOffsetX.snapTo(0f)
                        dragOffsetY.snapTo(0f)
                        onIndexChange(i)
                    }
                }
            }

            Surface(
                shape = RoundedCornerShape(26.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                shadowElevation = cardElevation,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                modifier = Modifier
                    .fillMaxSize()
                    .then(gestureMod)
            ) {
                AsyncImage(
                    model = ImageRequest.Builder(context)
                        .data(item.uri)
                        .crossfade(true)
                        .build(),
                    contentDescription = item.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    }
}

@Composable
private fun KnowledgeNodeStackDetailScreen(
    state: InspectedNodeState,
    previewMedia: List<MediaItem>,
    mediaByUri: Map<String, MediaItem>,
    mergeCandidates: List<KnowledgeNode>,
    pageBackground: Color,
    onClose: () -> Unit,
    onJumpToNode: (String) -> Unit,
    onOpenMedia: (MediaItem) -> Unit,
    onRenameNode: (String, String?) -> Unit,
    onMergeInto: (String) -> Unit,
    onDeleteNode: () -> Unit
) {
    val isDark = isSystemInDarkTheme()
    val node = state.node
    var isDrawerExpanded by remember(node.id) { mutableStateOf(true) }
    var currentIndex by remember(node.id) { mutableIntStateOf(0) }
    var menuExpanded by remember(node.id) { mutableStateOf(false) }
    var showRenameDialog by remember(node.id) { mutableStateOf(false) }
    var showMergeDialog by remember(node.id) { mutableStateOf(false) }
    var showDeleteConfirm by remember(node.id) { mutableStateOf(false) }
    val activeIndex = currentIndex.coerceIn(0, (previewMedia.size - 1).coerceAtLeast(0))

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(pageBackground)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
        ) {
            // Top bar matching Saved Library with curation overflow menu
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surface,
                    shadowElevation = 3.dp,
                    tonalElevation = 2.dp,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
                    modifier = Modifier.size(44.dp)
                ) {
                    IconButton(onClick = onClose) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surface,
                    shadowElevation = 3.dp,
                    tonalElevation = 2.dp,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
                    modifier = Modifier.height(40.dp)
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.padding(horizontal = 14.dp)
                    ) {
                        Text(
                            text = node.type.displayLabel,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                Box {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surface,
                        shadowElevation = 3.dp,
                        tonalElevation = 2.dp,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
                        modifier = Modifier.size(44.dp)
                    ) {
                        IconButton(onClick = { menuExpanded = true }) {
                            Icon(
                                imageVector = Icons.Default.MoreHoriz,
                                contentDescription = "More options",
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }

                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text(if (node.type == KnowledgeNodeType.NOTE) "Edit note" else "Rename") },
                            leadingIcon = { Icon(Icons.Default.Edit, null, modifier = Modifier.size(18.dp)) },
                            onClick = {
                                menuExpanded = false
                                showRenameDialog = true
                            }
                        )
                        if (mergeCandidates.isNotEmpty()) {
                            DropdownMenuItem(
                                text = { Text("Merge into…") },
                                leadingIcon = { Icon(Icons.Default.MergeType, null, modifier = Modifier.size(18.dp)) },
                                onClick = {
                                    menuExpanded = false
                                    showMergeDialog = true
                                }
                            )
                        }
                        DropdownMenuItem(
                            text = { Text("Delete") },
                            leadingIcon = { Icon(Icons.Default.DeleteOutline, null, modifier = Modifier.size(18.dp)) },
                            onClick = {
                                menuExpanded = false
                                showDeleteConfirm = true
                            }
                        )
                    }
                }
            }

            // Upper Interactive 3D Swipeable Photo Stack
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 28.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    if (previewMedia.isEmpty()) {
                        val palette = if (isDark) KnowledgeDeckPalettesDark[0] else KnowledgeDeckPalettesLight[0]
                        Surface(
                            shape = RoundedCornerShape(26.dp),
                            color = palette[0].copy(alpha = if (isDark) 0.6f else 0.85f),
                            shadowElevation = 10.dp,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                            modifier = Modifier
                                .fillMaxWidth(0.84f)
                                .aspectRatio(0.95f)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.surface.copy(alpha = if (isDark) 0.4f else 0.8f),
                                    modifier = Modifier.size(72.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = iconForNodeType(node.type),
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.size(34.dp)
                                        )
                                    }
                                }
                            }
                        }
                    } else {
                        SwipeableMediaStack(
                            previewMedia = previewMedia,
                            activeIndex = activeIndex,
                            onIndexChange = { currentIndex = it },
                            onOpenMedia = onOpenMedia
                        )
                    }
                }

                if (previewMedia.isNotEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.92f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                        modifier = Modifier.padding(top = 8.dp, bottom = 10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = "${activeIndex + 1}",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                                fontSize = 13.sp
                            )
                            Text(
                                text = " / ${previewMedia.size}",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 13.sp
                            )
                        }
                    }
                }
            }

            // Lower Collapsible Drawer Sheet with Grounded Claims, Related Insights & Connected Nodes
            Surface(
                shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp),
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 6.dp,
                shadowElevation = 20.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 380.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 20.dp)
                        .padding(bottom = 20.dp)
                        .animateContentSize()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { isDrawerExpanded = !isDrawerExpanded }
                            .padding(top = 12.dp, bottom = 4.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .width(40.dp)
                                .height(4.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                            modifier = Modifier.size(34.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = iconForNodeType(node.type),
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = node.label,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = if (isDrawerExpanded) 2 else 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${node.evidenceCount} ${if (node.evidenceCount == 1) "memory" else "memories"} · ${state.neighbors.size} links",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    if (isDrawerExpanded) {
                        if (node.summary.isNotBlank()) {
                            Text(
                                text = node.summary,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                lineHeight = 20.sp
                            )
                        }

                        if (state.groundedClaims.isNotEmpty()) {
                            Text(
                                text = "Grounded facts",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            state.groundedClaims.take(6).forEach { gc ->
                                val sourceMedia = mediaByUri[gc.claim.mediaUri]
                                Surface(
                                    onClick = { sourceMedia?.let(onOpenMedia) },
                                    enabled = sourceMedia != null,
                                    shape = RoundedCornerShape(14.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(3.dp)
                                        ) {
                                            Text(
                                                text = gc.claim.claimText,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                            val quote = gc.evidence?.quote?.takeIf { it.isNotBlank() && it != gc.claim.claimText }
                                            if (quote != null) {
                                                Text(
                                                    text = "“${quote.take(120)}”",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                            if (sourceMedia != null) {
                                                Text(
                                                    text = "Source: ${sourceMedia.name}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.primary,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                        if (sourceMedia != null) {
                                            Icon(
                                                imageVector = Icons.Default.ChevronRight,
                                                contentDescription = "Open source photo",
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        if (state.relatedInsights.isNotEmpty()) {
                            Text(
                                text = "Related insights",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            state.relatedInsights.take(3).forEach { ins ->
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        Text(
                                            text = ins.title,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (ins.body.isNotBlank()) {
                                            Text(
                                                text = ins.body,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        if (state.neighbors.isNotEmpty()) {
                            Text(
                                text = "Connected",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                items(state.neighbors.take(14), key = { it.node.id }) { conn ->
                                    Surface(
                                        onClick = { onJumpToNode(conn.node.id) },
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Icon(
                                                imageVector = iconForNodeType(conn.node.type),
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(14.dp)
                                            )
                                            Text(
                                                text = conn.node.label,
                                                style = MaterialTheme.typography.labelMedium,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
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

    if (showRenameDialog) {
        var editedLabel by remember(node.id) { mutableStateOf(node.label) }
        var editedSummary by remember(node.id) { mutableStateOf(node.summary) }
        AlertDialog(
            onDismissRequest = { showRenameDialog = false },
            title = { Text(if (node.type == KnowledgeNodeType.NOTE) "Edit Note" else "Rename ${node.type.displayLabel.removeSuffix("s")}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = editedLabel,
                        onValueChange = { editedLabel = it },
                        label = { Text(if (node.type == KnowledgeNodeType.NOTE) "Title" else "Name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = editedSummary,
                        onValueChange = { editedSummary = it },
                        label = { Text(if (node.type == KnowledgeNodeType.NOTE) "Note" else "Summary") },
                        minLines = 2,
                        maxLines = 5,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onRenameNode(editedLabel, editedSummary)
                        showRenameDialog = false
                    },
                    enabled = editedLabel.isNotBlank()
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { showRenameDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showMergeDialog) {
        AlertDialog(
            onDismissRequest = { showMergeDialog = false },
            title = { Text("Merge "${node.label}" into…") },
            text = {
                LazyColumn(
                    modifier = Modifier.heightIn(max = 280.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(mergeCandidates, key = { it.id }) { candidate ->
                        Surface(
                            onClick = {
                                showMergeDialog = false
                                onMergeInto(candidate.id)
                            },
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = candidate.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${candidate.evidenceCount}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { showMergeDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Delete "${node.label}"?") },
            text = { Text("This removes the entry and its graph links without affecting your photos.") },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteConfirm = false
                        onDeleteNode()
                    }
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun EmptyKnowledgeCard(
    title: String,
    cardBackground: Color,
    cardBorder: BorderStroke
) {
    Card(
        shape = RoundedCornerShape(26.dp),
        colors = CardDefaults.cardColors(containerColor = cardBackground),
        border = cardBorder,
        modifier = Modifier.fillMaxWidth()
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 22.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

private fun iconForNodeType(type: KnowledgeNodeType) = when (type) {
    KnowledgeNodeType.PERSON -> Icons.Default.Face
    KnowledgeNodeType.PLACE -> Icons.Default.Place
    KnowledgeNodeType.CONCEPT -> Icons.Default.Tag
    KnowledgeNodeType.EPISODE -> Icons.Default.CalendarMonth
    KnowledgeNodeType.NOTE -> Icons.Default.Notes
    KnowledgeNodeType.ALBUM -> Icons.Default.Photo
    KnowledgeNodeType.MEDIA -> Icons.Default.Photo
}
