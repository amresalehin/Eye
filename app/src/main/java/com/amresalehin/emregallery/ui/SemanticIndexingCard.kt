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
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.amresalehin.emregallery.semantic.SemanticSearchConstants
import java.text.NumberFormat
import kotlin.math.roundToInt

@Composable
private fun SemanticSearchIcon(
    modifier: Modifier = Modifier,
    tint: Color = Color(0xFF181C22)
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
 * Minimalist 26dp indexing card for on-device CLIP ViT-B/32 visual semantic search,
 * matching OcrIndexingCard and AiIndexingCard.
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
    availableFolders: List<FaceFolderInfo> = emptyList(),
    onToggleFolder: (String) -> Unit = {},
    onSelectAllFolders: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val scopedTotal = if (countsReady) semanticState.scopedTotalPhotos
    else semanticState.scopedTotalPhotos.takeIf { it > 0 } ?: totalPhotos

    val downloadProgress = if (semanticState.isDownloadingModel && semanticState.downloadTotalBytes > 0L) {
        (semanticState.downloadBytes.toFloat() / semanticState.downloadTotalBytes.toFloat()).coerceIn(0f, 1f)
    } else 0f

    val indexProgress = if (scopedTotal > 0) {
        (semanticState.processed.toFloat() / scopedTotal).coerceIn(0f, 1f)
    } else 0f

    val effectiveProgress = if (semanticState.isDownloadingModel) downloadProgress else indexProgress
    val animatedProgress by animateFloatAsState(targetValue = effectiveProgress, label = "semantic_progress")
    val percent = (effectiveProgress * 100f).roundToInt()

    val isRunning = semanticState.isRunning && !semanticState.isPaused
    val isPaused = semanticState.isRunning && semanticState.isPaused
    val isCompleted = semanticState.isModelInstalled && scopedTotal > 0 && semanticState.processed >= scopedTotal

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
            // Header Row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 18.dp),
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
                        text = "Semantic Search",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val subtitle = when {
                        semanticState.isDownloadingModel -> {
                            val mbDone = semanticState.downloadBytes / (1024L * 1024L)
                            val mbTotal = (semanticState.downloadTotalBytes / (1024L * 1024L)).coerceAtLeast(1L)
                            "${SemanticSearchConstants.MODEL_DISPLAY_NAME} · $mbDone / $mbTotal MB"
                        }
                        !semanticState.isModelInstalled -> "${SemanticSearchConstants.MODEL_DISPLAY_NAME} · ~155 MB"
                        else -> "${numberFormat.format(semanticState.processed)} / ${numberFormat.format(scopedTotal)} · $percent%"
                    }
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (semanticState.isRunning || semanticState.isDownloadingModel) {
                    IconButton(
                        onClick = onStopSemantic,
                        modifier = Modifier
                            .size(34.dp)
                            .testTag("semantic_stop_button")
                    ) {
                        Icon(
                            Icons.Default.Stop,
                            contentDescription = "Stop",
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                }

                Box {
                    Surface(
                        onClick = {
                            when {
                                semanticState.isDownloadingModel -> Unit
                                !semanticState.isModelInstalled -> onDownloadModel()
                                isCompleted -> showActionMenu = true
                                scopedTotal > 0 -> onToggleSemantic()
                            }
                        },
                        shape = CircleShape,
                        color = if (isRunning || semanticState.isDownloadingModel) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.85f)
                        },
                        modifier = Modifier
                            .size(38.dp)
                            .testTag("semantic_primary_action")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            when {
                                semanticState.isDownloadingModel -> CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                                !semanticState.isModelInstalled -> Icon(
                                    Icons.Default.Download,
                                    contentDescription = "Download CLIP model",
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(19.dp)
                                )
                                isRunning -> Icon(
                                    Icons.Default.Pause,
                                    contentDescription = "Pause",
                                    tint = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.size(19.dp)
                                )
                                isPaused -> Icon(
                                    Icons.Default.PlayArrow,
                                    contentDescription = "Resume",
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(19.dp)
                                )
                                isCompleted -> Icon(
                                    Icons.Default.Check,
                                    contentDescription = "Options",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(19.dp)
                                )
                                else -> Icon(
                                    Icons.Default.PlayArrow,
                                    contentDescription = "Start semantic indexing",
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                        }
                    }

                    DropdownMenu(
                        expanded = showActionMenu,
                        onDismissRequest = { showActionMenu = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("Re-index all") },
                            onClick = {
                                showActionMenu = false
                                onReindexSemantic()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Clear embeddings") },
                            onClick = {
                                showActionMenu = false
                                onClearEmbeddings()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Delete CLIP model") },
                            onClick = {
                                showActionMenu = false
                                onDeleteModel()
                            }
                        )
                    }
                }
            }

            // Integrated 2dp divider progress bar
            LinearProgressIndicator(
                progress = { animatedProgress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp),
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
            )

            // Error line if present
            if (!semanticState.error.isNullOrBlank()) {
                Text(
                    text = semanticState.error,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.error
                    ),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp)
                )
            }

            // Folder scope pills (mirrors OCR & AI Vision cards)
            if (availableFolders.isNotEmpty() && semanticState.isModelInstalled) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 18.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilterChip(
                        selected = semanticState.isAllFolders,
                        onClick = onSelectAllFolders,
                        enabled = !semanticState.isRunning,
                        label = { Text("All folders", fontSize = 12.sp) }
                    )
                    availableFolders.take(12).forEach { folder ->
                        val selected = !semanticState.isAllFolders && folder.path in semanticState.selectedFolders
                        FilterChip(
                            selected = selected,
                            onClick = { onToggleFolder(folder.path) },
                            enabled = !semanticState.isRunning,
                            label = {
                                Text(
                                    text = "${folder.name} (${folder.photoCount})",
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        )
                    }
                }
            }
        }
    }
}
