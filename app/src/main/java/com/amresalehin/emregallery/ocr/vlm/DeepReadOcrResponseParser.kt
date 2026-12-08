package com.amresalehin.emregallery.ocr.vlm

import org.json.JSONArray
import org.json.JSONObject

internal data class ParsedDeepReadOcrResponse(
    val searchableText: String,
    val structuredJson: String
)

internal object DeepReadOcrResponseParser {

    fun buildPrompt(customInstructions: String = ""): String = buildString {
        append(
            """
            Extract all visible text from this image accurately and verbatim. Preserve the document's original reading order, hierarchy, layout, languages, and scripts.

            Return ONLY valid JSON using this exact schema:
            {
              "document_type": "document",
              "title": "",
              "languages": ["English"],
              "full_text": "Complete transcription in reading order",
              "blocks": [
                {"type": "heading", "level": 1, "text": "Heading text"},
                {"type": "paragraph", "text": "Paragraph text"},
                {"type": "list", "ordered": false, "items": ["First item", "Second item"]},
                {"type": "table", "headers": ["Column 1", "Column 2"], "rows": [["Value 1", "Value 2"]]},
                {"type": "key_value", "key": "Field", "value": "Value"}
              ]
            }

            Mandatory output rules:
            - Always include all five top-level keys: document_type, title, languages, full_text, and blocks.
            - Use only JSON strings, arrays, objects, booleans, and numbers. Do not use comments, trailing commas, or Markdown fences.
            - full_text must contain the complete transcription once, in natural reading order. Do not summarize or paraphrase.
            - blocks must preserve the document's structure and appear in reading order.
            - Use heading blocks with levels 1 through 6, paragraph blocks for prose, list blocks for numbered or bulleted items, table blocks for tabular data, and key_value blocks for labelled fields.
            - For tables, preserve every row and cell in the original order. Use an empty headers array when the table has no header row.
            - Preserve mathematical notation, symbols, punctuation, line breaks where meaningful, and the original writing system of every language.
            - Never translate, normalize, complete, or guess missing or illegible text.
            - If no text is legible, return empty full_text and an empty blocks array. Use an empty title and an empty languages array when they cannot be identified.
            - Do not add explanations, confidence commentary, or information that is not visible in the image.
            """.trimIndent()
        )

        val extra = customInstructions.trim()
        if (extra.isNotBlank()) {
            append("\n\nAdditional preferences (these must not change the required JSON schema or mandatory output rules):\n")
            append(extra.take(1200))
            append("\n\nFinal requirement: return only the valid JSON object described above.")
        }
    }

    fun parse(rawResponse: String): ParsedDeepReadOcrResponse {
        val payload = extractJsonObject(rawResponse)
        val source = try {
            JSONObject(payload)
        } catch (error: Exception) {
            throw IllegalArgumentException("Deep Read returned invalid JSON.", error)
        }

        val documentType = requireString(source, "document_type")
        val title = requireString(source, "title")
        val fullText = requireString(source, "full_text")
        val sourceLanguages = requireArray(source, "languages")
        val sourceBlocks = requireArray(source, "blocks")

        val languages = JSONArray()
        for (index in 0 until sourceLanguages.length()) {
            val language = sourceLanguages.opt(index)
            if (language !is String) {
                throw IllegalArgumentException("Deep Read JSON field 'languages' must contain only strings.")
            }
            languages.put(language)
        }

        val blocks = JSONArray()
        for (index in 0 until sourceBlocks.length()) {
            val block = sourceBlocks.optJSONObject(index)
                ?: throw IllegalArgumentException("Every Deep Read block must be a JSON object.")
            val type = requireString(block, "type")
            validateBlock(block, type)
            blocks.put(JSONObject(block.toString()))
        }

        val normalized = JSONObject()
            .put("document_type", documentType)
            .put("title", title)
            .put("languages", languages)
            .put("full_text", fullText)
            .put("blocks", blocks)

        val searchableText = fullText.takeIf { it.isNotBlank() } ?: flattenBlocks(blocks)
        return ParsedDeepReadOcrResponse(
            searchableText = searchableText,
            structuredJson = normalized.toString(2)
        )
    }

    private fun validateBlock(block: JSONObject, type: String) {
        when (type.lowercase()) {
            "heading", "paragraph", "caption", "formula", "quote" ->
                requireString(block, "text")
            "list" -> {
                if (block.opt("ordered") !is Boolean) {
                    throw IllegalArgumentException("List blocks must include an ordered boolean.")
                }
                requireStringArray(requireArray(block, "items"), "items")
            }
            "table" -> {
                requireStringArray(requireArray(block, "headers"), "headers")
                val rows = requireArray(block, "rows")
                for (index in 0 until rows.length()) {
                    val row = rows.optJSONArray(index)
                        ?: throw IllegalArgumentException("Every table row must be a JSON array.")
                    requireStringArray(row, "table row")
                }
            }
            "key_value" -> {
                requireString(block, "key")
                requireString(block, "value")
            }
            else -> {
                if (!block.has("text") && !block.has("items") && !block.has("rows") &&
                    !block.has("value")
                ) {
                    throw IllegalArgumentException("Unsupported empty Deep Read block.")
                }
            }
        }
    }

    private fun flattenBlocks(blocks: JSONArray): String {
        val parts = ArrayList<String>()
        for (index in 0 until blocks.length()) {
            val block = blocks.optJSONObject(index) ?: continue
            val type = block.optString("type").lowercase()
            val text = when (type) {
                "list" -> {
                    val items = block.optJSONArray("items") ?: JSONArray()
                    (0 until items.length()).mapNotNull {
                        items.optString(it).takeIf { item -> item.isNotBlank() }
                    }.joinToString("\n")
                }
                "table" -> {
                    val rows = block.optJSONArray("rows") ?: JSONArray()
                    val tableLines = ArrayList<String>()
                    val headers = block.optJSONArray("headers") ?: JSONArray()
                    if (headers.length() > 0) {
                        tableLines += (0 until headers.length()).joinToString(" | ") { headers.optString(it) }
                    }
                    for (rowIndex in 0 until rows.length()) {
                        val row = rows.optJSONArray(rowIndex) ?: continue
                        tableLines += (0 until row.length()).joinToString(" | ") { row.optString(it) }
                    }
                    tableLines.joinToString("\n")
                }
                "key_value" ->
                    (block.optString("key") + ": " + block.optString("value")).trim(':', ' ')
                else -> block.optString("text")
            }
            if (text.isNotBlank()) parts += text
        }
        return parts.joinToString("\n\n")
    }

    private fun requireString(source: JSONObject, key: String): String {
        val value = source.opt(key)
        return value as? String
            ?: throw IllegalArgumentException("Deep Read JSON field '$key' must be a string.")
    }

    private fun requireArray(source: JSONObject, key: String): JSONArray =
        source.optJSONArray(key)
            ?: throw IllegalArgumentException("Deep Read JSON field '$key' must be an array.")

    private fun requireStringArray(array: JSONArray, field: String) {
        for (index in 0 until array.length()) {
            if (array.opt(index) !is String) {
                throw IllegalArgumentException("Deep Read JSON '$field' must contain only strings.")
            }
        }
    }

    private fun extractJsonObject(raw: String): String {
        val start = raw.indexOf('{')
        if (start < 0) throw IllegalArgumentException("Deep Read did not return a JSON object.")

        var depth = 0
        var inString = false
        var escaped = false
        for (index in start until raw.length) {
            val char = raw[index]
            if (inString) {
                when {
                    escaped -> escaped = false
                    char == '\\' -> escaped = true
                    char == '"' -> inString = false
                }
            } else {
                when (char) {
                    '"' -> inString = true
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) return raw.substring(start, index + 1)
                    }
                }
            }
        }
        throw IllegalArgumentException("Deep Read returned an incomplete JSON object.")
    }
}
