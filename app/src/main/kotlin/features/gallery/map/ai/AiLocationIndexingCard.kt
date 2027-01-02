package com.amresalehin.emre.gallery.map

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
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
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
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.amresalehin.emre.ai.indexing.IndexingCardIssuesSection
import com.amresalehin.emre.core.catalog.MediaCatalogCache
import com.amresalehin.emre.core.catalog.MediaItem
import com.amresalehin.emre.files.explorer.CenteredScrollablePillRow
import com.amresalehin.emre.people.ui.IndexingCardAction
import com.amresalehin.emre.people.ui.IndexingCardActionButtonGrid
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.NumberFormat
import kotlin.math.roundToInt

@Composable
private fun LocationScannerIcon(tint: Color, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.size(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val strokeWidth = 1.6.dp.toPx()
            val cornerLength = 4.5.dp.toPx()
            val w = size.width
            val h = size.height

            // Match the scanner-frame geometry used by sibling indexing cards
            drawLine(tint, Offset(0f, 0f), Offset(cornerLength, 0f), strokeWidth)
            drawLine(tint, Offset(0f, 0f), Offset(0f, cornerLength), strokeWidth)

            drawLine(tint, Offset(w, 0f), Offset(w - cornerLength, 0f), strokeWidth)
            drawLine(tint, Offset(w, 0f), Offset(w, cornerLength), strokeWidth)

            drawLine(tint, Offset(0f, h), Offset(cornerLength, h), strokeWidth)
            drawLine(tint, Offset(0f, h), Offset(0f, h - cornerLength), strokeWidth)

            drawLine(tint, Offset(w, h), Offset(w - cornerLength, h), strokeWidth)
            drawLine(tint, Offset(w, h), Offset(w, h - cornerLength), strokeWidth)

            // Centered 14dp map pin glyph matching sibling icon scale
            val cx = w / 2f
            val pinTop = 5.4.dp.toPx()
            val pinRadius = 4.0.dp.toPx()
            val pinCenterY = pinTop + pinRadius
            val pinBottom = 18.6.dp.toPx()

            val pinPath = Path().apply {
                moveTo(cx, pinBottom)
                cubicTo(
                    cx - pinRadius * 1.15f, pinCenterY + pinRadius * 0.7f,
                    cx - pinRadius, pinCenterY - pinRadius * 0.2f,
                    cx - pinRadius, pinCenterY
                )
                cubicTo(
                    cx - pinRadius, pinCenterY - pinRadius * 0.95f,
                    cx + pinRadius, pinCenterY - pinRadius * 0.95f,
                    cx + pinRadius, pinCenterY
                )
                cubicTo(
                    cx + pinRadius, pinCenterY - pinRadius * 0.2f,
                    cx + pinRadius * 1.15f, pinCenterY + pinRadius * 0.7f,
                    cx, pinBottom
                )
                close()
            }
            drawPath(
                path = pinPath,
                color = tint,
                style = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
            drawCircle(
                color = tint,
                radius = 1.35.dp.toPx(),
                center = Offset(cx, pinCenterY)
            )
        }
    }
}

private data class LocationIndexStats(
    val totalPhotos: Int = 0,
    val verifiedGpsCount: Int = 0,
    val userConfirmedCount: Int = 0,
    val aiEstimatedCount: Int = 0,
    val unlocatedCount: Int = 0
) {
    val totalLocated: Int
        get() = verifiedGpsCount + userConfirmedCount + aiEstimatedCount
}

/**
 * Pixel-aligned with `OcrIndexingCard`, `AiIndexingCard`, `SemanticIndexingCard`,
 * `FaceRecognitionCard`, `KnowledgeVaultIndexingCard`, `KnowledgeGraphIndexingCard`,
 * `SpeechIndexingCard`, and `BookmarkIndexingCard`.
 */
@Composable
fun LocationEstimationIndexingCard(
    media: List<MediaItem>,
    cardBackground: Color,
    cardBorder: BorderStroke,
    numberFormat: NumberFormat,
    onOpenMap: (() -> Unit)? = null,
    onOpenAiSettings: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    refreshTrigger: Int = 0
) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val batchState by AiLocationEstimationManager.batchState.collectAsState()
    val mapBgSnapshot by PhotoMapBackgroundIndexer.snapshot.collectAsState()

    var expanded by rememberSaveable { mutableStateOf(false) }
    var localRefreshNonce by remember { mutableIntStateOf(0) }
    var stats by remember { mutableStateOf(LocationIndexStats()) }
    var statusNotice by remember { mutableStateOf<String?>(null) }
    var dismissedError by remember { mutableStateOf<String?>(null) }
    var isClearing by remember { mutableStateOf(false) }
    var showResetDialog by remember { mutableStateOf(false) }

    val isBatchRunning = batchState.isRunning || batchState.isApplying
    val isBgIndexing = mapBgSnapshot.isIndexing
    val isTaskActive = isBatchRunning || isBgIndexing
    val isActivelyRunning = isTaskActive || isClearing
    val visibleError = batchState.error?.takeIf { it.isNotBlank() && it != dismissedError }

    LaunchedEffect(context) {
        withContext(Dispatchers.IO) {
            AiLocationEstimationManager.ensureOptionsLoaded(context)
        }
    }

    LaunchedEffect(
        media.size,
        refreshTrigger,
        localRefreshNonce,
        mapBgSnapshot.version,
        batchState.isRunning,
        batchState.isApplying
    ) {
        stats = withContext(Dispatchers.IO) {
            val items = media.ifEmpty {
                runCatching { MediaCatalogCache.read(context).orEmpty() }.getOrDefault(emptyList())
            }
            val cache = PhotoMapLocationCache.getInstance(context).loadAll()
            val confirmedUris = UserConfirmedAnchorStore.getInstance(context)
                .loadAllConfirmed()
                .mapTo(HashSet()) { it.mediaUri }

            var gps = 0
            var confirmed = 0
            var estimated = 0
            var unlocated = 0
            for (item in items) {
                val loc = cache[item.uri]
                val pt = loc?.point
                if (pt == null || (pt.latitude == 0.0 && pt.longitude == 0.0)) {
                    unlocated++
                } else if (loc.isUnconfirmedAiEstimated) {
                    estimated++
                } else if (loc.source.startsWith("user_confirmed_ai") || item.uri in confirmedUris) {
                    confirmed++
                } else {
                    gps++
                }
            }
            LocationIndexStats(
                totalPhotos = items.size,
                verifiedGpsCount = gps,
                userConfirmedCount = confirmed,
                aiEstimatedCount = estimated,
                unlocatedCount = unlocated
            )
        }
    }

    val rawProgress = when {
        batchState.isRunning && batchState.totalCandidates > 0 ->
            (batchState.processedCount.toFloat() / batchState.totalCandidates.toFloat()).coerceIn(0f, 1f)
        isBgIndexing && mapBgSnapshot.scanTotal > 0 ->
            (mapBgSnapshot.scanProgress.toFloat() / mapBgSnapshot.scanTotal.toFloat()).coerceIn(0f, 1f)
        stats.totalPhotos > 0 ->
            (stats.totalLocated.toFloat() / stats.totalPhotos.toFloat()).coerceIn(0f, 1f)
        else -> 0f
    }
    val animatedProgress by animateFloatAsState(targetValue = rawProgress, label = "location_idx_progress")
    val progressPercent = (rawProgress * 100f).roundToInt().coerceIn(0, 100)
    val isCompleted = !isActivelyRunning && stats.totalPhotos > 0 && stats.unlocatedCount == 0

    val subtitleText = when {
        isClearing -> "Clearing unconfirmed estimates…"
        batchState.isApplying -> "Saving confirmed locations…"
        batchState.isRunning -> buildString {
            append("Estimating · ")
            append(numberFormat.format(batchState.processedCount))
            if (batchState.totalCandidates > 0) {
                append(" / ")
                append(numberFormat.format(batchState.totalCandidates))
            }
            if (batchState.estimates.isNotEmpty()) {
                append(" · ")
                append(numberFormat.format(batchState.estimates.size))
                append(" found")
            }
        }
        isBgIndexing -> buildString {
            append("Scanning GPS · ")
            append(numberFormat.format(mapBgSnapshot.scanProgress))
            if (mapBgSnapshot.scanTotal > 0) {
                append(" / ")
                append(numberFormat.format(mapBgSnapshot.scanTotal))
            }
        }
        stats.totalPhotos > 0 -> buildString {
            append(numberFormat.format(stats.totalLocated))
            append(" / ")
            append(numberFormat.format(stats.totalPhotos))
            append(" photos")
            if (stats.aiEstimatedCount > 0) {
                append(" · ")
                append(numberFormat.format(stats.aiEstimatedCount))
                append(" AI")
            }
            if (stats.userConfirmedCount > 0) {
                append(" · ")
                append(numberFormat.format(stats.userConfirmedCount))
                append(" verified")
            }
        }
        else -> "No photos found"
    }

    fun startEstimation() {
        statusNotice = null
        dismissedError = null
        scope.launch {
            val items = withContext(Dispatchers.IO) {
                media.ifEmpty {
                    runCatching { MediaCatalogCache.read(context).orEmpty() }.getOrDefault(emptyList())
                }
            }
            if (items.isNotEmpty()) {
                AiLocationEstimationManager.startBatchEstimation(context, items)
            }
        }
    }

    fun applyPendingEstimates() {
        val pending = batchState.estimates
        if (pending.isEmpty()) return
        scope.launch {
            val mediaByUri = withContext(Dispatchers.IO) {
                val items = media.ifEmpty {
                    runCatching { MediaCatalogCache.read(context).orEmpty() }.getOrDefault(emptyList())
                }
                items.associateBy { it.uri }
            }
            AiLocationEstimationManager.applyEstimates(
                context = context,
                mediaByUri = mediaByUri,
                estimates = pending,
                onCompleted = { msg ->
                    statusNotice = msg
                    localRefreshNonce++
                }
            )
        }
    }

    Card(
        shape = RoundedCornerShape(26.dp),
        colors = CardDefaults.cardColors(containerColor = cardBackground),
        border = cardBorder,
        modifier = modifier
            .fillMaxWidth()
            .testTag("location_estimation_indexing_card")
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Header Row: Icon, Title + Marquee Subtitle, Dynamic Corner Box, Expand Chevron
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
                        LocationScannerIcon(MaterialTheme.colorScheme.onSurface)
                    }
                }

                Spacer(Modifier.width(16.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Location",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = subtitleText,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        ),
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .fillMaxWidth()
                            .basicMarquee(iterations = Int.MAX_VALUE)
                            .testTag("location_status_subtitle")
                    )
                }

                if (batchState.isRunning) {
                    IconButton(
                        onClick = { AiLocationEstimationManager.cancelBatch(context) },
                        modifier = Modifier
                            .size(34.dp)
                            .testTag("location_stop_button")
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
                        when {
                            batchState.isRunning -> AiLocationEstimationManager.cancelBatch(context)
                            else -> startEstimation()
                        }
                    },
                    enabled = !batchState.isApplying && !isClearing && !isBgIndexing && stats.totalPhotos > 0,
                    shape = RoundedCornerShape(14.dp),
                    color = if (isActivelyRunning) {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    border = BorderStroke(
                        1.dp,
                        if (isActivelyRunning) {
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
                        } else {
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                        }
                    ),
                    modifier = Modifier
                        .height(40.dp)
                        .defaultMinSize(minWidth = 92.dp)
                        .testTag("location_engine_status_action")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        when {
                            isClearing -> {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(13.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = "Clearing",
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.primary
                                    ),
                                    maxLines = 1
                                )
                            }
                            isTaskActive -> {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(13.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    text = "$progressPercent%",
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.primary
                                    ),
                                    maxLines = 1
                                )
                            }
                            isCompleted -> {
                                Icon(
                                    imageVector = Icons.Outlined.Refresh,
                                    contentDescription = "Rerun",
                                    tint = MaterialTheme.colorScheme.onSurface,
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
                                    text = if (stats.totalLocated > 0 && stats.totalPhotos > 0) {
                                        "Start ($progressPercent%)"
                                    } else {
                                        "Start"
                                    },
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

            // Minimalist Divider with integrated 2dp Progress Indicator matching sibling cards
            if (expanded || rawProgress > 0f || isActivelyRunning) {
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
                    if (isActivelyRunning && rawProgress <= 0f) {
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

            // Unified Minimal Body matching sibling cards (ConnectionsCard / BookmarkIndexingCard)
            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    IndexingCardIssuesSection(
                        failedCount = 0,
                        errorMessage = visibleError,
                        isRunning = isTaskActive,
                        numberFormat = numberFormat,
                        itemWordSingular = "photo",
                        itemWordPlural = "photos",
                        failedVerb = "failed",
                        onDismiss = if (visibleError != null) {
                            { dismissedError = batchState.error }
                        } else null,
                        sectionTestTag = "location_error_section",
                        countTestTag = "location_error_count_text",
                        messageTestTag = "location_error_message",
                        dismissActionTestTag = "location_error_dismiss_button",
                        dismissIconTestTag = "location_error_dismiss_icon"
                    )

                    // Engine Mode segmented pill capsule matching sibling cards
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Engine",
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
                                val switchEnabled = !isActivelyRunning
                                val contentAlpha = if (switchEnabled) 1f else 0.45f
                                val modes = listOf(
                                    false to "Offline",
                                    true to "Offline + VLM"
                                )
                                modes.forEach { (useVlm, label) ->
                                    val selected = batchState.options.enableVlmReasoning == useVlm
                                    Surface(
                                        onClick = {
                                            AiLocationEstimationManager.updateOptions {
                                                it.copy(enableVlmReasoning = useVlm)
                                            }
                                        },
                                        enabled = switchEnabled,
                                        shape = CircleShape,
                                        color = if (selected) {
                                            MaterialTheme.colorScheme.inverseSurface.copy(alpha = if (switchEnabled) 1f else 0.6f)
                                        } else {
                                            Color.Transparent
                                        },
                                        modifier = Modifier
                                            .height(38.dp)
                                            .widthIn(min = 72.dp, max = 160.dp)
                                    ) {
                                        Box(
                                            contentAlignment = Alignment.Center,
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .padding(horizontal = 14.dp)
                                        ) {
                                            Text(
                                                text = label,
                                                style = MaterialTheme.typography.bodySmall.copy(
                                                    fontSize = 13.sp,
                                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                                    color = (if (selected) {
                                                        MaterialTheme.colorScheme.inverseOnSurface
                                                    } else {
                                                        MaterialTheme.colorScheme.onSurface
                                                    }).copy(alpha = contentAlpha)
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

                    // Strict Precision Switch row matching KnowledgeGraphIndexingCard's Auto-Index row
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(enabled = !isActivelyRunning) {
                                AiLocationEstimationManager.updateOptions {
                                    it.copy(strictPrecisionMode = !it.strictPrecisionMode)
                                }
                            }
                            .padding(vertical = 2.dp)
                            .testTag("location_strict_mode_row"),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Strict Precision (A/A+)",
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        )
                        Switch(
                            checked = batchState.options.strictPrecisionMode,
                            enabled = !isActivelyRunning,
                            onCheckedChange = { enabled ->
                                AiLocationEstimationManager.updateOptions {
                                    it.copy(strictPrecisionMode = enabled)
                                }
                            }
                        )
                    }

                    val activeMessage = statusNotice ?: batchState.statusMessage?.takeIf { it.isNotBlank() }
                    if (activeMessage != null) {
                        Text(
                            text = activeMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Spacer(Modifier.height(2.dp))

                    IndexingCardActionButtonGrid(
                        modifier = Modifier.testTag("location_actions_grid"),
                        actions = buildList {
                            if (batchState.isRunning) {
                                add(
                                    IndexingCardAction(
                                        label = "Stop",
                                        leadingIcon = Icons.Default.Stop,
                                        isDestructive = true,
                                        onClick = { AiLocationEstimationManager.cancelBatch(context) },
                                        testTag = "location_action_stop"
                                    )
                                )
                            }
                            add(
                                IndexingCardAction(
                                    label = if (isCompleted) "Re-scan" else "Estimate",
                                    leadingIcon = Icons.Outlined.Refresh,
                                    enabled = !isActivelyRunning && stats.totalPhotos > 0,
                                    onClick = { startEstimation() },
                                    testTag = "location_action_estimate"
                                )
                            )
                            if (batchState.estimates.isNotEmpty()) {
                                add(
                                    IndexingCardAction(
                                        label = "Apply (${batchState.estimates.size})",
                                        leadingIcon = Icons.Outlined.Check,
                                        enabled = !isActivelyRunning,
                                        onClick = { applyPendingEstimates() },
                                        testTag = "location_action_apply"
                                    )
                                )
                            }
                            if (onOpenMap != null) {
                                add(
                                    IndexingCardAction(
                                        label = "Map",
                                        leadingIcon = Icons.Outlined.LocationOn,
                                        onClick = onOpenMap,
                                        testTag = "location_action_map"
                                    )
                                )
                            }
                            if (stats.aiEstimatedCount > 0 || batchState.estimates.isNotEmpty()) {
                                add(
                                    IndexingCardAction(
                                        label = "Reset",
                                        leadingIcon = Icons.Outlined.DeleteOutline,
                                        isDestructive = true,
                                        enabled = !isActivelyRunning,
                                        onClick = { showResetDialog = true },
                                        testTag = "location_action_reset"
                                    )
                                )
                            }
                            if (onOpenAiSettings != null) {
                                add(
                                    IndexingCardAction(
                                        label = "Settings",
                                        leadingIcon = Icons.Outlined.Settings,
                                        onClick = onOpenAiSettings,
                                        testTag = "location_action_settings"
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
            title = { Text("Reset AI Locations") },
            text = {
                Text("Clear unconfirmed AI-estimated coordinates? Your original EXIF GPS tags and user-confirmed anchors will be preserved.")
            },
            confirmButton = {
                TextButton(
                    enabled = !isClearing,
                    onClick = {
                        showResetDialog = false
                        if (isClearing) return@TextButton
                        scope.launch {
                            isClearing = true
                            try {
                                val removed = AiLocationEstimationManager.clearUnconfirmedEstimates(context)
                                statusNotice = if (removed > 0) {
                                    "Cleared $removed unconfirmed AI estimate${if (removed == 1) "" else "s"}"
                                } else {
                                    "No unconfirmed AI estimates to clear"
                                }
                            } finally {
                                isClearing = false
                                localRefreshNonce++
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
