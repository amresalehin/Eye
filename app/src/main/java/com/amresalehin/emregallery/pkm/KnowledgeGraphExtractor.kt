package com.amresalehin.emregallery.pkm

import android.content.Context
import com.amresalehin.emregallery.ai.AiChatMessage
import com.amresalehin.emregallery.ai.CustomAiClient
import com.amresalehin.emregallery.data.preferences.AiFeatureSlot
import com.amresalehin.emregallery.data.preferences.AiPreferencesManager
import com.amresalehin.emregallery.ocr.vlm.LocalVlmVisionAnalyzer
import com.amresalehin.emregallery.semantic.MediaKnowledgeStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File

data class ExtractedTriple(
    val subject: String,
    val subjectKind: GraphNodeKind,
    val relation: GraphRelationType,
    val obj: String,
    val objectKind: GraphNodeKind,
    val description: String = ""
)

data class GraphEnrichResult(
    val triplesAdded: Int,
    val usedLlm: Boolean,
    val message: String
)

/**
 * Hybrid entity-and-relation extractor ported from `paulvisciano/knowledge-graph`'s
 * LightRAG extraction pipeline and extended with zero-latency deterministic concept
 * extraction + on-demand LLM enrichment using the app's configured AI provider.
 */
object KnowledgeGraphExtractor {

    private val HEADING_REGEX = Regex("""(?m)^#{1,3}\s+([^\n#]{3,64})$""")
    private val TITLE_PHRASE_REGEX = Regex("""\b([A-Z][a-z]{2,}(?:\s+(?:of|and|the|in|for|on)?\s*[A-Z][a-z]{2,}){1,3})\b""")
    private val ISO_DATE_REGEX = Regex("""\b(19\d{2}|20\d{2})-(0[1-9]|1[0-2])-(0[1-9]|[12]\d|3[01])\b""")

    private val STOP_PHRASES = setOf(
        "The", "This", "That", "These", "Those", "Table of Contents", "Introduction",
        "Conclusion", "Summary", "References", "Appendix", "Chapter", "Section",
        "Note", "Notes", "Overview", "Details", "Example", "Examples"
    )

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

    /**
     * Zero-LLM, deterministic structural concept extractor for offline indexing.
     * Extracts Markdown headings, recurring multi-word proper concepts, and explicit ISO dates
     * so separate documents discussing the same topic automatically link via shared CONCEPT nodes.
     */
    fun extractHeuristicTriples(
        docTitle: String,
        sourceText: String,
        maxConcepts: Int = 8
    ): List<ExtractedTriple> {
        val cleanTitle = docTitle.substringBeforeLast('.').trim()
        if (cleanTitle.length < 2 || sourceText.isBlank()) return emptyList()

        val sample = sourceText.take(12000)
        val conceptScores = LinkedHashMap<String, Int>()

        // 1. Markdown headings are strong topic anchors
        for (m in HEADING_REGEX.findAll(sample)) {
            val heading = m.groupValues[1].trim().trimEnd(':', '.', '-')
            if (heading.length in 3..48 &&
                !heading.equals(cleanTitle, ignoreCase = true) &&
                heading !in STOP_PHRASES &&
                !heading.startsWith("http", ignoreCase = true)
            ) {
                conceptScores[heading] = (conceptScores[heading] ?: 0) + 5
            }
        }

        // 2. Recurring multi-word proper noun phrases (e.g. "Sarkaria Commission", "Renal Physiology")
        val phraseCounts = HashMap<String, Int>()
        for (m in TITLE_PHRASE_REGEX.findAll(sample)) {
            val phrase = m.groupValues[1].trim()
            if (phrase.length in 5..44 &&
                !phrase.equals(cleanTitle, ignoreCase = true) &&
                phrase !in STOP_PHRASES
            ) {
                phraseCounts[phrase] = (phraseCounts[phrase] ?: 0) + 1
            }
        }
        for ((phrase, count) in phraseCounts) {
            if (count >= 2) {
                conceptScores[phrase] = (conceptScores[phrase] ?: 0) + count * 2
            }
        }

        val topConcepts = conceptScores.entries
            .sortedByDescending { it.value }
            .take(maxConcepts)
            .map { it.key }

        val triples = ArrayList<ExtractedTriple>(topConcepts.size + 4)
        for (concept in topConcepts) {
            triples.add(
                ExtractedTriple(
                    subject = cleanTitle,
                    subjectKind = GraphNodeKind.CONCEPT,
                    relation = GraphRelationType.APPEARS_IN,
                    obj = concept,
                    objectKind = GraphNodeKind.CONCEPT
                )
            )
        }

        // Link top co-occurring concepts so related topics cluster tightly
        val coLimit = minOf(topConcepts.size, 4)
        for (i in 0 until coLimit) {
            for (j in i + 1 until coLimit) {
                triples.add(
                    ExtractedTriple(
                        subject = topConcepts[i],
                        subjectKind = GraphNodeKind.CONCEPT,
                        relation = GraphRelationType.CO_OCCURS,
                        obj = topConcepts[j],
                        objectKind = GraphNodeKind.CONCEPT
                    )
                )
            }
        }

        // 3. Explicit ISO dates
        val seenDates = LinkedHashSet<String>()
        for (m in ISO_DATE_REGEX.findAll(sample)) {
            if (seenDates.size >= 3) break
            seenDates.add(m.value)
        }
        for (date in seenDates) {
            triples.add(
                ExtractedTriple(
                    subject = cleanTitle,
                    subjectKind = GraphNodeKind.CONCEPT,
                    relation = GraphRelationType.MENTIONS_DATE,
                    obj = date,
                    objectKind = GraphNodeKind.DATE
                )
            )
        }

        return triples
    }

    fun ingestHeuristicTriples(
        context: Context,
        sourceUri: String,
        docTitle: String,
        sourceText: String
    ): Int {
        val triples = extractHeuristicTriples(docTitle = docTitle, sourceText = sourceText)
        if (triples.isEmpty()) return 0
        return KnowledgeGraphStore.getInstance(context).upsertExtractedTriples(
            sourceUri = sourceUri,
            triples = triples
        )
    }

    fun ingestTriplesFromLlmJson(
        context: Context,
        sourceUri: String,
        rawLlmResponse: String
    ): Int {
        val triples = parseLlmJson(rawLlmResponse)
        if (triples.isEmpty()) return 0
        return KnowledgeGraphStore.getInstance(context).upsertExtractedTriples(
            sourceUri = sourceUri,
            triples = triples
        )
    }

    /**
     * Enriches a specific source URI in [KnowledgeGraphStore] using the user's configured
     * AI provider (`AiFeatureSlot.ASK_EMRE`), falling back cleanly to heuristic extraction
     * if no remote LLM is configured or reachable.
     */
    suspend fun enrichSource(
        context: Context,
        sourceUri: String,
        docTitle: String
    ): GraphEnrichResult = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val text = resolveSourceText(appCtx, sourceUri)
        if (text.isNullOrBlank()) {
            return@withContext GraphEnrichResult(0, false, "No indexed text found")
        }

        val remoteConfig = runCatching {
            AiPreferencesManager(appCtx).currentConfigFor(AiFeatureSlot.ASK_EMRE)
        }.getOrNull()
        val cloudReady = remoteConfig != null &&
            remoteConfig.enabled &&
            remoteConfig.isConfigured &&
            !LocalVlmVisionAnalyzer.isOnDeviceEndpoint(remoteConfig.baseUrl)

        if (cloudReady && remoteConfig != null) {
            val prompt = buildExtractionPrompt(text, maxTriples = 14)
            val sb = StringBuilder()
            val result = runCatching {
                CustomAiClient().streamChat(
                    config = remoteConfig,
                    messages = listOf(AiChatMessage(role = "user", content = prompt)),
                    systemPrompt = "You are a precise knowledge graph triple extractor. Output only valid JSON.",
                    temperature = 0.1,
                    maxTokens = 900,
                    onDelta = { delta -> sb.append(delta) }
                )
            }.getOrNull()

            if (result != null && result.isSuccess) {
                val raw = result.getOrNull().orEmpty().ifBlank { sb.toString() }
                val count = ingestTriplesFromLlmJson(appCtx, sourceUri, raw)
                if (count > 0) {
                    return@withContext GraphEnrichResult(count, true, "Added $count AI links")
                }
            }
        }

        val heuristicCount = ingestHeuristicTriples(appCtx, sourceUri, docTitle, text)
        GraphEnrichResult(
            triplesAdded = heuristicCount,
            usedLlm = false,
            message = if (heuristicCount > 0) "Added $heuristicCount local links" else "No new concepts found"
        )
    }

    private fun resolveSourceText(context: Context, sourceUri: String): String? {
        val fromStore = runCatching {
            MediaKnowledgeStore.getInstance(context).getDocumentFullText(sourceUri)
        }.getOrNull()
        if (!fromStore.isNullOrBlank()) return fromStore

        val localPath = KnowledgeUri.extractLocalPath(sourceUri)
        if (!localPath.isNullOrBlank()) {
            val file = File(localPath)
            if (file.exists() && file.isFile && file.length() in 1L..2_000_000L) {
                return runCatching { file.readText() }.getOrNull()
            }
        }
        return null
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
