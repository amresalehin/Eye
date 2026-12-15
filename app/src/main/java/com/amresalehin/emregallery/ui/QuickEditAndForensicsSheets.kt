package com.amresalehin.emregallery.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Environment
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.amresalehin.emregallery.asr.MediaTranscript
import com.amresalehin.emregallery.asr.TranscriptStore
import com.amresalehin.emregallery.asr.WhisperOnnxAsrEngine
import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.editor.MediaEditEngine
import com.amresalehin.emregallery.editor.NonDestructiveEditRecipe
import com.amresalehin.emregallery.metadata.MediaForensicsEngine
import com.amresalehin.emregallery.metadata.MediaForensicsReport
import kotlinx.coroutines.launch
import java.io.File

/**
 * Non-Destructive Photo & Video Quick-Edit Modal Sheet.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickEditSheet(
    item: MediaItem,
    onDismiss: () -> Unit,
    onExported: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var recipe by remember(item.uri) { mutableStateOf(MediaEditEngine.loadRecipe(context, item.uri)) }
    var isWorking by remember { mutableStateOf(false) }

    val durationMs = item.durationMillis.coerceAtLeast(1_000L)
    var trimStartFrac by remember(item.uri) { mutableFloatStateOf(0f) }
    var trimEndFrac by remember(item.uri) { mutableFloatStateOf(1f) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.Edit, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text(
                    if (item.isVideo) "Lossless Video Quick-Trim" else "Non-Destructive Photo Quick-Edit",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }

            if (item.isVideo) {
                val startMs = (trimStartFrac * durationMs).toLong()
                val endMs = (trimEndFrac * durationMs).toLong().coerceAtLeast(startMs + 500L)
                Text(
                    "Range: ${MediaTranscript.formatTimestampShort(startMs)} → ${MediaTranscript.formatTimestampShort(endMs)} (lossless keyframe remux)",
                    style = MaterialTheme.typography.bodySmall
                )
                Text("Start", style = MaterialTheme.typography.labelSmall)
                Slider(value = trimStartFrac, onValueChange = { trimStartFrac = it.coerceAtMost(trimEndFrac - 0.05f) })
                Text("End", style = MaterialTheme.typography.labelSmall)
                Slider(value = trimEndFrac, onValueChange = { trimEndFrac = it.coerceAtLeast(trimStartFrac + 0.05f) })

                Button(
                    enabled = !isWorking,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        isWorking = true
                        scope.launch {
                            val res = MediaEditEngine.trimVideoLossless(context, item.uri, item.name, startMs, endMs)
                            isWorking = false
                            if (res.isSuccess) {
                                Toast.makeText(context, "Saved trimmed clip: ${res.getOrNull()?.name}", Toast.LENGTH_LONG).show()
                                onExported()
                                onDismiss()
                            } else {
                                Toast.makeText(context, "Trim failed: ${res.exceptionOrNull()?.message}", Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                ) {
                    Text(if (isWorking) "Trimming…" else "Export Lossless MP4 Clip")
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = { recipe = recipe.copy(rotationDegrees = (recipe.rotationDegrees + 90) % 360) }) {
                        Icon(Icons.Default.ScreenRotation, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Rotate (${recipe.rotationDegrees}°)")
                    }
                    FilledTonalButton(onClick = { recipe = recipe.copy(flipHorizontal = !recipe.flipHorizontal) }) {
                        Text(if (recipe.flipHorizontal) "Flipped" else "Flip H")
                    }
                    TextButton(onClick = { recipe = NonDestructiveEditRecipe(mediaUri = item.uri) }) {
                        Text("Reset")
                    }
                }

                Text("Brightness (${recipe.brightness.toInt()})", style = MaterialTheme.typography.labelSmall)
                Slider(value = recipe.brightness, onValueChange = { recipe = recipe.copy(brightness = it) }, valueRange = -80f..80f)

                Text("Contrast (${"%.2f".format(recipe.contrast)}x)", style = MaterialTheme.typography.labelSmall)
                Slider(value = recipe.contrast, onValueChange = { recipe = recipe.copy(contrast = it) }, valueRange = 0.5f..1.8f)

                Text("Saturation (${"%.2f".format(recipe.saturation)}x)", style = MaterialTheme.typography.labelSmall)
                Slider(value = recipe.saturation, onValueChange = { recipe = recipe.copy(saturation = it) }, valueRange = 0f..2.0f)

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        modifier = Modifier.weight(1f),
                        onClick = {
                            MediaEditEngine.saveRecipe(context, recipe)
                            Toast.makeText(context, "Saved non-destructive recipe", Toast.LENGTH_SHORT).show()
                            onDismiss()
                        }
                    ) { Text("Save Recipe") }

                    Button(
                        enabled = !isWorking,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            isWorking = true
                            scope.launch {
                                val res = MediaEditEngine.exportEditedPhoto(context, item.uri, item.name, recipe)
                                isWorking = false
                                if (res.isSuccess) {
                                    Toast.makeText(context, "Exported edited copy to EmreGalleryEdits", Toast.LENGTH_LONG).show()
                                    onExported()
                                    onDismiss()
                                } else {
                                    Toast.makeText(context, "Export failed: ${res.exceptionOrNull()?.message}", Toast.LENGTH_LONG).show()
                                }
                            }
                        }
                    ) { Text(if (isWorking) "Saving…" else "Export Copy") }
                }
            }
        }
    }
}

/**
 * Media Forensics & AI-Provenance Inspector Modal Sheet (ELA Heatmap, AI PNG Chunks, SHA-256 Ledger).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MediaForensicsSheet(
    item: MediaItem,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var report by remember(item.uri) { mutableStateOf<MediaForensicsReport?>(null) }

    LaunchedEffect(item.uri) {
        report = MediaForensicsEngine.analyze(context, item)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.Shield, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text("Forensics & AI Provenance", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }

            val rep = report
            if (rep == null) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text("Running SHA-256, PNG chunk & ELA analysis…", style = MaterialTheme.typography.bodySmall)
                }
            } else {
                LazyColumn(
                    modifier = Modifier.heightIn(max = 460.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    item {
                        Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("Integrity Ledger", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                                Text(rep.integrityStatus, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                                Text(rep.sha256, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall)
                                TextButton(
                                    onClick = {
                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        cm.setPrimaryClip(ClipData.newPlainText("SHA-256", rep.sha256))
                                        Toast.makeText(context, "Copied SHA-256 hash", Toast.LENGTH_SHORT).show()
                                    }
                                ) { Text("Copy SHA-256") }
                            }
                        }
                    }

                    rep.aiGeneration?.let { ai ->
                        item {
                            Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f), modifier = Modifier.fillMaxWidth()) {
                                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text("AI Generation Recipe · ${ai.tool}", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                                    if (ai.prompt.isNotBlank()) Text("Prompt: ${ai.prompt}", style = MaterialTheme.typography.bodySmall)
                                    if (ai.negativePrompt.isNotBlank()) Text("Negative: ${ai.negativePrompt}", style = MaterialTheme.typography.labelSmall)
                                    val metaSummary = listOfNotNull(
                                        ai.model.takeIf { it.isNotBlank() }?.let { "Model: $it" },
                                        ai.sampler.takeIf { it.isNotBlank() }?.let { "Sampler: $it" },
                                        ai.steps.takeIf { it.isNotBlank() }?.let { "Steps: $it" },
                                        ai.seed.takeIf { it.isNotBlank() }?.let { "Seed: $it" }
                                    ).joinToString(" · ")
                                    if (metaSummary.isNotBlank()) Text(metaSummary, style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }

                    rep.elaHeatmap?.let { bmp ->
                        item {
                            Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
                                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text("Error Level Analysis (ELA · Q90)", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                                    Text(
                                        "${rep.elaSuspicionLevel} (mean Δ ${"%.2f".format(rep.elaMeanDiff)}, peak ${rep.elaMaxDiff})",
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                    Image(
                                        bitmap = bmp.asImageBitmap(),
                                        contentDescription = "ELA Heatmap",
                                        contentScale = ContentScale.Fit,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(200.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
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

/**
 * Video Speech-to-Text Transcript & Subtitles Sheet (Whisper ONNX + .srt/.vtt export).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VideoTranscriptSheet(
    item: MediaItem,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var transcript by remember(item.uri) { mutableStateOf(TranscriptStore.getInstance(context).getTranscript(item.uri)) }
    var progressMsg by remember { mutableStateOf<String?>(null) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.ClosedCaption, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text("Speech Transcript & Subtitles", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }

            if (progressMsg != null) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text(progressMsg.orEmpty(), style = MaterialTheme.typography.bodySmall)
                }
            }

            val tr = transcript
            if (tr == null) {
                Text(
                    "No transcript indexed for this video yet. Run on-device Whisper ASR or import an adjacent .srt/.vtt file.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                LazyColumn(
                    modifier = Modifier.heightIn(max = 280.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (tr.segments.isNotEmpty()) {
                        items(tr.segments) { seg ->
                            Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
                                Row(modifier = Modifier.padding(10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(
                                        MediaTranscript.formatTimestampShort(seg.startMs),
                                        fontFamily = FontFamily.Monospace,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Text(seg.text, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    } else {
                        item { Text(tr.fullText, style = MaterialTheme.typography.bodySmall) }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("Transcript", tr.fullText))
                            Toast.makeText(context, "Copied transcript", Toast.LENGTH_SHORT).show()
                        }
                    ) { Text("Copy Text") }

                    OutlinedButton(
                        onClick = {
                            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS), "EmreSubtitles").apply { mkdirs() }
                            val base = item.name.substringBeforeLast('.', "video")
                            val srtFile = File(dir, "$base.srt")
                            runCatching { srtFile.writeText(tr.toSrt()) }
                            Toast.makeText(context, "Exported ${srtFile.name} to Documents/EmreSubtitles", Toast.LENGTH_LONG).show()
                        }
                    ) { Text("Export .SRT") }
                }
            }

            Button(
                enabled = progressMsg == null,
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    progressMsg = "Starting transcription…"
                    scope.launch {
                        val res = WhisperOnnxAsrEngine.transcribeMedia(context, item) { _, msg ->
                            progressMsg = msg
                        }
                        progressMsg = null
                        if (res.isSuccess) {
                            transcript = res.getOrNull()
                            Toast.makeText(context, "Transcript indexed", Toast.LENGTH_SHORT).show()
                        } else {
                            Toast.makeText(context, res.exceptionOrNull()?.message ?: "Transcription failed", Toast.LENGTH_LONG).show()
                        }
                    }
                }
            ) {
                Text(if (tr == null) "Transcribe On-Device" else "Re-Transcribe")
            }
        }
    }
}
