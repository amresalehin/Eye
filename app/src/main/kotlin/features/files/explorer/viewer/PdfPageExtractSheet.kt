package com.amresalehin.emre.files.explorer

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.outlined.Close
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.amresalehin.emre.imagestudio.BatchEditProgress
import com.amresalehin.emre.imagestudio.ImageStudioEngine
import com.amresalehin.emre.imagestudio.OutputImageFormat
import com.amresalehin.emre.imagestudio.PdfExtractOptions
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Pure helper utilities for PDF page-to-gallery extraction in File Explorer & DocViewer.
 */
object PdfPageExtractHelper {

    fun isPdfEntry(entry: FileEntry): Boolean {
        if (entry.isDirectory) return false
        val ext = entry.extension
            .ifBlank { if (entry.name.contains('.')) entry.name.substringAfterLast('.') else "" }
            .trim()
            .lowercase(Locale.ROOT)
        return ext == "pdf" || entry.mimeType.equals("application/pdf", ignoreCase = true)
    }

    fun suggestedBaseName(fileName: String): String {
        val raw = fileName.substringBeforeLast('.', fileName).trim()
        val sanitized = raw.replace(Regex("[^a-zA-Z0-9._\\- ]+"), "_").trim()
        return sanitized.ifBlank { "pdf_page" }
    }

    fun availableScaleOptions(): List<Pair<Float, String>> = listOf(
        1f to "1×",
        1.5f to "1.5×",
        2f to "2×",
        3f to "3×"
    )

    fun formatPageCountLabel(pageCount: Int): String = when {
        pageCount <= 0 -> "PDF document"
        pageCount == 1 -> "1 page"
        else -> "$pageCount pages"
    }
}

/**
 * Monochrome bottom sheet to extract all pages of a PDF as high-resolution images
 * into the Gallery via [ImageStudioEngine.extractPdfPagesToGallery].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PdfPageExtractBottomSheet(
    entry: FileEntry,
    onDismiss: () -> Unit,
    onShowMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val pdfUri = remember(entry.path) {
        DocumentViewerBridge.resolveDocumentUri(context, entry) ?: Uri.fromFile(File(entry.path))
    }

    var previewBitmap by remember(entry.path) { mutableStateOf<Bitmap?>(null) }
    var pageCount by remember(entry.path) { mutableIntStateOf(0) }
    var loadingPreview by remember(entry.path) { mutableStateOf(true) }

    var selectedFormat by remember(entry.path) { mutableStateOf(OutputImageFormat.PNG) }
    var selectedScale by remember(entry.path) { mutableFloatStateOf(2f) }
    var quality by remember(entry.path) { mutableIntStateOf(92) }

    var isExtracting by remember(entry.path) { mutableStateOf(false) }
    var progress by remember(entry.path) { mutableStateOf<BatchEditProgress?>(null) }
    var summary by remember(entry.path) { mutableStateOf<String?>(null) }
    var errorMessage by remember(entry.path) { mutableStateOf<String?>(null) }

    DisposableEffect(entry.path) {
        onDispose {
            previewBitmap?.let { bmp ->
                if (!bmp.isRecycled) bmp.recycle()
            }
            previewBitmap = null
        }
    }

    LaunchedEffect(entry.path) {
        loadingPreview = true
        val res = runCatching {
            ImageStudioEngine.renderPdfPreviewPage(
                context = context,
                pdfUri = pdfUri,
                pageIndex = 0,
                maxEdgePx = 640
            )
        }
        res.onSuccess { (bmp, count) ->
            val old = previewBitmap
            previewBitmap = bmp
            pageCount = count
            if (old != null && old !== bmp && !old.isRecycled) old.recycle()
        }.onFailure { err ->
            errorMessage = err.message ?: "Unable to preview this PDF."
        }
        loadingPreview = false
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
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp)
                .testTag("pdf_page_extract_sheet"),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Extract PDF pages",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "${entry.name} · ${PdfPageExtractHelper.formatPageCountLabel(pageCount)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.basicMarquee()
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

            // Page 1 preview
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 130.dp, max = 190.dp),
                shape = RoundedCornerShape(16.dp),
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
                    when {
                        bmp != null && !bmp.isRecycled -> Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = "First page preview",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .heightIn(max = 170.dp)
                                .clip(RoundedCornerShape(10.dp))
                        )
                        loadingPreview -> CircularProgressIndicator(
                            modifier = Modifier.size(24.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        else -> Text(
                            text = "Preview unavailable",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Output format selector
            Text(
                text = "Format",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            CenteredScrollablePillRow(spacing = 8.dp) {
                OutputImageFormat.entries.forEach { fmt ->
                    val selected = fmt == selectedFormat
                    PdfExtractPill(
                        label = fmt.label,
                        selected = selected,
                        enabled = !isExtracting,
                        onClick = { selectedFormat = fmt }
                    )
                }
            }

            // Resolution scale selector
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Resolution",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PdfPageExtractHelper.availableScaleOptions().forEach { (scale, label) ->
                        PdfExtractPill(
                            label = label,
                            selected = selectedScale == scale,
                            enabled = !isExtracting,
                            onClick = { selectedScale = scale }
                        )
                    }
                }
            }

            if (selectedFormat.supportsQuality) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Quality",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "$quality%",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    Slider(
                        value = quality.toFloat(),
                        onValueChange = { quality = it.roundToInt() },
                        valueRange = 60f..100f,
                        enabled = !isExtracting
                    )
                }
            }

            if (isExtracting) {
                val p = progress
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = if (p != null && p.total > 0) {
                            "Extracting page ${p.completed} of ${p.total}…"
                        } else {
                            "Extracting pages…"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (p != null && p.total > 0) {
                        LinearProgressIndicator(
                            progress = { (p.completed.toFloat() / p.total.toFloat()).coerceIn(0f, 1f) },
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

            if (summary != null) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Text(
                        text = summary ?: "",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }

            // Primary action button
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = !isExtracting) {
                        scope.launch {
                            isExtracting = true
                            errorMessage = null
                            summary = null
                            progress = null
                            val outcome = runCatching {
                                ImageStudioEngine.extractPdfPagesToGallery(
                                    context = context,
                                    pdfUri = pdfUri,
                                    baseName = PdfPageExtractHelper.suggestedBaseName(entry.name),
                                    options = PdfExtractOptions(
                                        scaleFactor = selectedScale,
                                        format = selectedFormat,
                                        quality = quality
                                    ),
                                    onProgress = { p -> progress = p }
                                )
                            }
                            isExtracting = false
                            outcome
                                .onSuccess { res ->
                                    summary = res.summary
                                    onShowMessage(res.summary)
                                }
                                .onFailure { err ->
                                    errorMessage = err.message ?: "Could not extract PDF pages."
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
                        text = if (pageCount > 0) "Extract $pageCount ${if (pageCount == 1) "page" else "pages"} to Gallery" else "Extract pages to Gallery",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.surface
                    )
                }
            }
        }
    }
}

@Composable
private fun PdfExtractPill(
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
