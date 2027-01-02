package com.amresalehin.emre.ai.connections

enum class VisualViewMode(val label: String) {
    GRAPH("Graph"),
    LIST("List"),
    TIMELINE("Timeline")
}

data class VisualGraphDisplayOptions(
    val showLabels: Boolean = true,
    val showEdges: Boolean = true,
    val showEdgeLabels: Boolean = false,
    val showClusters: Boolean = true,
    val showThumbnails: Boolean = true,
    val showGrid: Boolean = false,
    val showMiniMap: Boolean = false,
    val showFilters: Boolean = true
) {
    val isAllVisible: Boolean
        get() = showLabels && showEdges && showEdgeLabels && showClusters &&
            showThumbnails && showGrid && showMiniMap && showFilters

    companion object {
        val ALL = VisualGraphDisplayOptions(
            showLabels = true,
            showEdges = true,
            showEdgeLabels = true,
            showClusters = true,
            showThumbnails = true,
            showGrid = true,
            showMiniMap = true,
            showFilters = true
        )

        val MINIMAL = VisualGraphDisplayOptions(
            showLabels = true,
            showEdges = true,
            showEdgeLabels = false,
            showClusters = false,
            showThumbnails = false,
            showGrid = false,
            showMiniMap = false,
            showFilters = false
        )
    }
}

data class VisualGraphNeighbor(
    val node: VisualGraphNode,
    val relationType: GraphRelationType,
    val isOutgoing: Boolean,
    val description: String = "",
    val weight: Float = 1f,
    val predicateLabel: String = ""
)

data class VisualGraphCameraFocus(
    val nodeId: String?,
    val fitAll: Boolean = false,
    val nonce: Long = System.nanoTime()
)

data class VisualTimelineBucket(
    val label: String,
    val nodes: List<VisualGraphNode>
)

data class VisualGraphUiState(
    val isLoading: Boolean = true,
    val isComputingLayout: Boolean = false,
    val viewMode: VisualViewMode = VisualViewMode.GRAPH,
    val layout: VisualGraphLayout = VisualGraphLayout.FREE,
    val scope: VisualGraphScope = VisualGraphScope.ALL,
    val linkFilter: VisualLinkFilter = VisualLinkFilter.SIGNAL,
    /** Empty set means all kinds are visible. */
    val enabledKinds: Set<GraphNodeKind> = emptySet(),
    val selectedClusterId: Int? = null,
    val availableClusters: List<VisualGraphCluster> = emptyList(),
    val selectedKindLabel: String? = null,
    val availableKindLabels: List<Pair<String, Int>> = emptyList(),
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
    val selectedRecalls: List<AssociativeRecallHit> = emptyList(),
    val suggestedLinks: List<SuggestedGraphLink> = emptyList(),
    val isDiscoveringLinks: Boolean = false,
    val resynthesizingEpisodeId: String? = null,
    val pendingLinkTargetId: String? = null,
    val isPickingPathTarget: Boolean = false,
    val isLinkingTarget: Boolean = false,
    val pinnedCount: Int = 0,
    val pathNodeIds: List<String> = emptyList(),
    val isEnrichingNode: Boolean = false,
    val enrichStatusMessage: String? = null,
    val searchQuery: String = "",
    val searchMatchIds: List<String> = emptyList(),
    val searchMatchSet: Set<String> = emptySet(),
    val semanticSearchMatchSet: Set<String> = emptySet(),
    val activeSearchIndex: Int = 0,
    val isNamingClusters: Boolean = false,
    val pathInsight: String? = null,
    val isExplainingPath: Boolean = false,
    val selectedNodeInsight: String? = null,
    val isGeneratingNodeInsight: Boolean = false,
    val displayOptions: VisualGraphDisplayOptions = VisualGraphDisplayOptions(),
    val showEdgeLabels: Boolean = false,
    val cameraFocus: VisualGraphCameraFocus? = null,
    val sortedListNodes: List<VisualGraphNode> = emptyList(),
    val timelineBuckets: List<VisualTimelineBucket> = emptyList(),
    val openableLocalNodeIds: Set<String> = emptySet(),
    val graphHealth: GraphHealthReport? = null
)

    internal data class LoadedGraphPayload(
        val entities: List<GraphEntity>,
        val relations: List<GraphRelation>,
        val openableLocalIds: Set<String>,
        val health: GraphHealthReport
    )
