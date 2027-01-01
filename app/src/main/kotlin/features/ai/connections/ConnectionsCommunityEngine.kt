package com.amresalehin.emre.ai.connections

import java.util.PriorityQueue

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

    /**
     * Weighted Dijkstra shortest path using emergent inverse-weight distance (`cost = 1 / weight`).
     * Parallel edges between the same pair are summed so multiple emergent predicates lower cost.
     * Falls back seamlessly to hop-count shortest path when all edge weights are equal.
     */
    fun findShortestPath(
        edges: List<VisualGraphEdge>,
        startId: String,
        endId: String
    ): List<String> {
        if (startId == endId) return listOf(startId)

        // Aggregate parallel undirected edges between the same pair
        val adj = HashMap<String, HashMap<String, Double>>()
        for (e in edges) {
            if (e.sourceId == e.targetId) continue
            val w = if (e.weight.isFinite()) e.weight.toDouble().coerceAtLeast(0.05) else 1.0
            val srcMap = adj.getOrPut(e.sourceId) { HashMap() }
            srcMap[e.targetId] = (srcMap[e.targetId] ?: 0.0) + w
            val dstMap = adj.getOrPut(e.targetId) { HashMap() }
            dstMap[e.sourceId] = (dstMap[e.sourceId] ?: 0.0) + w
        }
        if (startId !in adj || endId !in adj) return emptyList()

        data class HeapEntry(val id: String, val dist: Double) : Comparable<HeapEntry> {
            override fun compareTo(other: HeapEntry): Int {
                val c = dist.compareTo(other.dist)
                return if (c != 0) c else id.compareTo(other.id)
            }
        }

        val dist = HashMap<String, Double>(adj.size)
        val prev = HashMap<String, String>(adj.size)
        val pq = PriorityQueue<HeapEntry>()

        dist[startId] = 0.0
        pq.add(HeapEntry(startId, 0.0))

        while (pq.isNotEmpty()) {
            val (curr, d) = pq.poll() ?: break
            val bestKnown = dist[curr] ?: Double.POSITIVE_INFINITY
            if (d > bestKnown + 1e-12) continue
            if (curr == endId) {
                val path = ArrayList<String>()
                var p: String? = endId
                while (p != null) {
                    path.add(p)
                    p = prev[p]
                }
                path.reverse()
                return path
            }
            val nbrs = adj[curr] ?: continue
            for ((next, combinedW) in nbrs) {
                val stepCost = 1.0 / combinedW.coerceAtLeast(0.05)
                val nd = d + stepCost
                val old = dist[next] ?: Double.POSITIVE_INFINITY
                if (nd + 1e-12 < old || (kotlin.math.abs(nd - old) <= 1e-12 && curr < (prev[next] ?: ""))) {
                    dist[next] = nd
                    prev[next] = curr
                    pq.add(HeapEntry(next, nd))
                }
            }
        }
        return emptyList()
    }

    /**
     * Backwards-compatible entry point now backed by deterministic **Leiden** community detection
     * (replaces Label Propagation to prevent non-determinism and monster-cluster collapse).
     */
    fun detectCommunitiesLabelPropagation(
        n: Int,
        adj: Array<ArrayList<Int>>,
        degrees: IntArray
    ): IntArray = detectCommunitiesLeiden(n = n, adj = adj, adjWeights = null, resolution = 1.0)

    /**
     * Deterministic **Leiden Community Detection** (Traag et al.) on primitive arrays:
     * 1. **Local Moving Phase**: Fast queue-based modularity gain moves (`ΔQ > 0`) using
     *    resolution parameter [resolution] (`γ = 1.0`).
     * 2. **Connected-Subcommunity Refinement**: Splits any community that becomes disconnected
     *    into strictly connected components (Leiden's core guarantee over Louvain/LPA).
     * 3. **Graph Aggregation**: Contracts refined communities into super-nodes and repeats
     *    hierarchically until convergence, then projects back to the original [n] nodes.
     */
    fun detectCommunitiesLeiden(
        n: Int,
        adj: Array<ArrayList<Int>>,
        adjWeights: Array<ArrayList<Float>>? = null,
        resolution: Double = 1.0,
        maxLevels: Int = 6
    ): IntArray {
        if (n <= 0) return IntArray(0)
        if (n <= 2) return IntArray(n) { it }

        // Build current level weighted undirected graph
        var curN = n
        var curAdj = Array(curN) { u ->
            val nbrs = adj[u]
            val wts = adjWeights?.get(u)
            val map = LinkedHashMap<Int, Double>(nbrs.size * 2)
            for (k in nbrs.indices) {
                val v = nbrs[k]
                if (v == u || v !in 0 until curN) continue
                val w = if (wts != null && k < wts.size) wts[k].toDouble().coerceAtLeast(0.05) else 1.0
                map[v] = (map[v] ?: 0.0) + w
            }
            map
        }
        var curSelfLoop = DoubleArray(curN) { 0.0 }
        // Maps each original node [0..n-1] to its current super-node index
        val nodeToSuper = IntArray(n) { it }

        for (level in 0 until maxLevels) {
            val strength = DoubleArray(curN)
            var totalWeight2m = 0.0
            for (u in 0 until curN) {
                var s = curSelfLoop[u] * 2.0
                for ((_, w) in curAdj[u]) s += w
                strength[u] = s
                totalWeight2m += s
            }
            if (totalWeight2m <= 1e-9) break

            // Phase 1: Fast Local Moving (Modularity maximization)
            val comm = IntArray(curN) { it }
            val commStrength = DoubleArray(curN) { strength[it] }
            val inQueue = BooleanArray(curN) { true }
            val queue = ArrayDeque<Int>(curN)
            for (u in 0 until curN) queue.addLast(u)

            val commEdgeWeight = HashMap<Int, Double>(32)
            var movesInLevel = 0
            val maxMoves = (curN * 24).coerceAtLeast(64)

            while (queue.isNotEmpty() && movesInLevel < maxMoves) {
                val u = queue.removeFirst()
                inQueue[u] = false
                val nbrMap = curAdj[u]
                if (nbrMap.isEmpty()) continue

                val oldC = comm[u]
                val ku = strength[u]
                commEdgeWeight.clear()
                for ((v, w) in nbrMap) {
                    val cv = comm[v]
                    commEdgeWeight[cv] = (commEdgeWeight[cv] ?: 0.0) + w
                }

                // Remove u from oldC temporarily
                commStrength[oldC] -= ku
                val oldKin = commEdgeWeight[oldC] ?: 0.0
                val oldScore = oldKin - resolution * (commStrength[oldC] * ku) / totalWeight2m

                var bestC = oldC
                var bestGain = 1e-10
                for ((candC, kin) in commEdgeWeight) {
                    if (candC == oldC) continue
                    val score = kin - resolution * (commStrength[candC] * ku) / totalWeight2m
                    val gain = score - oldScore
                    if (gain > bestGain || (kotlin.math.abs(gain - bestGain) <= 1e-12 && gain > 1e-10 && candC < bestC)) {
                        bestGain = gain
                        bestC = candC
                    }
                }

                commStrength[bestC] += ku
                if (bestC != oldC) {
                    comm[u] = bestC
                    movesInLevel++
                    for ((v, _) in nbrMap) {
                        if (comm[v] != bestC && !inQueue[v]) {
                            inQueue[v] = true
                            queue.addLast(v)
                        }
                    }
                }
            }

            // Phase 2: Leiden Connected-Subcommunity Refinement (guarantees every community is connected)
            val refined = refineConnectedCommunities(curN, curAdj, comm)
            val numRefined = (refined.maxOrNull() ?: -1) + 1

            // Project original nodes into refined super-nodes
            for (orig in 0 until n) {
                nodeToSuper[orig] = refined[nodeToSuper[orig]]
            }

            if (movesInLevel == 0 || numRefined >= curN || numRefined <= 1) {
                break
            }

            // Phase 3: Aggregate graph into super-nodes for next hierarchical Leiden pass
            val nextAdj = Array(numRefined) { LinkedHashMap<Int, Double>() }
            val nextSelfLoop = DoubleArray(numRefined)
            for (u in 0 until curN) {
                val cu = refined[u]
                nextSelfLoop[cu] += curSelfLoop[u]
                for ((v, w) in curAdj[u]) {
                    val cv = refined[v]
                    if (cu == cv) {
                        // Each undirected edge (u, v) is visited twice -> add w / 2 to self-loop
                        nextSelfLoop[cu] += w * 0.5
                    } else {
                        nextAdj[cu][cv] = (nextAdj[cu][cv] ?: 0.0) + w
                    }
                }
            }
            curN = numRefined
            curAdj = nextAdj
            curSelfLoop = nextSelfLoop
        }

        // Dense deterministic re-indexing 0..K-1 in node order
        val remap = HashMap<Int, Int>(n)
        var nextId = 0
        val finalLabels = IntArray(n)
        for (i in 0 until n) {
            val c = nodeToSuper[i]
            val id = remap.getOrPut(c) { nextId++ }
            finalLabels[i] = id
        }
        return finalLabels
    }

    /**
     * Ensures every community in [comm] is strictly connected by splitting any disconnected
     * components via BFS inside each community, then densely re-indexing `0..K-1`.
     */
    private fun refineConnectedCommunities(
        n: Int,
        adj: Array<LinkedHashMap<Int, Double>>,
        comm: IntArray
    ): IntArray {
        val refined = IntArray(n) { -1 }
        val bfsQueue = IntArray(n)
        var nextCommId = 0

        for (start in 0 until n) {
            if (refined[start] != -1) continue
            val targetComm = comm[start]
            val newId = nextCommId++
            var head = 0
            var tail = 0
            refined[start] = newId
            bfsQueue[tail++] = start

            while (head < tail) {
                val u = bfsQueue[head++]
                for ((v, _) in adj[u]) {
                    if (refined[v] == -1 && comm[v] == targetComm) {
                        refined[v] = newId
                        bfsQueue[tail++] = v
                    }
                }
            }
        }
        return refined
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
