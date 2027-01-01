package com.amresalehin.emre.gallery.map

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.amresalehin.emre.core.catalog.MediaItem
import com.amresalehin.emre.metadata.MetadataWriteMode
import kotlinx.coroutines.launch
import java.util.Locale

@Composable
private fun AiLocationChoicePill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (selected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier
                .padding(horizontal = 14.dp, vertical = 8.dp)
                .basicMarquee(iterations = Int.MAX_VALUE)
        )
    }
}

@Composable
private fun VerificationGradeBadge(
    grade: VerificationGrade,
    modifier: Modifier = Modifier
) {
    val isTopTier = grade == VerificationGrade.A_PLUS || grade == VerificationGrade.A
    Surface(
        shape = CircleShape,
        color = if (isTopTier) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier
    ) {
        Text(
            text = grade.badge,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = if (isTopTier) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}

/**
 * Single-photo AI Location Estimation dialog invoked from the Photo Viewer details drawer.
 * Displays a live OSMDroid mini-map preview with CEP50 & CEP95 confidence rings.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ViewerAiLocationEstimateDialog(
    item: MediaItem,
    onDismiss: () -> Unit,
    onApplyToMap: (AiLocationEstimate) -> Unit,
    onApplyToExif: (AiLocationEstimate) -> Unit
) {
    val context = LocalContext.current
    val uiScope = rememberCoroutineScope()
    var isLoading by remember(item.uri) { mutableStateOf(true) }
    var estimate by remember(item.uri) { mutableStateOf<AiLocationEstimate?>(null) }
    var errorMessage by remember(item.uri) { mutableStateOf<String?>(null) }
    var similarMatches by remember(item.uri) { mutableStateOf<List<Pair<MediaItem, Float>>>(emptyList()) }
    var isSavedConfirmed by remember(item.uri) { mutableStateOf(false) }
    var isPropagating by remember(item.uri) { mutableStateOf(false) }

    LaunchedEffect(item.uri) {
        isLoading = true
        errorMessage = null
        estimate = null
        runCatching {
            AiLocationEstimationManager.estimateSinglePhoto(context = context, item = item)
        }.onSuccess { result ->
            estimate = result
            if (result == null) {
                errorMessage = "No reliable geographic clues found."
            }
        }.onFailure { err ->
            errorMessage = err.message ?: "Location estimation failed."
        }
        isLoading = false
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(22.dp),
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.AutoAwesome,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = "AI Location",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                )
            }
        },
        text = {
            when {
                isLoading -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(28.dp),
                            strokeWidth = 2.5.dp,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Verifying signals & physics…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                }
                estimate != null -> {
                    val est = estimate!!
                    val coordText = String.format(Locale.US, "%.5f, %.5f", est.latitude, est.longitude)
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        // Live map preview with CEP50 & CEP95 confidence rings
                        AiLocationMiniMapPreview(
                            estimate = est,
                            height = 148.dp
                        )

                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = est.placeName ?: coordText,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier
                                            .weight(1f)
                                            .basicMarquee(iterations = Int.MAX_VALUE)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    VerificationGradeBadge(grade = est.verificationGrade)
                                }
                                Text(
                                    text = buildString {
                                        if (est.placeName != null) {
                                            append(coordText)
                                            append(" · ")
                                        }
                                        append(est.formatCep95())
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                )
                                if (est.reasoningSummary.isNotBlank()) {
                                    Text(
                                        text = est.reasoningSummary,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }

                        if (isSavedConfirmed && similarMatches.isNotEmpty()) {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.25f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = "Saved as verified anchor · ${similarMatches.size} other unlocated photo${if (similarMatches.size == 1) "" else "s"} visually match this spot.",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(12.dp)
                                )
                            }
                        }

                        if (est.distinctSources.isNotEmpty() || est.physicsAuditNotes.isNotEmpty() || est.clues.isNotEmpty()) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                est.distinctSources.forEach { src ->
                                    Surface(
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.inverseSurface
                                    ) {
                                        Text(
                                            text = src.shortLabel,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.inverseOnSurface,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                        )
                                    }
                                }
                                est.physicsAuditNotes.take(2).forEach { note ->
                                    Surface(
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                                    ) {
                                        Text(
                                            text = note,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            softWrap = false,
                                            modifier = Modifier
                                                .padding(horizontal = 10.dp, vertical = 4.dp)
                                                .basicMarquee(iterations = Int.MAX_VALUE)
                                        )
                                    }
                                }
                                est.clues.take(2).forEach { clue ->
                                    Surface(
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.surfaceContainerHigh
                                    ) {
                                        Text(
                                            text = clue,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            softWrap = false,
                                            modifier = Modifier
                                                .padding(horizontal = 10.dp, vertical = 4.dp)
                                                .basicMarquee(iterations = Int.MAX_VALUE)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                else -> {
                    Text(
                        text = errorMessage ?: "No location estimate available.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp)
                    )
                }
            }
        },
        confirmButton = {
            val est = estimate
            if (est != null) {
                if (isSavedConfirmed && similarMatches.isNotEmpty()) {
                    Surface(
                        onClick = {
                            if (!isPropagating) {
                                isPropagating = true
                                uiScope.launch {
                                    AiLocationEstimationManager.propagateConfirmedLocationToMatches(
                                        context = context,
                                        seedEstimate = est,
                                        matchedItems = similarMatches.map { it.first }
                                    )
                                    isPropagating = false
                                    onDismiss()
                                }
                            }
                        },
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.inverseSurface
                    ) {
                        Text(
                            text = if (isPropagating) "Applying…" else "Apply to ${similarMatches.size} similar",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.inverseOnSurface,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                        )
                    }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TextButton(onClick = { onApplyToExif(est) }) {
                            Text("EXIF")
                        }
                        Surface(
                            onClick = {
                                uiScope.launch {
                                    val matches = AiLocationEstimationManager.confirmEstimateAndFindSimilarMatches(
                                        context = context,
                                        estimate = est
                                    )
                                    onApplyToMap(est)
                                    if (matches.isNotEmpty()) {
                                        similarMatches = matches
                                        isSavedConfirmed = true
                                    } else {
                                        onDismiss()
                                    }
                                }
                            },
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.inverseSurface
                        ) {
                            Text(
                                text = "Confirm",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.inverseOnSurface,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                            )
                        }
                    }
                }
            }
        },
        dismissButton = {
            val est = estimate
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (est != null && !isSavedConfirmed) {
                    TextButton(
                        onClick = {
                            AiLocationEstimationManager.rejectEstimate(context, est)
                            onDismiss()
                        }
                    ) {
                        Text("Wrong")
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text(if (isSavedConfirmed) "Done" else "Close")
                }
            }
        }
    )
}

/**
 * Full batch AI Location Estimation modal sheet launched from the Photo Map screen.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AiLocationEstimationSheet(
    mediaItems: List<MediaItem>,
    onDismiss: () -> Unit,
    onEstimatesApplied: (String) -> Unit
) {
    val context = LocalContext.current
    val batchState by AiLocationEstimationManager.batchState.collectAsStateWithLifecycle()
    val mediaByUri = remember(mediaItems) { mediaItems.associateBy { it.uri } }
    var excludedUris by remember { mutableStateOf<Set<String>>(emptySet()) }
    var previewedUri by remember { mutableStateOf<String?>(null) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val selectedEstimates = remember(batchState.estimates, excludedUris) {
        batchState.estimates.filterNot { it.mediaUri in excludedUris }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(vertical = 12.dp)
                    .size(width = 36.dp, height = 4.dp)
                    .clip(CircleShape)
            )
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.88f)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.AutoAwesome,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = "AI Location",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "Close"
                    )
                }
            }

            // Signal & Precision toggles card (Emre Style monochrome pills)
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    val opts = batchState.options
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AiLocationChoicePill(
                            label = "Nearby photos",
                            selected = opts.enableTemporalAnchors,
                            onClick = {
                                AiLocationEstimationManager.updateOptions {
                                    it.copy(enableTemporalAnchors = !it.enableTemporalAnchors)
                                }
                            }
                        )
                        AiLocationChoicePill(
                            label = "Visual AI",
                            selected = opts.enableVisualVpr,
                            onClick = {
                                AiLocationEstimationManager.updateOptions {
                                    it.copy(enableVisualVpr = !it.enableVisualVpr)
                                }
                            }
                        )
                        AiLocationChoicePill(
                            label = "Offline CLIP",
                            selected = opts.enableOfflineZeroShot,
                            onClick = {
                                AiLocationEstimationManager.updateOptions {
                                    it.copy(enableOfflineZeroShot = !it.enableOfflineZeroShot)
                                }
                            }
                        )
                        AiLocationChoicePill(
                            label = "Text clues",
                            selected = opts.enableOcrClues,
                            onClick = {
                                AiLocationEstimationManager.updateOptions {
                                    it.copy(enableOcrClues = !it.enableOcrClues)
                                }
                            }
                        )
                        AiLocationChoicePill(
                            label = "People",
                            selected = opts.enableSocialCooccurrence,
                            onClick = {
                                AiLocationEstimationManager.updateOptions {
                                    it.copy(enableSocialCooccurrence = !it.enableSocialCooccurrence)
                                }
                            }
                        )
                        AiLocationChoicePill(
                            label = "Vision VLM",
                            selected = opts.enableVlmReasoning,
                            onClick = {
                                AiLocationEstimationManager.updateOptions {
                                    it.copy(enableVlmReasoning = !it.enableVlmReasoning)
                                }
                            }
                        )
                        AiLocationChoicePill(
                            label = "Physics check",
                            selected = opts.enablePhysicsVerification,
                            onClick = {
                                AiLocationEstimationManager.updateOptions {
                                    it.copy(enablePhysicsVerification = !it.enablePhysicsVerification)
                                }
                            }
                        )
                        AiLocationChoicePill(
                            label = "Strict mode",
                            selected = opts.strictPrecisionMode,
                            onClick = {
                                AiLocationEstimationManager.updateOptions {
                                    it.copy(strictPrecisionMode = !it.strictPrecisionMode)
                                }
                            }
                        )
                        AiLocationChoicePill(
                            label = "Skip screenshots",
                            selected = opts.skipScreenshotsAndDownloads,
                            onClick = {
                                AiLocationEstimationManager.updateOptions {
                                    it.copy(skipScreenshotsAndDownloads = !it.skipScreenshotsAndDownloads)
                                }
                            }
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            onClick = {
                                if (batchState.isRunning) {
                                    AiLocationEstimationManager.cancelBatch()
                                } else {
                                    excludedUris = emptySet()
                                    previewedUri = null
                                    AiLocationEstimationManager.startBatchEstimation(context, mediaItems)
                                }
                            },
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.inverseSurface,
                            modifier = Modifier.weight(1f)
                        ) {
                            Box(
                                modifier = Modifier.padding(vertical = 10.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = if (batchState.isRunning) "Stop" else "Estimate Library",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.inverseOnSurface
                                )
                            }
                        }

                        if (batchState.hasResults && !batchState.isRunning) {
                            Surface(
                                onClick = {
                                    previewedUri = null
                                    AiLocationEstimationManager.clearResults()
                                },
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceContainerHigh
                            ) {
                                Text(
                                    text = "Clear",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                                )
                            }
                        }
                    }

                    if (batchState.isRunning) {
                        LinearProgressIndicator(
                            progress = { batchState.progressFraction },
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(CircleShape),
                            color = MaterialTheme.colorScheme.onSurface,
                            trackColor = MaterialTheme.colorScheme.surfaceContainerHigh
                        )
                    }

                    val statusLine = batchState.error ?: batchState.statusMessage
                    if (!statusLine.isNullOrBlank()) {
                        Text(
                            text = statusLine,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (batchState.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                        )
                    }
                }
            }

            // Results list with expandable live map preview & CEP50/CEP95 rings
            if (batchState.estimates.isEmpty() && !batchState.isRunning) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Tap Estimate Library to locate unlocated photos using multi-signal fusion, offline CLIP, solar/kinematic verification, and Vision AI.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 24.dp)
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(batchState.estimates, key = { it.mediaUri }) { est ->
                        val media = mediaByUri[est.mediaUri]
                        val isIncluded = est.mediaUri !in excludedUris
                        val isPreviewExpanded = previewedUri == est.mediaUri
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(
                                1.dp,
                                if (isIncluded) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.35f)
                                else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    excludedUris = if (isIncluded) {
                                        excludedUris + est.mediaUri
                                    } else {
                                        excludedUris - est.mediaUri
                                    }
                                }
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    AsyncImage(
                                        model = est.mediaUri,
                                        contentDescription = media?.name,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .size(52.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .clickable {
                                                previewedUri = if (isPreviewExpanded) null else est.mediaUri
                                            }
                                    )
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(3.dp)
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            VerificationGradeBadge(grade = est.verificationGrade)
                                            Text(
                                                text = est.placeName ?: String.format(
                                                    Locale.US, "%.4f, %.4f", est.latitude, est.longitude
                                                ),
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                softWrap = false,
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .basicMarquee(iterations = Int.MAX_VALUE)
                                            )
                                        }
                                        Text(
                                            text = "${est.formatCep95()} · ${est.primarySource.shortLabel}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            softWrap = false,
                                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                        )
                                        if (est.reasoningSummary.isNotBlank()) {
                                            Text(
                                                text = est.reasoningSummary,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 2
                                            )
                                        }
                                    }
                                    Surface(
                                        shape = CircleShape,
                                        color = if (isIncluded) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = if (isIncluded) Icons.Outlined.Check else Icons.Outlined.LocationOn,
                                                contentDescription = null,
                                                tint = if (isIncluded) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                }

                                if (isPreviewExpanded) {
                                    AiLocationMiniMapPreview(
                                        estimate = est,
                                        height = 140.dp
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Bottom apply bar
            if (selectedEstimates.isNotEmpty() && !batchState.isRunning) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        onClick = {
                            if (!batchState.isApplying) {
                                AiLocationEstimationManager.applyEstimates(
                                    context = context,
                                    mediaByUri = mediaByUri,
                                    estimates = selectedEstimates,
                                    writeToFileMode = MetadataWriteMode.AUTO,
                                    onCompleted = onEstimatesApplied
                                )
                            }
                        },
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            modifier = Modifier.padding(vertical = 12.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Write EXIF (${selectedEstimates.size})",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                            )
                        }
                    }

                    Surface(
                        onClick = {
                            if (!batchState.isApplying) {
                                AiLocationEstimationManager.applyEstimates(
                                    context = context,
                                    mediaByUri = mediaByUri,
                                    estimates = selectedEstimates,
                                    writeToFileMode = null,
                                    onCompleted = onEstimatesApplied
                                )
                            }
                        },
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.inverseSurface,
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            modifier = Modifier.padding(vertical = 12.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (batchState.isApplying) "Saving…" else "Save to Map (${selectedEstimates.size})",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.inverseOnSurface,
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
