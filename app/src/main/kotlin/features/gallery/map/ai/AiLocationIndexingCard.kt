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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.LocationOn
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
import com.amresalehin.emre.core.catalog.MediaCatalogCache
import com.amresalehin.emre.core.catalog.MediaItem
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

            // Scanner-frame corners matching sibling indexing cards
            drawLine(tint, Offset(0f, 0f), Offset(cornerLength, 0f), strokeWidth)
            drawLine(tint, Offset(0f, 0f), Offset(0f, cornerLength), strokeWidth)

            drawLine(tint, Offset(w, 0f), Offset(w - cornerLength, 0f), strokeWidth)
            drawLine(tint, Offset(w, 0f), Offset(w, cornerLength), strokeWidth)

            drawLine(tint, Offset(0f, h), Offset(cornerLength, h), strokeWidth)
            drawLine(tint, Offset(0f, h), Offset(0f, h - cornerLength), strokeWidth)

            drawLine(tint, Offset(w, h), Offset(w - cornerLength, h), strokeWidth)
            drawLine(tint, Offset(w, h), Offset(w, h - cornerLength), strokeWidth)

            // Centered 13dp map pin glyph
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
    val unlocatedCount: Int = 0,
    val rejectedGuardsCount: Int = 0
) {
    val totalLocated: Int
        get() = verifiedGpsCount + userConfirmedCount + aiEstimatedCount
}

/**
 * AI Location Estimation & GPS Indexing status card for `IndexingStatusScreen`.
 * Pixel-aligned with `OcrIndexingCard`, `AiIndexingCard`, `SemanticIndexingCard`,
 * `FaceRecognitionCard`, `KnowledgeVaultIndexingCard`, `SpeechIndexingCard`, and `BookmarkIndexingCard`.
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
    var isClearing by remember { mutableStateOf(false) }

    val isBatchRunning = batchState.isRunning || batchState.isApplying
    val isBgIndexing = mapBgSnapshot.isIndexing
    val isActive = isBatchRunning || isBgIndexing || isClearing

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
            val rejectedCount = UserConfirmedAnchorStore.getInstance(context)
                .loadAllRejectionsByUri()
                .values
                .sumOf { it.size }

            var gps = 0
            var confirmed = 0
            var estimated = 0
            var unlocated = 0
            for (item in items) {
                val loc = cache[item.uri]
                val pt = loc?.point
                if (pt == null || (pt.latitude == 0.0 && pt.longitude == 0.0)) {
                    unlocated++
                } else if (loc.isEstimated) {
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
                unlocatedCount = unlocated,
                rejectedGuardsCount = rejectedCount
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
    val animatedProgress by animateFloatAsState(targetValue = rawProgress, label = "loc_idx_progress")
    val progressPercent = (rawProgress * 100f).roundToInt().coerceIn(0, 100)
    val isCompleted = !isActive && stats.totalPhotos > 0 && stats.unlocatedCount == 0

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
            append("Scanning map GPS · ")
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
            append(" located")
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
            // Header Row: Scanner Pin Icon, Title + Marquee Subtitle, Dynamic Corner Box, Expand Chevron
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
                        text = "Location AI",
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
                        onClick = { AiLocationEstimationManager.cancelBatch() },
                        modifier = Modifier
                            .size(34.dp)
                            .testTag("location_stop_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = "Stop",
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                }

                Surface(
                    onClick = {
                        when {
                            batchState.isRunning -> AiLocationEstimationManager.cancelBatch()
                            else -> startEstimation()
                        }
                    },
                    enabled = !batchState.isApplying && !isClearing && stats.totalPhotos > 0,
                    shape = RoundedCornerShape(14.dp),
                    color = if (isActive) {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    border = BorderStroke(
                        1.dp,
                        if (isActive) {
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
                            isActive -> {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(13.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Spacer(Modifier.width(6.dp))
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

            // Inset 2dp progress divider matching sibling cards
            if (expanded || rawProgress > 0f || isActive) {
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
                    if (isActive && rawProgress <= 0f) {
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

            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Compact breakdown row
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        LocationStatPill(
                            label = "GPS",
                            value = numberFormat.format(stats.verifiedGpsCount),
                            modifier = Modifier.weight(1f)
                        )
                        LocationStatPill(
                            label = "Verified",
                            value = numberFormat.format(stats.userConfirmedCount),
                            modifier = Modifier.weight(1f)
                        )
                        LocationStatPill(
                            label = "AI Est.",
                            value = numberFormat.format(stats.aiEstimatedCount),
                            modifier = Modifier.weight(1f)
                        )
                        LocationStatPill(
                            label = "Missing",
                            value = numberFormat.format(stats.unlocatedCount),
                            modifier = Modifier.weight(1f)
                        )
                    }

                    // Mode toggle pills: Strict Precision & VLM Assist
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        LocationTogglePill(
                            label = if (batchState.options.strictPrecisionMode) "Strict A/A+" else "Standard",
                            selected = batchState.options.strictPrecisionMode,
                            onClick = {
                                AiLocationEstimationManager.updateOptions {
                                    it.copy(strictPrecisionMode = !it.strictPrecisionMode)
                                }
                            },
                            modifier = Modifier.weight(1f)
                        )
                        LocationTogglePill(
                            label = if (batchState.options.enableVlmReasoning) "Offline + VLM" else "Offline Only",
                            selected = batchState.options.enableVlmReasoning,
                            onClick = {
                                AiLocationEstimationManager.updateOptions {
                                    it.copy(enableVlmReasoning = !it.enableVlmReasoning)
                                }
                            },
                            modifier = Modifier.weight(1f)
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

                    val actions = buildList {
                        if (batchState.isRunning) {
                            add(
                                IndexingCardAction(
                                    label = "Stop",
                                    onClick = { AiLocationEstimationManager.cancelBatch() },
                                    isDestructive = true,
                                    leadingIcon = Icons.Outlined.Close
                                )
                            )
                        } else {
                            add(
                                IndexingCardAction(
                                    label = "Estimate",
                                    onClick = { startEstimation() },
                                    enabled = !batchState.isApplying && !isClearing && stats.totalPhotos > 0,
                                    leadingIcon = Icons.Outlined.AutoAwesome
                                )
                            )
                        }

                        if (batchState.estimates.isNotEmpty()) {
                            add(
                                IndexingCardAction(
                                    label = "Apply (${batchState.estimates.size})",
                                    onClick = { applyPendingEstimates() },
                                    enabled = !batchState.isRunning && !batchState.isApplying,
                                    leadingIcon = Icons.Outlined.Check
                                )
                            )
                        }

                        if (onOpenMap != null) {
                            add(
                                IndexingCardAction(
                                    label = "Open Map",
                                    onClick = onOpenMap,
                                    leadingIcon = Icons.Outlined.LocationOn
                                )
                            )
                        }

                        if (onOpenAiSettings != null) {
                            add(
                                IndexingCardAction(
                                    label = "AI Settings",
                                    onClick = onOpenAiSettings,
                                    leadingIcon = Icons.Outlined.Settings
                                )
                            )
                        }

                        add(
                            IndexingCardAction(
                                label = "Clear AI",
                                onClick = {
                                    scope.launch {
                                        isClearing = true
                                        val removed = AiLocationEstimationManager.clearUnconfirmedEstimates(context)
                                        statusNotice = if (removed > 0) {
                                            "Cleared $removed unconfirmed AI estimates (verified anchors kept)"
                                        } else {
                                            "No unconfirmed AI estimates to clear"
                                        }
                                        isClearing = false
                                        localRefreshNonce++
                                    }
                                },
                                enabled = !isActive && (stats.aiEstimatedCount > 0 || batchState.estimates.isNotEmpty()),
                                isDestructive = true,
                                leadingIcon = Icons.Outlined.DeleteSweep
                            )
                        )
                    }

                    IndexingCardActionButtonGrid(actions = actions)
                }
            }
        }
    }
}

@Composable
private fun LocationStatPill(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.7f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.labelLarge.copy(
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                ),
                maxLines = 1
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                ),
                maxLines = 1
            )
        }
    }
}

@Composable
private fun LocationTogglePill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (selected) {
            MaterialTheme.colorScheme.inverseSurface
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        border = BorderStroke(
            1.dp,
            if (selected) Color.Transparent else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
        ),
        modifier = modifier.height(34.dp)
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 10.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = FontWeight.Medium,
                    color = if (selected) {
                        MaterialTheme.colorScheme.inverseOnSurface
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    }
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
