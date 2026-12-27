package com.amresalehin.emregallery.intelligence.graph

import com.amresalehin.emregallery.intelligence.indexing.IndexingCardIssuesSection
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteForever
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.amresalehin.emregallery.IndexingForegroundService
import com.amresalehin.emregallery.studio.backup.BackupRestoreEvents
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.NumberFormat
import kotlin.math.roundToInt
import com.amresalehin.emregallery.files.explorer.CenteredScrollablePillRow
import com.amresalehin.emregallery.people.ui.IndexingCardAction
import com.amresalehin.emregallery.people.ui.IndexingCardActionButtonGrid

@Composable
private fun KnowledgeGraphIcon(
    modifier: Modifier = Modifier,
    tint: Color = Color.Unspecified
) {
    Box(
        modifier = modifier.size(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val strokeWidth = 1.6.dp.toPx()
            val cornerLength = 4.5.dp.toPx()
            val w = size.width
            val h = size.height

            // Match the scanner-frame corners used by OCR, Vision, Search, Face, and Knowledge icons.
            drawLine(tint, androidx.compose.ui.geometry.Offset(0f, 0f), androidx.compose.ui.geometry.Offset(cornerLength, 0f), strokeWidth)
            drawLine(tint, androidx.compose.ui.geometry.Offset(0f, 0f), androidx.compose.ui.geometry.Offset(0f, cornerLength), strokeWidth)

            drawLine(tint, androidx.compose.ui.geometry.Offset(w, 0f), androidx.compose.ui.geometry.Offset(w - cornerLength, 0f), strokeWidth)
            drawLine(tint, androidx.compose.ui.geometry.Offset(w, 0f), androidx.compose.ui.geometry.Offset(w, cornerLength), strokeWidth)

            drawLine(tint, androidx.compose.ui.geometry.Offset(0f, h), androidx.compose.ui.geometry.Offset(cornerLength, h), strokeWidth)
            drawLine(tint, androidx.compose.ui.geometry.Offset(0f, h), androidx.compose.ui.geometry.Offset(0f, h - cornerLength), strokeWidth)

            drawLine(tint, androidx.compose.ui.geometry.Offset(w, h), androidx.compose.ui.geometry.Offset(w - cornerLength, h), strokeWidth)
            drawLine(tint, androidx.compose.ui.geometry.Offset(w, h), androidx.compose.ui.geometry.Offset(w, h - cornerLength), strokeWidth)
        }
        Icon(
            imageVector = Icons.Outlined.Layers,
            contentDescription = null,
            modifier = Modifier.size(14.dp),
            tint = tint
        )
    }
}

/**
 * Dedicated Indexing Status card for the Visual Knowledge Graph (`KnowledgeGraphStore`).
 * Matches `OcrIndexingCard`, `AiIndexingCard`, `SemanticIndexingCard`, `FaceRecognitionCard`,
 * and `KnowledgeVaultIndexingCard` in header layout, corner box pause/resume/rerun behavior,
 * expand chevron, inset 2dp divider progress bar, and shared `IndexingCardActionButtonGrid`.
 */
@Composable
fun KnowledgeGraphIndexingCard(
    cardBackground: Color,
    cardBorder: BorderStroke,
    numberFormat: NumberFormat,
    modifier: Modifier = Modifier,
    refreshTrigger: Int = 0
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val restoreVersion by BackupRestoreEvents.restoreVersion.collectAsStateWithLifecycle()
    val kgStore = remember(context, restoreVersion) {
        KnowledgeGraphStore.getInstance(context.applicationContext)
    }
    val kgVersion by KnowledgeGraphEvents.version.collectAsState()
    val allTaskStates by IndexingForegroundService.taskStates.collectAsState()
    val graphTask = allTaskStates[IndexingForegroundService.TASK_VISUAL_GRAPH]

    var expanded by rememberSaveable { mutableStateOf(false) }
    var stats by remember { mutableStateOf(KnowledgeGraphStats(0, 0, emptyMap())) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var lastError by remember { mutableStateOf<String?>(null) }
    var glinerInstalled by remember { mutableStateOf(false) }
    var isClearing by remember { mutableStateOf(false) }

    val isTaskActive = graphTask?.running == true
    val isPaused = isTaskActive && graphTask?.paused == true
    val isRunning = isTaskActive && !isPaused
    val progressCurrent = graphTask?.processed ?: 0
    val progressTotal = graphTask?.total ?: 0
    val runModeLabel = graphTask?.stage.orEmpty()
    val failedCount = graphTask?.failed ?: 0
    val isDownloadingGliner = isTaskActive && runModeLabel == "Downloading GLiNER"

    LaunchedEffect(kgVersion, restoreVersion, refreshTrigger, graphTask?.running, graphTask?.stage) {
        val (loadedStats, hasGliner) = withContext(Dispatchers.IO) {
            runCatching {
                kgStore.getGraphStats() to GlinerOnnxNerEngine.isInstalled(context.applicationContext)
            }.getOrDefault(stats to glinerInstalled)
        }
        stats = loadedStats
        glinerInstalled = hasGliner
    }

    LaunchedEffect(graphTask?.running, graphTask?.error, graphTask?.stage, graphTask?.currentItemStatus) {
        val taskError = graphTask?.error
        when {
            !taskError.isNullOrBlank() && taskError != "Cancelled" -> {
                lastError = taskError
                statusMessage = null
            }
            taskError == "Cancelled" -> {
                lastError = null
                statusMessage = "Stopped"
            }
            isTaskActive -> {
                lastError = null
                statusMessage = graphTask?.currentItemStatus?.takeIf { it.isNotBlank() }
                    ?: graphTask?.stage?.takeIf { it.isNotBlank() }
            }
            graphTask?.stage?.endsWith("complete", ignoreCase = true) == true ||
                graphTask?.stage == "GLiNER ready" ||
                graphTask?.stage == "GLiNER removed" -> {
                lastError = null
                statusMessage = graphTask?.currentItemStatus?.takeIf { it.isNotBlank() }
                    ?: graphTask?.stage.orEmpty()
            }
        }
    }

    val rawProgress = if (isTaskActive && progressTotal > 0) {
        (progressCurrent.toFloat() / progressTotal.toFloat()).coerceIn(0f, 1f)
    } else if (!isTaskActive && stats.totalEntities > 0) {
        1f
    } else {
        0f
    }
    val progressPercent = when {
        isDownloadingGliner -> (rawProgress * 100f).roundToInt().coerceIn(0, 100)
        progressTotal <= 0 -> 0
        progressCurrent >= progressTotal -> 100
        else -> (rawProgress * 100f).toInt().coerceIn(0, 99)
    }
    val animatedProgress by animateFloatAsState(targetValue = rawProgress, label = "kg_index_progress")
    val isCompleted = !isTaskActive && stats.totalEntities > 0

    fun startOperation(mode: String) {
        if (isTaskActive || isClearing) return
        lastError = null
        statusMessage = null
        IndexingForegroundService.startVisualGraph(context.applicationContext, mode)
    }

    fun startRebuildFromVault() {
        startOperation(IndexingForegroundService.VISUAL_GRAPH_MODE_REBUILD)
    }

    fun startBatchAiEnrich() {
        startOperation(IndexingForegroundService.VISUAL_GRAPH_MODE_ENRICH)
    }

    fun startDeduplicate() {
        startOperation(IndexingForegroundService.VISUAL_GRAPH_MODE_DEDUPE)
    }

    fun toggleGlinerModel() {
        startOperation(
            if (glinerInstalled) {
                IndexingForegroundService.VISUAL_GRAPH_MODE_GLINER_REMOVE
            } else {
                IndexingForegroundService.VISUAL_GRAPH_MODE_GLINER_DOWNLOAD
            }
        )
    }

    fun togglePause() {
        if (!isTaskActive) return
        if (isPaused) {
            IndexingForegroundService.resume(context.applicationContext, IndexingForegroundService.TASK_VISUAL_GRAPH)
        } else {
            IndexingForegroundService.pause(context.applicationContext, IndexingForegroundService.TASK_VISUAL_GRAPH)
        }
    }

    fun stopOperation() {
        if (!isTaskActive) return
        statusMessage = "Stopping…"
        IndexingForegroundService.cancel(context.applicationContext, IndexingForegroundService.TASK_VISUAL_GRAPH)
    }

    fun clearGraphData() {
        if (isTaskActive || isClearing) return
        isClearing = true
        lastError = null
        scope.launch {
            withContext(Dispatchers.IO) {
                kgStore.clearAll()
                IndexingForegroundService.clearIdleTaskSnapshot(
                    context.applicationContext,
                    IndexingForegroundService.TASK_VISUAL_GRAPH
                )
            }
            stats = KnowledgeGraphStats(0, 0, emptyMap())
            statusMessage = "Graph data cleared"
            isClearing = false
        }
    }

    Card(
        shape = RoundedCornerShape(26.dp),
        colors = CardDefaults.cardColors(containerColor = cardBackground),
        border = cardBorder,
        modifier = modifier
            .fillMaxWidth()
            .testTag("knowledge_graph_card")
    ) {
        val failedSuffix = if (failedCount > 0) " · ${numberFormat.format(failedCount)} failed" else ""
        val graphSubtitle = when {
            isPaused && isDownloadingGliner -> "Paused · $progressPercent%"
            isDownloadingGliner -> "Downloading GLiNER · $progressPercent%"
            isPaused -> if (progressTotal > 0) {
                "Paused · ${numberFormat.format(progressCurrent)} / ${numberFormat.format(progressTotal)}$failedSuffix"
            } else {
                "Paused"
            }
            isTaskActive -> if (progressTotal > 0) {
                "${runModeLabel.ifBlank { "Building" }} · ${numberFormat.format(progressCurrent)} / ${numberFormat.format(progressTotal)}$failedSuffix"
            } else {
                runModeLabel.ifBlank { "Working…" }
            }
            stats.totalEntities > 0 || stats.totalRelations > 0 ->
                "${numberFormat.format(stats.totalEntities)} nodes · ${numberFormat.format(stats.totalRelations)} links"
            else -> "Not built yet"
        }
        Column(modifier = Modifier.fillMaxWidth()) {
            // Header Row: Icon, Title + Marquee Subtitle, Dynamic Corner Box
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .padding(start = 18.dp, end = 10.dp, top = 18.dp, bottom = 18.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                    modifier = Modifier.size(46.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        KnowledgeGraphIcon(tint = MaterialTheme.colorScheme.onSurface)
                    }
                }

                Spacer(Modifier.width(16.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Graph",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = graphSubtitle,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        ),
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .fillMaxWidth()
                            .basicMarquee(iterations = Int.MAX_VALUE)
                            .testTag("knowledge_graph_status_subtitle")
                    )
                }

                if (isTaskActive) {
                    IconButton(
                        onClick = { stopOperation() },
                        modifier = Modifier
                            .size(34.dp)
                            .testTag("knowledge_graph_stop_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = "Cancel",
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                }

                // Dynamic Corner Box matching sibling cards (tap to Start / Pause / Resume / Rerun)
                Surface(
                    onClick = {
                        when {
                            isDownloadingGliner -> stopOperation()
                            isTaskActive -> togglePause()
                            else -> startRebuildFromVault()
                        }
                    },
                    enabled = !isClearing,
                    shape = RoundedCornerShape(14.dp),
                    color = when {
                        isRunning -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                        isPaused -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f)
                        else -> MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    border = BorderStroke(
                        1.dp,
                        when {
                            isRunning -> MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
                            isPaused -> MaterialTheme.colorScheme.secondary.copy(alpha = 0.5f)
                            else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                        }
                    ),
                    modifier = Modifier
                        .height(40.dp)
                        .defaultMinSize(minWidth = 92.dp)
                        .testTag("knowledge_graph_corner_box_action")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        when {
                            isDownloadingGliner -> {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(13.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = "$progressPercent% · Saving",
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                )
                            }
                            isRunning -> {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(13.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    text = if (progressTotal > 0) "$progressPercent%" else runModeLabel.ifBlank { "Working" },
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.primary
                                    ),
                                    maxLines = 1
                                )
                                Spacer(Modifier.width(4.dp))
                                Icon(
                                    imageVector = Icons.Outlined.Pause,
                                    contentDescription = "Pause",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                            isPaused -> {
                                Icon(
                                    imageVector = Icons.Outlined.PlayArrow,
                                    contentDescription = "Resume",
                                    tint = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = if (progressTotal > 0) "Resume ($progressPercent%)" else "Resume",
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.secondary
                                    )
                                )
                            }
                            isCompleted -> {
                                Icon(
                                    imageVector = Icons.Outlined.Refresh,
                                    contentDescription = "Rerun",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    text = "Rerun",
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                )
                            }
                            else -> {
                                Icon(
                                    imageVector = Icons.Outlined.PlayArrow,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    text = "Start",
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.width(4.dp))

                IconButton(
                    onClick = { expanded = !expanded },
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(
                        imageVector = if (expanded) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown,
                        contentDescription = if (expanded) "Collapse" else "Expand",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            // Minimalist Divider with integrated 2dp Progress Indicator matching sibling cards
            if (expanded || rawProgress > 0f || isTaskActive) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp)
                ) {
                    if (expanded) {
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f),
                            thickness = 1.dp,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    if (isRunning && progressTotal <= 0) {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(2.dp),
                            color = MaterialTheme.colorScheme.primary,
                            trackColor = Color.Transparent
                        )
                    } else if (rawProgress > 0f) {
                        LinearProgressIndicator(
                            progress = { animatedProgress },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(2.dp),
                            color = MaterialTheme.colorScheme.primary,
                            trackColor = Color.Transparent
                        )
                    }
                }
            }

            // Unified Minimal Body matching sibling cards
            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    IndexingCardIssuesSection(
                        failedCount = failedCount,
                        errorMessage = lastError,
                        isRunning = isTaskActive,
                        numberFormat = numberFormat,
                        itemWordSingular = "item",
                        itemWordPlural = "items",
                        failedVerb = "failed",
                        onDismiss = if (!lastError.isNullOrBlank()) {
                            {
                                lastError = null
                                IndexingForegroundService.clearIdleTaskSnapshot(
                                    context.applicationContext,
                                    IndexingForegroundService.TASK_VISUAL_GRAPH
                                )
                            }
                        } else null,
                        sectionTestTag = "knowledge_graph_error_section",
                        countTestTag = "knowledge_graph_error_count_text",
                        messageTestTag = "knowledge_graph_error_message",
                        dismissActionTestTag = "knowledge_graph_error_dismiss_button",
                        dismissIconTestTag = "knowledge_graph_error_dismiss_icon"
                    )
                    val nonZeroKinds = remember(stats.countsByKind) {
                        GraphNodeKind.entries.filter { (stats.countsByKind[it] ?: 0) > 0 }
                    }
                    if (stats.totalEntities > 0 || stats.totalRelations > 0) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Graph",
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            )

                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                border = BorderStroke(
                                    1.dp,
                                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                ),
                                modifier = Modifier.height(34.dp)
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier.padding(horizontal = 12.dp)
                                ) {
                                    Text(
                                        text = "${numberFormat.format(stats.totalEntities)} nodes · ${numberFormat.format(stats.totalRelations)} links",
                                        style = MaterialTheme.typography.bodySmall.copy(
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = MaterialTheme.colorScheme.onSurface
                                        ),
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                    )
                                }
                            }
                        }

                        if (nonZeroKinds.isNotEmpty()) {
                            Spacer(Modifier.height(2.dp))
                            CenteredScrollablePillRow(
                                rowModifier = Modifier.testTag("knowledge_graph_kinds_row"),
                                spacing = 8.dp
                            ) {
                                nonZeroKinds.forEach { kind ->
                                    val count = stats.countsByKind[kind] ?: 0
                                    Surface(
                                        shape = RoundedCornerShape(16.dp),
                                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                        border = BorderStroke(
                                            1.dp,
                                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                        ),
                                        modifier = Modifier.height(36.dp)
                                    ) {
                                        Box(
                                            contentAlignment = Alignment.Center,
                                            modifier = Modifier.padding(horizontal = 14.dp)
                                        ) {
                                            Text(
                                                text = "${VisualKnowledgeGraphEngine.formatKindLabel(kind)} ${numberFormat.format(count)}",
                                                style = MaterialTheme.typography.bodySmall.copy(
                                                    fontSize = 13.sp,
                                                    color = MaterialTheme.colorScheme.onSurface
                                                ),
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

                    if (!statusMessage.isNullOrBlank()) {
                        Text(
                            text = statusMessage.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Spacer(Modifier.height(2.dp))

                    IndexingCardActionButtonGrid(
                        modifier = Modifier.testTag("knowledge_graph_actions_grid"),
                        actions = buildList {
                            if (isTaskActive) {
                                add(
                                    IndexingCardAction(
                                        label = if (isDownloadingGliner) "Cancel" else "Stop",
                                        leadingIcon = if (isDownloadingGliner) Icons.Outlined.Close else Icons.Default.Stop,
                                        isDestructive = true,
                                        onClick = { stopOperation() },
                                        testTag = "knowledge_graph_action_stop"
                                    )
                                )
                            }
                            add(
                                IndexingCardAction(
                                    label = if (isCompleted) "Rebuild" else "Build",
                                    leadingIcon = Icons.Outlined.Refresh,
                                    enabled = !isTaskActive && !isClearing,
                                    onClick = { startRebuildFromVault() },
                                    testTag = "knowledge_graph_action_rebuild"
                                )
                            )
                            add(
                                IndexingCardAction(
                                    label = "Enrich",
                                    leadingIcon = Icons.Outlined.AutoAwesome,
                                    enabled = !isTaskActive && !isClearing,
                                    onClick = { startBatchAiEnrich() },
                                    testTag = "knowledge_graph_action_enrich"
                                )
                            )
                            add(
                                IndexingCardAction(
                                    label = "Dedupe",
                                    leadingIcon = Icons.Outlined.CleaningServices,
                                    enabled = !isTaskActive && !isClearing && stats.totalEntities > 0,
                                    onClick = { startDeduplicate() },
                                    testTag = "knowledge_graph_action_dedupe"
                                )
                            )
                            add(
                                IndexingCardAction(
                                    label = if (glinerInstalled) "Delete GLiNER" else "Download GLiNER",
                                    leadingIcon = if (glinerInstalled) Icons.Outlined.DeleteForever else Icons.Default.Download,
                                    enabled = !isTaskActive && !isClearing,
                                    isDestructive = glinerInstalled,
                                    onClick = { toggleGlinerModel() },
                                    testTag = "knowledge_graph_action_gliner"
                                )
                            )
                            add(
                                IndexingCardAction(
                                    label = "Clear Data",
                                    leadingIcon = Icons.Outlined.DeleteOutline,
                                    enabled = !isTaskActive && !isClearing && (
                                        stats.totalEntities > 0 ||
                                            stats.totalRelations > 0 ||
                                            !lastError.isNullOrBlank() ||
                                            !statusMessage.isNullOrBlank()
                                        ),
                                    isDestructive = true,
                                    onClick = { clearGraphData() },
                                    testTag = "knowledge_graph_action_clear"
                                )
                            )
                        }
                    )
                }
            }
        }
    }
}
