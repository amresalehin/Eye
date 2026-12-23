package com.amresalehin.emregallery.ui

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.amresalehin.emregallery.IndexingForegroundService
import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.semantic.ClipOnnxEngine
import com.amresalehin.emregallery.semantic.EmbeddingCluster
import com.amresalehin.emregallery.semantic.EmbeddingGraphCacheStore
import com.amresalehin.emregallery.semantic.EmbeddingGraphEdge
import com.amresalehin.emregallery.semantic.EmbeddingGraphEngine
import com.amresalehin.emregallery.semantic.EmbeddingGraphNode
import com.amresalehin.emregallery.semantic.EmbeddingGraphSnapshot
import com.amresalehin.emregallery.semantic.SemanticEmbeddingStore
import com.amresalehin.emregallery.semantic.SemanticIndexingSettings
import com.amresalehin.emregallery.semantic.SemanticModelManager
import com.amresalehin.emregallery.semantic.SemanticModelProfile
import com.amresalehin.emregallery.semantic.SemanticStoreEvents
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Preserved compatibility cache hook cleared during backup/restore by
 * [com.amresalehin.emregallery.backup.IntelligenceBackupManager].
 */
internal object ConstellationOverviewSnapshotCache {
    private const val PREFS_NAME = "knowledge_overview_snapshot_cache"

    fun clear(context: Context) {
        runCatching {
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .clear()
                .apply()
        }
        runCatching { EmbeddingGraphCacheStore.getInstance(context).clearAll() }
    }
}

enum class ConstellationLayoutMode {
    VISUAL_SIMILARITY,
    TIME_DEPTH_GRAPH
}

data class SimilarPhotoNeighbor(
    val uri: String,
    val similarity: Float
)

data class ConstellationUiState(
    val nodes: List<EmbeddingGraphNode> = emptyList(),
    val edges: List<EmbeddingGraphEdge> = emptyList(),
    val clusters: List<EmbeddingCluster> = emptyList(),
    val activeProfile: SemanticModelProfile = SemanticModelProfile.ACCURATE_MULTILINGUAL,
    val activeModelId: String = SemanticModelProfile.ACCURATE_MULTILINGUAL.visionModelId,
    val modelInstalled: Boolean = false,
    val isLoading: Boolean = true,
    val isComputingLayout: Boolean = false,
    val isSemanticIndexing: Boolean = false,
    val semanticIndexPercent: Int = 0,
    val isModelDownloading: Boolean = false,
    val modelDownloadPercent: Int = 0,
    val searchQuery: String = "",
    val isSearching: Boolean = false,
    val searchMatchScores: Map<String, Float> = emptyMap(),
    val focusedNeighbors: List<SimilarPhotoNeighbor> = emptyList(),
    val layoutMode: ConstellationLayoutMode = ConstellationLayoutMode.VISUAL_SIMILARITY,
    val spatialNodes: List<com.amresalehin.emregallery.semantic.SpatialGraphNode> = emptyList(),
    val spatialEdges: List<com.amresalehin.emregallery.pkm.GraphRelation> = emptyList(),
    val spatialBucketTargets: Map<String, com.amresalehin.emregallery.semantic.TimeBucketCameraTarget> = emptyMap(),
    val pendingCameraTarget: com.amresalehin.emregallery.semantic.TimeBucketCameraTarget? = null,
    val focusedGraphNeighbors: List<com.amresalehin.emregallery.pkm.GraphNeighborHit> = emptyList()
)

class ConstellationViewModel(application: Application) : AndroidViewModel(application) {

    private val appCtx = application.applicationContext
    private val embeddingStore get() = SemanticEmbeddingStore.getInstance(appCtx)
    private val layoutCacheStore get() = EmbeddingGraphCacheStore.getInstance(appCtx)

    companion object {
        @Volatile
        private var lastLoadedSnapshot: EmbeddingGraphSnapshot? = null
        @Volatile
        private var lastLoadedProfile: SemanticModelProfile? = null

        fun clearCachedState() {
            lastLoadedSnapshot = null
            lastLoadedProfile = null
            EmbeddingGraphCacheStore.resetInstanceForRestore()
        }
    }

    private fun buildInitialState(): ConstellationUiState {
        val selected = SemanticIndexingSettings.getSelectedProfile(appCtx)
        val snap = lastLoadedSnapshot
        val semTask = IndexingForegroundService.taskStates.value[IndexingForegroundService.TASK_SEMANTIC]
        val dlTask = IndexingForegroundService.taskStates.value[IndexingForegroundService.TASK_SEMANTIC_MODEL]
        val initialProfile = lastLoadedProfile ?: selected
        return ConstellationUiState(
            nodes = snap?.nodes.orEmpty(),
            edges = snap?.edges.orEmpty(),
            clusters = snap?.clusters.orEmpty(),
            activeProfile = initialProfile,
            activeModelId = snap?.modelId ?: initialProfile.visionModelId,
            modelInstalled = SemanticModelManager.isInstalled(appCtx, initialProfile),
            isLoading = snap == null,
            isSemanticIndexing = semTask?.running == true,
            semanticIndexPercent = progressPercent(semTask?.processed ?: 0, semTask?.total ?: 0),
            isModelDownloading = dlTask?.running == true,
            modelDownloadPercent = progressPercent(dlTask?.processed ?: 0, dlTask?.total ?: 0)
        )
    }

    private val _uiState = MutableStateFlow(buildInitialState())
    val uiState: StateFlow<ConstellationUiState> = _uiState.asStateFlow()

    private var resolveJob: Job? = null
    private var computeJob: Job? = null
    private var searchJob: Job? = null
    private var debouncedUpdateJob: Job? = null
    private var neighborsJob: Job? = null
    private var syncMediaJob: Job? = null
    private var timeDepthJob: Job? = null
    @Volatile
    private var activeFocusedUri: String? = null
    @Volatile
    private var inFlightComputeKey: String? = null
    @Volatile
    private var latestVisibleUris: Set<String>? = null
    @Volatile
    private var isScreenActive: Boolean = false
    @Volatile
    private var pendingRefreshOnResume: Boolean = false

    private fun isSemanticIndexingOrDownloading(): Boolean {
        val states = IndexingForegroundService.taskStates.value
        return states[IndexingForegroundService.TASK_SEMANTIC]?.running == true ||
            states[IndexingForegroundService.TASK_SEMANTIC_MODEL]?.running == true
    }

    init {
        viewModelScope.launch {
            var wasRunning = isSemanticIndexingOrDownloading()
            IndexingForegroundService.taskStates.collect { states ->
                val sem = states[IndexingForegroundService.TASK_SEMANTIC]
                val dl = states[IndexingForegroundService.TASK_SEMANTIC_MODEL]
                val semRunning = sem?.running == true
                val dlRunning = dl?.running == true
                _uiState.update {
                    val installed = SemanticModelManager.isInstalled(appCtx, it.activeProfile)
                    it.copy(
                        modelInstalled = installed,
                        isSemanticIndexing = semRunning,
                        semanticIndexPercent = progressPercent(sem?.processed ?: 0, sem?.total ?: 0),
                        isModelDownloading = dlRunning,
                        modelDownloadPercent = progressPercent(dl?.processed ?: 0, dl?.total ?: 0)
                    )
                }
                if (wasRunning && !semRunning && !dlRunning) {
                    if (isScreenActive) {
                        pendingRefreshOnResume = false
                        refreshEmbeddingGraph(latestVisibleUris, forceRecompute = false)
                    } else {
                        pendingRefreshOnResume = true
                    }
                }
                wasRunning = semRunning || dlRunning
            }
        }

        viewModelScope.launch {
            SemanticStoreEvents.updates.collect {
                // Never rebuild the full embedding graph mid-indexing or while ConstellationScreen
                // is closed (ConstellationViewModel is Activity-scoped). Defer until indexing finishes
                // or the user returns to ConstellationScreen.
                if (isSemanticIndexingOrDownloading() || !isScreenActive) {
                    pendingRefreshOnResume = true
                    debouncedUpdateJob?.cancel()
                    return@collect
                }
                debouncedUpdateJob?.cancel()
                debouncedUpdateJob = viewModelScope.launch {
                    delay(1500L)
                    if (isScreenActive && !isSemanticIndexingOrDownloading()) {
                        refreshEmbeddingGraph(latestVisibleUris, forceRecompute = false)
                    } else {
                        pendingRefreshOnResume = true
                    }
                }
            }
        }
    }

    fun setScreenActive(active: Boolean) {
        isScreenActive = active
        if (!active) {
            debouncedUpdateJob?.cancel()
            return
        }
        val selectedProfile = SemanticIndexingSettings.getSelectedProfile(appCtx)
        val profileChanged = lastLoadedProfile != null && lastLoadedProfile != selectedProfile
        if (pendingRefreshOnResume || profileChanged || _uiState.value.isLoading || lastLoadedSnapshot == null) {
            pendingRefreshOnResume = false
            refreshEmbeddingGraph(latestVisibleUris, forceRecompute = false)
        }
    }

    fun syncVisibleMedia(media: List<MediaItem>) {
        syncMediaJob?.cancel()
        syncMediaJob = viewModelScope.launch {
            val uriSet = withContext(Dispatchers.Default) {
                media.mapTo(HashSet(media.size)) { it.uri }
            }
            val changed = uriSet != latestVisibleUris
            latestVisibleUris = uriSet

            val cached = lastLoadedSnapshot
            if (!pendingRefreshOnResume && !_uiState.value.isLoading && cached != null) {
                if (changed) {
                    val filtered = withContext(Dispatchers.Default) {
                        EmbeddingGraphEngine.filterSnapshotToUris(cached, uriSet)
                    }
                    _uiState.update {
                        it.copy(
                            nodes = filtered.nodes,
                            edges = filtered.edges,
                            clusters = filtered.clusters
                        )
                    }
                }
                return@launch
            }

            if (changed || _uiState.value.isLoading || pendingRefreshOnResume) {
                pendingRefreshOnResume = false
                refreshEmbeddingGraph(uriSet, forceRecompute = false)
            }
        }
    }

    fun refreshEmbeddingGraph(
        visibleUris: Set<String>? = latestVisibleUris,
        forceRecompute: Boolean = false
    ) {
        latestVisibleUris = visibleUris
        resolveJob?.cancel()
        resolveJob = viewModelScope.launch {
            try {
                val selectedProfile = SemanticIndexingSettings.getSelectedProfile(appCtx)
                val selectedInstalled = SemanticModelManager.isInstalled(appCtx, selectedProfile)

                // Fast cold-start path: surface the persisted SQLite constellation immediately
                // before scanning all raw embedding vectors from disk.
                if (!forceRecompute && lastLoadedSnapshot == null && _uiState.value.nodes.isEmpty()) {
                    val quickCached = withContext(Dispatchers.IO) {
                        runCatching { layoutCacheStore.loadLatest(selectedProfile.visionModelId) }.getOrNull()
                    }
                    if (quickCached != null && quickCached.nodes.isNotEmpty()) {
                        lastLoadedSnapshot = quickCached
                        lastLoadedProfile = selectedProfile
                        publishCanonicalSnapshot(quickCached, selectedProfile, selectedProfile.visionModelId, selectedInstalled)
                    }
                }

                val (resolvedProfile, validVectors) = withContext(Dispatchers.IO) {
                    val primary = embeddingStore.getAllQuantizedVectors(selectedProfile.visionModelId)
                    val (prof, raw) = if (primary.isNotEmpty()) {
                        selectedProfile to primary
                    } else {
                        // Fall back to any other profile that already has indexed embeddings
                        val fallback = SemanticModelProfile.entries.firstOrNull { profile ->
                            profile != selectedProfile &&
                                embeddingStore.getTotalIndexedCount(profile.visionModelId) > 0
                        }
                        if (fallback != null) {
                            fallback to embeddingStore.getAllQuantizedVectors(fallback.visionModelId)
                        } else {
                            selectedProfile to emptyMap()
                        }
                    }
                    // Filter with the exact same predicate and consistent-dimension guard as
                    // EmbeddingGraphEngine.buildGraphQuantized so the cache signature always matches.
                    val nonEmpty = raw.filter { it.key.isNotBlank() && it.value.dim > 0 }
                    val expectedDim = EmbeddingGraphEngine.selectConsistentDimension(
                        nonEmpty.values.asSequence().map { it.dim }
                    )
                    val valid = if (expectedDim > 0) {
                        nonEmpty.filterValues { it.dim == expectedDim }
                    } else {
                        emptyMap()
                    }
                    prof to valid
                }

                val resolvedInstalled = SemanticModelManager.isInstalled(appCtx, resolvedProfile)
                val modelId = resolvedProfile.visionModelId
                if (validVectors.isEmpty()) {
                    computeJob?.cancel()
                    inFlightComputeKey = null
                    lastLoadedSnapshot = null
                    lastLoadedProfile = resolvedProfile
                    _uiState.update {
                        it.copy(
                            nodes = emptyList(),
                            edges = emptyList(),
                            clusters = emptyList(),
                            activeProfile = resolvedProfile,
                            activeModelId = modelId,
                            modelInstalled = resolvedInstalled,
                            isLoading = false,
                            isComputingLayout = false
                        )
                    }
                    return@launch
                }

                // Compute the canonical signature over the embedding store's valid vectors
                // (independent of transient visibleUris / folder visibility / archive filters)
                // so hiding/archiving photos or toggling folders never invalidates the cached layout.
                val signature = EmbeddingGraphEngine.computeSignature(modelId, validVectors.keys)
                val targetKey = "$modelId|$signature"

                // 0. If we are already computing this exact canonical graph, do not cancel and restart it.
                if (!forceRecompute && computeJob?.isActive == true && inFlightComputeKey == targetKey) {
                    return@launch
                }

                // 1. Fast path: in-memory canonical snapshot matches
                val inMem = lastLoadedSnapshot
                if (!forceRecompute && inMem != null && inMem.signatureHash == signature) {
                    publishCanonicalSnapshot(inMem, resolvedProfile, modelId, resolvedInstalled)
                    return@launch
                }

                // 2. Fast path: SQLite layout cache matches (< 15 ms)
                if (!forceRecompute) {
                    val cached = withContext(Dispatchers.IO) {
                        runCatching { layoutCacheStore.loadIfMatching(modelId, signature) }.getOrNull()
                    }
                    if (cached != null) {
                        lastLoadedSnapshot = cached
                        lastLoadedProfile = resolvedProfile
                        publishCanonicalSnapshot(cached, resolvedProfile, modelId, resolvedInstalled)
                        return@launch
                    }

                    // 3. Fast path for minor deletions: prune cached layout in memory (< 2 ms)
                    // when no new embeddings were added and at least 90% of nodes remain.
                    val baseCandidate = inMem?.takeIf { it.modelId == modelId }
                        ?: withContext(Dispatchers.IO) {
                            runCatching { layoutCacheStore.loadLatest(modelId) }.getOrNull()
                        }
                    if (baseCandidate != null) {
                        val pruned = EmbeddingGraphEngine.tryPruneCachedSnapshot(
                            cached = baseCandidate,
                            currentValidUris = validVectors.keys,
                            targetSignature = signature
                        )
                        if (pruned != null) {
                            withContext(Dispatchers.IO) {
                                runCatching { layoutCacheStore.saveSnapshot(pruned) }
                            }
                            lastLoadedSnapshot = pruned
                            lastLoadedProfile = resolvedProfile
                            publishCanonicalSnapshot(pruned, resolvedProfile, modelId, resolvedInstalled)
                            return@launch
                        }
                        // Stale-while-revalidate: keep showing the cached constellation while
                        // the updated layout (with newly indexed photos) computes in the background.
                        if (_uiState.value.nodes.isEmpty() && baseCandidate.nodes.isNotEmpty()) {
                            lastLoadedSnapshot = baseCandidate
                            lastLoadedProfile = resolvedProfile
                            publishCanonicalSnapshot(baseCandidate, resolvedProfile, modelId, resolvedInstalled)
                        }
                    }
                }

                // 4. Compute 3D PCA + k-NN similarity graph + force layout + clusters off-thread
                computeJob?.cancel()
                inFlightComputeKey = targetKey
                _uiState.update {
                    it.copy(
                        activeProfile = resolvedProfile,
                        activeModelId = modelId,
                        modelInstalled = resolvedInstalled,
                        isComputingLayout = true
                    )
                }

                computeJob = viewModelScope.launch {
                    try {
                        val snapshot = withContext(Dispatchers.Default) {
                            EmbeddingGraphEngine.buildGraphQuantized(
                                vectors = validVectors,
                                modelId = modelId
                            )
                        }

                        withContext(Dispatchers.IO) {
                            runCatching { layoutCacheStore.saveSnapshot(snapshot) }
                        }

                        lastLoadedSnapshot = snapshot
                        lastLoadedProfile = resolvedProfile
                        publishCanonicalSnapshot(snapshot, resolvedProfile, modelId, resolvedInstalled)
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Throwable) {
                        _uiState.update { it.copy(isLoading = false, isComputingLayout = false) }
                    } finally {
                        if (inFlightComputeKey == targetKey) {
                            inFlightComputeKey = null
                        }
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                _uiState.update { it.copy(isLoading = false, isComputingLayout = false) }
            }
        }
    }

    private fun publishCanonicalSnapshot(
        canonical: EmbeddingGraphSnapshot,
        resolvedProfile: SemanticModelProfile,
        modelId: String,
        installed: Boolean
    ) {
        val visibleUris = latestVisibleUris
        val displayed = if (visibleUris == null) {
            canonical
        } else {
            EmbeddingGraphEngine.filterSnapshotToUris(canonical, visibleUris)
        }
        _uiState.update {
            it.copy(
                nodes = displayed.nodes,
                edges = displayed.edges,
                clusters = displayed.clusters,
                activeProfile = resolvedProfile,
                activeModelId = modelId,
                modelInstalled = installed,
                isLoading = false,
                isComputingLayout = false
            )
        }
    }

    fun updateSearchQuery(query: String, mediaByUri: Map<String, MediaItem>) {
        _uiState.update { it.copy(searchQuery = query) }
        searchJob?.cancel()
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            _uiState.update { it.copy(isSearching = false, searchMatchScores = emptyMap()) }
            return
        }

        searchJob = viewModelScope.launch {
            delay(220L)
            _uiState.update { it.copy(isSearching = true) }
            val state = _uiState.value
            val nodeUris = state.nodes.mapTo(HashSet(state.nodes.size)) { it.uri }

            val scores = withContext(Dispatchers.Default) {
                val result = LinkedHashMap<String, Float>()
                val qLower = trimmed.lowercase(Locale.getDefault())

                // 1. Live CLIP / SigLIP 2 text-to-image embedding search if model is installed
                val profile = state.activeProfile
                if (SemanticModelManager.isInstalled(appCtx, profile)) {
                    val queryVec = runCatching {
                        ClipOnnxEngine.encodeText(appCtx, trimmed, profile)
                    }.getOrNull()
                    if (queryVec != null && queryVec.isNotEmpty()) {
                        val hits = embeddingStore.searchSimilar(
                            queryEmbedding = queryVec,
                            candidateUris = nodeUris,
                            minSimilarity = profile.visionMinSimilarity,
                            limit = 80,
                            modelId = state.activeModelId
                        )
                        for (hit in hits) {
                            result[hit.mediaUri] = hit.similarity
                        }
                    }
                }

                // 2. Also match filename / folder name as lightweight fallback
                for (uri in nodeUris) {
                    val item = mediaByUri[uri] ?: continue
                    if (item.name.lowercase(Locale.getDefault()).contains(qLower) ||
                        item.relativePath.lowercase(Locale.getDefault()).contains(qLower)
                    ) {
                        result.putIfAbsent(uri, 0.99f)
                    }
                }
                result
            }

            _uiState.update {
                it.copy(
                    isSearching = false,
                    searchMatchScores = scores
                )
            }
        }
    }

    fun loadSimilarNeighbors(focusedUri: String?) {
        neighborsJob?.cancel()
        activeFocusedUri = focusedUri
        if (focusedUri == null) {
            _uiState.update { it.copy(focusedNeighbors = emptyList()) }
            return
        }
        neighborsJob = viewModelScope.launch {
            val modelId = _uiState.value.activeModelId
            val nodeUris = _uiState.value.nodes.mapTo(HashSet()) { it.uri }
            val neighbors = withContext(Dispatchers.Default) {
                embeddingStore.findSimilarToMedia(
                    mediaUri = focusedUri,
                    minSimilarity = 0.45f,
                    limit = 24,
                    modelId = modelId
                )
                    .filter { it.mediaUri in nodeUris }
                    .map { SimilarPhotoNeighbor(uri = it.mediaUri, similarity = it.similarity) }
            }
            if (activeFocusedUri == focusedUri) {
                _uiState.update { it.copy(focusedNeighbors = neighbors) }
            }
        }
    }

    fun startVisualIndexing() {
        val profile = SemanticIndexingSettings.getSelectedProfile(appCtx)
        if (SemanticModelManager.isInstalled(appCtx, profile)) {
            IndexingForegroundService.startSemantic(appCtx, rescanAll = false)
        } else {
            IndexingForegroundService.downloadSemanticModel(appCtx, force = false)
        }
    }

    fun setLayoutMode(
        mode: ConstellationLayoutMode,
        focusedNodeId: String? = activeFocusedUri
    ) {
        _uiState.update { it.copy(layoutMode = mode) }
        if (mode == ConstellationLayoutMode.TIME_DEPTH_GRAPH) {
            refreshTimeDepthGraph(focusedNodeId)
        }
    }

    fun refreshTimeDepthGraph(
        focusedNodeId: String? = activeFocusedUri,
        granularity: com.amresalehin.emregallery.semantic.TimeBucketGranularity =
            com.amresalehin.emregallery.semantic.TimeBucketGranularity.MONTH
    ) {
        timeDepthJob?.cancel()
        timeDepthJob = viewModelScope.launch {
            try {
                val snap = withContext(Dispatchers.Default) {
                    val kg = com.amresalehin.emregallery.pkm.KnowledgeGraphStore.getInstance(appCtx)
                    val entities = kg.getAllEntities(limit = 2000)
                    val relations = kg.getAllRelations(limit = 8000)
                    com.amresalehin.emregallery.semantic.TimeDepthGraphLayout.buildLayout(
                        entities = entities,
                        relations = relations,
                        focusedNodeId = focusedNodeId,
                        granularity = granularity
                    )
                }
                val graphNeighbors = if (!focusedNodeId.isNullOrBlank()) {
                    withContext(Dispatchers.IO) {
                        com.amresalehin.emregallery.pkm.KnowledgeGraphStore.getInstance(appCtx)
                            .getNeighborhood(listOf(focusedNodeId), maxDepth = 1, maxNodes = 24)
                    }
                } else {
                    emptyList()
                }
                _uiState.update {
                    it.copy(
                        spatialNodes = snap.nodes,
                        spatialEdges = snap.edges,
                        spatialBucketTargets = snap.bucketTargets,
                        focusedGraphNeighbors = graphNeighbors
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                // Keep previous spatial graph state on unexpected I/O or layout failure
            }
        }
    }

    /**
     * Navigates the 3D Constellation to either a temporal expression ("last month", "August 2026")
     * or a resolved knowledge-graph entity name/URI (person, location, note, concept).
     */
    fun navigateToTarget(expression: String) {
        val trimmed = expression.trim()
        if (trimmed.isEmpty()) return
        val range = com.amresalehin.emregallery.pkm.TemporalQueryParser.scanDateRange(trimmed)
        if (range != null) {
            navigateToTimeExpression(trimmed)
            return
        }
        viewModelScope.launch {
            val kg = com.amresalehin.emregallery.pkm.KnowledgeGraphStore.getInstance(appCtx)
            val matched = withContext(Dispatchers.IO) { kg.findEntitiesByQuery(trimmed, limit = 1).firstOrNull() }
                ?: return@launch
            val snap = withContext(Dispatchers.Default) {
                com.amresalehin.emregallery.semantic.TimeDepthGraphLayout.buildLayout(
                    entities = kg.getAllEntities(limit = 4000),
                    relations = kg.getAllRelations(limit = 16000),
                    focusedNodeId = matched.id
                )
            }
            val spatialMatch = snap.nodes.firstOrNull { it.id == matched.id } ?: return@launch
            val neighbors = withContext(Dispatchers.IO) {
                kg.getNeighborhood(listOf(matched.id), maxDepth = 1, maxNodes = 24)
            }
            _uiState.update {
                it.copy(
                    layoutMode = ConstellationLayoutMode.TIME_DEPTH_GRAPH,
                    spatialNodes = snap.nodes,
                    spatialEdges = snap.edges,
                    spatialBucketTargets = snap.bucketTargets,
                    focusedGraphNeighbors = neighbors,
                    pendingCameraTarget = com.amresalehin.emregallery.semantic.TimeBucketCameraTarget(
                        bucketKey = matched.label,
                        centerX = spatialMatch.x,
                        centerY = spatialMatch.y,
                        centerZ = spatialMatch.z,
                        matchingNodeCount = 1 + neighbors.size
                    )
                )
            }
        }
    }

    fun navigateToTimeExpression(expression: String) {
        val range = com.amresalehin.emregallery.pkm.TemporalQueryParser.scanDateRange(expression) ?: return
        viewModelScope.launch {
            if (_uiState.value.spatialBucketTargets.isEmpty()) {
                val kg = com.amresalehin.emregallery.pkm.KnowledgeGraphStore.getInstance(appCtx)
                val snap = withContext(Dispatchers.Default) {
                    com.amresalehin.emregallery.semantic.TimeDepthGraphLayout.buildLayout(
                        entities = kg.getAllEntities(limit = 4000),
                        relations = kg.getAllRelations(limit = 16000)
                    )
                }
                val target = com.amresalehin.emregallery.semantic.TimeDepthGraphLayout.resolveCameraTarget(snap, range)
                _uiState.update {
                    it.copy(
                        layoutMode = ConstellationLayoutMode.TIME_DEPTH_GRAPH,
                        spatialNodes = snap.nodes,
                        spatialEdges = snap.edges,
                        spatialBucketTargets = snap.bucketTargets,
                        pendingCameraTarget = target
                    )
                }
            } else {
                val current = com.amresalehin.emregallery.semantic.SpatialGraphSnapshot(
                    nodes = _uiState.value.spatialNodes,
                    edges = _uiState.value.spatialEdges,
                    bucketTargets = _uiState.value.spatialBucketTargets
                )
                val target = com.amresalehin.emregallery.semantic.TimeDepthGraphLayout.resolveCameraTarget(current, range)
                _uiState.update {
                    it.copy(
                        layoutMode = ConstellationLayoutMode.TIME_DEPTH_GRAPH,
                        pendingCameraTarget = target
                    )
                }
            }
        }
    }

    fun consumePendingCameraTarget() {
        _uiState.update { it.copy(pendingCameraTarget = null) }
    }

    private fun progressPercent(processed: Int, total: Int): Int {
        if (total <= 0) return 0
        return ((processed.toFloat() / total.toFloat()).coerceIn(0f, 1f) * 100f).roundToInt()
    }
}
