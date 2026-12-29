package com.amresalehin.emre.ai.connections

import android.content.Context
import com.amresalehin.emre.ai.client.AiChatMessage
import com.amresalehin.emre.ai.client.AiClient
import com.amresalehin.emre.ai.embeddings.MediaKnowledgeStore
import com.amresalehin.emre.ai.embeddings.SemanticIndexingSettings
import com.amresalehin.emre.ai.ocr.aireader.LlamaCppBridge
import com.amresalehin.emre.ai.ocr.aireader.LocalVlmVisionAnalyzer
import com.amresalehin.emre.ai.ocr.aireader.VlmModelManager
import com.amresalehin.emre.core.preferences.AiFeatureSlot
import com.amresalehin.emre.core.preferences.AiPreferencesManager
import com.amresalehin.emre.notes.KnowledgeUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.util.Locale
import kotlin.coroutines.coroutineContext

/**
 * Associative & temporal linking facade for Emre. Delegates spreading activation to
 * [SpreadingActivationEngine] and episodic event synthesis to [EpisodicMemorySynthesizer].
 */
object IntelligentLinkEngine {

    private val WORD_SPLIT_REGEX = Regex("[^a-z0-9]+")
    private val EVIDENCE_STOPWORDS = setOf(
        "the", "and", "for", "that", "this", "with", "from", "have", "your", "about",
        "into", "over", "after", "before", "under", "between", "through", "during",
        "photo", "image", "note", "file", "document", "page", "section", "http", "https",
        "www", "com", "jpg", "jpeg", "png", "pdf", "img", "dsc", "pxl", "vid", "mp4",
        "what", "when", "where", "which", "while", "there", "their", "these", "those",
        "would", "could", "should", "being", "been", "were", "also", "more", "most",
        "some", "such", "than", "then", "them", "they", "only", "very", "just", "like"
    )

    fun computeSpreadingActivation(
        seedNodeId: String,
        nodes: List<VisualGraphNode>,
        edges: List<VisualGraphEdge>,
        maxResults: Int = Int.MAX_VALUE
    ): List<AssociativeRecallHit> = SpreadingActivationEngine.computeSpreadingActivation(
        seedNodeId = seedNodeId,
        nodes = nodes,
        edges = edges,
        maxResults = maxResults
    )

    /**
     * Hybrid AI text completion: prefers configured Cloud LLM for [AiFeatureSlot.VISUAL_GRAPH],
     * and automatically falls back to an installed on-device GGUF model via [LlamaCppBridge]
     * when offline or unconfigured.
     */
    internal suspend fun completeWithConfiguredAi(
        context: Context,
        systemPrompt: String,
        userPrompt: String,
        maxTokens: Int = 1000
    ): Pair<String, String>? {
        val appCtx = context.applicationContext
        val remoteConfig = runCatching {
            AiPreferencesManager(appCtx).currentConfigFor(AiFeatureSlot.VISUAL_GRAPH)
        }.getOrNull()
        val cloudReady = remoteConfig != null &&
            remoteConfig.enabled &&
            remoteConfig.isConfigured &&
            !LocalVlmVisionAnalyzer.isOnDeviceEndpoint(remoteConfig.baseUrl)

        if (cloudReady && remoteConfig != null) {
            val sb = StringBuilder()
            val llmResult = withContext(Dispatchers.IO) {
                runCatching {
                    AiClient().streamChat(
                        config = remoteConfig,
                        messages = listOf(AiChatMessage(role = "user", content = userPrompt)),
                        systemPrompt = systemPrompt,
                        temperature = 0.15,
                        maxTokens = maxTokens,
                        onDelta = { delta -> sb.append(delta) }
                    )
                }.getOrNull()
            }
            val raw = llmResult?.getOrNull().orEmpty().ifBlank { sb.toString() }.trim()
            if (raw.isNotBlank()) return raw to "llm_verified"
        }

        // On-device GGUF fallback via LlamaCppBridge
        if (!GraphAiBehaviorSettings.load(appCtx).allowLocalGgufFallback) return null
        val localRaw = withContext(Dispatchers.IO) {
            if (!LlamaCppBridge.isAvailable()) return@withContext null
            val model = runCatching { VlmModelManager.getSelectedModel(appCtx) }.getOrNull()
                ?: return@withContext null
            val gguf = VlmModelManager.ggufFile(appCtx, model)
            if (!VlmModelManager.isValidGgufFile(gguf)) return@withContext null
            val combinedPrompt = buildString {
                appendLine(systemPrompt.trim())
                appendLine()
                appendLine(userPrompt.trim())
                appendLine()
                append("JSON:")
            }
            runCatching {
                LlamaCppBridge.generateText(
                    modelPath = gguf.absolutePath,
                    prompt = combinedPrompt,
                    grammar = null,
                    maxTokens = maxTokens.coerceAtMost(768),
                    threads = 4
                )
            }.getOrNull()?.trim()?.takeIf { it.isNotBlank() }
        }
        return localRaw?.let { it to "local_llm_verified" }
    }


    suspend fun synthesizeEpisodicEvents(context: Context): Int =
        EpisodicMemorySynthesizer.synthesizeEpisodicEvents(context)

    suspend fun reSynthesizeSingleEpisode(context: Context, eventId: String): Boolean =
        EpisodicMemorySynthesizer.reSynthesizeSingleEpisode(context, eventId)

    internal fun parseEpisodeSynthesisJson(
        raw: String,
        maxCount: Int
    ): Map<Int, SynthesizedEpisodeNarrative> =
        EpisodicMemorySynthesizer.parseEpisodeSynthesisJson(raw, maxCount)

    internal fun extractEpisodeTopics(excerpts: List<String>, maxTopics: Int = 3): List<String> =
        EpisodicMemorySynthesizer.extractEpisodeTopics(excerpts, maxTopics)

    internal fun buildSmartFallbackEpisode(
        dayPretty: String,
        anchorLabel: String?,
        topPersonLabel: String?,
        members: List<GraphEntity>,
        excerpts: List<String>
    ): SynthesizedEpisodeNarrative = EpisodicMemorySynthesizer.buildSmartFallbackEpisode(
        dayPretty = dayPretty,
        anchorLabel = anchorLabel,
        topPersonLabel = topPersonLabel,
        members = members,
        excerpts = excerpts
    )

    /**
     * Discovers high-signal cross-modal & cross-topic bridge suggestions using:
     * 1. Stored cross-modal embeddings (`MediaKnowledgeStore`),
     * 2. **HippoRAG 2 Spreading Activation** (2-hop associative recall bridges),
     * 3. **Hybrid AI Verification** (Cloud LLM or On-Device GGUF via `LlamaCppBridge`)
     *    with Graphiti temporal `supersedes` guards and negative-pair dismissal suppression.
     */
    suspend fun discoverIntelligentSuggestions(
        context: Context,
        maxSuggestions: Int = Int.MAX_VALUE
    ): Pair<Int, Boolean> = withContext(Dispatchers.Default) {
        val appCtx = context.applicationContext
        val store = KnowledgeGraphStore.getInstance(appCtx)
        val knowledgeStore = MediaKnowledgeStore.getInstance(appCtx)
        val profile = SemanticIndexingSettings.getSelectedProfile(appCtx)
        val baseThreshold = KnowledgeGraphExtractor.defaultDocumentSimilarityThreshold(profile)

        val (entities, relations, dismissedPairs) = withContext(Dispatchers.IO) {
            Triple(
                store.getAllEntities(limit = 0),
                store.getAllRelations(limit = 0),
                store.getDismissedPairKeys()
            )
        }
        coroutineContext.ensureActive()
        if (entities.size < 2) return@withContext (0 to false)

        val entityById = HashMap<String, GraphEntity>(entities.size * 2)
        for (e in entities) entityById[e.id] = e

        val existingPairs = HashSet<String>(relations.size * 2)
        for (r in relations) {
            existingPairs.add(KnowledgeGraphStore.canonicalPairKey(r.sourceId, r.targetId))
        }

        // 1. Pure token/temporal candidate pairing (zero ONNX embeddings; verified by LLM below)
        val rawPairs: List<Triple<String, String, Float>> = buildList {
            val contentNodes = entities.filter {
                it.kind in setOf(GraphNodeKind.NOTE, GraphNodeKind.PHOTO, GraphNodeKind.FILE, GraphNodeKind.WEB_CLIP)
            }.sortedByDescending { it.timestampMillis }.take(120)
            val tokenSets = contentNodes.map { e ->
                val raw = "${e.label} ${e.description}".lowercase(Locale.ROOT)
                raw.split(Regex("[^a-z0-9]+")).filter { it.length >= 4 }.toHashSet()
            }
            for (i in contentNodes.indices) {
                val a = contentNodes[i]
                val ta = tokenSets[i]
                for (j in (i + 1) until contentNodes.size) {
                    val b = contentNodes[j]
                    val tb = tokenSets[j]
                    val overlap = ta.count { it in tb }
                    val sameDay = a.timestampMillis > 0L && b.timestampMillis > 0L &&
                        kotlin.math.abs(a.timestampMillis - b.timestampMillis) <= 12L * 3_600_000L
                    if (overlap >= 2 || (sameDay && a.kind != b.kind)) {
                        val score = (0.55f + overlap * 0.08f + if (sameDay) 0.12f else 0f).coerceAtMost(0.95f)
                        add(Triple(a.id, b.id, score))
                    }
                }
            }
        }
        coroutineContext.ensureActive()

        data class BridgeCandidate(
            val src: GraphEntity,
            val dst: GraphEntity,
            val similarity: Float,
            val noveltyScore: Float,
            val srcExcerpt: String,
            val dstExcerpt: String,
            val sharedTerms: List<String>,
            val viaBridgeLabel: String? = null
        )

        val candidates = ArrayList<BridgeCandidate>()
        val seenPairs = HashSet<String>()
        for ((aId, bId, sim) in rawPairs) {
            val a = entityById[aId] ?: continue
            val b = entityById[bId] ?: continue
            if (a.id == b.id) continue
            val pairKey = KnowledgeGraphStore.canonicalPairKey(a.id, b.id)
            if (pairKey in existingPairs || pairKey in dismissedPairs || !seenPairs.add(pairKey)) continue

            val crossModalBonus = if (a.kind != b.kind) 0.10f else 0f
            val folderA = KnowledgeUri.extractFolderScope(a.sourceUri.ifBlank { a.id })
            val folderB = KnowledgeUri.extractFolderScope(b.sourceUri.ifBlank { b.id })
            val crossFolderBonus = if (folderA != null && folderB != null && !folderA.equals(folderB, ignoreCase = true)) 0.06f else 0f
            val novelty = sim + crossModalBonus + crossFolderBonus

            val (src, dst) = if (a.timestampMillis >= b.timestampMillis) a to b else b to a
            candidates.add(
                BridgeCandidate(
                    src = src,
                    dst = dst,
                    similarity = sim,
                    noveltyScore = novelty,
                    srcExcerpt = "",
                    dstExcerpt = "",
                    sharedTerms = emptyList()
                )
            )
        }

        // 2. HippoRAG 2-Hop Spreading Activation discovery across recent/anchor content nodes
        if (entities.size >= 4 && relations.size >= 3) {
            val graphNodes = entities.map { e ->
                VisualGraphNode(
                    id = e.id,
                    kind = e.kind,
                    label = e.label,
                    description = e.description,
                    sourceUri = e.sourceUri,
                    folderScope = null,
                    timestampMillis = e.timestampMillis,
                    x = 0f,
                    y = 0f,
                    radius = 12f,
                    degree = 1,
                    level = 0,
                    isHub = false,
                    communityId = 0
                )
            }
            val graphEdges = relations.map { r ->
                VisualGraphEdge(
                    sourceId = r.sourceId,
                    targetId = r.targetId,
                    relationType = r.relationType,
                    weight = r.weight,
                    description = r.description
                )
            }
            val contentKinds = setOf(
                GraphNodeKind.NOTE,
                GraphNodeKind.FILE,
                GraphNodeKind.WEB_CLIP,
                GraphNodeKind.PHOTO,
                GraphNodeKind.EVENT
            )
            val seeds = entities
                .filter { it.kind in contentKinds }
                .sortedByDescending { it.timestampMillis }
                .take(14)

            for (seed in seeds) {
                coroutineContext.ensureActive()
                val hits = computeSpreadingActivation(
                    seedNodeId = seed.id,
                    nodes = graphNodes,
                    edges = graphEdges,
                    maxResults = 3
                )
                for (hit in hits) {
                    if (hit.hops != 2 || hit.score < 0.035f) continue
                    val target = entityById[hit.nodeId] ?: continue
                    if (target.kind !in contentKinds) continue
                    val pairKey = KnowledgeGraphStore.canonicalPairKey(seed.id, target.id)
                    if (pairKey in existingPairs || pairKey in dismissedPairs || !seenPairs.add(pairKey)) continue
                    val normSim = (0.58f + hit.score * 2.2f).coerceIn(0.60f, 0.92f)
                    val crossModalBonus = if (seed.kind != target.kind) 0.08f else 0f
                    val (src, dst) = if (seed.timestampMillis >= target.timestampMillis) seed to target else target to seed
                    candidates.add(
                        BridgeCandidate(
                            src = src,
                            dst = dst,
                            similarity = normSim,
                            noveltyScore = normSim + crossModalBonus,
                            srcExcerpt = "",
                            dstExcerpt = "",
                            sharedTerms = emptyList(),
                            viaBridgeLabel = hit.viaLabel
                        )
                    )
                }
            }
        }

        if (candidates.isEmpty()) return@withContext (0 to false)

        val sortedCandidates = candidates.sortedByDescending { it.noveltyScore }
        val topRaw = if (maxSuggestions < sortedCandidates.size) {
            sortedCandidates.take(maxSuggestions)
        } else {
            sortedCandidates
        }

        // Hydrate short excerpts & shared informative terms off main thread
        val hydrated = withContext(Dispatchers.IO) {
            topRaw.map { c ->
                val txtA = runCatching {
                    knowledgeStore.getDocumentFullText(c.src.sourceUri.ifBlank { c.src.id })
                }.getOrNull().orEmpty().ifBlank { c.src.description.ifBlank { c.src.label } }
                val txtB = runCatching {
                    knowledgeStore.getDocumentFullText(c.dst.sourceUri.ifBlank { c.dst.id })
                }.getOrNull().orEmpty().ifBlank { c.dst.description.ifBlank { c.dst.label } }
                val shared = extractSharedKeywords("${c.src.label} $txtA", "${c.dst.label} $txtB")
                c.copy(
                    srcExcerpt = txtA.replace('\n', ' ').trim().take(220),
                    dstExcerpt = txtB.replace('\n', ' ').trim().take(220),
                    sharedTerms = shared
                )
            }
        }
        coroutineContext.ensureActive()

        val finalSuggestions = ArrayList<SuggestedGraphLink>(hydrated.size)
        var usedLlm = false

        val linkInstructions = GraphPromptSettings.getUserInstructions(
            context,
            GraphPromptSlot.LINK_VERIFICATION
        )
        val linkSystem = GraphPromptSettings.getSystemPrompt(
            context,
            GraphPromptSlot.LINK_VERIFICATION
        )
        // Stream all hydrated candidates in O(16) LLM windows — zero truncation cap
        for (llmBatch in hydrated.chunked(16)) {
            coroutineContext.ensureActive()
            val prompt = buildString {
                appendLine(linkInstructions)
                appendLine()
                llmBatch.forEachIndexed { idx, c ->
                    appendLine("[$idx]")
                    appendLine("  A (${c.src.kind.wire}): ${c.src.label} | ${c.srcExcerpt}")
                    appendLine("  B (${c.dst.kind.wire}): ${c.dst.label} | ${c.dstExcerpt}")
                    if (!c.viaBridgeLabel.isNullOrBlank()) {
                        appendLine("  2-Hop Bridge: ${c.viaBridgeLabel}")
                    }
                }
            }

            val completion = completeWithConfiguredAi(
                context = appCtx,
                systemPrompt = linkSystem,
                userPrompt = prompt,
                maxTokens = 1100
            ) ?: break

            val (raw, methodTag) = completion
            val start = raw.indexOf('[')
            val end = raw.lastIndexOf(']')
            if (start >= 0 && end > start) {
                val arr = runCatching { JSONArray(raw.substring(start, end + 1)) }.getOrNull()
                if (arr != null && arr.length() > 0) {
                    usedLlm = true
                    for (k in 0 until arr.length()) {
                        val obj = arr.optJSONObject(k) ?: continue
                        val idx = obj.optInt("i", -1)
                        if (idx !in llmBatch.indices) continue
                        val cleanPred = KnowledgeGraphExtractor.normalizeFreeformPredicate(obj.optString("r"))
                        if (cleanPred.isBlank()) continue
                        val cand = llmBatch[idx]
                        var relType = KnowledgeGraphExtractor.inferStructuralRelationType(cleanPred)
                        if (relType == GraphRelationType.SUPERSEDES &&
                            (cand.src.timestampMillis <= 0L || cand.dst.timestampMillis <= 0L || cand.src.timestampMillis <= cand.dst.timestampMillis)
                        ) {
                            relType = GraphRelationType.RELATES_TO
                        }
                        val conf = obj.optDouble("c", cand.similarity.toDouble()).toFloat().coerceIn(0.45f, 0.99f)
                        val reason = obj.optString("d").trim().take(180).ifBlank {
                            if (!cand.viaBridgeLabel.isNullOrBlank()) {
                                "2-hop bridge via ${cand.viaBridgeLabel}"
                            } else {
                                buildOfflineEvidence(cand.similarity, cand.sharedTerms)
                            }
                        }
                        finalSuggestions.add(
                            SuggestedGraphLink(
                                sourceId = cand.src.id,
                                targetId = cand.dst.id,
                                relationType = relType,
                                confidence = conf,
                                reason = reason,
                                method = methodTag,
                                predicateLabel = cleanPred
                            )
                        )
                    }
                }
            }
        }

        // Strictly LLM-only: never generate offline heuristic/embedding fallback suggestions
        if (!usedLlm) return@withContext (0 to false)

        if (finalSuggestions.isEmpty()) return@withContext (0 to usedLlm)
        val saved = withContext(Dispatchers.IO) {
            store.upsertSuggestedLinks(finalSuggestions)
        }
        saved to usedLlm
    }

    /**
     * Pure schema-free AI consolidation pass:
     * Feeds a snapshot of the user's current graph straight to the LLM (Cloud or Local GGUF)
     * and lets the LLM organically create emergent synthesis nodes, edges, and free-form
     * link suggestions — zero hardcoded day-bucketing, stopwords, or fixed relation enums.
     */
    suspend fun runConsolidationPass(context: Context): IntelligentConsolidationReport = withContext(Dispatchers.Default) {
        val appCtx = context.applicationContext
        if (!ConnectionGraphAiEngine.isAnyAiAvailable(appCtx)) {
            return@withContext IntelligentConsolidationReport(
                eventsSynthesized = 0,
                suggestionsAdded = 0,
                usedLlm = false,
                message = "Configure Cloud or Local AI to consolidate graph"
            )
        }

        val store = KnowledgeGraphStore.getInstance(appCtx)
        // Auto-repair any dangling edges before consolidation (zero JVM heap overhead)
        val repairedBroken = withContext(Dispatchers.IO) { store.repairBrokenLinks() }
        // Uncapped prioritized worklist (orphans -> stubs -> stale -> recent), streamed in O(60)-node LLM windows
        val fullCatalog = withContext(Dispatchers.IO) { store.getConsolidationCatalog(limit = 0) }
        if (fullCatalog.size < 2) {
            return@withContext IntelligentConsolidationReport(
                0, 0, false,
                if (repairedBroken > 0) "Repaired $repairedBroken broken links" else "Graph up to date"
            )
        }
        val (dismissed, degreeById) = withContext(Dispatchers.IO) {
            store.getDismissedPairKeys() to store.getEntityDegrees()
        }

        val userInstructions = GraphPromptSettings.getUserInstructions(appCtx, GraphPromptSlot.LINK_VERIFICATION).trim()
        val systemPrompt = GraphPromptSettings.getSystemPrompt(appCtx, GraphPromptSlot.LINK_VERIFICATION)

        var totalNodesCreated = 0
        var totalEventsSynthesized = 0
        var totalSavedSuggestions = 0
        var anyUsedLlm = false

        for (catalog in fullCatalog.chunked(60)) {
            coroutineContext.ensureActive()
            val windowIds = catalog.map { it.id }
            val existingPairs = withContext(Dispatchers.IO) {
                store.getExistingPairKeysForNodes(windowIds)
            }

            val entityByNorm = HashMap<String, GraphEntity>(catalog.size * 2)
            for (e in catalog) {
                entityByNorm[KnowledgeGraphStore.normalizeForMatching(e.label)] = e
            }

            val catalogPrompt = buildString {
                appendLine(userInstructions)
                appendLine()
                appendLine("GRAPH NODES (isolated nodes have 0 links; stubs need a concise summary via updates):")
                for (e in catalog) {
                    val typeTag = e.kindLabel.trim().ifBlank { e.kind.wire }
                    val desc = e.description.replace('\n', ' ').trim().take(120)
                    val deg = degreeById[e.id] ?: 0
                    append("- [").append(typeTag).append("] ").append(e.label)
                    if (deg == 0) append(" (isolated)")
                    else if (desc.length < 12) append(" (stub)")
                    if (desc.isNotBlank()) append(" — ").append(desc)
                    appendLine()
                }
            }

            val completion = completeWithConfiguredAi(
                context = appCtx,
                systemPrompt = systemPrompt,
                userPrompt = catalogPrompt,
                maxTokens = 1400
            ) ?: break

            anyUsedLlm = true
            val (raw, methodTag) = completion
            val emergentOps = KnowledgeGraphExtractor.parseEmergentGraphJson(raw)
            if (!emergentOps.isEmpty()) {
                totalNodesCreated += withContext(Dispatchers.IO) {
                    store.upsertEmergentGraph(sourceUri = null, ops = emergentOps)
                }
                totalEventsSynthesized += emergentOps.nodes.size
            }

            // Parse optional free-form "suggestions" array from the same AI response and flush per window
            val suggestions = ArrayList<SuggestedGraphLink>()
            val cleaned = raw.trim()
                .removePrefix("```json").removePrefix("```JSON").removePrefix("```")
                .removeSuffix("```").trim()
            val objStart = cleaned.indexOf('{')
            val objEnd = cleaned.lastIndexOf('}')
            if (objStart >= 0 && objEnd > objStart) {
                val root = runCatching { org.json.JSONObject(cleaned.substring(objStart, objEnd + 1)) }.getOrNull()
                val suggArr = root?.optJSONArray("suggestions")
                if (suggArr != null) {
                    for (i in 0 until suggArr.length()) {
                        val s = suggArr.optJSONObject(i) ?: continue
                        val fromLabel = s.optString("from").ifBlank { s.optString("source") }.trim()
                        val toLabel = s.optString("to").ifBlank { s.optString("target") }.trim()
                        val pred = KnowledgeGraphExtractor.normalizeFreeformPredicate(s.optString("relation").ifBlank { s.optString("r") })
                        if (fromLabel.isBlank() || toLabel.isBlank() || pred.isBlank()) continue
                        val src = entityByNorm[KnowledgeGraphStore.normalizeForMatching(fromLabel)] ?: continue
                        val dst = entityByNorm[KnowledgeGraphStore.normalizeForMatching(toLabel)] ?: continue
                        if (src.id == dst.id) continue
                        val pairKey = KnowledgeGraphStore.canonicalPairKey(src.id, dst.id)
                        if (pairKey in existingPairs || pairKey in dismissed) continue
                        val conf = s.optDouble("confidence", s.optDouble("c", 0.8)).toFloat().coerceIn(0.45f, 0.99f)
                        val reason = s.optString("reason").ifBlank { s.optString("d") }.trim().take(200)
                        suggestions.add(
                            SuggestedGraphLink(
                                sourceId = src.id,
                                targetId = dst.id,
                                relationType = GraphRelationType.RELATES_TO,
                                confidence = conf,
                                reason = reason,
                                method = methodTag,
                                predicateLabel = pred
                            )
                        )
                    }
                }
            }

            if (suggestions.isNotEmpty()) {
                totalSavedSuggestions += withContext(Dispatchers.IO) {
                    store.upsertSuggestedLinks(suggestions)
                }
            }
        }

        if (!anyUsedLlm) {
            return@withContext IntelligentConsolidationReport(0, 0, false, "AI consolidation unavailable")
        }

        val msg = buildString {
            val parts = ArrayList<String>(3)
            if (totalNodesCreated > 0) parts.add("$totalNodesCreated AI updates")
            if (totalSavedSuggestions > 0) parts.add("$totalSavedSuggestions AI suggestions")
            if (repairedBroken > 0) parts.add("$repairedBroken repaired")
            if (parts.isEmpty()) append("Graph up to date") else append("Found ").append(parts.joinToString(" · "))
        }
        IntelligentConsolidationReport(
            eventsSynthesized = totalEventsSynthesized,
            suggestionsAdded = totalSavedSuggestions,
            usedLlm = true,
            message = msg
        )
    }

    private fun extractSharedKeywords(textA: String, textB: String): List<String> {
        val tokensA = WORD_SPLIT_REGEX.split(textA.lowercase(Locale.ROOT))
            .filter { it.length >= 4 && it !in EVIDENCE_STOPWORDS && !it.all(Char::isDigit) }
            .toHashSet()
        if (tokensA.isEmpty()) return emptyList()
        val counts = LinkedHashMap<String, Int>()
        for (tok in WORD_SPLIT_REGEX.split(textB.lowercase(Locale.ROOT))) {
            if (tok.length >= 4 && tok in tokensA) {
                counts[tok] = (counts[tok] ?: 0) + 1
            }
        }
        return counts.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenByDescending { it.key.length })
            .take(4)
            .map { it.key }
    }

    private fun buildOfflineEvidence(similarity: Float, sharedTerms: List<String>): String {
        val pct = (similarity * 100f).toInt().coerceIn(1, 99)
        return if (sharedTerms.isNotEmpty()) {
            "$pct% match · shared: ${sharedTerms.joinToString(", ")}"
        } else {
            "$pct% cross-modal semantic match"
        }
    }

    private fun parseSuggestedRelation(raw: String): GraphRelationType = when (raw) {
        "supports", "proves", "confirms" -> GraphRelationType.SUPPORTS
        "contradicts", "opposes", "conflicts_with" -> GraphRelationType.CONTRADICTS
        "supersedes", "replaces", "updates", "outdates" -> GraphRelationType.SUPERSEDES
        "causes", "leads_to", "triggers" -> GraphRelationType.CAUSES
        "part_of", "belongs_to" -> GraphRelationType.PART_OF
        "depends_on", "requires" -> GraphRelationType.DEPENDS_ON
        "authored_by", "created_by", "written_by" -> GraphRelationType.AUTHORED_BY
        "similar_to" -> GraphRelationType.SIMILAR_TO
        else -> GraphRelationType.RELATES_TO
    }
}
