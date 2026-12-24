package com.amresalehin.emregallery.speech

import android.content.Context
import com.amresalehin.emregallery.pkm.KnowledgeLinkEvents
import com.amresalehin.emregallery.pkm.KnowledgeUri
import com.amresalehin.emregallery.pkm.KnowledgeVaultManager
import com.amresalehin.emregallery.semantic.MediaKnowledgeStore
import com.amresalehin.emregallery.semantic.SemanticIndexingSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

data class SpeechTranscriptRecord(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val text: String,
    val sourcePath: String = "",
    val engineUsed: String = "",
    val languageIso: String = "",
    val durationSeconds: Int = 0,
    val createdAtMillis: Long = System.currentTimeMillis(),
    val updatedAtMillis: Long = System.currentTimeMillis()
)

/**
 * Local persistent history and editor store for Speech-to-Text transcripts.
 * Stores atomic JSON + `.bak` under `filesDir/speech_transcripts/history.json`
 * and supports one-tap export to the Knowledge Vault (`transcripts/*.md`) and
 * importing already-indexed audio transcripts from `MediaKnowledgeStore`.
 */
object SpeechTranscriptStore {
    private const val DIR_NAME = "speech_transcripts"
    private const val FILE_NAME = "history.json"
    private const val BAK_NAME = "history.json.bak"
    private const val MAX_RECORDS = 200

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
            val stamped = record.copy(
                title = record.title.trim().ifBlank { defaultTitleFor(record.createdAtMillis) },
                updatedAtMillis = System.currentTimeMillis()
            )
            val next = buildList {
                add(stamped)
                existing.filter { it.id != stamped.id }.take(MAX_RECORDS - 1).forEach { add(it) }
            }.sortedByDescending { it.updatedAtMillis }
            persistLocked(context, next)
            _records.value = next
            return stamped
        }
    }

    fun delete(context: Context, id: String) {
        synchronized(lock) {
            val existing = if (loaded) _records.value else load(context)
            val next = existing.filterNot { it.id == id }
            persistLocked(context, next)
            _records.value = next
        }
    }

    fun clearAll(context: Context) {
        synchronized(lock) {
            persistLocked(context, emptyList())
            _records.value = emptyList()
        }
    }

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
            val rawPath = KnowledgeUri.extractFilePath(doc.mediaUri).orEmpty()
            val ext = rawPath.substringAfterLast('.', "").lowercase(Locale.ROOT)
            if (ext !in SpeechToTextEngine.SUPPORTED_AUDIO_EXTENSIONS) return@forEach
            if (rawPath in existingSources || doc.mediaUri in existingSources) return@forEach
            val fullText = runCatching {
                store.getDocumentFullText(doc.mediaUri, modelId = profile.knowledgeModelId)
            }.getOrNull()?.trim().orEmpty()
            if (fullText.isBlank()) return@forEach

            val title = doc.title.takeIf { it.isNotBlank() }
                ?: File(rawPath).nameWithoutExtension.ifBlank { "Audio Transcript" }
            upsert(
                appCtx,
                SpeechTranscriptRecord(
                    title = title,
                    text = fullText,
                    sourcePath = rawPath.ifBlank { doc.mediaUri },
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
                            sourcePath = obj.optString("sourcePath", ""),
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
                    put("sourcePath", rec.sourcePath)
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
