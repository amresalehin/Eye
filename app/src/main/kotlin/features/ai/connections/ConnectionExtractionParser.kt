package com.amresalehin.emre.ai.connections

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

internal object ConnectionExtractionParser {

    private val DEDUP_NON_ALNUM_REGEX = Regex("[^a-z0-9\\s]")
    private val DEDUP_WHITESPACE_REGEX = Regex("\\s+")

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
            appendLine("ACTIVE BRAIN MAP (canonical entities already in the user's vault — ALWAYS reuse these exact labels instead of inventing synonyms/aliases, and mark contradicted old facts in \"invalidates\"):")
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
                        val conf = n.optDouble("confidence", n.optDouble("c", 0.85)).toFloat().coerceIn(0f, 1f)
                        nodes.add(EmergentNode(label = label, type = type, summary = summary, confidence = conf))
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
                        val evidence = e.optString("evidence").ifBlank { e.optString("quote").ifBlank { e.optString("span") } }.trim().take(240)
                        val conf = e.optDouble("confidence", e.optDouble("c", 0.85)).toFloat().coerceIn(0f, 1f)
                        edges.add(EmergentEdge(from = from, relation = rel, to = to, reason = reason, evidence = evidence, confidence = conf))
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
                val invalidates = ArrayList<EmergentInvalidation>()
                val invArr = root.optJSONArray("invalidates") ?: root.optJSONArray("contradicted_facts")
                if (invArr != null) {
                    for (i in 0 until invArr.length()) {
                        val inv = invArr.optJSONObject(i) ?: continue
                        val from = inv.optString("from").ifBlank { inv.optString("source").ifBlank { inv.optString("s") } }.trim()
                        val to = inv.optString("to").ifBlank { inv.optString("target").ifBlank { inv.optString("o") } }.trim()
                        if (from.length < 2 || to.length < 2 || from.equals(to, ignoreCase = true)) continue
                        val rel = normalizeFreeformPredicate(inv.optString("relation").ifBlank { inv.optString("predicate").ifBlank { inv.optString("r") } })
                        val reason = inv.optString("reason").ifBlank { inv.optString("explanation") }.trim().take(240)
                        invalidates.add(EmergentInvalidation(from = from, relation = rel, to = to, reason = reason))
                    }
                }
                return EmergentGraphOps(nodes = nodes, edges = edges, updates = updates, invalidates = invalidates)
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

    fun deduplicateTriples(triples: List<ExtractedTriple>): List<ExtractedTriple> {
        if (triples.size <= 1) return triples
        val seen = LinkedHashSet<String>(triples.size)
        val out = ArrayList<ExtractedTriple>(triples.size)
        for (t in triples) {
            val key = "${t.subject.lowercase(Locale.ROOT)}|${t.relation.wire}|${t.obj.lowercase(Locale.ROOT)}"
            if (seen.add(key)) out.add(t)
        }
        return out
    }


    fun parseKind(raw: String?): GraphNodeKind = when (raw?.trim()?.lowercase()) {
        "person" -> GraphNodeKind.PERSON
        "location", "place" -> GraphNodeKind.LOCATION
        "event" -> GraphNodeKind.EVENT
        "date" -> GraphNodeKind.DATE
        "note" -> GraphNodeKind.NOTE
        else -> GraphNodeKind.CONCEPT
    }

    fun parseRelation(raw: String?): GraphRelationType = inferStructuralRelationType(raw)
}
