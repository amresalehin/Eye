package com.amresalehin.emre.ai.connections

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.amresalehin.emre.notes.KnowledgeUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

class ConnectionsViewModel(application: Application) : AndroidViewModel(application) {

    private val appCtx = application.applicationContext
    private val store = KnowledgeGraphStore.getInstance(appCtx)
    private val prefs = appCtx.getSharedPreferences(ConnectionsGraphProjection.PREFS_NAME, Context.MODE_PRIVATE)

    private val initialDisplayOptions = ConnectionsGraphProjection.loadDisplayOptions(prefs)

    private val _uiState = MutableStateFlow(
        VisualGraphUiState(
            displayOptions = initialDisplayOptions,
            showEdgeLabels = initialDisplayOptions.showEdgeLabels
        )
    )
    val uiState: StateFlow<VisualGraphUiState> = _uiState.asStateFlow()

    @Volatile
    private var cachedEntities: List<GraphEntity> = emptyList()

    @Volatile
    private var cachedRelations: List<GraphRelation> = emptyList()

    private var layoutJob: Job? = null
    private var enrichJob: Job? = null
    private var searchJob: Job? = null
    private var pathJob: Job? = null
    private var pinSaveJob: Job? = null
    private var recallJob: Job? = null
    private var discoveryJob: Job? = null
    private var secondaryViewJob: Job? = null
    private var clusterLabelJob: Job? = null
    private var pathExplainJob: Job? = null
    private var nodeInsightJob: Job? = null

    @Volatile
    private var cachedOpenableLocalIds: Set<String> = emptySet()

    @Volatile
    private var cachedNeighborsById: Map<String, List<VisualGraphNeighbor>> = emptyMap()

    @Volatile
    private var cachedNodeIndexById: Map<String, Int> = emptyMap()

    @Volatile
    private var cachedClusterMembersById: Map<Int, Set<String>> = emptyMap()

    @Volatile
    private var secondaryViewsDirty: Boolean = true

    init {
        viewModelScope.launch {
            KnowledgeGraphEvents.version.collectLatest {
                reloadFromStore(fitAfter = cachedEntities.isEmpty())
            }
        }
    }


    fun updateDisplayOptions(transform: (VisualGraphDisplayOptions) -> VisualGraphDisplayOptions) {
        val next = transform(_uiState.value.displayOptions)
        if (next == _uiState.value.displayOptions) return
        ConnectionsGraphProjection.persistDisplayOptions(prefs, next)
        _uiState.update {
            it.copy(
                displayOptions = next,
                showEdgeLabels = next.showEdgeLabels
            )
        }
    }

    fun setDisplayOptions(options: VisualGraphDisplayOptions) {
        if (options == _uiState.value.displayOptions) return
        ConnectionsGraphProjection.persistDisplayOptions(prefs, options)
        _uiState.update {
            it.copy(
                displayOptions = options,
                showEdgeLabels = options.showEdgeLabels
            )
        }
    }

    fun reloadFromStore(fitAfter: Boolean = false) {
        layoutJob?.cancel()
        layoutJob = viewModelScope.launch(Dispatchers.Default) {
            _uiState.update { it.copy(isLoading = it.nodes.isEmpty(), isComputingLayout = true) }
            val (entities, relations, openableLocalIds, healthReport) = withContext(Dispatchers.IO) {
                // Uncapped graph load backed by pre-sized SQLite cursor reads
                val loadedEntities = store.getAllEntities(limit = 0)
                val loadedRelations = store.getAllRelations(limit = 0)
                val localIds = HashSet<String>()
                for (entity in loadedEntities) {
                    if (entity.kind != GraphNodeKind.NOTE && entity.kind != GraphNodeKind.FILE && entity.kind != GraphNodeKind.WEB_CLIP) {
                        continue
                    }
                    val candidate = entity.sourceUri.ifBlank { entity.id }
                    val localPath = KnowledgeUri.extractLocalPath(candidate)
                        ?: KnowledgeUri.extractLocalPath(entity.id)
                    if (!localPath.isNullOrBlank() && runCatching { File(localPath).exists() }.getOrDefault(false)) {
                        localIds.add(entity.id)
                    }
                }
                val health = store.computeGraphHealth()
                LoadedGraphPayload(loadedEntities, loadedRelations, localIds, health)
            }
            val pendingSuggestions = withContext(Dispatchers.IO) {
                store.getPendingSuggestedLinks(limit = Int.MAX_VALUE)
            }
            cachedEntities = entities
            cachedRelations = relations
            cachedOpenableLocalIds = openableLocalIds
            _uiState.update {
                it.copy(
                    suggestedLinks = pendingSuggestions,
                    graphHealth = healthReport
                )
            }
            recomputeSnapshotInternal(fitAfter = fitAfter)
        }
    }

    fun setViewMode(mode: VisualViewMode) {
        if (_uiState.value.viewMode == mode) return
        if (mode == VisualViewMode.GRAPH) {
            // Release secondary sorted/timeline copies from heap when returning to Graph canvas
            secondaryViewJob?.cancel()
            secondaryViewsDirty = true
            _uiState.update {
                it.copy(
                    viewMode = mode,
                    sortedListNodes = emptyList(),
                    timelineBuckets = emptyList()
                )
            }
        } else {
            _uiState.update { it.copy(viewMode = mode) }
            if (secondaryViewsDirty) {
                rebuildSecondaryViewsAsync()
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        cachedEntities = emptyList()
        cachedRelations = emptyList()
        cachedNeighborsById = emptyMap()
        cachedNodeIndexById = emptyMap()
        cachedOpenableLocalIds = emptySet()
    }

    private fun rebuildSecondaryViewsAsync() {
        secondaryViewJob?.cancel()
        val state = _uiState.value
        val nodesSnap = state.nodes
        val matchSetSnap = state.searchMatchSet
        secondaryViewJob = viewModelScope.launch(Dispatchers.Default) {
            val sortedList = ConnectionsGraphProjection.buildSortedListNodes(nodesSnap, matchSetSnap)
            val timeline = ConnectionsGraphProjection.buildTimelineBuckets(nodesSnap, matchSetSnap)
            ensureActive()
            secondaryViewsDirty = false
            _uiState.update { current ->
                if (current.nodes !== nodesSnap || current.searchMatchSet != matchSetSnap) {
                    current
                } else {
                    current.copy(
                        sortedListNodes = sortedList,
                        timelineBuckets = timeline
                    )
                }
            }
        }
    }

    fun setScope(scope: VisualGraphScope) {
        if (_uiState.value.scope == scope) return
        _uiState.update { it.copy(scope = scope) }
        recomputeLayoutAsync(fitAfter = true)
    }

    fun setLinkFilter(filter: VisualLinkFilter) {
        if (_uiState.value.linkFilter == filter) return
        _uiState.update { it.copy(linkFilter = filter) }
        recomputeLayoutAsync(fitAfter = false)
    }

    fun runIntelligentDiscovery() {
        if (_uiState.value.isDiscoveringLinks) return
        discoveryJob?.cancel()
        discoveryJob = viewModelScope.launch(Dispatchers.Default) {
            _uiState.update { it.copy(isDiscoveringLinks = true, enrichStatusMessage = "Discovering links…") }
            val report = runCatching {
                IntelligentLinkEngine.runConsolidationPass(appCtx)
            }.getOrNull()
            val pending = withContext(Dispatchers.IO) {
                store.getPendingSuggestedLinks(limit = Int.MAX_VALUE)
            }
            _uiState.update {
                it.copy(
                    isDiscoveringLinks = false,
                    suggestedLinks = pending,
                    enrichStatusMessage = report?.message ?: "Discovery complete"
                )
            }
            if ((report?.eventsSynthesized ?: 0) > 0) {
                reloadFromStore(fitAfter = false)
            }
        }
    }

    fun acceptSuggestion(link: SuggestedGraphLink, overrideType: GraphRelationType? = null) {
        viewModelScope.launch(Dispatchers.IO) {
            val effectiveType = overrideType ?: link.relationType
            if (store.acceptSuggestedLink(link.sourceId, link.targetId, overrideType = effectiveType)) {
                val pending = store.getPendingSuggestedLinks(limit = Int.MAX_VALUE)
                _uiState.update {
                    it.copy(
                        suggestedLinks = pending,
                        enrichStatusMessage = "Added ${VisualKnowledgeGraphEngine.formatRelationLabel(effectiveType)} link"
                    )
                }
                reloadFromStore(fitAfter = false)
            }
        }
    }

    fun acceptSuggestionsBatch(links: List<SuggestedGraphLink>) {
        if (links.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            var accepted = 0
            for (link in links) {
                if (store.acceptSuggestedLink(link.sourceId, link.targetId, overrideType = link.relationType)) {
                    accepted++
                }
            }
            val pending = store.getPendingSuggestedLinks(limit = Int.MAX_VALUE)
            _uiState.update {
                it.copy(
                    suggestedLinks = pending,
                    enrichStatusMessage = if (accepted > 0) {
                        "Accepted $accepted high-confidence ${if (accepted == 1) "link" else "links"}"
                    } else {
                        "No links accepted"
                    }
                )
            }
            if (accepted > 0) {
                reloadFromStore(fitAfter = false)
            }
        }
    }

    fun resynthesizeEpisode(eventId: String) {
        if (_uiState.value.resynthesizingEpisodeId != null) return
        viewModelScope.launch(Dispatchers.Default) {
            _uiState.update { it.copy(resynthesizingEpisodeId = eventId) }
            val updated = runCatching {
                IntelligentLinkEngine.reSynthesizeSingleEpisode(appCtx, eventId)
            }.getOrDefault(false)
            _uiState.update {
                it.copy(
                    resynthesizingEpisodeId = null,
                    enrichStatusMessage = if (updated) "Episode re-synthesized" else "Could not re-synthesize episode"
                )
            }
            if (updated) {
                reloadFromStore(fitAfter = false)
            }
        }
    }

    fun dismissSuggestion(link: SuggestedGraphLink) {
        viewModelScope.launch(Dispatchers.IO) {
            if (store.dismissSuggestedLink(link.sourceId, link.targetId)) {
                val pending = store.getPendingSuggestedLinks(limit = Int.MAX_VALUE)
                _uiState.update { it.copy(suggestedLinks = pending) }
            }
        }
    }

    fun confirmTypedManualLink(
        targetId: String,
        relationType: GraphRelationType,
        reason: String
    ) {
        val srcId = _uiState.value.selectedNodeId ?: return
        _uiState.update {
            it.copy(
                isLinkingTarget = false,
                pendingLinkTargetId = null,
                enrichStatusMessage = "Linked (${VisualKnowledgeGraphEngine.formatRelationLabel(relationType)})"
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            val cleanReason = reason.trim().ifBlank { "Manual link" }
            if (store.upsertManualRelation(srcId, targetId, relationType, cleanReason)) {
                reloadFromStore(fitAfter = false)
            }
        }
    }

    fun cancelPendingManualLink() {
        _uiState.update { it.copy(pendingLinkTargetId = null, isLinkingTarget = false) }
    }

    fun selectCluster(clusterId: Int?) {
        val next = if (_uiState.value.selectedClusterId == clusterId) null else clusterId
        _uiState.update { it.copy(selectedClusterId = next, pathNodeIds = emptyList(), isPickingPathTarget = false) }
        recomputeLayoutAsync(fitAfter = true)
    }

    fun selectKindLabel(label: String?) {
        val next = if (_uiState.value.selectedKindLabel.equals(label, ignoreCase = true)) null else label
        _uiState.update { it.copy(selectedKindLabel = next, pathNodeIds = emptyList(), isPickingPathTarget = false) }
        recomputeLayoutAsync(fitAfter = true)
    }

    fun selectFolder(folder: String?) {
        val next = if (_uiState.value.selectedFolder.equals(folder, ignoreCase = true)) null else folder
        _uiState.update { it.copy(selectedFolder = next, pathNodeIds = emptyList(), isPickingPathTarget = false) }
        recomputeLayoutAsync(fitAfter = true)
    }

    fun toggleKindFilter(kind: GraphNodeKind) {
        _uiState.update { state ->
            val next = if (kind in state.enabledKinds) {
                state.enabledKinds - kind
            } else {
                state.enabledKinds + kind
            }
            state.copy(enabledKinds = next, pathNodeIds = emptyList(), isPickingPathTarget = false)
        }
        recomputeLayoutAsync(fitAfter = true)
    }

    fun clearAllFilters() {
        val state = _uiState.value
        if (state.enabledKinds.isEmpty() &&
            state.selectedClusterId == null &&
            state.selectedKindLabel == null &&
            state.selectedFolder == null &&
            state.scope == VisualGraphScope.ALL
        ) return
        _uiState.update {
            it.copy(
                enabledKinds = emptySet(),
                selectedClusterId = null,
                selectedKindLabel = null,
                selectedFolder = null,
                scope = VisualGraphScope.ALL,
                pathNodeIds = emptyList(),
                isPickingPathTarget = false
            )
        }
        recomputeLayoutAsync(fitAfter = true)
    }

    fun startPathFinder() {
        val selected = _uiState.value.selectedNodeId ?: return
        _uiState.update {
            it.copy(
                isPickingPathTarget = true,
                pathNodeIds = listOf(selected),
                enrichStatusMessage = null
            )
        }
    }

    fun clearPath() {
        pathExplainJob?.cancel()
        _uiState.update {
            it.copy(
                isPickingPathTarget = false,
                isLinkingTarget = false,
                pathNodeIds = emptyList(),
                pathInsight = null,
                isExplainingPath = false
            )
        }
    }

    fun startLinkFromSelected() {
        val state = _uiState.value
        if (state.selectedNodeId == null) return
        _uiState.update {
            it.copy(
                isLinkingTarget = !it.isLinkingTarget,
                isPickingPathTarget = false,
                enrichStatusMessage = null
            )
        }
    }

    fun unpinSelectedNode() {
        val state = _uiState.value
        val nodeId = state.selectedNodeId ?: return
        val layoutKey = state.layout.name
        viewModelScope.launch(Dispatchers.IO) {
            store.unpinPosition(nodeId, layoutKey)
            recomputeLayoutAsync(fitAfter = false)
        }
    }

    fun clearAllPins() {
        val layoutKey = _uiState.value.layout.name
        viewModelScope.launch(Dispatchers.IO) {
            store.clearPinnedPositions(layoutKey)
            recomputeLayoutAsync(fitAfter = true)
        }
    }

    fun buildGlobalAskEmrePrompt(): String? {
        val state = _uiState.value
        if (state.nodes.isEmpty()) return null
        return VisualKnowledgeGraphEngine.buildGlobalGraphRagPrompt(
            clusters = state.clusters,
            nodes = state.nodes,
            edges = state.edges,
            folderScope = state.selectedFolder
        )
    }

    fun selectNode(nodeId: String?, flyTo: Boolean = false) {
        val current = _uiState.value
        // If user is picking a target node for typed manual edge authoring
        if (current.isLinkingTarget && current.selectedNodeId != null && nodeId != null && nodeId != current.selectedNodeId) {
            _uiState.update { it.copy(isLinkingTarget = false, pendingLinkTargetId = nodeId) }
            return
        }
        // If user is picking a destination node for shortest-path trace (off main thread)
        if (current.isPickingPathTarget && current.selectedNodeId != null && nodeId != null && nodeId != current.selectedNodeId) {
            val startId = current.selectedNodeId
            val edgesSnapshot = current.edges
            _uiState.update { it.copy(isPickingPathTarget = false) }
            pathJob?.cancel()
            pathJob = viewModelScope.launch(Dispatchers.Default) {
                val path = VisualKnowledgeGraphEngine.findShortestPath(
                    edges = edgesSnapshot,
                    startId = startId,
                    endId = nodeId
                )
                ensureActive()
                _uiState.update {
                    it.copy(
                        pathNodeIds = path,
                        pathInsight = null,
                        isExplainingPath = path.size >= 2,
                        enrichStatusMessage = if (path.isEmpty()) "No path found" else null
                    )
                }
                if (path.size >= 2) {
                    explainPathAsync(path, current.nodes, edgesSnapshot)
                }
            }
            return
        }

        val previousScope = current.scope
        val nextScope = if (nodeId == null) VisualGraphScope.ALL else previousScope
        val neighbors = lookupNeighbors(nodeId)
        _uiState.update { state ->
            state.copy(
                selectedNodeId = nodeId,
                selectedNeighbors = neighbors,
                selectedRecalls = if (nodeId == null) emptyList() else state.selectedRecalls,
                selectedNodeInsight = if (nodeId != state.selectedNodeId) null else state.selectedNodeInsight,
                isGeneratingNodeInsight = if (nodeId != state.selectedNodeId) false else state.isGeneratingNodeInsight,
                scope = nextScope,
                isPickingPathTarget = false,
                pathNodeIds = if (nodeId == null) emptyList() else state.pathNodeIds,
                pathInsight = if (nodeId == null) null else state.pathInsight,
                isExplainingPath = if (nodeId == null) false else state.isExplainingPath,
                enrichStatusMessage = null,
                cameraFocus = if (flyTo && nodeId != null) {
                    VisualGraphCameraFocus(nodeId = nodeId)
                } else {
                    state.cameraFocus
                }
            )
        }
        computeRecallsAsync(nodeId)
        if (nextScope != previousScope || (nodeId != null && nextScope != VisualGraphScope.ALL)) {
            recomputeLayoutAsync(fitAfter = true)
        }
    }

    fun enrichSelectedNode() {
        val state = _uiState.value
        val node = state.selectedNodeId?.let { id -> state.nodes.firstOrNull { it.id == id } } ?: return
        val sourceUri = node.sourceUri.ifBlank { node.id }
        enrichJob?.cancel()
        enrichJob = viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(isEnrichingNode = true, enrichStatusMessage = null) }
            val result = KnowledgeGraphExtractor.enrichSource(
                context = appCtx,
                sourceUri = sourceUri,
                docTitle = node.label
            )
            _uiState.update {
                it.copy(
                    isEnrichingNode = false,
                    enrichStatusMessage = result.message
                )
            }
            if (result.triplesAdded > 0) {
                reloadFromStore(fitAfter = false)
            }
        }
    }

    fun generateSelectedNodeInsight() {
        val state = _uiState.value
        val node = state.selectedNodeId?.let { id -> state.nodes.firstOrNull { it.id == id } } ?: return
        val neighbors = state.selectedNeighbors
        val recalls = state.selectedRecalls
        nodeInsightJob?.cancel()
        nodeInsightJob = viewModelScope.launch(Dispatchers.Default) {
            _uiState.update { it.copy(isGeneratingNodeInsight = true, selectedNodeInsight = null) }
            val insight = runCatching {
                ConnectionGraphAiEngine.synthesizeNodeInsight(appCtx, node, neighbors, recalls)
            }.getOrNull()
            ensureActive()
            _uiState.update { current ->
                if (current.selectedNodeId != node.id) {
                    current
                } else {
                    current.copy(
                        isGeneratingNodeInsight = false,
                        selectedNodeInsight = insight ?: "Configure a cloud or local AI model in Settings to synthesize live graph insights."
                    )
                }
            }
        }
    }

    private fun explainPathAsync(
        pathIds: List<String>,
        nodesSnap: List<VisualGraphNode>,
        edgesSnap: List<VisualGraphEdge>
    ) {
        pathExplainJob?.cancel()
        pathExplainJob = viewModelScope.launch(Dispatchers.Default) {
            val nodeById = nodesSnap.associateBy { it.id }
            val pathNodes = pathIds.mapNotNull { nodeById[it] }
            val explanation = if (pathNodes.size >= 2) {
                runCatching {
                    ConnectionGraphAiEngine.explainConnectionPath(appCtx, pathNodes, edgesSnap)
                }.getOrNull()
            } else {
                null
            }
            ensureActive()
            _uiState.update { current ->
                if (current.pathNodeIds == pathIds) {
                    current.copy(pathInsight = explanation, isExplainingPath = false)
                } else {
                    current
                }
            }
        }
    }

    private fun synthesizeClusterLabelsAsync(
        clustersSnap: List<VisualGraphCluster>,
        nodesSnap: List<VisualGraphNode>,
        edgesSnap: List<VisualGraphEdge>
    ) {
        if (clustersSnap.isEmpty()) return
        clusterLabelJob?.cancel()
        clusterLabelJob = viewModelScope.launch(Dispatchers.Default) {
            _uiState.update { it.copy(isNamingClusters = true) }
            val enrichedClusters = runCatching {
                ConnectionGraphAiEngine.synthesizeClusterLabels(appCtx, clustersSnap, nodesSnap, edgesSnap)
            }.getOrDefault(clustersSnap)
            ensureActive()
            _uiState.update { current ->
                if (current.clusters.size == clustersSnap.size) {
                    val updatedAvailable = if (current.selectedClusterId == null) {
                        enrichedClusters
                    } else {
                        current.availableClusters
                    }
                    current.copy(
                        clusters = enrichedClusters,
                        availableClusters = updatedAvailable,
                        isNamingClusters = false
                    )
                } else {
                    current.copy(isNamingClusters = false)
                }
            }
        }
    }

    fun buildAskEmrePromptForSelected(): String? {
        val state = _uiState.value
        val node = state.selectedNodeId?.let { id -> state.nodes.firstOrNull { it.id == id } } ?: return null
        val neighborPairs = state.selectedNeighbors.map { it.node to it.relationType }
        return VisualKnowledgeGraphEngine.buildAskEmreSubgraphPrompt(node, neighborPairs)
    }

    fun updateSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
        searchJob?.cancel()
        searchJob = viewModelScope.launch(Dispatchers.Default) {
            if (query.isNotBlank()) delay(110L)
            ensureActive()
            val state = _uiState.value
            val nodes = state.nodes
            val matches = VisualKnowledgeGraphEngine.searchNodes(nodes, query)
            ensureActive()
            val firstId = matches.firstOrNull()
            val neighbors = if (firstId != null) {
                lookupNeighbors(firstId)
            } else {
                state.selectedNeighbors
            }
            val matchSet = if (matches.isEmpty()) emptySet() else matches.toHashSet()
            val computeSecondary = state.viewMode != VisualViewMode.GRAPH
            val sortedList = if (computeSecondary) ConnectionsGraphProjection.buildSortedListNodes(nodes, matchSet) else state.sortedListNodes
            val timeline = if (computeSecondary) ConnectionsGraphProjection.buildTimelineBuckets(nodes, matchSet) else state.timelineBuckets
            secondaryViewsDirty = !computeSecondary
            ensureActive()
            _uiState.update { current ->
                if (current.searchQuery != query) current else current.copy(
                    searchMatchIds = matches,
                    searchMatchSet = matchSet,
                    semanticSearchMatchSet = emptySet(),
                    activeSearchIndex = 0,
                    selectedNodeId = firstId ?: current.selectedNodeId,
                    selectedNeighbors = if (firstId != null) neighbors else current.selectedNeighbors,
                    cameraFocus = if (firstId != null) VisualGraphCameraFocus(nodeId = firstId) else current.cameraFocus,
                    sortedListNodes = sortedList,
                    timelineBuckets = timeline
                )
            }

            // Upgrade with dense semantic vector search (E5-Base / MiniLM) asynchronously
            if (query.trim().length >= 3) {
                val hybrid = runCatching {
                    ConnectionGraphAiEngine.hybridSemanticSearchNodes(appCtx, nodes, query)
                }.getOrNull()
                ensureActive()
                if (hybrid != null && hybrid.semanticOnlyIds.isNotEmpty()) {
                    val mergedIds = hybrid.allMatchIds
                    val mergedSet = mergedIds.toHashSet()
                    val hybridFirst = mergedIds.firstOrNull()
                    val hybridNeighbors = if (firstId == null && hybridFirst != null) {
                        lookupNeighbors(hybridFirst)
                    } else {
                        null
                    }
                    val updatedList = if (computeSecondary) ConnectionsGraphProjection.buildSortedListNodes(nodes, mergedSet) else sortedList
                    val updatedTimeline = if (computeSecondary) ConnectionsGraphProjection.buildTimelineBuckets(nodes, mergedSet) else timeline
                    _uiState.update { current ->
                        if (current.searchQuery != query) current else current.copy(
                            searchMatchIds = mergedIds,
                            searchMatchSet = mergedSet,
                            semanticSearchMatchSet = hybrid.semanticOnlyIds,
                            selectedNodeId = if (firstId == null && hybridFirst != null) hybridFirst else current.selectedNodeId,
                            selectedNeighbors = hybridNeighbors ?: current.selectedNeighbors,
                            cameraFocus = if (firstId == null && hybridFirst != null) VisualGraphCameraFocus(nodeId = hybridFirst) else current.cameraFocus,
                            sortedListNodes = updatedList,
                            timelineBuckets = updatedTimeline
                        )
                    }
                }
            }
        }
    }

    fun stepSearchMatch(delta: Int) {
        val state = _uiState.value
        if (state.searchMatchIds.isEmpty()) return
        val size = state.searchMatchIds.size
        val nextIndex = ((state.activeSearchIndex + delta) % size + size) % size
        val targetId = state.searchMatchIds[nextIndex]
        val neighbors = lookupNeighbors(targetId)
        _uiState.update {
            it.copy(
                activeSearchIndex = nextIndex,
                selectedNodeId = targetId,
                selectedNeighbors = neighbors,
                cameraFocus = VisualGraphCameraFocus(nodeId = targetId)
            )
        }
    }

    fun moveNode(nodeId: String, newX: Float, newY: Float) {
        if (!newX.isFinite() || !newY.isFinite()) return
        val layoutKey = _uiState.value.layout.name
        _uiState.update { state ->
            val idx = cachedNodeIndexById[nodeId]
                ?.takeIf { it in state.nodes.indices && state.nodes[it].id == nodeId }
                ?: state.nodes.indexOfFirst { it.id == nodeId }
            if (idx < 0) return@update state
            val oldNode = state.nodes[idx]
            val wasPinned = oldNode.isPinned
            val updatedNodes = ArrayList(state.nodes)
            updatedNodes[idx] = oldNode.copy(x = newX, y = newY, isPinned = true)
            val nextPinnedCount = if (wasPinned) state.pinnedCount else state.pinnedCount + 1
            state.copy(nodes = updatedNodes, pinnedCount = nextPinnedCount)
        }
        pinSaveJob?.cancel()
        pinSaveJob = viewModelScope.launch(Dispatchers.IO) {
            delay(180L)
            runCatching { store.savePinnedPosition(nodeId, layoutKey, newX, newY) }
        }
    }

    fun consumeCameraFocus() {
        _uiState.update { it.copy(cameraFocus = null) }
    }

    fun relayout() {
        recomputeLayoutAsync(fitAfter = true)
    }

    private fun recomputeLayoutAsync(fitAfter: Boolean) {
        layoutJob?.cancel()
        layoutJob = viewModelScope.launch(Dispatchers.Default) {
            _uiState.update { it.copy(isComputingLayout = true) }
            recomputeSnapshotInternal(fitAfter = fitAfter)
        }
    }

    private suspend fun recomputeSnapshotInternal(fitAfter: Boolean) {
        val state = _uiState.value
        val pinnedPositions = withContext(Dispatchers.IO) {
            runCatching { store.loadPinnedPositions(state.layout.name) }.getOrDefault(emptyMap())
        }
        kotlin.coroutines.coroutineContext.ensureActive()
        val activeClusterMembers = state.selectedClusterId?.let { cachedClusterMembersById[it] }
        val snapshot = VisualKnowledgeGraphEngine.buildSnapshot(
            entities = cachedEntities,
            relations = cachedRelations,
            layout = state.layout,
            enabledKinds = state.enabledKinds,
            folderScope = state.selectedFolder,
            selectedKindLabel = state.selectedKindLabel,
            clusterEntityIds = activeClusterMembers,
            focusNodeId = state.selectedNodeId,
            scope = state.scope,
            pinnedPositions = pinnedPositions,
            linkFilter = state.linkFilter
        )
        if (state.selectedClusterId == null) {
            val memberMap = HashMap<Int, MutableSet<String>>(snapshot.clusters.size * 2)
            for (node in snapshot.nodes) {
                memberMap.getOrPut(node.communityId) { HashSet() }.add(node.id)
            }
            cachedClusterMembersById = memberMap
        }
        kotlin.coroutines.coroutineContext.ensureActive()
        val indexById = HashMap<String, Int>(snapshot.nodes.size * 2)
        for (i in snapshot.nodes.indices) indexById[snapshot.nodes[i].id] = i
        val adjacency = ConnectionsGraphProjection.buildNeighborIndex(snapshot.nodes, snapshot.edges)
        cachedNodeIndexById = indexById
        cachedNeighborsById = adjacency
        val validSelected = state.selectedNodeId?.takeIf { it in indexById }
        val neighbors = lookupNeighbors(validSelected)
        val matches = if (state.searchQuery.isNotBlank()) {
            VisualKnowledgeGraphEngine.searchNodes(snapshot.nodes, state.searchQuery)
        } else {
            emptyList()
        }
        val safeSearchIdx = if (matches.isEmpty()) 0 else state.activeSearchIndex.coerceIn(0, matches.lastIndex)
        val matchSet = if (matches.isEmpty()) emptySet() else matches.toHashSet()
        val computeSecondary = state.viewMode != VisualViewMode.GRAPH
        val sortedList = if (computeSecondary) ConnectionsGraphProjection.buildSortedListNodes(snapshot.nodes, matchSet) else emptyList()
        val timeline = if (computeSecondary) ConnectionsGraphProjection.buildTimelineBuckets(snapshot.nodes, matchSet) else emptyList()
        secondaryViewsDirty = !computeSecondary
        val openableLocalIds = cachedOpenableLocalIds
        _uiState.update { current ->
            current.copy(
                isLoading = false,
                isComputingLayout = false,
                nodes = snapshot.nodes,
                edges = snapshot.edges,
                clusters = snapshot.clusters,
                availableClusters = if (current.selectedClusterId == null) snapshot.clusters else current.availableClusters,
                pinnedCount = snapshot.nodes.count { it.isPinned },
                bounds = snapshot.bounds,
                totalEntityCount = snapshot.totalEntityCount,
                totalRelationCount = snapshot.totalRelationCount,
                kindCounts = snapshot.kindCounts,
                availableKindLabels = snapshot.availableKindLabels,
                availableFolders = snapshot.availableFolders,
                selectedNodeId = validSelected,
                selectedNeighbors = neighbors,
                searchMatchIds = matches,
                searchMatchSet = matchSet,
                activeSearchIndex = safeSearchIdx,
                sortedListNodes = sortedList,
                timelineBuckets = timeline,
                openableLocalNodeIds = openableLocalIds,
                cameraFocus = if (fitAfter) {
                    VisualGraphCameraFocus(nodeId = null, fitAll = true)
                } else {
                    current.cameraFocus
                }
            )
        }
        if (snapshot.clusters.isNotEmpty()) {
            synthesizeClusterLabelsAsync(snapshot.clusters, snapshot.nodes, snapshot.edges)
        }
    }

    private fun computeRecallsAsync(nodeId: String?) {
        recallJob?.cancel()
        if (nodeId == null) {
            _uiState.update { it.copy(selectedRecalls = emptyList()) }
            return
        }
        val state = _uiState.value
        val nodesSnap = state.nodes
        val edgesSnap = state.edges
        recallJob = viewModelScope.launch(Dispatchers.Default) {
            val hits = IntelligentLinkEngine.computeSpreadingActivation(
                seedNodeId = nodeId,
                nodes = nodesSnap,
                edges = edgesSnap,
                maxResults = 64
            )
            ensureActive()
            _uiState.update { current ->
                if (current.selectedNodeId == nodeId) current.copy(selectedRecalls = hits) else current
            }
        }
    }

    private fun lookupNeighbors(nodeId: String?): List<VisualGraphNeighbor> {
        if (nodeId == null) return emptyList()
        return cachedNeighborsById[nodeId].orEmpty()
    }

}
