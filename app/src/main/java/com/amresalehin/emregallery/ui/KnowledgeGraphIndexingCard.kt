package com.amresalehin.emregallery.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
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
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Layers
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.amresalehin.emregallery.pkm.GlinerOnnxNerEngine
import com.amresalehin.emregallery.pkm.GraphNodeKind
import com.amresalehin.emregallery.pkm.KnowledgeGraphExtractor
import com.amresalehin.emregallery.pkm.KnowledgeGraphStats
import com.amresalehin.emregallery.pkm.KnowledgeGraphStore
import com.amresalehin.emregallery.pkm.KnowledgeGraphEvents
import com.amresalehin.emregallery.semantic.MediaKnowledgeStore
import com.amresalehin.emregallery.semantic.SemanticIndexingSettings
import com.amresalehin.emregallery.semantic.VisualKnowledgeGraphEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.NumberFormat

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
 * Matches `OcrIndexingCard`, `AiIndexingCard`, `SemanticIndexingCard`, and `KnowledgeVaultIndexingCard`
 * in icon frame, 26dp card shape, 40dp dynamic corner box, integrated 2dp divider progress bar,
 * and outlined choice pill rows.
 */
@Composable
fun KnowledgeGraphIndexingCard(
    cardBackground: Color,
    cardBorder: BorderStroke,
    numberFormat: NumberFormat,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val kgStore = remember(context) { KnowledgeGraphStore.getInstance(context.applicationContext) }
    val kgVersion by KnowledgeGraphEvents.version.collectAsState()

    var expanded by rememberSaveable { mutableStateOf(false) }
    var stats by remember { mutableStateOf(KnowledgeGraphStats(0, 0, emptyMap())) }
    var isRunning by remember { mutableStateOf(false) }
    var runModeLabel by remember { mutableStateOf("") }
    var progressCurrent by remember { mutableIntStateOf(0) }
    var progressTotal by remember { mutableIntStateOf(0) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var activeJob by remember { mutableStateOf<Job?>(null) }
    var glinerInstalled by remember { mutableStateOf(false) }

    LaunchedEffect(kgVersion) {
        val (loadedStats, hasGliner) = withContext(Dispatchers.IO) {
            kgStore.getGraphStats() to GlinerOnnxNerEngine.isInstalled(context.applicationContext)
        }
        stats = loadedStats
        glinerInstalled = hasGliner
    }

    val rawProgress = if (isRunning && progressTotal > 0) {
        (progressCurrent.toFloat() / progressTotal.toFloat()).coerceIn(0f, 1f)
    } else if (!isRunning && stats.totalEntities > 0) {
        1f
    } else {
        0f
    }
    val animatedProgress by animateFloatAsState(targetValue = rawProgress, label = "kg_index_progress")

    fun startRebuildFromVault() {
        if (isRunning) return
        activeJob = scope.launch(Dispatchers.IO) {
            isRunning = true
            runModeLabel = "Rebuilding"
            statusMessage = null
            progressCurrent = 0
            progressTotal = 0
            var addedTotal = 0
            try {
                val appCtx = context.applicationContext
                val modelId = SemanticIndexingSettings.getSelectedProfile(appCtx).knowledgeModelId
                val mediaStore = MediaKnowledgeStore.getInstance(appCtx)
                val docs = mediaStore.listIndexedDocuments(
                    modelId = modelId,
                    onlyFilesAndNotes = true,
                    limit = 500
                )
                progressTotal = docs.size
                for (i in docs.indices) {
                    val doc = docs[i]
                    val text = mediaStore.getDocumentFullText(doc.mediaUri, modelId = modelId)
                    if (!text.isNullOrBlank()) {
                        addedTotal += KnowledgeGraphExtractor.ingestHeuristicTriples(
                            context = appCtx,
                            sourceUri = doc.mediaUri,
                            docTitle = doc.title,
                            sourceText = text
                        )
                    }
                    progressCurrent = i + 1
                }
                runModeLabel = "Linking similar"
                val similarLinks = KnowledgeGraphExtractor.linkSemanticallySimilarDocuments(appCtx)
                stats = kgStore.getGraphStats()
                statusMessage = when {
                    docs.isEmpty() -> "No indexed documents found"
                    similarLinks > 0 -> "Scanned ${docs.size} docs · $addedTotal links · $similarLinks similar"
                    else -> "Scanned ${docs.size} docs · $addedTotal links"
                }
            } finally {
                isRunning = false
                runModeLabel = ""
            }
        }
    }

    fun startBatchAiEnrich(limit: Int = 25) {
        if (isRunning) return
        activeJob = scope.launch(Dispatchers.IO) {
            isRunning = true
            runModeLabel = "AI enriching"
            statusMessage = null
            progressCurrent = 0
            progressTotal = 0
            var addedTotal = 0
            var llmHits = 0
            try {
                val activeModelId = SemanticIndexingSettings.getSelectedProfile(context.applicationContext).knowledgeModelId
                val docs = MediaKnowledgeStore.getInstance(context.applicationContext)
                    .listIndexedDocuments(modelId = activeModelId, onlyFilesAndNotes = true, limit = limit)
                progressTotal = docs.size
                for (i in docs.indices) {
                    val doc = docs[i]
                    val res = KnowledgeGraphExtractor.enrichSource(
                        context = context.applicationContext,
                        sourceUri = doc.mediaUri,
                        docTitle = doc.title
                    )
                    addedTotal += res.triplesAdded
                    if (res.usedLlm) llmHits++
                    progressCurrent = i + 1
                }
                stats = kgStore.getGraphStats()
                statusMessage = when {
                    docs.isEmpty() -> "No indexed documents found"
                    llmHits > 0 -> "AI enriched $llmHits/${docs.size} · $addedTotal links"
                    else -> "Local pass on ${docs.size} docs · $addedTotal links"
                }
            } finally {
                isRunning = false
                runModeLabel = ""
            }
        }
    }


    fun startDeduplicate() {
        if (isRunning) return
        activeJob = scope.launch(Dispatchers.IO) {
            isRunning = true
            runModeLabel = "Deduplicating"
            statusMessage = null
            progressCurrent = 0
            progressTotal = 0
            try {
                val merged = KnowledgeGraphExtractor.deduplicateEntitiesWithEmbeddings(
                    context = context.applicationContext
                )
                stats = kgStore.getGraphStats()
                statusMessage = if (merged > 0) {
                    "Merged $merged duplicate entities"
                } else {
                    "No duplicate entities found"
                }
            } finally {
                isRunning = false
                runModeLabel = ""
            }
        }
    }

    fun toggleGlinerModel() {
        if (isRunning) return
        activeJob = scope.launch(Dispatchers.IO) {
            if (glinerInstalled) {
                GlinerOnnxNerEngine.deleteModel(context.applicationContext)
                glinerInstalled = false
                statusMessage = "Removed GLiNER model"
                return@launch
            }
            isRunning = true
            runModeLabel = "GLiNER"
            statusMessage = null
            progressCurrent = 0
            progressTotal = 100
            try {
                val res = GlinerOnnxNerEngine.downloadModel(context.applicationContext) { dl, total ->
                    if (total > 0L) {
                        progressCurrent = ((dl * 100L) / total).toInt().coerceIn(0, 100)
                    }
                }
                glinerInstalled = GlinerOnnxNerEngine.isInstalled(context.applicationContext)
                statusMessage = if (res.isSuccess && glinerInstalled) {
                    "GLiNER NER ready for offline indexing"
                } else {
                    res.exceptionOrNull()?.message ?: "GLiNER download failed"
                }
            } finally {
                isRunning = false
                runModeLabel = ""
            }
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
        Column(modifier = Modifier.fillMaxWidth()) {
            // Header Row: pixel-identical to OcrIndexingCard, SemanticIndexingCard & KnowledgeVaultIndexingCard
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

                Text(
                    text = "Visual Graph",
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )

                if (isRunning) {
                    IconButton(
                        onClick = {
                            activeJob?.cancel()
                            isRunning = false
                            runModeLabel = ""
                            statusMessage = "Stopped"
                        },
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

                // Dynamic Corner Box matching sibling cards
                Surface(
                    onClick = {
                        if (!isRunning) {
                            startRebuildFromVault()
                        }
                    },
                    enabled = !isRunning,
                    shape = RoundedCornerShape(14.dp),
                    color = if (isRunning) {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    border = BorderStroke(
                        1.dp,
                        if (isRunning) {
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
                        } else {
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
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
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = if (progressTotal > 0) "$progressCurrent/$progressTotal" else runModeLabel,
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                )
                            }
                            stats.totalEntities > 0 -> {
                                Icon(
                                    imageVector = Icons.Outlined.Refresh,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    text = "${numberFormat.format(stats.totalEntities)} · ${numberFormat.format(stats.totalRelations)}",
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
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = "Build",
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                )
                            }
                        }
                    }
                }
            }

            // Integrated 2dp Divider Progress Bar matching sibling cards
            if (expanded || isRunning) {
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.CenterStart
                ) {
                    HorizontalDivider(
                        thickness = 1.dp,
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)
                    )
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

            // Expanded Body: Outlined choice pill rows matching app design
            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    val nonZeroKinds = remember(stats.countsByKind) {
                        GraphNodeKind.entries.filter { (stats.countsByKind[it] ?: 0) > 0 }
                    }
                    if (nonZeroKinds.isNotEmpty()) {
                        CenteredScrollablePillRow(
                            rowModifier = Modifier.testTag("knowledge_graph_kinds_row"),
                            spacing = 6.dp,
                            outlinedRow = true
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
                                    modifier = Modifier.height(34.dp)
                                ) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier.padding(horizontal = 12.dp)
                                    ) {
                                        Text(
                                            text = "${VisualKnowledgeGraphEngine.formatKindLabel(kind)} ${numberFormat.format(count)}",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Outlined Choice Pill Action Row
                    CenteredScrollablePillRow(
                        rowModifier = Modifier.testTag("knowledge_graph_actions_row"),
                        spacing = 6.dp,
                        outlinedRow = true
                    ) {
                        if (isRunning) {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.inverseSurface,
                                contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                                modifier = Modifier
                                    .height(36.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .clickable {
                                        activeJob?.cancel()
                                        isRunning = false
                                        runModeLabel = ""
                                        statusMessage = "Stopped"
                                    }
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier.padding(horizontal = 16.dp)
                                ) {
                                    Text(
                                        text = "Stop",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        } else {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.inverseSurface,
                                contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                                modifier = Modifier
                                    .height(36.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .clickable { startRebuildFromVault() }
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier.padding(horizontal = 16.dp)
                                ) {
                                    Text(
                                        text = "Rebuild",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                border = BorderStroke(
                                    1.dp,
                                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                ),
                                contentColor = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier
                                    .height(36.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .clickable { startBatchAiEnrich(limit = 25) }
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier.padding(horizontal = 16.dp)
                                ) {
                                    Text(
                                        text = "AI Enrich (25)",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                border = BorderStroke(
                                    1.dp,
                                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                ),
                                contentColor = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier
                                    .height(36.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .clickable { startDeduplicate() }
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier.padding(horizontal = 16.dp)
                                ) {
                                    Text(
                                        text = "Dedupe",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = if (glinerInstalled) {
                                    MaterialTheme.colorScheme.secondaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerHigh
                                },
                                border = BorderStroke(
                                    1.dp,
                                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                ),
                                contentColor = if (glinerInstalled) {
                                    MaterialTheme.colorScheme.onSecondaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                                modifier = Modifier
                                    .height(36.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .clickable { toggleGlinerModel() }
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier.padding(horizontal = 16.dp)
                                ) {
                                    Text(
                                        text = if (glinerInstalled) "GLiNER On" else "Get GLiNER",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }
                    }

                    if (!statusMessage.isNullOrBlank()) {
                        Text(
                            text = statusMessage.orEmpty(),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }
    }
}
