package com.amresalehin.emre.ai.connections

import android.content.Context
import com.amresalehin.emre.ai.client.AiChatMessage
import com.amresalehin.emre.ai.client.AiClient
import com.amresalehin.emre.core.preferences.AiFeatureSlot
import com.amresalehin.emre.core.preferences.AiPreferencesManager
import com.amresalehin.emre.ai.ocr.aireader.LlamaCppBridge
import com.amresalehin.emre.ai.ocr.aireader.LocalVlmVisionAnalyzer
import com.amresalehin.emre.ai.ocr.aireader.VlmModelManager
import com.amresalehin.emre.ai.embeddings.MediaKnowledgeStore
import com.amresalehin.emre.ai.embeddings.SemanticIndexingSettings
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
import com.amresalehin.emre.notes.KnowledgeUri

data class SuggestedGraphLink(
    val sourceId: String,
    val targetId: String,
    val relationType: GraphRelationType,
    val confidence: Float,
    val reason: String,
    val method: String,
    val createdAt: Long = System.currentTimeMillis(),
    val predicateLabel: String = ""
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
 * Human-like associative & temporal linking engine for Emre.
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
        maxResults: Int = Int.MAX_VALUE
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

    internal data class SynthesizedEpisodeNarrative(
        val title: String,
        val summary: String,
        val aiGenerated: Boolean
    )

    private data class EpisodeDraft(
        val eventId: String,
        val dayKey: String,
        val dayPretty: String,
        val firstTs: Long,
        val anchorId: String?,
        val anchorLabel: String?,
        val members: List<GraphEntity>,
        val people: List<GraphEntity>,
        val excerpts: List<String>,
        val fallback: SynthesizedEpisodeNarrative
    )

    /**
     * Hybrid AI text completion: prefers configured Cloud LLM for [AiFeatureSlot.VISUAL_GRAPH],
     * and automatically falls back to an installed on-device GGUF model via [LlamaCppBridge]
     * when offline or unconfigured.
     */
    private suspend fun completeWithConfiguredAi(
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

    /**
     * Synthesizes episodic `EVENT` nodes by grouping photos, notes, files, and web clips
     * captured on the same day + location/person (or multi-modal same-day episodes),
     * hydrating member text/OCR excerpts, and generating AI-authored titles & narrative
     * summaries via Cloud LLM or On-Device GGUF (with topic-anchored offline fallback).
     */
    suspend fun synthesizeEpisodicEvents(context: Context): Int = withContext(Dispatchers.Default) {
        val appCtx = context.applicationContext
        val store = KnowledgeGraphStore.getInstance(appCtx)
        val knowledgeStore = MediaKnowledgeStore.getInstance(appCtx)
        val (entities, relations) = withContext(Dispatchers.IO) {
            store.getAllEntities(limit = 0) to store.getAllRelations(limit = 0)
        }
        coroutineContext.ensureActive()
        if (entities.size < 2) return@withContext 0

        val entityById = HashMap<String, GraphEntity>(entities.size * 2)
        for (e in entities) entityById[e.id] = e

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

        val drafts = ArrayList<EpisodeDraft>()
        for ((key, members) in buckets) {
            coroutineContext.ensureActive()
            val distinctKinds = members.map { it.kind }.toSet()
            val qualifies = distinctKinds.size >= 2 ||
                (key.anchorLabel != null && members.size >= 3) ||
                members.size >= 5
            if (!qualifies) continue

            val firstTs = members.minOf { it.timestampMillis }
            val dayPretty = runCatching {
                Instant.ofEpochMilli(firstTs).atZone(zone).toLocalDate().format(DAY_LABEL_FORMATTER)
            }.getOrDefault(key.dayKey)

            val uniquePeople = members
                .flatMap { peopleByItem[it.id].orEmpty() }
                .distinctBy { it.id }
                .take(6)

            // Prioritize textual modalities first so AI has rich grounding context
            val prioritizedMembers = members.sortedBy { m ->
                when (m.kind) {
                    GraphNodeKind.NOTE -> 0
                    GraphNodeKind.WEB_CLIP -> 1
                    GraphNodeKind.FILE -> 2
                    else -> 3
                }
            }.take(6)

            val excerpts = withContext(Dispatchers.IO) {
                prioritizedMembers.mapNotNull { m ->
                    val raw = runCatching {
                        knowledgeStore.getDocumentFullText(m.sourceUri.ifBlank { m.id })
                    }.getOrNull().orEmpty().ifBlank { m.description }
                    val clean = raw.replace(Regex("\\s+"), " ").trim().take(180)
                    if (clean.isNotBlank()) "${m.kind.wire}:${m.label} — $clean"
                    else if (m.label.isNotBlank()) "${m.kind.wire}:${m.label}"
                    else null
                }
            }

            val topPerson = uniquePeople.firstOrNull()
            val fallback = buildSmartFallbackEpisode(
                dayPretty = dayPretty,
                anchorLabel = key.anchorLabel,
                topPersonLabel = topPerson?.label,
                members = members,
                excerpts = excerpts
            )

            val slug = (key.anchorLabel ?: topPerson?.label ?: "day")
                .lowercase(Locale.ROOT)
                .replace(WORD_SPLIT_REGEX, "_")
                .trim('_')
                .take(24)
            val eventId = "event:${key.dayKey}:$slug"

            drafts.add(
                EpisodeDraft(
                    eventId = eventId,
                    dayKey = key.dayKey,
                    dayPretty = dayPretty,
                    firstTs = firstTs,
                    anchorId = key.anchorId,
                    anchorLabel = key.anchorLabel,
                    members = members,
                    people = uniquePeople,
                    excerpts = excerpts,
                    fallback = fallback
                )
            )
        }

        if (drafts.isEmpty()) return@withContext 0

        // Batch AI narrative synthesis for the 12 newest/richest episodes
        val newestDrafts = drafts.sortedByDescending { it.firstTs }.take(12)
        val aiNarrativesByIndex = synthesizeEpisodeNarrativesWithAi(appCtx, newestDrafts)
        val aiByEventId = HashMap<String, SynthesizedEpisodeNarrative>(aiNarrativesByIndex.size * 2)
        aiNarrativesByIndex.forEach { (idx, narrative) ->
            newestDrafts.getOrNull(idx)?.let { aiByEventId[it.eventId] = narrative }
        }

        var synthesized = 0
        for (draft in drafts) {
            coroutineContext.ensureActive()
            val narrative = aiByEventId[draft.eventId] ?: draft.fallback
            val taggedDescription = if (narrative.aiGenerated && !narrative.summary.startsWith("AI · ")) {
                "AI · ${narrative.summary}"
            } else {
                narrative.summary
            }
            val ok = withContext(Dispatchers.IO) {
                store.upsertEventEntityWithMembers(
                    eventId = draft.eventId,
                    label = narrative.title,
                    description = taggedDescription,
                    timestampMillis = draft.firstTs,
                    memberIds = draft.members.map { it.id },
                    locationId = draft.anchorId,
                    personIds = draft.people.map { it.id }
                )
            }
            if (ok) synthesized++
        }
        synthesized
    }

    /**
     * Re-synthesizes a single episodic `EVENT` node with the active Cloud or On-Device AI model,
     * refreshing its human-readable title and narrative summary in [KnowledgeGraphStore].
     */
    suspend fun reSynthesizeSingleEpisode(context: Context, eventId: String): Boolean = withContext(Dispatchers.Default) {
        val appCtx = context.applicationContext
        val store = KnowledgeGraphStore.getInstance(appCtx)
        val knowledgeStore = MediaKnowledgeStore.getInstance(appCtx)
        val (entities, relations) = withContext(Dispatchers.IO) {
            store.getAllEntities(limit = 0) to store.getAllRelations(limit = 0)
        }
        val entityById = entities.associateBy { it.id }
        val eventEntity = entityById[eventId] ?: return@withContext false

        val memberIds = relations
            .filter { it.targetId == eventId || it.sourceId == eventId }
            .map { if (it.sourceId == eventId) it.targetId else it.sourceId }
            .distinct()
        val connected = memberIds.mapNotNull { entityById[it] }
        val members = connected.filter {
            it.kind in setOf(GraphNodeKind.PHOTO, GraphNodeKind.NOTE, GraphNodeKind.FILE, GraphNodeKind.WEB_CLIP)
        }
        val location = connected.firstOrNull { it.kind == GraphNodeKind.LOCATION }
        val people = connected.filter { it.kind == GraphNodeKind.PERSON }.take(6)

        val dayPretty = if (eventEntity.timestampMillis > 0L) {
            runCatching {
                Instant.ofEpochMilli(eventEntity.timestampMillis)
                    .atZone(ZoneId.systemDefault())
                    .toLocalDate()
                    .format(DAY_LABEL_FORMATTER)
            }.getOrDefault("")
        } else ""

        val excerpts = withContext(Dispatchers.IO) {
            members.take(8).mapNotNull { m ->
                val raw = runCatching {
                    knowledgeStore.getDocumentFullText(m.sourceUri.ifBlank { m.id })
                }.getOrNull().orEmpty().ifBlank { m.description }
                val clean = raw.replace(Regex("\\s+"), " ").trim().take(200)
                if (clean.isNotBlank()) "${m.kind.wire}:${m.label} — $clean"
                else if (m.label.isNotBlank()) "${m.kind.wire}:${m.label}"
                else null
            }
        }

        val draft = EpisodeDraft(
            eventId = eventId,
            dayKey = "",
            dayPretty = dayPretty,
            firstTs = eventEntity.timestampMillis,
            anchorId = location?.id,
            anchorLabel = location?.label,
            members = members,
            people = people,
            excerpts = excerpts,
            fallback = buildSmartFallbackEpisode(
                dayPretty = dayPretty.ifBlank { eventEntity.label },
                anchorLabel = location?.label,
                topPersonLabel = people.firstOrNull()?.label,
                members = members,
                excerpts = excerpts
            )
        )

        val aiMap = synthesizeEpisodeNarrativesWithAi(appCtx, listOf(draft))
        val narrative = aiMap[0] ?: draft.fallback
        val taggedDesc = if (narrative.aiGenerated && !narrative.summary.startsWith("AI · ")) {
            "AI · ${narrative.summary}"
        } else {
            narrative.summary
        }

        withContext(Dispatchers.IO) {
            store.upsertEventEntityWithMembers(
                eventId = eventId,
                label = narrative.title,
                description = taggedDesc,
                timestampMillis = eventEntity.timestampMillis,
                memberIds = members.map { it.id },
                locationId = location?.id,
                personIds = people.map { it.id }
            )
        }
    }

    private suspend fun synthesizeEpisodeNarrativesWithAi(
        context: Context,
        drafts: List<EpisodeDraft>
    ): Map<Int, SynthesizedEpisodeNarrative> {
        if (drafts.isEmpty()) return emptyMap()
        val systemPrompt = GraphPromptSettings.getSystemPrompt(context, GraphPromptSlot.EPISODIC_SYNTHESIS)
        val headerInstr = GraphPromptSettings.getUserInstructions(context, GraphPromptSlot.EPISODIC_SYNTHESIS)

        val userPrompt = buildString {
            appendLine(headerInstr.trim())
            drafts.forEachIndexed { idx, d ->
                appendLine("[$idx] Date: ${d.dayPretty}")
                if (!d.anchorLabel.isNullOrBlank()) appendLine("  Location: ${d.anchorLabel}")
                if (d.people.isNotEmpty()) appendLine("  People: ${d.people.joinToString(", ") { it.label }}")
                appendLine("  Items: ${d.members.size} (${d.members.groupingBy { it.kind.wire }.eachCount().entries.joinToString(", ") { "${it.value} ${it.key}" }})")
                d.excerpts.take(5).forEach { ex ->
                    appendLine("  - $ex")
                }
            }
        }

        val completion = completeWithConfiguredAi(
            context = context,
            systemPrompt = systemPrompt,
            userPrompt = userPrompt,
            maxTokens = 1100
        ) ?: return emptyMap()

        return parseEpisodeSynthesisJson(completion.first, drafts.size)
    }

    internal fun parseEpisodeSynthesisJson(
        raw: String,
        maxCount: Int
    ): Map<Int, SynthesizedEpisodeNarrative> {
        val start = raw.indexOf('[')
        val end = raw.lastIndexOf(']')
        if (start < 0 || end <= start) return emptyMap()
        val arr = runCatching { JSONArray(raw.substring(start, end + 1)) }.getOrNull() ?: return emptyMap()
        val out = LinkedHashMap<Int, SynthesizedEpisodeNarrative>()
        for (k in 0 until arr.length()) {
            val obj = arr.optJSONObject(k) ?: continue
            val idx = obj.optInt("i", -1)
            if (idx !in 0 until maxCount) continue
            val title = obj.optString("title").trim().take(64)
            val summary = obj.optString("summary").trim().take(240)
            if (title.isNotBlank() && summary.isNotBlank()) {
                out[idx] = SynthesizedEpisodeNarrative(
                    title = title,
                    summary = summary,
                    aiGenerated = true
                )
            }
        }
        return out
    }

    internal fun extractEpisodeTopics(excerpts: List<String>, maxTopics: Int = 3): List<String> {
        if (excerpts.isEmpty()) return emptyList()
        val counts = LinkedHashMap<String, Int>()
        for (text in excerpts) {
            val seenInExcerpt = HashSet<String>()
            for (tok in WORD_SPLIT_REGEX.split(text.lowercase(Locale.ROOT))) {
                if (tok.length < 4 || tok in EVIDENCE_STOPWORDS || tok.all(Char::isDigit)) continue
                if (seenInExcerpt.add(tok)) {
                    counts[tok] = (counts[tok] ?: 0) + 1
                }
            }
        }
        return counts.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenByDescending { it.key.length })
            .take(maxTopics)
            .map { it.key.replaceFirstChar { ch -> ch.titlecase(Locale.getDefault()) } }
    }

    internal fun buildSmartFallbackEpisode(
        dayPretty: String,
        anchorLabel: String?,
        topPersonLabel: String?,
        members: List<GraphEntity>,
        excerpts: List<String>
    ): SynthesizedEpisodeNarrative {
        val topics = extractEpisodeTopics(excerpts, maxTopics = 3)
        val photoCnt = members.count { it.kind == GraphNodeKind.PHOTO }
        val noteCnt = members.count { it.kind == GraphNodeKind.NOTE }
        val fileCnt = members.count { it.kind == GraphNodeKind.FILE }
        val webCnt = members.count { it.kind == GraphNodeKind.WEB_CLIP }

        val modalityParts = buildList {
            if (photoCnt > 0) add("$photoCnt ${if (photoCnt == 1) "photo" else "photos"}")
            if (noteCnt > 0) add("$noteCnt ${if (noteCnt == 1) "note" else "notes"}")
            if (fileCnt > 0) add("$fileCnt ${if (fileCnt == 1) "file" else "files"}")
            if (webCnt > 0) add("$webCnt ${if (webCnt == 1) "web clip" else "web clips"}")
        }

        val title = when {
            topics.isNotEmpty() && !anchorLabel.isNullOrBlank() ->
                "${topics.take(2).joinToString(" & ")} · ${anchorLabel.take(24)}"
            topics.isNotEmpty() && !topPersonLabel.isNullOrBlank() ->
                "${topics.first()} with ${topPersonLabel.take(20)}"
            topics.isNotEmpty() ->
                "$dayPretty · ${topics.take(2).joinToString(" & ")}"
            !anchorLabel.isNullOrBlank() ->
                "$dayPretty · ${anchorLabel.take(28)}"
            !topPersonLabel.isNullOrBlank() ->
                "$dayPretty · ${topPersonLabel.take(24)}"
            else ->
                "$dayPretty · ${modalityParts.take(2).joinToString(" & ").ifBlank { "Episode" }}"
        }

        val summary = buildString {
            if (topics.isNotEmpty()) {
                append("Themes: ")
                append(topics.joinToString(", "))
                append(" · ")
            }
            append(modalityParts.joinToString(" · "))
            if (!anchorLabel.isNullOrBlank()) {
                append(" · ")
                append(anchorLabel)
            }
        }

        return SynthesizedEpisodeNarrative(
            title = title,
            summary = summary,
            aiGenerated = false
        )
    }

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

        // Offline high-confidence semantic + HippoRAG fallback when LLM is not configured or returned nothing
        if (!usedLlm) {
            for (cand in hydrated) {
                val isHippo = !cand.viaBridgeLabel.isNullOrBlank()
                if (!isHippo && cand.similarity < baseThreshold && cand.sharedTerms.size < 2) continue
                val relType = if (cand.src.kind != cand.dst.kind || isHippo) {
                    GraphRelationType.RELATES_TO
                } else {
                    GraphRelationType.SIMILAR_TO
                }
                val reason = if (isHippo) {
                    val extra = if (cand.sharedTerms.isNotEmpty()) " · shared: ${cand.sharedTerms.joinToString(", ")}" else ""
                    "2-hop recall via ${cand.viaBridgeLabel}$extra"
                } else {
                    buildOfflineEvidence(cand.similarity, cand.sharedTerms)
                }
                finalSuggestions.add(
                    SuggestedGraphLink(
                        sourceId = cand.src.id,
                        targetId = cand.dst.id,
                        relationType = relType,
                        confidence = cand.similarity.coerceIn(0.5f, 0.98f),
                        reason = reason,
                        method = if (isHippo) "hipporag_bridge" else "embedding_bridge"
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
