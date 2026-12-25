package com.amresalehin.emregallery.intelligence.graph

import android.content.Context
import com.amresalehin.emregallery.intelligence.ask.AiChatMessage
import com.amresalehin.emregallery.intelligence.ask.CustomAiClient
import com.amresalehin.emregallery.core.preferences.AiFeatureSlot
import com.amresalehin.emregallery.core.preferences.AiPreferencesManager
import com.amresalehin.emregallery.intelligence.ocr.vlm.LocalVlmVisionAnalyzer
import com.amresalehin.emregallery.intelligence.semantic.MediaKnowledgeStore
import com.amresalehin.emregallery.intelligence.semantic.SemanticIndexingSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.coroutines.coroutineContext
import kotlin.math.ln
import com.amresalehin.emregallery.pkm.vault.KnowledgeUri

data class SuggestedGraphLink(
    val sourceId: String,
    val targetId: String,
    val relationType: GraphRelationType,
    val confidence: Float,
    val reason: String,
    val method: String,
    val createdAt: Long = System.currentTimeMillis()
)

data class AssociativeRecallHit(
    val nodeId: String,
    val label: String,
    val kind: GraphNodeKind,
    val score: Float,
    val hops: Int,
    val viaNodeId: String?,
    val viaLabel: String?
)

data class IntelligentConsolidationReport(
    val eventsSynthesized: Int,
    val suggestionsAdded: Int,
    val usedLlm: Boolean,
    val message: String
)

/**
 * Human-like associative & temporal linking engine for Emre Gallery.
 *
 * Combines three open-source memory architectures optimized for zero-server Android execution:
 * 1. **HippoRAG 2 Spreading Activation (OSU-NLP-Group)**: Weighted undirected Personalized PageRank
 *    (`damping = 0.5f`) with node-specificity hub damping (`1 / (1 + ln(1 + deg))`) so multi-hop
 *    associative memories surface naturally without diffusing into mega-hubs.
 * 2. **Graphiti / Zep Temporal Evolution**: Scoped `supersedes` / `contradicts` verification that
 *    only retires or challenges chronologically earlier facts sharing real topical overlap.
 * 3. **Episodic Cross-Modal Synthesis + Active Learning**: Synthesizes lived `EVENT` nodes across
 *    Photos, Notes, Files, and Web Clips and routes AI-discovered cross-modal bridges through an
 *    Accept / Dismiss queue backed by a permanent negative-pair suppression table.
 */
object IntelligentLinkEngine {

    /** Tuned HippoRAG / HippoRAG 2 damping factor (50% restart keeps recall sharp in 1–3 hops). */
    private const val HIPPORAG_PPR_DAMPING = 0.5f
    private const val HIPPORAG_PPR_ITERATIONS = 18

    private val DAY_KEY_FORMATTER: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.ROOT)
    private val DAY_LABEL_FORMATTER: DateTimeFormatter =
        DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.getDefault())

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

    private val LOW_SIGNAL_PPR_RELATIONS = setOf(
        GraphRelationType.CO_OCCURS,
        GraphRelationType.CAPTURED_WITH
    )

    /**
     * Runs HippoRAG 2 Personalized PageRank spreading activation from [seedNodeId] over the
     * in-memory visual graph using primitive arrays (zero per-iteration allocations).
     *
     * Returns up to [maxResults] **non-direct (2–3 hop)** associative recall hits ranked by
     * steady-state activation mass, together with the primary bridge node (`viaLabel`) explaining
     * how activation reached each recalled node.
     */
    fun computeSpreadingActivation(
        seedNodeId: String,
        nodes: List<VisualGraphNode>,
        edges: List<VisualGraphEdge>,
        maxResults: Int = 8
    ): List<AssociativeRecallHit> {
        val n = nodes.size
        if (n < 3 || edges.isEmpty() || maxResults <= 0) return emptyList()

        val indexById = HashMap<String, Int>(n * 2)
        for (i in 0 until n) indexById[nodes[i].id] = i
        val seedIdx = indexById[seedNodeId] ?: return emptyList()

        // Build weighted undirected adjacency excluding low-signal CO_OCCURS / CAMERA spokes
        val adjTargets = Array(n) { ArrayList<Int>(4) }
        val adjWeights = Array(n) { ArrayList<Float>(4) }
        val directNeighbors = BooleanArray(n)
        directNeighbors[seedIdx] = true

        for (e in edges) {
            if (e.relationType in LOW_SIGNAL_PPR_RELATIONS) continue
            val u = indexById[e.sourceId] ?: continue
            val v = indexById[e.targetId] ?: continue
            if (u == v) continue
            val w = relationActivationWeight(e.relationType, e.weight)
            adjTargets[u].add(v)
            adjWeights[u].add(w)
            adjTargets[v].add(u)
            adjWeights[v].add(w)
            if (u == seedIdx) directNeighbors[v] = true
            else if (v == seedIdx) directNeighbors[u] = true
        }

        if (adjTargets[seedIdx].isEmpty()) return emptyList()

        // HippoRAG node-specificity damping: 1 / (1 + ln(1 + deg)) penalizes ubiquitous hubs
        val specificity = FloatArray(n) { i ->
            val deg = adjTargets[i].size
            if (deg == 0) 0f else (1.0 / (1.0 + ln(1.0 + deg.toDouble()))).toFloat()
        }

        // Precompute outgoing weighted degree denominator per node
        val outWeightSum = FloatArray(n)
        for (u in 0 until n) {
            val targets = adjTargets[u]
            val weights = adjWeights[u]
            var sum = 0f
            for (k in targets.indices) {
                sum += weights[k] * specificity[targets[k]]
            }
            outWeightSum[u] = sum
        }

        // Power iteration: p_{t+1} = (1 - alpha) * e_seed + alpha * P^T * p_t
        var curr = FloatArray(n)
        var next = FloatArray(n)
        curr[seedIdx] = 1f
        val alpha = HIPPORAG_PPR_DAMPING
        val restart = 1f - alpha

        repeat(HIPPORAG_PPR_ITERATIONS) {
            next.fill(0f)
            next[seedIdx] = restart
            for (u in 0 until n) {
                val mass = curr[u]
                if (mass <= 1e-7f) continue
                val denom = outWeightSum[u]
                if (denom <= 0f) {
                    next[seedIdx] += alpha * mass
                    continue
                }
                val scale = (alpha * mass) / denom
                val targets = adjTargets[u]
                val weights = adjWeights[u]
                for (k in targets.indices) {
                    val v = targets[k]
                    next[v] += scale * weights[k] * specificity[v]
                }
            }
            val tmp = curr
            curr = next
            next = tmp
        }

        // Compute shortest hop distances (up to 3 hops) + highest-activation bridge parent
        val hops = IntArray(n) { -1 }
        val bridgeIdx = IntArray(n) { -1 }
        val queue = IntArray(n)
        var head = 0
        var tail = 0
        hops[seedIdx] = 0
        queue[tail++] = seedIdx
        while (head < tail) {
            val u = queue[head++]
            val nextHop = hops[u] + 1
            if (nextHop > 3) continue
            val targets = adjTargets[u]
            for (k in targets.indices) {
                val v = targets[k]
                if (hops[v] == -1) {
                    hops[v] = nextHop
                    bridgeIdx[v] = if (nextHop == 2) u else bridgeIdx[u]
                    queue[tail++] = v
                } else if (hops[v] == nextHop && nextHop == 2) {
                    val prevBridge = bridgeIdx[v]
                    if (prevBridge >= 0 && curr[u] > curr[prevBridge]) {
                        bridgeIdx[v] = u
                    }
                }
            }
        }

        // Collect top non-direct (2–3 hop) associative recalls, preferring content & semantic nodes
        val candidates = ArrayList<Int>(32)
        for (i in 0 until n) {
            if (directNeighbors[i]) continue
            if (hops[i] !in 2..3) continue
            if (curr[i] <= 1e-4f) continue
            if (nodes[i].kind == GraphNodeKind.CAMERA) continue
            candidates.add(i)
        }
        if (candidates.isEmpty()) return emptyList()

        candidates.sortByDescending { curr[it] }
        val top = candidates.take(maxResults)
        return top.map { idx ->
            val node = nodes[idx]
            val via = bridgeIdx[idx].takeIf { it in 0 until n }?.let { nodes[it] }
            AssociativeRecallHit(
                nodeId = node.id,
                label = node.label,
                kind = node.kind,
                score = curr[idx],
                hops = hops[idx],
                viaNodeId = via?.id,
                viaLabel = via?.label
            )
        }
    }

    private fun relationActivationWeight(type: GraphRelationType, rawWeight: Float): Float {
        val base = rawWeight.coerceIn(0.15f, 1.5f)
        val semanticBoost = when (type) {
            GraphRelationType.SUPPORTS,
            GraphRelationType.CONTRADICTS,
            GraphRelationType.SUPERSEDES,
            GraphRelationType.CAUSES,
            GraphRelationType.PART_OF,
            GraphRelationType.DEPENDS_ON,
            GraphRelationType.WIKILINK,
            GraphRelationType.MEDIA_EMBED -> 1.35f
            GraphRelationType.FEATURES_PERSON,
            GraphRelationType.SIMILAR_TO,
            GraphRelationType.AUTHORED_BY,
            GraphRelationType.RELATES_TO -> 1.1f
            GraphRelationType.TAKEN_AT,
            GraphRelationType.MENTIONS_DATE,
            GraphRelationType.APPEARS_IN -> 0.85f
            GraphRelationType.TAKEN_ON,
            GraphRelationType.TAGGED_WITH -> 0.45f
            GraphRelationType.CO_OCCURS,
            GraphRelationType.CAPTURED_WITH -> 0.1f
        }
        return base * semanticBoost
    }

    /**
     * Synthesizes episodic `EVENT` nodes by grouping photos, notes, files, and web clips
     * captured on the same day + location/person (or multi-modal same-day episodes).
     */
    suspend fun synthesizeEpisodicEvents(context: Context): Int = withContext(Dispatchers.Default) {
        val store = KnowledgeGraphStore.getInstance(context.applicationContext)
        val (entities, relations) = withContext(Dispatchers.IO) {
            store.getAllEntities(limit = 0) to store.getAllRelations(limit = 0)
        }
        coroutineContext.ensureActive()
        if (entities.size < 2) return@withContext 0

        val entityById = HashMap<String, GraphEntity>(entities.size * 2)
        for (e in entities) entityById[e.id] = e

        // Map each content entity to its linked location & people labels
        val locationByItem = HashMap<String, GraphEntity>()
        val peopleByItem = HashMap<String, MutableList<GraphEntity>>()
        for (rel in relations) {
            when (rel.relationType) {
                GraphRelationType.TAKEN_AT -> {
                    val loc = entityById[rel.targetId]
                    if (loc != null && loc.kind == GraphNodeKind.LOCATION) {
                        locationByItem[rel.sourceId] = loc
                    }
                }
                GraphRelationType.FEATURES_PERSON -> {
                    val person = entityById[rel.targetId]
                    if (person != null && person.kind == GraphNodeKind.PERSON) {
                        peopleByItem.getOrPut(rel.sourceId) { ArrayList(2) }.add(person)
                    }
                }
                else -> Unit
            }
        }

        val zone = ZoneId.systemDefault()
        val episodicKinds = setOf(
            GraphNodeKind.PHOTO,
            GraphNodeKind.NOTE,
            GraphNodeKind.FILE,
            GraphNodeKind.WEB_CLIP
        )

        data class EpisodeKey(val dayKey: String, val anchorId: String?, val anchorLabel: String?)
        val buckets = LinkedHashMap<EpisodeKey, ArrayList<GraphEntity>>()

        for (e in entities) {
            if (e.kind !in episodicKinds || e.timestampMillis <= 0L) continue
            val localDate = runCatching {
                Instant.ofEpochMilli(e.timestampMillis).atZone(zone).toLocalDate()
            }.getOrNull() ?: continue
            val dayKey = localDate.format(DAY_KEY_FORMATTER)
            val loc = locationByItem[e.id]
            val key = EpisodeKey(dayKey = dayKey, anchorId = loc?.id, anchorLabel = loc?.label)
            buckets.getOrPut(key) { ArrayList() }.add(e)
        }

        var synthesized = 0
        for ((key, members) in buckets) {
            coroutineContext.ensureActive()
            val distinctKinds = members.map { it.kind }.toSet()
            // Qualify as a real episode if cross-modal (2+ kinds) OR location-anchored (>=3 items) OR photo burst (>=5)
            val qualifies = distinctKinds.size >= 2 ||
                (key.anchorLabel != null && members.size >= 3) ||
                members.size >= 5
            if (!qualifies) continue

            val firstTs = members.minOf { it.timestampMillis }
            val dayPretty = runCatching {
                Instant.ofEpochMilli(firstTs).atZone(zone).toLocalDate().format(DAY_LABEL_FORMATTER)
            }.getOrDefault(key.dayKey)

            val photoCnt = members.count { it.kind == GraphNodeKind.PHOTO }
            val noteCnt = members.count { it.kind == GraphNodeKind.NOTE }
            val fileCnt = members.count { it.kind == GraphNodeKind.FILE }
            val webCnt = members.count { it.kind == GraphNodeKind.WEB_CLIP }

            val summaryParts = ArrayList<String>(4)
            if (photoCnt > 0) summaryParts.add("$photoCnt ${if (photoCnt == 1) "photo" else "photos"}")
            if (noteCnt > 0) summaryParts.add("$noteCnt ${if (noteCnt == 1) "note" else "notes"}")
            if (fileCnt > 0) summaryParts.add("$fileCnt ${if (fileCnt == 1) "file" else "files"}")
            if (webCnt > 0) summaryParts.add("$webCnt ${if (webCnt == 1) "web clip" else "web clips"}")
            val summary = buildString {
                append(summaryParts.joinToString(" · "))
                if (!key.anchorLabel.isNullOrBlank()) {
                    append(" · ")
                    append(key.anchorLabel)
                }
            }

            val topPerson = members
                .flatMap { peopleByItem[it.id].orEmpty() }
                .groupingBy { it.id }
                .eachCount()
                .maxByOrNull { it.value }
                ?.key
                ?.let { entityById[it] }

            val label = when {
                !key.anchorLabel.isNullOrBlank() -> "$dayPretty · ${key.anchorLabel.take(28)}"
                topPerson != null -> "$dayPretty · ${topPerson.label.take(24)}"
                else -> "$dayPretty · ${summaryParts.take(2).joinToString(" & ")}"
            }

            val slug = (key.anchorLabel ?: topPerson?.label ?: "day")
                .lowercase(Locale.ROOT)
                .replace(WORD_SPLIT_REGEX, "_")
                .trim('_')
                .take(24)
            val eventId = "event:${key.dayKey}:$slug"

            val uniquePeopleIds = members
                .flatMap { peopleByItem[it.id].orEmpty() }
                .map { it.id }
                .distinct()
                .take(6)

            val ok = withContext(Dispatchers.IO) {
                store.upsertEventEntityWithMembers(
                    eventId = eventId,
                    label = label,
                    description = summary,
                    timestampMillis = firstTs,
                    memberIds = members.map { it.id },
                    locationId = key.anchorId,
                    personIds = uniquePeopleIds
                )
            }
            if (ok) synthesized++
        }
        synthesized
    }

    /**
     * Discovers high-signal cross-modal & cross-topic bridge suggestions using stored embeddings
     * (`MediaKnowledgeStore`), filters out already-linked and user-dismissed pairs, extracts
     * shared evidence terms offline, and upgrades top candidates via a single batched LLM
     * verification pass (with Graphiti temporal `supersedes` guards) when an LLM is configured.
     */
    suspend fun discoverIntelligentSuggestions(
        context: Context,
        maxSuggestions: Int = 24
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

        // Cross-modal embedding neighbor search (photos + notes + files + web clips)
        val rawPairs = withContext(Dispatchers.IO) {
            runCatching {
                knowledgeStore.findTopSimilarDocumentPairs(
                    modelId = profile.knowledgeModelId,
                    onlyFilesAndNotes = false,
                    includeCrossModalPhotos = true,
                    topK = 5,
                    minSimilarity = (baseThreshold - 0.04f).coerceAtLeast(0.52f),
                    maxDocs = 4_000
                )
            }.getOrDefault(emptyList())
        }
        coroutineContext.ensureActive()

        data class BridgeCandidate(
            val src: GraphEntity,
            val dst: GraphEntity,
            val similarity: Float,
            val noveltyScore: Float,
            val srcExcerpt: String,
            val dstExcerpt: String,
            val sharedTerms: List<String>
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

            // Order newer entity first so temporal `supersedes` direction is natural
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

        if (candidates.isEmpty()) return@withContext (0 to false)

        val topRaw = candidates.sortedByDescending { it.noveltyScore }.take(maxSuggestions)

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

        // Try LLM recognition-memory verification on top 12 candidates if configured
        val remoteConfig = runCatching {
            AiPreferencesManager(appCtx).currentConfigFor(AiFeatureSlot.VISUAL_GRAPH)
        }.getOrNull()
        val cloudReady = remoteConfig != null &&
            remoteConfig.enabled &&
            remoteConfig.isConfigured &&
            !LocalVlmVisionAnalyzer.isOnDeviceEndpoint(remoteConfig.baseUrl)

        val finalSuggestions = ArrayList<SuggestedGraphLink>(hydrated.size)
        var usedLlm = false

        if (cloudReady && remoteConfig != null) {
            val llmBatch = hydrated.take(12)
            val prompt = buildString {
                appendLine("You are a strict human-memory knowledge graph curator.")
                appendLine("Evaluate each candidate pair below and decide if a genuine, meaningful relationship exists.")
                appendLine("Return ONLY a compact JSON array of objects with keys:")
                appendLine("  i (pair index), r (supports|contradicts|supersedes|causes|part_of|depends_on|authored_by|relates_to|none),")
                appendLine("  c (confidence 0.0-1.0), d (one crisp sentence explaining WHY they connect).")
                appendLine("Rules:")
                appendLine("- Use 'none' for superficial or coincidental similarity.")
                appendLine("- Use 'supersedes' ONLY if A is a newer update that replaces or outdates B.")
                appendLine("- Use 'contradicts' ONLY if A and B make genuinely conflicting claims.")
                appendLine()
                llmBatch.forEachIndexed { idx, c ->
                    appendLine("[$idx]")
                    appendLine("  A (${c.src.kind.wire}): ${c.src.label} | ${c.srcExcerpt}")
                    appendLine("  B (${c.dst.kind.wire}): ${c.dst.label} | ${c.dstExcerpt}")
                }
            }
            val sb = StringBuilder()
            val llmResult = withContext(Dispatchers.IO) {
                runCatching {
                    CustomAiClient().streamChat(
                        config = remoteConfig,
                        messages = listOf(AiChatMessage(role = "user", content = prompt)),
                        systemPrompt = "Output only valid JSON.",
                        temperature = 0.1,
                        maxTokens = 1000,
                        onDelta = { delta -> sb.append(delta) }
                    )
                }.getOrNull()
            }
            val raw = llmResult?.getOrNull().orEmpty().ifBlank { sb.toString() }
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
                        val relRaw = obj.optString("r").trim().lowercase(Locale.ROOT)
                        if (relRaw == "none" || relRaw.isBlank()) continue
                        val cand = llmBatch[idx]
                        var relType = parseSuggestedRelation(relRaw)
                        // Graphiti scoped temporal guard: never emit `supersedes` unless A is strictly newer than B
                        if (relType == GraphRelationType.SUPERSEDES &&
                            (cand.src.timestampMillis <= 0L || cand.dst.timestampMillis <= 0L || cand.src.timestampMillis <= cand.dst.timestampMillis)
                        ) {
                            relType = GraphRelationType.RELATES_TO
                        }
                        val conf = obj.optDouble("c", cand.similarity.toDouble()).toFloat().coerceIn(0.4f, 0.99f)
                        val reason = obj.optString("d").trim().take(160).ifBlank {
                            buildOfflineEvidence(cand.similarity, cand.sharedTerms)
                        }
                        finalSuggestions.add(
                            SuggestedGraphLink(
                                sourceId = cand.src.id,
                                targetId = cand.dst.id,
                                relationType = relType,
                                confidence = conf,
                                reason = reason,
                                method = "llm_verified"
                            )
                        )
                    }
                }
            }
        }

        // Offline high-confidence semantic fallback when LLM is not configured or returned nothing
        if (!usedLlm) {
            for (cand in hydrated) {
                if (cand.similarity < baseThreshold && cand.sharedTerms.size < 2) continue
                val relType = if (cand.src.kind != cand.dst.kind) {
                    GraphRelationType.RELATES_TO
                } else {
                    GraphRelationType.SIMILAR_TO
                }
                finalSuggestions.add(
                    SuggestedGraphLink(
                        sourceId = cand.src.id,
                        targetId = cand.dst.id,
                        relationType = relType,
                        confidence = cand.similarity.coerceIn(0.5f, 0.98f),
                        reason = buildOfflineEvidence(cand.similarity, cand.sharedTerms),
                        method = "embedding_bridge"
                    )
                )
            }
        }

        if (finalSuggestions.isEmpty()) return@withContext (0 to usedLlm)
        val saved = withContext(Dispatchers.IO) {
            store.upsertSuggestedLinks(finalSuggestions)
        }
        saved to usedLlm
    }

    /**
     * Runs the full offline/hybrid "sleep consolidation" pass:
     * 1. Synthesizes episodic cross-modal `EVENT` nodes.
     * 2. Discovers and verifies cross-modal semantic bridges into the Suggested Links queue.
     */
    suspend fun runConsolidationPass(context: Context): IntelligentConsolidationReport {
        val events = synthesizeEpisodicEvents(context)
        val (suggestions, usedLlm) = discoverIntelligentSuggestions(context)
        val msg = buildString {
            val parts = ArrayList<String>(2)
            if (events > 0) parts.add("$events ${if (events == 1) "event" else "events"}")
            if (suggestions > 0) {
                val src = if (usedLlm) "AI" else "semantic"
                parts.add("$suggestions $src ${if (suggestions == 1) "suggestion" else "suggestions"}")
            }
            if (parts.isEmpty()) {
                append("Graph up to date")
            } else {
                append("Found ")
                append(parts.joinToString(" · "))
            }
        }
        return IntelligentConsolidationReport(
            eventsSynthesized = events,
            suggestionsAdded = suggestions,
            usedLlm = usedLlm,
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
