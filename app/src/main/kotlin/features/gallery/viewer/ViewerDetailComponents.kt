package com.amresalehin.emre.gallery.viewer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.RectF
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.animation.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.draw.alpha
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.amresalehin.emre.ai.settings.AiMetadataStore
import com.amresalehin.emre.ai.settings.AiStoreEvents
import com.amresalehin.emre.core.catalog.CustomAlbum
import com.amresalehin.emre.core.catalog.MediaItem
import com.amresalehin.emre.metadata.MetadataActionsSection
import com.amresalehin.emre.metadata.ProvenanceActionsSection
import com.amresalehin.emre.metadata.hasProvenanceSignals
import com.amresalehin.emre.metadata.rememberUnifiedMediaMetadata
import com.amresalehin.emre.people.data.DetectedMediaFace
import com.amresalehin.emre.people.engine.BuffaloLFaceEngine
import com.amresalehin.emre.people.engine.YoloFaceConstants
import com.amresalehin.emre.people.data.FaceClusterStore
import com.amresalehin.emre.people.engine.FaceProcessingCoordinator
import coil.compose.AsyncImage
import com.amresalehin.emre.ai.ocr.OcrLanguageResult
import com.amresalehin.emre.ai.ocr.PpOcrV5Engine
import com.amresalehin.emre.ai.ocr.PpOcrV5ModelManager
import com.amresalehin.emre.ai.ocr.PpOcrV5ScriptPack
import com.amresalehin.emre.ai.ocr.aireader.AiOcrEnricher
import com.amresalehin.emre.ai.ocr.aireader.VlmOcrModel
import com.amresalehin.emre.ai.ocr.aireader.VlmModelManager
import com.amresalehin.emre.ai.ocr.aireader.VlmOcrEngine
import com.amresalehin.emre.ai.ocr.PpOcrV5ModelFamily
import com.amresalehin.emre.ai.ocr.TesseractOcr
import com.amresalehin.emre.ai.ocr.TesseractModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.platform.testTag
import kotlin.math.abs
import com.amresalehin.emre.core.media.ThumbnailUtils
import com.amresalehin.emre.core.media.formatDuration
import com.amresalehin.emre.core.media.formatMediaSubtitle
import com.amresalehin.emre.files.explorer.CenteredScrollablePillRow
import com.amresalehin.emre.gallery.home.rememberGalleryFlingBehavior
import com.amresalehin.emre.ai.ocr.LanguageChip
import com.amresalehin.emre.ai.ocr.LanguageChipAvailability
import com.amresalehin.emre.ai.ocr.SegmentOption
import com.amresalehin.emre.people.ui.PeopleMinimalPill

enum class DetailDrawerTab {
    OVERVIEW, ACTIONS
}

enum class ViewerFaceState {
    NOT_INDEXED,
    IN_PROGRESS,
    WAITING_FOR_GROUPING,
    GROUPING_INCOMPLETE,
    COMPLETED_FACES_FOUND,
    COMPLETED_NO_FACES,
    MODEL_MISSING,
    FAILED
}

data class ViewerFaceUiState(
    val state: ViewerFaceState = ViewerFaceState.NOT_INDEXED,
    val faces: List<DetectedMediaFace> = emptyList(),
    val progressPhase: String? = null,
    val errorMessage: String? = null,
    val engineName: String = "",
    val engineId: String = "",
    val groupingFailure: Boolean = false,
    val isModelInstalled: Boolean = true
)

internal fun viewerOverlayShadowColor(contentColor: Color, alpha: Float): Color =
    if (contentColor.luminance() > 0.5f) {
        Color.Black.copy(alpha = alpha)
    } else {
        Color.White.copy(alpha = (alpha * 1.45f).coerceAtMost(0.88f))
    }

internal fun viewerTextShadow(contentColor: Color): Shadow =
    Shadow(
        color = viewerOverlayShadowColor(contentColor, 0.72f),
        offset = Offset(0f, 1.5f),
        blurRadius = 5f
    )

@Composable
fun ShadowedViewerIcon(
    icon: ImageVector,
    contentDescription: String?,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    modifier: Modifier = Modifier
) {
    val shadowTint = viewerOverlayShadowColor(tint, 0.50f)
    Box(contentAlignment = Alignment.Center) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = shadowTint,
            modifier = modifier
                .offset(y = 1.5.dp)
                .blur(2.5.dp, edgeTreatment = BlurredEdgeTreatment.Unbounded)
        )
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = modifier
        )
    }
}

@Composable
fun ViewerButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    tint: Color? = null,
    modifier: Modifier = Modifier
) {
    val iconTint = tint ?: MaterialTheme.colorScheme.onSurface
    IconButton(
        onClick = onClick,
        modifier = modifier.padding(horizontal = 2.dp)
    ) {
        ShadowedViewerIcon(
            icon = icon,
            contentDescription = label,
            tint = iconTint
        )
    }
}

@Composable
fun ViewerAction(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    tint: Color? = null,
    modifier: Modifier = Modifier
) {
    val actionColor = tint ?: MaterialTheme.colorScheme.onSurface
    val labelShadow = viewerTextShadow(actionColor)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 4.dp)
            .defaultMinSize(minWidth = 54.dp, minHeight = 48.dp)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(36.dp)
        ) {
            ShadowedViewerIcon(
                icon = icon,
                contentDescription = label,
                tint = actionColor
            )
        }
        Spacer(Modifier.height(2.dp))
        Text(
            text = label,
            color = actionColor,
            style = MaterialTheme.typography.labelSmall.copy(shadow = labelShadow),
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
        )
    }
}

@Composable
fun DetailCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        shadowElevation = 0.dp,
        tonalElevation = 1.dp,
        modifier = modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier)
    ) {
        Box(modifier = Modifier.padding(14.dp)) {
            content()
        }
    }
}

/**
 * Top header displaying:
 * - Line 1: Filename
 * - Line 2: Capture date/time and file size (e.g., 25 Oct 2026 · 4:32 PM · 3.8 MB)
 * - Tabs: Overview and Actions in a subtle rounded pill container with underline on selected tab.
 * No Edit button in header.
 */
@Composable
fun DetailDrawerHeader(
    item: MediaItem,
    selectedTab: DetailDrawerTab,
    onSelectTab: (DetailDrawerTab) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
    ) {
        Text(
            text = item.name,
            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier
                .fillMaxWidth()
                .basicMarquee(iterations = Int.MAX_VALUE)
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = formatMediaSubtitle(item),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
        )
        Spacer(Modifier.height(14.dp))

        // Subtle rounded container for Overview & Actions tabs
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.7f),
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
        ) {
            Row(modifier = Modifier.fillMaxSize()) {
                val isOverview = selectedTab == DetailDrawerTab.OVERVIEW
                val isActions = selectedTab == DetailDrawerTab.ACTIONS

                // Overview Tab
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable { onSelectTab(DetailDrawerTab.OVERVIEW) },
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text(
                            text = "Overview",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = if (isOverview) FontWeight.Bold else FontWeight.Medium,
                            color = if (isOverview) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                            }
                        )
                        if (isOverview) {
                            Spacer(Modifier.height(4.dp))
                            Box(
                                modifier = Modifier
                                    .width(84.dp)
                                    .height(2.dp)
                                    .background(
                                        MaterialTheme.colorScheme.onSurface,
                                        RoundedCornerShape(1.dp)
                                    )
                            )
                        } else {
                            Spacer(Modifier.height(6.dp))
                        }
                    }
                }

                // Actions Tab
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable { onSelectTab(DetailDrawerTab.ACTIONS) },
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text(
                            text = "Actions",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = if (isActions) FontWeight.Bold else FontWeight.Medium,
                            color = if (isActions) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                            }
                        )
                        if (isActions) {
                            Spacer(Modifier.height(4.dp))
                            Box(
                                modifier = Modifier
                                    .width(84.dp)
                                    .height(2.dp)
                                    .background(
                                        MaterialTheme.colorScheme.onSurface,
                                        RoundedCornerShape(1.dp)
                                    )
                            )
                        } else {
                            Spacer(Modifier.height(6.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ViewerFaceContainer(
    faceUiState: ViewerFaceUiState,
    onScanThisPhoto: () -> Unit,
    onCancelScan: () -> Unit,
    onRescanPhoto: () -> Unit,
    onRescanLowThreshold: () -> Unit,
    onInstallModel: () -> Unit,
    onRetryScan: () -> Unit,
    onViewErrorDetails: () -> Unit,
    onEditTagOrPerson: () -> Unit,
    onFaceClick: ((DetectedMediaFace) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val isProcessingActive by FaceProcessingCoordinator.isProcessingActive.collectAsStateWithLifecycle()
    val isBusy = isProcessingActive || FaceProcessingCoordinator.isBusy(context)

    when (faceUiState.state) {
        ViewerFaceState.NOT_INDEXED -> {
            // Compact empty-state pill matching "Add to album" / "Add tag" / "Add location"
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.6f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)),
                modifier = modifier
                    .clickable(enabled = !isBusy, onClick = onScanThisPhoto)
                    .alpha(if (!isBusy) 1f else 0.5f)
                    .testTag("scan_this_photo_button")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Face,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Scan this photo",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
        ViewerFaceState.IN_PROGRESS -> {
            DetailCard(modifier = modifier) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = faceUiState.progressPhase ?: "Scanning photo...",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.weight(1f).basicMarquee(iterations = Int.MAX_VALUE)
                    )
                    TextButton(
                        onClick = onCancelScan,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier.testTag("cancel_scan_button")
                    ) {
                        Text("Cancel", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
        ViewerFaceState.WAITING_FOR_GROUPING -> {
            DetailCard(modifier = modifier) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = faceUiState.progressPhase ?: "Faces found · waiting to be grouped",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    if (!faceUiState.isModelInstalled) {
                        IconButton(
                            onClick = onInstallModel,
                            enabled = !isBusy,
                            modifier = Modifier.testTag("install_model_icon_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Download,
                                contentDescription = "Download face model",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }
        }
        ViewerFaceState.GROUPING_INCOMPLETE -> {
            DetailCard(modifier = modifier) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = faceUiState.progressPhase ?: "Faces found, waiting for a person group.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    if (!faceUiState.isModelInstalled) {
                        IconButton(
                            onClick = onInstallModel,
                            enabled = !isBusy,
                            modifier = Modifier.testTag("install_model_icon_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Download,
                                contentDescription = "Download face model",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }
        }
        ViewerFaceState.COMPLETED_FACES_FOUND -> {
            Column(
                modifier = modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    faceUiState.faces.forEach { face ->
                        OverviewFacePortrait(
                            face = face,
                            enabled = !isBusy,
                            onClick = if (!isBusy) { { onFaceClick?.invoke(face) } } else null
                        )
                    }
                }
                if (!faceUiState.progressPhase.isNullOrBlank()) {
                    Text(
                        text = faceUiState.progressPhase,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (!faceUiState.isModelInstalled) {
                    TextButton(
                        onClick = onInstallModel,
                        enabled = !isBusy,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        modifier = Modifier.testTag("install_model_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Download,
                            contentDescription = "Download face model",
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "Download ${faceUiState.engineName.ifBlank { "face" }} model",
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                }
            }
        }
        ViewerFaceState.COMPLETED_NO_FACES -> {
            DetailCard(modifier = modifier) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "No faces detected in this item.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!faceUiState.isModelInstalled) {
                            TextButton(
                                onClick = onInstallModel,
                                enabled = !isBusy,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                modifier = Modifier.testTag("install_model_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Download,
                                    contentDescription = "Download face model",
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text("Download model", style = MaterialTheme.typography.labelMedium)
                            }
                        } else {
                            TextButton(
                                onClick = onRescanLowThreshold,
                                enabled = !isBusy,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                modifier = Modifier.testTag("rescan_low_threshold_button")
                            ) {
                                Text("Low-threshold scan", style = MaterialTheme.typography.labelMedium)
                            }
                            TextButton(
                                onClick = onRescanPhoto,
                                enabled = !isBusy,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                modifier = Modifier.testTag("rescan_photo_button")
                            ) {
                                Text("Re-scan", style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
            }
        }
        ViewerFaceState.MODEL_MISSING -> {
            DetailCard(modifier = modifier) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Download,
                        contentDescription = "Download face model",
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "Model not installed for ${faceUiState.engineName.ifBlank { "active engine" }}.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = onInstallModel,
                        enabled = !isBusy,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier.testTag("install_model_button")
                    ) {
                        Text("Install", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
        ViewerFaceState.FAILED -> {
            DetailCard(modifier = modifier) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.ErrorOutline,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.error
                        )
                        Text(
                            text = faceUiState.errorMessage ?: "Face indexing failed for this photo.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(
                            onClick = onRetryScan,
                            enabled = !isBusy,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            modifier = Modifier.testTag("retry_scan_button")
                        ) {
                            Text(
                                text = if (faceUiState.groupingFailure) "Retry grouping" else "Retry",
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                        TextButton(
                            onClick = onViewErrorDetails,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            modifier = Modifier.testTag("view_error_details_button")
                        ) {
                            Text("Details", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun FaceErrorDetailsDialog(
    errorMessage: String,
    engineName: String,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Default.ErrorOutline,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error
                )
                Spacer(Modifier.width(8.dp))
                Text("Error Details")
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Engine: $engineName",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
            ) {
                Text("Dismiss")
            }
        }
    )
}

/**
 * Overview Tab content:
 * 1. Albums (membership chips + add control in header, minimal empty state if none)
 * 2. Tags (clean monochrome chips + add control in header, minimal empty state if none)
 * 3. People (individual large portraits, horizontal scroll, hidden if empty)
 * 4. Location (monochrome preview box + place name, preview opens map, edit control in header/card opens edit dialog, placeholder if none)
 * 5. Metadata (compact heading with downward chevron, no duplicate fields, thin dividers)
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OverviewTabContent(
    item: MediaItem,
    customAlbums: List<CustomAlbum>,
    customTags: Set<String>,
    detectedFaces: List<DetectedMediaFace>,
    metadata: Map<String, String>,
    ocrResult: OcrLanguageResult? = null,
    onCopyOcrText: () -> Unit = {},
    onOpenMap: () -> Unit,
    onAddToAlbum: () -> Unit,
    onAddTag: () -> Unit,
    onEditLocation: () -> Unit,
    onEstimateLocation: () -> Unit = {},
    onConfirmEstimatedLocation: () -> Unit = {},
    onRejectEstimatedLocation: () -> Unit = {},
    listState: androidx.compose.foundation.lazy.LazyListState = androidx.compose.foundation.lazy.rememberLazyListState(),
    onScanPeople: () -> Unit = {},
    isScanningPeople: Boolean = false,
    faceScanError: String? = null,
    faceUiState: ViewerFaceUiState = ViewerFaceUiState(
        state = if (isScanningPeople) ViewerFaceState.IN_PROGRESS
        else if (faceScanError != null) ViewerFaceState.FAILED
        else if (detectedFaces.isNotEmpty()) ViewerFaceState.COMPLETED_FACES_FOUND
        else ViewerFaceState.NOT_INDEXED,
        faces = detectedFaces,
        errorMessage = faceScanError
    ),
    onScanThisPhoto: () -> Unit = onScanPeople,
    onCancelScan: () -> Unit = {},
    onRescanPhoto: () -> Unit = onScanPeople,
    onRescanLowThreshold: () -> Unit = onScanPeople,
    onInstallModel: () -> Unit = {},
    onRetryScan: () -> Unit = onScanPeople,
    onViewErrorDetails: () -> Unit = {},
    onEditTagOrPerson: () -> Unit = {},
    onFaceClick: ((DetectedMediaFace) -> Unit)? = null,
    selectedEngineId: String = YoloFaceConstants.ENGINE_ID,
    onSelectEngine: (String) -> Unit = {},
    onAddTags: (Collection<String>) -> Unit = {},
    onAddToNamedAlbum: (Collection<String>) -> Unit = {},
    onOpenTag: (String) -> Unit = {},
    onSearchColor: ((String) -> Unit)? = null,
    onOpenAlbum: (String) -> Unit = {},
    onOpenRelatedMedia: ((String) -> Unit)? = null,
    onOpenAiSettings: (() -> Unit)? = null,
    onSeekVideo: ((Long) -> Unit)? = null,
    onCloseDrawer: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var metadataExpanded by rememberSaveable(item.uri) { mutableStateOf(true) }

    val hasTags = customTags.isNotEmpty()
    val hasPeople = detectedFaces.isNotEmpty()
    val hasLocation = metadata["location"]?.isNotBlank() == true || metadata.containsKey("latitude")
    val assignedAlbums = remember(item.uri, customAlbums) {
        customAlbums.filter { item.uri in it.mediaUris }
    }

    // Readable place split into primary and secondary
    val rawLocation = metadata["location"].orEmpty()
    val (primaryLocation, secondaryLocation) = remember(rawLocation, metadata["latitude"], metadata["longitude"]) {
        if (rawLocation.isNotBlank()) {
            val parts = rawLocation.split(",").map { it.trim() }.filter { it.isNotEmpty() }
            when {
                parts.size > 1 -> parts.first() to parts.drop(1).joinToString(", ")
                parts.size == 1 -> parts.first() to ""
                else -> "Location" to ""
            }
        } else if (metadata.containsKey("latitude") && metadata.containsKey("longitude")) {
            val lat = metadata["latitude"]?.toDoubleOrNull() ?: 0.0
            val lon = metadata["longitude"]?.toDoubleOrNull() ?: 0.0
            String.format(java.util.Locale.US, "%.4f°, %.4f°", lat, lon) to "GPS coordinates"
        } else {
            "" to ""
        }
    }

    var localPath by remember(item.uri) { mutableStateOf<String?>(null) }
    LaunchedEffect(item.uri, item.relativePath, item.name) {
        localPath = withContext(Dispatchers.IO) {
            resolveViewerLocalPath(context.applicationContext, item)
        }
    }

    // Filter metadata to avoid duplicating header/location/tags
    val metadataRows = remember(metadata, item, localPath) {
        buildMetadataRows(item, metadata, localPath)
    }

    val restoreVersion by com.amresalehin.emre.backup.BackupRestoreEvents.restoreVersion.collectAsStateWithLifecycle()
    val noteStore = remember(context) { com.amresalehin.emre.core.catalog.MediaNoteStore.getInstance(context.applicationContext) }
    val noteDataVersion by com.amresalehin.emre.core.catalog.MediaNoteEvents.dataVersion.collectAsStateWithLifecycle()
    var hasSavedNote by remember(item.uri) { mutableStateOf(false) }
    LaunchedEffect(item.uri, noteDataVersion) {
        hasSavedNote = withContext(Dispatchers.IO) {
            noteStore.getNote(item.uri).isNotBlank()
        }
    }
    val aiStore = remember(context, restoreVersion) { AiMetadataStore.getInstance(context.applicationContext) }
    var aiTitle by remember(item.uri, restoreVersion) { mutableStateOf<String?>(null) }

    LaunchedEffect(item.uri, restoreVersion) {
        suspend fun loadTitle() {
            aiTitle = withContext(Dispatchers.IO) {
                aiStore.getAnalysis(item.uri)
                    ?.takeIf { it.isCompleted }
                    ?.title
                    ?.takeIf { it.isNotBlank() }
            }
        }
        loadTitle()
        AiStoreEvents.updates.collect { updatedUri ->
            if (updatedUri.isBlank() || updatedUri == item.uri) loadTitle()
        }
    }

    LazyColumn(
        flingBehavior = rememberGalleryFlingBehavior(),
        state = listState,
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        // Generated title sits above Albums; description and provider controls stay in AI section.
        if (!aiTitle.isNullOrBlank()) {
            item(key = "overview_ai_title") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Title",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    DetailCard {
                        Text(
                            text = aiTitle.orEmpty(),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }

        // 1. Albums Section
        item(key = "overview_albums") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Albums",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    IconButton(
                        onClick = onAddToAlbum,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Add,
                            contentDescription = "Add to album",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                if (assignedAlbums.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        assignedAlbums.forEachIndexed { index, album ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
                                modifier = Modifier
                                    .clickable { onOpenAlbum(album.id) }
                                    .testTag("viewer_album_chip_$index")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        Icons.Outlined.PhotoAlbum,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = album.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                    )
                                }
                            }
                        }
                    }
                    if (metadata["location_estimated"] == "true") {
                        Spacer(Modifier.height(8.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Surface(
                                onClick = onConfirmEstimatedLocation,
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.inverseSurface
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        Icons.Outlined.Check,
                                        contentDescription = null,
                                        modifier = Modifier.size(14.dp),
                                        tint = MaterialTheme.colorScheme.inverseOnSurface
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        "Confirm",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.inverseOnSurface
                                    )
                                }
                            }
                            Surface(
                                onClick = onRejectEstimatedLocation,
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.7f),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        Icons.Outlined.Close,
                                        contentDescription = null,
                                        modifier = Modifier.size(14.dp),
                                        tint = MaterialTheme.colorScheme.onSurface
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        "Wrong",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                            Surface(
                                onClick = onEstimateLocation,
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.7f),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        Icons.Outlined.AutoAwesome,
                                        contentDescription = null,
                                        modifier = Modifier.size(14.dp),
                                        tint = MaterialTheme.colorScheme.onSurface
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        "Re-estimate",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                        }
                    }
                } else {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.6f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)),
                        modifier = Modifier.clickable { onAddToAlbum() }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(6.dp))
                            Text("Add to album", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
        }

        // 2. Tags Section
        item(key = "overview_tags") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Tags",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    IconButton(
                        onClick = onAddTag,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Add,
                            contentDescription = "Add tag",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                if (hasTags) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        customTags.sorted().forEachIndexed { index, tag ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
                                modifier = Modifier
                                    .clickable { onOpenTag(tag) }
                                    .testTag("viewer_tag_chip_$index")
                            ) {
                                Text(
                                    text = tag,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                } else {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.6f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)),
                        modifier = Modifier.clickable { onAddTag() }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(6.dp))
                            Text("Add tag", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
        }

        // 2b. AI Insights & Visual Q&A Card
        item(key = "overview_ai_insights") {
            AiViewerInsightsCard(
                item = item,
                onAddTags = onAddTags,
                onAddToNamedAlbum = onAddToNamedAlbum,
                onOpenAiSettings = onOpenAiSettings
            )
        }

        // 2c. Video Transcript Card (tap-to-seek timestamped transcript for videos)
        if (item.isVideo) {
            item(key = "overview_video_transcript") {
                VideoTranscriptCard(
                    item = item,
                    onSeekVideo = onSeekVideo,
                    onCloseDrawer = onCloseDrawer,
                    onOpenAiSettings = onOpenAiSettings
                )
            }
        }

        // Hide the entire People section when indexing completed without detecting faces.
        if (faceUiState.state != ViewerFaceState.COMPLETED_NO_FACES) {
            // 3. People Section: streamlined header controls + consistent DetailCard/pill body
            item(key = "overview_people") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "People",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        val isProcessingActive by FaceProcessingCoordinator.isProcessingActive.collectAsStateWithLifecycle()
                        val isBusy = isProcessingActive || FaceProcessingCoordinator.isBusy(context)
                        var modelMenuExpanded by remember { mutableStateOf(false) }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            if (faceUiState.state == ViewerFaceState.COMPLETED_FACES_FOUND) {
                                IconButton(
                                    onClick = onRescanPhoto,
                                    enabled = !isBusy,
                                    modifier = Modifier
                                        .size(32.dp)
                                        .testTag("rescan_photo_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Refresh,
                                        contentDescription = "Re-scan photo",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                IconButton(
                                    onClick = onEditTagOrPerson,
                                    enabled = !isBusy,
                                    modifier = Modifier
                                        .size(32.dp)
                                        .testTag("edit_tag_add_person_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.PersonAdd,
                                        contentDescription = "Edit tag or add person",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                            Box {
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                                    modifier = Modifier
                                        .clickable(enabled = !isBusy) { modelMenuExpanded = true }
                                        .alpha(if (!isBusy) 1.0f else 0.5f)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        val currentEngineName = if (selectedEngineId == BuffaloLFaceEngine.ENGINE_ID) BuffaloLFaceEngine.DISPLAY_NAME else YoloFaceConstants.DISPLAY_NAME
                                        Text(
                                            text = currentEngineName,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            softWrap = false,
                                            modifier = Modifier.widthIn(max = 132.dp).basicMarquee(iterations = Int.MAX_VALUE)
                                        )
                                        Icon(
                                            imageVector = Icons.Outlined.ArrowDropDown,
                                            contentDescription = "Switch face model",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                                DropdownMenu(
                                    expanded = modelMenuExpanded && !isBusy,
                                    onDismissRequest = { modelMenuExpanded = false }
                                ) {
                                    DropdownMenuItem(
                                        text = { Text(YoloFaceConstants.DISPLAY_NAME) },
                                        enabled = !isBusy,
                                        trailingIcon = if (selectedEngineId == YoloFaceConstants.ENGINE_ID) {
                                            { Icon(Icons.Outlined.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary) }
                                        } else null,
                                        onClick = {
                                            modelMenuExpanded = false
                                            if (!FaceProcessingCoordinator.isBusy(context)) {
                                                onSelectEngine(YoloFaceConstants.ENGINE_ID)
                                            }
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text(BuffaloLFaceEngine.DISPLAY_NAME) },
                                        enabled = !isBusy,
                                        trailingIcon = if (selectedEngineId == BuffaloLFaceEngine.ENGINE_ID) {
                                            { Icon(Icons.Outlined.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary) }
                                        } else null,
                                        onClick = {
                                            modelMenuExpanded = false
                                            if (!FaceProcessingCoordinator.isBusy(context)) {
                                                onSelectEngine(BuffaloLFaceEngine.ENGINE_ID)
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    }

                    ViewerFaceContainer(
                        faceUiState = faceUiState,
                        onScanThisPhoto = onScanThisPhoto,
                        onCancelScan = onCancelScan,
                        onRescanPhoto = onRescanPhoto,
                        onRescanLowThreshold = onRescanLowThreshold,
                        onInstallModel = onInstallModel,
                        onRetryScan = onRetryScan,
                        onViewErrorDetails = onViewErrorDetails,
                        onEditTagOrPerson = onEditTagOrPerson,
                        onFaceClick = onFaceClick
                    )
                }
            }
        }

        // 4. Location Section
        item(key = "overview_location") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Location",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        if (hasLocation && metadata["location_estimated"] == "true") {
                            val accLabel = metadata["location_accuracy_m"]?.toIntOrNull()?.let { m ->
                                if (m >= 1000) " · ±${String.format(java.util.Locale.US, "%.1f", m / 1000.0)} km"
                                else " · ±${m}m"
                            }.orEmpty()
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceContainerHigh
                            ) {
                                Text(
                                    text = "Estimated$accLabel",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                    if (hasLocation) {
                        IconButton(
                            onClick = onEditLocation,
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Edit,
                                contentDescription = "Edit location",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
                if (hasLocation) {
                    DetailCard(onClick = onOpenMap) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    Icons.Outlined.LocationOn,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = primaryLocation,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                )
                                if (secondaryLocation.isNotBlank()) {
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        text = secondaryLocation,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                    )
                                }
                            }
                        }
                    }
                } else {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            onClick = onEstimateLocation,
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.inverseSurface
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    Icons.Outlined.AutoAwesome,
                                    contentDescription = null,
                                    modifier = Modifier.size(14.dp),
                                    tint = MaterialTheme.colorScheme.inverseOnSurface
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    "AI Estimate",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.inverseOnSurface
                                )
                            }
                        }
                        Surface(
                            onClick = onEditLocation,
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.7f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Default.AddLocationAlt, contentDescription = null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurface)
                                Spacer(Modifier.width(6.dp))
                                Text("Add location", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
                            }
                        }
                    }
                }
            }
        }

        // Show cached OCR text here as well as in Actions. OCR configuration stays in Actions.
        if (ocrResult != null) {
            item(key = "overview_extracted_text") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Extracted Text",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    ExtractedTextCard(
                        result = ocrResult,
                        onCopy = onCopyOcrText
                    )
                }
            }
        }

        if (hasSavedNote) {
            item(key = "overview_note") {
                ViewerNoteCard(item = item)
            }
        }

        item(key = "overview_colors") {
            ViewerMajorColorsCard(
                item = item,
                onSearchColor = onSearchColor
            )
        }

        // 3b. Similar Media & Connected Knowledge Section (directly above Metadata)
        item(key = "overview_connected_knowledge") {
            ConnectedKnowledgeSection(
                mediaUri = item.uri,
                onOpenTag = onOpenTag,
                onOpenRelatedMedia = onOpenRelatedMedia
            )
        }

        // 4. Metadata Section
        if (metadataRows.isNotEmpty()) {
            item(key = "overview_metadata") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { metadataExpanded = !metadataExpanded }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Metadata",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Icon(
                            imageVector = if (metadataExpanded) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown,
                            contentDescription = "Toggle metadata",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                            modifier = Modifier.size(22.dp)
                        )
                    }

                    if (metadataExpanded) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                metadataRows.forEachIndexed { index, (label, value) ->
                                    if (index > 0) {
                                        HorizontalDivider(
                                            thickness = 0.5.dp,
                                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f),
                                            modifier = Modifier.padding(vertical = 10.dp)
                                        )
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = label,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.weight(1.1f)
                                        )
                                        Text(
                                            text = value,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            softWrap = label != "Local Path",
                                            maxLines = if (label == "Local Path") 1 else Int.MAX_VALUE,
                                            overflow = TextOverflow.Clip,
                                            modifier = Modifier
                                                .weight(1f)
                                                .then(
                                                    if (label == "Local Path") {
                                                        Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                                    } else {
                                                        Modifier
                                                    }
                                                )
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
}

/**
 * Loads a person's stored representative face crop. A missing crop remains blank,
 * rather than substituting a fabricated face or the whole source photo.
 */
@Composable
fun FaceCropThumbnail(
    mediaUri: String?,
    faceIndex: Int?,
    engineId: String,
    contentDescription: String?,
    bounds: RectF? = null,
    fallbackText: String? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val validUri = mediaUri?.takeIf { it.isNotBlank() }
    val request = remember(engineId, validUri, faceIndex, bounds, context) {
        if (validUri != null && faceIndex != null) {
            ThumbnailUtils.buildFaceThumbnailRequest(
                context = context,
                mediaUri = validUri,
                faceIndex = faceIndex,
                engineId = engineId,
                bounds = bounds
            )
        } else {
            null
        }
    }
    var loaded by remember(request) {
        mutableStateOf(
            validUri != null && faceIndex != null && ThumbnailUtils.isFaceThumbnailInMemoryCache(
                context = context,
                mediaUri = validUri,
                faceIndex = faceIndex,
                engineId = engineId,
                bounds = bounds
            )
        )
    }

    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center
    ) {
        if (!loaded) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer
            ) {
                Box(contentAlignment = Alignment.Center) {
                    if (!fallbackText.isNullOrBlank()) {
                        Text(
                            text = fallbackText.take(1).uppercase(),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Outlined.Person,
                            contentDescription = contentDescription,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
            }
        }
        if (request != null) {
            AsyncImage(
                model = request,
                contentDescription = contentDescription,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
                onSuccess = { loaded = true },
                onError = { loaded = false }
            )
        }
    }
}

/**
 * Large portrait for Overview tab. Uses a person's persistent master-face identity.
 */
@Composable
fun OverviewFacePortrait(
    face: DetectedMediaFace,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val portraitUri = face.portraitMediaUri ?: face.mediaUri
    val portraitIndex = face.portraitFaceIndex ?: face.faceIndex

    val displayName = face.displayName.trim()
    val isNamed = displayName.isNotBlank() && !displayName.equals("Unknown", ignoreCase = true)
    val width = kotlin.math.max(0, (face.boxRight - face.boxLeft).toInt())
    val height = kotlin.math.max(0, (face.boxBottom - face.boxTop).toInt())
    val boxText = if (width > 0 && height > 0) "${width}×${height}" else null

    val faceBounds = if (face.boxRight > face.boxLeft && face.boxBottom > face.boxTop) {
        RectF(face.boxLeft, face.boxTop, face.boxRight, face.boxBottom)
    } else null

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .widthIn(min = 96.dp, max = 110.dp)
            .then(if (onClick != null && enabled) Modifier.clickable(onClick = onClick) else Modifier)
            .alpha(if (enabled) 1f else 0.45f)
            .padding(vertical = 4.dp)
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.2f)),
            modifier = Modifier.size(96.dp)
        ) {
            FaceCropThumbnail(
                mediaUri = portraitUri,
                faceIndex = portraitIndex,
                engineId = face.engineId,
                bounds = if (portraitUri == face.mediaUri && portraitIndex == face.faceIndex) faceBounds else null,
                fallbackText = if (isNamed) displayName else null,
                contentDescription = if (isNamed) displayName else "Face",
                modifier = Modifier.fillMaxSize().clip(CircleShape)
            )
        }
        if (isNamed) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = displayName,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                softWrap = false,
                textAlign = TextAlign.Center,
                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
            )
        }
    }
}

/**
 * Stylized cartoon avatar portrait matching reference screenshot.
 */

@Composable
private fun ExtractedTextCard(
    result: OcrLanguageResult?,
    onCopy: () -> Unit,
    modifier: Modifier = Modifier
) {
    var isExpanded by rememberSaveable(result?.id) { mutableStateOf(false) }
    var textOverflows by remember(result) { mutableStateOf(false) }

    DetailCard(modifier = modifier) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                when (result?.status) {
                    com.amresalehin.emre.ai.ocr.OcrResultStatus.SUCCESS -> {
                        Text(
                            text = result.text,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = if (isExpanded) Int.MAX_VALUE else 5,
                            overflow = TextOverflow.Ellipsis,
                            onTextLayout = { layoutResult ->
                                if (!isExpanded) {
                                    textOverflows = layoutResult.hasVisualOverflow
                                }
                            }
                        )
                        if (textOverflows || isExpanded) {
                            Row(
                                modifier = Modifier
                                    .padding(top = 4.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable { isExpanded = !isExpanded }
                                    .padding(vertical = 4.dp, horizontal = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = if (isExpanded) "Show less" else "Show more",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Icon(
                                    imageVector = if (isExpanded) {
                                        Icons.Outlined.KeyboardArrowUp
                                    } else {
                                        Icons.Outlined.KeyboardArrowDown
                                    },
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                    com.amresalehin.emre.ai.ocr.OcrResultStatus.EMPTY ->
                        Text(
                            "No text detected by ${result.languageName}.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    com.amresalehin.emre.ai.ocr.OcrResultStatus.FAILED ->
                        Text(
                            result.errorMessage ?: "Recognition failed for ${result.languageName}.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    else ->
                        Text(
                            "Waiting for recognition…",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                }
            }
            IconButton(
                onClick = onCopy,
                enabled = result?.hasText == true,
                modifier = Modifier
                    .size(28.dp)
                    .testTag("viewer_ocr_copy_button")
            ) {
                Icon(
                    Icons.Default.ContentCopy,
                    contentDescription = "Copy extracted text",
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ActionsTabContent(
    item: MediaItem,
    customTags: Set<String>,
    detectedFaces: List<DetectedMediaFace>,
    metadata: Map<String, String>,
    detailsState: ViewerDetailsState,
    onOcrSettingsChanged: () -> Unit = {},
    onRenameFaceClick: (DetectedMediaFace) -> Unit,
    onAddTo: (() -> Unit)? = null,
    onAddLocationClick: (() -> Unit)? = null,
    onAddTagClick: (() -> Unit)? = null,
    onRescanPhoto: (() -> Unit)? = null,
    onTagFace: (() -> Unit)? = null,
    onAddPersonClick: (() -> Unit)? = null,
    allMediaByUri: Map<String, MediaItem> = emptyMap(),
    onOpenMetadataExplorer: ((com.amresalehin.emre.metadata.UnifiedMediaMetadata) -> Unit)? = null,
    onOpenProvenanceExplorer: ((com.amresalehin.emre.metadata.UnifiedMediaMetadata) -> Unit)? = onOpenMetadataExplorer,
    onOpenMetadataEditor: ((com.amresalehin.emre.metadata.UnifiedMediaMetadata) -> Unit)? = null,
    onOpenMetadataUndoHistory: (() -> Unit)? = null,
    onPrivacyShare: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    listState: androidx.compose.foundation.lazy.LazyListState = androidx.compose.foundation.lazy.rememberLazyListState()
) {
    val coroutineScope = rememberCoroutineScope()
    val hasPeople = detectedFaces.isNotEmpty()

    val context = LocalContext.current
    val appContext = remember(context) { context.applicationContext ?: context }
    val viewerTesseractModel = if (detailsState.ocrModel.equals("best", ignoreCase = true)) {
        TesseractModel.BEST
    } else {
        TesseractModel.FAST
    }
    val ocrInventory by remember(appContext) {
        com.amresalehin.emre.ai.ocr.OcrSyncEvents.modelInventoryFlow(appContext)
    }.collectAsStateWithLifecycle()
    val sharedOcrPreparingKey by com.amresalehin.emre.ai.ocr.OcrSyncEvents.preparingKey.collectAsStateWithLifecycle()
    val ocrRestoreVersion by com.amresalehin.emre.backup.BackupRestoreEvents.restoreVersion.collectAsStateWithLifecycle()
    var ocrResumeTick by remember { mutableIntStateOf(0) }
    val ocrLifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(ocrLifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                ocrResumeTick++
            }
        }
        ocrLifecycleOwner.lifecycle.addObserver(observer)
        onDispose { ocrLifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val readyViewerTesseractLanguages: Set<String>? = if (ocrInventory.loaded) {
        ocrInventory.readyTesseract(viewerTesseractModel)
    } else {
        null
    }
    val preparingViewerTesseractLanguage: String? = sharedOcrPreparingKey
        ?.takeIf { it.startsWith("tess:${viewerTesseractModel.id}:") }
        ?.removePrefix("tess:${viewerTesseractModel.id}:")

    val ocrModelInventoryVersion by com.amresalehin.emre.ai.ocr.OcrSyncEvents.modelInventoryVersion.collectAsStateWithLifecycle()
    val syncedVlmOcrModelId by com.amresalehin.emre.ai.ocr.OcrSyncEvents.selectedVlmOcrModelId.collectAsStateWithLifecycle()

    LaunchedEffect(appContext, ocrModelInventoryVersion, ocrRestoreVersion, ocrResumeTick) {
        withContext(Dispatchers.IO) {
            com.amresalehin.emre.ai.ocr.OcrSyncEvents.refreshModelInventory(appContext)
        }
    }

    suspend fun prepareViewerTesseractLanguage(code: String): Boolean {
        if (code in readyViewerTesseractLanguages.orEmpty()) return true
        val prepKey = com.amresalehin.emre.ai.ocr.OcrSyncEvents.tesseractPreparingKey(viewerTesseractModel, code)
        if (sharedOcrPreparingKey != null && sharedOcrPreparingKey != prepKey) return false

        com.amresalehin.emre.ai.ocr.OcrSyncEvents.setPreparingKey(prepKey)
        return try {
            withContext(Dispatchers.IO) {
                TesseractOcr.prepareLanguages(appContext, listOf(code), viewerTesseractModel)
                com.amresalehin.emre.ai.ocr.OcrSyncEvents.refreshModelInventory(appContext)
            }
            true
        } catch (err: Exception) {
            if (err is kotlinx.coroutines.CancellationException) throw err
            detailsState.ocrError = err.message ?: "Failed to install language data"
            false
        } finally {
            if (com.amresalehin.emre.ai.ocr.OcrSyncEvents.preparingKey.value == prepKey) {
                com.amresalehin.emre.ai.ocr.OcrSyncEvents.setPreparingKey(null)
            }
        }
    }
    val isProcessingActive by FaceProcessingCoordinator.isProcessingActive.collectAsStateWithLifecycle()
    val isBusy = isProcessingActive || FaceProcessingCoordinator.isBusy(context)
    val noteStore = remember(context) { com.amresalehin.emre.core.catalog.MediaNoteStore.getInstance(context.applicationContext) }
    val noteDataVersion by com.amresalehin.emre.core.catalog.MediaNoteEvents.dataVersion.collectAsStateWithLifecycle()
    var hasSavedNote by remember(item.uri) { mutableStateOf(false) }
    LaunchedEffect(item.uri, noteDataVersion) {
        hasSavedNote = withContext(Dispatchers.IO) {
            noteStore.getNote(item.uri).isNotBlank()
        }
    }

    val showMetadataActions = onOpenMetadataExplorer != null ||
        onOpenMetadataEditor != null ||
        onOpenMetadataUndoHistory != null ||
        onPrivacyShare != null
    val unifiedMetadata = if (showMetadataActions) {
        rememberUnifiedMediaMetadata(item)
    } else {
        null
    }

    LazyColumn(
        flingBehavior = rememberGalleryFlingBehavior(),
        state = listState,
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        if (!hasSavedNote) {
            item(key = "actions_note") {
                ViewerNoteCard(item = item)
            }
        }

        // 1. People (detected faces + Tag face action inside Actions tab)
        if (hasPeople || onTagFace != null) {
            item(key = "actions_people") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "People",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (onTagFace != null) {
                                PeopleMinimalPill(
                                    label = "Tag face",
                                    leadingIcon = Icons.Default.PersonAdd,
                                    onClick = onTagFace
                                )
                            }
                            if (hasPeople && onRescanPhoto != null) {
                                TextButton(
                                    onClick = onRescanPhoto,
                                    enabled = !isBusy,
                                    modifier = Modifier.defaultMinSize(minHeight = 44.dp)
                                ) {
                                    Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Re-scan")
                                }
                            }
                        }
                    }
                    if (hasPeople) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            detectedFaces.forEach { face ->
                                ActionFacePortrait(
                                    face = face,
                                    enabled = !isBusy,
                                    onRename = { if (!FaceProcessingCoordinator.isBusy(context)) onRenameFaceClick(face) }
                                )
                            }
                        }
                    }
                }
            }
        }

        // 2. Metadata & Provenance Actions
        if (showMetadataActions) {
            item(key = "actions_metadata") {
                MetadataActionsSection(
                    item = item,
                    meta = unifiedMetadata,
                    onOpenExplorer = { meta -> onOpenMetadataExplorer?.invoke(meta) },
                    onOpenEditor = { meta -> onOpenMetadataEditor?.invoke(meta) },
                    onOpenUndoHistory = { onOpenMetadataUndoHistory?.invoke() },
                    onPrivacyShare = { onPrivacyShare?.invoke() }
                )
            }
            if (hasProvenanceSignals(unifiedMetadata)) {
                item(key = "actions_provenance") {
                    ProvenanceActionsSection(
                        meta = unifiedMetadata,
                        onOpenProvenanceExplorer = onOpenProvenanceExplorer ?: onOpenMetadataExplorer
                    )
                }
            }
        }

        // 3. OCR Section
        item(key = "actions_ocr") {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val isVlmOcr = detailsState.ocrEngine.equals(VlmOcrEngine.ENGINE_ID, ignoreCase = true) ||
                    detailsState.ocrEngine.equals("deep_read", ignoreCase = true) ||
                    detailsState.ocrEngine.equals("deepread", ignoreCase = true)
                val isPpOcr = !isVlmOcr && (
                    detailsState.ocrEngine.equals(PpOcrV5Engine.ENGINE_ID, ignoreCase = true) ||
                        detailsState.ocrEngine.equals("ppocrv5", ignoreCase = true)
                    )
                val isMlKit = !isVlmOcr && !isPpOcr && detailsState.ocrEngine.equals("google_mlkit", ignoreCase = true)
                val readyPpOcrPacks: Set<String>? = if (ocrInventory.loaded) ocrInventory.readyPpOcrFamilies else null
                val preparingPpOcrPack: String? = sharedOcrPreparingKey
                    ?.takeIf { it.startsWith("ppocr:") }
                    ?.removePrefix("ppocr:")
                var selectedVlmOcrModel by remember(appContext) {
                    mutableStateOf(VlmOcrModel.fromId(detailsState.vlmOcrModelId))
                }
                val readyVlmOcrModels: Set<String>? = if (ocrInventory.loaded) ocrInventory.readyVlmOcrModels else null
                val preparingVlmOcrModel: String? = sharedOcrPreparingKey
                    ?.takeIf { it.startsWith("deep_read:") }
                    ?.removePrefix("deep_read:")
                LaunchedEffect(syncedVlmOcrModelId, detailsState.vlmOcrModelId) {
                    selectedVlmOcrModel = VlmOcrModel.fromId(detailsState.vlmOcrModelId)
                }
                suspend fun prepareViewerVlmOcrModel(model: VlmOcrModel): Boolean {
                    if (model.id in readyVlmOcrModels.orEmpty()) return true
                    val prepKey = com.amresalehin.emre.ai.ocr.OcrSyncEvents.vlmOcrPreparingKey(model.id)
                    if (sharedOcrPreparingKey != null && sharedOcrPreparingKey != prepKey) return false
                    com.amresalehin.emre.ai.ocr.OcrSyncEvents.setPreparingKey(prepKey)
                    return try {
                        withContext(Dispatchers.IO) {
                            VlmModelManager.downloadModel(appContext, model)
                            com.amresalehin.emre.ai.ocr.OcrSyncEvents.refreshModelInventory(appContext)
                        }
                        true
                    } catch (err: Exception) {
                        if (err is kotlinx.coroutines.CancellationException) throw err
                        detailsState.vlmOcrError = err.message ?: "Failed to download ${model.shortName}"
                        false
                    } finally {
                        if (com.amresalehin.emre.ai.ocr.OcrSyncEvents.preparingKey.value == prepKey) {
                            com.amresalehin.emre.ai.ocr.OcrSyncEvents.setPreparingKey(null)
                        }
                    }
                }
                suspend fun prepareViewerPpOcrPack(pack: PpOcrV5ScriptPack): Boolean {
                    val familyCode = pack.modelFamily.code
                    if (familyCode in readyPpOcrPacks.orEmpty()) return true
                    val prepKey = com.amresalehin.emre.ai.ocr.OcrSyncEvents.ppOcrPreparingKey(familyCode)
                    if (sharedOcrPreparingKey != null && sharedOcrPreparingKey != prepKey) return false
                    com.amresalehin.emre.ai.ocr.OcrSyncEvents.setPreparingKey(prepKey)
                    return try {
                        withContext(Dispatchers.IO) {
                            PpOcrV5ModelManager.prepareCoreAndPacks(appContext, listOf(pack))
                            com.amresalehin.emre.ai.ocr.OcrSyncEvents.refreshModelInventory(appContext)
                        }
                        true
                    } catch (err: Exception) {
                        if (err is kotlinx.coroutines.CancellationException) throw err
                        detailsState.ocrError = err.message ?: "Failed to install ${pack.title}"
                        false
                    } finally {
                        if (com.amresalehin.emre.ai.ocr.OcrSyncEvents.preparingKey.value == prepKey) {
                            com.amresalehin.emre.ai.ocr.OcrSyncEvents.setPreparingKey(null)
                        }
                    }
                }
                val isPreparingLanguage = sharedOcrPreparingKey != null
                val canRunOcr = !detailsState.ocrBusy && !detailsState.vlmOcrBusy && !isPreparingLanguage
                val runOcr: () -> Unit = {
                    if (canRunOcr) {
                        coroutineScope.launch {
                            if (isVlmOcr) {
                                if (!prepareViewerVlmOcrModel(selectedVlmOcrModel)) return@launch
                            } else if (isPpOcr) {
                                val packs = PpOcrV5ScriptPack.resolveSelection(detailsState.ppOcrScriptPacks)
                                for (pack in packs) {
                                    if (!prepareViewerPpOcrPack(pack)) return@launch
                                }
                            } else if (!isMlKit) {
                                val selectedLanguages = detailsState.ocrLanguages.toList()
                                for (code in selectedLanguages) {
                                    if (!prepareViewerTesseractLanguage(code)) return@launch
                                }
                            }
                            detailsState.runOcr(
                                engine = when {
                                    isVlmOcr -> VlmOcrEngine.ENGINE_ID
                                    isPpOcr -> PpOcrV5Engine.ENGINE_ID
                                    isMlKit -> "google_mlkit"
                                    else -> "tesseract"
                                }
                            )
                        }
                    }
                }

                // Match the drawer's other section headers: title on the left,
                // compact 32 dp icon actions on the right.
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Extract Text",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    IconButton(
                        onClick = runOcr,
                        enabled = canRunOcr,
                        modifier = Modifier
                            .size(32.dp)
                            .testTag("viewer_ocr_action_button")
                    ) {
                        when {
                            detailsState.ocrBusy || detailsState.vlmOcrBusy || isPreparingLanguage -> CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp
                            )
                            detailsState.selectedOcrResults.isNotEmpty() -> Icon(
                                Icons.Outlined.Refresh,
                                contentDescription = "Re-run OCR",
                                modifier = Modifier.size(18.dp)
                            )
                            else -> Icon(
                                Icons.Outlined.PlayArrow,
                                contentDescription = "Run OCR",
                                modifier = Modifier.size(19.dp)
                            )
                        }
                    }
                }

                // Reuse the exact segmented-pill treatment from the OCR Indexing card.
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(
                        1.dp,
                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp)
                        .testTag("viewer_ocr_engine_selector")
                ) {
                    CenteredScrollablePillRow(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(3.dp),
                        rowModifier = Modifier.fillMaxHeight(),
                        spacing = 4.dp,
                        outlinedRow = false
                    ) {
                        SegmentOption(
                            text = "AI Text Reader",
                            isSelected = isVlmOcr,
                            onClick = {
                                if (!detailsState.ocrBusy && !detailsState.vlmOcrBusy && !isPreparingLanguage) {
                                    detailsState.ocrEngine = VlmOcrEngine.ENGINE_ID
                                    onOcrSettingsChanged()
                                }
                            },
                            modifier = Modifier.testTag("viewer_ocr_engine_deep_read")
                        )
                        SegmentOption(
                            text = "PP-OCRv5",
                            isSelected = isPpOcr,
                            onClick = {
                                if (!detailsState.ocrBusy && !detailsState.vlmOcrBusy && !isPreparingLanguage) {
                                    detailsState.ocrEngine = PpOcrV5Engine.ENGINE_ID
                                    onOcrSettingsChanged()
                                }
                            },
                            modifier = Modifier.testTag("viewer_ocr_engine_ppocrv5")
                        )
                        SegmentOption(
                            text = "ML Kit",
                            isSelected = isMlKit,
                            onClick = {
                                if (!detailsState.ocrBusy && !detailsState.vlmOcrBusy && !isPreparingLanguage) {
                                    detailsState.ocrEngine = "google_mlkit"
                                    onOcrSettingsChanged()
                                }
                            },
                            modifier = Modifier.testTag("viewer_ocr_engine_mlkit")
                        )
                        SegmentOption(
                            text = "Tess-Best",
                            isSelected = !isVlmOcr && !isPpOcr && !isMlKit && detailsState.ocrModel.equals("best", ignoreCase = true),
                            onClick = {
                                if (!detailsState.ocrBusy && !detailsState.vlmOcrBusy && !isPreparingLanguage) {
                                    detailsState.ocrEngine = "tesseract"
                                    detailsState.ocrModel = "best"
                                    onOcrSettingsChanged()
                                }
                            },
                            modifier = Modifier.testTag("viewer_ocr_engine_tess_best")
                        )
                        SegmentOption(
                            text = "Tess-Fast",
                            isSelected = !isVlmOcr && !isPpOcr && !isMlKit && detailsState.ocrModel.equals("fast", ignoreCase = true),
                            onClick = {
                                if (!detailsState.ocrBusy && !detailsState.vlmOcrBusy && !isPreparingLanguage) {
                                    detailsState.ocrEngine = "tesseract"
                                    detailsState.ocrModel = "fast"
                                    onOcrSettingsChanged()
                                }
                            },
                            modifier = Modifier.testTag("viewer_ocr_engine_tess_fast")
                        )
                    }
                }

                // Language / model chips use the same size, shape, and selected state as Index Status.
                if (isVlmOcr) {
                    CenteredScrollablePillRow(
                        spacing = 8.dp,
                        rowModifier = Modifier.testTag("viewer_ocr_models_deep_read_row")
                    ) {
                        VlmOcrModel.OCR_ONLY_MODELS.forEach { model ->
                            val selected = selectedVlmOcrModel == model
                            val isReady = readyVlmOcrModels?.contains(model.id) == true
                            val availability = when {
                                preparingVlmOcrModel == model.id -> LanguageChipAvailability.PREPARING
                                readyVlmOcrModels == null || isReady -> LanguageChipAvailability.READY
                                else -> LanguageChipAvailability.UNAVAILABLE
                            }
                            LanguageChip(
                                label = model.shortName,
                                isSelected = selected,
                                onClick = {
                                    if (isPreparingLanguage || detailsState.ocrBusy || detailsState.vlmOcrBusy) return@LanguageChip
                                    if (isReady) {
                                        selectedVlmOcrModel = model
                                        detailsState.vlmOcrModelId = model.id
                                        VlmModelManager.setSelectedModel(context, model)
                                    } else {
                                        coroutineScope.launch {
                                            if (prepareViewerVlmOcrModel(model)) {
                                                selectedVlmOcrModel = model
                                                detailsState.vlmOcrModelId = model.id
                                                VlmModelManager.setSelectedModel(context, model)
                                            }
                                        }
                                    }
                                },
                                testTag = "viewer_ocr_deep_read_model_${model.id}",
                                availability = availability,
                                enabled = !isPreparingLanguage && !detailsState.ocrBusy && !detailsState.vlmOcrBusy
                            )
                        }
                    }
                } else if (isPpOcr) {
                    CenteredScrollablePillRow(
                        rowModifier = Modifier.testTag("viewer_ocr_languages_ppocr_row"),
                        spacing = 8.dp
                    ) {
                        PpOcrV5ScriptPack.entries
                            .sortedBy { it.title.lowercase(java.util.Locale.ROOT) }
                            .forEach { pack ->
                            val familyCode = pack.modelFamily.code
                            val selected = pack.code in detailsState.ppOcrScriptPacks
                            val isReady = readyPpOcrPacks?.contains(familyCode) == true
                            val availability = when {
                                preparingPpOcrPack == familyCode -> LanguageChipAvailability.PREPARING
                                readyPpOcrPacks == null || isReady -> LanguageChipAvailability.READY
                                else -> LanguageChipAvailability.UNAVAILABLE
                            }
                            LanguageChip(
                                label = pack.title,
                                isSelected = selected,
                                onClick = {
                                    if (isReady) {
                                        if (!detailsState.ocrBusy) {
                                            if (selected) {
                                                if (detailsState.ppOcrScriptPacks.size > 1) {
                                                    detailsState.ppOcrScriptPacks.remove(pack.code)
                                                    onOcrSettingsChanged()
                                                }
                                            } else {
                                                detailsState.ppOcrScriptPacks.add(pack.code)
                                                onOcrSettingsChanged()
                                            }
                                        }
                                    } else if (preparingPpOcrPack == null) {
                                        val selectAfter = !selected
                                        coroutineScope.launch {
                                            val ok = prepareViewerPpOcrPack(pack)
                                            if (ok && selectAfter && pack.code !in detailsState.ppOcrScriptPacks) {
                                                detailsState.ppOcrScriptPacks.add(pack.code)
                                                onOcrSettingsChanged()
                                            }
                                        }
                                    }
                                },
                                testTag = "viewer_ocr_ppocr_language_${pack.code}",
                                availability = availability,
                                enabled = !isPreparingLanguage && !detailsState.ocrBusy && !detailsState.vlmOcrBusy
                            )
                        }
                    }
                } else if (isMlKit) {
                    CenteredScrollablePillRow(
                        rowModifier = Modifier.testTag("viewer_ocr_languages_mlkit_row"),
                        spacing = 8.dp
                    ) {
                        com.amresalehin.emre.ai.ocr.MlKitLanguage.entries.forEach { language ->
                            val selected = language.code in detailsState.mlKitLanguages
                            LanguageChip(
                                label = language.title,
                                isSelected = selected,
                                onClick = {
                                    if (!detailsState.ocrBusy) {
                                        if (selected) {
                                            if (detailsState.mlKitLanguages.size > 1) {
                                                detailsState.mlKitLanguages.remove(language.code)
                                                onOcrSettingsChanged()
                                            }
                                        } else {
                                            detailsState.mlKitLanguages.add(language.code)
                                            onOcrSettingsChanged()
                                        }
                                    }
                                },
                                testTag = "viewer_ocr_lang_${language.code}",
                                enabled = !detailsState.ocrBusy && !detailsState.vlmOcrBusy && !isPreparingLanguage
                            )
                        }
                    }
                } else {
                    CenteredScrollablePillRow(
                        rowModifier = Modifier.testTag("viewer_ocr_languages_tesseract_row"),
                        spacing = 8.dp
                    ) {
                        TesseractOcr.supportedLanguages.entries
                            .sortedBy { it.key.lowercase(java.util.Locale.ROOT) }
                            .forEach { (name, code) ->
                            val selected = code in detailsState.ocrLanguages
                            val isReady = readyViewerTesseractLanguages?.contains(code) == true
                            val availability = when {
                                preparingViewerTesseractLanguage == code -> LanguageChipAvailability.PREPARING
                                readyViewerTesseractLanguages == null || isReady -> LanguageChipAvailability.READY
                                else -> LanguageChipAvailability.UNAVAILABLE
                            }
                            LanguageChip(
                                label = name,
                                isSelected = selected,
                                onClick = {
                                    if (isReady) {
                                        if (selected) {
                                            if (detailsState.ocrLanguages.size > 1) {
                                                detailsState.ocrLanguages.remove(code)
                                                onOcrSettingsChanged()
                                            }
                                        } else {
                                            detailsState.ocrLanguages.add(code)
                                            onOcrSettingsChanged()
                                        }
                                    } else if (preparingViewerTesseractLanguage == null) {
                                        val selectAfterPreparation = !selected
                                        coroutineScope.launch {
                                            val prepared = prepareViewerTesseractLanguage(code)
                                            if (prepared && selectAfterPreparation && code !in detailsState.ocrLanguages) {
                                                detailsState.ocrLanguages.add(code)
                                                onOcrSettingsChanged()
                                            }
                                        }
                                    }
                                },
                                testTag = "viewer_ocr_lang_${code}",
                                availability = availability,
                                enabled = !isPreparingLanguage && !detailsState.ocrBusy && !detailsState.vlmOcrBusy
                            )
                        }
                    }
                }

                detailsState.ocrError?.let { error ->
                    Text(
                        text = error,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }

                val successfulSelected = detailsState.selectedOcrResults.filter { it.hasText }
                val mergedSelected = detailsState.selectedOcrResult
                if (successfulSelected.size >= 2 && mergedSelected != null && mergedSelected.hasText) {
                    Text(
                        text = "Combined · ${mergedSelected.languageName}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                    ExtractedTextCard(
                        result = mergedSelected,
                        onCopy = { detailsState.copyOcrText(mergedSelected) },
                        modifier = Modifier.padding(top = 2.dp)
                    )
                    detailsState.selectedOcrResults
                        .filter { it.status == com.amresalehin.emre.ai.ocr.OcrResultStatus.FAILED }
                        .forEach { failedResult ->
                            ExtractedTextCard(
                                result = failedResult,
                                onCopy = { detailsState.copyOcrText(failedResult) },
                                modifier = Modifier.padding(top = 2.dp)
                            )
                        }
                } else {
                    detailsState.selectedOcrResults.forEach { result ->
                        ExtractedTextCard(
                            result = result,
                            onCopy = { detailsState.copyOcrText(result) },
                            modifier = Modifier.padding(top = 2.dp)
                        )
                    }
                }

                val sourceOcrText = detailsState.ocrText
                if (sourceOcrText.isNotBlank()) {
                    val ocrAiPrefs = remember(context) {
                        com.amresalehin.emre.core.preferences.PreferencesRepository.getInstance(context.applicationContext)
                    }
                    val ocrAiConfig by ocrAiPrefs
                        .aiConfigFor(com.amresalehin.emre.core.preferences.AiFeatureSlot.OCR_VLM)
                        .collectAsStateWithLifecycle(initialValue = com.amresalehin.emre.core.preferences.AiConfig())
                    val installedAiOcrModel = remember(ocrInventory.installedAiOcrModelId) {
                        ocrInventory.installedAiOcrModelId?.let { VlmOcrModel.fromId(it) }
                    }
                    val cloudOrAssignedProviderReady = ocrAiConfig.hasCredentials &&
                        ocrAiConfig.enabled &&
                        (!ocrAiConfig.strictLocalOnly || ocrAiConfig.isLocalEndpoint)
                    val aiOcrReady = cloudOrAssignedProviderReady || installedAiOcrModel != null
                    val aiOcrTargetLabel = when {
                        cloudOrAssignedProviderReady -> ocrAiConfig.providerName.ifBlank { ocrAiConfig.modelId }
                        installedAiOcrModel != null -> installedAiOcrModel!!.shortName
                        else -> null
                    }
                    FilledTonalButton(
                        onClick = {
                            coroutineScope.launch {
                                detailsState.runAiOcrEnrichment(sourceOcrText)
                            }
                        },
                        enabled = !detailsState.aiOcrBusy && !detailsState.ocrBusy && !detailsState.vlmOcrBusy && aiOcrReady,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("viewer_ai_ocr_enrich_button")
                    ) {
                        if (detailsState.aiOcrBusy) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp
                            )
                            Spacer(Modifier.width(8.dp))
                            Text("Enriching with AI OCR…")
                        } else {
                            Icon(
                                Icons.Outlined.AutoAwesome,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                if (aiOcrTargetLabel != null) {
                                    "AI OCR · Enrich Text ($aiOcrTargetLabel)"
                                } else {
                                    "AI OCR · Configure provider or local model in AI Settings"
                                }
                            )
                        }
                    }
                }

                detailsState.aiOcrError?.let { err ->
                    Text(
                        text = err,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }

                detailsState.aiOcrResult?.let { enrichedResult ->
                    ExtractedTextCard(
                        result = enrichedResult,
                        onCopy = { detailsState.copyOcrText(enrichedResult) },
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }

                detailsState.vlmOcrError?.let { err ->
                    Text(
                        text = err,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }

            }
        }
    }
}

/**
 * Smaller portrait for Actions tab with muted visual treatment and a small pencil button directly beneath.
 */
@Composable
fun ActionFacePortrait(
    face: DetectedMediaFace,
    enabled: Boolean = true,
    onRename: () -> Unit,
    modifier: Modifier = Modifier
) {
    val portraitUri = face.portraitMediaUri ?: face.mediaUri
    val portraitIndex = face.portraitFaceIndex ?: face.faceIndex

    val displayName = face.displayName.trim()
    val isNamed = displayName.isNotBlank() && !displayName.equals("Unknown", ignoreCase = true)

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .widthIn(min = 56.dp, max = 70.dp)
            .alpha(if (enabled) 1.0f else 0.45f)
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)),
            modifier = Modifier
                .size(48.dp)
                .graphicsLayer { alpha = 0.88f }
        ) {
            FaceCropThumbnail(
                mediaUri = portraitUri,
                faceIndex = portraitIndex,
                engineId = face.engineId,
                contentDescription = if (isNamed) displayName else null,
                modifier = Modifier.fillMaxSize().clip(CircleShape)
            )
        }
        if (isNamed) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = displayName,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false,
                textAlign = TextAlign.Center,
                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
            )
        }
        Spacer(Modifier.height(2.dp))
        IconButton(
            onClick = onRename,
            enabled = enabled,
            modifier = Modifier.size(26.dp)
        ) {
            Icon(
                Icons.Outlined.Edit,
                contentDescription = "Rename person",
                modifier = Modifier.size(13.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Suppress("DEPRECATION")
private fun resolveViewerLocalPath(context: Context, item: MediaItem): String? {
    val uri = runCatching { Uri.parse(item.uri) }.getOrNull()
    val providerPath = when (uri?.scheme) {
        "file" -> uri.path
        "content" -> runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(MediaStore.MediaColumns.DATA),
                null,
                null,
                null
            )?.use { cursor ->
                val column = cursor.getColumnIndex(MediaStore.MediaColumns.DATA)
                if (column >= 0 && cursor.moveToFirst() && !cursor.isNull(column)) {
                    cursor.getString(column)
                } else {
                    null
                }
            }
        }.getOrNull()
        else -> null
    }

    val providerDirectory = providerPath
        ?.trim()
        ?.trimEnd('/')
        ?.takeIf { it.isNotBlank() }
        ?.let { path ->
            val separator = path.lastIndexOf('/')
            when {
                separator > 0 -> path.substring(0, separator)
                separator == 0 -> "/"
                else -> null
            }
        }

    val displayDirectory = providerDirectory
        ?.replace(
            Regex("^/?storage/emulated/0(?:/|$)", RegexOption.IGNORE_CASE),
            ""
        )
        ?.trim('/')
        ?.takeIf { it.isNotBlank() }

    return displayDirectory
        ?: item.relativePath.trim().trim('/').takeIf { it.isNotBlank() }
}
private fun buildMetadataRows(
    item: MediaItem,
    metadata: Map<String, String>,
    localPath: String?
): List<Pair<String, String>> {
    val videoWidth = metadata["video_width"]?.toIntOrNull() ?: 0
    val videoHeight = metadata["video_height"]?.toIntOrNull() ?: 0
    val width = item.width.takeIf { it > 0 } ?: videoWidth
    val height = item.height.takeIf { it > 0 } ?: videoHeight
    val dimensions = if (width > 0 && height > 0) "$width × $height px" else null

    val videoDurationMillis = item.durationMillis.takeIf { it > 0 }
        ?: metadata["video_duration_ms"]?.toLongOrNull()?.takeIf { it > 0 }
    val videoDuration = if (item.isVideo) {
        videoDurationMillis?.let { formatDuration(it) }
    } else null

    val bitrate = metadata["video_bitrate_bps"]?.toLongOrNull()?.takeIf { it > 0L }?.let {
        when {
            it >= 1_000_000L -> String.format(java.util.Locale.US, "%.2f Mbps", it / 1_000_000.0)
            it >= 1_000L -> String.format(java.util.Locale.US, "%.0f kbps", it / 1_000.0)
            else -> "$it bps"
        }
    }
    val captureFrameRate = metadata["video_capture_framerate"]?.toDoubleOrNull()
        ?.takeIf { it > 0.0 }?.let { String.format(java.util.Locale.US, "%.2f fps", it) }
    val rotation = metadata["video_rotation_degrees"]?.toIntOrNull()?.let { "$it°" }
    val audioTrack = metadata["video_has_audio"]?.let {
        when {
            it.equals("yes", ignoreCase = true) -> "Present"
            it.equals("no", ignoreCase = true) -> "Not present"
            else -> it
        }
    }

    val formatString = run {
        val raw = item.mimeType?.takeIf { it.isNotBlank() } ?: metadata["mime_type"].orEmpty()
        when {
            raw.contains("jpeg", ignoreCase = true) || raw.contains("jpg", ignoreCase = true) -> "JPEG"
            raw.contains("png", ignoreCase = true) -> "PNG"
            raw.contains("webp", ignoreCase = true) -> "WEBP"
            raw.contains("gif", ignoreCase = true) -> "GIF"
            raw.contains("heic", ignoreCase = true) || raw.contains("heif", ignoreCase = true) -> "HEIF"
            raw.contains("mp4", ignoreCase = true) -> "MP4"
            raw.contains("webm", ignoreCase = true) -> "WEBM"
            raw.contains("3gp", ignoreCase = true) -> "3GP"
            raw.isNotBlank() -> raw.substringAfter('/') .uppercase()
            else -> null
        }
    }

    val gpsCoordinates = if (metadata.containsKey("latitude") && metadata.containsKey("longitude")) {
        val lat = metadata["latitude"]?.toDoubleOrNull()
        val lon = metadata["longitude"]?.toDoubleOrNull()
        if (lat != null && lon != null) {
            String.format(
                java.util.Locale.US,
                "%.4f° %s, %.4f° %s",
                abs(lat), if (lat >= 0) "N" else "S",
                abs(lon), if (lon >= 0) "E" else "W"
            )
        } else null
    } else null

    val rawRows = listOf(
        "Local Path" to localPath,
        "Media type" to if (item.isVideo) "Video" else "Image",
        "File format" to formatString,
        "Dimensions" to dimensions,
        "Camera manufacturer" to metadata["make"],
        "Camera model" to metadata["model"],
        "Aperture" to metadata["aperture"],
        "Shutter speed" to metadata["shutter"],
        "ISO" to metadata["iso"],
        "Focal length" to metadata["focal"],
        "Flash" to metadata["flash"],
        "Color space" to metadata["color"],
        "GPS coordinates" to gpsCoordinates,
        "Duration" to videoDuration,
        "Video bitrate" to (if (item.isVideo) bitrate else null),
        "Capture frame rate" to (if (item.isVideo) captureFrameRate else null),
        "Rotation" to (if (item.isVideo) rotation else null),
        "Audio track" to (if (item.isVideo) audioTrack else null),
        "Track count" to (if (item.isVideo) metadata["video_track_count"] else null),
        "Creator" to metadata["creator"],
        "Description" to metadata["description"],
        "Copyright" to metadata["copyright"],
        "Subject" to metadata["subject"],
        "Keywords" to metadata["keywords"],
        "Rating" to metadata["rating"]
    )

    return rawRows.mapNotNull { (label, value) ->
        value?.trim()?.takeIf { it.isNotEmpty() && it != "Not available" }?.let { label to it }
    }
}
