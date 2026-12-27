package com.amresalehin.emregallery.intelligence.indexing

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import com.amresalehin.emregallery.IndexingForegroundService
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.amresalehin.emregallery.intelligence.semantic.SemanticModelProfile
import java.text.NumberFormat
import kotlin.math.roundToInt
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material.icons.outlined.DeleteForever
import androidx.compose.material.icons.outlined.DeleteOutline
import com.amresalehin.emregallery.files.explorer.CenteredScrollablePillRow
import com.amresalehin.emregallery.people.ui.IndexingCardAction
import com.amresalehin.emregallery.people.ui.IndexingCardActionButtonGrid

@Composable
private fun SemanticSearchIcon(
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

            // Match the scanner-frame corners used by OCR, Vision, and Face icons.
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
            imageVector = Icons.Outlined.Search,
            contentDescription = null,
            modifier = Modifier.size(14.dp),
            tint = tint
        )
    }
}

/**
 * Minimalist 26dp indexing card for on-device Semantic Search (MiniLM + CLIP),
 * matching OcrIndexingCard and AiIndexingCard in shape, header corner pill,
 * integrated 2dp divider progress bar, typography, and folder chips.
 */
@Composable
fun SemanticIndexingCard(
    totalPhotos: Int,
    semanticState: SemanticSearchIndexingState,
    countsReady: Boolean,
    cardBackground: Color,
    cardBorder: BorderStroke,
    numberFormat: NumberFormat,
    onDownloadModel: () -> Unit,
    onToggleSemantic: () -> Unit,
    onStopSemantic: () -> Unit,
    onReindexSemantic: () -> Unit,
    onClearEmbeddings: () -> Unit,
    onDeleteModel: () -> Unit,
    onSelectProfile: (SemanticModelProfile) -> Unit = {},
    availableFolders: List<FaceFolderInfo> = emptyList(),
    onToggleFolder: (String) -> Unit = {},
    onSelectAllFolders: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val scopedTotal = if (countsReady) {
        semanticState.scopedTotalPhotos
    } else {
        semanticState.scopedTotalPhotos.takeIf { it > 0 } ?: totalPhotos
    }

    val downloadProgress = if (semanticState.isDownloadingModel && semanticState.downloadTotalBytes > 0L) {
        (semanticState.downloadBytes.toFloat() / semanticState.downloadTotalBytes.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val indexProgress = if (scopedTotal > 0) {
        (semanticState.processed.toFloat() / scopedTotal).coerceIn(0f, 1f)
    } else {
        0f
    }

    val effectiveProgress = if (semanticState.isDownloadingModel) downloadProgress else indexProgress
    val animatedProgress by animateFloatAsState(targetValue = effectiveProgress, label = "semantic_progress")
    val percent = (effectiveProgress * 100f).roundToInt()

    val context = LocalContext.current
    val isDownloading = semanticState.isDownloadingModel
    var expanded by rememberSaveable { mutableStateOf(false) }
    var dismissedSemanticError by remember { mutableStateOf<String?>(null) }
    var dismissedSkippedCount by remember { mutableIntStateOf(0) }
    LaunchedEffect(semanticState.error, semanticState.isRunning) {
        if (semanticState.isRunning || semanticState.error.isNullOrBlank()) dismissedSemanticError = null
    }
    LaunchedEffect(semanticState.failedCount, semanticState.isRunning) {
        if (semanticState.isRunning || semanticState.failedCount == 0) dismissedSkippedCount = 0
    }
    val isRunning = semanticState.isRunning && !semanticState.isPaused
    val isPaused = semanticState.isRunning && semanticState.isPaused
    val isCompleted = semanticState.isModelInstalled && scopedTotal > 0 && semanticState.processed >= scopedTotal
    val isActive = isRunning || isDownloading


    Card(
        shape = RoundedCornerShape(26.dp),
        colors = CardDefaults.cardColors(containerColor = cardBackground),
        border = cardBorder,
        modifier = modifier
            .fillMaxWidth()
            .testTag("semantic_indexing_card")
    ) {
        val semanticSubtitle = when {
            isDownloading -> if (semanticState.downloadTotalBytes > 0L) "Downloading model · $percent%" else "Downloading model…"
            isPaused -> buildString {
                append("Paused")
                if (scopedTotal > 0) {
                    append(" · ")
                    append(numberFormat.format(semanticState.processed.coerceAtMost(scopedTotal)))
                    append(" / ")
                    append(numberFormat.format(scopedTotal))
                    append(" items")
                }
                if (semanticState.failedCount > 0) {
                    append(" · ")
                    append(numberFormat.format(semanticState.failedCount))
                    append(" skipped")
                }
            }
            !semanticState.isModelInstalled -> "Model not downloaded"
            !countsReady && !semanticState.isRunning && scopedTotal <= 0 -> "Loading…"
            scopedTotal <= 0 -> "No items in scope"
            else -> buildString {
                append(numberFormat.format(semanticState.processed.coerceAtMost(scopedTotal)))
                append(" / ")
                append(numberFormat.format(scopedTotal))
                append(" items")
                if (semanticState.failedCount > 0) {
                    append(" · ")
                    append(numberFormat.format(semanticState.failedCount))
                    append(" skipped")
                }
            }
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
                        SemanticSearchIcon(tint = MaterialTheme.colorScheme.onSurface)
                    }
                }

                Spacer(Modifier.width(16.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Search",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = semanticSubtitle,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        ),
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .fillMaxWidth()
                            .basicMarquee(iterations = Int.MAX_VALUE)
                            .testTag("semantic_status_subtitle")
                    )
                }

                if (semanticState.isRunning || isDownloading) {
                    IconButton(
                        onClick = onStopSemantic,
                        modifier = Modifier
                            .size(34.dp)
                            .testTag("semantic_stop_button")
                    ) {
                        Icon(
                            Icons.Outlined.Close,
                            contentDescription = "Cancel",
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                }

                // Dynamic Corner Box Status Indicator Pill (identical to OcrIndexingCard & AiIndexingCard)
                Box {
                    Surface(
                        onClick = {
                            when {
                                isDownloading -> onStopSemantic()
                                isRunning || isPaused -> onToggleSemantic()
                                !semanticState.isModelInstalled -> onDownloadModel()
                                isCompleted -> onReindexSemantic()
                                scopedTotal > 0 -> onToggleSemantic()
                            }
                        },
                        enabled = !semanticState.isModelInstalled || isDownloading || scopedTotal > 0 || semanticState.isRunning,
                        shape = RoundedCornerShape(14.dp),
                        color = when {
                            isActive -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                            isPaused -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f)
                            else -> MaterialTheme.colorScheme.surfaceContainerHigh
                        },
                        border = BorderStroke(
                            1.dp,
                            when {
                                isActive -> MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
                                isPaused -> MaterialTheme.colorScheme.secondary.copy(alpha = 0.5f)
                                else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                            }
                        ),
                        modifier = Modifier
                            .height(40.dp)
                            .defaultMinSize(minWidth = 92.dp)
                            .testTag("semantic_corner_box_action")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            when {
                                isDownloading -> {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(13.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = "$percent% · Saving",
                                        style = MaterialTheme.typography.labelMedium.copy(
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    )
                                }
                                !semanticState.isModelInstalled -> {
                                    Icon(
                                        Icons.Default.Download,
                                        contentDescription = "Download semantic model",
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(Modifier.width(5.dp))
                                    Text(
                                        text = "Download",
                                        style = MaterialTheme.typography.labelMedium.copy(
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface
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
                                        text = "$percent%",
                                        style = MaterialTheme.typography.labelMedium.copy(
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Icon(
                                        Icons.Outlined.Pause,
                                        contentDescription = "Pause",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                                isPaused -> {
                                    Icon(
                                        Icons.Outlined.PlayArrow,
                                        contentDescription = "Resume",
                                        tint = MaterialTheme.colorScheme.secondary,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        text = "Resume ($percent%)",
                                        style = MaterialTheme.typography.labelMedium.copy(
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.secondary
                                        )
                                    )
                                }
                                isCompleted -> {
                                    Icon(
                                        Icons.Outlined.Refresh,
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
                                        Icons.Outlined.PlayArrow,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Spacer(Modifier.width(5.dp))
                                    Text(
                                        text = if (semanticState.processed > 0) "Start ($percent%)" else "Start",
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

            // Minimalist Divider with integrated 2dp Progress Indicator
            if (expanded || effectiveProgress > 0f) {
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
                    if (effectiveProgress > 0f) {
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

            // Unified Minimal Body: Folders + Model Status Pill (matching AiIndexingCard & OcrIndexingCard)
            AnimatedVisibility(visible = expanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val visibleSkippedCount = if (semanticState.failedCount > 0 && semanticState.failedCount != dismissedSkippedCount) {
                    semanticState.failedCount
                } else {
                    0
                }
                val activeSemanticError = semanticState.error?.takeIf { it.isNotBlank() && it != dismissedSemanticError }
                IndexingCardIssuesSection(
                    failedCount = visibleSkippedCount,
                    errorMessage = activeSemanticError,
                    isRunning = semanticState.isRunning || isDownloading,
                    numberFormat = numberFormat,
                    failedSummaryText = if (visibleSkippedCount > 0) {
                        "${numberFormat.format(visibleSkippedCount)} item${if (visibleSkippedCount == 1) "" else "s"} skipped (unreadable or failed to embed)"
                    } else null,
                    onDismiss = {
                        if (visibleSkippedCount > 0) dismissedSkippedCount = semanticState.failedCount
                        if (activeSemanticError != null) {
                            dismissedSemanticError = semanticState.error
                            IndexingForegroundService.clearIdleTaskSnapshot(
                                context.applicationContext,
                                IndexingForegroundService.TASK_SEMANTIC
                            )
                            IndexingForegroundService.clearIdleTaskSnapshot(
                                context.applicationContext,
                                IndexingForegroundService.TASK_SEMANTIC_MODEL
                            )
                        }
                    },
                    sectionTestTag = "semantic_error_section",
                    countTestTag = "semantic_error_count_text",
                    messageTestTag = "semantic_error_message",
                    dismissActionTestTag = "semantic_error_dismiss_button",
                    dismissIconTestTag = "semantic_error_dismiss_icon"
                )
                if (availableFolders.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Folders",
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        )

                        val foldersEnabled = !semanticState.isRunning
                        val folderAlpha = if (foldersEnabled) 1f else 0.45f
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = if (semanticState.isAllFolders) {
                                MaterialTheme.colorScheme.inverseSurface.copy(alpha = if (foldersEnabled) 1f else 0.6f)
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHigh
                            },
                            border = BorderStroke(
                                1.dp,
                                if (semanticState.isAllFolders) {
                                    MaterialTheme.colorScheme.inverseSurface.copy(alpha = if (foldersEnabled) 1f else 0.6f)
                                } else {
                                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                }
                            ),
                            modifier = Modifier
                                .height(36.dp)
                                .clickable(enabled = foldersEnabled, onClick = onSelectAllFolders)
                                .testTag("semantic_folders_all_pill")
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.padding(horizontal = 14.dp)
                            ) {
                                Text(
                                    text = "All folders",
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontSize = 13.sp,
                                        fontWeight = if (semanticState.isAllFolders) FontWeight.SemiBold else FontWeight.Normal,
                                        color = (if (semanticState.isAllFolders) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface).copy(alpha = folderAlpha)
                                    )
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(4.dp))

                    val normalizedSemanticSelected = remember(semanticState.selectedFolders) {
                        semanticState.selectedFolders.mapTo(HashSet()) {
                            com.amresalehin.emregallery.intelligence.semantic.SemanticIndexingSettings.normalizeFolderPath(it)
                        }
                    }
                    CenteredScrollablePillRow(
                        rowModifier = Modifier.testTag("semantic_folders_horizontal_row"),
                        spacing = 8.dp
                    ) {
                        availableFolders.forEach { folder ->
                            val normalizedPath = com.amresalehin.emregallery.intelligence.semantic.SemanticIndexingSettings.normalizeFolderPath(folder.path)
                            val selected = !semanticState.isAllFolders && normalizedPath in normalizedSemanticSelected
                            SemanticFolderChip(
                                label = folder.name,
                                isSelected = selected,
                                enabled = !semanticState.isRunning,
                                onClick = { onToggleFolder(normalizedPath) },
                                testTag = "semantic_folder_chip_${folder.path.hashCode()}"
                            )
                        }
                    }
                }

                // Engine / Model capsule matching AiIndexingCard's Model section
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
                        shape = RoundedCornerShape(24.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(3.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val canSwitchModel = !semanticState.isRunning && !isDownloading
                            SemanticModelPill(
                                label = SemanticModelProfile.FAST.shortLabel,
                                isActive = semanticState.selectedProfile == SemanticModelProfile.FAST,
                                enabled = canSwitchModel,
                                onClick = {
                                    if (canSwitchModel) {
                                        if (semanticState.selectedProfile != SemanticModelProfile.FAST) {
                                            onSelectProfile(SemanticModelProfile.FAST)
                                        } else if (!semanticState.isModelInstalled) {
                                            onDownloadModel()
                                        }
                                    }
                                },
                                modifier = Modifier.weight(1f),
                                testTag = "semantic_model_pill_fast"
                            )
                            SemanticModelPill(
                                label = SemanticModelProfile.ACCURATE_MULTILINGUAL.shortLabel,
                                isActive = semanticState.selectedProfile == SemanticModelProfile.ACCURATE_MULTILINGUAL,
                                enabled = canSwitchModel,
                                onClick = {
                                    if (canSwitchModel) {
                                        if (semanticState.selectedProfile != SemanticModelProfile.ACCURATE_MULTILINGUAL) {
                                            onSelectProfile(SemanticModelProfile.ACCURATE_MULTILINGUAL)
                                        } else if (!semanticState.isModelInstalled) {
                                            onDownloadModel()
                                        }
                                    }
                                },
                                modifier = Modifier.weight(1f),
                                testTag = "semantic_model_pill_accurate"
                            )
                        }
                    }
                }

                IndexingCardActionButtonGrid(
                    actions = buildList {
                        if (semanticState.isRunning || isDownloading) {
                            add(
                                IndexingCardAction(
                                    label = if (isDownloading) "Cancel" else "Stop",
                                    leadingIcon = if (isDownloading) Icons.Outlined.Close else Icons.Default.Stop,
                                    isDestructive = true,
                                    onClick = onStopSemantic,
                                    testTag = "semantic_action_stop"
                                )
                            )
                        }
                        if (!semanticState.isModelInstalled && !isDownloading) {
                            add(
                                IndexingCardAction(
                                    label = "Download",
                                    leadingIcon = Icons.Default.Download,
                                    iconContentDescription = "Download semantic model",
                                    onClick = onDownloadModel,
                                    testTag = "semantic_action_download"
                                )
                            )
                        }
                        if (semanticState.isModelInstalled) {
                            add(
                                IndexingCardAction(
                                    label = "Re-index",
                                    leadingIcon = Icons.Outlined.Refresh,
                                    enabled = !semanticState.isRunning && !isDownloading && scopedTotal > 0,
                                    onClick = onReindexSemantic,
                                    testTag = "semantic_action_reindex"
                                )
                            )
                        }
                        add(
                            IndexingCardAction(
                                label = "Clear Data",
                                leadingIcon = Icons.Outlined.DeleteOutline,
                                enabled = !semanticState.isRunning && !isDownloading,
                                isDestructive = true,
                                onClick = onClearEmbeddings,
                                testTag = "semantic_action_clear"
                            )
                        )
                        if (semanticState.isModelInstalled) {
                            add(
                                IndexingCardAction(
                                    label = "Delete Model",
                                    leadingIcon = Icons.Outlined.DeleteForever,
                                    enabled = !semanticState.isRunning && !isDownloading,
                                    isDestructive = true,
                                    onClick = onDeleteModel,
                                    testTag = "semantic_action_delete_models"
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

@Composable
private fun SemanticFolderChip(
    label: String,
    isSelected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (isSelected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(
            1.dp,
            if (isSelected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
        ),
        modifier = Modifier
            .height(38.dp)
            .defaultMinSize(minWidth = 72.dp)
            .clickable(enabled = enabled, onClick = onClick)
            .testTag(testTag)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 14.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall.copy(
                    fontSize = 13.sp,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (isSelected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface
                ),
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
            )
        }
    }
}

@Composable
private fun SemanticModelPill(
    label: String,
    isActive: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    testTag: String
) {
    val activeBg = MaterialTheme.colorScheme.inverseSurface
    val activeText = MaterialTheme.colorScheme.inverseOnSurface

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = if (isActive) activeBg else Color.Transparent,
        modifier = modifier
            .fillMaxHeight()
            .clip(RoundedCornerShape(20.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .testTag(testTag)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 12.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall.copy(
                    fontSize = 13.sp,
                    fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (isActive) activeText else MaterialTheme.colorScheme.onSurface
                ),
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
            )
        }
    }
}
