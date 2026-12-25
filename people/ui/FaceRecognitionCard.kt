package com.amresalehin.emregallery.people.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.amresalehin.emregallery.intelligence.indexing.EngineState
import com.amresalehin.emregallery.intelligence.indexing.FaceClusteringState
import com.amresalehin.emregallery.intelligence.indexing.FaceFindingState
import com.amresalehin.emregallery.intelligence.indexing.FaceFolderInfo
import com.amresalehin.emregallery.intelligence.indexing.ModelDownloadState
import com.amresalehin.emregallery.people.data.FaceRecognitionSettings
import com.amresalehin.emregallery.people.engine.BuffaloLFaceEngine
import com.amresalehin.emregallery.people.engine.YoloFaceConstants
import java.text.NumberFormat
import kotlin.math.roundToInt

/**
 * Minimalist dual-engine Face Recognition card supporting both YOLO v5 and Buffalo L.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FaceRecognitionCard(
    totalPhotos: Int,
    faceFindingState: FaceFindingState,
    engineState: EngineState,
    modelDownloadState: ModelDownloadState,
    clusteringState: FaceClusteringState,
    yoloFaceFindingState: FaceFindingState = faceFindingState,
    yoloModelDownloadState: ModelDownloadState = modelDownloadState,
    yoloClusteringState: FaceClusteringState = clusteringState,
    countsReady: Boolean,
    cardBackground: Color,
    cardBorder: BorderStroke,
    numberFormat: NumberFormat,
    onConfidenceChange: (Float, String) -> Unit,
    onMinGroupFacesChange: (Int, String) -> Unit,
    onClusterDistanceChange: (Float, String) -> Unit,
    onToggleFaceFinding: (String) -> Unit,
    onStopFaceFinding: (String) -> Unit,
    onRescanRequested: (String) -> Unit,
    onDownloadModel: (force: Boolean, engineId: String) -> Unit,
    onCancelDownload: (String) -> Unit,
    onClusterFaces: (Float, String) -> Unit,
    onResetClusters: (String) -> Unit,
    @Suppress("UNUSED_PARAMETER") onComparePipelines: (() -> Unit)? = null,
    onRetryFailedFaces: ((String) -> Unit)? = null,
    availableFolders: List<FaceFolderInfo> = emptyList(),
    onToggleFolder: (String) -> Unit = {},
    onSelectAllFolders: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val activeEngineId by remember(context) {
        FaceRecognitionSettings.activeEngineFlow(context)
    }.collectAsStateWithLifecycle()
    val isEnabled by remember(context) {
        FaceRecognitionSettings.faceRecognitionEnabledFlow(context)
    }.collectAsStateWithLifecycle()
    val videoScanEnabled by remember(context) {
        FaceRecognitionSettings.videoRecognitionEnabledFlow(context)
    }.collectAsStateWithLifecycle()

    val isYolo = activeEngineId == YoloFaceConstants.ENGINE_ID
    val engineId = if (isYolo) YoloFaceConstants.ENGINE_ID else BuffaloLFaceEngine.ENGINE_ID
    val finding = if (isYolo) yoloFaceFindingState else faceFindingState
    val download = if (isYolo) yoloModelDownloadState else modelDownloadState
    val clustering = if (isYolo) yoloClusteringState else clusteringState
    val isInstalled = if (isYolo) engineState.isYoloInstalled else engineState.isBuffaloLInstalled
    val distanceRange = if (isYolo) 0.14f..0.40f else 0.25f..0.65f
    val downloadPct = if (download.totalBytes > 0L) ((download.bytesReceived * 100L) / download.totalBytes).toInt().coerceIn(0, 100) else 0
    val peopleCount = clustering.summaries.size
    var showTuning by remember { mutableStateOf(false) }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = cardBackground,
        border = cardBorder,
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "People",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    val scopedTotal = finding.scopedTotalPhotos.takeIf { it > 0 } ?: totalPhotos
                    val statusText = when {
                        !isEnabled -> "Disabled"
                        download.isDownloading -> "Downloading $downloadPct%"
                        !isInstalled -> "Models not installed"
                        finding.isRunning -> "${numberFormat.format(finding.processed)} / ${numberFormat.format(scopedTotal)}"
                        clustering.isClusteringRunning -> "Grouping faces…"
                        countsReady -> "${numberFormat.format(finding.totalDetected)} faces · ${numberFormat.format(peopleCount)} people"
                        else -> "Ready"
                    }
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = isEnabled,
                    onCheckedChange = { FaceRecognitionSettings.setFaceRecognitionEnabled(context, it) }
                )
            }

            if (isEnabled) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    PeopleMinimalPill(
                        label = YoloFaceConstants.DISPLAY_NAME,
                        selected = isYolo,
                        onClick = {
                            FaceRecognitionSettings.setActiveEngine(context, YoloFaceConstants.ENGINE_ID)
                        }
                    )
                    PeopleMinimalPill(
                        label = BuffaloLFaceEngine.DISPLAY_NAME,
                        selected = !isYolo,
                        onClick = {
                            FaceRecognitionSettings.setActiveEngine(context, BuffaloLFaceEngine.ENGINE_ID)
                        }
                    )
                }

                if (download.isDownloading) {
                    LinearProgressIndicator(
                        progress = { (downloadPct / 100f).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth()
                    )
                } else if (finding.isRunning) {
                    val denom = (finding.scopedTotalPhotos.takeIf { it > 0 } ?: totalPhotos).coerceAtLeast(1)
                    LinearProgressIndicator(
                        progress = { (finding.processed.toFloat() / denom).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth()
                    )
                } else if (clustering.isClusteringRunning) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }

                val actions = buildList {
                    if (!isInstalled) {
                        add(
                            IndexingCardAction(
                                label = if (download.isDownloading) "Cancel" else "Download models",
                                onClick = {
                                    if (download.isDownloading) onCancelDownload(engineId)
                                    else onDownloadModel(false, engineId)
                                }
                            )
                        )
                    } else {
                        add(
                            IndexingCardAction(
                                label = if (finding.isRunning) "Stop" else "Scan",
                                onClick = {
                                    if (finding.isRunning) onStopFaceFinding(engineId)
                                    else onToggleFaceFinding(engineId)
                                }
                            )
                        )
                        add(
                            IndexingCardAction(
                                label = "Group",
                                enabled = !finding.isRunning && !clustering.isClusteringRunning && finding.totalDetected > 0,
                                onClick = { onClusterFaces(clustering.clusterDistance, engineId) }
                            )
                        )
                        add(
                            IndexingCardAction(
                                label = "Rescan",
                                enabled = !finding.isRunning && !clustering.isClusteringRunning,
                                onClick = { onRescanRequested(engineId) }
                            )
                        )
                        add(
                            IndexingCardAction(
                                label = if (showTuning) "Hide tuning" else "Tuning",
                                onClick = { showTuning = !showTuning }
                            )
                        )
                        if (finding.failedCount > 0 && onRetryFailedFaces != null) {
                            add(
                                IndexingCardAction(
                                    label = "Retry (${finding.failedCount})",
                                    enabled = !finding.isRunning,
                                    onClick = { onRetryFailedFaces(engineId) }
                                )
                            )
                        }
                        if (peopleCount > 0) {
                            add(
                                IndexingCardAction(
                                    label = "Reset groups",
                                    enabled = !finding.isRunning && !clustering.isClusteringRunning,
                                    isDestructive = true,
                                    onClick = { onResetClusters(engineId) }
                                )
                            )
                        }
                    }
                }
                IndexingCardActionButtonGrid(actions = actions)

                if (showTuning && isInstalled) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = "Scan videos",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = "Sample keyframes to detect people in videos",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = videoScanEnabled,
                                onCheckedChange = {
                                    FaceRecognitionSettings.setVideoRecognitionEnabled(context, it)
                                }
                            )
                        }
                        Text(
                            text = "Detection ${(finding.detectionConfidence * 100).roundToInt()}%",
                            style = MaterialTheme.typography.labelMedium
                        )
                        Slider(
                            value = finding.detectionConfidence.coerceIn(0.35f, 0.85f),
                            onValueChange = { onConfidenceChange(it, engineId) },
                            valueRange = 0.35f..0.85f
                        )
                        Text(
                            text = "Distance %.2f".format(clustering.clusterDistance),
                            style = MaterialTheme.typography.labelMedium
                        )
                        Slider(
                            value = clustering.clusterDistance.coerceIn(distanceRange.start, distanceRange.endInclusive),
                            onValueChange = { onClusterDistanceChange(it, engineId) },
                            valueRange = distanceRange
                        )
                        Text(
                            text = "Min group size ${clustering.minGroupFaces}",
                            style = MaterialTheme.typography.labelMedium
                        )
                        Slider(
                            value = clustering.minGroupFaces.toFloat(),
                            onValueChange = { onMinGroupFacesChange(it.roundToInt(), engineId) },
                            valueRange = 1f..10f,
                            steps = 8
                        )

                        if (availableFolders.isNotEmpty()) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                PeopleMinimalPill(
                                    label = "All folders",
                                    selected = finding.isAllFolders,
                                    onClick = onSelectAllFolders
                                )
                                availableFolders.take(12).forEach { folder ->
                                    PeopleMinimalPill(
                                        label = folder.name,
                                        selected = !finding.isAllFolders && folder.path in finding.selectedFolders,
                                        onClick = { onToggleFolder(folder.path) }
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
