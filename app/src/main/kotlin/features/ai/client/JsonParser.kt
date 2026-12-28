package com.amresalehin.emregallery.ai.client

import com.amresalehin.emregallery.core.catalog.MetadataNameNormalizer
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import com.amresalehin.emregallery.ai.settings.*

/**
 * Resilient JSON and fallback text parser for vision analysis responses
 * (handles `<think>` blocks, Markdown fences, raw control chars, and truncated JSON).
 */
internal object CustomAiAnalysisJsonParser {

    internal fun parseAnalysisJson(
        mediaUri: String,
        rawText: String,
        modelUsed: String
    ): AiMediaAnalysis {
        val parsedObj = runCatching { extractJsonObject(rawText) }.getOrNull()
        if (parsedObj != null) {
            val rawTitle = parsedObj.optString("title", "").trim()
            val description = parsedObj.optString("description", "").trim()
            val collections = parseCollectionNames(parsedObj)
            val tags = parseTagNames(parsedObj)
            if (rawTitle.isBlank() && description.isBlank() && tags.isEmpty() && collections.isEmpty()) {
                throw IllegalArgumentException("Model returned an empty analysis payload.")
            }
            val title = rawTitle.ifBlank { "Analyzed Image" }
            return AiMediaAnalysis(
                mediaUri = mediaUri,
                title = title,
                description = description,
                tags = tags,
                suggestedCollection = collections.firstOrNull().orEmpty(),
                suggestedCollections = collections,
                modelUsed = modelUsed,
                analyzedAtMillis = System.currentTimeMillis(),
                status = AiMediaAnalysis.STATUS_COMPLETED
            )
        }

        // Fallback for providers that reply in plain text or truncated JSON.
        val cleaned = stripThinkingBlocksStatic(rawText)
            .trim()
            .removePrefix("```json")
            .removePrefix("```JSON")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val salvagedDesc = Regex("""(?:"description")\s*:\s*"([^"]+)""")
            .find(cleaned)?.groupValues?.getOrNull(1)?.trim()
            ?: cleaned.takeIf { it.isNotBlank() && !it.startsWith("{") }
            ?: error("Model did not return valid JSON or readable text.")
        val salvagedTitle = Regex("""(?:"title")\s*:\s*"([^"]+)""")
            .find(cleaned)?.groupValues?.getOrNull(1)?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: salvagedDesc.substringBefore('.').trim().take(60).ifBlank { "Analyzed Image" }
        return AiMediaAnalysis(
            mediaUri = mediaUri,
            title = salvagedTitle,
            description = salvagedDesc,
            tags = emptyList(),
            suggestedCollection = "",
            suggestedCollections = emptyList(),
            modelUsed = modelUsed,
            analyzedAtMillis = System.currentTimeMillis(),
            status = AiMediaAnalysis.STATUS_COMPLETED
        )
    }

    private fun parseTagNames(obj: JSONObject): List<String> {
        val rawTags = obj.opt("tags") ?: obj.opt("tag")
        val candidates = when (rawTags) {
            is JSONArray -> buildList {
                for (index in 0 until rawTags.length()) {
                    val item = rawTags.optString(index, "")
                    if (item.contains(',') || item.contains(';') || item.contains('\n')) {
                        addAll(item.split(',', ';', '\n'))
                    } else {
                        add(item)
                    }
                }
            }
            is String -> rawTags.split(',', ';', '\n')
            else -> emptyList()
        }
        return MetadataNameNormalizer.normalizeTags(candidates)
    }

    private fun parseCollectionNames(obj: JSONObject): List<String> {
        val rawCollections = obj.opt("collections")
            ?: obj.opt("collection")
            ?: obj.opt("albums")
            ?: obj.opt("album")
            ?: obj.opt("suggested_collections")
            ?: obj.opt("suggested_collection")
        val candidates = when (rawCollections) {
            is JSONArray -> buildList {
                for (index in 0 until rawCollections.length()) {
                    add(rawCollections.optString(index, ""))
                }
            }
            is String -> listOf(rawCollections)
            else -> emptyList()
        }
        return MetadataNameNormalizer.normalizeCollectionNames(candidates)
    }

    internal fun extractJsonObject(rawText: String): JSONObject {
        val withoutThinking = stripThinkingBlocksStatic(rawText)
        val cleaned = withoutThinking.trim()
            .removePrefix("```json")
            .removePrefix("```JSON")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val start = cleaned.indexOf('{')
        val end = cleaned.lastIndexOf('}')
        val slice = if (start >= 0 && end > start) cleaned.substring(start, end + 1) else cleaned
        try {
            return JSONObject(slice)
        } catch (original: JSONException) {
            val escapedNewlines = escapeRawControlCharsInJsonStrings(slice)
            if (escapedNewlines != slice) {
                runCatching { JSONObject(escapedNewlines) }.getOrNull()?.let { return it }
            }
            // Some models return token-limited JSON. Salvage complete leading fields
            // instead of discarding an otherwise useful analysis.
            for (candidate in TruncatedJson.repairCandidates(escapeRawControlCharsInJsonStrings(cleaned))) {
                try {
                    return JSONObject(candidate)
                } catch (_: JSONException) {
                    // try the next, less complete candidate
                }
            }
            throw original
        }
    }

    private fun escapeRawControlCharsInJsonStrings(raw: String): String {
        val sb = StringBuilder(raw.length + 16)
        var inStr = false
        var escaped = false
        for (c in raw) {
            if (inStr) {
                if (escaped) {
                    sb.append(c)
                    escaped = false
                } else when (c) {
                    '\\' -> {
                        sb.append(c)
                        escaped = true
                    }
                    '"' -> {
                        sb.append(c)
                        inStr = false
                    }
                    '\n' -> sb.append("\\n")
                    '\r' -> {}
                    '\t' -> sb.append("\\t")
                    else -> sb.append(c)
                }
            } else {
                if (c == '"') inStr = true
                sb.append(c)
            }
        }
        return sb.toString()
    }

    private fun stripThinkingBlocksStatic(raw: String): String {
        val withoutClosedThink = raw.replace(
            Regex("""<think>[\s\S]*?</think>""", RegexOption.IGNORE_CASE),
            ""
        )
        val closingTag = "</think>"
        val lastCloseIdx = withoutClosedThink.lastIndexOf(closingTag, ignoreCase = true)
        val withoutStrayClose = if (lastCloseIdx >= 0) {
            withoutClosedThink.substring(lastCloseIdx + closingTag.length)
        } else {
            withoutClosedThink
        }
        return withoutStrayClose.replace(
            Regex("""<think>[\s\S]*$""", RegexOption.IGNORE_CASE),
            ""
        )
    }
}
