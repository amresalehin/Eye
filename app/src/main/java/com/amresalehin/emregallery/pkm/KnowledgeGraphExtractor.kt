package com.amresalehin.emregallery.pkm

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class ExtractedTriple(
    val subject: String,
    val subjectKind: GraphNodeKind,
    val relation: GraphRelationType,
    val obj: String,
    val objectKind: GraphNodeKind,
    val description: String = ""
)

/**
 * Lightweight JSON entity-and-relation extractor ported from
 * `paulvisciano/knowledge-graph`'s LightRAG extraction pipeline and optimized
 * for compact on-device SLMs/VLMs on Android.
 *
 * Pass [buildExtractionPrompt] to your existing local/cloud LLM or VLM, then feed
 * the raw response into [ingestTriplesFromLlmJson] to persist structured triples
 * directly into [KnowledgeGraphStore].
 */
object KnowledgeGraphExtractor {

    fun buildExtractionPrompt(sourceText: String, maxTriples: Int = 12): String = buildString {
        appendLine("Extract up to $maxTriples factual entities and relationships from the text below.")
        appendLine("Return ONLY a compact JSON array of objects with keys:")
        appendLine("  s (subject), sk (person|location|event|concept|date), r (features_person|taken_at|taken_on|appears_in|mentions_date|co_occurs), o (object), ok (person|location|event|concept|date), d (short note).")
        appendLine("Do not invent facts. If nothing concrete exists, return [].")
        appendLine()
        appendLine("TEXT:")
        append(sourceText.take(2800))
    }

    fun parseLlmJson(rawResponse: String): List<ExtractedTriple> {
        val start = rawResponse.indexOf('[')
        val end = rawResponse.lastIndexOf(']')
        if (start < 0 || end <= start) return emptyList()
        val jsonSlice = rawResponse.substring(start, end + 1)
        val arr = runCatching { JSONArray(jsonSlice) }.getOrNull() ?: return emptyList()

        val out = ArrayList<ExtractedTriple>(arr.length())
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val s = item.optString("s").trim()
            val o = item.optString("o").trim()
            if (s.length < 2 || o.length < 2 || s.equals(o, ignoreCase = true)) continue
            out.add(
                ExtractedTriple(
                    subject = s,
                    subjectKind = parseKind(item.optString("sk")),
                    relation = parseRelation(item.optString("r")),
                    obj = o,
                    objectKind = parseKind(item.optString("ok")),
                    description = item.optString("d").trim().take(160)
                )
            )
        }
        return out
    }

    fun ingestTriplesFromLlmJson(
        context: Context,
        sourceUri: String,
        rawLlmResponse: String
    ): Int {
        val triples = parseLlmJson(rawLlmResponse)
        if (triples.isEmpty()) return 0
        val graph = KnowledgeGraphStore.getInstance(context)
        val concepts = LinkedHashSet<String>()
        for (t in triples) {
            concepts.add(t.subject)
            concepts.add(t.obj)
        }
        graph.linkVisualEntitiesToPhoto(
            mediaUri = sourceUri,
            concepts = concepts
        )
        return triples.size
    }

    private fun parseKind(raw: String?): GraphNodeKind = when (raw?.trim()?.lowercase()) {
        "person" -> GraphNodeKind.PERSON
        "location", "place" -> GraphNodeKind.LOCATION
        "event" -> GraphNodeKind.EVENT
        "date" -> GraphNodeKind.DATE
        else -> GraphNodeKind.CONCEPT
    }

    private fun parseRelation(raw: String?): GraphRelationType = when (raw?.trim()?.lowercase()) {
        "features_person" -> GraphRelationType.FEATURES_PERSON
        "taken_at" -> GraphRelationType.TAKEN_AT
        "taken_on" -> GraphRelationType.TAKEN_ON
        "mentions_date" -> GraphRelationType.MENTIONS_DATE
        "co_occurs" -> GraphRelationType.CO_OCCURS
        else -> GraphRelationType.APPEARS_IN
    }
}
