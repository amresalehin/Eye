package com.amresalehin.emregallery.notes

import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import com.amresalehin.emregallery.ai.agent.*
import com.amresalehin.emregallery.ai.rag.*

data class VaultNoteMetadata(
    val id: String = UUID.randomUUID().toString().replace("-", ""),
    val title: String,
    val createdIso: String = KnowledgeVaultManager.nowIsoUtc(),
    val updatedIso: String = createdIso,
    val sourceUrl: String? = null,
    val canonicalUrl: String? = null,
    val summary: String? = null,
    val author: String? = null,
    val siteName: String? = null,
    val thumbnailUrl: String? = null,
    val archivePath: String? = null,
    val category: String? = null,
    val isPinned: Boolean = false,
    val isArchived: Boolean = false,
    val isRead: Boolean = false,
    val readingProgress: Float = 0f,
    val publishedIso: String? = null,
    val clipStatus: String? = null,
    val readingMinutes: Int? = null,
    val linkedMediaUri: String? = null,
    val clipType: String? = null,
    val tags: List<String> = emptyList(),
    val aiTags: List<String> = emptyList(),
    val aiEnriched: Boolean = false,
    val listIds: List<String> = emptyList()
)

data class ParsedVaultNote(
    val metadata: VaultNoteMetadata,
    val body: String
)

/** Shared bounded I/O, timestamp, and safe-filename helpers for [KnowledgeVaultManager]. */
internal object VaultIoHelpers {

    private const val MAX_LINK_SYNC_BYTES = 8 * 1024 * 1024

    fun readUtf8Bounded(file: File, maxBytes: Int = MAX_LINK_SYNC_BYTES): String {
        if (!file.exists() || !file.isFile) return ""
        val len = file.length()
        if (len <= 0L) return ""
        if (len <= maxBytes) return runCatching { file.readText(Charsets.UTF_8) }.getOrDefault("")
        return runCatching {
            file.inputStream().use { input ->
                val buf = ByteArray(maxBytes)
                val read = input.read(buf)
                if (read > 0) String(buf, 0, read, Charsets.UTF_8) else ""
            }
        }.getOrDefault("")
    }

    fun nowIsoUtc(): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        sdf.timeZone = TimeZone.getTimeZone("UTC")
        return sdf.format(Date())
    }

    fun sanitizeFileName(raw: String): String {
        return raw.replace(Regex("[^\\p{L}\\p{N}\\s._-]"), "")
            .trim()
            .replace(Regex("\\s+"), "_")
            .take(80)
            .ifBlank { "Note_${System.currentTimeMillis()}" }
    }

    fun resolveUniqueFile(dir: File, fileName: String): File {
        val candidate = File(dir, fileName)
        if (!candidate.exists()) return candidate
        val stem = fileName.substringBeforeLast('.')
        val ext = fileName.substringAfterLast('.', "")
        var idx = 1
        while (true) {
            val next = File(dir, if (ext.isNotEmpty()) "${stem}_$idx.$ext" else "${stem}_$idx")
            if (!next.exists()) return next
            idx++
        }
    }
}
