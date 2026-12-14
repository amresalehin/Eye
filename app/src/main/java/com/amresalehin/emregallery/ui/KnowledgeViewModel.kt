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
internal object KnowledgeOverviewSnapshotCache {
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

data class SimilarPhotoNeighbor(
    val uri: String,
    val similarity: Float
)

data class KnowledgeUiState(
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
    val focusedNeighbors: List<SimilarPhotoNeighbor> = emptyList()
)

class KnowledgeViewModel(application: Application) : AndroidViewModel(application) {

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

    private fun buildInitialState(): KnowledgeUiState {
        val selected = SemanticIndexingSettings.getSelectedProfile(appCtx)
        val snap = lastLoadedSnapshot
        val semTask = IndexingForegroundService.taskStates.value[IndexingForegroundService.TASK_SEMANTIC]
        val dlTask = IndexingForegroundService.taskStates.value[IndexingForegroundService.TASK_SEMANTIC_MODEL]
        return KnowledgeUiState(
            nodes = snap?.nodes.orEmpty(),
            edges = snap?.edges.orEmpty(),
            clusters = snap?.clusters.orEmpty(),
            activeProfile = lastLoadedProfile ?: selected,
            activeModelId = snap?.modelId ?: selected.visionModelId,
            modelInstalled = SemanticModelManager.isInstalled(appCtx, selected),
            isLoading = snap == null,
            isSemanticIndexing = semTask?.running == true,
            semanticIndexPercent = progressPercent(semTask?.processed ?: 0, semTask?.total ?: 0),
            isModelDownloading = dlTask?.running == true,
            modelDownloadPercent = progressPercent(dlTask?.processed ?: 0, dlTask?.total ?: 0)
        )
    }

    private val _uiState = MutableStateFlow(buildInitialState())
    val uiState: StateFlow<KnowledgeUiState> = _uiState.asStateFlow()

    private var refreshJob: Job? = null
    private var searchJob: Job? = null
    private var debouncedUpdateJob: Job? = null
    @Volatile
    private var latestVisibleUris: Set<String> = emptySet()

    init {
        viewModelScope.launch {
            var wasRunning = false
            IndexingForegroundService.taskStates.collect { states ->
                val sem = states[IndexingForegroundService.TASK_SEMANTIC]
                val dl = states[IndexingForegroundService.TASK_SEMANTIC_MODEL]
                val semRunning = sem?.running == true
                val dlRunning = dl?.running == true
                val selected = SemanticIndexingSettings.getSelectedProfile(appCtx)
                val installed = SemanticModelManager.isInstalled(appCtx, selected)
                _uiState.update {
                    it.copy(
                        modelInstalled = installed,
                        isSemanticIndexing = semRunning,
                        semanticIndexPercent = progressPercent(sem?.processed ?: 0, sem?.total ?: 0),
                        isModelDownloading = dlRunning,
                        modelDownloadPercent = progressPercent(dl?.processed ?: 0, dl?.total ?: 0)
                    )
                }
                if (wasRunning && !semRunning && !dlRunning) {
                    refreshEmbeddingGraph(latestVisibleUris, forceRecompute = false)
                }
                wasRunning = semRunning || dlRunning
            }
        }

        viewModelScope.launch {
            SemanticStoreEvents.updates.collect {
                debouncedUpdateJob?.cancel()
                debouncedUpdateJob = viewModelScope.launch {
                    delay(800L)
                    refreshEmbeddingGraph(latestVisibleUris, forceRecompute = false)
                }
            }
        }
    }

    fun syncVisibleMedia(media: List<MediaItem>) {
        val uriSet = media.mapTo(HashSet(media.size)) { it.uri }
        val changed = uriSet != latestVisibleUris
        latestVisibleUris = uriSet
        if (changed || _uiState.value.isLoading) {
            refreshEmbeddingGraph(uriSet, forceRecompute = false)
        }
    }

    fun refreshEmbeddingGraph(
        visibleUris: Set<String> = latestVisibleUris,
        forceRecompute: Boolean = false
    ) {
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            try {
                val selectedProfile = SemanticIndexingSettings.getSelectedProfile(appCtx)
                val installed = SemanticModelManager.isInstalled(appCtx, selectedProfile)

                val (resolvedProfile, rawVectors) = withContext(Dispatchers.IO) {
                    val primary = embeddingStore.getAllQuantizedVectors(selectedProfile.visionModelId)
                    if (primary.isNotEmpty()) {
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
                }

                // Filter to live gallery URIs when the gallery inventory is available
                val filteredVectors = if (visibleUris.isEmpty()) {
                    rawVectors
                } else {
                    rawVectors.filterKeys { it in visibleUris }
                }

                val modelId = resolvedProfile.visionModelId
                if (filteredVectors.isEmpty()) {
                    lastLoadedSnapshot = null
                    lastLoadedProfile = resolvedProfile
                    _uiState.update {
                        it.copy(
                            nodes = emptyList(),
                            edges = emptyList(),
                            clusters = emptyList(),
                            activeProfile = resolvedProfile,
                            activeModelId = modelId,
                            modelInstalled = installed,
                            isLoading = false,
                            isComputingLayout = false
                        )
                    }
                    return@launch
                }

                val signature = EmbeddingGraphEngine.computeSignature(modelId, filteredVectors.keys)

                // 1. Fast path: in-memory snapshot matches
                val inMem = lastLoadedSnapshot
                if (!forceRecompute && inMem != null && inMem.signatureHash == signature) {
                    _uiState.update {
                        it.copy(
                            nodes = inMem.nodes,
                            edges = inMem.edges,
                            clusters = inMem.clusters,
                            activeProfile = resolvedProfile,
                            activeModelId = modelId,
                            modelInstalled = installed,
                            isLoading = false,
                            isComputingLayout = false
                        )
                    }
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
                        _uiState.update {
                            it.copy(
                                nodes = cached.nodes,
                                edges = cached.edges,
                                clusters = cached.clusters,
                                activeProfile = resolvedProfile,
                                activeModelId = modelId,
                                modelInstalled = installed,
                                isLoading = false,
                                isComputingLayout = false
                            )
                        }
                        return@launch
                    }
                }

                // 3. Compute 3D PCA + k-NN similarity graph + force layout + clusters off-thread
                _uiState.update {
                    it.copy(
                        activeProfile = resolvedProfile,
                        activeModelId = modelId,
                        modelInstalled = installed,
                        isComputingLayout = true
                    )
                }

                val snapshot = withContext(Dispatchers.Default) {
                    EmbeddingGraphEngine.buildGraphQuantized(
                        vectors = filteredVectors,
                        modelId = modelId
                    )
                }

                withContext(Dispatchers.IO) {
                    runCatching { layoutCacheStore.saveSnapshot(snapshot) }
                }

                lastLoadedSnapshot = snapshot
                lastLoadedProfile = resolvedProfile
                _uiState.update {
                    it.copy(
                        nodes = snapshot.nodes,
                        edges = snapshot.edges,
                        clusters = snapshot.clusters,
                        activeProfile = resolvedProfile,
                        activeModelId = modelId,
                        modelInstalled = installed,
                        isLoading = false,
                        isComputingLayout = false
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                _uiState.update { it.copy(isLoading = false, isComputingLayout = false) }
            }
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
        if (focusedUri == null) {
            _uiState.update { it.copy(focusedNeighbors = emptyList()) }
            return
        }
        viewModelScope.launch {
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
            _uiState.update { it.copy(focusedNeighbors = neighbors) }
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

    private fun progressPercent(processed: Int, total: Int): Int {
        if (total <= 0) return 0
        return ((processed.toFloat() / total.toFloat()).coerceIn(0f, 1f) * 100f).roundToInt()
    }
}
