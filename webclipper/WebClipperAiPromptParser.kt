package com.amresalehin.emregallery.pkm.webclipper

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

internal object WebClipperAiPromptParser {

    internal const val BOOKMARK_ENRICHMENT_SYSTEM_PROMPT = DEFAULT_BOOKMARK_ENRICHMENT_SYSTEM_PROMPT

    internal fun previewAiEnrichmentRequest(
        settings: WebClipperSettings,
        systemPromptOverride: String = settings.aiEnrichmentSystemPrompt,
        userPromptOverride: String = settings.aiEnrichmentPrompt,
        sampleExistingTags: List<String> = listOf("research", "android", "reading-list"),
        finalPromptOverride: String = settings.aiEnrichmentFinalPromptOverride
    ): Pair<String, String> {
        val system = systemPromptOverride.trim()
        val customFinal = finalPromptOverride.trim()
        if (customFinal.isNotEmpty()) {
            return system to customFinal
        }
        val existing = if (settings.aiEnrichmentIncludeExistingTags) sampleExistingTags else emptyList()
        val user = buildAiEnrichmentPrompt(
            title = "<Webpage Title>",
            excerpt = "<Cleaned webpage excerpt up to ${settings.aiEnrichmentMaxExcerptChars} chars>",
            template = userPromptOverride,
            existingTags = existing
        )
        return system to user
    }

    internal fun resolveBookmarkFinalPrompt(
        override: String,
        title: String,
        excerpt: String,
        existingTags: List<String> = emptyList()
    ): String {
        val existingTagsCsv = existingTags.joinToString(", ")
        return override.trim()
            .replace("<Webpage Title>", title)
            .replace("{{title}}", title)
            .replace(Regex("<Cleaned webpage excerpt[^>]*>"), Regex.escapeReplacement(excerpt))
            .replace("{{content}}", excerpt)
            .replace("{{existing_tags}}", existingTagsCsv)
    }

    fun collectExistingTagVocabulary(context: Context, limit: Int = 500): List<String> {
        val counts = HashMap<String, Int>()
        val excluded = setOf("web-clip", "quick-note", "image", "pdf", "ocr")
        for (clip in WebClipperStorageDao.listClips(context)) {
            for (tag in normalizeBookmarkTags(clip.tags)) {
                val clean = tag.lowercase(Locale.ROOT)
                if (clean.isNotEmpty() && clean !in excluded) {
                    counts[clean] = (counts[clean] ?: 0) + 1
                }
            }
        }
        return counts.entries
            .sortedByDescending { it.value }
            .take(limit)
            .map { it.key }
    }

    internal fun buildAiEnrichmentPrompt(
        title: String,
        excerpt: String,
        template: String = DEFAULT_BOOKMARK_AI_ENRICHMENT_PROMPT,
        existingTags: List<String> = emptyList()
    ): String {
        val existingTagsCsv = existingTags.joinToString(", ")
        val effectiveTemplate = normalizeBookmarkAiEnrichmentPrompt(template)
        return Regex("""\{\{(title|content|existing_tags)\}\}""").replace(effectiveTemplate) { match ->
            when (match.groupValues[1]) {
                "title" -> title
                "content" -> excerpt
                "existing_tags" -> existingTagsCsv
                else -> match.value
            }
        }
    }

    /**
     * Strips markdown image/URL noise and large code blocks so token budget goes to prose,
     * keeping both the opening and conclusion of long articles.
     */
    internal fun prepareAiExcerpt(markdown: String, maxChars: Int = 0): String {
        val cleaned = markdown
            .replace(Regex("""!\[[^\]]*\]\([^)]+\)"""), "")
            .replace(Regex("""```[\s\S]*?```""")) { m ->
                if (m.value.length > 400) "[code snippet]" else m.value
            }
            .replace(Regex("""\[([^\]]+)\]\(https?://[^)]+\)"""), "$1")
            .replace(Regex("""https?://\S+"""), "")
            .replace(Regex("""\n{3,}"""), "\n\n")
            .replace(Regex("""[ \t]{2,}"""), " ")
            .trim()
        if (maxChars <= 0 || cleaned.length <= maxChars) return cleaned
        val headLen = (maxChars * 0.72).toInt().coerceAtLeast(200)
        val tailLen = (maxChars - headLen - 5).coerceAtLeast(100)
        return cleaned.take(headLen).trimEnd() + "\n...\n" + cleaned.takeLast(tailLen).trimStart()
    }

    /**
     * Resilient JSON parser for LLM enrichment output:
     * - Strips <think>...</think> reasoning blocks and markdown fences
     * - Extracts balanced JSON objects even if commentary contains braces
     * - Accepts tags as an array, JSON-encoded array, or delimited string
     */
    internal fun parseAiEnrichmentJson(
        rawOutput: String,
        maxTags: Int = DEFAULT_BOOKMARK_AI_ENRICHMENT_MAX_TAGS
    ): WebClipperEngine.AiClipEnrichment? {
        val withoutClosedThink = rawOutput
            .replace(Regex("""<think>[\s\S]*?</think>""", RegexOption.IGNORE_CASE), "")
        val withoutThink = if (withoutClosedThink.contains("<think>", ignoreCase = true) &&
            !withoutClosedThink.contains("</think>", ignoreCase = true)
        ) {
            val afterOpen = withoutClosedThink.substringAfter("<think>")
            val braceIdx = afterOpen.indexOf('{')
            if (braceIdx >= 0) afterOpen.substring(braceIdx) else ""
        } else {
            withoutClosedThink
        }
        val stripped = withoutThink
            .replace(Regex("""```(?:json)?""", RegexOption.IGNORE_CASE), "")
            .replace("```", "")
            .trim()
        if (stripped.isEmpty()) return null

        val json = extractFirstEnrichmentJsonObject(stripped)
        if (json == null) {
            return parseAiEnrichmentFallback(stripped, maxTags)
        }

        val keys = json.keys().asSequence().toList()
        val descriptionKey = keys.firstOrNull { it.equals("description", ignoreCase = true) }
            ?: keys.firstOrNull { it.equals("summary", ignoreCase = true) }
        val aiSummary = descriptionKey
            ?.let { json.optString(it) }
            ?.let(::cleanEnrichmentDescription)

        val rawTags = ArrayList<String>()
        val tagsKey = keys.firstOrNull {
            it.equals("tags", ignoreCase = true) ||
                it.equals("keywords", ignoreCase = true) ||
                it.equals("labels", ignoreCase = true)
        }
        when (val tagsValue = tagsKey?.let { json.opt(it) }) {
            is JSONArray -> {
                for (i in 0 until tagsValue.length()) {
                    val item = tagsValue.optString(i).trim()
                    if (item.isNotBlank() && !item.equals("null", ignoreCase = true)) {
                        appendSplitTagTokens(item, rawTags)
                    }
                }
            }
            is String -> {
                val tagText = tagsValue.trim()
                if (tagText.startsWith("[")) {
                    val embeddedArray = runCatching { JSONArray(tagText) }.getOrNull()
                    if (embeddedArray != null) {
                        for (i in 0 until embeddedArray.length()) {
                            val item = embeddedArray.optString(i).trim()
                            if (item.isNotBlank() && !item.equals("null", ignoreCase = true)) {
                                appendSplitTagTokens(item, rawTags)
                            }
                        }
                    } else {
                        appendSplitTagTokens(tagText.trim('[', ']'), rawTags)
                    }
                } else if (tagText.isNotEmpty()) {
                    appendSplitTagTokens(tagText, rawTags)
                }
            }
        }

        val tags = normalizeBookmarkTags(rawTags)
            .map { it.lowercase(Locale.ROOT) }
            .filter { it.length <= 32 }
            .take(maxTags.coerceIn(1, 200))

        if (aiSummary == null && tags.isEmpty()) return null
        return WebClipperEngine.AiClipEnrichment(summary = aiSummary, tags = tags)
    }

    private fun cleanEnrichmentDescription(raw: String?): String? {
        if (raw == null) return null
        val normalized = raw
            .replace("\r\n", "\n")
            .replace("\r", "\n")
            .replace(Regex("""\n{3,}"""), "\n\n")
            .trim()
        if (normalized.isEmpty() || normalized.equals("null", ignoreCase = true)) return null
        return normalized
    }

    private fun appendSplitTagTokens(raw: String, out: MutableList<String>) {
        raw.split(Regex("[,;\\n]+"))
            .map { it.trim().trim('"', '\'').trimStart('-', '*', '•').trim() }
            .filter { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
            .forEach { out.add(it) }
    }

    private fun repairEnrichmentJson(rawJson: String): String {
        // 1. Escape raw newlines/tabs inside JSON string literals.
        val escapedStrings = buildString(rawJson.length + 16) {
            var inStr = false
            var esc = false
            for (c in rawJson) {
                if (inStr) {
                    if (esc) {
                        append(c)
                        esc = false
                    } else when (c) {
                        '\\' -> {
                            append(c)
                            esc = true
                        }
                        '"' -> {
                            append(c)
                            inStr = false
                        }
                        '\n' -> append("\\n")
                        '\r' -> {}
                        '\t' -> append("\\t")
                        else -> append(c)
                    }
                } else {
                    if (c == '"') inStr = true
                    append(c)
                }
            }
        }
        // 2. Quote unquoted comma-separated tokens inside "tags": [ ... ].
        val tagsArrayRegex = Regex(
            """("(?:tags|keywords|labels)"\s*:\s*\[)([^\]]*)(\])""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        val quotedTags = tagsArrayRegex.replace(escapedStrings) { m ->
            val inner = m.groupValues[2].trim()
            if (inner.isEmpty() || inner.startsWith('"')) {
                m.value
            } else {
                val items = inner.split(Regex("[,;\n]+"))
                    .map { it.trim().trim('"', '\'').trim() }
                    .filter { it.isNotEmpty() }
                    .joinToString(",") { JSONObject.quote(it) }
                "${m.groupValues[1]}$items${m.groupValues[3]}"
            }
        }
        // 3. Remove trailing commas before closing } or ].
        return quotedTags.replace(Regex(""",\s*([}\]])"""), "$1")
    }

    private fun parseAiEnrichmentFallback(stripped: String, maxTags: Int): WebClipperEngine.AiClipEnrichment? {
        val descMatch = Regex(
            """"(?:description|summary)"\s*:\s*"((?:\\.|[^"\\])*)"""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        ).find(stripped) ?: Regex(
            """"(?:description|summary)"\s*:\s*"((?:\\.|[^"\\])*)""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        ).find(stripped)

        val aiSummary = descMatch?.groupValues?.getOrNull(1)
            ?.replace("\\n", "\n")
            ?.replace("\\\"", "\"")
            ?.replace("\\\\", "\\")
            ?.let(::cleanEnrichmentDescription)

        val rawTags = ArrayList<String>()
        val tagsArrayMatch = Regex(
            """"(?:tags|keywords|labels)"\s*:\s*\[([^\]]*)\]?""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        ).find(stripped)
        if (tagsArrayMatch != null) {
            appendSplitTagTokens(tagsArrayMatch.groupValues[1], rawTags)
        } else {
            val tagsStringMatch = Regex(
                """"(?:tags|keywords|labels)"\s*:\s*"([^"]*)"""",
                setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
            ).find(stripped)
            if (tagsStringMatch != null) {
                appendSplitTagTokens(tagsStringMatch.groupValues[1], rawTags)
            }
        }

        val tags = normalizeBookmarkTags(rawTags)
            .map { it.lowercase(Locale.ROOT) }
            .filter { it.length <= 32 }
            .take(maxTags.coerceIn(1, 200))

        if (aiSummary == null && tags.isEmpty()) return null
        return WebClipperEngine.AiClipEnrichment(summary = aiSummary, tags = tags)
    }

    private fun extractFirstEnrichmentJsonObject(text: String): JSONObject? {
        var idx = 0
        while (idx < text.length) {
            val start = text.indexOf('{', idx)
            if (start < 0) break
            var depth = 0
            var inString = false
            var escaped = false
            var end = -1
            for (i in start until text.length) {
                val c = text[i]
                if (inString) {
                    if (escaped) {
                        escaped = false
                    } else if (c == '\\') {
                        escaped = true
                    } else if (c == '"') {
                        inString = false
                    }
                } else {
                    when (c) {
                        '"' -> inString = true
                        '{' -> depth++
                        '}' -> {
                            depth--
                            if (depth == 0) {
                                end = i
                                break
                            }
                        }
                    }
                }
            }
            if (end > start) {
                val slice = text.substring(start, end + 1)
                val candidate = runCatching { JSONObject(slice) }.getOrNull()
                    ?: runCatching { JSONObject(repairEnrichmentJson(slice)) }.getOrNull()
                if (candidate != null) {
                    fun hasEnrichmentKeys(obj: JSONObject): Boolean =
                        obj.keys().asSequence().any { key ->
                            key.equals("description", ignoreCase = true) ||
                                key.equals("summary", ignoreCase = true) ||
                                key.equals("tags", ignoreCase = true) ||
                                key.equals("keywords", ignoreCase = true) ||
                                key.equals("labels", ignoreCase = true)
                        }
                    if (hasEnrichmentKeys(candidate)) return candidate
                    for (wrapperKey in listOf("result", "data", "response", "output")) {
                        val nested = candidate.optJSONObject(wrapperKey)
                        if (nested != null && hasEnrichmentKeys(nested)) return nested
                    }
                }
                idx = end + 1
            } else {
                idx = start + 1
            }
        }
        return null
    }
}
