package com.amresalehin.emregallery.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.amresalehin.emregallery.semantic.SemanticModelProfile
import java.text.NumberFormat
import kotlin.math.roundToInt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.runtime.saveable.rememberSaveable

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
            imageVector = Icons.Default.Search,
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

    val isDownloading = semanticState.isDownloadingModel
    var expanded by rememberSaveable { mutableStateOf(false) }
    val isRunning = semanticState.isRunning && !semanticState.isPaused
    val isPaused = semanticState.isRunning && semanticState.isPaused
    val isCompleted = semanticState.isModelInstalled && scopedTotal > 0 && semanticState.processed >= scopedTotal
    val isActive = isRunning || isDownloading

    var showActionMenu by remember { mutableStateOf(false) }

    Card(
        shape = RoundedCornerShape(26.dp),
        colors = CardDefaults.cardColors(containerColor = cardBackground),
        border = cardBorder,
        modifier = modifier
            .fillMaxWidth()
            .testTag("semantic_indexing_card")
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Header Row: Scanner Icon, Title, Stop button, Dynamic Corner Box Pill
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

                Text(
                    text = "Search",
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )

                if (semanticState.isRunning || isDownloading) {
                    IconButton(
                        onClick = onStopSemantic,
                        modifier = Modifier
                            .size(34.dp)
                            .testTag("semantic_stop_button")
                    ) {
                        Icon(
                            Icons.Default.Close,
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
                                !semanticState.isModelInstalled -> onDownloadModel()
                                isCompleted -> onReindexSemantic()
                                scopedTotal > 0 -> onToggleSemantic()
                            }
                        },
                        enabled = !semanticState.isModelInstalled || isDownloading || scopedTotal > 0,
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
                                        contentDescription = null,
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
                                        Icons.Default.Pause,
                                        contentDescription = "Pause",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                                isPaused -> {
                                    Icon(
                                        Icons.Default.PlayArrow,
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
                                        Icons.Default.Refresh,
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
                                        Icons.Default.PlayArrow,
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

                Box {
                    IconButton(
                        onClick = { showActionMenu = true },
                        modifier = Modifier
                            .size(34.dp)
                            .testTag("semantic_more_actions_button")
                    ) {
                        Icon(
                            Icons.Default.MoreVert,
                            contentDescription = "More Search options",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    DropdownMenu(
                        expanded = showActionMenu,
                        onDismissRequest = { showActionMenu = false }
                    ) {
                        if (semanticState.isRunning || isDownloading) {
                            DropdownMenuItem(
                                text = { Text(if (isDownloading) "Cancel Download" else "Stop Indexing") },
                                onClick = {
                                    showActionMenu = false
                                    onStopSemantic()
                                }
                            )
                        }
                        if (semanticState.isModelInstalled) {
                            DropdownMenuItem(
                                text = { Text(if (semanticState.isAllFolders) "Re-index All Media" else "Re-index Selected Folders") },
                                enabled = scopedTotal > 0 && !isDownloading,
                                onClick = {
                                    showActionMenu = false
                                    onReindexSemantic()
                                }
                            )
                        }
                        DropdownMenuItem(
                            text = { Text("Clear Embeddings") },
                            enabled = !semanticState.isRunning && !isDownloading,
                            onClick = {
                                showActionMenu = false
                                onClearEmbeddings()
                            }
                        )
                        if (semanticState.isModelInstalled) {
                            DropdownMenuItem(
                                text = { Text("Delete Models") },
                                enabled = !semanticState.isRunning && !isDownloading,
                                onClick = {
                                    showActionMenu = false
                                    onDeleteModel()
                                }
                            )
                        }
                    }
                }

                IconButton(
                    onClick = { expanded = !expanded },
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(
                        imageVector = if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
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

                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = if (semanticState.isAllFolders) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(
                                1.dp,
                                if (semanticState.isAllFolders) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                            ),
                            modifier = Modifier
                                .height(36.dp)
                                .clickable(enabled = !semanticState.isRunning, onClick = onSelectAllFolders)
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
                                        color = if (semanticState.isAllFolders) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface
                                    )
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(4.dp))

                    CenteredScrollablePillRow(
                        rowModifier = Modifier.testTag("semantic_folders_horizontal_row"),
                        spacing = 8.dp
                    ) {
                        availableFolders.forEach { folder ->
                            val selected = !semanticState.isAllFolders && folder.path in semanticState.selectedFolders
                            SemanticFolderChip(
                                label = folder.name,
                                isSelected = selected,
                                enabled = !semanticState.isRunning,
                                onClick = { onToggleFolder(folder.path) },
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
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 6.dp, vertical = 5.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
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

                if (semanticState.failedCount > 0) {
                    Text(
                        text = "${semanticState.failedCount} item${if (semanticState.failedCount == 1) "" else "s"} skipped (unreadable or failed to embed)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                semanticState.error?.takeIf { it.isNotBlank() }?.let { err ->
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                }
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
                overflow = TextOverflow.Ellipsis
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
        shape = RoundedCornerShape(16.dp),
        color = if (isActive) activeBg else MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(
            1.dp,
            if (isActive) activeBg else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
        ),
        modifier = modifier
            .height(34.dp)
            .clip(RoundedCornerShape(16.dp))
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
                    fontSize = 12.sp,
                    fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (isActive) activeText else MaterialTheme.colorScheme.onSurface
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
