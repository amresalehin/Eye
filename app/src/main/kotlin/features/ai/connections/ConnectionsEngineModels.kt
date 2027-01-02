package com.amresalehin.emre.ai.connections

/**
 * Free emergent 2D metric layout driven purely by S_GD2 Metric Stress Minimization
 * over graph-derived semantic/structural distances (no rigid geometric templates).
 */
enum class VisualGraphLayout(val label: String) {
    FREE("Free")
}

/**
 * Ego-graph scoping depth modeled after RobRoyce/knowledge's scoped project views.
 */
enum class VisualGraphScope(val label: String, val maxHops: Int) {
    ALL("All", Int.MAX_VALUE),
    ONE_HOP("1-Hop", 1),
    TWO_HOP("2-Hop", 2)
}

enum class VisualLinkFilter(val label: String) {
    SIGNAL("Signal"),
    SEMANTIC("Semantic"),
    ALL("All")
}

data class VisualGraphNode(
    val id: String,
    val kind: GraphNodeKind,
    val label: String,
    val description: String,
    val sourceUri: String,
    val folderScope: String?,
    val timestampMillis: Long,
    val x: Float,
    val y: Float,
    val radius: Float,
    val degree: Int,
    val level: Int,
    val isHub: Boolean,
    val communityId: Int = 0,
    val isBridge: Boolean = false,
    val isPinned: Boolean = false,
    val kindLabel: String = ""
)

data class VisualGraphEdge(
    val sourceId: String,
    val targetId: String,
    val relationType: GraphRelationType,
    val weight: Float,
    val description: String,
    val predicateLabel: String = ""
)

data class VisualGraphBounds(
    val minX: Float,
    val maxX: Float,
    val minY: Float,
    val maxY: Float
) {
    val width: Float get() = (maxX - minX).coerceAtLeast(1f)
    val height: Float get() = (maxY - minY).coerceAtLeast(1f)
    val centerX: Float get() = (minX + maxX) * 0.5f
    val centerY: Float get() = (minY + maxY) * 0.5f
}

data class VisualGraphCluster(
    val id: Int,
    val label: String,
    val nodeCount: Int,
    val centerX: Float,
    val centerY: Float,
    val hullPoints: List<Pair<Float, Float>>,
    val summary: String = "",
    val isAiLabeled: Boolean = false
)

data class VisualGraphSnapshot(
    val layout: VisualGraphLayout,
    val nodes: List<VisualGraphNode>,
    val edges: List<VisualGraphEdge>,
    val bounds: VisualGraphBounds,
    val totalEntityCount: Int,
    val totalRelationCount: Int,
    val kindCounts: Map<GraphNodeKind, Int>,
    val availableKindLabels: List<Pair<String, Int>> = emptyList(),
    val availableFolders: List<Pair<String, Int>> = emptyList(),
    val clusters: List<VisualGraphCluster> = emptyList()
)
