package com.amresalehin.emregallery.pkm.webclipper

import java.io.File
import java.util.Locale

/**
 * Lossless parsing, insertion, extraction, and refresh-safe merging of user-authored
 * `## Highlights` and `## Personal Notes` sections inside clipped Markdown notes.
 */
internal object ReadItLaterAnnotationsParser {

    const val USER_HIGHLIGHTS_MARKER = "<!-- emre-user-highlights -->"

    const val USER_NOTES_MARKER = "<!-- emre-user-notes -->"

    private data class SectionBounds(val startIdx: Int, val endIdx: Int, val hasMarker: Boolean)

    private fun isHighlightCalloutLine(line: String): Boolean {
        val t = line.trim()
        return t.startsWith("> [!") || t.startsWith("> ==")
    }

    private fun findUserSectionBounds(
        lines: List<String>,
        heading: String,
        marker: String,
        requireCalloutOnLegacyFallback: Boolean
    ): SectionBounds? {
        // 1. Prefer explicitly keyed marker so article headings named "## Highlights" or "## Personal Notes" never collide.
        val markerIdx = lines.indexOfLast { it.trim().equals(marker, ignoreCase = true) }
        if (markerIdx >= 0) {
            var headingIdx = markerIdx
            for (i in (markerIdx + 1) until minOf(lines.size, markerIdx + 4)) {
                val t = lines[i].trim()
                if (t.isEmpty()) continue
                if (t.equals("## $heading", ignoreCase = true)) {
                    headingIdx = i
                }
                break
            }
            var endIdx = lines.size
            for (i in (headingIdx + 1) until lines.size) {
                val t = lines[i].trim()
                if (t.startsWith("## ") || t.equals(USER_HIGHLIGHTS_MARKER, ignoreCase = true) || t.equals(USER_NOTES_MARKER, ignoreCase = true)) {
                    endIdx = i
                    break
                }
            }
            return SectionBounds(startIdx = markerIdx, endIdx = endIdx, hasMarker = true)
        }

        // 2. Legacy fallback for notes created before markers existed: scan from the bottom up.
        val candidates = ArrayList<SectionBounds>()
        for (i in lines.indices) {
            if (lines[i].trim().equals("## $heading", ignoreCase = true)) {
                var endIdx = lines.size
                for (j in (i + 1) until lines.size) {
                    val t = lines[j].trim()
                    if (t.startsWith("## ") || t.equals(USER_HIGHLIGHTS_MARKER, ignoreCase = true) || t.equals(USER_NOTES_MARKER, ignoreCase = true)) {
                        endIdx = j
                        break
                    }
                }
                candidates.add(SectionBounds(startIdx = i, endIdx = endIdx, hasMarker = false))
            }
        }
        if (candidates.isEmpty()) return null
        if (requireCalloutOnLegacyFallback) {
            return candidates.lastOrNull { b ->
                lines.subList(b.startIdx + 1, b.endIdx).any(::isHighlightCalloutLine)
            }
        }
        return candidates.last()
    }

    private fun extractUserSection(
        body: String,
        heading: String,
        marker: String,
        requireCalloutOnLegacyFallback: Boolean
    ): String? {
        val lines = body.replace("\r\n", "\n").lines()
        val bounds = findUserSectionBounds(lines, heading, marker, requireCalloutOnLegacyFallback) ?: return null
        val content = lines.subList(bounds.startIdx, bounds.endIdx).joinToString("\n").trim()
        return if (bounds.hasMarker) content else "$marker\n$content"
    }

    private fun removeUserSection(
        body: String,
        heading: String,
        marker: String,
        requireCalloutOnLegacyFallback: Boolean
    ): String {
        val lines = body.replace("\r\n", "\n").lines()
        val bounds = findUserSectionBounds(lines, heading, marker, requireCalloutOnLegacyFallback) ?: return body
        val kept = lines.subList(0, bounds.startIdx) + lines.subList(bounds.endIdx, lines.size)
        return kept.joinToString("\n").replace(Regex("\\n{3,}"), "\n\n").trim()
    }

    /**
     * Inserts a highlight block directly inside the keyed user `## Highlights` section
     * (before any following H2), upgrading legacy sections with [USER_HIGHLIGHTS_MARKER]
     * and never colliding with an article's own `## Highlights` heading.
     */
    fun insertHighlightIntoBody(
        body: String,
        highlightText: String,
        note: String? = null,
        color: String = "yellow"
    ): String {
        val clean = highlightText.trim()
        if (clean.isEmpty()) return body
        val safeColor = color.lowercase(Locale.ROOT).takeIf { it in setOf("yellow", "green", "blue", "pink") } ?: "yellow"
        val cleanNote = note?.trim().orEmpty()
        val entryLines = buildList {
            add("> [!$safeColor] ==$clean==")
            if (cleanNote.isNotEmpty()) {
                add("> Note: $cleanNote")
            }
        }

        val normalized = body.replace("\r\n", "\n")
        val lines = normalized.lines()
        val bounds = findUserSectionBounds(lines, "Highlights", USER_HIGHLIGHTS_MARKER, requireCalloutOnLegacyFallback = true)
            ?: return buildString {
                append(normalized.trimEnd())
                if (isNotEmpty()) append("\n\n")
                append(USER_HIGHLIGHTS_MARKER)
                append("\n## Highlights\n\n")
                entryLines.forEach { appendLine(it) }
            }.trimEnd() + "\n"

        val before = lines.subList(0, bounds.startIdx).toMutableList()
        val section = lines.subList(bounds.startIdx, bounds.endIdx).toMutableList()
        val after = lines.subList(bounds.endIdx, lines.size)

        while (section.isNotEmpty() && section.last().isBlank()) {
            section.removeAt(section.lastIndex)
        }
        if (!bounds.hasMarker) {
            section.add(0, USER_HIGHLIGHTS_MARKER)
        }
        section.add("")
        section.addAll(entryLines)

        val rebuilt = buildString {
            val beforeText = before.joinToString("\n").trimEnd()
            if (beforeText.isNotEmpty()) {
                append(beforeText)
                append("\n\n")
            }
            append(section.joinToString("\n").trimEnd())
            val afterText = after.joinToString("\n").trimStart()
            if (afterText.isNotEmpty()) {
                append("\n\n")
                append(afterText)
            }
            append("\n")
        }
        return rebuilt
    }

    fun extractUserAnnotations(body: String): PreservedUserAnnotations {
        val personalNotes = extractUserSection(body, "Personal Notes", USER_NOTES_MARKER, requireCalloutOnLegacyFallback = false)
        val highlights = extractUserSection(body, "Highlights", USER_HIGHLIGHTS_MARKER, requireCalloutOnLegacyFallback = true)
        return PreservedUserAnnotations(
            personalNotesSection = personalNotes,
            highlightsSection = highlights
        )
    }

    fun mergeUserAnnotations(freshBody: String, preserved: PreservedUserAnnotations?): String {
        if (preserved == null) return freshBody
        var result = freshBody.trimEnd()
        if (!preserved.personalNotesSection.isNullOrBlank() && !result.contains(USER_NOTES_MARKER, ignoreCase = true)) {
            val section = preserved.personalNotesSection.trim()
            val tagged = if (section.startsWith(USER_NOTES_MARKER, ignoreCase = true)) section else "$USER_NOTES_MARKER\n$section"
            result = "$result\n\n$tagged"
        }
        if (!preserved.highlightsSection.isNullOrBlank() && !result.contains(USER_HIGHLIGHTS_MARKER, ignoreCase = true)) {
            val section = preserved.highlightsSection.trim()
            val tagged = if (section.startsWith(USER_HIGHLIGHTS_MARKER, ignoreCase = true)) section else "$USER_HIGHLIGHTS_MARKER\n$section"
            result = "$result\n\n$tagged"
        }
        return result
    }

    fun parseHighlightsFromBody(
        body: String,
        clipFile: File? = null,
        clipTitle: String = "",
        clipDomain: String = "",
        clipUrl: String? = null
    ): List<ClipHighlight> {
        val section = extractUserSection(body, "Highlights", USER_HIGHLIGHTS_MARKER, requireCalloutOnLegacyFallback = true)
            ?: return emptyList()
        val results = ArrayList<ClipHighlight>()
        val lines = section.lines()
            .dropWhile { it.trim().equals(USER_HIGHLIGHTS_MARKER, ignoreCase = true) || it.trim().isEmpty() }
            .let { if (it.firstOrNull()?.trim()?.equals("## Highlights", ignoreCase = true) == true) it.drop(1) else it }
        var i = 0
        while (i < lines.size) {
            val trimmed = lines[i].trim()
            if (trimmed.startsWith("> ")) {
                var content = trimmed.removePrefix("> ").trim()
                var color = "yellow"
                val colorTagMatch = Regex("""^\[!(yellow|green|blue|pink)\]\s*(.*)$""", RegexOption.IGNORE_CASE)
                    .find(content)
                if (colorTagMatch != null) {
                    color = colorTagMatch.groupValues[1].lowercase(Locale.ROOT)
                    content = colorTagMatch.groupValues[2].trim()
                }
                val cleanText = content.removeSurrounding("==").trim()
                var note: String? = null
                if (i + 1 < lines.size) {
                    val nextTrim = lines[i + 1].trim()
                    if (nextTrim.startsWith("> Note:", ignoreCase = true)) {
                        note = nextTrim.substringAfter(":").trim().takeIf { it.isNotEmpty() }
                        i++
                    } else if (nextTrim.startsWith("- Note:", ignoreCase = true)) {
                        note = nextTrim.substringAfter(":").trim().takeIf { it.isNotEmpty() }
                        i++
                    }
                }
                if (cleanText.isNotEmpty()) {
                    results.add(
                        ClipHighlight(
                            text = cleanText,
                            note = note,
                            color = color,
                            clipFile = clipFile,
                            clipTitle = clipTitle,
                            clipDomain = clipDomain,
                            clipUrl = clipUrl
                        )
                    )
                }
            }
            i++
        }
        return results
    }

    fun extractPersonalNoteText(body: String): String {
        val section = extractUserSection(body, "Personal Notes", USER_NOTES_MARKER, requireCalloutOnLegacyFallback = false) ?: return ""
        return section.lines()
            .dropWhile { it.trim().equals(USER_NOTES_MARKER, ignoreCase = true) || it.trim().isEmpty() }
            .let { if (it.firstOrNull()?.trim()?.equals("## Personal Notes", ignoreCase = true) == true) it.drop(1) else it }
            .joinToString("\n")
            .trim()
    }

    fun replacePersonalNoteInBody(body: String, newNote: String): String {
        val clean = newNote.trim()
        val stripped = removeUserSection(body, "Personal Notes", USER_NOTES_MARKER, requireCalloutOnLegacyFallback = false).trimEnd()
        if (clean.isEmpty()) return stripped
        val highlights = extractUserSection(stripped, "Highlights", USER_HIGHLIGHTS_MARKER, requireCalloutOnLegacyFallback = true)
        val withoutHighlights = if (highlights != null) {
            removeUserSection(stripped, "Highlights", USER_HIGHLIGHTS_MARKER, requireCalloutOnLegacyFallback = true).trimEnd()
        } else {
            stripped
        }
        return buildString {
            append(withoutHighlights)
            append("\n\n")
            append(USER_NOTES_MARKER)
            append("\n## Personal Notes\n\n")
            append(clean)
            if (!highlights.isNullOrBlank()) {
                append("\n\n")
                append(highlights.trim())
            }
        }
    }
}
