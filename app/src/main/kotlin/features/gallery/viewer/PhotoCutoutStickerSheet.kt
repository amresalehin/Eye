package com.amresalehin.emre.gallery.viewer

import android.graphics.Bitmap
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.amresalehin.emre.core.catalog.MediaItem
import com.amresalehin.emre.video.CutoutStickerComposer
import com.amresalehin.emre.video.CutoutStickerOptions
import com.amresalehin.emre.video.StickerExportFormat
import com.amresalehin.emre.video.VideoEditorEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Monochrome bottom sheet for creating die-cut transparent stickers from any photo
 * or current video frame using Emre's on-device ONNX cutout engine.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhotoCutoutStickerBottomSheet(
    item: MediaItem,
    videoPositionMs: Long = 0L,
    onDismiss: () -> Unit,
    onShowMessage: ((String) -> Unit)? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var whiteOutline by remember(item.uri) { mutableStateOf(true) }
    var exportFormat by remember(item.uri) { mutableStateOf(StickerExportFormat.PNG) }
    var runNonce by remember(item.uri) { mutableIntStateOf(0) }

    var isRunning by remember(item.uri) { mutableStateOf(true) }
    var statusText by remember(item.uri) { mutableStateOf("Isolating subject…") }
    var errorMessage by remember(item.uri) { mutableStateOf<String?>(null) }
    var rawCutout by remember(item.uri) { mutableStateOf<Bitmap?>(null) }
    var composedPreview by remember(item.uri) { mutableStateOf<Bitmap?>(null) }
    var isSaving by remember(item.uri) { mutableStateOf(false) }

    DisposableEffect(item.uri) {
        onDispose {
            rawCutout?.let { if (!it.isRecycled) it.recycle() }
            rawCutout = null
            composedPreview?.let { if (!it.isRecycled) it.recycle() }
            composedPreview = null
        }
    }

    LaunchedEffect(item.uri, videoPositionMs, runNonce) {
        isRunning = true
        errorMessage = null
        statusText = "Isolating subject…"
        val outcome = runCatching {
            val uri = Uri.parse(item.uri)
            if (item.isVideo) {
                VideoEditorEngine.generateAiCutoutBitmap(
                    context = context.applicationContext,
                    uri = uri,
                    positionMs = videoPositionMs,
                    onStatus = { statusText = it }
                )
            } else {
                CutoutStickerComposer.generatePhotoCutoutBitmap(
                    context = context.applicationContext,
                    photoUri = uri,
                    onStatus = { statusText = it }
                )
            }
        }
        outcome
            .onSuccess { bmp ->
                rawCutout?.let { if (!it.isRecycled) it.recycle() }
                rawCutout = bmp
                errorMessage = null
            }
            .onFailure { err ->
                errorMessage = err.message ?: "Could not create subject cutout."
            }
        isRunning = false
    }

    LaunchedEffect(rawCutout, whiteOutline, exportFormat) {
        val src = rawCutout ?: return@LaunchedEffect
        if (src.isRecycled) return@LaunchedEffect
        val next = withContext(Dispatchers.Default) {
            runCatching {
                CutoutStickerComposer.composeSticker(
                    cutout = src,
                    options = CutoutStickerOptions(
                        trimToSubject = true,
                        whiteOutline = whiteOutline,
                        format = exportFormat
                    )
                )
            }.getOrNull()
        }
        if (next != null) {
            composedPreview?.let { if (!it.isRecycled) it.recycle() }
            composedPreview = next
        }
    }

    fun notify(msg: String) {
        if (onShowMessage != null) onShowMessage(msg)
        else Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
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
                .testTag("viewer_cutout_sticker_sheet"),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Cutout Sticker",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = item.name,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.basicMarquee()
                    )
                }
                IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Outlined.Close, contentDescription = "Close", modifier = Modifier.size(20.dp))
                }
            }

            // Checkerboard preview box
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1.15f)
            ) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    StickerCheckerboard(modifier = Modifier.fillMaxSize())
                    when {
                        isRunning -> {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.padding(24.dp)
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(26.dp),
                                    strokeWidth = 2.5.dp,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = statusText,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                        errorMessage != null -> {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.padding(24.dp)
                            ) {
                                Text(
                                    text = errorMessage!!,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center
                                )
                                StickerPillButton(
                                    label = "Retry",
                                    icon = Icons.Outlined.Refresh,
                                    filled = true,
                                    enabled = true,
                                    onClick = { runNonce++ }
                                )
                            }
                        }
                        else -> {
                            val bmp = composedPreview ?: rawCutout
                            if (bmp != null && !bmp.isRecycled) {
                                Image(
                                    bitmap = bmp.asImageBitmap(),
                                    contentDescription = "Sticker cutout preview",
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(16.dp)
                                )
                            }
                        }
                    }
                }
            }

            if (!isRunning && errorMessage == null && (composedPreview != null || rawCutout != null)) {
                // Style & format pills
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    StickerPillButton(
                        label = "White border",
                        icon = if (whiteOutline) Icons.Outlined.Check else null,
                        filled = whiteOutline,
                        enabled = !isSaving,
                        onClick = { whiteOutline = !whiteOutline }
                    )
                    StickerExportFormat.entries.forEach { fmt ->
                        StickerPillButton(
                            label = fmt.label,
                            icon = null,
                            filled = exportFormat == fmt,
                            enabled = !isSaving,
                            onClick = { exportFormat = fmt }
                        )
                    }
                }

                Spacer(modifier = Modifier.height(2.dp))

                // Save & Share actions
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    StickerPillButton(
                        label = if (isSaving) "Saving…" else "Save Sticker",
                        icon = Icons.Default.Download,
                        filled = true,
                        enabled = !isSaving,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("viewer_cutout_save_sticker_button"),
                        onClick = {
                            val bmp = composedPreview ?: rawCutout ?: return@StickerPillButton
                            if (bmp.isRecycled || isSaving) return@StickerPillButton
                            isSaving = true
                            scope.launch {
                                runCatching {
                                    CutoutStickerComposer.saveStickerToGallery(
                                        context = context.applicationContext,
                                        sticker = bmp,
                                        format = exportFormat,
                                        baseName = item.name
                                    )
                                }.onSuccess { saved ->
                                    notify("Saved sticker: ${saved.displayName}")
                                    onDismiss()
                                }.onFailure { err ->
                                    notify(err.message ?: "Could not save sticker")
                                }
                                isSaving = false
                            }
                        }
                    )
                    StickerPillButton(
                        label = "Share",
                        icon = Icons.Outlined.Share,
                        filled = false,
                        enabled = !isSaving,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("viewer_cutout_share_sticker_button"),
                        onClick = {
                            val bmp = composedPreview ?: rawCutout ?: return@StickerPillButton
                            if (bmp.isRecycled || isSaving) return@StickerPillButton
                            isSaving = true
                            scope.launch {
                                val ok = CutoutStickerComposer.shareSticker(
                                    context = context,
                                    sticker = bmp,
                                    format = exportFormat,
                                    baseName = item.name
                                )
                                if (!ok) notify("Could not share sticker")
                                isSaving = false
                            }
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun StickerCheckerboard(modifier: Modifier = Modifier) {
    val light = MaterialTheme.colorScheme.surfaceContainerLow
    val dark = MaterialTheme.colorScheme.surfaceContainerHigh
    Canvas(modifier = modifier) {
        val cell = 14.dp.toPx()
        val cols = (size.width / cell).toInt() + 1
        val rows = (size.height / cell).toInt() + 1
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                drawRect(
                    color = if ((r + c) % 2 == 0) light else dark,
                    topLeft = Offset(c * cell, r * cell),
                    size = Size(cell, cell)
                )
            }
        }
    }
}

@Composable
private fun StickerPillButton(
    label: String,
    icon: ImageVector?,
    filled: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        shape = CircleShape,
        color = if (filled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = if (filled) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onSurface,
        border = if (filled) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier
            .clip(CircleShape)
            .clickable(enabled = enabled, onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.size(6.dp))
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
