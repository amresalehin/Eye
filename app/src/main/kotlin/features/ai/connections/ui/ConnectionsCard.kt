package com.amresalehin.emre.ai.connections

import com.amresalehin.emre.ai.indexing.IndexingCardIssuesSection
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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.ui.draw.clip
import com.amresalehin.emre.ai.ocr.aireader.LocalVlmVisionAnalyzer
import com.amresalehin.emre.core.preferences.AiConfig
import com.amresalehin.emre.core.preferences.AiFeatureSlot
import com.amresalehin.emre.core.preferences.PreferencesRepository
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
import com.amresalehin.emre.ai.indexing.service.IndexingForegroundService
import com.amresalehin.emre.backup.BackupRestoreEvents
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.NumberFormat
import kotlin.math.roundToInt
import com.amresalehin.emre.files.explorer.CenteredScrollablePillRow
import com.amresalehin.emre.people.ui.IndexingCardAction
import com.amresalehin.emre.people.ui.IndexingCardActionButtonGrid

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
    onOpenAiSettings: (() -> Unit)? = null,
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
    val knowledgeLinkVersion by com.amresalehin.emre.notes.KnowledgeLinkEvents.version.collectAsState()
    val ocrDataVersion by com.amresalehin.emre.ai.ocr.OcrSyncEvents.dataVersion.collectAsState()
    var aiMediaUpdateTick by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) {
        com.amresalehin.emre.ai.settings.AiStoreEvents.updates.collect { aiMediaUpdateTick++ }
    }
    val allTaskStates by IndexingForegroundService.taskStates.collectAsState()
    val graphTask = allTaskStates[IndexingForegroundService.TASK_VISUAL_GRAPH]

    val aiPrefs = remember(context) { PreferencesRepository.getInstance(context.applicationContext) }
    val aiConfig by remember(aiPrefs) {
        aiPrefs.aiConfigFor(AiFeatureSlot.VISUAL_GRAPH)
    }.collectAsStateWithLifecycle(initialValue = AiConfig())
    val allProviders by aiPrefs.aiProviders.collectAsStateWithLifecycle(initialValue = emptyList())
    val featureAssignments by aiPrefs.aiFeatureAssignments.collectAsStateWithLifecycle(initialValue = emptyMap())
    val configuredProviders = remember(allProviders) {
        allProviders.filter {
            it.isConfigured && !LocalVlmVisionAnalyzer.isOnDeviceEndpoint(it.baseUrl)
        }.distinctBy { it.id }
    }
    val selectedProviderId = featureAssignments[AiFeatureSlot.VISUAL_GRAPH] ?: aiConfig.providerId

    var expanded by rememberSaveable { mutableStateOf(false) }
    var stats by remember { mutableStateOf(KnowledgeGraphStats(0, 0, emptyMap())) }
    var eligibleItemCount by remember { mutableStateOf(0) }
    var enrichedItemCount by remember { mutableStateOf(0) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var lastError by remember { mutableStateOf<String?>(null) }
    var isClearing by remember { mutableStateOf(false) }
    var isAiReady by remember { mutableStateOf(false) }
    var autoIndexEnabled by remember {
        mutableStateOf(GraphAiBehaviorSettings.load(context.applicationContext).autoIndexEnabled)
    }

    val isTaskActive = graphTask?.running == true
    val isPaused = isTaskActive && graphTask?.paused == true
    val isRunning = isTaskActive && !isPaused
    val progressCurrent = graphTask?.processed ?: 0
    val progressTotal = graphTask?.total ?: 0
    val runModeLabel = graphTask?.stage.orEmpty()
    val failedCount = graphTask?.failed ?: 0

    LaunchedEffect(
        kgVersion,
        knowledgeLinkVersion,
        ocrDataVersion,
        aiMediaUpdateTick,
        restoreVersion,
        refreshTrigger,
        graphTask?.running,
        graphTask?.stage
    ) {
        val (loadedStats, loadedEligible, loadedEnriched) = withContext(Dispatchers.IO) {
            val appCtx = context.applicationContext
            val nextStats = runCatching { kgStore.getGraphStats() }.getOrDefault(stats)
            val (nextEligible, nextEnriched) = runCatching {
                val profile = com.amresalehin.emre.ai.embeddings.SemanticIndexingSettings.getSelectedProfile(appCtx)
                val store = com.amresalehin.emre.ai.embeddings.MediaKnowledgeStore.getInstance(appCtx)
                val kbConfig = com.amresalehin.emre.ai.documents.KnowledgeIndexingSettings.load(appCtx)
                val includeMedia = com.amresalehin.emre.ai.documents.MediaKnowledgeBridge.isMediaKnowledgeEnabled(kbConfig)
                val docs = store.listIndexedDocuments(
                    modelId = profile.knowledgeModelId,
                    onlyFilesAndNotes = !includeMedia,
                    limit = Int.MAX_VALUE
                ).ifEmpty {
                    store.listIndexedDocuments(
                        modelId = null,
                        onlyFilesAndNotes = !includeMedia,
                        limit = Int.MAX_VALUE
                    )
                }
                val eligibleDocs = docs.filter { doc ->
                    doc.mediaUri.startsWith("file://", ignoreCase = true) ||
                        doc.mediaUri.startsWith("note://", ignoreCase = true) ||
                        (includeMedia && com.amresalehin.emre.ai.documents.MediaKnowledgeBridge.isSynthesizedMediaFingerprint(doc.fileFingerprint))
                }
                val docCount = eligibleDocs.count { doc ->
                    doc.mediaUri.startsWith("file://", ignoreCase = true) ||
                        doc.mediaUri.startsWith("note://", ignoreCase = true)
                }
                val mediaCount = if (includeMedia) {
                    val synthMedia = eligibleDocs.count {
                        com.amresalehin.emre.ai.documents.MediaKnowledgeBridge.isSynthesizedMediaFingerprint(it.fileFingerprint)
                    }
                    val eligibleMedia = com.amresalehin.emre.ai.documents.MediaKnowledgeBridge.countEligibleMediaForKnowledge(appCtx, kbConfig)
                    maxOf(synthMedia, eligibleMedia)
                } else {
                    0
                }
                val enrichedMap = KnowledgeGraphExtractor.getEnrichedFingerprints(appCtx)
                val enrichedCount = eligibleDocs.count { doc ->
                    enrichedMap[doc.mediaUri] == doc.fileFingerprint.ifBlank { "v1" }
                }
                (docCount + mediaCount) to enrichedCount
            }.getOrDefault(eligibleItemCount to enrichedItemCount)
            Triple(nextStats, nextEligible, nextEnriched)
        }
        stats = loadedStats
        eligibleItemCount = loadedEligible
        enrichedItemCount = loadedEnriched
        autoIndexEnabled = GraphAiBehaviorSettings.load(context.applicationContext).autoIndexEnabled
    }

    val ocrModelVersion by com.amresalehin.emre.ai.ocr.OcrSyncEvents.modelInventoryVersion.collectAsState()
    val storageModelVersion by com.amresalehin.emre.core.storage.StorageSyncEvents.modelInventoryVersion.collectAsState()

    LaunchedEffect(context, aiConfig, allProviders, featureAssignments, restoreVersion, refreshTrigger, ocrModelVersion, storageModelVersion) {
        isAiReady = withContext(Dispatchers.IO) {
            runCatching { ConnectionGraphAiEngine.isAnyAiAvailable(context.applicationContext) }
                .getOrDefault(false)
        }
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
            graphTask?.stage?.endsWith("complete", ignoreCase = true) == true -> {
                lastError = null
                statusMessage = graphTask?.currentItemStatus?.takeIf { it.isNotBlank() }
                    ?: graphTask?.stage.orEmpty()
            }
        }
    }

    val effectiveTotal = if (isTaskActive && progressTotal > 0) progressTotal else eligibleItemCount
    val effectiveProcessed = if (isTaskActive && progressTotal > 0) {
        progressCurrent.coerceAtMost(effectiveTotal)
    } else {
        enrichedItemCount.coerceAtMost(effectiveTotal)
    }
    val rawProgress = if (effectiveTotal > 0) {
        (effectiveProcessed.toFloat() / effectiveTotal.toFloat()).coerceIn(0f, 1f)
    } else if (!isTaskActive && stats.totalEntities > 0) {
        1f
    } else {
        0f
    }
    val progressPercent = when {
        effectiveTotal <= 0 -> if (!isTaskActive && stats.totalEntities > 0) 100 else 0
        effectiveProcessed >= effectiveTotal -> 100
        else -> (rawProgress * 100f).toInt().coerceIn(0, 99)
    }
    val animatedProgress by animateFloatAsState(targetValue = rawProgress, label = "kg_index_progress")
    val isCompleted = !isTaskActive && (
        (eligibleItemCount > 0 && enrichedItemCount >= eligibleItemCount && failedCount == 0) ||
            (eligibleItemCount == 0 && stats.totalEntities > 0)
        )
    val hasPartialProgress = !isTaskActive && eligibleItemCount > 0 && enrichedItemCount in 1 until eligibleItemCount
    val hasFailuresToRetry = !isTaskActive && isAiReady && failedCount > 0 && !isCompleted

    fun startOperation(mode: String) {
        if (isTaskActive || isClearing) return
        lastError = null
        statusMessage = null
        IndexingForegroundService.startVisualGraph(context.applicationContext, mode)
    }

    fun startEnrichRemaining() {
        startOperation(IndexingForegroundService.VISUAL_GRAPH_MODE_ENRICH)
    }

    fun startRebuildFromVault() {
        startOperation(IndexingForegroundService.VISUAL_GRAPH_MODE_REBUILD)
    }

    fun startDeduplicate() {
        startOperation(IndexingForegroundService.VISUAL_GRAPH_MODE_DEDUPE)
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
                KnowledgeGraphExtractor.clearEnrichedHistory(context.applicationContext)
                IndexingForegroundService.clearIdleTaskSnapshot(
                    context.applicationContext,
                    IndexingForegroundService.TASK_VISUAL_GRAPH
                )
            }
            stats = KnowledgeGraphStats(0, 0, emptyMap())
            enrichedItemCount = 0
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
            !isAiReady && stats.totalEntities == 0 -> "Configure AI model"
            !lastError.isNullOrBlank() -> lastError.orEmpty()
            stats.totalEntities > 0 || stats.totalRelations > 0 || enrichedItemCount > 0 ->
                if (eligibleItemCount > 0) {
                    "${numberFormat.format(effectiveProcessed)} / ${numberFormat.format(eligibleItemCount)} items · ${numberFormat.format(stats.totalEntities)} nodes · ${numberFormat.format(stats.totalRelations)} links$failedSuffix"
                } else {
                    "${numberFormat.format(stats.totalEntities)} nodes · ${numberFormat.format(stats.totalRelations)} links$failedSuffix"
                }
            eligibleItemCount > 0 -> "0 / ${numberFormat.format(eligibleItemCount)} items$failedSuffix"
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
                            isTaskActive -> togglePause()
                            !isAiReady -> onOpenAiSettings?.invoke()
                            hasFailuresToRetry -> startEnrichRemaining()
                            isCompleted -> startRebuildFromVault()
                            else -> startEnrichRemaining()
                        }
                    },
                    enabled = !isClearing && (isTaskActive || !isAiReady || eligibleItemCount > 0 || isCompleted),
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
                            !isAiReady -> {
                                Icon(
                                    imageVector = Icons.Outlined.Settings,
                                    contentDescription = "Configure AI",
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    text = "Configure",
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                )
                            }
                            hasFailuresToRetry -> {
                                Icon(
                                    imageVector = Icons.Outlined.Refresh,
                                    contentDescription = "Retry failed",
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    text = "Retry (${numberFormat.format(failedCount)})",
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.error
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
                                    text = if (hasPartialProgress) "Start ($progressPercent%)" else "Start",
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
                        primaryActionLabel = if (failedCount > 0 && isAiReady && !isTaskActive && !isClearing) "Retry" else null,
                        onPrimaryAction = if (failedCount > 0 && isAiReady && !isTaskActive && !isClearing) {
                            { startEnrichRemaining() }
                        } else null,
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
                    if (configuredProviders.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "Model",
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            )
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                border = BorderStroke(
                                    1.dp,
                                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(44.dp)
                            ) {
                                CenteredScrollablePillRow(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(3.dp),
                                    rowModifier = Modifier.fillMaxHeight(),
                                    spacing = 4.dp,
                                    outlinedRow = false
                                ) {
                                    val providerSwitchEnabled = !isTaskActive && !isClearing
                                    val providerContentAlpha = if (providerSwitchEnabled) 1f else 0.45f
                                    configuredProviders.forEach { provider ->
                                        val selected = provider.id == selectedProviderId
                                        Surface(
                                            onClick = {
                                                scope.launch {
                                                    try {
                                                        aiPrefs.setAiFeatureProvider(AiFeatureSlot.VISUAL_GRAPH, provider.id)
                                                    } catch (_: Exception) {}
                                                }
                                            },
                                            enabled = providerSwitchEnabled,
                                            shape = CircleShape,
                                            color = if (selected) {
                                                MaterialTheme.colorScheme.inverseSurface.copy(alpha = if (providerSwitchEnabled) 1f else 0.6f)
                                            } else {
                                                Color.Transparent
                                            },
                                            modifier = Modifier
                                                .height(38.dp)
                                                .widthIn(min = 72.dp, max = 160.dp)
                                                .testTag("knowledge_graph_provider_${provider.id}")
                                        ) {
                                            Box(
                                                contentAlignment = Alignment.Center,
                                                modifier = Modifier
                                                    .fillMaxSize()
                                                    .padding(horizontal = 14.dp)
                                            ) {
                                                Text(
                                                    text = provider.name,
                                                    style = MaterialTheme.typography.bodySmall.copy(
                                                        fontSize = 13.sp,
                                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                                        color = (if (selected) {
                                                            MaterialTheme.colorScheme.inverseOnSurface
                                                        } else {
                                                            MaterialTheme.colorScheme.onSurface
                                                        }).copy(alpha = providerContentAlpha)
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
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable {
                                val next = !autoIndexEnabled
                                autoIndexEnabled = next
                                GraphAiBehaviorSettings.update(context.applicationContext) {
                                    it.copy(autoIndexEnabled = next)
                                }
                                IndexingForegroundService.markAutoTask(
                                    context.applicationContext,
                                    IndexingForegroundService.TASK_VISUAL_GRAPH,
                                    next
                                )
                            }
                            .padding(vertical = 2.dp)
                            .testTag("knowledge_graph_auto_index_row"),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Auto-Index",
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        )
                        Switch(
                            checked = autoIndexEnabled,
                            onCheckedChange = { enabled ->
                                autoIndexEnabled = enabled
                                GraphAiBehaviorSettings.update(context.applicationContext) {
                                    it.copy(autoIndexEnabled = enabled)
                                }
                                IndexingForegroundService.markAutoTask(
                                    context.applicationContext,
                                    IndexingForegroundService.TASK_VISUAL_GRAPH,
                                    enabled
                                )
                            }
                        )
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
                                        label = "Stop",
                                        leadingIcon = Icons.Default.Stop,
                                        isDestructive = true,
                                        onClick = { stopOperation() },
                                        testTag = "knowledge_graph_action_stop"
                                    )
                                )
                            }
                            if (hasPartialProgress) {
                                add(
                                    IndexingCardAction(
                                        label = "Continue",
                                        leadingIcon = Icons.Outlined.PlayArrow,
                                        enabled = isAiReady && !isTaskActive && !isClearing && eligibleItemCount > 0,
                                        onClick = { startEnrichRemaining() },
                                        testTag = "knowledge_graph_action_continue"
                                    )
                                )
                            }
                            add(
                                IndexingCardAction(
                                    label = if (isCompleted || hasPartialProgress) "Rebuild" else "Build",
                                    leadingIcon = Icons.Outlined.Refresh,
                                    enabled = isAiReady && !isTaskActive && !isClearing && eligibleItemCount > 0,
                                    onClick = {
                                        if (isCompleted || hasPartialProgress) startRebuildFromVault()
                                        else startEnrichRemaining()
                                    },
                                    testTag = "knowledge_graph_action_rebuild"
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
                            if (onOpenAiSettings != null) {
                                add(
                                    IndexingCardAction(
                                        label = "Settings",
                                        leadingIcon = Icons.Outlined.Settings,
                                        onClick = onOpenAiSettings,
                                        testTag = "knowledge_graph_action_settings"
                                    )
                                )
                            }
                        }
                    )
                }
            }
        }
    }
}
