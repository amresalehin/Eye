package com.amresalehin.emre.people.ui

import com.amresalehin.emre.ai.indexing.IndexingCardIssuesSection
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
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Face
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.amresalehin.emre.people.engine.BuffaloLFaceEngine
import com.amresalehin.emre.people.engine.YoloFaceConstants
import com.amresalehin.emre.people.data.FaceRecognitionSettings
import com.amresalehin.emre.people.data.StageState
import java.text.NumberFormat
import kotlin.math.roundToInt
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material.icons.filled.CompareArrows
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.Tune
import com.amresalehin.emre.files.explorer.CenteredScrollablePillRow
import com.amresalehin.emre.ai.indexing.EngineState
import com.amresalehin.emre.ai.indexing.FaceClusteringState
import com.amresalehin.emre.ai.indexing.FaceFindingState
import com.amresalehin.emre.ai.indexing.FaceFolderInfo
import com.amresalehin.emre.ai.indexing.ModelDownloadState

@Composable
fun FaceRecognitionCard(
    totalPhotos: Int,
    faceFindingState: FaceFindingState,
    engineState: EngineState,
    modelDownloadState: ModelDownloadState,
    clusteringState: FaceClusteringState,
    yoloFaceFindingState: FaceFindingState = FaceFindingState(),
    yoloModelDownloadState: ModelDownloadState = ModelDownloadState(),
    yoloClusteringState: FaceClusteringState = FaceClusteringState(),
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
    onDeleteModel: ((String) -> Unit)? = null,
    onClusterFaces: (Float, String) -> Unit,
    onResetClusters: (String) -> Unit,
    onComparePipelines: (() -> Unit)? = null,
    onRetryFailedFaces: ((String) -> Unit)? = null,
    availableFolders: List<FaceFolderInfo> = emptyList(),
    onToggleFolder: (String) -> Unit = {},
    onSelectAllFolders: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val activeEngineInSettings by remember(context) {
        FaceRecognitionSettings.activeEngineFlow(context)
    }.collectAsStateWithLifecycle()
    val isFaceRecognitionEnabled by remember(context) {
        FaceRecognitionSettings.faceRecognitionEnabledFlow(context)
    }.collectAsStateWithLifecycle()

    val selectedEngineId = when {
        activeEngineInSettings == YoloFaceConstants.ENGINE_ID -> YoloFaceConstants.ENGINE_ID
        activeEngineInSettings == BuffaloLFaceEngine.ENGINE_ID -> BuffaloLFaceEngine.ENGINE_ID
        engineState.isBuffaloLInstalled -> BuffaloLFaceEngine.ENGINE_ID
        engineState.isYoloInstalled -> YoloFaceConstants.ENGINE_ID
        else -> BuffaloLFaceEngine.ENGINE_ID
    }

    val selectedOption = when {
        !isFaceRecognitionEnabled -> "disable"
        selectedEngineId == YoloFaceConstants.ENGINE_ID -> "yolo"
        else -> "buffalo"
    }

    val isYolo = selectedEngineId == YoloFaceConstants.ENGINE_ID
    val currentFindingState = if (isYolo) yoloFaceFindingState else faceFindingState
    val currentDownloadState = if (isYolo) yoloModelDownloadState else modelDownloadState
    val currentClusteringState = if (isYolo) yoloClusteringState else clusteringState

    val isModelInstalled = when (selectedEngineId) {
        YoloFaceConstants.ENGINE_ID -> engineState.isYoloInstalled
        BuffaloLFaceEngine.ENGINE_ID -> engineState.isBuffaloLInstalled
        else -> false
    }

    val isDownloading = currentDownloadState.isDownloading
    val isClusteringActive = currentClusteringState.isClusteringRunning || currentFindingState.clusteringStage.state == StageState.RUNNING
    var expanded by rememberSaveable { mutableStateOf(false) }
    var dismissedFaceError by remember(selectedEngineId) { mutableStateOf<String?>(null) }
    LaunchedEffect(currentFindingState.error, currentFindingState.isRunning) {
        if (currentFindingState.isRunning || currentFindingState.error.isNullOrBlank()) dismissedFaceError = null
    }
    val isScanningRunning = currentFindingState.isRunning && !currentFindingState.isPaused && !isClusteringActive
    val isScanningPaused = currentFindingState.isRunning && currentFindingState.isPaused

    val downloadPercent = if (currentDownloadState.totalBytes > 0) {
        ((currentDownloadState.bytesReceived.toFloat() / currentDownloadState.totalBytes) * 100f).roundToInt().coerceIn(0, 100)
    } else if (currentDownloadState.bytesReceived > 0) {
        val estimatedTotal = if (isYolo) 25L * 1024 * 1024 else 288L * 1024 * 1024
        ((currentDownloadState.bytesReceived.toFloat() / estimatedTotal) * 100f).roundToInt().coerceIn(0, 99)
    } else 0

    val effectiveTotalPhotos = if (currentFindingState.scopedTotalPhotos > 0 || !currentFindingState.isAllFolders) {
        currentFindingState.scopedTotalPhotos
    } else totalPhotos

    val scanProgress = if (effectiveTotalPhotos > 0) (currentFindingState.processed.toFloat() / effectiveTotalPhotos).coerceIn(0f, 1f) else 0f
    val scanPercent = when {
        effectiveTotalPhotos <= 0 -> 0
        currentFindingState.processed >= effectiveTotalPhotos && currentFindingState.failedCount == 0 -> 100
        else -> (scanProgress * 100f).toInt().coerceIn(0, 99)
    }
    val animatedScanProgress by animateFloatAsState(targetValue = scanProgress, label = "face_scan_progress")

    val isCompleted = isModelInstalled && !currentFindingState.isRunning && !isClusteringActive && effectiveTotalPhotos > 0 && currentFindingState.processed >= effectiveTotalPhotos && currentFindingState.failedCount == 0
    val hasOnlyFailuresLeft = effectiveTotalPhotos > 0 &&
        currentFindingState.processed >= effectiveTotalPhotos &&
        currentFindingState.failedCount > 0

    var showTuningDialog by remember { mutableStateOf(false) }
    var showDeleteModelConfirm by remember { mutableStateOf(false) }

    fun selectOption(option: String) {
        when (option) {
            "disable" -> {
                if (currentFindingState.isRunning) {
                    onStopFaceFinding(selectedEngineId)
                }
                if (currentDownloadState.isDownloading) {
                    onCancelDownload(selectedEngineId)
                }
                FaceRecognitionSettings.disableFaceRecognition(context)
            }
            "yolo" -> {
                if (isScanningRunning || isClusteringActive) return
                if (currentDownloadState.isDownloading && selectedEngineId != YoloFaceConstants.ENGINE_ID) {
                    onCancelDownload(selectedEngineId)
                }
                if (FaceRecognitionSettings.setActiveEngine(context, YoloFaceConstants.ENGINE_ID)) {
                    FaceRecognitionSettings.setFaceRecognitionEnabled(context, true)
                    dismissedFaceError = null
                    com.amresalehin.emre.ai.indexing.service.IndexingForegroundService.clearIdleTaskSnapshot(
                        context.applicationContext,
                        com.amresalehin.emre.ai.indexing.service.IndexingForegroundService.TASK_FACE
                    )
                }
            }
            "buffalo" -> {
                if (isScanningRunning || isClusteringActive) return
                if (currentDownloadState.isDownloading && selectedEngineId != BuffaloLFaceEngine.ENGINE_ID) {
                    onCancelDownload(selectedEngineId)
                }
                if (FaceRecognitionSettings.setActiveEngine(context, BuffaloLFaceEngine.ENGINE_ID)) {
                    FaceRecognitionSettings.setFaceRecognitionEnabled(context, true)
                    dismissedFaceError = null
                    com.amresalehin.emre.ai.indexing.service.IndexingForegroundService.clearIdleTaskSnapshot(
                        context.applicationContext,
                        com.amresalehin.emre.ai.indexing.service.IndexingForegroundService.TASK_FACE
                    )
                }
            }
        }
    }

    Card(
        shape = RoundedCornerShape(26.dp),
        colors = CardDefaults.cardColors(containerColor = cardBackground),
        border = cardBorder,
        modifier = modifier
            .fillMaxWidth()
            .testTag("face_recognition_card")
    ) {
        val faceSubtitle = when {
            selectedOption == "disable" -> "Disabled"
            isDownloading -> "Downloading model · $downloadPercent%"
            !isModelInstalled -> "Model not downloaded"
            isClusteringActive -> currentFindingState.groupingStatus.ifBlank {
                currentClusteringState.statusMessage ?: "Clustering faces…"
            }
            isScanningPaused -> buildString {
                append("Paused")
                if (effectiveTotalPhotos > 0) {
                    append(" · ")
                    append(numberFormat.format(currentFindingState.processed.coerceAtMost(effectiveTotalPhotos)))
                    append(" / ")
                    append(numberFormat.format(effectiveTotalPhotos))
                }
                if (currentFindingState.failedCount > 0) {
                    append(" · ")
                    append(numberFormat.format(currentFindingState.failedCount))
                    append(" failed")
                }
            }
            !countsReady && !currentFindingState.isRunning && effectiveTotalPhotos <= 0 -> "Loading…"
            effectiveTotalPhotos <= 0 -> "No photos in scope"
            else -> buildString {
                append(numberFormat.format(currentFindingState.processed.coerceAtMost(effectiveTotalPhotos)))
                append(" / ")
                append(numberFormat.format(effectiveTotalPhotos))
                if (currentFindingState.totalDetected > 0) {
                    append(" · ")
                    append(numberFormat.format(currentFindingState.totalDetected))
                    append(" faces")
                }
                if (currentClusteringState.summaries.isNotEmpty()) {
                    append(" · ")
                    append(numberFormat.format(currentClusteringState.summaries.size))
                    append(" people")
                }
                if (currentFindingState.failedCount > 0) {
                    append(" · ")
                    append(numberFormat.format(currentFindingState.failedCount))
                    append(" failed")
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
                // Circular Halo with FaceRecognitionIcon
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                    modifier = Modifier.size(46.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        FaceRecognitionIcon(tint = MaterialTheme.colorScheme.onSurface)
                    }
                }

                Spacer(Modifier.width(16.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Face",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = faceSubtitle,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        ),
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .fillMaxWidth()
                            .basicMarquee(iterations = Int.MAX_VALUE)
                            .testTag("face_status_subtitle")
                    )
                }

                // Cancel/Stop action button when scanning or paused
                if (isScanningRunning || isScanningPaused) {
                    IconButton(
                        onClick = { onStopFaceFinding(selectedEngineId) },
                        modifier = Modifier
                            .size(34.dp)
                            .testTag("face_stop_button")
                    ) {
                        Icon(
                            Icons.Outlined.Close,
                            contentDescription = "Cancel Face scan",
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(Modifier.width(4.dp))
                }

                // Dynamic Corner Box
                Box {
                    Surface(
                        onClick = {
                            when {
                                isDownloading -> onCancelDownload(selectedEngineId)
                                !isModelInstalled && selectedOption != "disable" -> onDownloadModel(true, selectedEngineId)
                                isCompleted -> onRescanRequested(selectedEngineId)
                                isClusteringActive -> { /* clustering active */ }
                                isScanningRunning || isScanningPaused -> onToggleFaceFinding(selectedEngineId)
                                hasOnlyFailuresLeft && onRetryFailedFaces != null -> onRetryFailedFaces(selectedEngineId)
                                selectedOption != "disable" -> onToggleFaceFinding(selectedEngineId)
                            }
                        },
                        enabled = selectedOption != "disable" && !isClusteringActive,
                        shape = RoundedCornerShape(14.dp),
                        color = when {
                            isDownloading || isScanningRunning || isClusteringActive -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                            isScanningPaused -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f)
                            else -> MaterialTheme.colorScheme.surfaceContainerHigh
                        },
                        border = BorderStroke(
                            1.dp,
                            when {
                                isDownloading || isScanningRunning || isClusteringActive -> MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
                                isScanningPaused -> MaterialTheme.colorScheme.secondary.copy(alpha = 0.5f)
                                else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                            }
                        ),
                        modifier = Modifier
                            .height(40.dp)
                            .defaultMinSize(minWidth = 92.dp)
                            .testTag("face_corner_box_action")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            when {
                                selectedOption == "disable" -> {
                                    Text(
                                        text = "Disabled",
                                        style = MaterialTheme.typography.labelMedium.copy(
                                            fontWeight = FontWeight.Normal,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                                        )
                                    )
                                }
                                isDownloading -> {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(13.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Spacer(Modifier.width(5.dp))
                                    Text(
                                        text = "$downloadPercent%",
                                        style = MaterialTheme.typography.labelMedium.copy(
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Icon(
                                        Icons.Outlined.Close,
                                        contentDescription = "Cancel download",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                                !isModelInstalled -> {
                                    Icon(
                                        Icons.Default.Download,
                                        contentDescription = "Download face model",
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
                                isClusteringActive -> {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(13.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = "Clustering…",
                                        style = MaterialTheme.typography.labelMedium.copy(
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    )
                                }
                                isScanningRunning -> {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(13.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Spacer(Modifier.width(5.dp))
                                    Text(
                                        text = "$scanPercent%",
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
                                isScanningPaused -> {
                                    Icon(
                                        Icons.Outlined.PlayArrow,
                                        contentDescription = "Resume",
                                        tint = MaterialTheme.colorScheme.secondary,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        text = "Resume ($scanPercent%)",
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
                                        text = when {
                                            hasOnlyFailuresLeft -> "Retry (${currentFindingState.failedCount} failed)"
                                            currentFindingState.processed > 0 -> "Start ($scanPercent%)"
                                            else -> "Start"
                                        },
                                        style = MaterialTheme.typography.labelMedium.copy(
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (hasOnlyFailuresLeft) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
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

            // Minimalist Divider with integrated Progress Indicator
            if (expanded || isDownloading || scanProgress > 0f) {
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
                    if (isDownloading) {
                        LinearProgressIndicator(
                            progress = { (downloadPercent / 100f).coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(2.dp),
                            color = MaterialTheme.colorScheme.secondary,
                            trackColor = Color.Transparent
                        )
                    } else if (scanProgress > 0f) {
                        LinearProgressIndicator(
                            progress = { animatedScanProgress },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(2.dp),
                            color = MaterialTheme.colorScheme.primary,
                            trackColor = Color.Transparent
                        )
                    }
                }
            }

            AnimatedVisibility(visible = expanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 14.dp)
            ) {
                val faceIssueError = currentFindingState.error?.takeIf {
                    it.isNotBlank() && it != "Cancelled" && it != dismissedFaceError
                }
                val hasFaceIssue = currentFindingState.failedCount > 0 || faceIssueError != null
                IndexingCardIssuesSection(
                    failedCount = currentFindingState.failedCount,
                    errorMessage = faceIssueError,
                    isRunning = currentFindingState.isRunning || isClusteringActive || isDownloading,
                    numberFormat = numberFormat,
                    itemWordSingular = "photo",
                    itemWordPlural = "photos",
                    failedVerb = "failed to scan",
                    primaryActionLabel = if (currentFindingState.failedCount > 0 && onRetryFailedFaces != null && isModelInstalled) {
                        "Retry (${numberFormat.format(currentFindingState.failedCount)})"
                    } else null,
                    primaryActionEnabled = !currentFindingState.isRunning && !isClusteringActive && !isDownloading,
                    onPrimaryAction = if (currentFindingState.failedCount > 0 && onRetryFailedFaces != null && isModelInstalled) {
                        { onRetryFailedFaces.invoke(selectedEngineId) }
                    } else null,
                    onDismiss = if (faceIssueError != null) {
                        {
                            dismissedFaceError = currentFindingState.error
                            com.amresalehin.emre.ai.indexing.service.IndexingForegroundService.clearIdleTaskSnapshot(
                                context.applicationContext,
                                com.amresalehin.emre.ai.indexing.service.IndexingForegroundService.TASK_FACE
                            )
                        }
                    } else null,
                    sectionTestTag = "face_error_section",
                    countTestTag = "face_error_count_text",
                    messageTestTag = "face_error_text",
                    primaryActionTestTag = "face_action_retry_failed",
                    dismissActionTestTag = "face_error_dismiss_button",
                    dismissIconTestTag = "face_error_dismiss_icon"
                )
                if (hasFaceIssue) {
                    Spacer(Modifier.height(12.dp))
                }
                // Engine Label (No explanatory text)
                Text(
                    text = "Engine",
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                )

                Spacer(Modifier.height(8.dp))

                // Engine Segmented Buttons: Yolo V5 | Buffalo L
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp)
                ) {
                    val engineSwitchEnabled = !isScanningRunning && !isClusteringActive
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(3.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FaceSegmentOption(
                            text = "Yolo V5",
                            isSelected = selectedOption == "yolo",
                            enabled = engineSwitchEnabled,
                            onClick = { selectOption("yolo") },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("face_engine_segment_yolo")
                        )

                        VerticalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                            modifier = Modifier.fillMaxHeight(0.6f).width(1.dp)
                        )

                        FaceSegmentOption(
                            text = "Buffalo L",
                            isSelected = selectedOption == "buffalo",
                            enabled = engineSwitchEnabled,
                            onClick = { selectOption("buffalo") },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("face_engine_segment_buffalo")
                        )
                    }
                }

                if (selectedOption != "disable") {
                    Spacer(Modifier.height(16.dp))

                    // Folders label matches the other card subheaders; All folders toggle stays right-aligned.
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

                        val foldersEnabled = !isScanningRunning && !isClusteringActive && !isDownloading
                        val folderContentAlpha = if (foldersEnabled) 1f else 0.45f
                        // "All folders" toggle pill
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = if (currentFindingState.isAllFolders) {
                                MaterialTheme.colorScheme.inverseSurface.copy(alpha = if (foldersEnabled) 1f else 0.6f)
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHigh
                            },
                            border = BorderStroke(
                                1.dp,
                                if (currentFindingState.isAllFolders) {
                                    MaterialTheme.colorScheme.inverseSurface.copy(alpha = if (foldersEnabled) 1f else 0.6f)
                                } else {
                                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                }
                            ),
                            modifier = Modifier
                                .height(36.dp)
                                .clickable(enabled = foldersEnabled, onClick = onSelectAllFolders)
                                .testTag("face_folders_all_pill")
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.padding(horizontal = 14.dp)
                            ) {
                                Text(
                                    text = "All folders",
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontSize = 13.sp,
                                        fontWeight = if (currentFindingState.isAllFolders) FontWeight.SemiBold else FontWeight.Normal,
                                        color = (if (currentFindingState.isAllFolders) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface).copy(alpha = folderContentAlpha)
                                    )
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(8.dp))

                    // Horizontally scrollable row of real device folders
                    if (availableFolders.isNotEmpty()) {
                        val foldersEnabled = !isScanningRunning && !isClusteringActive && !isDownloading
                        CenteredScrollablePillRow(
                            rowModifier = Modifier.testTag("face_folders_horizontal_row"),
                            spacing = 8.dp
                        ) {
                            availableFolders.forEach { folder ->
                                val isSelected = !currentFindingState.isAllFolders && folder.path in currentFindingState.selectedFolders
                                FolderChip(
                                    label = folder.name,
                                    isSelected = isSelected,
                                    enabled = foldersEnabled,
                                    onClick = { onToggleFolder(folder.path) },
                                    testTag = "face_folder_chip_${folder.name}"
                                )
                            }
                        }
                    }
                }

                val faceVisibleStatus = currentClusteringState.statusMessage?.takeIf { it.isNotBlank() }
                    ?: currentFindingState.groupingStatus.takeIf { it.isNotBlank() }
                if (faceVisibleStatus != null) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = faceVisibleStatus,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .fillMaxWidth()
                            .basicMarquee(iterations = Int.MAX_VALUE)
                            .testTag("face_status_message")
                    )
                }

                Spacer(Modifier.height(14.dp))

                IndexingCardActionButtonGrid(
                    actions = buildList {
                        if (isDownloading) {
                            add(
                                IndexingCardAction(
                                    label = "Cancel",
                                    leadingIcon = Icons.Outlined.Close,
                                    isDestructive = true,
                                    onClick = { onCancelDownload(selectedEngineId) },
                                    testTag = "face_action_cancel_download"
                                )
                            )
                        }
                        if (!isModelInstalled && !isDownloading) {
                            add(
                                IndexingCardAction(
                                    label = "Download",
                                    leadingIcon = Icons.Default.Download,
                                    iconContentDescription = "Download face model",
                                    onClick = { onDownloadModel(true, selectedEngineId) },
                                    testTag = "face_action_download_model"
                                )
                            )
                        }
                        if (isModelInstalled && !isDownloading && !currentFindingState.isRunning && !isClusteringActive && onDeleteModel != null) {
                            add(
                                IndexingCardAction(
                                    label = "Delete model",
                                    leadingIcon = Icons.Outlined.Delete,
                                    iconContentDescription = "Delete face model",
                                    isDestructive = true,
                                    onClick = { showDeleteModelConfirm = true },
                                    testTag = "face_action_delete_model"
                                )
                            )
                        }
                        if (currentFindingState.isRunning) {
                            add(
                                IndexingCardAction(
                                    label = "Stop",
                                    leadingIcon = Icons.Default.Stop,
                                    isDestructive = true,
                                    onClick = { onStopFaceFinding(selectedEngineId) },
                                    testTag = "face_action_stop_scan"
                                )
                            )
                        }
                        add(
                            IndexingCardAction(
                                label = "Rescan",
                                leadingIcon = Icons.Outlined.Refresh,
                                enabled = isModelInstalled && !isDownloading && !currentFindingState.isRunning && !isClusteringActive,
                                onClick = { onRescanRequested(selectedEngineId) },
                                testTag = "face_action_rescan"
                            )
                        )
                        add(
                            IndexingCardAction(
                                label = if (currentClusteringState.summaries.isNotEmpty()) "Regroup" else "Group",
                                leadingIcon = Icons.Outlined.Face,
                                enabled = (isModelInstalled || currentFindingState.processed > 0 || currentFindingState.totalDetected > 0) &&
                                    !isClusteringActive && !currentFindingState.isRunning,
                                onClick = {
                                    onClusterFaces(
                                        FaceRecognitionSettings.recognitionDistance(context, selectedEngineId),
                                        selectedEngineId
                                    )
                                },
                                testTag = "face_action_recluster"
                            )
                        )
                        add(
                            IndexingCardAction(
                                label = "Reset",
                                leadingIcon = Icons.Outlined.Restore,
                                enabled = !isClusteringActive && !currentFindingState.isRunning,
                                isDestructive = true,
                                onClick = { onResetClusters(selectedEngineId) },
                                testTag = "face_action_reset_clusters"
                            )
                        )
                        if (onComparePipelines != null) {
                            add(
                                IndexingCardAction(
                                    label = "Compare",
                                    leadingIcon = Icons.Default.CompareArrows,
                                    onClick = onComparePipelines,
                                    testTag = "face_action_compare_pipelines"
                                )
                            )
                        }
                        add(
                            IndexingCardAction(
                                label = "Tuning",
                                leadingIcon = Icons.Outlined.Tune,
                                onClick = { showTuningDialog = true },
                                testTag = "face_action_tuning"
                            )
                        )
                    }
                )

                Spacer(Modifier.height(6.dp))
            }
            }
        }
    }
    if (showDeleteModelConfirm && onDeleteModel != null) {
        val modelLabel = if (isYolo) "YOLO Face" else "Buffalo-L"
        AlertDialog(
            onDismissRequest = { showDeleteModelConfirm = false },
            title = { Text("Delete $modelLabel model?") },
            text = { Text("Removes downloaded model files from storage. You can re-download them anytime.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteModelConfirm = false
                        onDeleteModel(selectedEngineId)
                    }
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteModelConfirm = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showTuningDialog) {
        var confDraft by remember(selectedEngineId, currentFindingState.detectionConfidence) {
            mutableFloatStateOf(currentFindingState.detectionConfidence.coerceIn(0.35f, 0.95f))
        }
        var minGroupDraft by remember(selectedEngineId, currentClusteringState.minGroupFaces) {
            mutableIntStateOf(currentClusteringState.minGroupFaces.coerceIn(1, 10))
        }
        var distanceDraft by remember(selectedEngineId, currentClusteringState.clusterDistance) {
            mutableFloatStateOf(currentClusteringState.clusterDistance.coerceIn(0.25f, 0.75f))
        }
        AlertDialog(
            onDismissRequest = { showTuningDialog = false },
            title = { Text("Face Tuning") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column {
                        Text(
                            text = "Detection confidence: ${"%.2f".format(confDraft)}",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Slider(
                            value = confDraft,
                            onValueChange = { confDraft = it },
                            valueRange = 0.35f..0.95f
                        )
                    }
                    Column {
                        Text(
                            text = "Minimum faces per person: $minGroupDraft",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Slider(
                            value = minGroupDraft.toFloat(),
                            onValueChange = { minGroupDraft = it.roundToInt().coerceIn(1, 10) },
                            valueRange = 1f..10f,
                            steps = 8
                        )
                    }
                    Column {
                        Text(
                            text = "Cluster distance threshold: ${"%.2f".format(distanceDraft)}",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Slider(
                            value = distanceDraft,
                            onValueChange = { distanceDraft = it },
                            valueRange = 0.25f..0.75f
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onConfidenceChange(confDraft, selectedEngineId)
                        onMinGroupFacesChange(minGroupDraft, selectedEngineId)
                        onClusterDistanceChange(distanceDraft, selectedEngineId)
                        showTuningDialog = false
                    }
                ) {
                    Text("Apply")
                }
            },
            dismissButton = {
                TextButton(onClick = { showTuningDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun FolderChip(
    label: String,
    isSelected: Boolean,
    onClick: () -> Unit,
    testTag: String,
    enabled: Boolean = true
) {
    val contentAlpha = if (enabled) 1f else 0.45f
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (isSelected) MaterialTheme.colorScheme.inverseSurface.copy(alpha = if (enabled) 1f else 0.6f) else MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(
            1.dp,
            if (isSelected) MaterialTheme.colorScheme.inverseSurface.copy(alpha = if (enabled) 1f else 0.6f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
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
                    color = (if (isSelected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface).copy(alpha = contentAlpha)
                ),
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
            )
        }
    }
}

@Composable
private fun FaceSegmentOption(
    text: String,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val contentAlpha = if (enabled) 1f else 0.45f
    if (isSelected) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = if (enabled) 1f else 0.6f),
            modifier = modifier.fillMaxHeight()
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.fillMaxSize()
            ) {
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.inverseOnSurface.copy(alpha = contentAlpha)
                    )
                )
            }
        }
    } else {
        Box(
            contentAlignment = Alignment.Center,
            modifier = modifier
                .fillMaxHeight()
                .clip(RoundedCornerShape(20.dp))
                .clickable(enabled = enabled, onClick = onClick)
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall.copy(
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Normal,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = contentAlpha)
                )
            )
        }
    }
}

@Composable
private fun FaceRecognitionIcon(modifier: Modifier = Modifier, tint: Color = Color.Unspecified) {
    Box(
        modifier = modifier.size(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val strokeWidth = 1.6.dp.toPx()
            val cornerLength = 4.5.dp.toPx()
            val w = size.width
            val h = size.height

            // Top-left
            drawLine(tint, androidx.compose.ui.geometry.Offset(0f, 0f), androidx.compose.ui.geometry.Offset(cornerLength, 0f), strokeWidth)
            drawLine(tint, androidx.compose.ui.geometry.Offset(0f, 0f), androidx.compose.ui.geometry.Offset(0f, cornerLength), strokeWidth)

            // Top-right
            drawLine(tint, androidx.compose.ui.geometry.Offset(w, 0f), androidx.compose.ui.geometry.Offset(w - cornerLength, 0f), strokeWidth)
            drawLine(tint, androidx.compose.ui.geometry.Offset(w, 0f), androidx.compose.ui.geometry.Offset(w, cornerLength), strokeWidth)

            // Bottom-left
            drawLine(tint, androidx.compose.ui.geometry.Offset(0f, h), androidx.compose.ui.geometry.Offset(cornerLength, h), strokeWidth)
            drawLine(tint, androidx.compose.ui.geometry.Offset(0f, h), androidx.compose.ui.geometry.Offset(0f, h - cornerLength), strokeWidth)

            // Bottom-right
            drawLine(tint, androidx.compose.ui.geometry.Offset(w, h), androidx.compose.ui.geometry.Offset(w - cornerLength, h), strokeWidth)
            drawLine(tint, androidx.compose.ui.geometry.Offset(w, h), androidx.compose.ui.geometry.Offset(w, h - cornerLength), strokeWidth)
        }
        Icon(
            imageVector = Icons.Outlined.Face,
            contentDescription = null,
            modifier = Modifier.size(14.dp),
            tint = tint
        )
    }
}

internal data class IndexingCardAction(
    val label: String,
    val onClick: () -> Unit,
    val enabled: Boolean = true,
    val isDestructive: Boolean = false,
    val leadingIcon: ImageVector? = null,
    val iconContentDescription: String? = null,
    val testTag: String? = null
)

@Composable
internal fun IndexingCardActionButtonGrid(
    actions: List<IndexingCardAction>,
    modifier: Modifier = Modifier,
    columns: Int = 2,
    title: String? = "Actions"
) {
    if (actions.isEmpty()) return
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (!title.isNullOrBlank()) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            )
        }
        actions.chunked(columns.coerceAtLeast(1)).forEach { rowActions ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                rowActions.forEach { action ->
                    IndexingCardActionButton(
                        label = action.label,
                        onClick = action.onClick,
                        enabled = action.enabled,
                        isDestructive = action.isDestructive,
                        leadingIcon = action.leadingIcon,
                        iconContentDescription = action.iconContentDescription,
                        testTag = action.testTag,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
internal fun IndexingCardActionButton(
    label: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    isDestructive: Boolean = false,
    leadingIcon: ImageVector? = null,
    iconContentDescription: String? = null,
    testTag: String? = null,
    modifier: Modifier = Modifier
) {
    val contentColor = when {
        !enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
        isDestructive -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.onSurface
    }
    val borderColor = when {
        !enabled -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)
        isDestructive -> MaterialTheme.colorScheme.error.copy(alpha = 0.35f)
        else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
    }
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, borderColor),
        modifier = modifier
            .height(40.dp)
            .let { mod -> if (testTag != null) mod.testTag(testTag) else mod }
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            if (leadingIcon != null) {
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = iconContentDescription,
                    tint = contentColor,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(6.dp))
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = FontWeight.SemiBold,
                    color = contentColor
                ),
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
            )
        }
    }
}
