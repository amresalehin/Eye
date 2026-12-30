package com.amresalehin.emre.files.explorer

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.amresalehin.emre.ai.speech.SpeechLanguage
import com.amresalehin.emre.ai.speech.SpeechToTextEngine
import com.amresalehin.emre.ai.speech.SpeechToTextSettings
import com.amresalehin.emre.ai.speech.SpeechTranscriptRecord
import com.amresalehin.emre.ai.speech.SpeechTranscriptStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob

data class TimestampedAudioLine(
    val timestampLabel: String?,
    val timestampMs: Long?,
    val text: String
)

/**
 * Pure helper utilities for offline audio / voice memo transcription in File Explorer & DocViewer.
 */
object AudioTranscriptionHelper {

    private val TIMESTAMP_LINE_REGEX = Regex("^\\[(\\d{1,2}:\\d{2}(?::\\d{2})?)\\]\\s*(.+)$")

    fun isTranscribableAudio(entry: FileEntry): Boolean {
        if (entry.isDirectory) return false
        if (entry.category == FileCategory.AUDIO) return true
        return isTranscribableAudioFile(
            fileName = entry.name,
            extension = entry.extension,
            mimeType = entry.mimeType
        )
    }

    fun isTranscribableAudioFile(
        fileName: String,
        extension: String = "",
        mimeType: String = ""
    ): Boolean {
        val ext = extension
            .ifBlank { if (fileName.contains('.')) fileName.substringAfterLast('.') else "" }
            .trim()
            .lowercase(Locale.ROOT)
        if (ext in SpeechToTextEngine.SUPPORTED_AUDIO_EXTENSIONS) return true
        if (mimeType.trim().lowercase(Locale.ROOT).startsWith("audio/")) return true
        return false
    }

    fun findCachedTranscript(
        records: List<SpeechTranscriptRecord>,
        filePath: String
    ): SpeechTranscriptRecord? {
        val normalized = normalizePath(filePath)
        if (normalized.isEmpty()) return null
        return records.firstOrNull { rec ->
            rec.text.isNotBlank() && (
                normalizePath(rec.sourcePath) == normalized ||
                    normalizePath(rec.audioPath) == normalized
                )
        }
    }

    fun parseTimestampedLines(rawText: String): List<TimestampedAudioLine> {
        val cleaned = rawText.trim()
        if (cleaned.isEmpty()) return emptyList()
        return cleaned.lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { line ->
                val match = TIMESTAMP_LINE_REGEX.matchEntire(line)
                if (match != null) {
                    val label = match.groupValues[1]
                    val ms = parseTimestampToMs(label)
                    TimestampedAudioLine(
                        timestampLabel = label,
                        timestampMs = ms,
                        text = match.groupValues[2].trim()
                    )
                } else {
                    TimestampedAudioLine(
                        timestampLabel = null,
                        timestampMs = null,
                        text = line
                    )
                }
            }
    }

    fun parseTimestampToMs(raw: String): Long? {
        val parts = raw.trim().split(':').mapNotNull { it.toLongOrNull() }
        return when (parts.size) {
            2 -> (parts[0] * 60L + parts[1]) * 1_000L
            3 -> (parts[0] * 3_600L + parts[1] * 60L + parts[2]) * 1_000L
            else -> null
        }
    }

    fun countWords(text: String): Int =
        text.trim().split(Regex("\\s+")).count { it.isNotBlank() }

    fun formatTranscriptSummary(
        text: String,
        engineUsed: String,
        fromCache: Boolean
    ): String {
        val words = countWords(text)
        val wordLabel = if (words == 1) "1 word" else "$words words"
        return buildList {
            add(wordLabel)
            if (engineUsed.isNotBlank() && !engineUsed.equals("none", ignoreCase = true)) {
                add(engineUsed)
            }
            if (fromCache) {
                add("Cached")
            }
        }.joinToString(" · ")
    }

    fun suggestedTxtFileName(fileName: String): String {
        val base = fileName.substringBeforeLast('.', fileName).trim().ifBlank { "audio" }
        return "${base}_transcript.txt"
    }

    fun suggestedSrtFileName(fileName: String): String {
        val base = fileName.substringBeforeLast('.', fileName).trim().ifBlank { "audio" }
        return "$base.srt"
    }

    private fun normalizePath(raw: String): String =
        raw.trim().removePrefix("file://").trimEnd('/')
}

/**
 * Monochrome bottom sheet for one-tap offline audio / voice memo transcription in
 * File Explorer, Audio Player, and DocViewer. Reuses [SpeechToTextEngine] (on-device
 * Whisper/NeMo ONNX or Android on-device recognizer) and caches results in
 * [SpeechTranscriptStore] with Copy, Vault note export, Save `.txt` / `.srt`, and Share.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AudioTranscribeBottomSheet(
    entry: FileEntry,
    durationSeconds: Int = 0,
    onDismiss: () -> Unit,
    onShowMessage: (String) -> Unit,
    onSeekToMs: ((Long) -> Unit)? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val initialLang = remember(entry.path) { SpeechToTextSettings.current(context).language }
    var selectedLanguage by remember(entry.path) { mutableStateOf(initialLang) }
    var forceRetranscribe by remember(entry.path) { mutableStateOf(false) }
    var runNonce by remember(entry.path) { mutableIntStateOf(0) }

    var isTranscribing by remember(entry.path) { mutableStateOf(true) }
    var transcriptText by remember(entry.path) { mutableStateOf("") }
    var engineUsed by remember(entry.path) { mutableStateOf("") }
    var fromCache by remember(entry.path) { mutableStateOf(false) }
    var savedRecord by remember(entry.path) { mutableStateOf<SpeechTranscriptRecord?>(null) }
    var errorMessage by remember(entry.path) { mutableStateOf<String?>(null) }
    var copied by remember(entry.path) { mutableStateOf(false) }

    val saveTxtLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri == null || transcriptText.isBlank()) return@rememberLauncherForActivityResult
        scope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(transcriptText.toByteArray(Charsets.UTF_8))
                    } != null
                }.getOrDefault(false)
            }
            onShowMessage(if (saved) "Saved transcript (.txt)" else "Could not save transcript")
        }
    }

    val saveSrtLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/x-subrip")
    ) { uri ->
        if (uri == null || transcriptText.isBlank()) return@rememberLauncherForActivityResult
        scope.launch {
            val srt = SpeechTranscriptStore.formatAsSrt(transcriptText, durationSeconds)
            val saved = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(srt.toByteArray(Charsets.UTF_8))
                    } != null
                }.getOrDefault(false)
            }
            onShowMessage(if (saved) "Saved subtitles (.srt)" else "Could not save .srt file")
        }
    }

    LaunchedEffect(entry.path, selectedLanguage, forceRetranscribe, runNonce) {
        isTranscribing = true
        errorMessage = null
        copied = false

        val audioFile = File(entry.path)
        if (!audioFile.exists() || !audioFile.isFile || !audioFile.canRead()) {
            transcriptText = ""
            savedRecord = null
            errorMessage = "This audio file could not be read on device."
            isTranscribing = false
            return@LaunchedEffect
        }

        if (!forceRetranscribe) {
            val cached = withContext(Dispatchers.IO) {
                AudioTranscriptionHelper.findCachedTranscript(
                    records = SpeechTranscriptStore.current(context),
                    filePath = entry.path
                )
            }
            if (cached != null) {
                transcriptText = cached.text.trim()
                engineUsed = cached.engineUsed
                fromCache = true
                savedRecord = cached
                errorMessage = null
                isTranscribing = false
                return@LaunchedEffect
            }
        }

        val appCtx = context.applicationContext
        val langSnapshot = selectedLanguage
        val outcome = withContext(AudioTranscribeBgScope.coroutineContext + Dispatchers.IO) {
            runCatching {
                SpeechToTextEngine.transcribeAudioFile(
                    context = appCtx,
                    file = audioFile,
                    languageOverride = langSnapshot
                )
            }
        }

        outcome
            .onSuccess { res ->
                val cleaned = res.text.trim()
                if (cleaned.isNotBlank()) {
                    val existing = withContext(Dispatchers.IO) {
                        AudioTranscriptionHelper.findCachedTranscript(
                            records = SpeechTranscriptStore.current(context),
                            filePath = entry.path
                        )
                    }
                    val record = withContext(Dispatchers.IO) {
                        SpeechTranscriptStore.upsert(
                            context = context,
                            record = SpeechTranscriptRecord(
                                id = existing?.id ?: java.util.UUID.randomUUID().toString(),
                                title = entry.name.substringBeforeLast('.', entry.name).ifBlank { entry.name },
                                text = cleaned,
                                originalText = cleaned,
                                sourcePath = entry.path,
                                audioPath = entry.path,
                                sourceKind = SpeechTranscriptRecord.SOURCE_IMPORTED,
                                engineUsed = res.engineUsed,
                                languageIso = selectedLanguage.isoCode,
                                durationSeconds = durationSeconds
                            )
                        )
                    }
                    transcriptText = cleaned
                    engineUsed = res.engineUsed
                    fromCache = false
                    savedRecord = record
                    errorMessage = null
                } else {
                    transcriptText = ""
                    savedRecord = null
                    errorMessage = res.error?.takeIf { it.isNotBlank() }
                        ?: "No speech detected in this audio file."
                }
            }
            .onFailure { err ->
                transcriptText = ""
                savedRecord = null
                errorMessage = err.message ?: "Unable to transcribe this audio file."
            }

        isTranscribing = false
    }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1800)
            copied = false
        }
    }

    val parsedLines = remember(transcriptText) {
        AudioTranscriptionHelper.parseTimestampedLines(transcriptText)
    }
    val hasSeekableTimestamps = remember(parsedLines, onSeekToMs) {
        onSeekToMs != null && parsedLines.any { it.timestampMs != null }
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
                .testTag("audio_transcribe_sheet"),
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
                        text = "Transcribe audio",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = entry.name,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.basicMarquee()
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "Close",
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            // Language selector pills
            CenteredScrollablePillRow(spacing = 8.dp) {
                SpeechLanguage.entries.forEach { lang ->
                    val selected = lang == selectedLanguage
                    AudioTranscribeFilterPill(
                        label = lang.label,
                        selected = selected,
                        enabled = !isTranscribing,
                        onClick = {
                            if (lang != selectedLanguage) {
                                selectedLanguage = lang
                                forceRetranscribe = true
                            }
                        }
                    )
                }
            }

            // Body
            when {
                isTranscribing -> {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 180.dp),
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(28.dp),
                                strokeWidth = 2.5.dp,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(Modifier.height(14.dp))
                            Text(
                                text = "Transcribing offline…",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "Running on-device speech recognition (${selectedLanguage.label})",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }

                errorMessage != null -> {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 150.dp),
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = errorMessage ?: "Unable to transcribe audio.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                            AudioTranscribeActionPill(
                                label = "Retry",
                                icon = Icons.Outlined.Refresh,
                                primary = true,
                                onClick = {
                                    forceRetranscribe = true
                                    runNonce++
                                }
                            )
                        }
                    }
                }

                transcriptText.isNotBlank() -> {
                    // Summary + Re-transcribe toggle
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = AudioTranscriptionHelper.formatTranscriptSummary(
                                text = transcriptText,
                                engineUsed = engineUsed,
                                fromCache = fromCache
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .weight(1f)
                                .basicMarquee()
                        )
                        AudioTranscribeFilterPill(
                            label = "Re-transcribe",
                            selected = false,
                            enabled = !isTranscribing,
                            onClick = {
                                forceRetranscribe = true
                                runNonce++
                            }
                        )
                    }

                    // Transcript preview box
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 140.dp, max = 340.dp),
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        val scrollState = rememberScrollState()
                        SelectionContainer {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .verticalScroll(scrollState)
                                    .padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (hasSeekableTimestamps) {
                                    parsedLines.forEach { line ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            verticalAlignment = Alignment.Top
                                        ) {
                                            val tsMs = line.timestampMs
                                            val tsLabel = line.timestampLabel
                                            if (tsMs != null && tsLabel != null) {
                                                Surface(
                                                    shape = CircleShape,
                                                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                                                    border = BorderStroke(
                                                        1.dp,
                                                        MaterialTheme.colorScheme.outlineVariant
                                                    ),
                                                    modifier = Modifier.clickable {
                                                        onSeekToMs?.invoke(tsMs)
                                                    }
                                                ) {
                                                    Text(
                                                        text = tsLabel,
                                                        style = MaterialTheme.typography.labelSmall.copy(
                                                            fontFamily = FontFamily.Monospace
                                                        ),
                                                        color = MaterialTheme.colorScheme.onSurface,
                                                        modifier = Modifier.padding(
                                                            horizontal = 8.dp,
                                                            vertical = 3.dp
                                                        )
                                                    )
                                                }
                                            }
                                            Text(
                                                text = line.text,
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                    }
                                } else {
                                    Text(
                                        text = transcriptText,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                        }
                    }

                    // Action pills: Copy, Vault, Save .txt, Save .srt, Share
                    CenteredScrollablePillRow(spacing = 8.dp) {
                        AudioTranscribeActionPill(
                            label = if (copied) "Copied" else "Copy",
                            icon = if (copied) Icons.Outlined.Check else Icons.Outlined.ContentCopy,
                            primary = true,
                            onClick = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                cm?.setPrimaryClip(ClipData.newPlainText(entry.name, transcriptText))
                                copied = true
                                onShowMessage("Copied transcript to clipboard")
                            }
                        )
                        AudioTranscribeActionPill(
                            label = "Save to Vault",
                            icon = Icons.Default.BookmarkAdd,
                            primary = false,
                            onClick = {
                                scope.launch {
                                    val rec = savedRecord ?: SpeechTranscriptRecord(
                                        title = entry.name.substringBeforeLast('.', entry.name),
                                        text = transcriptText,
                                        sourcePath = entry.path,
                                        audioPath = entry.path,
                                        sourceKind = SpeechTranscriptRecord.SOURCE_IMPORTED,
                                        engineUsed = engineUsed,
                                        languageIso = selectedLanguage.isoCode,
                                        durationSeconds = durationSeconds
                                    )
                                    val outFile = withContext(Dispatchers.IO) {
                                        SpeechTranscriptStore.exportToVaultNote(context, rec)
                                    }
                                    onShowMessage(
                                        if (outFile != null) "Saved to Vault: ${outFile.name}"
                                        else "Could not export to Knowledge Vault"
                                    )
                                }
                            }
                        )
                        AudioTranscribeActionPill(
                            label = "Save .txt",
                            icon = Icons.Filled.Download,
                            primary = false,
                            onClick = {
                                saveTxtLauncher.launch(
                                    AudioTranscriptionHelper.suggestedTxtFileName(entry.name)
                                )
                            }
                        )
                        AudioTranscribeActionPill(
                            label = "Save .srt",
                            icon = Icons.Default.ClosedCaption,
                            primary = false,
                            onClick = {
                                saveSrtLauncher.launch(
                                    AudioTranscriptionHelper.suggestedSrtFileName(entry.name)
                                )
                            }
                        )
                        AudioTranscribeActionPill(
                            label = "Share",
                            icon = Icons.Outlined.Share,
                            primary = false,
                            onClick = {
                                val intent = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_SUBJECT, entry.name)
                                    putExtra(Intent.EXTRA_TEXT, transcriptText)
                                }
                                runCatching {
                                    context.startActivity(Intent.createChooser(intent, "Share transcript"))
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AudioTranscribeFilterPill(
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
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
        )
    }
}

@Composable
private fun AudioTranscribeActionPill(
    label: String,
    icon: ImageVector,
    primary: Boolean,
    onClick: () -> Unit
) {
    Surface(
        shape = CircleShape,
        color = if (primary) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.surfaceContainerLow,
        border = if (primary) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (primary) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (primary) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

private val AudioTranscribeBgScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
