package com.amresalehin.emregallery.ui

import android.graphics.Paint
import android.graphics.Typeface
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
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
            // Theme-aware inverseSurface Filter Pills
            if (uiState.searchQuery.isBlank()) {
                item(key = "knowledge_tabs") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        KnowledgeTab.entries.forEach { tab ->
                            val selected = uiState.selectedTab == tab
                            Surface(
                                onClick = { viewModel.selectTab(tab) },
                                shape = CircleShape,
                                color = if (selected) MaterialTheme.colorScheme.inverseSurface else cardBackground,
                                border = if (selected) null else cardBorder
                            ) {
                                Text(
                                    text = tab.label,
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
                    when (uiState.selectedTab) {
                        KnowledgeTab.OVERVIEW -> {
                            // Constellation Entry Card -> opens dedicated full-screen ConstellationScreen
                            item {
                                KnowledgeConstellationEntryCard(
                                    nodeCount = uiState.constellationNodes.size,
                                    edgeCount = uiState.constellationEdges.size,
                                    cardBackground = cardBackground,
                                    cardBorder = cardBorder,
                                    onClick = { showConstellationScreen = true }
                                )
                            }

                            // Grouped Overview cards: header + Constellation-style icon inside the card outline, with inline image previews
                            val categoryOrder = listOf(
                                KnowledgeInsightCategory.THEME,
                                KnowledgeInsightCategory.CHAPTER,
                                KnowledgeInsightCategory.CONNECTION,
                                KnowledgeInsightCategory.TREND,
                                KnowledgeInsightCategory.AI_SYNTHESIS,
                                KnowledgeInsightCategory.NOTE
                            )
                            val groupedInsights = categoryOrder.mapNotNull { category ->
                                val matching = uiState.insights.filter { it.category == category }
                                if (matching.isEmpty()) null else category to matching
                            }
                            val hasSynthesisSection = groupedInsights.any { it.first == KnowledgeInsightCategory.AI_SYNTHESIS }

                            if (groupedInsights.isEmpty() && !uiState.aiConfigured) {
                                item(key = "empty_overview_insights") {
                                    EmptyKnowledgeCard(
                                        title = "No clusters or chapters yet",
                                        cardBackground = cardBackground,
                                        cardBorder = cardBorder
                                    )
                                }
                            } else {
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

                                // Entry card for AI Synthesis when AI is configured and no synthesis exists yet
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

                        KnowledgeTab.CONCEPTS -> {
                            nodeListSection(
                                nodes = uiState.concepts,
                                emptyTitle = "No concepts yet",
                                cardBackground = cardBackground,
                                cardBorder = cardBorder,
                                onClick = { viewModel.inspectNode(it.id) }
                            )
                        }

                        KnowledgeTab.EPISODES -> {
                            nodeListSection(
                                nodes = uiState.episodes,
                                emptyTitle = "No chapters yet",
                                cardBackground = cardBackground,
                                cardBorder = cardBorder,
                                onClick = { viewModel.inspectNode(it.id) }
                            )
                        }

                        KnowledgeTab.PEOPLE -> {
                            nodeListSection(
                                nodes = uiState.people,
                                emptyTitle = "No people yet",
                                cardBackground = cardBackground,
                                cardBorder = cardBorder,
                                onClick = { viewModel.inspectNode(it.id) }
                            )
                        }

                        KnowledgeTab.PLACES -> {
                            nodeListSection(
                                nodes = uiState.places,
                                emptyTitle = "No places yet",
                                cardBackground = cardBackground,
                                cardBorder = cardBorder,
                                onClick = { viewModel.inspectNode(it.id) }
                            )
                        }

                        KnowledgeTab.NOTES -> {
                            nodeListSection(
                                nodes = uiState.notes,
                                emptyTitle = "No notes yet",
                                cardBackground = cardBackground,
                                cardBorder = cardBorder,
                                onClick = { viewModel.inspectNode(it.id) }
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

    // Node Inspector Bottom Sheet
    val inspected = uiState.inspectedNode
    if (inspected != null) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { viewModel.closeNodeInspector() },
            sheetState = sheetState,
            containerColor = cardBackground
        ) {
            NodeInspectorContent(
                state = inspected,
                mediaByUri = mediaByUri,
                onJumpToNode = { viewModel.inspectNode(it) },
                onOpenMedia = { item, list ->
                    viewModel.closeNodeInspector()
                    onOpenMedia(item, list)
                }
            )
        }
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

private fun androidx.compose.foundation.lazy.LazyListScope.nodeListSection(
    nodes: List<KnowledgeNode>,
    emptyTitle: String,
    cardBackground: Color,
    cardBorder: BorderStroke,
    onClick: (KnowledgeNode) -> Unit
) {
    if (nodes.isEmpty()) {
        item {
            EmptyKnowledgeCard(
                title = emptyTitle,
                cardBackground = cardBackground,
                cardBorder = cardBorder
            )
        }
    } else {
        items(nodes, key = { it.id }) { node ->
            KnowledgeNodeRowCard(
                node = node,
                subtitleOverride = null,
                cardBackground = cardBackground,
                cardBorder = cardBorder,
                onClick = { onClick(node) }
            )
        }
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

    val positions = remember(visibleNodes, canvasSize) {
        computeConstellationPositions(
            visibleNodes,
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
                        val salience = KnowledgeMemoryDynamics.normalizedSalience(node.effectiveActivation())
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
    width: Float,
    height: Float
): Map<String, Offset> {
    if (nodes.isEmpty() || width <= 10f || height <= 10f) return emptyMap()
    val cx = width / 2f
    val cy = height / 2f
    val maxRx = (width * 0.42f).coerceAtLeast(80f)
    val maxRy = (height * 0.34f).coerceAtLeast(80f)

    val result = LinkedHashMap<String, Offset>(nodes.size)
    nodes.forEachIndexed { idx, node ->
        if (idx == 0) {
            result[node.id] = Offset(cx, cy)
        } else if (idx <= 6) {
            val count = minOf(6, nodes.size - 1)
            val angle = (2.0 * PI * (idx - 1) / count) - PI / 2.0
            result[node.id] = Offset(
                cx + (cos(angle) * maxRx * 0.52f).toFloat(),
                cy + (sin(angle) * maxRy * 0.52f).toFloat()
            )
        } else {
            val ringIndex = idx - 7
            val ringCount = maxOf(1, nodes.size - 7)
            val angle = (2.0 * PI * ringIndex / ringCount) + 0.35
            result[node.id] = Offset(
                cx + (cos(angle) * maxRx * 0.94f).toFloat(),
                cy + (sin(angle) * maxRy * 0.94f).toFloat()
            )
        }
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

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(pageBackground)
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = statusBarTop + 72.dp,
                bottom = navBarBottom + 24.dp
            ),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (insights.isEmpty()) {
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
            } else {
                item(key = "category_insights_card") {
                    Card(
                        shape = RoundedCornerShape(26.dp),
                        colors = CardDefaults.cardColors(containerColor = cardBackground),
                        border = cardBorder,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            insights.forEachIndexed { idx, insight ->
                                val previewMedia = remember(insight.id, insightPreviewUris, mediaByUri) {
                                    (insightPreviewUris[insight.id] ?: insight.sourceUris)
                                        .mapNotNull { mediaByUri[it] }
                                        .take(6)
                                }
                                KnowledgeInsightRow(
                                    insight = insight,
                                    previewMedia = previewMedia,
                                    onTogglePin = { onTogglePin(insight.id) },
                                    onDelete = { onDelete(insight.id) },
                                    onInspectFirstNode = { onInspectFirstNode(insight) },
                                    onOpenMedia = onOpenMedia
                                )
                                if (idx < insights.lastIndex) {
                                    HorizontalDivider(
                                        modifier = Modifier.padding(horizontal = 18.dp),
                                        thickness = 1.dp,
                                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f)
                                    )
                                }
                            }
                        }
                    }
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

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(pageBackground)
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = statusBarTop + 72.dp,
                bottom = navBarBottom + 24.dp
            ),
            verticalArrangement = Arrangement.spacedBy(14.dp)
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
                item(key = "timeline_events_card") {
                    Card(
                        shape = RoundedCornerShape(26.dp),
                        colors = CardDefaults.cardColors(containerColor = cardBackground),
                        border = cardBorder,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 16.dp)
                        ) {
                            events.forEachIndexed { idx, ev ->
                                EvolutionEventRow(
                                    event = ev,
                                    isFirst = idx == 0,
                                    isLast = idx == events.lastIndex,
                                    onClick = { onEventClick(ev) }
                                )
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
private fun KnowledgeCardHeader(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    trailing: (@Composable () -> Unit)? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
            modifier = Modifier.size(44.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(21.dp)
                )
            }
        }
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(10.dp))
            trailing()
        }
    }
}

@Composable
private fun KnowledgeCategorySectionCard(
    category: KnowledgeInsightCategory,
    insights: List<KnowledgeInsight>,
    insightPreviewUris: Map<String, List<String>>,
    mediaByUri: Map<String, MediaItem>,
    cardBackground: Color,
    cardBorder: BorderStroke,
    showSynthesizeAction: Boolean,
    isSynthesizingAi: Boolean,
    onSynthesizeAi: () -> Unit,
    onTogglePin: (String) -> Unit,
    onDelete: (String) -> Unit,
    onInspectFirstNode: (KnowledgeInsight) -> Unit,
    onOpenMedia: (MediaItem, List<MediaItem>) -> Unit
) {
    val subtitle = if (insights.isNotEmpty()) {
        "${insights.size} ${if (insights.size == 1) "item" else "items"}"
    } else null

    Card(
        shape = RoundedCornerShape(26.dp),
        colors = CardDefaults.cardColors(containerColor = cardBackground),
        border = cardBorder,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            KnowledgeCardHeader(
                icon = sectionIconForInsightCategory(category),
                title = sectionTitleForInsightCategory(category),
                subtitle = subtitle,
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

            if (insights.isNotEmpty()) {
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 18.dp),
                    thickness = 1.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                )

                insights.forEachIndexed { idx, insight ->
                    val previewMedia = remember(insight.id, insightPreviewUris, mediaByUri) {
                        (insightPreviewUris[insight.id] ?: insight.sourceUris)
                            .mapNotNull { mediaByUri[it] }
                            .take(6)
                    }
                    KnowledgeInsightRow(
                        insight = insight,
                        previewMedia = previewMedia,
                        onTogglePin = { onTogglePin(insight.id) },
                        onDelete = { onDelete(insight.id) },
                        onInspectFirstNode = { onInspectFirstNode(insight) },
                        onOpenMedia = onOpenMedia
                    )
                    if (idx < insights.lastIndex) {
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 18.dp),
                            thickness = 1.dp,
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun KnowledgeInsightRow(
    insight: KnowledgeInsight,
    previewMedia: List<MediaItem>,
    onTogglePin: () -> Unit,
    onDelete: () -> Unit,
    onInspectFirstNode: () -> Unit,
    onOpenMedia: (MediaItem, List<MediaItem>) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onInspectFirstNode)
            .padding(horizontal = 18.dp, vertical = 14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = insight.title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            IconButton(onClick = onTogglePin, modifier = Modifier.size(30.dp)) {
                Icon(
                    Icons.Default.PushPin,
                    contentDescription = if (insight.isPinned) "Unpin" else "Pin",
                    tint = if (insight.isPinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp)
                )
            }
            if (insight.isUserAuthored) {
                IconButton(onClick = onDelete, modifier = Modifier.size(30.dp)) {
                    Icon(
                        Icons.Default.Delete,
                        contentDescription = "Delete note",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
        if (insight.body.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = insight.body,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                lineHeight = 19.sp
            )
        }
        if (previewMedia.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                items(previewMedia, key = { it.uri }) { item ->
                    AsyncImage(
                        model = item.uri,
                        contentDescription = item.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(68.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { onOpenMedia(item, previewMedia) }
                    )
                }
            }
        }
    }
}

@Composable
private fun EvolutionEventRow(
    event: KnowledgeEvolutionEvent,
    isFirst: Boolean,
    isLast: Boolean,
    onClick: () -> Unit
) {
    val dateFmt = remember { SimpleDateFormat("MMM d", Locale.US) }
    val railColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
    val nodeColor = when (event.eventType) {
        KnowledgeEvolutionType.CONCEPT_EMERGED -> MaterialTheme.colorScheme.primary
        KnowledgeEvolutionType.EPISODE_CONSOLIDATED -> MaterialTheme.colorScheme.secondary
        KnowledgeEvolutionType.CONNECTION_STRENGTHENED -> MaterialTheme.colorScheme.tertiary
        KnowledgeEvolutionType.INSIGHT_SYNTHESIZED -> MaterialTheme.colorScheme.primary
        KnowledgeEvolutionType.NOTE_RECORDED -> Color(0xFFD97706)
    }
    val typeTag = when (event.eventType) {
        KnowledgeEvolutionType.CONCEPT_EMERGED -> "Concept"
        KnowledgeEvolutionType.EPISODE_CONSOLIDATED -> "Chapter"
        KnowledgeEvolutionType.CONNECTION_STRENGTHENED -> "Link"
        KnowledgeEvolutionType.INSIGHT_SYNTHESIZED -> "Synthesis"
        KnowledgeEvolutionType.NOTE_RECORDED -> "Note"
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .clickable(enabled = event.nodeId != null, onClick = onClick)
    ) {
        // Continuous vertical thread rail + glowing node dot
        Column(
            modifier = Modifier
                .width(20.dp)
                .fillMaxHeight(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .width(2.dp)
                    .height(4.dp)
                    .background(if (isFirst) Color.Transparent else railColor)
            )
            Box(
                modifier = Modifier
                    .size(16.dp)
                    .clip(CircleShape)
                    .background(nodeColor.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(nodeColor)
                )
            }
            Box(
                modifier = Modifier
                    .width(2.dp)
                    .weight(1f)
                    .background(if (isLast) Color.Transparent else railColor)
            )
        }

        // Right-hand threaded content column
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = 12.dp, bottom = if (isLast) 0.dp else 18.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (event.timestampMillis > 0L) {
                    Text(
                        text = dateFmt.format(Date(event.timestampMillis)),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "·",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text(
                    text = typeTag,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    color = nodeColor
                )
            }
            Spacer(Modifier.height(3.dp))
            Text(
                text = event.summary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                lineHeight = 19.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun NodeInspectorContent(
    state: InspectedNodeState,
    mediaByUri: Map<String, MediaItem>,
    onJumpToNode: (String) -> Unit,
    onOpenMedia: (MediaItem, List<MediaItem>) -> Unit
) {
    val dateFmt = remember { SimpleDateFormat("MMM d, yyyy", Locale.US) }
    val node = state.node
    val linkedMedia = remember(state.linkedMediaUris, mediaByUri) {
        state.linkedMediaUris.mapNotNull { mediaByUri[it] }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                iconForNodeType(node.type),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(22.dp)
            )
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = node.label,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "${node.type.displayLabel} · ${node.evidenceCount} sightings · ${(node.confidence * 100).toInt()}% confidence",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        if (node.summary.isNotBlank()) {
            Text(
                text = node.summary,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
        }

        if (node.firstSeenMillis > 0L && node.lastSeenMillis > 0L) {
            Text(
                text = "Memory span: ${dateFmt.format(Date(node.firstSeenMillis))} → ${dateFmt.format(Date(node.lastSeenMillis))}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        if (state.neighbors.isNotEmpty()) {
            Text(
                text = "Connected",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold
            )
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(state.neighbors.take(16), key = { "${it.node.id}_${it.edge.relationType.id}" }) { conn ->
                    Surface(
                        onClick = { onJumpToNode(conn.node.id) },
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                iconForNodeType(conn.node.type),
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = conn.node.label,
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }

        if (linkedMedia.isNotEmpty()) {
            Text(
                text = "Memories (${linkedMedia.size})",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold
            )
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(linkedMedia, key = { it.uri }) { item ->
                    AsyncImage(
                        model = item.uri,
                        contentDescription = item.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(84.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onOpenMedia(item, linkedMedia) }
                    )
                }
            }
        }
        Spacer(Modifier.height(12.dp))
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
