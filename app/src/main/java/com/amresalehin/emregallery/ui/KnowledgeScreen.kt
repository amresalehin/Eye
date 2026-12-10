package com.amresalehin.emregallery.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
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
import com.amresalehin.emregallery.knowledge.KnowledgeInsight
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

    // Auto-bootstrap once when opening Knowledge for the first time with an empty graph
    LaunchedEffect(media.size, uiState.hasLoadedInitialSnapshot) {
        if (uiState.hasLoadedInitialSnapshot && media.isNotEmpty() && uiState.summary.totalNodes == 0 && !uiState.isConsolidating) {
            viewModel.syncAndConsolidate(media)
        }
    }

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
                                title = "No associative matches yet",
                                subtitle = "Try another topic, person, place, or tap Evolve to integrate new memories.",
                                cardBackground = cardBackground,
                                cardBorder = cardBorder
                            )
                        }
                    } else {
                        if (recall.activatedConcepts.isNotEmpty()) {
                            item {
                                Text(
                                    text = "Activated concepts & associations",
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
                                    text = "Recalled memories (${matchedMediaItems.size})",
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
                            // Interactive Constellation Graph Card
                            item {
                                KnowledgeConstellationCard(
                                    nodes = uiState.constellationNodes,
                                    edges = uiState.constellationEdges,
                                    cardBackground = cardBackground,
                                    cardBorder = cardBorder,
                                    onNodeTap = { viewModel.inspectNode(it.id) }
                                )
                            }

                            // Evolving Insights Header + Optional AI Synthesis Pill
                            item {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "Evolving Insights",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.weight(1f)
                                    )
                                    if (uiState.aiConfigured) {
                                        Surface(
                                            onClick = { viewModel.synthesizeWithAi() },
                                            enabled = !uiState.isSynthesizingAi,
                                            shape = CircleShape,
                                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                            border = cardBorder
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                if (uiState.isSynthesizingAi) {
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
                                                    text = if (uiState.isSynthesizingAi) "Synthesizing…" else "AI Synthesize",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            if (uiState.insights.isEmpty()) {
                                item {
                                    EmptyKnowledgeCard(
                                        title = "Your understanding builds over time",
                                        subtitle = "Tap Evolve to connect your photos, OCR text, people, places, and AI insights into an interconnected knowledge graph.",
                                        cardBackground = cardBackground,
                                        cardBorder = cardBorder
                                    )
                                }
                            } else {
                                items(uiState.insights, key = { it.id }) { insight ->
                                    KnowledgeInsightCard(
                                        insight = insight,
                                        cardBackground = cardBackground,
                                        cardBorder = cardBorder,
                                        onTogglePin = { viewModel.toggleInsightPin(insight.id) },
                                        onDelete = { viewModel.deleteInsight(insight.id) },
                                        onInspectFirstNode = {
                                            insight.relatedNodeIds.firstOrNull()?.let { viewModel.inspectNode(it) }
                                        }
                                    )
                                }
                            }

                            // Evolution Timeline
                            if (uiState.evolutionEvents.isNotEmpty()) {
                                item {
                                    Text(
                                        text = "Evolution Timeline",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                                    )
                                }
                                item {
                                    Card(
                                        shape = RoundedCornerShape(26.dp),
                                        colors = CardDefaults.cardColors(containerColor = cardBackground),
                                        border = cardBorder,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(16.dp),
                                            verticalArrangement = Arrangement.spacedBy(12.dp)
                                        ) {
                                            uiState.evolutionEvents.take(10).forEach { ev ->
                                                EvolutionEventRow(
                                                    event = ev,
                                                    onClick = { ev.nodeId?.let { viewModel.inspectNode(it) } }
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        KnowledgeTab.CONCEPTS -> {
                            nodeListSection(
                                nodes = uiState.concepts,
                                emptyTitle = "No concepts yet",
                                emptySubtitle = "Run Evolve after OCR, AI Vision, or tagging to extract interconnected concepts.",
                                cardBackground = cardBackground,
                                cardBorder = cardBorder,
                                onClick = { viewModel.inspectNode(it.id) }
                            )
                        }

                        KnowledgeTab.EPISODES -> {
                            nodeListSection(
                                nodes = uiState.episodes,
                                emptyTitle = "No life chapters yet",
                                emptySubtitle = "Tap Evolve to group temporally and spatially coherent memories into chapters.",
                                cardBackground = cardBackground,
                                cardBorder = cardBorder,
                                onClick = { viewModel.inspectNode(it.id) }
                            )
                        }

                        KnowledgeTab.PEOPLE -> {
                            nodeListSection(
                                nodes = uiState.people,
                                emptyTitle = "No people linked yet",
                                emptySubtitle = "Named people from face clustering or manual tags appear here with their connections.",
                                cardBackground = cardBackground,
                                cardBorder = cardBorder,
                                onClick = { viewModel.inspectNode(it.id) }
                            )
                        }

                        KnowledgeTab.PLACES -> {
                            nodeListSection(
                                nodes = uiState.places,
                                emptyTitle = "No places mapped yet",
                                emptySubtitle = "Photos with resolved locations build spatial clusters in your knowledge graph.",
                                cardBackground = cardBackground,
                                cardBorder = cardBorder,
                                onClick = { viewModel.inspectNode(it.id) }
                            )
                        }

                        KnowledgeTab.NOTES -> {
                            nodeListSection(
                                nodes = uiState.notes,
                                emptyTitle = "No personal notes yet",
                                emptySubtitle = "Tap + to record reflections or ideas — they automatically link to matching people, places, and concepts.",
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
            title = { Text("Add Knowledge Note") },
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
                        label = { Text("Thought, reflection, or connection…") },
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
                    Text("Save & Link")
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
    emptySubtitle: String,
    cardBackground: Color,
    cardBorder: BorderStroke,
    onClick: (KnowledgeNode) -> Unit
) {
    if (nodes.isEmpty()) {
        item {
            EmptyKnowledgeCard(
                title = emptyTitle,
                subtitle = emptySubtitle,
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
private fun KnowledgeConstellationCard(
    nodes: List<KnowledgeNode>,
    edges: List<KnowledgeEdge>,
    cardBackground: Color,
    cardBorder: BorderStroke,
    onNodeTap: (KnowledgeNode) -> Unit
) {
    Card(
        shape = RoundedCornerShape(26.dp),
        colors = CardDefaults.cardColors(containerColor = cardBackground),
        border = cardBorder,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.Default.AutoAwesome,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Living Knowledge Constellation",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "Tap any node",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(10.dp))

            if (nodes.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(140.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "No interconnected nodes yet",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                var canvasSize by remember { mutableStateOf(IntSize.Zero) }
                val tapRadiusPx = with(LocalDensity.current) { 28.dp.toPx() }
                val primaryColor = MaterialTheme.colorScheme.primary
                val secondaryColor = MaterialTheme.colorScheme.secondary
                val tertiaryColor = MaterialTheme.colorScheme.tertiary
                val outlineColor = MaterialTheme.colorScheme.outlineVariant

                val positions = remember(nodes, canvasSize) {
                    computeConstellationPositions(nodes, canvasSize.width.toFloat(), canvasSize.height.toFloat())
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(210.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.65f))
                        .onSizeChanged { canvasSize = it }
                        .pointerInput(nodes, positions) {
                            detectTapGestures { offset ->
                                val hit = nodes.minByOrNull { n ->
                                    val p = positions[n.id] ?: Offset(-1000f, -1000f)
                                    hypot(p.x - offset.x, p.y - offset.y)
                                }
                                if (hit != null) {
                                    val p = positions[hit.id]
                                    if (p != null && hypot(p.x - offset.x, p.y - offset.y) <= tapRadiusPx) {
                                        onNodeTap(hit)
                                    }
                                }
                            }
                        }
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        // Draw associative edges first
                        for (edge in edges) {
                            val p1 = positions[edge.sourceId] ?: continue
                            val p2 = positions[edge.targetId] ?: continue
                            val alpha = (0.18f + (edge.weight / 8f).coerceAtMost(0.55f))
                            drawLine(
                                color = outlineColor.copy(alpha = alpha),
                                start = p1,
                                end = p2,
                                strokeWidth = (1.1f + edge.evidenceCount * 0.25f).coerceAtMost(3.2f)
                            )
                        }
                        // Draw nodes scaled by memory salience
                        for (node in nodes) {
                            val center = positions[node.id] ?: continue
                            val salience = KnowledgeMemoryDynamics.normalizedSalience(node.effectiveActivation())
                            val radius = 7f + salience * 11f
                            val nodeColor = when (node.type) {
                                KnowledgeNodeType.PERSON -> primaryColor
                                KnowledgeNodeType.PLACE -> tertiaryColor
                                KnowledgeNodeType.EPISODE -> secondaryColor
                                KnowledgeNodeType.NOTE -> Color(0xFFD97706)
                                else -> primaryColor.copy(alpha = 0.78f)
                            }
                            drawCircle(
                                color = nodeColor.copy(alpha = 0.22f),
                                radius = radius + 4.5f,
                                center = center
                            )
                            drawCircle(
                                color = nodeColor,
                                radius = radius,
                                center = center
                            )
                        }
                    }

                    // Crisp floating chips for top 6 hubs so the constellation is immediately readable
                    Row(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        nodes.take(6).forEach { node ->
                            Surface(
                                onClick = { onNodeTap(node) },
                                shape = CircleShape,
                                color = cardBackground.copy(alpha = 0.92f),
                                border = cardBorder
                            ) {
                                Text(
                                    text = node.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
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
    val cy = (height - 32f) / 2f
    val maxRx = (width * 0.41f).coerceAtLeast(30f)
    val maxRy = (height * 0.36f).coerceAtLeast(30f)

    val result = LinkedHashMap<String, Offset>(nodes.size)
    nodes.forEachIndexed { idx, node ->
        if (idx == 0) {
            result[node.id] = Offset(cx, cy)
        } else {
            val ring = if (idx <= 7) 0.54f else 0.92f
            val ringIndex = if (idx <= 7) idx - 1 else idx - 8
            val ringCount = if (idx <= 7) minOf(7, nodes.size - 1) else maxOf(1, nodes.size - 8)
            val angle = (2.0 * PI * ringIndex / ringCount) + (if (idx > 7) 0.35 else 0.0)
            val x = cx + (cos(angle) * maxRx * ring).toFloat()
            val y = cy + (sin(angle) * maxRy * ring).toFloat()
            result[node.id] = Offset(x, y)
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
private fun KnowledgeInsightCard(
    insight: KnowledgeInsight,
    cardBackground: Color,
    cardBorder: BorderStroke,
    onTogglePin: () -> Unit,
    onDelete: () -> Unit,
    onInspectFirstNode: () -> Unit
) {
    Card(
        onClick = onInspectFirstNode,
        shape = RoundedCornerShape(26.dp),
        colors = CardDefaults.cardColors(containerColor = cardBackground),
        border = cardBorder,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh
                ) {
                    Text(
                        text = insight.category.displayLabel,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
                Spacer(Modifier.weight(1f))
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
            Spacer(Modifier.height(8.dp))
            Text(
                text = insight.title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = insight.body,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                lineHeight = 19.sp
            )
        }
    }
}

@Composable
private fun EvolutionEventRow(
    event: KnowledgeEvolutionEvent,
    onClick: () -> Unit
) {
    val dateFmt = remember { SimpleDateFormat("MMM d", Locale.US) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = event.nodeId != null, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            Icons.Default.History,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(16.dp)
        )
        Spacer(Modifier.width(10.dp))
        Text(
            text = event.summary,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(1f),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        if (event.timestampMillis > 0L) {
            Spacer(Modifier.width(8.dp))
            Text(
                text = dateFmt.format(Date(event.timestampMillis)),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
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
                text = "Connected in your knowledge graph",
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
                text = "Grounded memories (${linkedMedia.size})",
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
    subtitle: String,
    cardBackground: Color,
    cardBorder: BorderStroke
) {
    Card(
        shape = RoundedCornerShape(26.dp),
        colors = CardDefaults.cardColors(containerColor = cardBackground),
        border = cardBorder,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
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
