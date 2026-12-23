package com.amresalehin.emregallery.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.amresalehin.emregallery.pkm.GraphEntity
import com.amresalehin.emregallery.pkm.GraphNodeKind
import com.amresalehin.emregallery.pkm.GraphRelation
import com.amresalehin.emregallery.pkm.GraphRelationType
import com.amresalehin.emregallery.pkm.KnowledgeGraphExtractor
import com.amresalehin.emregallery.pkm.KnowledgeGraphStore
import com.amresalehin.emregallery.pkm.KnowledgeGraphEvents
import com.amresalehin.emregallery.semantic.VisualGraphBounds
import com.amresalehin.emregallery.semantic.VisualGraphCluster
import com.amresalehin.emregallery.semantic.VisualGraphEdge
import com.amresalehin.emregallery.semantic.VisualGraphLayout
import com.amresalehin.emregallery.semantic.VisualGraphNode
import com.amresalehin.emregallery.semantic.VisualGraphScope
import com.amresalehin.emregallery.semantic.VisualKnowledgeGraphEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class VisualViewMode(val label: String) {
    GRAPH("Graph"),
    LIST("List"),
    TIMELINE("Timeline")
}

data class VisualGraphNeighbor(
    val node: VisualGraphNode,
    val relationType: GraphRelationType,
    val isOutgoing: Boolean
)

data class VisualGraphCameraFocus(
    val nodeId: String?,
    val fitAll: Boolean = false,
    val nonce: Long = System.nanoTime()
)

data class VisualGraphUiState(
    val isLoading: Boolean = true,
    val isComputingLayout: Boolean = false,
    val viewMode: VisualViewMode = VisualViewMode.GRAPH,
    val layout: VisualGraphLayout = VisualGraphLayout.CENTERED,
    val scope: VisualGraphScope = VisualGraphScope.ALL,
    /** Empty set means all kinds are visible. */
    val enabledKinds: Set<GraphNodeKind> = emptySet(),
    val selectedFolder: String? = null,
    val availableFolders: List<Pair<String, Int>> = emptyList(),
    val nodes: List<VisualGraphNode> = emptyList(),
    val edges: List<VisualGraphEdge> = emptyList(),
    val clusters: List<VisualGraphCluster> = emptyList(),
    val bounds: VisualGraphBounds = VisualGraphBounds(-100f, 100f, -100f, 100f),
    val totalEntityCount: Int = 0,
    val totalRelationCount: Int = 0,
    val kindCounts: Map<GraphNodeKind, Int> = emptyMap(),
    val selectedNodeId: String? = null,
    val selectedNeighbors: List<VisualGraphNeighbor> = emptyList(),
    val isPickingPathTarget: Boolean = false,
    val isLinkingTarget: Boolean = false,
    val pinnedCount: Int = 0,
    val pathNodeIds: List<String> = emptyList(),
    val isEnrichingNode: Boolean = false,
    val enrichStatusMessage: String? = null,
    val searchQuery: String = "",
    val searchMatchIds: List<String> = emptyList(),
    val activeSearchIndex: Int = 0,
    val showEdgeLabels: Boolean = true,
    val cameraFocus: VisualGraphCameraFocus? = null
)

class VisualGraphViewModel(application: Application) : AndroidViewModel(application) {

    private val appCtx = application.applicationContext
    private val store = KnowledgeGraphStore.getInstance(appCtx)

    private val _uiState = MutableStateFlow(VisualGraphUiState())
    val uiState: StateFlow<VisualGraphUiState> = _uiState.asStateFlow()

    @Volatile
    private var cachedEntities: List<GraphEntity> = emptyList()

    @Volatile
    private var cachedRelations: List<GraphRelation> = emptyList()

    private var layoutJob: Job? = null
    private var enrichJob: Job? = null

    init {
        viewModelScope.launch {
            KnowledgeGraphEvents.version.collectLatest {
                reloadFromStore(fitAfter = cachedEntities.isEmpty())
            }
        }
    }

    fun reloadFromStore(fitAfter: Boolean = false) {
        layoutJob?.cancel()
        layoutJob = viewModelScope.launch(Dispatchers.Default) {
            _uiState.update { it.copy(isLoading = it.nodes.isEmpty(), isComputingLayout = true) }
            val entities = store.getAllEntities(limit = 5000)
            val relations = store.getAllRelations(limit = 20000)
            cachedEntities = entities
            cachedRelations = relations
            recomputeSnapshotInternal(fitAfter = fitAfter)
        }
    }

    fun setViewMode(mode: VisualViewMode) {
        if (_uiState.value.viewMode == mode) return
        _uiState.update { it.copy(viewMode = mode) }
    }

    fun setLayout(layout: VisualGraphLayout) {
        if (_uiState.value.layout == layout) return
        _uiState.update { it.copy(layout = layout) }
        recomputeLayoutAsync(fitAfter = true)
    }

    fun setScope(scope: VisualGraphScope) {
        if (_uiState.value.scope == scope) return
        _uiState.update { it.copy(scope = scope) }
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
        if (state.enabledKinds.isEmpty() && state.selectedFolder == null && state.scope == VisualGraphScope.ALL) return
        _uiState.update {
            it.copy(
                enabledKinds = emptySet(),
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
        _uiState.update { it.copy(isPickingPathTarget = false, isLinkingTarget = false, pathNodeIds = emptyList()) }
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
        // If user is picking a target node for manual edge authoring
        if (current.isLinkingTarget && current.selectedNodeId != null && nodeId != null && nodeId != current.selectedNodeId) {
            val srcId = current.selectedNodeId
            _uiState.update { it.copy(isLinkingTarget = false, enrichStatusMessage = "Linked nodes") }
            viewModelScope.launch(Dispatchers.IO) {
                if (store.upsertManualRelation(srcId, nodeId)) {
                    reloadFromStore(fitAfter = false)
                }
            }
            return
        }
        // If user is picking a destination node for shortest-path trace
        if (current.isPickingPathTarget && current.selectedNodeId != null && nodeId != null && nodeId != current.selectedNodeId) {
            val path = VisualKnowledgeGraphEngine.findShortestPath(
                edges = current.edges,
                startId = current.selectedNodeId,
                endId = nodeId
            )
            _uiState.update {
                it.copy(
                    isPickingPathTarget = false,
                    pathNodeIds = path,
                    enrichStatusMessage = if (path.isEmpty()) "No path found" else null
                )
            }
            return
        }

        val previousScope = current.scope
        val nextScope = if (nodeId == null) VisualGraphScope.ALL else previousScope
        val neighbors = computeNeighbors(nodeId, current.nodes, current.edges)
        _uiState.update { state ->
            state.copy(
                selectedNodeId = nodeId,
                selectedNeighbors = neighbors,
                scope = nextScope,
                isPickingPathTarget = false,
                pathNodeIds = if (nodeId == null) emptyList() else state.pathNodeIds,
                enrichStatusMessage = null,
                cameraFocus = if (flyTo && nodeId != null) {
                    VisualGraphCameraFocus(nodeId = nodeId)
                } else {
                    state.cameraFocus
                }
            )
        }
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

    fun buildAskEmrePromptForSelected(): String? {
        val state = _uiState.value
        val node = state.selectedNodeId?.let { id -> state.nodes.firstOrNull { it.id == id } } ?: return null
        val neighborPairs = state.selectedNeighbors.map { it.node to it.relationType }
        return VisualKnowledgeGraphEngine.buildAskEmreSubgraphPrompt(node, neighborPairs)
    }

    fun updateSearchQuery(query: String) {
        val nodes = _uiState.value.nodes
        val matches = VisualKnowledgeGraphEngine.searchNodes(nodes, query)
        val firstId = matches.firstOrNull()
        val neighbors = if (firstId != null) {
            computeNeighbors(firstId, nodes, _uiState.value.edges)
        } else {
            _uiState.value.selectedNeighbors
        }
        _uiState.update { state ->
            state.copy(
                searchQuery = query,
                searchMatchIds = matches,
                activeSearchIndex = 0,
                selectedNodeId = firstId ?: state.selectedNodeId,
                selectedNeighbors = if (firstId != null) neighbors else state.selectedNeighbors,
                cameraFocus = if (firstId != null) VisualGraphCameraFocus(nodeId = firstId) else state.cameraFocus
            )
        }
    }

    fun stepSearchMatch(delta: Int) {
        val state = _uiState.value
        if (state.searchMatchIds.isEmpty()) return
        val size = state.searchMatchIds.size
        val nextIndex = ((state.activeSearchIndex + delta) % size + size) % size
        val targetId = state.searchMatchIds[nextIndex]
        val neighbors = computeNeighbors(targetId, state.nodes, state.edges)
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
        val layoutKey = _uiState.value.layout.name
        _uiState.update { state ->
            var pinnedCnt = 0
            val updatedNodes = state.nodes.map { n ->
                val updated = if (n.id == nodeId) n.copy(x = newX, y = newY, isPinned = true) else n
                if (updated.isPinned) pinnedCnt++
                updated
            }
            state.copy(nodes = updatedNodes, pinnedCount = pinnedCnt)
        }
        viewModelScope.launch(Dispatchers.IO) {
            store.savePinnedPosition(nodeId, layoutKey, newX, newY)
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

    private fun recomputeSnapshotInternal(fitAfter: Boolean) {
        val state = _uiState.value
        val pinnedPositions = store.loadPinnedPositions(state.layout.name)
        val snapshot = VisualKnowledgeGraphEngine.buildSnapshot(
            entities = cachedEntities,
            relations = cachedRelations,
            layout = state.layout,
            enabledKinds = state.enabledKinds,
            folderScope = state.selectedFolder,
            focusNodeId = state.selectedNodeId,
            scope = state.scope,
            pinnedPositions = pinnedPositions
        )
        val validSelected = state.selectedNodeId?.takeIf { id -> snapshot.nodes.any { it.id == id } }
        val neighbors = computeNeighbors(validSelected, snapshot.nodes, snapshot.edges)
        val matches = if (state.searchQuery.isNotBlank()) {
            VisualKnowledgeGraphEngine.searchNodes(snapshot.nodes, state.searchQuery)
        } else {
            emptyList()
        }
        val safeSearchIdx = if (matches.isEmpty()) 0 else state.activeSearchIndex.coerceIn(0, matches.lastIndex)
        _uiState.update { current ->
            current.copy(
                isLoading = false,
                isComputingLayout = false,
                nodes = snapshot.nodes,
                edges = snapshot.edges,
                clusters = snapshot.clusters,
                pinnedCount = snapshot.nodes.count { it.isPinned },
                bounds = snapshot.bounds,
                totalEntityCount = snapshot.totalEntityCount,
                totalRelationCount = snapshot.totalRelationCount,
                kindCounts = snapshot.kindCounts,
                availableFolders = snapshot.availableFolders,
                selectedNodeId = validSelected,
                selectedNeighbors = neighbors,
                searchMatchIds = matches,
                activeSearchIndex = safeSearchIdx,
                cameraFocus = if (fitAfter) {
                    VisualGraphCameraFocus(nodeId = null, fitAll = true)
                } else {
                    current.cameraFocus
                }
            )
        }
    }

    private fun computeNeighbors(
        nodeId: String?,
        nodes: List<VisualGraphNode>,
        edges: List<VisualGraphEdge>
    ): List<VisualGraphNeighbor> {
        if (nodeId == null) return emptyList()
        val nodeById = nodes.associateBy { it.id }
        val seen = HashSet<String>()
        val result = ArrayList<VisualGraphNeighbor>()
        for (edge in edges) {
            val (otherId, outgoing) = when {
                edge.sourceId == nodeId -> edge.targetId to true
                edge.targetId == nodeId -> edge.sourceId to false
                else -> continue
            }
            val other = nodeById[otherId] ?: continue
            val key = "$otherId:${edge.relationType.wire}"
            if (seen.add(key)) {
                result.add(VisualGraphNeighbor(other, edge.relationType, outgoing))
            }
        }
        return result.sortedByDescending { it.node.degree }
    }
}
