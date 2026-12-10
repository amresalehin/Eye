package com.amresalehin.emregallery.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.data.preferences.AiConfig
import com.amresalehin.emregallery.data.preferences.AiPreferencesManager
import com.amresalehin.emregallery.knowledge.AssociativeRecallEngine
import com.amresalehin.emregallery.knowledge.AssociativeRecallResult
import com.amresalehin.emregallery.knowledge.ActivatedNode
import com.amresalehin.emregallery.knowledge.ConnectedKnowledgeNode
import com.amresalehin.emregallery.knowledge.GroundedClaim
import com.amresalehin.emregallery.knowledge.KnowledgeEdge
import com.amresalehin.emregallery.knowledge.KnowledgeEvolutionEvent
import com.amresalehin.emregallery.knowledge.KnowledgeGraphEngine
import com.amresalehin.emregallery.knowledge.KnowledgeGraphEvents
import com.amresalehin.emregallery.knowledge.KnowledgeGraphStore
import com.amresalehin.emregallery.knowledge.KnowledgeGraphSummary
import com.amresalehin.emregallery.knowledge.KnowledgeInsight
import com.amresalehin.emregallery.knowledge.KnowledgeNode
import com.amresalehin.emregallery.knowledge.KnowledgeNodeType
import com.amresalehin.emregallery.knowledge.KnowledgeMemoryDynamics
import com.amresalehin.emregallery.semantic.MediaKnowledgeEmbedder
import com.amresalehin.emregallery.semantic.MediaKnowledgeStore
import com.amresalehin.emregallery.semantic.SemanticIndexingSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class KnowledgeTab(val label: String) {
    OVERVIEW("Overview"),
    CONCEPTS("Concepts"),
    EPISODES("Episodes"),
    PEOPLE("People"),
    PLACES("Places"),
    NOTES("Notes")
}

data class InspectedNodeState(
    val node: KnowledgeNode,
    val neighbors: List<ConnectedKnowledgeNode>,
    val linkedMediaUris: List<String>,
    val relatedInsights: List<KnowledgeInsight>,
    val groundedClaims: List<GroundedClaim> = emptyList()
)

data class KnowledgeUiState(
    val summary: KnowledgeGraphSummary = KnowledgeGraphSummary(),
    val selectedTab: KnowledgeTab = KnowledgeTab.OVERVIEW,
    val searchQuery: String = "",
    val recallResult: AssociativeRecallResult? = null,
    val constellationNodes: List<KnowledgeNode> = emptyList(),
    val constellationEdges: List<KnowledgeEdge> = emptyList(),
    val concepts: List<KnowledgeNode> = emptyList(),
    val episodes: List<KnowledgeNode> = emptyList(),
    val people: List<KnowledgeNode> = emptyList(),
    val places: List<KnowledgeNode> = emptyList(),
    val notes: List<KnowledgeNode> = emptyList(),
    val insights: List<KnowledgeInsight> = emptyList(),
    val insightPreviewUris: Map<String, List<String>> = emptyMap(),
    val nodePreviewUris: Map<String, List<String>> = emptyMap(),
    val evolutionEvents: List<KnowledgeEvolutionEvent> = emptyList(),
    val inspectedNode: InspectedNodeState? = null,
    val isConsolidating: Boolean = false,
    val consolidationStatus: String? = null,
    val isSynthesizingAi: Boolean = false,
    val statusMessage: String? = null,
    val aiConfigured: Boolean = false,
    val hasLoadedInitialSnapshot: Boolean = false
)

class KnowledgeViewModel(application: Application) : AndroidViewModel(application) {

    private val appCtx = application.applicationContext
    private val store = KnowledgeGraphStore.getInstance(appCtx)
    private val recallEngine = AssociativeRecallEngine(store)
    private val aiPrefs = AiPreferencesManager(appCtx)

    private val _uiState = MutableStateFlow(KnowledgeUiState())
    val uiState: StateFlow<KnowledgeUiState> = _uiState.asStateFlow()

    private var recallJob: Job? = null
    private var latestAiConfig: AiConfig = AiConfig()

    init {
        viewModelScope.launch {
            aiPrefs.aiConfig.collect { cfg ->
                latestAiConfig = cfg
                _uiState.update { it.copy(aiConfigured = cfg.enabled && cfg.isConfigured) }
            }
        }
        viewModelScope.launch {
            KnowledgeGraphEvents.updates.collect {
                refreshGraphSnapshot()
            }
        }
        refreshGraphSnapshot()
    }

    fun selectTab(tab: KnowledgeTab) {
        _uiState.update { it.copy(selectedTab = tab) }
    }

    fun updateSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
        recallJob?.cancel()
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            _uiState.update { it.copy(recallResult = null) }
            return
        }
        recallJob = viewModelScope.launch(Dispatchers.IO) {
            delay(140L)
            val graphResult = recallEngine.recallForQuery(
                trimmed,
                maxConcepts = 16,
                maxMedia = 32,
                reinforceRecalled = false
            )

            // Hybrid recall: preserve graph/claim matches and add dense semantic media matches.
            // If no local text embedding model is installed, the graph/lexical path remains usable.
            val profile = SemanticIndexingSettings.getSelectedProfile(appCtx)
            val semanticHits = runCatching {
                val queryVector = MediaKnowledgeEmbedder.embedQuery(appCtx, trimmed, profile)
                if (queryVector == null) emptyList()
                else MediaKnowledgeStore.getInstance(appCtx).searchSimilar(
                    queryEmbedding = queryVector,
                    minSimilarity = 0.32f,
                    limit = 32,
                    modelId = profile.knowledgeModelId
                )
            }.getOrDefault(emptyList())

            val semanticMedia = semanticHits.mapNotNull { hit ->
                val id = KnowledgeMemoryDynamics.canonicalNodeId(KnowledgeNodeType.MEDIA, hit.mediaUri)
                val node = store.getNode(id) ?: return@mapNotNull null
                ActivatedNode(
                    node = node,
                    activationScore = hit.similarity.coerceIn(0f, 1f),
                    hopDistance = 0,
                    reason = "Semantic match · ${(hit.similarity * 100f).toInt()}%"
                )
            }
            val mergedMedia = (graphResult.activatedMedia + semanticMedia)
                .groupBy { it.node.id }
                .values
                .mapNotNull { matches -> matches.maxByOrNull { it.activationScore } }
                .sortedByDescending { it.activationScore }
                .take(32)

            _uiState.update { it.copy(recallResult = graphResult.copy(activatedMedia = mergedMedia)) }
        }
    }

    fun refreshGraphSnapshot() {
        viewModelScope.launch(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            val summary = store.getSummary()
            val topNodes = store.getTopActiveNodes(limit = 22, includeMedia = false, nowMillis = now)
            val topNodeIds = topNodes.mapTo(HashSet()) { it.id }
            val topEdges = store.getEdgesAmong(topNodeIds)
                .sortedByDescending { it.effectiveWeight(now) }
                .take(40)
            val concepts = store.getNodesByType(KnowledgeNodeType.CONCEPT, limit = 150)
                .sortedByDescending { it.effectiveActivation(now) }
            val episodes = store.getNodesByType(KnowledgeNodeType.EPISODE, limit = 100)
                .sortedByDescending { it.lastSeenMillis }
            val people = store.getNodesByType(KnowledgeNodeType.PERSON, limit = 100)
                .sortedByDescending { it.effectiveActivation(now) }
            val places = store.getNodesByType(KnowledgeNodeType.PLACE, limit = 100)
                .sortedByDescending { it.effectiveActivation(now) }
            val notes = store.getNodesByType(KnowledgeNodeType.NOTE, limit = 100)
                .sortedByDescending { it.updatedAtMillis }
            val insights = store.getInsights(limit = 40)
            val previewCache = HashMap<String, List<String>>()
            val insightPreviewUris = insights.associate { insight ->
                val uris = LinkedHashSet<String>()
                insight.sourceUris.forEach { if (uris.size < 6) uris.add(it) }
                if (uris.size < 6) {
                    for (nodeId in insight.relatedNodeIds) {
                        if (uris.size >= 6) break
                        val nodeMedia = previewCache.getOrPut(nodeId) {
                            store.getNeighbors(nodeId, limit = 24)
                                .filter { it.node.type == KnowledgeNodeType.MEDIA }
                                .sortedByDescending { it.edge.effectiveWeight(now) }
                                .map { it.node.canonicalKey }
                                .take(6)
                        }
                        for (uri in nodeMedia) {
                            if (uris.size >= 6) break
                            uris.add(uri)
                        }
                    }
                }
                insight.id to uris.toList()
            }
            val allCollectionNodes = concepts + episodes + people + places + notes
            val nodePreviewUris = allCollectionNodes.associate { node ->
                val uris = previewCache.getOrPut(node.id) {
                    store.getNeighbors(node.id, limit = 24)
                        .filter { it.node.type == KnowledgeNodeType.MEDIA }
                        .sortedByDescending { it.edge.effectiveWeight(now) }
                        .map { it.node.canonicalKey }
                        .take(6)
                }
                node.id to uris
            }
            val events = store.getRecentEvolutionEvents(limit = 25)

            _uiState.update {
                it.copy(
                    summary = summary,
                    constellationNodes = topNodes,
                    constellationEdges = topEdges,
                    concepts = concepts,
                    episodes = episodes,
                    people = people,
                    places = places,
                    notes = notes,
                    insights = insights,
                    insightPreviewUris = insightPreviewUris,
                    nodePreviewUris = nodePreviewUris,
                    evolutionEvents = events,
                    hasLoadedInitialSnapshot = true
                )
            }
        }
    }

    fun syncAndConsolidate(media: List<MediaItem>) {
        if (_uiState.value.isConsolidating) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isConsolidating = true,
                    consolidationStatus = "Syncing…",
                    statusMessage = null
                )
            }
            val result = runCatching {
                KnowledgeGraphEngine.syncAndConsolidate(appCtx, media, useMultimodalAi = true, folderScoped = true) { stage, _, _ ->
                    _uiState.update { state -> state.copy(consolidationStatus = stage) }
                }
            }
            result.onSuccess { report ->
                _uiState.update {
                    it.copy(
                        isConsolidating = false,
                        consolidationStatus = null,
                        statusMessage = "Synced ${report.summary.totalNodes} nodes · ${report.summary.totalEdges} links · ${report.consolidatedEpisodes} chapters"
                    )
                }
                refreshGraphSnapshot()
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isConsolidating = false,
                        consolidationStatus = null,
                        statusMessage = err.localizedMessage ?: "Knowledge sync failed"
                    )
                }
            }
        }
    }

    fun synthesizeWithAi() {
        if (_uiState.value.isSynthesizingAi) return
        val cfg = latestAiConfig
        if (!cfg.enabled || !cfg.isConfigured) {
            _uiState.update { it.copy(statusMessage = "Configure an AI provider in AI & API Key settings first.") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isSynthesizingAi = true, statusMessage = null) }
            val res = KnowledgeGraphEngine.synthesizeWithAi(appCtx, cfg)
            res.onSuccess { list ->
                _uiState.update {
                    it.copy(
                        isSynthesizingAi = false,
                        statusMessage = if (list.isNotEmpty()) "Synthesized ${list.size} evolving insights" else "No new insights synthesized"
                    )
                }
                refreshGraphSnapshot()
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isSynthesizingAi = false,
                        statusMessage = err.localizedMessage ?: "AI synthesis failed"
                    )
                }
            }
        }
    }

    fun inspectNode(nodeId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            store.recordNodeAccess(nodeId)
            val node = store.getNode(nodeId) ?: return@launch
            val neighbors = store.getNeighbors(nodeId, limit = 80)
            val nonMediaNeighbors = neighbors.filter { it.node.type != KnowledgeNodeType.MEDIA }
                .sortedByDescending { it.edge.effectiveWeight() }
            val mediaUris = neighbors
                .filter { it.node.type == KnowledgeNodeType.MEDIA }
                .map { it.node.canonicalKey }
                .distinct()
                .take(24)
            val relatedInsights = store.getInsights(limit = 40)
                .filter { nodeId in it.relatedNodeIds }
                .take(5)
            val groundedClaims = store.getGroundedClaimsForNode(nodeId, limit = 12)

            withContext(Dispatchers.Main) {
                _uiState.update {
                    it.copy(
                        inspectedNode = InspectedNodeState(
                            node = node,
                            neighbors = nonMediaNeighbors,
                            linkedMediaUris = mediaUris,
                            relatedInsights = relatedInsights,
                            groundedClaims = groundedClaims
                        )
                    )
                }
            }
        }
    }

    fun closeNodeInspector() {
        _uiState.update { it.copy(inspectedNode = null) }
    }

    fun addUserNote(title: String, body: String) {
        if (title.isBlank() && body.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            KnowledgeGraphEngine.addUserNote(
                store = store,
                title = title,
                body = body
            )
            withContext(Dispatchers.Main) {
                _uiState.update { it.copy(statusMessage = "Note added & linked to your knowledge graph") }
            }
            refreshGraphSnapshot()
        }
    }

    fun toggleInsightPin(insightId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            store.toggleInsightPinned(insightId)
            refreshGraphSnapshot()
        }
    }

    fun deleteInsight(insightId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            store.deleteInsight(insightId)
            refreshGraphSnapshot()
        }
    }

    fun clearStatusMessage() {
        _uiState.update { it.copy(statusMessage = null) }
    }
}
