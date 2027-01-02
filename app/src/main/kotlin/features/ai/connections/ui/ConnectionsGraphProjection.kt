package com.amresalehin.emre.ai.connections

import android.content.SharedPreferences
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal object ConnectionsGraphProjection {

    const val PREFS_NAME = "visual_graph_prefs"
    private const val KEY_SHOW_LABELS = "show_labels"
    private const val KEY_SHOW_EDGES = "show_edges"
    private const val KEY_SHOW_EDGE_LABELS = "show_edge_labels"
    private const val KEY_SHOW_CLUSTERS = "show_clusters"
    private const val KEY_SHOW_THUMBNAILS = "show_thumbnails"
    private const val KEY_SHOW_GRID = "show_grid"
    private const val KEY_SHOW_MINIMAP = "show_minimap"
    private const val KEY_SHOW_FILTERS = "show_filters"

    fun loadDisplayOptions(prefs: SharedPreferences): VisualGraphDisplayOptions {
        val defaults = VisualGraphDisplayOptions()
        return VisualGraphDisplayOptions(
            showLabels = prefs.getBoolean(KEY_SHOW_LABELS, defaults.showLabels),
            showEdges = prefs.getBoolean(KEY_SHOW_EDGES, defaults.showEdges),
            showEdgeLabels = prefs.getBoolean(KEY_SHOW_EDGE_LABELS, defaults.showEdgeLabels),
            showClusters = prefs.getBoolean(KEY_SHOW_CLUSTERS, defaults.showClusters),
            showThumbnails = prefs.getBoolean(KEY_SHOW_THUMBNAILS, defaults.showThumbnails),
            showGrid = prefs.getBoolean(KEY_SHOW_GRID, defaults.showGrid),
            showMiniMap = prefs.getBoolean(KEY_SHOW_MINIMAP, defaults.showMiniMap),
            showFilters = prefs.getBoolean(KEY_SHOW_FILTERS, defaults.showFilters)
        )
    }

    fun persistDisplayOptions(prefs: SharedPreferences, opts: VisualGraphDisplayOptions) {
        prefs.edit()
            .putBoolean(KEY_SHOW_LABELS, opts.showLabels)
            .putBoolean(KEY_SHOW_EDGES, opts.showEdges)
            .putBoolean(KEY_SHOW_EDGE_LABELS, opts.showEdgeLabels)
            .putBoolean(KEY_SHOW_CLUSTERS, opts.showClusters)
            .putBoolean(KEY_SHOW_THUMBNAILS, opts.showThumbnails)
            .putBoolean(KEY_SHOW_GRID, opts.showGrid)
            .putBoolean(KEY_SHOW_MINIMAP, opts.showMiniMap)
            .putBoolean(KEY_SHOW_FILTERS, opts.showFilters)
            .apply()
    }

    fun buildNeighborIndex(
        nodes: List<VisualGraphNode>,
        edges: List<VisualGraphEdge>
    ): Map<String, List<VisualGraphNeighbor>> {
        if (nodes.isEmpty() || edges.isEmpty()) return emptyMap()
        val nodeById = HashMap<String, VisualGraphNode>(nodes.size * 2)
        for (n in nodes) nodeById[n.id] = n
        val raw = HashMap<String, ArrayList<VisualGraphNeighbor>>(nodes.size)
        val seen = HashSet<String>(edges.size * 2)
        for (edge in edges) {
            val src = nodeById[edge.sourceId] ?: continue
            val dst = nodeById[edge.targetId] ?: continue
            val wire = edge.relationType.wire
            if (seen.add("${edge.sourceId}|${edge.targetId}|$wire")) {
                raw.getOrPut(edge.sourceId) { ArrayList() }
                    .add(VisualGraphNeighbor(dst, edge.relationType, true, edge.description, edge.weight))
            }
            if (seen.add("${edge.targetId}|${edge.sourceId}|$wire")) {
                raw.getOrPut(edge.targetId) { ArrayList() }
                    .add(VisualGraphNeighbor(src, edge.relationType, false, edge.description, edge.weight))
            }
        }
        for (list in raw.values) {
            if (list.size > 1) list.sortByDescending { it.node.degree }
        }
        return raw
    }

    fun buildSortedListNodes(
        nodes: List<VisualGraphNode>,
        searchMatchIds: Set<String>
    ): List<VisualGraphNode> {
        val base = if (searchMatchIds.isEmpty()) nodes else nodes.filter { it.id in searchMatchIds }
        return base.sortedWith(
            compareByDescending<VisualGraphNode> { it.degree }
                .thenBy { it.label.lowercase(Locale.ROOT) }
        )
    }

    fun buildTimelineBuckets(
        nodes: List<VisualGraphNode>,
        searchMatchIds: Set<String>
    ): List<VisualTimelineBucket> {
        val base = if (searchMatchIds.isEmpty()) nodes else nodes.filter { it.id in searchMatchIds }
        val sorted = base.sortedByDescending { it.timestampMillis }
        val monthFormat = SimpleDateFormat("MMMM yyyy", Locale.getDefault())
        val map = LinkedHashMap<String, MutableList<VisualGraphNode>>()
        for (node in sorted) {
            val bucket = if (node.timestampMillis > 0L) {
                monthFormat.format(Date(node.timestampMillis))
            } else {
                "Undated"
            }
            map.getOrPut(bucket) { ArrayList() }.add(node)
        }
        return map.entries.map { VisualTimelineBucket(label = it.key, nodes = it.value) }
    }
}
