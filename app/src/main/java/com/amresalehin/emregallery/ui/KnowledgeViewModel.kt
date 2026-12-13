package com.amresalehin.emregallery.ui

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import com.amresalehin.emregallery.IndexingForegroundService
import com.amresalehin.emregallery.knowledge.KnowledgeIndexingSettings
import kotlin.math.roundToInt
import androidx.lifecycle.viewModelScope
import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.data.preferences.AiConfig
import com.amresalehin.emregallery.data.preferences.AiPreferencesManager
import com.amresalehin.emregallery.knowledge.AssociativeRecallEngine
import com.amresalehin.emregallery.knowledge.AssociativeRecallResult
import com.amresalehin.emregallery.knowledge.ConnectedKnowledgeNode
import com.amresalehin.emregallery.knowledge.GroundedClaim
import com.amresalehin.emregallery.knowledge.KnowledgeEdge
import com.amresalehin.emregallery.knowledge.KnowledgeEvolutionEvent
import com.amresalehin.emregallery.knowledge.KnowledgeGraphEngine
import com.amresalehin.emregallery.knowledge.KnowledgeGraphEvents
import com.amresalehin.emregallery.knowledge.KnowledgeGraphStore
import com.amresalehin.emregallery.knowledge.KnowledgeGraphSummary
import com.amresalehin.emregallery.knowledge.KnowledgeInsight
import com.amresalehin.emregallery.knowledge.KnowledgeMemoryDynamics
import com.amresalehin.emregallery.knowledge.KnowledgeNode
import com.amresalehin.emregallery.knowledge.KnowledgeNodeType
import com.amresalehin.emregallery.ocr.vlm.LocalVlmVisionAnalyzer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.amresalehin.emregallery.knowledge.KnowledgeInsightCategory
import kotlinx.coroutines.flow.combine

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

data class KnowledgeOverviewCounts(
    val constellationNodeCount: Int = 0,
    val constellationEdgeCount: Int = 0,
    val conceptCount: Int = 0,
    val synthesisCount: Int = 0,
    val episodeCount: Int = 0,
    val eventCount: Int = 0,
    val peopleCount: Int = 0,
    val placeCount: Int = 0,
    val noteCount: Int = 0,
    val aiConfigured: Boolean = false
)

internal object KnowledgeOverviewSnapshotCache {
    private const val PREFS_NAME = "knowledge_overview_snapshot_cache"
    private const val KEY_HAS_SNAPSHOT = "has_snapshot"

    fun load(context: Context): KnowledgeOverviewCounts? {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_HAS_SNAPSHOT, false)) return null
        return KnowledgeOverviewCounts(
            constellationNodeCount = prefs.getInt("constellation_nodes", 0),
            constellationEdgeCount = prefs.getInt("constellation_edges", 0),
            conceptCount = prefs.getInt("concepts", 0),
            synthesisCount = prefs.getInt("syntheses", 0),
            episodeCount = prefs.getInt("episodes", 0),
            eventCount = prefs.getInt("events", 0),
            peopleCount = prefs.getInt("people", 0),
            placeCount = prefs.getInt("places", 0),
            noteCount = prefs.getInt("notes", 0),
            aiConfigured = prefs.getBoolean("ai_configured", false)
        )
    }

    fun save(context: Context, counts: KnowledgeOverviewCounts) {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_HAS_SNAPSHOT, true)
            .putInt("constellation_nodes", counts.constellationNodeCount)
            .putInt("constellation_edges", counts.constellationEdgeCount)
            .putInt("concepts", counts.conceptCount)
            .putInt("syntheses", counts.synthesisCount)
            .putInt("episodes", counts.episodeCount)
            .putInt("events", counts.eventCount)
            .putInt("people", counts.peopleCount)
            .putInt("places", counts.placeCount)
            .putInt("notes", counts.noteCount)
            .putBoolean("ai_configured", counts.aiConfigured)
            .apply()
    }

    fun clear(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .apply()
    }
}

data class KnowledgeUiState(
    val summary: KnowledgeGraphSummary = KnowledgeGraphSummary(),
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
    val constellationNodeMediaUris: Map<String, List<String>> = emptyMap(),
    val evolutionEvents: List<KnowledgeEvolutionEvent> = emptyList(),
    val inspectedNode: InspectedNodeState? = null,
    val isExtracting: Boolean = false,
    val extractionPercent: Int = 0,
    val extractionPaused: Boolean = false,
    val extractionStage: String = "",
    val isConsolidating: Boolean = false,
    val consolidationStatus: String? = null,
    val isSynthesizingAi: Boolean = false,
    val statusMessage: String? = null,
    val aiConfigured: Boolean = false,
    val hasLoadedInitialSnapshot: Boolean = false,
    val cachedOverview: KnowledgeOverviewCounts? = null
)

class KnowledgeViewModel(application: Application) : AndroidViewModel(application) {

    private val appCtx = application.applicationContext
    private val store get() = KnowledgeGraphStore.getInstance(appCtx)
    private val recallEngine get() = AssociativeRecallEngine(store)
    private val aiPrefs = AiPreferencesManager(appCtx)

    companion object {
        @Volatile
        private var lastLoadedState: KnowledgeUiState? = null

        fun clearCachedState() {
            lastLoadedState = null
        }
    }

    private fun buildInitialUiState(): KnowledgeUiState {
        val snap = IndexingForegroundService.taskStates.value[IndexingForegroundService.TASK_KNOWLEDGE]
        val isExt = snap?.running == true
        val extPct = if (snap != null && snap.total > 0) {
            ((snap.processed.toFloat() / snap.total.toFloat()).coerceIn(0f, 1f) * 100f).roundToInt()
        } else 0
        val extPaused = snap?.running == true && snap.paused
        val extStage = if (isExt) snap?.stage.orEmpty() else ""

        val mem = lastLoadedState
        if (mem != null && mem.hasLoadedInitialSnapshot) {
            return mem.copy(
                searchQuery = "",
                recallResult = null,
                inspectedNode = null,
                isExtracting = isExt,
                extractionPercent = extPct,
                extractionPaused = extPaused,
                extractionStage = extStage,
                isConsolidating = false,
                consolidationStatus = null,
                isSynthesizingAi = false,
                statusMessage = null
            )
        }
        val cached = KnowledgeOverviewSnapshotCache.load(appCtx)
        return KnowledgeUiState(
            isExtracting = isExt,
            extractionPercent = extPct,
            extractionPaused = extPaused,
            extractionStage = extStage,
            aiConfigured = cached?.aiConfigured ?: false,
            cachedOverview = cached
        )
    }

    private val _uiState = MutableStateFlow(buildInitialUiState())
    val uiState: StateFlow<KnowledgeUiState> = _uiState.asStateFlow()

    private var recallJob: Job? = null
    private var refreshJob: Job? = null
    private var debouncedEventJob: Job? = null
    private var statusClearJob: Job? = null
    private var latestAiConfig: AiConfig = AiConfig()

    init {
        viewModelScope.launch {
            combine(
                aiPrefs.aiConfig,
                KnowledgeIndexingSettings.settingsVersion
            ) { _, _ -> Unit }.collect {
                val cfg = KnowledgeIndexingSettings.resolveKnowledgeAiConfig(appCtx)
                latestAiConfig = cfg
                val canSynthesizeText = cfg.enabled &&
                    cfg.isConfigured &&
                    !LocalVlmVisionAnalyzer.isOnDeviceEndpoint(cfg.baseUrl)
                _uiState.update { it.copy(aiConfigured = canSynthesizeText) }
            }
        }
        viewModelScope.launch {
            var wasRunning = false
            IndexingForegroundService.taskStates.collect { snapshots ->
                val snap = snapshots[IndexingForegroundService.TASK_KNOWLEDGE]
                val running = snap?.running == true
                val paused = running && snap.paused
                val pct = if (snap != null && snap.total > 0) {
                    ((snap.processed.toFloat() / snap.total.toFloat()).coerceIn(0f, 1f) * 100f).roundToInt()
                } else 0
                _uiState.update {
                    it.copy(
                        isExtracting = running,
                        extractionPercent = pct,
                        extractionPaused = paused,
                        extractionStage = if (running) snap?.stage.orEmpty().takeUnless { it.equals("downloading", ignoreCase = true) }.orEmpty() else ""
                    )
                }
                if (wasRunning && !running) {
                    refreshGraphSnapshot()
                    if (snap?.error.isNullOrBlank()) {
                        showTransientStatus("Updated")
                    }
                }
                wasRunning = running
            }
        }
        viewModelScope.launch {
            KnowledgeGraphEvents.updates.collect {
                debouncedEventJob?.cancel()
                debouncedEventJob = viewModelScope.launch {
                    delay(120L)
                    refreshGraphSnapshot()
                }
            }
        }
        refreshGraphSnapshot()
    }

    private fun showTransientStatus(message: String, durationMs: Long = 3500L) {
        statusClearJob?.cancel()
        _uiState.update { it.copy(statusMessage = message) }
        statusClearJob = viewModelScope.launch {
            delay(durationMs)
            _uiState.update { state ->
                if (state.statusMessage == message) state.copy(statusMessage = null) else state
            }
        }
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
            val result = try {
                recallEngine.recallForQuery(trimmed, maxConcepts = 16, maxMedia = 32, reinforceRecalled = false)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                null
            }
            ensureActive()
            _uiState.update { state ->
                if (state.searchQuery.trim() == trimmed) {
                    state.copy(recallResult = result)
                } else {
                    state
                }
            }
        }
    }

    fun refreshGraphSnapshot() {
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            val summary = store.getSummary()
            val seedNodes = store.getTopActiveNodes(limit = 48, includeMedia = false, nowMillis = now)
            val constellationMap = LinkedHashMap<String, KnowledgeNode>(64)
            seedNodes.forEach { constellationMap[it.id] = it }
            for (seed in seedNodes.take(12)) {
                if (constellationMap.size >= 64) break
                for (conn in store.getNeighbors(seed.id, limit = 16)) {
                    if (constellationMap.size >= 64) break
                    if (conn.node.type != KnowledgeNodeType.MEDIA && !conn.node.isMuted) {
                        constellationMap.putIfAbsent(conn.node.id, conn.node)
                    }
                }
            }
            val topNodes = constellationMap.values.toList()
            val topNodeIds = topNodes.mapTo(HashSet(topNodes.size)) { it.id }
            val topEdges = store.getEdgesAmong(topNodeIds)
                .sortedByDescending { it.effectiveWeight(now) }
                .take(180)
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

            // Single batched SQL lookup for all node & insight preview media URIs (eliminates N+1 queries)
            val allCollectionNodes = (concepts + episodes + people + places + notes + topNodes).distinctBy { it.id }
            val allPreviewNodeIds = LinkedHashSet<String>(allCollectionNodes.size + insights.size * 2)
            allCollectionNodes.forEach { allPreviewNodeIds.add(it.id) }
            insights.forEach { ins ->
                if (ins.sourceUris.size < 6) {
                    ins.relatedNodeIds.forEach { allPreviewNodeIds.add(it) }
                }
            }
            val constellationMediaByNode = store.getPreviewMediaUrisForNodes(
                topNodeIds,
                maxPerNode = Int.MAX_VALUE
            )
            val nonConstellationPreviewIds = allPreviewNodeIds.filterNot { it in topNodeIds }
            val otherMediaByNode = store.getPreviewMediaUrisForNodes(nonConstellationPreviewIds, maxPerNode = 6)
            fun previewMediaForNode(nodeId: String): List<String> =
                constellationMediaByNode[nodeId]?.take(6) ?: otherMediaByNode[nodeId].orEmpty()

            val insightPreviewUris = insights.associate { insight ->
                val uris = LinkedHashSet<String>()
                insight.sourceUris.forEach { if (uris.size < 6) uris.add(it) }
                if (uris.size < 6) {
                    for (nodeId in insight.relatedNodeIds) {
                        if (uris.size >= 6) break
                        val nodeMedia = previewMediaForNode(nodeId)
                        for (uri in nodeMedia) {
                            if (uris.size >= 6) break
                            uris.add(uri)
                        }
                    }
                }
                insight.id to uris.toList()
            }
            val nodePreviewUris = allCollectionNodes.associate { node ->
                node.id to previewMediaForNode(node.id)
            }
            val constellationNodeMediaUris = topNodes.associate { node ->
                node.id to constellationMediaByNode[node.id].orEmpty()
            }
            val events = store.getRecentEvolutionEvents(limit = 25)

            val synthesisCount = insights.count {
                it.category == com.amresalehin.emregallery.knowledge.KnowledgeInsightCategory.AI_SYNTHESIS ||
                    (it.isPinned && it.category != com.amresalehin.emregallery.knowledge.KnowledgeInsightCategory.NOTE)
            }
            val overview = KnowledgeOverviewCounts(
                constellationNodeCount = topNodes.size,
                constellationEdgeCount = topEdges.size,
                conceptCount = summary.conceptCount,
                synthesisCount = synthesisCount,
                episodeCount = summary.episodeCount,
                eventCount = events.size,
                peopleCount = summary.personCount,
                placeCount = summary.placeCount,
                noteCount = summary.noteCount,
                aiConfigured = _uiState.value.aiConfigured
            )
            KnowledgeOverviewSnapshotCache.save(appCtx, overview)

            _uiState.update {
                val next = it.copy(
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
                    constellationNodeMediaUris = constellationNodeMediaUris,
                    evolutionEvents = events,
                    hasLoadedInitialSnapshot = true,
                    cachedOverview = overview
                )
                lastLoadedState = next
                next
            }
        }
    }

    fun syncAndConsolidate(media: List<MediaItem>) {
        if (_uiState.value.isExtracting || _uiState.value.isConsolidating) return
        viewModelScope.launch {
            val cfg = KnowledgeIndexingSettings.resolveKnowledgeAiConfig(appCtx)
            latestAiConfig = cfg
            if (media.isEmpty()) {
                showTransientStatus("No media")
                return@launch
            }
            _uiState.update { it.copy(isExtracting = true, extractionPaused = false, statusMessage = null) }
            IndexingForegroundService.startKnowledge(appCtx, rescanAll = false, retryFailedOnly = false)
        }
    }

    fun synthesizeWithAi() {
        if (_uiState.value.isSynthesizingAi) return
        viewModelScope.launch {
            _uiState.update { it.copy(isSynthesizingAi = true, statusMessage = "Synthesizing insights…") }
            try {
                val freshKgCfg = withContext(Dispatchers.IO) {
                    KnowledgeIndexingSettings.resolveKnowledgeAiConfig(appCtx)
                }
                val remoteCfg = when {
                    freshKgCfg.enabled && freshKgCfg.isConfigured &&
                        !LocalVlmVisionAnalyzer.isOnDeviceEndpoint(freshKgCfg.baseUrl) -> freshKgCfg
                    latestAiConfig.enabled && latestAiConfig.isConfigured &&
                        !LocalVlmVisionAnalyzer.isOnDeviceEndpoint(latestAiConfig.baseUrl) -> latestAiConfig
                    else -> null
                }

                if (remoteCfg != null) {
                    val res = KnowledgeGraphEngine.synthesizeWithAi(appCtx, remoteCfg)
                    res.onSuccess { list ->
                        if (list.isNotEmpty()) {
                            _uiState.update {
                                it.copy(
                                    isSynthesizingAi = false,
                                    statusMessage = "Synthesized ${list.size} new insights"
                                )
                            }
                            refreshGraphSnapshot()
                            return@launch
                        }
                    }
                }

                // On-device narrative synthesis fallback when remote LLM is unavailable or returned empty
                val localList = withContext(Dispatchers.IO) {
                    synthesizeOnDeviceLifeInsights()
                }
                _uiState.update {
                    it.copy(
                        isSynthesizingAi = false,
                        statusMessage = if (localList.isNotEmpty()) {
                            "Synthesized ${localList.size} insights"
                        } else {
                            "Index more photos to synthesize insights"
                        }
                    )
                }
                refreshGraphSnapshot()
            } catch (ce: CancellationException) {
                _uiState.update { it.copy(isSynthesizingAi = false) }
                throw ce
            } catch (t: Throwable) {
                _uiState.update {
                    it.copy(
                        isSynthesizingAi = false,
                        statusMessage = t.message?.take(120)?.ifBlank { null } ?: "Could not synthesize insights"
                    )
                }
            }
        }
    }

    private fun synthesizeOnDeviceLifeInsights(): List<KnowledgeInsight> {
        val now = System.currentTimeMillis()
        val episodes = store.getNodesByType(KnowledgeNodeType.EPISODE, limit = 60)
            .sortedByDescending { it.lastSeenMillis }
        val people = store.getNodesByType(KnowledgeNodeType.PERSON, limit = 40)
            .sortedByDescending { it.evidenceCount }
        val places = store.getNodesByType(KnowledgeNodeType.PLACE, limit = 40)
            .sortedByDescending { it.evidenceCount }
        val concepts = store.getNodesByType(KnowledgeNodeType.CONCEPT, limit = 60)
            .sortedByDescending { KnowledgeMemoryDynamics.normalizedSalience(it.effectiveActivation(now)) * it.evidenceCount }

        if (episodes.isEmpty() && people.isEmpty() && places.isEmpty() && concepts.isEmpty()) {
            return emptyList()
        }

        val created = mutableListOf<KnowledgeInsight>()
        val monthFmt = java.text.SimpleDateFormat("MMM yyyy", java.util.Locale.US)

        // 1. Recent life chapter reflection
        episodes.firstOrNull()?.let { latest ->
            val neighbors = store.getNeighbors(latest.id, limit = 24)
            val mediaUris = neighbors.filter { it.node.type == KnowledgeNodeType.MEDIA }
                .map { it.node.canonicalKey }.distinct().take(8)
            val coConcepts = neighbors.filter { it.node.type == KnowledgeNodeType.CONCEPT }
                .map { it.node.label }.distinct().take(3)
            val coPeople = neighbors.filter { it.node.type == KnowledgeNodeType.PERSON }
                .map { it.node.label }.distinct().take(2)
            val body = buildString {
                append("Your most recent chapter, \"${latest.label}\", captures ${latest.evidenceCount} moments")
                if (latest.lastSeenMillis > 0L) append(" around ${monthFmt.format(java.util.Date(latest.lastSeenMillis))}")
                append(".")
                if (coPeople.isNotEmpty()) append(" Shared closely with ${coPeople.joinToString(" & ")}.")
                if (coConcepts.isNotEmpty()) append(" Recurring themes include ${coConcepts.joinToString(", ")}.")
            }
            created += KnowledgeInsight(
                id = "ins_local_recent_chapter",
                category = KnowledgeInsightCategory.AI_SYNTHESIS,
                title = "Current Chapter: ${latest.label}",
                body = body,
                relatedNodeIds = listOf(latest.id),
                sourceUris = mediaUris,
                confidence = 0.86f,
                createdAtMillis = now,
                updatedAtMillis = now
            )
        }

        // 2. Strongest recurring anchor (top person + place or top concept)
        val topPerson = people.firstOrNull()
        val topPlace = places.firstOrNull()
        if (topPerson != null || topPlace != null) {
            val anchor = topPerson ?: topPlace!!
            val neighbors = store.getNeighbors(anchor.id, limit = 24)
            val mediaUris = neighbors.filter { it.node.type == KnowledgeNodeType.MEDIA }
                .map { it.node.canonicalKey }.distinct().take(8)
            val linkedPlaces = neighbors.filter { it.node.type == KnowledgeNodeType.PLACE }
                .map { it.node.label }.distinct().take(2)
            val linkedThemes = neighbors.filter { it.node.type == KnowledgeNodeType.CONCEPT }
                .map { it.node.label }.distinct().take(3)
            val span = if (anchor.firstSeenMillis > 0L && anchor.lastSeenMillis > anchor.firstSeenMillis) {
                " from ${monthFmt.format(java.util.Date(anchor.firstSeenMillis))} to ${monthFmt.format(java.util.Date(anchor.lastSeenMillis))}"
            } else ""
            val body = buildString {
                append("${anchor.label} is one of the strongest threads in your library with ${anchor.evidenceCount} memories$span.")
                if (linkedPlaces.isNotEmpty()) append(" Frequently appears around ${linkedPlaces.joinToString(" and ")}.")
                if (linkedThemes.isNotEmpty()) append(" Often connected with ${linkedThemes.joinToString(", ")}.")
            }
            created += KnowledgeInsight(
                id = "ins_local_anchor_${anchor.id.take(12)}",
                category = KnowledgeInsightCategory.AI_SYNTHESIS,
                title = "Enduring Thread: ${anchor.label}",
                body = body,
                relatedNodeIds = listOf(anchor.id),
                sourceUris = mediaUris,
                confidence = 0.84f,
                createdAtMillis = now,
                updatedAtMillis = now
            )
        }

        // 3. Evolving focus / top cross-cutting theme
        if (concepts.size >= 2) {
            val primary = concepts[0]
            val secondary = concepts[1]
            val mediaUris = (
                store.getNeighbors(primary.id, limit = 12) +
                    store.getNeighbors(secondary.id, limit = 12)
                ).filter { it.node.type == KnowledgeNodeType.MEDIA }
                .map { it.node.canonicalKey }.distinct().take(8)
            val body = "Across your visual history, ${primary.label} (${primary.evidenceCount} memories) and ${secondary.label} (${secondary.evidenceCount} memories) stand out as your most persistent recurring interests."
            created += KnowledgeInsight(
                id = "ins_local_focus_themes",
                category = KnowledgeInsightCategory.AI_SYNTHESIS,
                title = "What You Capture Most",
                body = body,
                relatedNodeIds = listOf(primary.id, secondary.id),
                sourceUris = mediaUris,
                confidence = 0.82f,
                createdAtMillis = now,
                updatedAtMillis = now
            )
        }

        created.forEach { store.upsertInsight(it) }
        return created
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
            val relatedInsights = store.searchInsights(
                query = "",
                queryTokens = emptyList(),
                relatedNodeIds = setOf(nodeId),
                limit = 5
            )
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

    fun renameNode(nodeId: String, newLabel: String, newSummary: String? = null) {
        if (newLabel.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            val ok = store.renameNode(nodeId, newLabel, newSummary)
            if (ok) {
                withContext(Dispatchers.Main) {
                    _uiState.update { it.copy(statusMessage = "Updated \"${newLabel.trim()}\"") }
                }
                if (_uiState.value.inspectedNode?.node?.id == nodeId) {
                    inspectNode(nodeId)
                }
                refreshGraphSnapshot()
            }
        }
    }

    fun deleteNode(nodeId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            store.deleteNode(nodeId)
            withContext(Dispatchers.Main) {
                _uiState.update { state ->
                    state.copy(
                        inspectedNode = if (state.inspectedNode?.node?.id == nodeId) null else state.inspectedNode,
                        statusMessage = "Removed item from knowledge graph"
                    )
                }
            }
            refreshGraphSnapshot()
        }
    }

    fun mergeNodeInto(sourceNodeId: String, targetNodeId: String) {
        if (sourceNodeId == targetNodeId) return
        viewModelScope.launch(Dispatchers.IO) {
            val ok = store.mergeNodes(sourceNodeId, targetNodeId)
            if (ok) {
                withContext(Dispatchers.Main) {
                    _uiState.update { it.copy(statusMessage = "Merged nodes & preserved aliases") }
                }
                inspectNode(targetNodeId)
                refreshGraphSnapshot()
            }
        }
    }

    fun toggleInsightPin(insightId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            store.toggleInsightPinned(insightId)
            refreshGraphSnapshot()
        }
    }

    fun editInsight(insightId: String, newTitle: String, newBody: String) {
        if (newTitle.isBlank() && newBody.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            if (store.updateInsight(insightId, newTitle, newBody)) {
                withContext(Dispatchers.Main) {
                    _uiState.update { it.copy(statusMessage = "Saved verified insight") }
                }
                refreshGraphSnapshot()
            }
        }
    }

    fun muteInsight(insightId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            if (store.muteInsight(insightId)) {
                withContext(Dispatchers.Main) {
                    _uiState.update { it.copy(statusMessage = "Muted insight from knowledge graph") }
                }
                refreshGraphSnapshot()
            }
        }
    }

    fun toggleNodePin(nodeId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val pinned = store.toggleNodePinned(nodeId)
            withContext(Dispatchers.Main) {
                _uiState.update {
                    it.copy(statusMessage = if (pinned) "Pinned memory node" else "Unpinned memory node")
                }
            }
            if (_uiState.value.inspectedNode?.node?.id == nodeId) {
                inspectNode(nodeId)
            }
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
