package com.amresalehin.emre.ai.connections

import android.content.Context
import com.amresalehin.emre.ai.client.AiChatMessage
import com.amresalehin.emre.ai.client.AiClient
import com.amresalehin.emre.core.preferences.AiFeatureSlot
import com.amresalehin.emre.core.preferences.AiPreferencesManager
import com.amresalehin.emre.core.preferences.EmreLimitsConfig
import com.amresalehin.emre.core.preferences.EmreLimitsStore
import com.amresalehin.emre.ai.ocr.aireader.LocalVlmVisionAnalyzer
import com.amresalehin.emre.ai.embeddings.MediaKnowledgeStore
import com.amresalehin.emre.ai.embeddings.SemanticIndexingSettings
import com.amresalehin.emre.ai.embeddings.SemanticModelProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import com.amresalehin.emre.notes.KnowledgeUri

data class ExtractedTriple(
    val subject: String,
    val subjectKind: GraphNodeKind,
    val relation: GraphRelationType,
    val obj: String,
    val objectKind: GraphNodeKind,
    val description: String = "",
    val predicateLabel: String = ""
)

data class AtomicMemory(
    val title: String,
    val summary: String,
    val kind: GraphNodeKind = GraphNodeKind.CONCEPT
)

data class OpenConnection(
    val source: String,
    val sourceKind: GraphNodeKind = GraphNodeKind.CONCEPT,
    val predicate: String,
    val target: String,
    val targetKind: GraphNodeKind = GraphNodeKind.CONCEPT,
    val reason: String = ""
)

data class MemoryEvolution(
    val existingTitle: String,
    val predicate: String = "evolves",
    val updatedSummary: String,
    val reason: String = ""
)

data class EmergentNode(
    val label: String,
    val type: String = "",
    val summary: String = ""
)

data class EmergentEdge(
    val from: String,
    val relation: String,
    val to: String,
    val reason: String = ""
)

data class EmergentNodeUpdate(
    val label: String,
    val summary: String = "",
    val type: String = ""
)

data class EmergentGraphOps(
    val nodes: List<EmergentNode> = emptyList(),
    val edges: List<EmergentEdge> = emptyList(),
    val updates: List<EmergentNodeUpdate> = emptyList()
) {
    fun isEmpty(): Boolean = nodes.isEmpty() && edges.isEmpty() && updates.isEmpty()
}

data class SecondBrainSynthesis(
    val memories: List<AtomicMemory> = emptyList(),
    val connections: List<OpenConnection> = emptyList(),
    val evolutions: List<MemoryEvolution> = emptyList()
) {
    fun isEmpty(): Boolean = memories.isEmpty() && connections.isEmpty() && evolutions.isEmpty()
}

data class GraphEnrichResult(
    val triplesAdded: Int,
    val usedLlm: Boolean,
    val message: String,
    val shouldMarkEnriched: Boolean = true,
    val llmFailed: Boolean = false
)

/**
 * Hybrid entity-and-relation extractor combining:
 * 2. Zero-latency deterministic structural extraction (headings, recurring phrases, ISO dates).
 * 3. Multi-chunk LLM semantic triple extraction with rich typed relations (`part_of`, `causes`,
 *    `relates_to`, `authored_by`, `contradicts`, `depends_on`, `supports`).
 * 4. Embedding-based entity deduplication (`Multilingual-E5-Base` / `MiniLM`) to merge duplicate nodes.
 */
object KnowledgeGraphExtractor {

    private val HEADING_REGEX = Regex("""(?m)^#{1,3}\s+([^\n#]{3,64})$""")
    private val TITLE_PHRASE_REGEX = Regex("""\b([A-Z][a-z]{2,}(?:\s+(?:of|and|the|in|for|on)?\s*[A-Z][a-z]{2,}){1,3})\b""")
    private val ISO_DATE_REGEX = Regex("""\b(19\d{2}|20\d{2})-(0[1-9]|1[0-2])-(0[1-9]|[12]\d|3[01])\b""")
    private val DEDUP_NON_ALNUM_REGEX = Regex("[^a-z0-9\\s]")
    private val DEDUP_WHITESPACE_REGEX = Regex("\\s+")

    private val STOP_PHRASES = setOf(
        "The", "This", "That", "These", "Those", "Table of Contents", "Introduction",
        "Conclusion", "Summary", "References", "Appendix", "Chapter", "Section",
        "Note", "Notes", "Overview", "Details", "Example", "Examples"
    )

    private val DEDUPLICABLE_KINDS = setOf(
        GraphNodeKind.CONCEPT,
        GraphNodeKind.PERSON,
        GraphNodeKind.LOCATION,
        GraphNodeKind.EVENT
    )

    fun buildExtractionPrompt(sourceText: String, maxTriples: Int = 12): String =
        buildSecondBrainPrompt(
            sourceText = sourceText,
            brainMap = "",
            instructions = GraphPromptSlot.TRIPLE_EXTRACTION.defaultUserInstructions
        )

    fun buildSecondBrainPrompt(
        sourceText: String,
        brainMap: String,
        instructions: String = GraphPromptSlot.TRIPLE_EXTRACTION.defaultUserInstructions
    ): String = buildString {
        appendLine(instructions.trim())
        if (brainMap.isNotBlank()) {
            appendLine()
            appendLine("ACTIVE BRAIN MAP (existing memories, notes, people, and events already in the user's vault — link to exact titles whenever a real connection exists):")
            appendLine(brainMap.trim())
        }
        appendLine()
        appendLine("NEW SOURCE:")
        append(sourceText)
    }

    /**
     * Builds a compact vault-aware Brain Map of existing memories, notes, people, and events
     * ranked by lexical relevance to [sourceText] plus recency so the LLM links new items
     * directly into the user's living Second Brain.
     */
    fun buildActiveBrainMap(
        context: Context,
        sourceUri: String,
        sourceText: String,
        maxEntries: Int = 36
    ): String {
        val store = KnowledgeGraphStore.getInstance(context.applicationContext)
        // Extract a compact set of search tokens from the first 4KB of text (RAM-bounded)
        val sampleText = if (sourceText.length > 4096) sourceText.substring(0, 4096) else sourceText
        val queryTokens = DEDUP_WHITESPACE_REGEX.split(
            DEDUP_NON_ALNUM_REGEX.replace(sampleText.lowercase(Locale.ROOT), " ")
        ).asSequence()
            .filter { it.length >= 4 && !it.all(Char::isDigit) }
            .distinct()
            .take(12)
            .toList()

        // Pull ONLY the top-K relevant + recent rows directly from SQLite (never 4,000 objects in heap)
        val eligible = store.queryRelevantEntitiesForBrainMap(
            excludeId = sourceUri,
            tokens = queryTokens,
            limit = maxEntries
        )
        if (eligible.isEmpty()) return ""
        return buildString {
            for (e in eligible) {
                val typeTag = e.kindLabel.trim()
                val snippet = e.description.replace('\n', ' ').trim().take(100)
                append("- ")
                if (typeTag.isNotBlank()) append("[").append(typeTag).append("] ")
                append(e.label)
                if (snippet.isNotBlank()) append(" — ").append(snippet)
                appendLine()
            }
        }.trim()
    }

    /**
     * Splits long documents into overlapping chunks so multi-page notes and PDFs are
     * extracted across their full span rather than truncated at the first 2,800 characters.
     */
    fun splitIntoChunks(
        sourceText: String,
        chunkSize: Int = 2600,
        overlap: Int = 240,
        maxChunks: Int = Int.MAX_VALUE
    ): List<String> {
        val clean = sourceText.trim()
        if (clean.isEmpty()) return emptyList()
        if (clean.length <= chunkSize) return listOf(clean)

        val chunks = ArrayList<String>()
        var start = 0
        val step = (chunkSize - overlap).coerceAtLeast(500)
        while (start < clean.length && chunks.size < maxChunks) {
            val end = minOf(clean.length, start + chunkSize)
            chunks.add(clean.substring(start, end))
            if (end >= clean.length) break
            start += step
        }
        return chunks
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
            val s = item.optString("s").ifBlank { item.optString("subject").ifBlank { item.optString("from") } }.trim()
            val o = item.optString("o").ifBlank { item.optString("object").ifBlank { item.optString("to") } }.trim()
            if (s.length < 2 || o.length < 2 || s.equals(o, ignoreCase = true)) continue
            val rawPred = item.optString("r").ifBlank { item.optString("relation") }.trim()
            val cleanPred = normalizeFreeformPredicate(rawPred)
            out.add(
                ExtractedTriple(
                    subject = s,
                    subjectKind = parseKind(item.optString("sk").ifBlank { item.optString("subject_kind").ifBlank { item.optString("from_kind") } }),
                    relation = parseRelation(rawPred),
                    obj = o,
                    objectKind = parseKind(item.optString("ok").ifBlank { item.optString("object_kind").ifBlank { item.optString("to_kind") } }),
                    description = item.optString("d").ifBlank { item.optString("reason") }.trim().take(200),
                    predicateLabel = cleanPred
                )
            )
        }
        return out
    }

    /**
     * Parses completely schema-free AI Second Brain graph JSON:
     * `{ "nodes": [...], "edges": [...], "updates": [...] }`
     * (Also accepts legacy `{ "memories", "connections", "evolutions" }` or flat `[ { s, r, o } ]` if a user customized their prompt.)
     */
    fun parseEmergentGraphJson(rawResponse: String): EmergentGraphOps {
        val cleaned = rawResponse.trim()
            .removePrefix("```json").removePrefix("```JSON").removePrefix("```")
            .removeSuffix("```").trim()
        val objStart = cleaned.indexOf('{')
        val objEnd = cleaned.lastIndexOf('}')
        val arrStart = cleaned.indexOf('[')

        if (objStart >= 0 && objEnd > objStart && (arrStart < 0 || objStart < arrStart)) {
            val root = runCatching { JSONObject(cleaned.substring(objStart, objEnd + 1)) }.getOrNull()
            if (root != null && (root.has("nodes") || root.has("edges") || root.has("updates"))) {
                val nodes = ArrayList<EmergentNode>()
                val nodesArr = root.optJSONArray("nodes")
                if (nodesArr != null) {
                    for (i in 0 until nodesArr.length()) {
                        val n = nodesArr.optJSONObject(i) ?: continue
                        val label = n.optString("label").ifBlank { n.optString("title").ifBlank { n.optString("name") } }.trim().take(100)
                        if (label.length < 2) continue
                        val type = n.optString("type").ifBlank { n.optString("kind") }.trim().take(48)
                        val summary = n.optString("summary").ifBlank { n.optString("description") }.trim().take(600)
                        nodes.add(EmergentNode(label = label, type = type, summary = summary))
                    }
                }

                val edges = ArrayList<EmergentEdge>()
                val edgesArr = root.optJSONArray("edges")
                if (edgesArr != null) {
                    for (i in 0 until edgesArr.length()) {
                        val e = edgesArr.optJSONObject(i) ?: continue
                        val from = e.optString("from").ifBlank { e.optString("source").ifBlank { e.optString("s") } }.trim()
                        val to = e.optString("to").ifBlank { e.optString("target").ifBlank { e.optString("o") } }.trim()
                        val rel = normalizeFreeformPredicate(e.optString("relation").ifBlank { e.optString("predicate").ifBlank { e.optString("r") } })
                        if (from.length < 2 || to.length < 2 || rel.isBlank() || from.equals(to, ignoreCase = true)) continue
                        val reason = e.optString("reason").ifBlank { e.optString("description").ifBlank { e.optString("d") } }.trim().take(240)
                        edges.add(EmergentEdge(from = from, relation = rel, to = to, reason = reason))
                    }
                }

                val updates = ArrayList<EmergentNodeUpdate>()
                val updArr = root.optJSONArray("updates")
                if (updArr != null) {
                    for (i in 0 until updArr.length()) {
                        val u = updArr.optJSONObject(i) ?: continue
                        val label = u.optString("label").ifBlank { u.optString("title").ifBlank { u.optString("existing_title") } }.trim()
                        if (label.length < 2) continue
                        val summary = u.optString("summary").ifBlank { u.optString("updated_summary") }.trim().take(600)
                        val type = u.optString("type").ifBlank { u.optString("kind") }.trim().take(48)
                        if (summary.isBlank() && type.isBlank()) continue
                        updates.add(EmergentNodeUpdate(label = label, summary = summary, type = type))
                    }
                }
                return EmergentGraphOps(nodes = nodes, edges = edges, updates = updates)
            }
        }

        // Compatibility fallback if a user customized their prompt to use memories/connections or flat triples
        val fallback = parseSecondBrainJson(rawResponse)
        if (fallback.isEmpty()) return EmergentGraphOps()
        return EmergentGraphOps(
            nodes = fallback.memories.map { EmergentNode(label = it.title, type = "", summary = it.summary) },
            edges = fallback.connections.map { EmergentEdge(from = it.source, relation = it.predicate, to = it.target, reason = it.reason) },
            updates = fallback.evolutions.map { EmergentNodeUpdate(label = it.existingTitle, summary = it.updatedSummary) }
        )
    }

    /**
     * Parses open-ontology Second Brain JSON:
     * `{ "memories": [...], "connections": [...], "evolutions": [...] }`
     * Falls back seamlessly to flat `[ { s, r, o } ]` arrays if a custom prompt returns a list.
     */
    fun parseSecondBrainJson(rawResponse: String): SecondBrainSynthesis {
        val cleaned = rawResponse.trim()
            .removePrefix("```json").removePrefix("```JSON").removePrefix("```")
            .removeSuffix("```").trim()
        val objStart = cleaned.indexOf('{')
        val objEnd = cleaned.lastIndexOf('}')
        val arrStart = cleaned.indexOf('[')

        if (objStart >= 0 && objEnd > objStart && (arrStart < 0 || objStart < arrStart)) {
            val root = runCatching { JSONObject(cleaned.substring(objStart, objEnd + 1)) }.getOrNull()
            if (root != null && (root.has("memories") || root.has("connections") || root.has("evolutions"))) {
                val memories = ArrayList<AtomicMemory>()
                val memArr = root.optJSONArray("memories")
                if (memArr != null) {
                    for (i in 0 until memArr.length()) {
                        val m = memArr.optJSONObject(i) ?: continue
                        val title = m.optString("title").trim().take(90)
                        if (title.length < 2) continue
                        val summary = m.optString("summary").ifBlank { m.optString("description") }.trim().take(500)
                        val kind = when (m.optString("kind").trim().lowercase(Locale.ROOT)) {
                            "event" -> GraphNodeKind.EVENT
                            else -> GraphNodeKind.CONCEPT
                        }
                        memories.add(AtomicMemory(title = title, summary = summary, kind = kind))
                    }
                }

                val connections = ArrayList<OpenConnection>()
                val connArr = root.optJSONArray("connections")
                if (connArr != null) {
                    for (i in 0 until connArr.length()) {
                        val c = connArr.optJSONObject(i) ?: continue
                        val from = c.optString("from").ifBlank { c.optString("s").ifBlank { c.optString("source") } }.trim()
                        val to = c.optString("to").ifBlank { c.optString("o").ifBlank { c.optString("target") } }.trim()
                        val pred = normalizeFreeformPredicate(c.optString("relation").ifBlank { c.optString("r").ifBlank { c.optString("predicate") } })
                        if (from.length < 2 || to.length < 2 || pred.isBlank() || from.equals(to, ignoreCase = true)) continue
                        connections.add(
                            OpenConnection(
                                source = from,
                                sourceKind = parseKind(c.optString("from_kind").ifBlank { c.optString("sk") }),
                                predicate = pred,
                                target = to,
                                targetKind = parseKind(c.optString("to_kind").ifBlank { c.optString("ok") }),
                                reason = c.optString("reason").ifBlank { c.optString("d") }.trim().take(240)
                            )
                        )
                    }
                }

                val evolutions = ArrayList<MemoryEvolution>()
                val evoArr = root.optJSONArray("evolutions")
                if (evoArr != null) {
                    for (i in 0 until evoArr.length()) {
                        val e = evoArr.optJSONObject(i) ?: continue
                        val existing = e.optString("existing_title").ifBlank { e.optString("title") }.trim()
                        if (existing.length < 2) continue
                        val pred = normalizeFreeformPredicate(e.optString("relation").ifBlank { "evolves" }).ifBlank { "evolves" }
                        val updated = e.optString("updated_summary").ifBlank { e.optString("summary") }.trim().take(500)
                        val reason = e.optString("reason").trim().take(240)
                        if (updated.isBlank() && reason.isBlank()) continue
                        evolutions.add(
                            MemoryEvolution(
                                existingTitle = existing,
                                predicate = pred,
                                updatedSummary = updated,
                                reason = reason
                            )
                        )
                    }
                }

                return SecondBrainSynthesis(
                    memories = memories,
                    connections = connections,
                    evolutions = evolutions
                )
            }
        }

        // Legacy / custom flat JSON array fallback
        val legacy = parseLlmJson(rawResponse)
        if (legacy.isEmpty()) return SecondBrainSynthesis()
        return SecondBrainSynthesis(
            connections = legacy.map { t ->
                OpenConnection(
                    source = t.subject,
                    sourceKind = t.subjectKind,
                    predicate = t.predicateLabel.ifBlank { t.relation.wire.replace('_', ' ') },
                    target = t.obj,
                    targetKind = t.objectKind,
                    reason = t.description
                )
            }
        )
    }

    fun normalizeFreeformPredicate(raw: String?): String {
        val clean = (raw ?: "")
            .replace('_', ' ')
            .replace(Regex("\\s+"), " ")
            .trim()
            .lowercase(Locale.ROOT)
        if (clean.length < 2 || clean == "none" || clean == "null") return ""
        return clean.take(64)
    }

    fun inferStructuralRelationType(rawPredicate: String?): GraphRelationType {
        val p = normalizeFreeformPredicate(rawPredicate)
        return when {
            p.isBlank() -> GraphRelationType.RELATES_TO
            p.contains("contradict") || p.contains("conflict") || p.contains("oppos") || p.contains("challeng") || p.contains("counterexample") || p.contains("disagree") -> GraphRelationType.CONTRADICTS
            p.contains("supersed") || p.contains("replac") || p.contains("outdat") || p.contains("evolv") || p.contains("refram") || p.contains("updat") -> GraphRelationType.SUPERSEDES
            p.contains("support") || p.contains("confirm") || p.contains("prov") || p.contains("validat") || p.contains("reinforc") -> GraphRelationType.SUPPORTS
            p.contains("caus") || p.contains("trigger") || p.contains("lead") || p.contains("result") -> GraphRelationType.CAUSES
            p.contains("part of") || p.contains("belong") || p.contains("subtopic") || p.contains("within") -> GraphRelationType.PART_OF
            p.contains("depend") || p.contains("requir") || p.contains("prerequisit") || p.contains("built on") -> GraphRelationType.DEPENDS_ON
            p.contains("author") || p.contains("written by") || p.contains("created by") -> GraphRelationType.AUTHORED_BY
            p == "features person" -> GraphRelationType.FEATURES_PERSON
            p == "taken at" -> GraphRelationType.TAKEN_AT
            p == "taken on" -> GraphRelationType.TAKEN_ON
            p == "mentions date" -> GraphRelationType.MENTIONS_DATE
            p == "co occurs" -> GraphRelationType.CO_OCCURS
            p == "similar to" -> GraphRelationType.SIMILAR_TO
            else -> GraphRelationType.RELATES_TO
        }
    }

    /**
     * Zero-LLM, deterministic structural concept extractor for offline indexing.
     * Extracts Markdown headings, recurring multi-word proper concepts, and explicit ISO dates
     * so separate documents discussing the same topic automatically link via shared CONCEPT nodes.
     */
    fun extractHeuristicTriples(
        docTitle: String,
        sourceText: String,
        maxConcepts: Int = 8,
        includeTitlePhrases: Boolean = true
    ): List<ExtractedTriple> {
        val cleanTitle = docTitle.substringBeforeLast('.').trim()
        if (cleanTitle.length < 2 || sourceText.isBlank()) return emptyList()

        val sample = sourceText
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

        // 2. Recurring multi-word proper noun phrases
        if (includeTitlePhrases) {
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
                    objectKind = GraphNodeKind.CONCEPT,
                    description = "Key topic in $cleanTitle"
                )
            )
        }

        // 3. Explicit ISO dates
        val seenDates = LinkedHashSet<String>()
        for (m in ISO_DATE_REGEX.findAll(sample)) {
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

    /**
     * Offline extraction pass used during vault indexing and local rebuilds.
         * blended with structural Markdown headings and ISO dates.
     */
    /**
     * Disabled: Emre's Connection Graph is strictly AI-driven (zero hardcoded regex/heuristic triples).
     * Retained as a clean no-op stub for FileIndexer compatibility.
     */
    fun ingestHeuristicTriples(
        context: Context,
        sourceUri: String,
        docTitle: String,
        sourceText: String
    ): Int = 0

    fun ingestTriplesFromLlmJson(
        context: Context,
        sourceUri: String,
        rawLlmResponse: String
    ): Int {
        val triples = deduplicateTriples(parseLlmJson(rawLlmResponse))
        if (triples.isEmpty()) return 0
        return KnowledgeGraphStore.getInstance(context).upsertExtractedTriples(
            sourceUri = sourceUri,
            triples = triples
        )
    }

    /**
     * Enriches a specific source URI in [KnowledgeGraphStore] using multi-chunk structured LLM
     * extraction (`AiFeatureSlot.VISUAL_GRAPH`, falling back to `ASK_EMRE`), and structural fallback
     * heuristic extraction if no remote LLM is configured or reachable.
     */
    suspend fun enrichSource(
        context: Context,
        sourceUri: String,
        docTitle: String,
        replaceExistingForSource: Boolean = false,
        beforeEachChunk: suspend () -> Unit = {}
    ): GraphEnrichResult = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val text = resolveSourceText(appCtx, sourceUri)
        if (text.isNullOrBlank()) {
            return@withContext GraphEnrichResult(
                triplesAdded = 0,
                usedLlm = false,
                message = "No indexed text found",
                shouldMarkEnriched = false,
                llmFailed = false
            )
        }

        val aiReady = ConnectionGraphAiEngine.isAnyAiAvailable(appCtx)

        if (!aiReady) {
            return@withContext GraphEnrichResult(
                triplesAdded = 0,
                usedLlm = false,
                message = "Configure Cloud or Local AI to grow graph",
                shouldMarkEnriched = false,
                llmFailed = false
            )
        }

        val kgLimits = EmreLimitsStore.load(context)
        val cleanText = text.trim()
        val chunkSize = 2600
        val overlap = 240
        val step = (chunkSize - overlap).coerceAtLeast(500)
        val maxChunks = EmreLimitsConfig.resolveLimit(kgLimits.kgMaxChunksPerDoc).coerceAtLeast(1)
        val brainMap = buildActiveBrainMap(appCtx, sourceUri, cleanText, maxEntries = 36)
        val store = KnowledgeGraphStore.getInstance(appCtx)
        val carryoverLabels = ArrayDeque<String>(14)
        val cleanTitle = docTitle.trim().take(80)
        val userInstructions = GraphPromptSettings.getUserInstructions(context, GraphPromptSlot.TRIPLE_EXTRACTION)
        val brainSystem = GraphPromptSettings.getSystemPrompt(context, GraphPromptSlot.TRIPLE_EXTRACTION)

        var start = 0
        var chunkIndex = 0
        var successfulChunks = 0
        var totalChanges = 0
        var totalNodes = 0
        var totalEdges = 0
        var totalUpdates = 0
        var prunedOld = false
        var lastEngineTag = "cloud_llm"

        // Stream chunks by sliding window and flush directly to SQLite (O(1) RAM even on huge PDFs)
        while (start < cleanText.length && chunkIndex < maxChunks) {
            currentCoroutineContext().ensureActive()
            beforeEachChunk()
            val end = minOf(cleanText.length, start + chunkSize)
            val chunk = cleanText.substring(start, end)
            val contextualChunk = if (chunkIndex == 0) {
                if (cleanTitle.isNotBlank()) "Source: $cleanTitle\n\n$chunk" else chunk
            } else {
                val known = carryoverLabels.joinToString(", ")
                buildString {
                    if (cleanTitle.isNotBlank()) append("Source: ").append(cleanTitle)
                    if (known.isNotBlank()) {
                        if (isNotEmpty()) append(" | ")
                        append("From earlier sections: ").append(known)
                    }
                    if (isNotEmpty()) append("\n\n")
                    append(chunk)
                }
            }
            val prompt = buildSecondBrainPrompt(
                sourceText = contextualChunk,
                brainMap = brainMap,
                instructions = userInstructions
            )
            val completion = ConnectionGraphAiEngine.completePrompt(
                context = appCtx,
                systemPrompt = brainSystem,
                userPrompt = prompt,
                maxTokens = kgLimits.kgExtractionMaxTokens,
                temperature = 0.2,
                expectJson = true
            )

            if (completion != null) {
                successfulChunks++
                lastEngineTag = completion.engineTag
                val parsed = parseEmergentGraphJson(completion.text)
                if (replaceExistingForSource && !prunedOld) {
                    store.pruneRelationsForSource(sourceUri)
                    prunedOld = true
                }
                if (!parsed.isEmpty()) {
                    val flushed = store.upsertEmergentGraph(sourceUri = sourceUri, ops = parsed)
                    totalChanges += flushed
                    totalNodes += parsed.nodes.size
                    totalEdges += parsed.edges.size
                    totalUpdates += parsed.updates.size
                    for (n in parsed.nodes) {
                        if (carryoverLabels.size >= 12) carryoverLabels.removeFirst()
                        if (n.label !in carryoverLabels) carryoverLabels.addLast(n.label)
                    }
                    for (e in parsed.edges) {
                        if (e.from.length in 2..50 && e.from !in carryoverLabels) {
                            if (carryoverLabels.size >= 12) carryoverLabels.removeFirst()
                            carryoverLabels.addLast(e.from)
                        }
                        if (e.to.length in 2..50 && e.to !in carryoverLabels) {
                            if (carryoverLabels.size >= 12) carryoverLabels.removeFirst()
                            carryoverLabels.addLast(e.to)
                        }
                    }
                }
            }
            chunkIndex++
            if (end >= cleanText.length) break
            start += step
        }

        if (chunkIndex > 0 && successfulChunks == 0) {
            return@withContext GraphEnrichResult(
                triplesAdded = 0,
                usedLlm = false,
                message = "AI request failed",
                shouldMarkEnriched = false,
                llmFailed = true
            )
        }

        if (totalChanges > 0) {
            val modeTag = if (lastEngineTag == "local_llm") "Local AI" else "AI"
            val summaryMsg = buildString {
                if (totalNodes > 0) append("$totalNodes nodes · ")
                append("$totalEdges $modeTag links")
                if (totalUpdates > 0) append(" · $totalUpdates updated")
            }
            return@withContext GraphEnrichResult(
                triplesAdded = totalChanges,
                usedLlm = true,
                message = summaryMsg,
                shouldMarkEnriched = true,
                llmFailed = false
            )
        }

        GraphEnrichResult(
            triplesAdded = 0,
            usedLlm = true,
            message = "No new links found",
            shouldMarkEnriched = true,
            llmFailed = false
        )
    }

    /**
     * Merges near-duplicate entity nodes (same [GraphNodeKind]) using lexical normalization plus
     * dense cosine similarity from the already-installed `Multilingual-E5-Base` or `MiniLM` model.
     * Returns the number of duplicate entities merged.
     */
    suspend fun deduplicateEntitiesWithEmbeddings(
        context: Context,
        similarityThreshold: Float = 0.88f,
        maxEntitiesPerKind: Int = Int.MAX_VALUE,
        beforeEachBatch: suspend () -> Unit = {},
        onProgress: (processed: Int, total: Int) -> Unit = { _, _ -> }
    ): Int = withContext(Dispatchers.Default) {
        val appCtx = context.applicationContext
        val store = KnowledgeGraphStore.getInstance(appCtx)
        // Uncapped + RAM-efficient: 4-column lightweight projection + SQLite GROUP BY degree map
        val allStubs = store.getAllEntityDedupStubs()
        val degreeById = store.getEntityDegrees()

        val aliasToCanonical = LinkedHashMap<String, String>()
        val byKind = allStubs
            .filter { it.kind in DEDUPLICABLE_KINDS && it.label.trim().length >= 3 }
            .groupBy { it.kind }
        val totalEntities = byKind.values
            .filter { it.size >= 2 }
            .sumOf { minOf(it.size, maxEntitiesPerKind) }
            .coerceAtLeast(1)
        var completedSteps = 0

        for ((_, group) in byKind) {
            if (group.size < 2) continue
            currentCoroutineContext().ensureActive()
            val sorted = group
                .sortedWith(
                    compareByDescending<EntityDedupStub> { degreeById[it.id] ?: 0 }
                        .thenByDescending { it.label.length }
                )
                .let { if (maxEntitiesPerKind < it.size) it.take(maxEntitiesPerKind) else it }

            // Pass 1: Fast lexical stem/punctuation normalization across ALL entities
            val lexicalCanonicalByNorm = HashMap<String, EntityDedupStub>(sorted.size)
            val survivors = ArrayList<EntityDedupStub>(sorted.size)
            for ((entityIndex, entity) in sorted.withIndex()) {
                if (entityIndex % 16 == 0) {
                    currentCoroutineContext().ensureActive()
                    beforeEachBatch()
                }
                val norm = normalizeForDedup(entity.label)
                if (norm.length >= 3) {
                    val existing = lexicalCanonicalByNorm[norm]
                    if (existing != null && existing.id != entity.id) {
                        aliasToCanonical[entity.id] = existing.id
                    } else {
                        lexicalCanonicalByNorm[norm] = entity
                        survivors.add(entity)
                    }
                }
                completedSteps++
                if (completedSteps % 4 == 0 || completedSteps >= totalEntities) {
                    onProgress(completedSteps.coerceAtMost(totalEntities), totalEntities)
                }
            }

            // Pass 2: Streaming chunked LLM semantic alias deduplication (covers all survivors in O(40)-RAM windows)
            if (survivors.size >= 2 && ConnectionGraphAiEngine.isAnyAiAvailable(appCtx)) {
                for (window in survivors.chunked(40)) {
                    if (window.size < 2) continue
                    currentCoroutineContext().ensureActive()
                    beforeEachBatch()
                    val prompt = buildString {
                        appendLine("Identify duplicate or synonymous entities in the list below that refer to the exact same concept/person/place.")
                        appendLine("Return ONLY a JSON array of [aliasIndex, canonicalIndex] integer pairs (prefer the lower index as canonical). Return [] if none.")
                        window.forEachIndexed { idx, ent -> appendLine("[$idx] ${ent.label}") }
                    }
                    val completion = ConnectionGraphAiEngine.completePrompt(
                        context = appCtx,
                        systemPrompt = "You are a strict entity deduplicator. Output ONLY a JSON array of [aliasIndex, canonicalIndex] pairs.",
                        userPrompt = prompt,
                        maxTokens = 400,
                        temperature = 0.05,
                        expectJson = true
                    )
                    if (completion != null) {
                        val raw = completion.text
                        val st = raw.indexOf('[')
                        val en = raw.lastIndexOf(']')
                        if (st >= 0 && en > st) {
                            val arr = runCatching { JSONArray(raw.substring(st, en + 1)) }.getOrNull()
                            if (arr != null) {
                                for (i in 0 until arr.length()) {
                                    val pair = arr.optJSONArray(i) ?: continue
                                    if (pair.length() < 2) continue
                                    val aliasIdx = pair.optInt(0, -1)
                                    val canonIdx = pair.optInt(1, -1)
                                    if (aliasIdx in window.indices && canonIdx in window.indices && aliasIdx != canonIdx) {
                                        aliasToCanonical[window[aliasIdx].id] = window[canonIdx].id
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        onProgress(totalEntities, totalEntities)

        if (aliasToCanonical.isEmpty()) return@withContext 0
        withContext(Dispatchers.IO) {
            store.mergeEntities(aliasToCanonical)
        }
    }

    /**
     * Profile-calibrated cosine similarity threshold for automatic `SIMILAR_TO` document links.
     * Multilingual-E5-Base embeddings occupy a narrower cosine cone (unrelated ~0.75, related >= 0.84),
     * whereas all-MiniLM-L6-v2 spans a wider cosine range (related >= 0.58).
     */
    fun defaultDocumentSimilarityThreshold(profile: SemanticModelProfile): Float = when (profile) {
        SemanticModelProfile.ACCURATE_MULTILINGUAL -> 0.84f
        SemanticModelProfile.FAST -> 0.58f
    }

    /**
     * Links a single freshly indexed note/file to its top-[topK] semantically closest documents
     * using already-stored E5-Base / MiniLM chunk vectors (zero extra ONNX inference).
     */
    suspend fun linkSimilarDocumentsForUri(
        context: Context,
        sourceUri: String,
        topK: Int = 3,
        minSimilarity: Float? = null
    ): Int = 0

    /**
     * Batch-links semantically related notes, files, and web clips across the entire vault
     * by computing top-[topK] cosine neighbors over stored E5-Base / MiniLM embeddings.
     */
    private const val ENRICHED_PREFS = "kg_enriched_sources"

    fun isSourceEnriched(context: Context, sourceUri: String, fingerprint: String): Boolean {
        val prefs = context.applicationContext.getSharedPreferences(ENRICHED_PREFS, Context.MODE_PRIVATE)
        val saved = prefs.getString(sourceUri, null) ?: return false
        return saved == fingerprint.ifBlank { "v1" }
    }

    fun wasSourcePreviouslyEnriched(context: Context, sourceUri: String): Boolean {
        val prefs = context.applicationContext.getSharedPreferences(ENRICHED_PREFS, Context.MODE_PRIVATE)
        return prefs.contains(sourceUri)
    }

    fun markSourceEnriched(context: Context, sourceUri: String, fingerprint: String) {
        val prefs = context.applicationContext.getSharedPreferences(ENRICHED_PREFS, Context.MODE_PRIVATE)
        prefs.edit().putString(sourceUri, fingerprint.ifBlank { "v1" }).apply()
    }

    fun clearEnrichedHistory(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences(ENRICHED_PREFS, Context.MODE_PRIVATE)
        prefs.edit().clear().apply()
    }

    suspend fun linkSemanticallySimilarDocuments(
        context: Context,
        topK: Int = 3,
        minSimilarity: Float? = null,
        maxDocs: Int = 5_000
    ): Int = 0

    private fun normalizeForDedup(raw: String): String {
        val cleaned = DEDUP_WHITESPACE_REGEX.replace(
            DEDUP_NON_ALNUM_REGEX.replace(raw.lowercase(Locale.ROOT), " "),
            " "
        ).trim()
        return if (cleaned.length > 4 && cleaned.endsWith("s") && !cleaned.endsWith("ss")) {
            cleaned.dropLast(1)
        } else {
            cleaned
        }
    }

    private fun deduplicateTriples(triples: List<ExtractedTriple>): List<ExtractedTriple> {
        if (triples.size <= 1) return triples
        val seen = LinkedHashSet<String>(triples.size)
        val out = ArrayList<ExtractedTriple>(triples.size)
        for (t in triples) {
            val key = "${t.subject.lowercase(Locale.ROOT)}|${t.relation.wire}|${t.obj.lowercase(Locale.ROOT)}"
            if (seen.add(key)) out.add(t)
        }
        return out
    }

    private fun resolveSourceText(context: Context, sourceUri: String): String? {
        val appCtx = context.applicationContext
        val activeModelId = SemanticIndexingSettings.getSelectedProfile(appCtx).knowledgeModelId
        val store = MediaKnowledgeStore.getInstance(appCtx)
        val fromActiveProfile = runCatching {
            store.getDocumentFullText(sourceUri, modelId = activeModelId)
        }.getOrNull()
        if (!fromActiveProfile.isNullOrBlank()) return fromActiveProfile
        val fromDefaultStore = runCatching {
            store.getDocumentFullText(sourceUri)
        }.getOrNull()
        if (!fromDefaultStore.isNullOrBlank()) return fromDefaultStore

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
        "note" -> GraphNodeKind.NOTE
        else -> GraphNodeKind.CONCEPT
    }

    private fun parseRelation(raw: String?): GraphRelationType = inferStructuralRelationType(raw)
}
