package com.amresalehin.emregallery.pkm.webclipper

import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.nodes.Document

/**
 * JSON-LD, OpenGraph, and HTML `<meta>` tag metadata extractor for clipped web pages.
 */
internal object ReadItLaterMetadataExtractor {

    data class JsonLdMeta(
        val title: String? = null,
        val description: String? = null,
        val author: String? = null,
        val imageUrl: String? = null,
        val siteName: String? = null,
        val publishedIso: String? = null
    )

    fun extractJsonLdMetadata(doc: Document): JsonLdMeta {
        var title: String? = null
        var description: String? = null
        var author: String? = null
        var imageUrl: String? = null
        var siteName: String? = null
        var publishedIso: String? = null

        val scripts = doc.select("script[type=application/ld+json]")
        for (script in scripts) {
            val raw = script.data().trim()
            if (raw.isEmpty()) continue
            val objects = flattenJsonLd(raw)
            for (obj in objects) {
                if (title == null) {
                    title = ReadItLaterParserUtils.firstNonBlank(obj.optString("headline"), obj.optString("name"))
                }
                if (description == null) {
                    description = obj.optString("description").trim().takeIf { it.isNotBlank() }
                }
                if (publishedIso == null) {
                    publishedIso = ReadItLaterParserUtils.firstNonBlank(obj.optString("datePublished"), obj.optString("uploadDate"))
                }
                if (author == null) {
                    author = extractJsonLdAuthor(obj.opt("author"))
                }
                if (imageUrl == null) {
                    imageUrl = extractJsonLdImage(obj.opt("image"))
                }
                if (siteName == null) {
                    val pub = obj.optJSONObject("publisher")
                    siteName = pub?.optString("name")?.trim()?.takeIf { it.isNotBlank() }
                }
            }
        }
        return JsonLdMeta(title, description, author, imageUrl, siteName, publishedIso)
    }

    private fun flattenJsonLd(raw: String): List<JSONObject> {
        val result = ArrayList<JSONObject>()
        fun collect(any: Any?) {
            when (any) {
                is JSONObject -> {
                    result.add(any)
                    any.optJSONArray("@graph")?.let { collect(it) }
                }
                is JSONArray -> {
                    for (i in 0 until any.length()) collect(any.opt(i))
                }
            }
        }
        runCatching {
            val trimmed = raw.trim()
            if (trimmed.startsWith("[")) collect(JSONArray(trimmed))
            else if (trimmed.startsWith("{")) collect(JSONObject(trimmed))
        }
        return result
    }

    private fun extractJsonLdAuthor(any: Any?): String? = when (any) {
        is String -> any.trim().takeIf { it.isNotBlank() }
        is JSONObject -> any.optString("name").trim().takeIf { it.isNotBlank() }
        is JSONArray -> (0 until any.length()).firstNotNullOfOrNull { extractJsonLdAuthor(any.opt(it)) }
        else -> null
    }

    private fun extractJsonLdImage(any: Any?): String? = when (any) {
        is String -> any.trim().takeIf { it.startsWith("http") }
        is JSONObject -> any.optString("url").trim().takeIf { it.startsWith("http") }
        is JSONArray -> (0 until any.length()).firstNotNullOfOrNull { extractJsonLdImage(any.opt(it)) }
        else -> null
    }

    fun metaContent(doc: Document, attrName: String, attrValue: String): String? {
        return doc.selectFirst("meta[$attrName=\"$attrValue\"]")
            ?.attr("content")
            ?.trim()
            ?.takeIf { it.isNotBlank() }
    }
}
