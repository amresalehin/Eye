package com.amresalehin.emregallery.intelligence.speech

import android.content.Context
import com.amresalehin.emregallery.core.preferences.EmreLimitsConfig
import com.amresalehin.emregallery.core.preferences.EmreLimitsStore
import com.amresalehin.emregallery.pkm.vault.KnowledgeLinkEvents
import com.amresalehin.emregallery.pkm.vault.KnowledgeUri
import com.amresalehin.emregallery.pkm.vault.KnowledgeVaultManager
import com.amresalehin.emregallery.intelligence.semantic.MediaKnowledgeStore
import com.amresalehin.emregallery.intelligence.semantic.SemanticIndexingSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

data class SpeechTranscriptRecord(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val text: String,
    val originalText: String = text,
    val sourcePath: String = "",
    val audioPath: String = "",
    val sourceKind: String = "",
    val engineUsed: String = "",
    val languageIso: String = "",
    val durationSeconds: Int = 0,
    val createdAtMillis: Long = System.currentTimeMillis(),
    val updatedAtMillis: Long = System.currentTimeMillis()
) {
    fun resolvedSourceKind(): String {
        if (sourceKind.isNotBlank()) return sourceKind
        return when {
            engineUsed.equals("Indexed Audio", ignoreCase = true) -> SOURCE_INDEXED
            sourcePath.isNotBlank() -> SOURCE_IMPORTED
            else -> SOURCE_RECORDED
        }
    }

    companion object {
        const val SOURCE_RECORDED = "recorded"
        const val SOURCE_IMPORTED = "imported"
        const val SOURCE_INDEXED = "indexed"
    }
}

/**
 * Local persistent history and editor store for Speech-to-Text transcripts.
 * Stores atomic JSON + `.bak` under `filesDir/speech_transcripts/history.json`,
 * manages local playback audio under `filesDir/speech_audio/`, supports one-tap
 * export to Knowledge Vault (Markdown files under `transcripts/`), `.srt` formatting, batch `.txt`
 * export, and importing already-indexed audio transcripts from `MediaKnowledgeStore`.
 */
object SpeechTranscriptStore {
    private const val DIR_NAME = "speech_transcripts"
    private const val AUDIO_DIR_NAME = "speech_audio"
    private const val FILE_NAME = "history.json"
    private const val BAK_NAME = "history.json.bak"
    private const val MAX_RECORDS = Int.MAX_VALUE
    private const val MAX_RETAINED_AUDIO_BYTES = 80L * 1024L * 1024L

    private val lock = Any()
    private val _records = MutableStateFlow<List<SpeechTranscriptRecord>>(emptyList())
    val records: StateFlow<List<SpeechTranscriptRecord>> = _records.asStateFlow()

    @Volatile
    private var loaded = false

    private fun storeFile(context: Context): File {
        val dir = File(context.applicationContext.filesDir, DIR_NAME)
        if (!dir.exists()) dir.mkdirs()
        return File(dir, FILE_NAME)
    }

    private fun backupFile(context: Context): File {
        val dir = File(context.applicationContext.filesDir, DIR_NAME)
        if (!dir.exists()) dir.mkdirs()
        return File(dir, BAK_NAME)
    }

    fun audioDir(context: Context): File {
        val dir = File(context.applicationContext.filesDir, AUDIO_DIR_NAME)
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun load(context: Context): List<SpeechTranscriptRecord> {
        synchronized(lock) {
            val primary = storeFile(context)
            val backup = backupFile(context)
            val parsed = readRecordsFile(primary) ?: readRecordsFile(backup) ?: emptyList()
            val sorted = parsed.sortedByDescending { it.updatedAtMillis }
            _records.value = sorted
            loaded = true
            return sorted
        }
    }

    fun current(context: Context): List<SpeechTranscriptRecord> =
        if (loaded) _records.value else load(context)

    fun upsert(context: Context, record: SpeechTranscriptRecord): SpeechTranscriptRecord {
        synchronized(lock) {
            val existing = if (loaded) _records.value else load(context)
            val prior = existing.firstOrNull { it.id == record.id }
            val resolvedOriginal = when {
                record.originalText.isNotBlank() -> record.originalText
                prior != null && prior.originalText.isNotBlank() -> prior.originalText
                else -> record.text
            }
            val stamped = record.copy(
                title = record.title.trim().ifBlank { defaultTitleFor(record.createdAtMillis) },
                originalText = resolvedOriginal,
                audioPath = record.audioPath.ifBlank { prior?.audioPath.orEmpty() },
                sourceKind = record.sourceKind.ifBlank { prior?.sourceKind ?: record.resolvedSourceKind() },
                updatedAtMillis = System.currentTimeMillis()
            )
            val retained = existing.filter { it.id != stamped.id }
            val limit = EmreLimitsConfig.resolveLimit(EmreLimitsStore.load(context).speechMaxTranscripts)
            val trimmed = if (limit == Int.MAX_VALUE) retained else retained.take((limit - 1).coerceAtLeast(0))
            val dropped = if (limit == Int.MAX_VALUE) emptyList() else retained.drop((limit - 1).coerceAtLeast(0))
            dropped.forEach { deleteManagedAudio(context, it.audioPath) }

            val next = buildList {
                add(stamped)
                trimmed.forEach { add(it) }
            }.sortedByDescending { it.updatedAtMillis }
            persistLocked(context, next)
            _records.value = next
            return stamped
        }
    }

    fun delete(context: Context, id: String) {
        deleteIds(context, setOf(id))
    }

    fun deleteIds(context: Context, ids: Set<String>) {
        if (ids.isEmpty()) return
        synchronized(lock) {
            val existing = if (loaded) _records.value else load(context)
            existing.filter { it.id in ids }.forEach { deleteManagedAudio(context, it.audioPath) }
            val next = existing.filterNot { it.id in ids }
            persistLocked(context, next)
            _records.value = next
        }
    }

    fun clearAll(context: Context) {
        synchronized(lock) {
            val existing = if (loaded) _records.value else load(context)
            existing.forEach { deleteManagedAudio(context, it.audioPath) }
            runCatching {
                audioDir(context).listFiles()?.forEach { it.delete() }
            }
            persistLocked(context, emptyList())
            _records.value = emptyList()
        }
    }

    /**
     * Writes 16 kHz mono 16-bit PCM samples as a standard WAV file under `filesDir/speech_audio/`
     * so recorded clips can be played back and re-transcribed later.
     */
    fun savePcm16kAsWav(context: Context, recordId: String, pcm: ShortArray): String {
        if (pcm.isEmpty()) return ""
        return runCatching {
            val outFile = File(audioDir(context), "${sanitizeId(recordId)}.wav")
            val sampleRate = 16_000
            val channels = 1
            val bitsPerSample = 16
            val byteRate = sampleRate * channels * bitsPerSample / 8
            val dataBytes = pcm.size * 2
            val chunkSize = 36 + dataBytes

            BufferedOutputStream(FileOutputStream(outFile)).use { bos ->
                val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
                    put("RIFF".toByteArray(Charsets.US_ASCII))
                    putInt(chunkSize)
                    put("WAVE".toByteArray(Charsets.US_ASCII))
                    put("fmt ".toByteArray(Charsets.US_ASCII))
                    putInt(16)
                    putShort(1)
                    putShort(channels.toShort())
                    putInt(sampleRate)
                    putInt(byteRate)
                    putShort((channels * bitsPerSample / 8).toShort())
                    putShort(bitsPerSample.toShort())
                    put("data".toByteArray(Charsets.US_ASCII))
                    putInt(dataBytes)
                }
                bos.write(header.array())
                val sampleBuf = ByteBuffer.allocate(4096).order(ByteOrder.LITTLE_ENDIAN)
                var idx = 0
                while (idx < pcm.size) {
                    sampleBuf.clear()
                    while (idx < pcm.size && sampleBuf.remaining() >= 2) {
                        sampleBuf.putShort(pcm[idx++])
                    }
                    bos.write(sampleBuf.array(), 0, sampleBuf.position())
                }
            }
            outFile.absolutePath
        }.getOrDefault("")
    }

    /**
     * Retains a local copy of an imported audio file under `filesDir/speech_audio/`
     * for inline playback and re-transcription when the file is within the retention size limit.
     */
    fun copyAudioForPlayback(
        context: Context,
        recordId: String,
        sourceFile: File,
        displayName: String
    ): String {
        if (!sourceFile.exists() || !sourceFile.isFile) return ""
        if (sourceFile.length() <= 0L || sourceFile.length() > MAX_RETAINED_AUDIO_BYTES) return ""
        return runCatching {
            val ext = displayName.substringAfterLast('.', "")
                .lowercase(Locale.ROOT)
                .takeIf { it.length in 2..5 && it.all { ch -> ch.isLetterOrDigit() } }
                ?: sourceFile.extension.lowercase(Locale.ROOT).ifBlank { "m4a" }
            val outFile = File(audioDir(context), "${sanitizeId(recordId)}.$ext")
            sourceFile.copyTo(outFile, overwrite = true)
            outFile.absolutePath
        }.getOrDefault("")
    }

    private fun deleteManagedAudio(context: Context, path: String) {
        if (path.isBlank()) return
        runCatching {
            val managedRoot = audioDir(context).canonicalPath
            val target = File(path)
            if (target.exists() && target.canonicalPath.startsWith(managedRoot)) {
                target.delete()
            }
        }
    }

    private fun sanitizeId(raw: String): String =
        raw.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(48).ifBlank { UUID.randomUUID().toString() }

    /**
     * Imports audio transcripts already stored in `MediaKnowledgeStore` (created by
     * background Speech to Text indexing) that are not yet in `SpeechTranscriptStore`.
     * Returns the count of newly imported transcripts.
     */
    fun syncFromIndexedAudio(context: Context): Int {
        val appCtx = context.applicationContext
        val profile = SemanticIndexingSettings.getSelectedProfile(appCtx)
        val store = MediaKnowledgeStore.getInstance(appCtx)
        val docs = runCatching {
            store.listIndexedDocuments(
                modelId = profile.knowledgeModelId,
                onlyFilesAndNotes = true,
                limit = Int.MAX_VALUE
            )
        }.getOrDefault(emptyList())

        val existing = current(appCtx)
        val existingSources = existing.mapNotNull { it.sourcePath.takeIf { p -> p.isNotBlank() } }.toHashSet()
        var imported = 0

        docs.forEach { doc ->
            val rawPath = KnowledgeUri.extractLocalPath(doc.mediaUri) ?: doc.mediaUri
            val ext = rawPath.substringAfterLast('.', "").lowercase(Locale.ROOT)
            if (ext !in SpeechToTextEngine.SUPPORTED_AUDIO_EXTENSIONS) return@forEach
            if (rawPath in existingSources || doc.mediaUri in existingSources) return@forEach
            val fullText = runCatching {
                store.getDocumentFullText(doc.mediaUri, modelId = profile.knowledgeModelId)
            }.getOrNull()?.trim().orEmpty()
            if (fullText.isBlank()) return@forEach

            val title = doc.title.takeIf { it.isNotBlank() }
                ?: File(rawPath).nameWithoutExtension.ifBlank { "Audio Transcript" }
            val playablePath = rawPath.takeIf { it.isNotBlank() && File(it).isFile } ?: ""
            upsert(
                appCtx,
                SpeechTranscriptRecord(
                    title = title,
                    text = fullText,
                    originalText = fullText,
                    sourcePath = rawPath.ifBlank { doc.mediaUri },
                    audioPath = playablePath,
                    sourceKind = SpeechTranscriptRecord.SOURCE_INDEXED,
                    engineUsed = "Indexed Audio"
                )
            )
            existingSources.add(rawPath)
            imported++
        }
        return imported
    }

    /**
     * Saves a transcript as a Markdown note with YAML frontmatter inside `<VaultRoot>/transcripts/`.
     */
    fun exportToVaultNote(context: Context, record: SpeechTranscriptRecord): File? {
        val appCtx = context.applicationContext
        return runCatching {
            val root = KnowledgeVaultManager.resolveVaultRoot(appCtx)
            val dir = File(root, "transcripts")
            if (!dir.exists()) dir.mkdirs()
            val safeName = record.title
                .replace(Regex("[^a-zA-Z0-9._\\-\\u0980-\\u09FF\\u0900-\\u097F ]+"), "_")
                .trim()
                .take(64)
                .ifBlank { "transcript_${System.currentTimeMillis()}" }
            var outFile = File(dir, "$safeName.md")
            if (outFile.exists()) {
                val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                outFile = File(dir, "${safeName}_$stamp.md")
            }
            val isoDate = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).format(Date(record.updatedAtMillis))
            val yaml = buildString {
                appendLine("---")
                appendLine("title: \"${record.title.replace("\"", "'")}\"")
                appendLine("type: transcript")
                if (record.engineUsed.isNotBlank()) appendLine("engine: \"${record.engineUsed}\"")
                if (record.languageIso.isNotBlank()) appendLine("language: \"${record.languageIso}\"")
                if (record.sourcePath.isNotBlank()) appendLine("source: \"${record.sourcePath.replace("\"", "'")}\"")
                appendLine("updated: \"$isoDate\"")
                appendLine("tags: [transcript, audio]")
                appendLine("---")
                appendLine()
                appendLine("# ${record.title}")
                appendLine()
                append(record.text.trim())
                appendLine()
            }
            outFile.writeText(yaml, Charsets.UTF_8)
            KnowledgeLinkEvents.notifyChanged()
            outFile
        }.getOrNull()
    }

    /**
     * Formats a transcript as SubRip (`.srt`). Parses `[MM:SS]` or `[HH:MM:SS]` line prefixes
     * when present, otherwise splits text into readable subtitle blocks evenly distributed
     * across the clip duration.
     */
    fun formatAsSrt(text: String, durationSeconds: Int): String {
        val cleaned = text.trim()
        if (cleaned.isBlank()) return ""

        val tsRegex = Regex("^\\[(\\d{1,2}:\\d{2}(?::\\d{2})?)\\]\\s*(.+)$")
        val lines = cleaned.lines().map { it.trim() }.filter { it.isNotBlank() }
        val timedEntries = lines.mapNotNull { line ->
            val match = tsRegex.matchEntire(line) ?: return@mapNotNull null
            val startMs = parseTimestampToMs(match.groupValues[1]) ?: return@mapNotNull null
            startMs to match.groupValues[2].trim()
        }

        val cues: List<Triple<Long, Long, String>> = if (timedEntries.size >= 2) {
            timedEntries.mapIndexed { idx, (startMs, body) ->
                val endMs = if (idx + 1 < timedEntries.size) {
                    maxOf(startMs + 1_000L, timedEntries[idx + 1].first)
                } else {
                    maxOf(startMs + 3_000L, durationSeconds * 1_000L)
                }
                Triple(startMs, endMs, body)
            }
        } else {
            val chunks = splitIntoSubtitleChunks(cleaned)
            val words = cleaned.split(Regex("\\s+")).count { it.isNotBlank() }.coerceAtLeast(1)
            val totalMs = if (durationSeconds > 0) {
                durationSeconds * 1_000L
            } else {
                (words * 400L).coerceAtLeast(3_000L)
            }
            val perChunkMs = (totalMs / chunks.size.coerceAtLeast(1)).coerceAtLeast(1_500L)
            chunks.mapIndexed { idx, body ->
                val startMs = idx * perChunkMs
                val endMs = if (idx == chunks.lastIndex) maxOf(startMs + 1_500L, totalMs) else (idx + 1) * perChunkMs
                Triple(startMs, endMs, body)
            }
        }

        return buildString {
            cues.forEachIndexed { index, (startMs, endMs, body) ->
                appendLine(index + 1)
                appendLine("${formatSrtTime(startMs)} --> ${formatSrtTime(endMs)}")
                appendLine(body)
                appendLine()
            }
        }
    }

    fun formatBatchTxt(records: List<SpeechTranscriptRecord>): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
        return buildString {
            records.forEachIndexed { idx, rec ->
                if (idx > 0) appendLine("\n========================================\n")
                appendLine(rec.title)
                val meta = buildList {
                    add(fmt.format(Date(rec.updatedAtMillis)))
                    if (rec.engineUsed.isNotBlank()) add(rec.engineUsed)
                    if (rec.languageIso.isNotBlank()) add(rec.languageIso.uppercase(Locale.ROOT))
                }.joinToString(" · ")
                appendLine(meta)
                appendLine()
                appendLine(rec.text.trim())
            }
        }
    }

    private fun parseTimestampToMs(raw: String): Long? {
        val parts = raw.split(':').mapNotNull { it.toLongOrNull() }
        return when (parts.size) {
            2 -> (parts[0] * 60L + parts[1]) * 1_000L
            3 -> (parts[0] * 3600L + parts[1] * 60L + parts[2]) * 1_000L
            else -> null
        }
    }

    private fun splitIntoSubtitleChunks(text: String): List<String> {
        val sentences = text.split(Regex("(?<=[.!?।\\n])\\s+"))
            .map { it.trim() }
            .filter { it.isNotBlank() }
        val result = mutableListOf<String>()
        sentences.forEach { sentence ->
            val words = sentence.split(Regex("\\s+")).filter { it.isNotBlank() }
            if (words.size <= 14) {
                result.add(sentence)
            } else {
                words.chunked(12).forEach { result.add(it.joinToString(" ")) }
            }
        }
        return result.ifEmpty { listOf(text) }
    }

    private fun formatSrtTime(ms: Long): String {
        val clamped = ms.coerceAtLeast(0L)
        val hours = clamped / 3_600_000L
        val minutes = (clamped % 3_600_000L) / 60_000L
        val seconds = (clamped % 60_000L) / 1_000L
        val millis = clamped % 1_000L
        return String.format(Locale.US, "%02d:%02d:%02d,%03d", hours, minutes, seconds, millis)
    }

    fun defaultTitleFor(timestampMillis: Long = System.currentTimeMillis()): String {
        val fmt = SimpleDateFormat("MMM d · HH:mm", Locale.getDefault())
        return "Voice · ${fmt.format(Date(timestampMillis))}"
    }

    private fun readRecordsFile(file: File): List<SpeechTranscriptRecord>? {
        if (!file.exists() || !file.isFile) return null
        return runCatching {
            val raw = file.readText(Charsets.UTF_8)
            if (raw.isBlank()) return emptyList()
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val text = obj.optString("text", "")
                    val title = obj.optString("title", "")
                    if (title.isBlank() && text.isBlank()) continue
                    add(
                        SpeechTranscriptRecord(
                            id = obj.optString("id").ifBlank { UUID.randomUUID().toString() },
                            title = title.ifBlank { defaultTitleFor(obj.optLong("createdAtMillis", System.currentTimeMillis())) },
                            text = text,
                            originalText = obj.optString("originalText", "").ifBlank { text },
                            sourcePath = obj.optString("sourcePath", ""),
                            audioPath = obj.optString("audioPath", ""),
                            sourceKind = obj.optString("sourceKind", ""),
                            engineUsed = obj.optString("engineUsed", ""),
                            languageIso = obj.optString("languageIso", ""),
                            durationSeconds = obj.optInt("durationSeconds", 0),
                            createdAtMillis = obj.optLong("createdAtMillis", System.currentTimeMillis()),
                            updatedAtMillis = obj.optLong("updatedAtMillis", System.currentTimeMillis())
                        )
                    )
                }
            }
        }.getOrNull()
    }

    private fun persistLocked(context: Context, list: List<SpeechTranscriptRecord>) {
        val primary = storeFile(context)
        val backup = backupFile(context)
        val tmp = File(primary.parentFile, "$FILE_NAME.tmp")
        val arr = JSONArray()
        list.forEach { rec ->
            arr.put(
                JSONObject().apply {
                    put("id", rec.id)
                    put("title", rec.title)
                    put("text", rec.text)
                    put("originalText", rec.originalText)
                    put("sourcePath", rec.sourcePath)
                    put("audioPath", rec.audioPath)
                    put("sourceKind", rec.sourceKind)
                    put("engineUsed", rec.engineUsed)
                    put("languageIso", rec.languageIso)
                    put("durationSeconds", rec.durationSeconds)
                    put("createdAtMillis", rec.createdAtMillis)
                    put("updatedAtMillis", rec.updatedAtMillis)
                }
            )
        }
        runCatching {
            tmp.writeText(arr.toString(), Charsets.UTF_8)
            if (primary.exists()) {
                runCatching { primary.copyTo(backup, overwrite = true) }
            }
            if (!tmp.renameTo(primary)) {
                primary.writeText(arr.toString(), Charsets.UTF_8)
                runCatching { tmp.delete() }
            }
        }
    }
}
