package com.amresalehin.emre.gallery.collections

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesomeMosaic
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.amresalehin.emre.core.catalog.MediaItem
import com.amresalehin.emre.imagestudio.BatchEditProgress
import com.amresalehin.emre.imagestudio.ImageStudioEngine
import com.amresalehin.emre.imagestudio.OutputImageFormat
import com.amresalehin.emre.imagestudio.PdfPageSizing
import com.amresalehin.emre.imagestudio.StitchCollageLayout
import com.amresalehin.emre.imagestudio.StitchCollageOptions
import com.amresalehin.emre.imagestudio.ToolboxSaveResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob

enum class BatchExportMode(val label: String) {
    COLLAGE("Collage"),
    PDF("PDF")
}

object GalleryBatchExportHelper {

    fun filterExportableImages(items: List<MediaItem>): List<MediaItem> =
        items.filter { !it.isVideo }

    fun defaultModeForSelection(imageCount: Int): BatchExportMode =
        if (imageCount >= 2) BatchExportMode.COLLAGE else BatchExportMode.PDF

    fun recommendedCollageLayout(imageCount: Int): StitchCollageLayout = when {
        imageCount <= 2 -> StitchCollageLayout.HORIZONTAL_STITCH
        imageCount == 3 -> StitchCollageLayout.SPLIT_1_2
        imageCount == 4 -> StitchCollageLayout.GRID_2X2
        else -> StitchCollageLayout.GRID_3X3
    }

    fun maxImagesForLayout(layout: StitchCollageLayout): Int = when (layout) {
        StitchCollageLayout.GRID_2X2 -> 4
        StitchCollageLayout.GRID_3X3 -> 9
        StitchCollageLayout.SPLIT_1_2 -> 3
        StitchCollageLayout.VERTICAL_STITCH,
        StitchCollageLayout.HORIZONTAL_STITCH -> 12
    }

    fun suggestedCollageBaseName(imageCount: Int): String =
        "Collage_${imageCount.coerceAtLeast(1)}photos"
}

private enum class CollageBackdropPreset(val label: String, val argb: Int) {
    DARK("Dark", 0xFF121212.toInt()),
    BLACK("Black", 0xFF000000.toInt()),
    WHITE("White", 0xFFFFFFFF.toInt())
}

/**
 * Monochrome bottom sheet triggered from Gallery multi-select to either compose an
 * instant multi-photo Collage/Stitch or export selected images as a multi-page PDF.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GalleryBatchExportBottomSheet(
    selectedItems: List<MediaItem>,
    initialMode: BatchExportMode? = null,
    onDismiss: () -> Unit,
    onExportCompleted: (summary: String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val images = remember(selectedItems) {
        GalleryBatchExportHelper.filterExportableImages(selectedItems)
    }
    val canCollage = images.size >= 2

    var mode by remember(images.size, initialMode) {
        val desired = initialMode ?: GalleryBatchExportHelper.defaultModeForSelection(images.size)
        mutableStateOf(if (desired == BatchExportMode.COLLAGE && !canCollage) BatchExportMode.PDF else desired)
    }

    // Collage state
    var collageLayout by remember(images.size) {
        mutableStateOf(GalleryBatchExportHelper.recommendedCollageLayout(images.size))
    }
    var spacingPx by remember { mutableFloatStateOf(12f) }
    var cornerRadiusPx by remember { mutableFloatStateOf(16f) }
    var backdrop by remember { mutableStateOf(CollageBackdropPreset.DARK) }
    var previewBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var isBuildingPreview by remember { mutableStateOf(false) }

    // PDF state
    var pdfSizing by remember { mutableStateOf(PdfPageSizing.A4) }
    var pdfMarginDp by remember { mutableIntStateOf(24) }

    // Shared export state
    var isExporting by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<BatchEditProgress?>(null) }
    var lastResult by remember { mutableStateOf<ToolboxSaveResult?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            previewBitmap?.let { bmp ->
                if (!bmp.isRecycled) bmp.recycle()
            }
            previewBitmap = null
        }
    }

    LaunchedEffect(mode, images, collageLayout, spacingPx.roundToInt(), cornerRadiusPx.roundToInt(), backdrop) {
        if (mode != BatchExportMode.COLLAGE || images.size < 2) return@LaunchedEffect
        isBuildingPreview = true
        val maxItems = GalleryBatchExportHelper.maxImagesForLayout(collageLayout)
        val subset = images.take(maxItems)
        val options = StitchCollageOptions(
            layout = collageLayout,
            spacingPx = spacingPx.roundToInt(),
            cornerRadiusPx = cornerRadiusPx.roundToInt(),
            backgroundArgb = backdrop.argb,
            targetMaxEdgePx = 720
        )
        val nextPreview = withContext(Dispatchers.IO) {
            val decoded = mutableListOf<Bitmap>()
            try {
                for (item in subset) {
                    val bmp = ImageStudioEngine.decodeBitmap(context, item.uri, maxEdgePx = 720)
                    if (bmp != null) decoded.add(bmp)
                }
                if (decoded.size >= 2) {
                    ImageStudioEngine.composeStitchOrCollage(decoded, options)
                } else {
                    null
                }
            } finally {
                decoded.forEach { if (!it.isRecycled) it.recycle() }
            }
        }
        val old = previewBitmap
        previewBitmap = nextPreview
        if (old != null && old !== nextPreview && !old.isRecycled) {
            old.recycle()
        }
        isBuildingPreview = false
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp)
                .testTag("gallery_batch_export_sheet"),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (mode == BatchExportMode.COLLAGE) "Instant Collage" else "Export PDF",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "${images.size} ${if (images.size == 1) "photo" else "photos"} selected",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "Close",
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            // Mode switcher pills
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                BatchExportPill(
                    label = "Collage",
                    icon = Icons.Default.AutoAwesomeMosaic,
                    selected = mode == BatchExportMode.COLLAGE,
                    enabled = canCollage && !isExporting,
                    onClick = {
                        mode = BatchExportMode.COLLAGE
                        errorMessage = null
                        lastResult = null
                    },
                    modifier = Modifier.weight(1f)
                )
                BatchExportPill(
                    label = "Export PDF",
                    icon = Icons.Outlined.Description,
                    selected = mode == BatchExportMode.PDF,
                    enabled = images.isNotEmpty() && !isExporting,
                    onClick = {
                        mode = BatchExportMode.PDF
                        errorMessage = null
                        lastResult = null
                    },
                    modifier = Modifier.weight(1f)
                )
            }

            if (mode == BatchExportMode.COLLAGE) {
                // Live preview card
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 180.dp, max = 260.dp),
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        val bmp = previewBitmap
                        if (bmp != null && !bmp.isRecycled) {
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = "Collage preview",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 240.dp)
                                    .clip(RoundedCornerShape(12.dp))
                            )
                        } else if (isBuildingPreview) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(26.dp),
                                strokeWidth = 2.5.dp,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        } else {
                            Text(
                                text = "Select at least 2 photos to preview a collage.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                // Layout picker
                Text(
                    text = "Layout",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    StitchCollageLayout.entries.forEach { layout ->
                        BatchExportChoiceChip(
                            label = layout.label,
                            selected = collageLayout == layout,
                            enabled = !isExporting,
                            onClick = { collageLayout = layout }
                        )
                    }
                }

                // Backdrop picker
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Frame",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CollageBackdropPreset.entries.forEach { preset ->
                            BatchExportChoiceChip(
                                label = preset.label,
                                selected = backdrop == preset,
                                enabled = !isExporting,
                                onClick = { backdrop = preset }
                            )
                        }
                    }
                }

                // Spacing & Corner Radius sliders
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Spacing",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "${spacingPx.roundToInt()} px",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    Slider(
                        value = spacingPx,
                        onValueChange = { spacingPx = it },
                        valueRange = 0f..48f,
                        enabled = !isExporting
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Corner radius",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "${cornerRadiusPx.roundToInt()} px",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    Slider(
                        value = cornerRadiusPx,
                        onValueChange = { cornerRadiusPx = it },
                        valueRange = 0f..48f,
                        enabled = !isExporting
                    )
                }
            } else {
                // PDF mode
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = "Page size",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            PdfPageSizing.entries.forEach { sizing ->
                                BatchExportChoiceChip(
                                    label = sizing.label,
                                    selected = pdfSizing == sizing,
                                    enabled = !isExporting,
                                    onClick = { pdfSizing = sizing }
                                )
                            }
                        }

                        if (pdfSizing != PdfPageSizing.FIT_IMAGE) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "Page margin",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = "${pdfMarginDp} pt",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            Slider(
                                value = pdfMarginDp.toFloat(),
                                onValueChange = { pdfMarginDp = it.roundToInt() },
                                valueRange = 0f..64f,
                                enabled = !isExporting
                            )
                        }
                    }
                }
            }

            if (isExporting) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val p = progress
                    Text(
                        text = if (p != null && p.total > 0) {
                            "Processing ${p.current} of ${p.total}…"
                        } else if (mode == BatchExportMode.COLLAGE) {
                            "Rendering high-res collage…"
                        } else {
                            "Building PDF…"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (p != null && p.total > 0) {
                        LinearProgressIndicator(
                            progress = { (p.current.toFloat() / p.total.toFloat()).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth(),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    } else {
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth(),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }

            if (errorMessage != null) {
                Text(
                    text = errorMessage ?: "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }

            if (lastResult != null) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Text(
                        text = lastResult?.summary.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }

            // Primary action row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                val primaryLabel = if (mode == BatchExportMode.COLLAGE) "Save Collage" else "Export PDF"
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier
                        .weight(1f)
                        .clickable(enabled = !isExporting && images.isNotEmpty()) {
                            GalleryBatchExportBgScope.launch {
                                isExporting = true
                                errorMessage = null
                                progress = null
                                val result = runCatching {
                                    if (mode == BatchExportMode.COLLAGE) {
                                        val maxItems = GalleryBatchExportHelper.maxImagesForLayout(collageLayout)
                                        val subset = images.take(maxItems)
                                        val options = StitchCollageOptions(
                                            layout = collageLayout,
                                            spacingPx = spacingPx.roundToInt(),
                                            cornerRadiusPx = cornerRadiusPx.roundToInt(),
                                            backgroundArgb = backdrop.argb,
                                            targetMaxEdgePx = 2048
                                        )
                                        withContext(Dispatchers.IO) {
                                            val decoded = mutableListOf<Bitmap>()
                                            try {
                                                subset.forEachIndexed { idx, item ->
                                                    progress = BatchEditProgress(idx + 1, subset.size, item.name)
                                                    val bmp = ImageStudioEngine.decodeBitmap(context, item.uri, maxEdgePx = 2048)
                                                    if (bmp != null) decoded.add(bmp)
                                                }
                                                val composed = ImageStudioEngine.composeStitchOrCollage(decoded, options)
                                                    ?: throw IllegalStateException("Could not compose collage from selected photos.")
                                                try {
                                                    ImageStudioEngine.saveBitmapToGallery(
                                                        context = context,
                                                        bitmap = composed,
                                                        baseName = GalleryBatchExportHelper.suggestedCollageBaseName(decoded.size),
                                                        format = OutputImageFormat.JPEG,
                                                        quality = 94,
                                                        preserveExif = false,
                                                        suffix = collageLayout.name.lowercase()
                                                    )
                                                } finally {
                                                    if (!composed.isRecycled) composed.recycle()
                                                }
                                            } finally {
                                                decoded.forEach { if (!it.isRecycled) it.recycle() }
                                            }
                                        }
                                    } else {
                                        ImageStudioEngine.exportImagesToPdf(
                                            context = context,
                                            items = images,
                                            pageSizing = pdfSizing,
                                            marginDp = pdfMarginDp,
                                            onProgress = { p -> progress = p }
                                        )
                                    }
                                }
                                isExporting = false
                                result
                                    .onSuccess { res ->
                                        lastResult = res
                                        onExportCompleted(res.summary)
                                    }
                                    .onFailure { err ->
                                        errorMessage = err.message ?: "Export failed."
                                    }
                            }
                        }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Download,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.surface,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.size(8.dp))
                        Text(
                            text = primaryLabel,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.surface
                        )
                    }
                }

                val savedUri = lastResult?.savedUris?.firstOrNull()
                if (!savedUri.isNullOrBlank()) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.clickable {
                            val mime = lastResult?.savedMimeType ?: if (mode == BatchExportMode.PDF) "application/pdf" else "image/jpeg"
                            val intent = Intent(Intent.ACTION_SEND).apply {
                                type = mime
                                putExtra(Intent.EXTRA_STREAM, Uri.parse(savedUri))
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            runCatching {
                                context.startActivity(Intent.createChooser(intent, "Share export"))
                            }
                        }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Share,
                                contentDescription = "Share export",
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "Share",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BatchExportPill(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = CircleShape,
        color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.surfaceContainerLow,
        border = if (selected) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier.clickable(enabled = enabled, onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 9.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (selected) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(16.dp)
            )
            Spacer(Modifier.size(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (selected) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun BatchExportChoiceChip(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Surface(
        shape = CircleShape,
        color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.surfaceContainerLow,
        border = if (selected) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.clickable(enabled = enabled, onClick = onClick)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = 13.dp, vertical = 7.dp)
        )
    }
}

private val GalleryBatchExportBgScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
