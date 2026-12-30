package com.amresalehin.emre.gallery.viewer

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.amresalehin.emre.ai.speech.SpeechLanguage
import com.amresalehin.emre.ai.speech.SpeechToTextEngine
import com.amresalehin.emre.ai.speech.SpeechToTextSettings
import com.amresalehin.emre.ai.speech.SpeechTranscriptRecord
import com.amresalehin.emre.ai.speech.SpeechTranscriptStore
import com.amresalehin.emre.core.catalog.MediaItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob

data class VideoTranscriptLine(
    val timestampLabel: String?,
    val timestampMs: Long?,
    val text: String
)

/**
 * Pure, JVM-testable helpers for parsing, matching, and formatting video transcripts
 * in the Gallery Viewer details drawer.
 */
object VideoTranscriptHelper {
    private val TIMESTAMP_LINE_REGEX = Regex("^\\[(\\d{1,2}:\\d{2}(?::\\d{2})?)\\]\\s*(.+)$")

    fun parseTimestampMillis(raw: String): Long? {
        val parts = raw.trim().split(':')
        if (parts.size !in 2..3) return null
        val nums = parts.map { it.toLongOrNull() ?: return null }
        return when (nums.size) {
            2 -> {
                val mins = nums[0]
                val secs = nums[1]
                if (mins < 0 || secs !in 0..59) null else (mins * 60L + secs) * 1_000L
            }
            3 -> {
                val hours = nums[0]
                val mins = nums[1]
                val secs = nums[2]
                if (hours < 0 || mins !in 0..59 || secs !in 0..59) null
                else (hours * 3600L + mins * 60L + secs) * 1_000L
            }
            else -> null
        }
    }

    fun parseTranscriptLines(rawText: String): List<VideoTranscriptLine> {
        val cleaned = rawText.trim()
        if (cleaned.isEmpty()) return emptyList()
        return cleaned.lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { line ->
                val match = TIMESTAMP_LINE_REGEX.matchEntire(line)
                if (match != null) {
                    val label = match.groupValues[1]
                    val ms = parseTimestampMillis(label)
                    val body = match.groupValues[2].trim()
                    if (ms != null && body.isNotEmpty()) {
                        VideoTranscriptLine(timestampLabel = label, timestampMs = ms, text = body)
                    } else {
                        VideoTranscriptLine(timestampLabel = null, timestampMs = null, text = line)
                    }
                } else {
                    VideoTranscriptLine(timestampLabel = null, timestampMs = null, text = line)
                }
            }
    }

    fun findMatchingTranscriptRecord(
        records: List<SpeechTranscriptRecord>,
        mediaUri: String,
        resolvedPath: String?
    ): SpeechTranscriptRecord? {
        val normalizedUri = mediaUri.trim()
        val normalizedPath = resolvedPath?.trim().orEmpty()
        return records.firstOrNull { rec ->
            val src = rec.sourcePath.trim()
            val audio = rec.audioPath.trim()
            (normalizedUri.isNotEmpty() && (src == normalizedUri || audio == normalizedUri)) ||
                (normalizedPath.isNotEmpty() && (src == normalizedPath || audio == normalizedPath))
        }
    }

    fun suggestedSrtFileName(videoName: String): String {
        val trimmed = videoName.trim()
        if (trimmed.isEmpty()) return "transcript.srt"
        val base = trimmed.substringBeforeLast('.', trimmed).trimEnd('.', ' ')
        return if (base.isEmpty()) "transcript.srt" else "$base.srt"
    }

    fun countWords(text: String): Int {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return 0
        var count = 0
        var inWord = false
        for (ch in trimmed) {
            if (ch.isWhitespace()) {
                inWord = false
            } else if (!inWord) {
                inWord = true
                count++
            }
        }
        return count
    }

    fun formatTranscriptMeta(
        engineUsed: String,
        languageIso: String,
        wordCount: Int
    ): String {
        val parts = mutableListOf<String>()
        if (engineUsed.isNotBlank()) parts += engineUsed.trim()
        if (languageIso.isNotBlank()) parts += languageIso.trim().uppercase(Locale.ROOT)
        if (wordCount > 0) {
            parts += if (wordCount == 1) "1 word" else "$wordCount words"
        }
        return parts.joinToString(" · ")
    }
}

private const val COLLAPSED_TRANSCRIPT_LINE_LIMIT = 6

@Composable
fun VideoTranscriptCard(
    item: MediaItem,
    onSeekVideo: ((Long) -> Unit)? = null,
    onCloseDrawer: (() -> Unit)? = null,
    onOpenAiSettings: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    if (!item.isVideo) return

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val allRecords by SpeechTranscriptStore.records.collectAsStateWithLifecycle()

    var resolvedLocalPath by remember(item.uri) { mutableStateOf<String?>(null) }
    var selectedLanguage by remember(item.uri) {
        mutableStateOf(
            runCatching { SpeechToTextSettings.current(context.applicationContext).language }
                .getOrDefault(SpeechLanguage.AUTO)
        )
    }
    var languageMenuExpanded by remember(item.uri) { mutableStateOf(false) }
    var isTranscribing by remember(item.uri) { mutableStateOf(false) }
    var errorMessage by remember(item.uri) { mutableStateOf<String?>(null) }
    var expanded by remember(item.uri) { mutableStateOf(false) }
    var copied by remember(item.uri) { mutableStateOf(false) }
    var transcriptionJob by remember(item.uri) { mutableStateOf<Job?>(null) }

    // Transcription runs on VideoTranscriptBgScope so navigating away never cancels it.

    LaunchedEffect(item.uri) {
        withContext(Dispatchers.IO) {
            SpeechTranscriptStore.load(context.applicationContext)
            resolvedLocalPath = resolveReadableLocalPath(context.applicationContext, item.uri)
        }
    }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1800)
            copied = false
        }
    }

    val record = remember(allRecords, item.uri, resolvedLocalPath) {
        VideoTranscriptHelper.findMatchingTranscriptRecord(
            records = allRecords,
            mediaUri = item.uri,
            resolvedPath = resolvedLocalPath
        )
    }

    val parsedLines = remember(record?.text) {
        VideoTranscriptHelper.parseTranscriptLines(record?.text.orEmpty())
    }
    val wordCount = remember(record?.text) {
        VideoTranscriptHelper.countWords(record?.text.orEmpty())
    }
    val durationSeconds = remember(item.durationMillis) {
        (item.durationMillis / 1_000L).toInt().coerceAtLeast(0)
    }

    val exportSrtLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/x-subrip")
    ) { uri ->
        val text = record?.text.orEmpty()
        if (uri == null || text.isBlank()) return@rememberLauncherForActivityResult
        scope.launch {
            val saved = withContext(Dispatchers.IO) {
                val srt = SpeechTranscriptStore.formatAsSrt(text, durationSeconds)
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(srt.toByteArray(Charsets.UTF_8))
                    } != null
                }.getOrDefault(false)
            }
            Toast.makeText(
                context,
                if (saved) "Exported subtitles (.srt)" else "Could not save .srt file",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    fun startTranscription() {
        if (isTranscribing) return
        val appCtx = context.applicationContext
        val targetUri = item.uri
        val title = item.name.substringBeforeLast('.', item.name).ifBlank { "Video Transcript" }
        val existingId = record?.id

        isTranscribing = true
        errorMessage = null
        transcriptionJob?.cancel()
        transcriptionJob = VideoTranscriptBgScope.launch {
            try {
                val outcome = withContext(Dispatchers.IO) {
                    val prepared = prepareVideoFileForTranscription(appCtx, targetUri)
                        ?: return@withContext null
                    val (file, isTemp) = prepared
                    try {
                        val res = SpeechToTextEngine.transcribeAudioFile(
                            context = appCtx,
                            file = file,
                            languageOverride = selectedLanguage
                        )
                        if (res.text.isNotBlank()) {
                            val sourceKey = resolvedLocalPath ?: targetUri
                            val saved = SpeechTranscriptStore.upsert(
                                appCtx,
                                SpeechTranscriptRecord(
                                    id = existingId ?: java.util.UUID.randomUUID().toString(),
                                    title = title,
                                    text = res.text.trim(),
                                    originalText = res.text.trim(),
                                    sourcePath = sourceKey,
                                    audioPath = resolvedLocalPath.orEmpty(),
                                    sourceKind = SpeechTranscriptRecord.SOURCE_IMPORTED,
                                    engineUsed = res.engineUsed,
                                    languageIso = selectedLanguage.isoCode,
                                    durationSeconds = durationSeconds
                                )
                            )
                            res to saved
                        } else {
                            res to null
                        }
                    } finally {
                        if (isTemp) runCatching { file.delete() }
                    }
                }

                when {
                    outcome == null -> {
                        errorMessage = "Could not open this video for audio transcription."
                    }
                    outcome.second != null -> {
                        errorMessage = null
                    }
                    else -> {
                        errorMessage = outcome.first.error ?: "No speech detected in this video."
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                errorMessage = e.message ?: "Transcription failed."
            } finally {
                isTranscribing = false
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("viewer_video_transcript_card"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Section header
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Transcript",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                // Language selector pill
                Box {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable(enabled = !isTranscribing) { languageMenuExpanded = true }
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 10.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = selectedLanguage.label,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Icon(
                                imageVector = Icons.Outlined.ArrowDropDown,
                                contentDescription = "Select speech language",
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }

                    DropdownMenu(
                        expanded = languageMenuExpanded,
                        onDismissRequest = { languageMenuExpanded = false }
                    ) {
                        SpeechLanguage.entries.forEach { lang ->
                            DropdownMenuItem(
                                text = { Text(lang.label) },
                                onClick = {
                                    selectedLanguage = lang
                                    languageMenuExpanded = false
                                }
                            )
                        }
                    }
                }

                if (record != null && !isTranscribing) {
                    IconButton(
                        onClick = { startTranscription() },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Refresh,
                            contentDescription = "Re-transcribe video",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                if (parsedLines.size > COLLAPSED_TRANSCRIPT_LINE_LIMIT) {
                    IconButton(
                        onClick = { expanded = !expanded },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = if (expanded) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown,
                            contentDescription = if (expanded) "Collapse transcript" else "Expand transcript",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }

        DetailCard {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                when {
                    isTranscribing -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "Transcribing audio…",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            TextButton(
                                onClick = {
                                    transcriptionJob?.cancel()
                                    transcriptionJob = null
                                    isTranscribing = false
                                }
                            ) {
                                Text("Cancel")
                            }
                        }
                    }

                    record == null || record.text.isBlank() -> {
                        Text(
                            text = errorMessage ?: "Extract spoken audio into a searchable, timestamped transcript.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TranscriptActionPill(
                                label = if (errorMessage != null) "Retry" else "Transcribe",
                                icon = Icons.Outlined.Description,
                                filled = true,
                                modifier = Modifier.testTag("viewer_video_transcribe_button"),
                                onClick = { startTranscription() }
                            )
                            if (errorMessage != null && onOpenAiSettings != null) {
                                TranscriptActionPill(
                                    label = "Speech settings",
                                    icon = null,
                                    filled = false,
                                    onClick = onOpenAiSettings
                                )
                            }
                        }
                    }

                    else -> {
                        val metaLine = VideoTranscriptHelper.formatTranscriptMeta(
                            engineUsed = record.engineUsed,
                            languageIso = record.languageIso,
                            wordCount = wordCount
                        )
                        if (metaLine.isNotBlank()) {
                            Text(
                                text = metaLine,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        if (errorMessage != null) {
                            Text(
                                text = errorMessage!!,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        val visibleLines = if (expanded || parsedLines.size <= COLLAPSED_TRANSCRIPT_LINE_LIMIT) {
                            parsedLines
                        } else {
                            parsedLines.take(COLLAPSED_TRANSCRIPT_LINE_LIMIT)
                        }

                        SelectionContainer {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                visibleLines.forEach { line ->
                                    if (line.timestampLabel != null && line.timestampMs != null) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(10.dp))
                                                .clickable(enabled = onSeekVideo != null) {
                                                    onSeekVideo?.invoke(line.timestampMs)
                                                    onCloseDrawer?.invoke()
                                                }
                                                .padding(vertical = 2.dp),
                                            verticalAlignment = Alignment.Top,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Surface(
                                                shape = CircleShape,
                                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                                contentColor = MaterialTheme.colorScheme.onSurface,
                                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                                            ) {
                                                Text(
                                                    text = line.timestampLabel,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontFamily = FontFamily.Monospace,
                                                    fontWeight = FontWeight.Medium,
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                                )
                                            }
                                            Text(
                                                text = line.text,
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                    } else {
                                        Text(
                                            text = line.text,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                }
                            }
                        }

                        if (parsedLines.size > COLLAPSED_TRANSCRIPT_LINE_LIMIT) {
                            TextButton(
                                onClick = { expanded = !expanded },
                                modifier = Modifier.align(Alignment.Start)
                            ) {
                                Text(
                                    text = if (expanded) "Show less" else "Show all ${parsedLines.size} lines",
                                    style = MaterialTheme.typography.labelMedium
                                )
                            }
                        }

                        HorizontalDivider(
                            thickness = 1.dp,
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                        )

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TranscriptActionPill(
                                label = if (copied) "Copied" else "Copy",
                                icon = if (copied) Icons.Outlined.Check else Icons.Outlined.ContentCopy,
                                filled = true,
                                onClick = {
                                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    clipboard?.setPrimaryClip(ClipData.newPlainText(item.name, record.text))
                                    copied = true
                                    Toast.makeText(context, "Transcript copied", Toast.LENGTH_SHORT).show()
                                }
                            )
                            TranscriptActionPill(
                                label = "Export .srt",
                                icon = Icons.Default.Download,
                                filled = false,
                                onClick = {
                                    exportSrtLauncher.launch(VideoTranscriptHelper.suggestedSrtFileName(item.name))
                                }
                            )
                            TranscriptActionPill(
                                label = "Save to Vault",
                                icon = Icons.Outlined.Description,
                                filled = false,
                                onClick = {
                                    scope.launch {
                                        val savedFile = withContext(Dispatchers.IO) {
                                            SpeechTranscriptStore.exportToVaultNote(context.applicationContext, record)
                                        }
                                        Toast.makeText(
                                            context,
                                            if (savedFile != null) "Saved note: ${savedFile.name}" else "Could not export to Vault",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                }
                            )
                            TranscriptActionPill(
                                label = "Share",
                                icon = Icons.Outlined.Share,
                                filled = false,
                                onClick = {
                                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(Intent.EXTRA_SUBJECT, item.name)
                                        putExtra(Intent.EXTRA_TEXT, record.text)
                                    }
                                    runCatching {
                                        context.startActivity(Intent.createChooser(shareIntent, "Share transcript"))
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TranscriptActionPill(
    label: String,
    icon: ImageVector?,
    filled: Boolean,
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
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(15.dp)
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

private fun resolveReadableLocalPath(context: Context, uriString: String): String? {
    val parsed = runCatching { Uri.parse(uriString) }.getOrNull() ?: return null
    if (parsed.scheme.equals("file", ignoreCase = true)) {
        val path = parsed.path ?: return null
        val file = File(path)
        return if (file.exists() && file.isFile && file.canRead()) file.absolutePath else null
    }
    return runCatching {
        context.contentResolver.query(
            parsed,
            arrayOf(MediaStore.MediaColumns.DATA),
            null,
            null,
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val col = cursor.getColumnIndex(MediaStore.MediaColumns.DATA)
                if (col >= 0) {
                    val path = cursor.getString(col)
                    if (!path.isNullOrBlank()) {
                        val file = File(path)
                        if (file.exists() && file.isFile && file.canRead()) file.absolutePath else null
                    } else null
                } else null
            } else null
        }
    }.getOrNull()
}

private fun prepareVideoFileForTranscription(context: Context, uriString: String): Pair<File, Boolean>? {
    val directPath = resolveReadableLocalPath(context, uriString)
    if (directPath != null) {
        return File(directPath) to false
    }
    val parsed = runCatching { Uri.parse(uriString) }.getOrNull() ?: return null
    val tmpFile = File(context.cacheDir, "viewer_stt_${uriString.hashCode()}_${System.nanoTime()}.mp4")
    return runCatching {
        context.contentResolver.openInputStream(parsed)?.use { input ->
            tmpFile.outputStream().use { output ->
                input.copyTo(output)
            }
        } ?: return null
        if (tmpFile.exists() && tmpFile.length() > 0L) tmpFile to true else null
    }.getOrElse {
        runCatching { if (tmpFile.exists()) tmpFile.delete() }
        null
    }
}

private val VideoTranscriptBgScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
