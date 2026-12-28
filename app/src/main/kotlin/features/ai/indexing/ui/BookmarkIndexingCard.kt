package com.amresalehin.emregallery.ai.indexing

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.amresalehin.emregallery.ai.indexing.service.IndexingForegroundService
import com.amresalehin.emregallery.core.preferences.AiConfig
import com.amresalehin.emregallery.core.preferences.AiFeatureSlot
import com.amresalehin.emregallery.core.preferences.AiProviderProfile
import com.amresalehin.emregallery.core.preferences.PreferencesRepository
import com.amresalehin.emregallery.files.explorer.CenteredScrollablePillRow
import com.amresalehin.emregallery.ai.ocr.vlm.LocalVlmVisionAnalyzer
import com.amresalehin.emregallery.people.ui.IndexingCardAction
import com.amresalehin.emregallery.people.ui.IndexingCardActionButtonGrid
import com.amresalehin.emregallery.bookmarks.WebClipperEngine
import com.amresalehin.emregallery.backup.BackupRestoreEvents
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.NumberFormat
import kotlin.math.roundToInt

@Composable
private fun BookmarkScannerIcon(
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

            // Match the scanner-frame corners used by OCR, Vision, Search, Face, Vault, and Speech icons.
            drawLine(tint, Offset(0f, 0f), Offset(cornerLength, 0f), strokeWidth)
            drawLine(tint, Offset(0f, 0f), Offset(0f, cornerLength), strokeWidth)

            drawLine(tint, Offset(w, 0f), Offset(w - cornerLength, 0f), strokeWidth)
            drawLine(tint, Offset(w, 0f), Offset(w, cornerLength), strokeWidth)

            drawLine(tint, Offset(0f, h), Offset(cornerLength, h), strokeWidth)
            drawLine(tint, Offset(0f, h), Offset(0f, h - cornerLength), strokeWidth)

            drawLine(tint, Offset(w, h), Offset(w - cornerLength, h), strokeWidth)
            drawLine(tint, Offset(w, h), Offset(w, h - cornerLength), strokeWidth)
        }
        Icon(
            imageVector = Icons.Outlined.Language,
            contentDescription = null,
            modifier = Modifier.size(14.dp),
            tint = tint
        )
    }
}

private data class BookmarkIndexingCounts(
    val totalBookmarks: Int = 0,
    val enrichedBookmarks: Int = 0
)

/**
 * Minimalist monochrome Bookmark AI indexing & enrichment card for Indexing Status.
 * Pixel-aligned with OcrIndexingCard, AiIndexingCard, SemanticIndexingCard, KnowledgeVaultIndexingCard & SpeechIndexingCard.
 */
@Composable
fun BookmarkIndexingCard(
    cardBackground: Color,
    cardBorder: BorderStroke,
    numberFormat: NumberFormat,
    onOpenAiSettings: (() -> Unit)? = null,
    refreshTrigger: Int = 0,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val aiPrefs = remember(context) { PreferencesRepository.getInstance(context) }
    val aiConfig by remember(aiPrefs) {
        aiPrefs.aiConfigFor(AiFeatureSlot.BOOKMARKS)
    }.collectAsStateWithLifecycle(initialValue = AiConfig())
    val allProviders by aiPrefs.aiProviders.collectAsStateWithLifecycle(initialValue = emptyList())
    val featureAssignments by aiPrefs.aiFeatureAssignments.collectAsStateWithLifecycle(initialValue = emptyMap())
    val clipsVersion by WebClipperEngine.clipsVersion.collectAsStateWithLifecycle()
    val restoreVersion by BackupRestoreEvents.restoreVersion.collectAsStateWithLifecycle()
    val serviceTaskStates by IndexingForegroundService.taskStates.collectAsStateWithLifecycle()
    val bookmarkTask = serviceTaskStates[IndexingForegroundService.TASK_BOOKMARKS]

    val isTaskActive = bookmarkTask?.running == true
    val isPaused = isTaskActive && bookmarkTask.paused
    val isRunning = isTaskActive && !isPaused

    var expanded by rememberSaveable { mutableStateOf(false) }
    var showResetDialog by remember { mutableStateOf(false) }
    var isResetting by remember { mutableStateOf(false) }
    var counts by remember { mutableStateOf(BookmarkIndexingCounts()) }
    var isAiReady by remember { mutableStateOf(false) }

    LaunchedEffect(context, restoreVersion, refreshTrigger, isTaskActive) {
        counts = withContext(Dispatchers.IO) {
            val clips = runCatching { WebClipperEngine.listClips(context) }
                .getOrDefault(emptyList())
                .filter { WebClipperEngine.isClipEligibleForAiEnrichment(it) }
            val enriched = clips.count { WebClipperEngine.isClipAiEnriched(it) }
            BookmarkIndexingCounts(
                totalBookmarks = clips.size,
                enrichedBookmarks = enriched
            )
        }
    }
    LaunchedEffect(context, clipsVersion, isTaskActive) {
        // While cloud/local enrichment is actively running, liveTotal/liveProcessed come from bookmarkTask;
        // avoid re-reading every bookmark file from disk on every single clip.
        if (isTaskActive) return@LaunchedEffect
        counts = withContext(Dispatchers.IO) {
            val clips = runCatching { WebClipperEngine.listClips(context) }
                .getOrDefault(emptyList())
                .filter { WebClipperEngine.isClipEligibleForAiEnrichment(it) }
            val enriched = clips.count { WebClipperEngine.isClipAiEnriched(it) }
            BookmarkIndexingCounts(
                totalBookmarks = clips.size,
                enrichedBookmarks = enriched
            )
        }
    }

    LaunchedEffect(context, aiConfig, allProviders, featureAssignments, restoreVersion, refreshTrigger) {
        isAiReady = withContext(Dispatchers.IO) {
            WebClipperEngine.isAiEnrichmentReady(context)
        }
    }

    val configuredProviders = remember(allProviders) {
        allProviders.filter {
            it.isConfigured && !LocalVlmVisionAnalyzer.isOnDeviceEndpoint(it.baseUrl)
        }.distinctBy { it.id }
    }
    val selectedProviderId = featureAssignments[AiFeatureSlot.BOOKMARKS] ?: aiConfig.providerId
    val liveTotal = if (isTaskActive && bookmarkTask.total > 0) {
        bookmarkTask.total
    } else {
        counts.totalBookmarks
    }
    val liveProcessed = if (isTaskActive && bookmarkTask.total > 0) {
        bookmarkTask.processed
    } else {
        counts.enrichedBookmarks
    }
    val failedCount = bookmarkTask?.failed?.coerceAtLeast(0) ?: 0
    val rawProgress = if (liveTotal > 0) (liveProcessed.toFloat() / liveTotal.toFloat()).coerceIn(0f, 1f) else 0f
    val animatedProgress by animateFloatAsState(targetValue = rawProgress, label = "bookmark_indexing_progress")
    val percent = when {
        liveTotal <= 0 -> 0
        liveProcessed >= liveTotal && failedCount == 0 -> 100
        else -> (rawProgress * 100f).roundToInt().coerceIn(0, 99)
    }
    val isCompleted = isAiReady && !isTaskActive && counts.totalBookmarks > 0 && counts.enrichedBookmarks >= counts.totalBookmarks
    var dismissedBookmarkError by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(bookmarkTask?.error, isTaskActive) {
        if (isTaskActive || bookmarkTask?.error.isNullOrBlank()) dismissedBookmarkError = null
    }
    val taskError = bookmarkTask?.error?.takeIf { it.isNotBlank() && it != "Cancelled" && it != dismissedBookmarkError }

    fun startOrToggle() {
        when {
            isRunning -> IndexingForegroundService.pause(context, IndexingForegroundService.TASK_BOOKMARKS)
            isPaused -> IndexingForegroundService.resume(context, IndexingForegroundService.TASK_BOOKMARKS)
            !isAiReady -> onOpenAiSettings?.invoke()
            isCompleted -> IndexingForegroundService.startBookmarks(context, rescanAll = true)
            else -> IndexingForegroundService.startBookmarks(context, rescanAll = false)
        }
    }

    Card(
        shape = RoundedCornerShape(26.dp),
        colors = CardDefaults.cardColors(containerColor = cardBackground),
        border = cardBorder,
        modifier = modifier
            .fillMaxWidth()
            .testTag("bookmark_indexing_card")
    ) {
        val bookmarkSubtitle = when {
            isPaused -> buildString {
                append("Paused")
                if (liveTotal > 0) {
                    append(" · ")
                    append(numberFormat.format(liveProcessed.coerceAtMost(liveTotal)))
                    append(" / ")
                    append(numberFormat.format(liveTotal))
                    append(" bookmarks")
                }
                if (failedCount > 0) {
                    append(" · ")
                    append(numberFormat.format(failedCount))
                    append(" failed")
                }
            }
            isRunning && liveTotal > 0 -> buildString {
                append(numberFormat.format(liveProcessed.coerceAtMost(liveTotal)))
                append(" / ")
                append(numberFormat.format(liveTotal))
                append(" bookmarks")
                if (failedCount > 0) {
                    append(" · ")
                    append(numberFormat.format(failedCount))
                    append(" failed")
                }
            }
            !isAiReady -> "AI not configured"
            liveTotal > 0 -> buildString {
                append(numberFormat.format(liveProcessed.coerceAtMost(liveTotal)))
                append(" / ")
                append(numberFormat.format(liveTotal))
                append(" bookmarks")
                if (failedCount > 0) {
                    append(" · ")
                    append(numberFormat.format(failedCount))
                    append(" failed")
                }
            }
            else -> "No bookmarks saved"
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
                        BookmarkScannerIcon(tint = MaterialTheme.colorScheme.onSurface)
                    }
                }

                Spacer(Modifier.width(16.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Bookmarks",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = bookmarkSubtitle,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        ),
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .fillMaxWidth()
                            .basicMarquee(iterations = Int.MAX_VALUE)
                            .testTag("bookmark_status_subtitle")
                    )
                }

                if (isTaskActive) {
                    IconButton(
                        onClick = { IndexingForegroundService.cancel(context, IndexingForegroundService.TASK_BOOKMARKS) },
                        modifier = Modifier
                            .size(34.dp)
                            .testTag("bookmark_stop_button")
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
                    onClick = { startOrToggle() },
                    enabled = !isResetting && (isTaskActive || (if (!isAiReady) onOpenAiSettings != null else counts.totalBookmarks > 0)),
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
                        .testTag("bookmark_corner_box_action")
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
                                    text = "$percent%",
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
                                    text = "Resume ($percent%)",
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.secondary
                                    ),
                                    maxLines = 1
                                )
                            }
                            !isAiReady -> {
                                Icon(
                                    imageVector = Icons.Default.Key,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    text = "Configure",
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    ),
                                    maxLines = 1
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
                                    ),
                                    maxLines = 1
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
                                    text = if (liveProcessed > 0) "Start ($percent%)" else "Start",
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    ),
                                    maxLines = 1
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

            // Minimalist Divider with integrated Progress Indicator matching sibling cards
            if (expanded || rawProgress > 0f) {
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
                    if (rawProgress > 0f) {
                        LinearProgressIndicator(
                            progress = { animatedProgress },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(2.dp),
                            color = if (isPaused) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary,
                            trackColor = Color.Transparent
                        )
                    }
                }
            }

            // Expanded Body: Model choice selector pill row + Action Button Grid (matching AiIndexingCard)
            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    IndexingCardIssuesSection(
                        failedCount = failedCount,
                        errorMessage = taskError,
                        isRunning = isTaskActive,
                        numberFormat = numberFormat,
                        itemWordSingular = "bookmark",
                        itemWordPlural = "bookmarks",
                        failedVerb = "failed to enrich",
                        primaryActionLabel = if (failedCount > 0 && isAiReady && !isTaskActive && !isResetting) "Retry" else null,
                        onPrimaryAction = if (failedCount > 0 && isAiReady && !isTaskActive && !isResetting) {
                            { IndexingForegroundService.startBookmarks(context, rescanAll = false) }
                        } else null,
                        onDismiss = if (taskError != null) {
                            {
                                dismissedBookmarkError = bookmarkTask?.error
                                IndexingForegroundService.clearIdleTaskSnapshot(
                                    context.applicationContext,
                                    IndexingForegroundService.TASK_BOOKMARKS
                                )
                            }
                        } else null,
                        sectionTestTag = "bookmark_error_section",
                        countTestTag = "bookmark_error_count_text",
                        messageTestTag = "bookmark_error_message",
                        dismissActionTestTag = "bookmark_error_dismiss_button",
                        dismissIconTestTag = "bookmark_error_dismiss_icon"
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
                                CenteredScrollablePillRow(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(3.dp),
                                    rowModifier = Modifier.fillMaxHeight(),
                                    spacing = 4.dp,
                                    outlinedRow = false
                                ) {
                                    val providerSwitchEnabled = !isTaskActive && !isResetting
                                    val providerContentAlpha = if (providerSwitchEnabled) 1f else 0.45f
                                    configuredProviders.forEach { provider ->
                                        val selected = provider.id == selectedProviderId
                                        Surface(
                                            onClick = {
                                                scope.launch {
                                                    try {
                                                        aiPrefs.setAiFeatureProvider(AiFeatureSlot.BOOKMARKS, provider.id)
                                                    } catch (_: Exception) {}
                                                }
                                            },
                                            enabled = providerSwitchEnabled,
                                            shape = RoundedCornerShape(20.dp),
                                            color = if (selected) {
                                                MaterialTheme.colorScheme.inverseSurface.copy(alpha = if (providerSwitchEnabled) 1f else 0.6f)
                                            } else {
                                                Color.Transparent
                                            },
                                            modifier = Modifier
                                                .height(38.dp)
                                                .widthIn(min = 72.dp, max = 160.dp)
                                                .testTag("bookmark_provider_${provider.id}")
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
                                                        color = (if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface).copy(alpha = providerContentAlpha)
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

                    IndexingCardActionButtonGrid(
                        actions = buildList {
                            if (isTaskActive) {
                                add(
                                    IndexingCardAction(
                                        label = "Stop",
                                        leadingIcon = Icons.Default.Stop,
                                        isDestructive = true,
                                        onClick = {
                                            IndexingForegroundService.cancel(
                                                context,
                                                IndexingForegroundService.TASK_BOOKMARKS
                                            )
                                        },
                                        testTag = "bookmark_action_stop"
                                    )
                                )
                            }
                            add(
                                IndexingCardAction(
                                    label = "Re-enrich",
                                    leadingIcon = Icons.Outlined.Refresh,
                                    enabled = isAiReady && !isTaskActive && !isResetting && counts.totalBookmarks > 0,
                                    onClick = {
                                        IndexingForegroundService.startBookmarks(context, rescanAll = true)
                                    },
                                    testTag = "bookmark_action_reenrich"
                                )
                            )
                            if (counts.enrichedBookmarks > 0) {
                                add(
                                    IndexingCardAction(
                                        label = "Reset",
                                        leadingIcon = Icons.Outlined.DeleteOutline,
                                        isDestructive = true,
                                        enabled = !isTaskActive && !isResetting,
                                        onClick = { showResetDialog = true },
                                        testTag = "bookmark_action_reset"
                                    )
                                )
                            }
                            if (onOpenAiSettings != null) {
                                add(
                                    IndexingCardAction(
                                        label = "Settings",
                                        leadingIcon = Icons.Outlined.Settings,
                                        onClick = onOpenAiSettings,
                                        testTag = "bookmark_action_settings"
                                    )
                                )
                            }
                        }
                    )
                }
            }
        }
    }

    if (showResetDialog) {
        AlertDialog(
            onDismissRequest = { showResetDialog = false },
            title = { Text("Reset Bookmark AI") },
            text = {
                Text("Clear AI-generated tags and enrichment status from saved bookmarks? Your bookmarks, notes, highlights, and manual tags will be preserved.")
            },
            confirmButton = {
                TextButton(
                    enabled = !isResetting,
                    onClick = {
                        showResetDialog = false
                        if (isResetting) return@TextButton
                        isResetting = true
                        IndexingForegroundService.cancel(context, IndexingForegroundService.TASK_BOOKMARKS)
                        scope.launch {
                            try {
                                WebClipperEngine.clearAiEnrichment(context)
                                IndexingForegroundService.clearIdleTaskSnapshot(
                                    context,
                                    IndexingForegroundService.TASK_BOOKMARKS
                                )
                            } finally {
                                isResetting = false
                            }
                        }
                    }
                ) {
                    Text("Reset", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}
