package com.amresalehin.emre.ai.connections

import android.content.Context
import com.amresalehin.emre.ai.client.AiChatMessage
import com.amresalehin.emre.ai.client.AiClient
import com.amresalehin.emre.ai.embeddings.MediaKnowledgeEmbedder
import com.amresalehin.emre.ai.embeddings.MediaKnowledgeStore
import com.amresalehin.emre.ai.embeddings.SemanticIndexingSettings
import com.amresalehin.emre.ai.embeddings.SemanticModelManager
import com.amresalehin.emre.ai.ocr.aireader.LlamaCppBridge
import com.amresalehin.emre.ai.ocr.aireader.LocalVlmVisionAnalyzer
import com.amresalehin.emre.ai.ocr.aireader.VlmModelManager
import com.amresalehin.emre.core.preferences.AiFeatureSlot
import com.amresalehin.emre.core.preferences.AiPreferencesManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.Locale

data class AiCompletionResult(
    val text: String,
    val engineTag: String
)

data class AiClusterLabel(
    val clusterId: Int,
    val title: String,
    val summary: String = ""
)

data class HybridGraphSearchResult(
    val allMatchIds: List<String>,
    val semanticOnlyIds: Set<String>
)

/**
 * Unified AI engine powering the Connection Graph end-to-end:
 * 1. Hybrid Cloud LLM (`VISUAL_GRAPH` -> `ASK_EMRE`) + On-Device GGUF (`LlamaCppBridge`) completion.
 * 2. AI-synthesized community cluster titles & summaries (cached by member-ID fingerprint).
 * 3. Grounded AI Path Explanations when tracing multi-hop paths between nodes.
 * 4. Grounded AI Node Insights right inside the node inspector.
 * 5. Hybrid Lexical + Dense Semantic Vector graph search (E5-Base / MiniLM).
 */
object ConnectionGraphAiEngine {

    private const val CLUSTER_CACHE_PREFS = "kg_ai_cluster_labels_v1"

    suspend fun isAnyAiAvailable(context: Context): Boolean {
        val appCtx = context.applicationContext
        val prefs = runCatching { AiPreferencesManager(appCtx) }.getOrNull()
        val slots = listOf(AiFeatureSlot.VISUAL_GRAPH, AiFeatureSlot.ASK_EMRE)
        for (slot in slots) {
            val cfg = runCatching { prefs?.currentConfigFor(slot) }.getOrNull()
            if (cfg != null && cfg.enabled && cfg.isConfigured && !LocalVlmVisionAnalyzer.isOnDeviceEndpoint(cfg.baseUrl)) {
                return true
            }
        }
        if (!GraphAiBehaviorSettings.load(appCtx).allowLocalGgufFallback) return false
        return runCatching {
            if (!LlamaCppBridge.isAvailable()) return@runCatching false
            val model = VlmModelManager.getSelectedModel(appCtx) ?: return@runCatching false
            VlmModelManager.isValidGgufFile(VlmModelManager.ggufFile(appCtx, model))
        }.getOrDefault(false)
    }

    /**
     * Completes a prompt using the configured Cloud LLM for [AiFeatureSlot.VISUAL_GRAPH]
     * (falling back to [AiFeatureSlot.ASK_EMRE]), or an installed on-device GGUF model
     * via [LlamaCppBridge] when offline or configured locally.
     */
    suspend fun completePrompt(
        context: Context,
        systemPrompt: String,
        userPrompt: String,
        maxTokens: Int = 700,
        temperature: Double = 0.15,
        expectJson: Boolean = false
    ): AiCompletionResult? {
        val appCtx = context.applicationContext
        val prefs = runCatching { AiPreferencesManager(appCtx) }.getOrNull()
        val remoteConfig = listOf(AiFeatureSlot.VISUAL_GRAPH, AiFeatureSlot.ASK_EMRE)
            .firstNotNullOfOrNull { slot ->
                runCatching { prefs?.currentConfigFor(slot) }.getOrNull()?.takeIf {
                    it.enabled && it.isConfigured && !LocalVlmVisionAnalyzer.isOnDeviceEndpoint(it.baseUrl)
                }
            }

        if (remoteConfig != null) {
            val sb = StringBuilder()
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    AiClient().streamChat(
                        config = remoteConfig,
                        messages = listOf(AiChatMessage(role = "user", content = userPrompt)),
                        systemPrompt = systemPrompt,
                        temperature = temperature,
                        maxTokens = maxTokens,
                        onDelta = { delta -> sb.append(delta) }
                    )
                }.getOrNull()
            }
            val raw = res?.getOrNull().orEmpty().ifBlank { sb.toString() }.trim()
            if (raw.isNotBlank()) return AiCompletionResult(raw, "cloud_llm")
        }

        if (!GraphAiBehaviorSettings.load(appCtx).allowLocalGgufFallback) return null
        val localRaw = withContext(Dispatchers.IO) {
            if (!LlamaCppBridge.isAvailable()) return@withContext null
            val model = runCatching { VlmModelManager.getSelectedModel(appCtx) }.getOrNull()
                ?: return@withContext null
            val gguf = VlmModelManager.ggufFile(appCtx, model)
            if (!VlmModelManager.isValidGgufFile(gguf)) return@withContext null
            val combined = buildString {
                appendLine(systemPrompt.trim())
                appendLine()
                appendLine(userPrompt.trim())
                if (expectJson) {
                    appendLine()
                    append("JSON:")
                }
            }
            runCatching {
                LlamaCppBridge.generateText(
                    modelPath = gguf.absolutePath,
                    prompt = combined,
                    grammar = null,
                    maxTokens = maxTokens.coerceAtMost(768),
                    threads = 4
                )
            }.getOrNull()?.trim()?.takeIf { it.isNotBlank() }
        }
        return localRaw?.let { AiCompletionResult(it, "local_llm") }
    }

    /**
     * Synthesizes crisp 2–4 word semantic topic titles and 1-sentence summaries for every
     * detected graph community in a single batched LLM call, backed by a fingerprint cache.
     */
    fun clearClusterLabelCache(context: Context): Int {
        val prefs = context.applicationContext.getSharedPreferences(CLUSTER_CACHE_PREFS, Context.MODE_PRIVATE)
        val count = prefs.all.size
        prefs.edit().clear().apply()
        return count
    }

    suspend fun synthesizeClusterLabels(
        context: Context,
        clusters: List<VisualGraphCluster>,
        nodes: List<VisualGraphNode>,
        edges: List<VisualGraphEdge>
    ): List<VisualGraphCluster> = withContext(Dispatchers.Default) {
        if (clusters.isEmpty()) return@withContext clusters
        val appCtx = context.applicationContext
        if (!GraphAiBehaviorSettings.load(appCtx).aiClusterNaming) return@withContext clusters
        val prefs = appCtx.getSharedPreferences(CLUSTER_CACHE_PREFS, Context.MODE_PRIVATE)
        val nodesByComm = nodes.groupBy { it.communityId }

        val resolved = HashMap<Int, AiClusterLabel>()
        val fingerprints = HashMap<Int, String>()
        val uncached = ArrayList<VisualGraphCluster>()

        for (cluster in clusters) {
            val members = nodesByComm[cluster.id].orEmpty()
            val fp = clusterFingerprint(members.map { it.id })
            fingerprints[cluster.id] = fp
            val cachedRaw = prefs.getString(fp, null)
            if (!cachedRaw.isNullOrBlank()) {
                val parsed = runCatching { JSONObject(cachedRaw) }.getOrNull()
                val title = parsed?.optString("title")?.trim().orEmpty()
                if (title.isNotBlank()) {
                    resolved[cluster.id] = AiClusterLabel(
                        clusterId = cluster.id,
                        title = title,
                        summary = parsed?.optString("summary")?.trim().orEmpty()
                    )
                    continue
                }
            }
            uncached.add(cluster)
        }

        if (uncached.isNotEmpty()) {
            val clusterSystem = GraphPromptSettings.getSystemPrompt(appCtx, GraphPromptSlot.CLUSTER_NAMING)
            val clusterInstr = GraphPromptSettings.getUserInstructions(appCtx, GraphPromptSlot.CLUSTER_NAMING)
            val prompt = buildClusterLabelPrompt(uncached.take(12), nodesByComm, edges, headerInstructions = clusterInstr)
            val completion = completePrompt(
                context = appCtx,
                systemPrompt = clusterSystem,
                userPrompt = prompt,
                maxTokens = 700,
                temperature = 0.15,
                expectJson = true
            )
            if (completion != null) {
                val parsed = parseClusterLabelsJson(completion.text)
                val editor = prefs.edit()
                for (item in parsed) {
                    resolved[item.clusterId] = item
                    val fp = fingerprints[item.clusterId]
                    if (fp != null) {
                        val obj = JSONObject()
                            .put("title", item.title)
                            .put("summary", item.summary)
                        editor.putString(fp, obj.toString())
                    }
                }
                editor.apply()
            }
        }

        applyClusterLabels(clusters, resolved)
    }

    /**
     * Generates a grounded 2-sentence explanation of why [pathNodes] connect along [edges].
     */
    suspend fun explainConnectionPath(
        context: Context,
        pathNodes: List<VisualGraphNode>,
        edges: List<VisualGraphEdge>
    ): String? {
        if (pathNodes.size < 2) return null
        val appCtx = context.applicationContext
        if (!GraphAiBehaviorSettings.load(appCtx).aiPathExplanation) return null
        val sys = GraphPromptSettings.getSystemPrompt(appCtx, GraphPromptSlot.PATH_EXPLANATION)
        val instr = GraphPromptSettings.getUserInstructions(appCtx, GraphPromptSlot.PATH_EXPLANATION)
        val prompt = buildPathExplanationPrompt(pathNodes, edges, headerInstructions = instr)
        val completion = completePrompt(
            context = appCtx,
            systemPrompt = sys,
            userPrompt = prompt,
            maxTokens = 220,
            temperature = 0.2,
            expectJson = false
        )
        return completion?.text
            ?.replace(Regex("\\s+"), " ")
            ?.trim()
            ?.take(360)
            ?.takeIf { it.isNotBlank() }
    }

    /**
     * Generates a grounded 2–3 sentence AI insight for a focused node right inside the graph inspector.
     */
    suspend fun synthesizeNodeInsight(
        context: Context,
        focus: VisualGraphNode,
        neighbors: List<VisualGraphNeighbor>,
        recalls: List<AssociativeRecallHit>
    ): String? {
        val appCtx = context.applicationContext
        val sys = GraphPromptSettings.getSystemPrompt(appCtx, GraphPromptSlot.NODE_INSIGHT)
        val instr = GraphPromptSettings.getUserInstructions(appCtx, GraphPromptSlot.NODE_INSIGHT)
        val prompt = buildNodeInsightPrompt(focus, neighbors, recalls, headerInstructions = instr)
        val completion = completePrompt(
            context = appCtx,
            systemPrompt = sys,
            userPrompt = prompt,
            maxTokens = 260,
            temperature = 0.2,
            expectJson = false
        )
        return completion?.text
            ?.replace(Regex("\\s+"), " ")
            ?.trim()
            ?.take(440)
            ?.takeIf { it.isNotBlank() }
    }

    /**
     * Hybrid Lexical + Dense Semantic Vector graph search.
     * Exact/token lexical hits rank first; conceptual vector hits from E5-Base / MiniLM
     * append behind them so natural-language queries match related photos, notes, and files.
     */
    suspend fun hybridSemanticSearchNodes(
        context: Context,
        nodes: List<VisualGraphNode>,
        query: String,
        maxSemanticHits: Int = 24
    ): HybridGraphSearchResult = withContext(Dispatchers.Default) {
        val trimmed = query.trim()
        if (trimmed.isEmpty() || nodes.isEmpty()) {
            return@withContext HybridGraphSearchResult(emptyList(), emptySet())
        }

        val lexicalMatches = VisualKnowledgeGraphEngine.searchNodes(nodes, trimmed)
        val appCtx = context.applicationContext
        if (!GraphAiBehaviorSettings.load(appCtx).semanticVectorSearch) {
            return@withContext HybridGraphSearchResult(lexicalMatches, emptySet())
        }
        val profile = SemanticIndexingSettings.getSelectedProfile(appCtx)
        if (trimmed.length < 3 || !SemanticModelManager.isKnowledgeModelInstalled(appCtx, profile)) {
            return@withContext HybridGraphSearchResult(lexicalMatches, emptySet())
        }

        val queryVec = runCatching {
            MediaKnowledgeEmbedder.embedQuery(appCtx, trimmed, profile)
        }.getOrNull() ?: return@withContext HybridGraphSearchResult(lexicalMatches, emptySet())

        val hits = runCatching {
            MediaKnowledgeStore.getInstance(appCtx).searchSimilar(
                queryEmbedding = queryVec,
                minSimilarity = KnowledgeGraphExtractor.defaultDocumentSimilarityThreshold(profile) * 0.88f,
                limit = maxSemanticHits,
                modelId = profile.knowledgeModelId
            )
        }.getOrDefault(emptyList())

        if (hits.isEmpty()) {
            return@withContext HybridGraphSearchResult(lexicalMatches, emptySet())
        }

        val nodeByUri = HashMap<String, MutableList<String>>(nodes.size * 2)
        for (node in nodes) {
            if (node.sourceUri.isNotBlank()) {
                nodeByUri.getOrPut(node.sourceUri) { ArrayList(2) }.add(node.id)
            }
            nodeByUri.getOrPut(node.id) { ArrayList(2) }.add(node.id)
        }

        val semanticIds = ArrayList<String>(hits.size)
        for (hit in hits) {
            val matched = nodeByUri[hit.mediaUri].orEmpty()
            for (nodeId in matched) {
                semanticIds.add(nodeId)
            }
        }

        mergeHybridSearchResults(lexicalMatches, semanticIds)
    }

    internal fun clusterFingerprint(memberIds: List<String>): String {
        val sorted = memberIds.distinct().sorted()
        val digest = MessageDigest.getInstance("SHA-256")
        for (id in sorted) {
            digest.update(id.toByteArray(Charsets.UTF_8))
            digest.update(0)
        }
        return digest.digest().take(12).joinToString("") { "%02x".format(it) }
    }

    internal fun buildClusterLabelPrompt(
        clusters: List<VisualGraphCluster>,
        nodesByComm: Map<Int, List<VisualGraphNode>>,
        edges: List<VisualGraphEdge>,
        headerInstructions: String = GraphPromptSlot.CLUSTER_NAMING.defaultUserInstructions
    ): String = buildString {
        appendLine(headerInstructions.trim())
        appendLine()
        val nodeById = nodesByComm.values.flatten().associateBy { it.id }
        for (c in clusters) {
            val members = nodesByComm[c.id].orEmpty().sortedByDescending { it.degree }
            val topMembers = members.take(10).joinToString(", ") {
                "${it.label} (${VisualKnowledgeGraphEngine.formatKindSingular(it.kind)})"
            }
            val memberIds = members.map { it.id }.toHashSet()
            val sampleEdges = edges.asSequence()
                .filter { it.sourceId in memberIds && it.targetId in memberIds }
                .take(4)
                .mapNotNull { e ->
                    val a = nodeById[e.sourceId]?.label ?: return@mapNotNull null
                    val b = nodeById[e.targetId]?.label ?: return@mapNotNull null
                    "$a -[${VisualKnowledgeGraphEngine.formatRelationLabel(e.relationType)}]-> $b"
                }
                .joinToString("; ")
            appendLine("Community id=${c.id} (${c.nodeCount} nodes): $topMembers")
            if (sampleEdges.isNotBlank()) appendLine("  Links: $sampleEdges")
        }
    }

    internal fun parseClusterLabelsJson(raw: String): List<AiClusterLabel> {
        val start = raw.indexOf('[')
        val end = raw.lastIndexOf(']')
        if (start < 0 || end <= start) return emptyList()
        val arr = runCatching { JSONArray(raw.substring(start, end + 1)) }.getOrNull() ?: return emptyList()
        val out = ArrayList<AiClusterLabel>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val id = obj.optInt("id", Int.MIN_VALUE)
            val title = obj.optString("title").trim().replace(Regex("\\s+"), " ").take(34)
            if (id == Int.MIN_VALUE || title.length < 2) continue
            val summary = obj.optString("summary").trim().replace(Regex("\\s+"), " ").take(180)
            out.add(AiClusterLabel(clusterId = id, title = title, summary = summary))
        }
        return out
    }

    internal fun applyClusterLabels(
        clusters: List<VisualGraphCluster>,
        labelsById: Map<Int, AiClusterLabel>
    ): List<VisualGraphCluster> {
        if (labelsById.isEmpty()) return clusters
        return clusters.map { cluster ->
            val ai = labelsById[cluster.id]
            if (ai != null && ai.title.isNotBlank()) {
                cluster.copy(
                    label = ai.title,
                    summary = ai.summary,
                    isAiLabeled = true
                )
            } else {
                cluster
            }
        }
    }

    internal fun mergeHybridSearchResults(
        lexicalIds: List<String>,
        semanticIds: List<String>
    ): HybridGraphSearchResult {
        val seen = LinkedHashSet<String>(lexicalIds.size + semanticIds.size)
        for (id in lexicalIds) seen.add(id)
        val semanticOnly = LinkedHashSet<String>()
        for (id in semanticIds) {
            if (seen.add(id)) {
                semanticOnly.add(id)
            }
        }
        return HybridGraphSearchResult(
            allMatchIds = seen.toList(),
            semanticOnlyIds = semanticOnly
        )
    }

    internal fun buildPathExplanationPrompt(
        pathNodes: List<VisualGraphNode>,
        edges: List<VisualGraphEdge>,
        headerInstructions: String = GraphPromptSlot.PATH_EXPLANATION.defaultUserInstructions
    ): String = buildString {
        appendLine(headerInstructions.trim())
        for (i in pathNodes.indices) {
            val node = pathNodes[i]
            append("${i + 1}. ${node.label} (${VisualKnowledgeGraphEngine.formatKindSingular(node.kind)})")
            if (node.description.isNotBlank()) {
                append(" — ${node.description.take(100)}")
            }
            appendLine()
            if (i < pathNodes.lastIndex) {
                val next = pathNodes[i + 1]
                val edge = edges.firstOrNull {
                    (it.sourceId == node.id && it.targetId == next.id) ||
                        (it.sourceId == next.id && it.targetId == node.id)
                }
                val rel = edge?.let { VisualKnowledgeGraphEngine.formatRelationLabel(it.relationType) } ?: "connected to"
                val desc = edge?.description?.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
                appendLine("   --[$rel$desc]-->")
            }
        }
    }

    internal fun buildNodeInsightPrompt(
        focus: VisualGraphNode,
        neighbors: List<VisualGraphNeighbor>,
        recalls: List<AssociativeRecallHit>,
        headerInstructions: String = GraphPromptSlot.NODE_INSIGHT.defaultUserInstructions
    ): String = buildString {
        appendLine(headerInstructions.trim())
        append("Focused node: \"${focus.label}\" (${VisualKnowledgeGraphEngine.formatKindSingular(focus.kind)}, ${focus.degree} links)")
        if (focus.description.isNotBlank()) {
            append("\nDescription: ${focus.description.take(180)}")
        }
        if (neighbors.isNotEmpty()) {
            appendLine("\nDirect connections:")
            for (nb in neighbors.take(10)) {
                val dir = if (nb.isOutgoing) "→" else "←"
                appendLine("- $dir [${VisualKnowledgeGraphEngine.formatRelationLabel(nb.relationType)}] ${nb.node.label} (${VisualKnowledgeGraphEngine.formatKindSingular(nb.node.kind)})")
            }
        }
        if (recalls.isNotEmpty()) {
            appendLine("\nIndirect associative recalls:")
            for (r in recalls.take(5)) {
                appendLine("- ${r.label} (${VisualKnowledgeGraphEngine.formatKindSingular(r.kind)}, score ${(r.score * 100).toInt()}%)")
            }
        }
    }
}
