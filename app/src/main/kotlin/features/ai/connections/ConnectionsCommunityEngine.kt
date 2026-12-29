package com.amresalehin.emre.ai.connections

import kotlin.math.max

internal object ConnectionsCommunityEngine {

    fun searchNodes(nodes: List<VisualGraphNode>, query: String): List<String> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return emptyList()
        return nodes.asSequence()
            .mapNotNull { node ->
                val lbl = node.label.lowercase()
                val desc = node.description.lowercase()
                val kind = VisualKnowledgeGraphEngine.formatKindSingular(node.kind).lowercase()
                val folder = node.folderScope?.lowercase().orEmpty()
                val score = when {
                    lbl == q -> 100
                    lbl.startsWith(q) -> 80
                    lbl.contains(q) -> 60
                    kind == q || kind.startsWith(q) -> 45
                    folder.contains(q) -> 35
                    desc.contains(q) -> 30
                    else -> 0
                }
                if (score > 0) (node to (score * 1000 + node.degree)) else null
            }
            .sortedByDescending { it.second }
            .map { it.first.id }
            .toList()
    }

    fun findShortestPath(
        edges: List<VisualGraphEdge>,
        startId: String,
        endId: String
    ): List<String> {
        if (startId == endId) return listOf(startId)
        val adj = HashMap<String, MutableList<String>>()
        for (e in edges) {
            adj.getOrPut(e.sourceId) { ArrayList() }.add(e.targetId)
            adj.getOrPut(e.targetId) { ArrayList() }.add(e.sourceId)
        }
        val prev = HashMap<String, String>()
        val visited = HashSet<String>()
        val queue = ArrayDeque<String>()
        visited.add(startId)
        queue.addLast(startId)
        while (queue.isNotEmpty()) {
            val curr = queue.removeFirst()
            for (next in adj[curr].orEmpty()) {
                if (visited.add(next)) {
                    prev[next] = curr
                    if (next == endId) {
                        val path = ArrayList<String>()
                        var p: String? = endId
                        while (p != null) {
                            path.add(p)
                            p = prev[p]
                        }
                        path.reverse()
                        return path
                    }
                    queue.addLast(next)
                }
            }
        }
        return emptyList()
    }


    /**
     * Lightweight deterministic Label Propagation on primitive IntArrays (10 iterations).
     * Runs in < 2 ms for 1,200 nodes with zero heap churn inside the inner loop.
     */
    fun detectCommunitiesLabelPropagation(
        n: Int,
        adj: Array<ArrayList<Int>>,
        degrees: IntArray
    ): IntArray {
        val labels = IntArray(n) { it }
        if (n <= 2) return labels
        val order = IntArray(n) { it }
        // Process lower-degree nodes first so high-degree hubs seed stable communities
        val sortedIdx = (0 until n).sortedBy { degrees[it] }
        for (k in 0 until n) order[k] = sortedIdx[k]

        val voteLabel = IntArray(64)
        val voteCount = IntArray(64)

        for (iter in 0 until 10) {
            var changed = false
            for (oi in 0 until n) {
                val u = order[oi]
                val nbrs = adj[u]
                if (nbrs.isEmpty()) continue
                var unique = 0
                for (k in nbrs.indices) {
                    val lbl = labels[nbrs[k]]
                    var found = -1
                    for (t in 0 until unique) {
                        if (voteLabel[t] == lbl) {
                            found = t
                            break
                        }
                    }
                    if (found >= 0) {
                        voteCount[found]++
                    } else if (unique < voteLabel.size) {
                        voteLabel[unique] = lbl
                        voteCount[unique] = 1
                        unique++
                    }
                }
                var bestLbl = labels[u]
                var bestCnt = -1
                for (t in 0 until unique) {
                    val cnt = voteCount[t]
                    val lbl = voteLabel[t]
                    if (cnt > bestCnt || (cnt == bestCnt && lbl < bestLbl)) {
                        bestCnt = cnt
                        bestLbl = lbl
                    }
                }
                if (bestLbl != labels[u]) {
                    labels[u] = bestLbl
                    changed = true
                }
            }
            if (!changed) break
        }
        return labels
    }

    fun buildCommunityClusters(nodes: List<VisualGraphNode>): List<VisualGraphCluster> {
        if (nodes.size < 4) return emptyList()
        val byComm = HashMap<Int, ArrayList<VisualGraphNode>>()
        for (node in nodes) {
            byComm.getOrPut(node.communityId) { ArrayList() }.add(node)
        }
        val out = ArrayList<VisualGraphCluster>()
        for ((commId, members) in byComm) {
            if (members.size < 3) continue
            var cx = 0f
            var cy = 0f
            var topHub = members[0]
            for (m in members) {
                cx += m.x
                cy += m.y
                if (m.degree > topHub.degree) topHub = m
            }
            cx /= members.size
            cy /= members.size

            // Expand each node into 4 cardinal padded points for a clean cushioned convex hull
            val pts = ArrayList<Pair<Float, Float>>(members.size * 4)
            for (m in members) {
                val pad = m.radius + 26f
                pts.add((m.x - pad) to m.y)
                pts.add((m.x + pad) to m.y)
                pts.add(m.x to (m.y - pad))
                pts.add(m.x to (m.y + pad))
            }
            val hull = convexHull(pts)
            if (hull.size >= 3) {
                val rawLabel = topHub.folderScope?.takeIf { it.isNotBlank() } ?: topHub.label
                out.add(
                    VisualGraphCluster(
                        id = commId,
                        label = rawLabel.take(22),
                        nodeCount = members.size,
                        centerX = cx,
                        centerY = cy,
                        hullPoints = hull
                    )
                )
            }
        }
        return out.sortedByDescending { it.nodeCount }
    }

    /** Andrew's Monotone Chain 2D Convex Hull in O(M log M). */
    fun convexHull(points: List<Pair<Float, Float>>): List<Pair<Float, Float>> {
        if (points.size <= 3) return points
        val sorted = points.sortedWith(compareBy<Pair<Float, Float>>({ it.first }, { it.second }))
        fun cross(o: Pair<Float, Float>, a: Pair<Float, Float>, b: Pair<Float, Float>): Float =
            (a.first - o.first) * (b.second - o.second) - (a.second - o.second) * (b.first - o.first)

        val lower = ArrayList<Pair<Float, Float>>()
        for (p in sorted) {
            while (lower.size >= 2 && cross(lower[lower.size - 2], lower[lower.size - 1], p) <= 0f) {
                lower.removeAt(lower.lastIndex)
            }
            lower.add(p)
        }
        val upper = ArrayList<Pair<Float, Float>>()
        for (i in sorted.indices.reversed()) {
            val p = sorted[i]
            while (upper.size >= 2 && cross(upper[upper.size - 2], upper[upper.size - 1], p) <= 0f) {
                upper.removeAt(upper.lastIndex)
            }
            upper.add(p)
        }
        if (lower.isNotEmpty()) lower.removeAt(lower.lastIndex)
        if (upper.isNotEmpty()) upper.removeAt(upper.lastIndex)
        lower.addAll(upper)
        return lower
    }
}
