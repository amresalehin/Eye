package com.amresalehin.emregallery.intelligence.indexing

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.amresalehin.emregallery.files.explorer.CenteredScrollablePillRow
import com.amresalehin.emregallery.intelligence.ask.AiIndexingSettings
import com.amresalehin.emregallery.people.ui.IndexingCardAction
import com.amresalehin.emregallery.people.ui.IndexingCardActionButtonGrid
import java.text.NumberFormat
import kotlin.math.roundToInt

@Composable
private fun VisionIcon(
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

            // Match the scanner-frame corners used by the OCR and Face icons.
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
            imageVector = Icons.Outlined.Visibility,
            contentDescription = null,
            modifier = Modifier.size(14.dp),
            tint = tint
        )
    }
}

@Composable
fun AiIndexingCard(
    totalPhotos: Int,
    aiState: AiIndexingState,
    countsReady: Boolean,
    cardBackground: Color,
    cardBorder: BorderStroke,
    numberFormat: NumberFormat,
    onToggleAi: () -> Unit,
    onStopAi: () -> Unit,
    onReindexAi: () -> Unit,
    onRetryFailedAi: () -> Unit,
    onClearCache: () -> Unit,
    onSelectProvider: (String) -> Unit = {},
    onDownloadLocalVlm: (com.amresalehin.emregallery.intelligence.ocr.vlm.DeepReadModel) -> Unit = {},
    onCancelLocalVlmDownload: () -> Unit = {},
    onDismissError: () -> Unit = {},
    onOpenAiSettings: (() -> Unit)? = null,
    availableFolders: List<FaceFolderInfo> = emptyList(),
    onToggleFolder: (String) -> Unit = {},
    onSelectAllFolders: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val aiTotalPhotos = if (countsReady) aiState.scopedTotalPhotos else aiState.scopedTotalPhotos.takeIf { it > 0 } ?: totalPhotos
    val progress = if (aiTotalPhotos > 0) (aiState.processed.toFloat() / aiTotalPhotos).coerceIn(0f, 1f) else 0f
    val animatedProgress by animateFloatAsState(targetValue = progress, label = "ai_progress")
    val percent = (progress * 100f).roundToInt()
    val skeletonAlpha by rememberInfiniteTransition(label = "ai_model_skeleton")
        .animateFloat(
            initialValue = 0.35f,
            targetValue = 0.75f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 900),
                repeatMode = RepeatMode.Reverse
            ),
            label = "ai_model_skeleton_alpha"
        )

    var expanded by rememberSaveable { mutableStateOf(false) }
    val isRunning = aiState.isRunning && !aiState.isPaused
    val isPaused = aiState.isRunning && aiState.isPaused
    val isDownloadingVlm = aiState.downloadingLocalVlmId != null
    val isCompleted = aiState.hasApiKey && aiTotalPhotos > 0 && aiState.processed >= aiTotalPhotos
    val normalizedSelectedFolders = remember(aiState.selectedFolders) {
        aiState.selectedFolders.mapTo(HashSet()) { AiIndexingSettings.normalizeFolderPath(it) }
    }

    Card(
        shape = RoundedCornerShape(26.dp),
        colors = CardDefaults.cardColors(containerColor = cardBackground),
        border = cardBorder,
        modifier = modifier
            .fillMaxWidth()
            .testTag("ai_indexing_card")
    ) {
        val hasOnlyFailuresLeft = aiState.hasApiKey && !aiState.isRunning && !isCompleted &&
            aiTotalPhotos > 0 && aiState.failedCount > 0 &&
            (aiState.processed + aiState.failedCount) >= aiTotalPhotos
        val normalizedError = aiState.error?.takeIf { it.isNotBlank() && it != "Cancelled" }
        val showErrorSection = aiState.failedCount > 0 || (!aiState.isRunning && normalizedError != null)

        val aiSubtitle = when {
            isPaused -> buildString {
                append("Paused")
                if (aiTotalPhotos > 0) {
                    append(" · ")
                    append(numberFormat.format(aiState.processed.coerceAtMost(aiTotalPhotos)))
                    append(" / ")
                    append(numberFormat.format(aiTotalPhotos))
                    append(" photos")
                }
                if (aiState.failedCount > 0) {
                    append(" · ")
                    append(numberFormat.format(aiState.failedCount))
                    append(" failed")
                }
            }
            !aiState.isRunning && !aiState.hasApiKey -> "AI not configured"
            !countsReady && !aiState.isRunning && aiTotalPhotos <= 0 -> "Loading…"
            aiTotalPhotos <= 0 -> "No photos in scope"
            else -> buildString {
                append(numberFormat.format(aiState.processed.coerceAtMost(aiTotalPhotos)))
                append(" / ")
                append(numberFormat.format(aiTotalPhotos))
                append(" photos")
                if (aiState.failedCount > 0) {
                    append(" · ")
                    append(numberFormat.format(aiState.failedCount))
                    append(" failed")
                }
                if (isRunning && aiState.itemsPerMinute > 0) {
                    append(" · ")
                    append(numberFormat.format(aiState.itemsPerMinute))
                    append("/min")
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
                        VisionIcon(tint = MaterialTheme.colorScheme.onSurface)
                    }
                }

                Spacer(Modifier.width(16.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Vision",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = aiSubtitle,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        ),
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .fillMaxWidth()
                            .basicMarquee(iterations = Int.MAX_VALUE)
                            .testTag("ai_status_subtitle")
                    )
                }

                if (aiState.isRunning) {
                    IconButton(
                        onClick = onStopAi,
                        modifier = Modifier
                            .size(34.dp)
                            .testTag("ai_stop_button")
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

                Box {
                    val cornerEnabled = when {
                        isRunning || isPaused -> true
                        !aiState.hasApiKey -> onOpenAiSettings != null
                        isDownloadingVlm -> false
                        hasOnlyFailuresLeft -> true
                        else -> countsReady && aiTotalPhotos > 0
                    }
                    Surface(
                        onClick = {
                            when {
                                isRunning || isPaused -> onToggleAi()
                                !aiState.hasApiKey -> onOpenAiSettings?.invoke()
                                hasOnlyFailuresLeft -> onRetryFailedAi()
                                isCompleted -> onReindexAi()
                                countsReady && aiTotalPhotos > 0 -> onToggleAi()
                            }
                        },
                        enabled = cornerEnabled,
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
                                else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (cornerEnabled) 0.5f else 0.25f)
                            }
                        ),
                        modifier = Modifier
                            .height(40.dp)
                            .defaultMinSize(minWidth = 92.dp)
                            .testTag("ai_corner_box_action")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            val idleContentAlpha = if (cornerEnabled) 1f else 0.38f
                            when {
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
                                !aiState.hasApiKey -> {
                                    Icon(
                                        Icons.Default.Key,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurface.copy(alpha = idleContentAlpha),
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(Modifier.width(5.dp))
                                    Text(
                                        text = "Configure",
                                        style = MaterialTheme.typography.labelMedium.copy(
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = idleContentAlpha)
                                        )
                                    )
                                }
                                hasOnlyFailuresLeft -> {
                                    Icon(
                                        Icons.Outlined.Refresh,
                                        contentDescription = "Retry failed",
                                        tint = MaterialTheme.colorScheme.error.copy(alpha = idleContentAlpha),
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Spacer(Modifier.width(5.dp))
                                    Text(
                                        text = "Retry (${aiState.failedCount})",
                                        style = MaterialTheme.typography.labelMedium.copy(
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.error.copy(alpha = idleContentAlpha)
                                        )
                                    )
                                }
                                isCompleted -> {
                                    Icon(
                                        Icons.Outlined.Refresh,
                                        contentDescription = "Rerun",
                                        tint = MaterialTheme.colorScheme.primary.copy(alpha = idleContentAlpha),
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Spacer(Modifier.width(5.dp))
                                    Text(
                                        text = "Rerun",
                                        style = MaterialTheme.typography.labelMedium.copy(
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = idleContentAlpha)
                                        )
                                    )
                                }
                                else -> {
                                    Icon(
                                        Icons.Outlined.PlayArrow,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurface.copy(alpha = idleContentAlpha),
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Spacer(Modifier.width(5.dp))
                                    Text(
                                        text = if (aiState.processed > 0) "Start ($percent%)" else "Start",
                                        style = MaterialTheme.typography.labelMedium.copy(
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = idleContentAlpha)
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
            if (expanded || progress > 0f) {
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
                    if (progress > 0f) {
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

            // Unified Minimal Body: Dynamic Issues Section + Folders + Model + Actions
            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Dedicated dynamic Error / Issues section directly below the progress line
                    AnimatedVisibility(visible = showErrorSection) {
                        AiIndexingIssuesSection(
                            failedCount = aiState.failedCount,
                            errorMessage = normalizedError,
                            isRunning = aiState.isRunning,
                            isDownloadingVlm = isDownloadingVlm,
                            hasApiKey = aiState.hasApiKey,
                            numberFormat = numberFormat,
                            onRetryFailed = onRetryFailedAi,
                            onDismissError = onDismissError,
                            onOpenAiSettings = onOpenAiSettings
                        )
                    }

                    if (availableFolders.isNotEmpty()) {
                        val folderSelectionEnabled = !aiState.isRunning
                        val allPillAlpha = if (folderSelectionEnabled) 1f else 0.38f
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            // Folder selector follows the Face Recognition card's selection UI.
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
                                    color = if (aiState.isAllFolders) {
                                        MaterialTheme.colorScheme.inverseSurface.copy(alpha = allPillAlpha)
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerHigh
                                    },
                                    border = BorderStroke(
                                        1.dp,
                                        if (aiState.isAllFolders) {
                                            MaterialTheme.colorScheme.inverseSurface.copy(alpha = allPillAlpha)
                                        } else {
                                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (folderSelectionEnabled) 0.35f else 0.2f)
                                        }
                                    ),
                                    modifier = Modifier
                                        .height(36.dp)
                                        .clip(RoundedCornerShape(16.dp))
                                        .clickable(enabled = folderSelectionEnabled, onClick = onSelectAllFolders)
                                        .testTag("ai_folders_all_pill")
                                ) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier.padding(horizontal = 14.dp)
                                    ) {
                                        Text(
                                            text = "All folders",
                                            style = MaterialTheme.typography.bodySmall.copy(
                                                fontSize = 13.sp,
                                                fontWeight = if (aiState.isAllFolders) FontWeight.SemiBold else FontWeight.Normal,
                                                color = (if (aiState.isAllFolders) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface)
                                                    .copy(alpha = allPillAlpha)
                                            )
                                        )
                                    }
                                }
                            }

                            CenteredScrollablePillRow(
                                rowModifier = Modifier.testTag("ai_folders_horizontal_row"),
                                spacing = 8.dp
                            ) {
                                availableFolders.forEach { folder ->
                                    val normalizedPath = AiIndexingSettings.normalizeFolderPath(folder.path)
                                    val selected = !aiState.isAllFolders && normalizedPath in normalizedSelectedFolders
                                    AiFolderChip(
                                        label = folder.name,
                                        isSelected = selected,
                                        enabled = folderSelectionEnabled,
                                        onClick = { onToggleFolder(normalizedPath) },
                                        testTag = "ai_folder_chip_${folder.path.hashCode()}"
                                    )
                                }
                            }
                        }
                    }

                    val unconfiguredLocalVlms = com.amresalehin.emregallery.intelligence.ocr.vlm.DeepReadModel.GENERAL_VISION_PRIORITY
                        .filter { it.id !in aiState.installedLocalVlmIds }
                    if (!aiState.providersLoaded || aiState.configuredProviders.isNotEmpty() || unconfiguredLocalVlms.isNotEmpty()) {
                        val providerSelectionEnabled = !aiState.isRunning && !isDownloadingVlm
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
                                border = BorderStroke(
                                    1.dp,
                                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(44.dp)
                            ) {
                                if (!aiState.providersLoaded) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .padding(3.dp)
                                            .testTag("ai_vision_model_selector_skeleton"),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        listOf(76.dp, 94.dp, 68.dp).forEachIndexed { index, width ->
                                            Box(
                                                modifier = Modifier
                                                    .width(width)
                                                    .fillMaxHeight()
                                                    .clip(RoundedCornerShape(20.dp))
                                                    .background(
                                                        MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = skeletonAlpha)
                                                    )
                                                    .testTag("ai_vision_model_skeleton_$index")
                                            )
                                        }
                                    }
                                } else {
                                    CenteredScrollablePillRow(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .padding(3.dp),
                                        rowModifier = Modifier.fillMaxHeight(),
                                        spacing = 4.dp,
                                        outlinedRow = false
                                    ) {
                                        aiState.configuredProviders.forEach { provider ->
                                            val selected = provider.id == aiState.selectedProviderId
                                            val pillAlpha = if (providerSelectionEnabled) 1f else 0.38f
                                            Surface(
                                                onClick = { onSelectProvider(provider.id) },
                                                enabled = providerSelectionEnabled,
                                                shape = RoundedCornerShape(20.dp),
                                                color = if (selected) {
                                                    MaterialTheme.colorScheme.inverseSurface.copy(alpha = pillAlpha)
                                                } else {
                                                    Color.Transparent
                                                },
                                                modifier = Modifier
                                                    .height(38.dp)
                                                    .widthIn(min = 72.dp, max = 160.dp)
                                                    .testTag("ai_vision_provider_" + provider.id)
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
                                                            color = (if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface)
                                                                .copy(alpha = pillAlpha)
                                                        ),
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                            }
                                        }
                                        unconfiguredLocalVlms.forEach { localModel ->
                                            val isThisDownloading = aiState.downloadingLocalVlmId == localModel.id
                                            val downloadPillEnabled = if (isThisDownloading) true else !aiState.isRunning && !isDownloadingVlm
                                            val downloadContentAlpha = if (downloadPillEnabled) 1f else 0.38f
                                            Surface(
                                                onClick = {
                                                    if (isThisDownloading) {
                                                        onCancelLocalVlmDownload()
                                                    } else {
                                                        onDownloadLocalVlm(localModel)
                                                    }
                                                },
                                                enabled = downloadPillEnabled,
                                                shape = RoundedCornerShape(20.dp),
                                                color = if (isThisDownloading) {
                                                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                                                } else {
                                                    Color.Transparent
                                                },
                                                modifier = Modifier
                                                    .height(38.dp)
                                                    .widthIn(min = 104.dp, max = 196.dp)
                                                    .testTag("ai_vision_download_${localModel.id}")
                                            ) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.Center,
                                                    modifier = Modifier
                                                        .fillMaxHeight()
                                                        .padding(horizontal = 12.dp)
                                                ) {
                                                    if (isThisDownloading) {
                                                        CircularProgressIndicator(
                                                            modifier = Modifier.size(13.dp),
                                                            strokeWidth = 2.dp,
                                                            color = MaterialTheme.colorScheme.primary
                                                        )
                                                        Spacer(Modifier.width(6.dp))
                                                        val dlPct = (aiState.localVlmDownloadProgress * 100f).roundToInt()
                                                        Text(
                                                            text = "${localModel.compactName} · $dlPct%",
                                                            style = MaterialTheme.typography.bodySmall.copy(
                                                                fontSize = 13.sp,
                                                                fontWeight = FontWeight.Medium,
                                                                color = MaterialTheme.colorScheme.primary
                                                            ),
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                        Spacer(Modifier.width(5.dp))
                                                        Icon(
                                                            imageVector = Icons.Outlined.Close,
                                                            contentDescription = "Cancel download",
                                                            tint = MaterialTheme.colorScheme.primary,
                                                            modifier = Modifier.size(13.dp)
                                                        )
                                                    } else {
                                                        Icon(
                                                            imageVector = Icons.Default.Download,
                                                            contentDescription = null,
                                                            tint = MaterialTheme.colorScheme.onSurface.copy(alpha = downloadContentAlpha),
                                                            modifier = Modifier.size(14.dp)
                                                        )
                                                        Spacer(Modifier.width(5.dp))
                                                        Text(
                                                            text = localModel.compactName,
                                                            style = MaterialTheme.typography.bodySmall.copy(
                                                                fontSize = 13.sp,
                                                                fontWeight = FontWeight.Normal,
                                                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = downloadContentAlpha)
                                                            ),
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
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

                    IndexingCardActionButtonGrid(
                        actions = buildList {
                            if (aiState.isRunning) {
                                add(
                                    IndexingCardAction(
                                        label = "Stop",
                                        leadingIcon = Icons.Default.Stop,
                                        isDestructive = true,
                                        onClick = onStopAi,
                                        testTag = "ai_action_stop"
                                    )
                                )
                            }
                            add(
                                IndexingCardAction(
                                    label = "Re-analyze",
                                    leadingIcon = Icons.Outlined.Refresh,
                                    enabled = !aiState.isRunning && !isDownloadingVlm && aiState.hasApiKey && countsReady && aiTotalPhotos > 0,
                                    onClick = onReindexAi,
                                    testTag = "ai_action_reindex"
                                )
                            )
                            add(
                                IndexingCardAction(
                                    label = "Clear Cache",
                                    leadingIcon = Icons.Outlined.DeleteOutline,
                                    enabled = !aiState.isRunning && !isDownloadingVlm,
                                    isDestructive = true,
                                    onClick = onClearCache,
                                    testTag = "ai_action_clear_cache"
                                )
                            )
                            if (onOpenAiSettings != null) {
                                add(
                                    IndexingCardAction(
                                        label = "Settings",
                                        leadingIcon = Icons.Outlined.Settings,
                                        onClick = onOpenAiSettings,
                                        testTag = "ai_action_settings"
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
private fun AiIndexingIssuesSection(
    failedCount: Int,
    errorMessage: String?,
    isRunning: Boolean,
    isDownloadingVlm: Boolean,
    hasApiKey: Boolean,
    numberFormat: NumberFormat,
    onRetryFailed: () -> Unit,
    onDismissError: () -> Unit,
    onOpenAiSettings: (() -> Unit)?
) {
    val sectionTitle = if (failedCount > 0) "Issues" else "Error"
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("ai_error_section"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.ErrorOutline,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = sectionTitle,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.error
                    )
                )
            }

            if (!isRunning) {
                IconButton(
                    onClick = onDismissError,
                    modifier = Modifier
                        .size(28.dp)
                        .testTag("ai_error_dismiss_icon")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "Dismiss",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }

        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.24f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.32f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    if (failedCount > 0) {
                        val photoWord = if (failedCount == 1) "photo" else "photos"
                        Text(
                            text = "${numberFormat.format(failedCount)} $photoWord failed to analyze",
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.error
                            ),
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier
                                .fillMaxWidth()
                                .basicMarquee(iterations = Int.MAX_VALUE)
                                .testTag("ai_error_count_text")
                        )
                    }
                    if (!errorMessage.isNullOrBlank()) {
                        Text(
                            text = errorMessage,
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontSize = 12.5.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            ),
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier
                                .fillMaxWidth()
                                .basicMarquee(iterations = Int.MAX_VALUE)
                                .testTag("ai_error_message")
                        )
                    }
                }

                if (!isRunning) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (failedCount > 0 && hasApiKey) {
                            AiIssueActionPill(
                                label = "Retry (${numberFormat.format(failedCount)})",
                                leadingIcon = Icons.Outlined.Refresh,
                                emphasized = true,
                                enabled = !isDownloadingVlm,
                                onClick = onRetryFailed,
                                testTag = "ai_retry_failed_button"
                            )
                        } else if (!hasApiKey && onOpenAiSettings != null) {
                            AiIssueActionPill(
                                label = "Configure",
                                leadingIcon = Icons.Default.Key,
                                emphasized = true,
                                enabled = true,
                                onClick = onOpenAiSettings,
                                testTag = "ai_error_configure_button"
                            )
                        }

                        AiIssueActionPill(
                            label = if (failedCount > 0) "Clear" else "Dismiss",
                            leadingIcon = Icons.Outlined.Close,
                            emphasized = false,
                            enabled = true,
                            onClick = onDismissError,
                            testTag = "ai_error_clear_button"
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AiIssueActionPill(
    label: String,
    leadingIcon: androidx.compose.ui.graphics.vector.ImageVector,
    emphasized: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    val contentAlpha = if (enabled) 1f else 0.38f
    val containerColor = if (emphasized) {
        MaterialTheme.colorScheme.inverseSurface.copy(alpha = contentAlpha)
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val contentColor = if (emphasized) {
        MaterialTheme.colorScheme.inverseOnSurface.copy(alpha = contentAlpha)
    } else {
        MaterialTheme.colorScheme.onSurface.copy(alpha = contentAlpha)
    }
    val borderColor = if (emphasized) {
        MaterialTheme.colorScheme.inverseSurface.copy(alpha = contentAlpha)
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (enabled) 0.45f else 0.25f)
    }

    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(14.dp),
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
        modifier = Modifier
            .height(34.dp)
            .testTag(testTag)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier.padding(horizontal = 12.dp)
        ) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(14.dp)
            )
            Spacer(Modifier.width(5.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontSize = 12.5.sp,
                    fontWeight = if (emphasized) FontWeight.SemiBold else FontWeight.Medium,
                    color = contentColor
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun AiFolderChip(
    label: String,
    isSelected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    val contentAlpha = if (enabled) 1f else 0.38f
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (isSelected) {
            MaterialTheme.colorScheme.inverseSurface.copy(alpha = contentAlpha)
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        border = BorderStroke(
            1.dp,
            if (isSelected) {
                MaterialTheme.colorScheme.inverseSurface.copy(alpha = contentAlpha)
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (enabled) 0.35f else 0.2f)
            }
        ),
        modifier = Modifier
            .height(38.dp)
            .defaultMinSize(minWidth = 72.dp)
            .clip(RoundedCornerShape(16.dp))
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
                    color = (if (isSelected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface)
                        .copy(alpha = contentAlpha)
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
