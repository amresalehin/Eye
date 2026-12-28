package com.amresalehin.emregallery.notes

import java.util.Locale
import java.util.UUID
import com.amresalehin.emregallery.ai.agent.*
import com.amresalehin.emregallery.ai.rag.*

/** YAML frontmatter serialization/parsing and HTML-to-Markdown-readable text conversion. */
internal object VaultFrontmatterCodec {

    /**
     * Clean zero-dependency HTML-to-readable-text converter (modeled on AnythingLLM Mobile's
     * `htmlToText` sanitizer: strips scripts/styles/head/comments, preserves block breaks).
     */
    fun htmlToReadableText(html: String): String {
        if (html.isBlank()) return ""
        var text = html
            .replace(Regex("<!--[\\s\\S]*?-->"), "")
            .replace(Regex("<(script|style|head|noscript|template)\\b[^>]*>[\\s\\S]*?</\\1>", RegexOption.IGNORE_CASE), "")
            .replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("</(p|div|h[1-6]|li|tr|blockquote|pre|section|article|header|footer|table|ul|ol|dd|dt)>", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("</?(td|th)\\b[^>]*>", RegexOption.IGNORE_CASE), "\t")
            .replace(Regex("<[^>]+>"), "")
        text = decodeBasicHtmlEntities(text)
        return text.lines()
            .map { it.replace(Regex("[ \\t\\u00A0]+"), " ").trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n")
    }

    fun renderMarkdownWithFrontmatter(meta: VaultNoteMetadata, body: String): String {
        return buildString {
            append("---\n")
            append("id: \"").append(escapeYamlString(meta.id)).append("\"\n")
            append("title: \"").append(escapeYamlString(meta.title)).append("\"\n")
            append("date: \"").append(escapeYamlString(meta.createdIso)).append("\"\n")
            append("updated: \"").append(escapeYamlString(meta.updatedIso)).append("\"\n")
            meta.sourceUrl?.let {
                append("url: \"").append(escapeYamlString(it)).append("\"\n")
            }
            meta.canonicalUrl?.let {
                append("canonical_url: \"").append(escapeYamlString(it)).append("\"\n")
            }
            meta.summary?.let {
                append("summary: \"").append(escapeYamlString(it)).append("\"\n")
            }
            meta.author?.let {
                append("author: \"").append(escapeYamlString(it)).append("\"\n")
            }
            meta.siteName?.let {
                append("site_name: \"").append(escapeYamlString(it)).append("\"\n")
            }
            meta.thumbnailUrl?.let {
                append("thumbnail: \"").append(escapeYamlString(it)).append("\"\n")
            }
            meta.archivePath?.let {
                append("archive: \"").append(escapeYamlString(it)).append("\"\n")
            }
            meta.category?.let {
                append("category: \"").append(escapeYamlString(it)).append("\"\n")
            }
            if (meta.isPinned) {
                append("pinned: true\n")
            }
            if (meta.isArchived) {
                append("archived: true\n")
            }
            if (meta.isRead) {
                append("read: true\n")
            }
            if (meta.readingProgress > 0f) {
                append("reading_progress: ").append(String.format(Locale.US, "%.3f", meta.readingProgress.coerceIn(0f, 1f))).append("\n")
            }
            meta.publishedIso?.let {
                append("published: \"").append(escapeYamlString(it)).append("\"\n")
            }
            meta.clipStatus?.let {
                append("clip_status: \"").append(escapeYamlString(it)).append("\"\n")
            }
            meta.readingMinutes?.let {
                append("reading_minutes: ").append(it).append("\n")
            }
            meta.linkedMediaUri?.let {
                append("linked_media: \"").append(escapeYamlString(it)).append("\"\n")
            }
            meta.clipType?.let {
                append("clip_type: \"").append(escapeYamlString(it)).append("\"\n")
            }
            if (meta.tags.isNotEmpty()) {
                append("tags:\n")
                for (tag in meta.tags) {
                    append("  - \"").append(escapeYamlString(tag)).append("\"\n")
                }
            }
            if (meta.aiTags.isNotEmpty()) {
                append("ai_tags:\n")
                for (tag in meta.aiTags) {
                    append("  - \"").append(escapeYamlString(tag)).append("\"\n")
                }
            }
            if (meta.aiEnriched) {
                append("ai_enriched: true\n")
            }
            if (meta.listIds.isNotEmpty()) {
                append("lists:\n")
                for (listId in meta.listIds) {
                    append("  - \"").append(escapeYamlString(listId)).append("\"\n")
                }
            }
            append("---\n\n")
            append(body)
            if (!body.endsWith("\n")) append("\n")
        }
    }

    /**
     * Parses YAML frontmatter tolerantly for both LF (`\n`) and CRLF (`\r\n`) files.
     */
    fun parseMarkdownWithFrontmatter(rawMarkdown: String, fallbackTitle: String = "Note"): ParsedVaultNote {
        val normalized = rawMarkdown.replace("\r\n", "\n")
        val fmRegex = Regex("^---\\n([\\s\\S]*?)\\n---\\n?")
        val match = fmRegex.find(normalized)
        if (match == null) {
            return ParsedVaultNote(
                metadata = VaultNoteMetadata(title = fallbackTitle),
                body = normalized.trim()
            )
        }
        val fmBlock = match.groupValues[1]
        val body = normalized.substring(match.range.last + 1).trim()

        var id = UUID.randomUUID().toString().replace("-", "")
        var title = fallbackTitle
        var created = VaultIoHelpers.nowIsoUtc()
        var updated = created
        var sourceUrl: String? = null
        var canonicalUrl: String? = null
        var summary: String? = null
        var author: String? = null
        var siteName: String? = null
        var thumbnailUrl: String? = null
        var archivePath: String? = null
        var category: String? = null
        var isPinned = false
        var isArchived = false
        var isRead = false
        var readingProgress = 0f
        var publishedIso: String? = null
        var clipStatus: String? = null
        var readingMinutes: Int? = null
        var linkedMedia: String? = null
        var clipType: String? = null
        val tags = ArrayList<String>()
        val aiTags = ArrayList<String>()
        var aiEnriched = false
        val listIds = ArrayList<String>()
        var activeListTarget: MutableList<String>? = null

        for (rawLine in fmBlock.lines()) {
            val line = rawLine.trimEnd()
            if (activeListTarget != null && line.trimStart().startsWith("- ")) {
                val item = unquoteYamlString(line.trimStart().removePrefix("- ").trim())
                if (item.isNotEmpty()) activeListTarget.add(item)
                continue
            }
            activeListTarget = null
            val colonIdx = line.indexOf(':')
            if (colonIdx <= 0) continue
            val key = line.substring(0, colonIdx).trim().lowercase(Locale.ROOT)
            val value = unquoteYamlString(line.substring(colonIdx + 1).trim())
            when (key) {
                "id" -> if (value.isNotEmpty()) id = value
                "title" -> if (value.isNotEmpty()) title = value
                "date", "created" -> if (value.isNotEmpty()) created = value
                "updated" -> if (value.isNotEmpty()) updated = value
                "url" -> if (value.isNotEmpty()) sourceUrl = value
                "canonical_url" -> if (value.isNotEmpty()) canonicalUrl = value
                "summary" -> if (value.isNotEmpty()) summary = value
                "author" -> if (value.isNotEmpty()) author = value
                "site_name" -> if (value.isNotEmpty()) siteName = value
                "thumbnail" -> if (value.isNotEmpty()) thumbnailUrl = value
                "archive" -> if (value.isNotEmpty()) archivePath = value
                "category" -> if (value.isNotEmpty()) category = value
                "pinned" -> isPinned = value.equals("true", ignoreCase = true)
                "archived" -> isArchived = value.equals("true", ignoreCase = true)
                "read" -> isRead = value.equals("true", ignoreCase = true)
                "ai_enriched" -> aiEnriched = value.equals("true", ignoreCase = true)
                "reading_progress" -> readingProgress = (value.toFloatOrNull() ?: 0f).coerceIn(0f, 1f)
                "published" -> if (value.isNotEmpty()) publishedIso = value
                "clip_status" -> if (value.isNotEmpty()) clipStatus = value
                "reading_minutes" -> readingMinutes = value.toIntOrNull()
                "linked_media" -> if (value.isNotEmpty()) linkedMedia = value
                "clip_type" -> if (value.isNotEmpty()) clipType = value
                "tags" -> {
                    if (value.isEmpty()) {
                        activeListTarget = tags
                    } else if (value.startsWith("[") && value.endsWith("]")) {
                        value.removeSurrounding("[", "]")
                            .split(',')
                            .map { unquoteYamlString(it.trim()) }
                            .filter { it.isNotEmpty() }
                            .forEach { tags.add(it) }
                    }
                }
                "ai_tags" -> {
                    if (value.isEmpty()) {
                        activeListTarget = aiTags
                    } else if (value.startsWith("[") && value.endsWith("]")) {
                        value.removeSurrounding("[", "]")
                            .split(',')
                            .map { unquoteYamlString(it.trim()) }
                            .filter { it.isNotEmpty() }
                            .forEach { aiTags.add(it) }
                    }
                }
                "lists" -> {
                    if (value.isEmpty()) {
                        activeListTarget = listIds
                    } else if (value.startsWith("[") && value.endsWith("]")) {
                        value.removeSurrounding("[", "]")
                            .split(',')
                            .map { unquoteYamlString(it.trim()) }
                            .filter { it.isNotEmpty() }
                            .forEach { listIds.add(it) }
                    }
                }
            }
        }

        return ParsedVaultNote(
            metadata = VaultNoteMetadata(
                id = id,
                title = title,
                createdIso = created,
                updatedIso = updated,
                sourceUrl = sourceUrl,
                canonicalUrl = canonicalUrl,
                summary = summary,
                author = author,
                siteName = siteName,
                thumbnailUrl = thumbnailUrl,
                archivePath = archivePath,
                category = category,
                isPinned = isPinned,
                isArchived = isArchived,
                isRead = isRead,
                readingProgress = readingProgress,
                publishedIso = publishedIso,
                clipStatus = clipStatus,
                readingMinutes = readingMinutes,
                linkedMediaUri = linkedMedia,
                clipType = clipType,
                tags = tags.distinct(),
                aiTags = aiTags.distinct(),
                aiEnriched = aiEnriched,
                listIds = listIds.distinct()
            ),
            body = body
        )
    }

    private fun escapeYamlString(value: String): String {
        return value
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\n", "\\n")
    }

    private fun unquoteYamlString(value: String): String {
        val trimmed = value.trim()
        val unquoted = if (trimmed.length >= 2 &&
            ((trimmed.startsWith("\"") && trimmed.endsWith("\"")) ||
                (trimmed.startsWith("'") && trimmed.endsWith("'")))
        ) {
            trimmed.substring(1, trimmed.length - 1)
        } else {
            trimmed
        }
        return unquoted
            .replace("\\n", "\n")
            .replace("\\\"", "\"")
            .replace("\\\\", "\\")
    }

    private fun decodeBasicHtmlEntities(input: String): String {
        return input
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
    }
}
