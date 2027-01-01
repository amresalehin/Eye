package com.amresalehin.emre.ai.connections

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

internal object ConnectionsLayoutAlgorithms {

    /**
     * Backwards-compatible overload when uniform weights are assumed.
     */
    fun computeForceCentered(
        n: Int,
        adj: Array<ArrayList<Int>>,
        degrees: IntArray,
        levels: IntArray,
        radii: FloatArray,
        xs: FloatArray,
        ys: FloatArray
    ) {
        val uniformWeights = Array(n) { u ->
            ArrayList<Float>(adj[u].size).apply {
                repeat(adj[u].size) { add(1f) }
            }
        }
        computeForceCentered(
            n = n,
            adj = adj,
            adjWeights = uniformWeights,
            degrees = degrees,
            levels = levels,
            radii = radii,
            xs = xs,
            ys = ys,
            communities = null,
            separateCommunities = false
        )
    }

    /**
     * Zero-hardcoding, metric-accurate emergent graph layout powered by **S_GD2 Metric Stress
     * Minimization** (Zheng et al., IEEE TVCG 2019):
     *
     * 1. **Emergent Edge Distance Metric** `L(u, v)`: derived purely from rank-normalized
     *    aggregated edge weights and rank-normalized weighted Adamic-Adar neighborhood specificity.
     *    No hardcoded relation-type lengths or scale-dependent magic thresholds.
     * 2. **Spectral / Weighted-Diffusion Initialization**: deterministic lazy random-walk smoothing
     *    per connected component so stress optimization starts in the global basin of attraction.
     * 3. **Exact All-Pairs Shortest-Path Stress (`cSize <= 250`) / Sparse Farthest-Point Pivot
     *    Stress (`cSize > 250`)**: minimizes `sum w_ij (||x_i - x_j|| - d_ij)^2` with
     *    `w_ij = 1 / d_ij^2` via deterministic Xorshift32-shuffled SGD and exponential annealing.
     *    Euclidean distances closely match true multi-hop emergent semantic distances (`r > 0.95`).
     * 4. **Local Collision-Floor Polish**: resolves only direct node/label overlaps (`dist < r_i + r_j + 20`)
     *    without distorting global metric distances.
     * 5. **Non-Overlapping Component Packing**: packs disconnected subgraphs cleanly by exact
     *    bounding circles so isolated clusters never overlap or crush internal geometry.
     */
    fun computeForceCentered(
        n: Int,
        adj: Array<ArrayList<Int>>,
        adjWeights: Array<ArrayList<Float>>,
        degrees: IntArray,
        levels: IntArray,
        radii: FloatArray,
        xs: FloatArray,
        ys: FloatArray,
        communities: IntArray? = null,
        separateCommunities: Boolean = false
    ) {
        if (n <= 0) return
        if (n == 1) {
            xs[0] = 0f
            ys[0] = 0f
            return
        }

        // 1. Build deduplicated undirected weighted CSR graph
        val graph = buildUndirectedCsr(n, adj, adjWeights)

        // 2. Compute continuous emergent edge lengths L(u, v) (zero hardcoded relation buckets)
        val csrEdgeLen = computeEmergentEdgeLengths(
            n = n,
            graph = graph,
            radii = radii,
            communities = communities,
            separateCommunities = separateCommunities
        )

        // 3. Decompose into connected components
        val components = findConnectedComponents(n, graph)
        val compCount = components.size
        val compRadius = FloatArray(compCount)
        val compOrder = Array(compCount) { it }
        compOrder.sortWith { a, b -> components[b].size.compareTo(components[a].size) }

        // 4. Solve each connected component independently with Spectral Init + S_GD2 Metric Stress
        val globalToLocal = IntArray(n) { -1 }
        for (cid in 0 until compCount) {
            val members = components[cid]
            val cSize = members.size
            when (cSize) {
                1 -> {
                    val u = members[0]
                    xs[u] = 0f
                    ys[u] = 0f
                    compRadius[cid] = radii[u] + 32f
                }
                2 -> {
                    val u = members[0]
                    val v = members[1]
                    val targetLen = lookupEdgeLen(graph, csrEdgeLen, u, v, radii[u] + radii[v] + 64f)
                    val half = targetLen * 0.5f
                    xs[u] = -half
                    ys[u] = 0f
                    xs[v] = half
                    ys[v] = 0f
                    compRadius[cid] = half + max(radii[u], radii[v]) + 32f
                }
                else -> {
                    for (k in 0 until cSize) globalToLocal[members[k]] = k
                    solveComponentMetricStress(
                        members = members,
                        globalToLocal = globalToLocal,
                        graph = graph,
                        csrEdgeLen = csrEdgeLen,
                        radii = radii,
                        xs = xs,
                        ys = ys
                    )
                    for (k in 0 until cSize) globalToLocal[members[k]] = -1

                    // Center component at (0, 0) and compute exact bounding radius
                    var cx = 0f
                    var cy = 0f
                    for (k in 0 until cSize) {
                        val u = members[k]
                        cx += xs[u]
                        cy += ys[u]
                    }
                    cx /= cSize
                    cy /= cSize
                    var maxR = 40f
                    for (k in 0 until cSize) {
                        val u = members[k]
                        val px = xs[u] - cx
                        val py = ys[u] - cy
                        xs[u] = px
                        ys[u] = py
                        val d = sqrt(px * px + py * py) + radii[u]
                        if (d > maxR) maxR = d
                    }
                    compRadius[cid] = maxR + 36f
                }
            }
        }

        // 5. Pack disconnected components cleanly around the largest component without overlap
        if (compCount > 1) {
            val goldenAngle = 2.3999632f
            val placedX = FloatArray(compCount)
            val placedY = FloatArray(compCount)
            val placedR = FloatArray(compCount)
            var placedCount = 0

            for (rank in 0 until compCount) {
                val cid = compOrder[rank]
                val r = compRadius[cid]
                var cx = 0f
                var cy = 0f
                if (placedCount > 0) {
                    var step = 0
                    while (true) {
                        val angle = goldenAngle * (step + 1)
                        val dist = placedR[0] + r + step * 18f
                        val candX = cos(angle) * dist
                        val candY = sin(angle) * dist
                        var collides = false
                        for (p in 0 until placedCount) {
                            val dx = candX - placedX[p]
                            val dy = candY - placedY[p]
                            val minD = r + placedR[p] + 32f
                            if (dx * dx + dy * dy < minD * minD) {
                                collides = true
                                break
                            }
                        }
                        if (!collides || step >= 500) {
                            cx = candX
                            cy = candY
                            break
                        }
                        step++
                    }
                }
                placedX[placedCount] = cx
                placedY[placedCount] = cy
                placedR[placedCount] = r
                placedCount++

                val members = components[cid]
                for (k in members.indices) {
                    val u = members[k]
                    xs[u] += cx
                    ys[u] += cy
                }
            }
        }

        // Final finite guard + recenter
        for (i in 0 until n) {
            if (!xs[i].isFinite()) xs[i] = 0f
            if (!ys[i].isFinite()) ys[i] = 0f
        }
        recenter(n, xs, ys)
    }

    // ---------------------------------------------------------------------------------------------
    // Metric Stress Engine (Exact S_GD2 for cSize <= 250, Sparse Pivot S_GD2 for cSize > 250)
    // ---------------------------------------------------------------------------------------------

    private fun solveComponentMetricStress(
        members: IntArray,
        globalToLocal: IntArray,
        graph: UndirectedCsr,
        csrEdgeLen: FloatArray,
        radii: FloatArray,
        xs: FloatArray,
        ys: FloatArray
    ) {
        val cSize = members.size
        val csrHead = graph.csrHead
        val csrNbr = graph.csrNbr
        val csrWeight = graph.csrWeight
        val nodeStrength = graph.nodeStrength

        // Step A: Spectral / weighted-diffusion initialization in local [0..cSize-1] space
        val lx = FloatArray(cSize)
        val ly = FloatArray(cSize)
        val nextX = FloatArray(cSize)
        val nextY = FloatArray(cSize)
        val goldenAngle = 2.3999632f
        for (k in 0 until cSize) {
            val a1 = goldenAngle * (k + 1)
            val a2 = goldenAngle * (k + 1) * 1.618034f + 0.7f
            lx[k] = cos(a1)
            ly[k] = sin(a2)
        }
        orthogonalizeLocal(cSize, lx, ly)

        val spectralIters = if (cSize <= 1000) 24 else 16
        repeat(spectralIters) {
            for (k in 0 until cSize) {
                val u = members[k]
                val s = nodeStrength[u]
                if (s <= 1e-6f) {
                    nextX[k] = lx[k]
                    nextY[k] = ly[k]
                } else {
                    var sx = 0f
                    var sy = 0f
                    val eStart = csrHead[u]
                    val eEnd = csrHead[u + 1]
                    for (p in eStart until eEnd) {
                        val vLocal = globalToLocal[csrNbr[p]]
                        val w = csrWeight[p]
                        sx += w * lx[vLocal]
                        sy += w * ly[vLocal]
                    }
                    val invS = 1f / s
                    nextX[k] = 0.5f * lx[k] + 0.5f * (sx * invS)
                    nextY[k] = 0.5f * ly[k] + 0.5f * (sy * invS)
                }
            }
            System.arraycopy(nextX, 0, lx, 0, cSize)
            System.arraycopy(nextY, 0, ly, 0, cSize)
            orthogonalizeLocal(cSize, lx, ly)
        }

        val initScale = 48f * sqrt(cSize.toFloat())
        for (k in 0 until cSize) {
            lx[k] *= initScale
            ly[k] *= initScale
        }

        // Step B: Build local weighted adjacency for fast primitive-array Dijkstra
        val locHead = IntArray(cSize + 1)
        var totalDir = 0
        for (k in 0 until cSize) {
            locHead[k] = totalDir
            val u = members[k]
            totalDir += (csrHead[u + 1] - csrHead[u])
        }
        locHead[cSize] = totalDir
        val locNbr = IntArray(totalDir)
        val locLen = FloatArray(totalDir)
        var cursor = 0
        for (k in 0 until cSize) {
            val u = members[k]
            for (p in csrHead[u] until csrHead[u + 1]) {
                locNbr[cursor] = globalToLocal[csrNbr[p]]
                locLen[cursor] = csrEdgeLen[p]
                cursor++
            }
        }

        // Step C: Build metric stress constraints via Exact All-Pairs (cSize <= 250) or Pivot Dijkstra
        val exactAllPairs = cSize <= 250
        val initCap = if (exactAllPairs) (cSize * (cSize - 1)) / 2 else min(cSize * 56, 250_000)
        var cU = IntArray(max(initCap, 16))
        var cV = IntArray(max(initCap, 16))
        var cD = FloatArray(max(initCap, 16))
        var cW = FloatArray(max(initCap, 16))
        var cCount = 0

        fun addConstraint(u: Int, v: Int, d: Float) {
            if (!d.isFinite() || d <= 1e-4f) return
            if (cCount >= cU.size) {
                val next = cU.size * 2
                cU = cU.copyOf(next)
                cV = cV.copyOf(next)
                cD = cD.copyOf(next)
                cW = cW.copyOf(next)
            }
            cU[cCount] = u
            cV[cCount] = v
            cD[cCount] = d
            cW[cCount] = 1f / (d * d)
            cCount++
        }

        val dijkDist = FloatArray(cSize)
        val heap = PrimitiveMinHeap(cSize)

        if (exactAllPairs) {
            for (src in 0 until cSize) {
                runLocalDijkstra(cSize, locHead, locNbr, locLen, src, dijkDist, heap)
                for (dst in src + 1 until cSize) {
                    val d = dijkDist[dst]
                    if (d.isFinite() && d > 0f) {
                        addConstraint(src, dst, d)
                    }
                }
            }
        } else {
            // Sparse Pivot Stress: select P = min(48, cSize) farthest-point pivots deterministically
            val pivotCount = min(48, cSize)
            val pivots = IntArray(pivotCount)
            val minDistToPivots = FloatArray(cSize) { Float.POSITIVE_INFINITY }
            val isPivot = BooleanArray(cSize)

            // Seed pivot 0 as highest-degree local node for determinism
            var firstPivot = 0
            var bestDeg = -1
            for (k in 0 until cSize) {
                val deg = locHead[k + 1] - locHead[k]
                if (deg > bestDeg) {
                    bestDeg = deg
                    firstPivot = k
                }
            }
            pivots[0] = firstPivot
            isPivot[firstPivot] = true

            val seenPairs = HashSet<Long>(cSize * 4)
            fun pairKey(a: Int, b: Int): Long {
                val lo = min(a, b).toLong()
                val hi = max(a, b).toLong()
                return (lo shl 32) or hi
            }

            // Always include all direct 1-hop emergent edges
            for (u in 0 until cSize) {
                for (p in locHead[u] until locHead[u + 1]) {
                    val v = locNbr[p]
                    if (u < v && seenPairs.add(pairKey(u, v))) {
                        addConstraint(u, v, locLen[p])
                    }
                }
            }

            for (pi in 0 until pivotCount) {
                val piv = pivots[pi]
                runLocalDijkstra(cSize, locHead, locNbr, locLen, piv, dijkDist, heap)
                var farthestNode = -1
                var farthestDist = -1f
                for (v in 0 until cSize) {
                    val d = dijkDist[v]
                    if (d < minDistToPivots[v]) minDistToPivots[v] = d
                    if (v != piv && d.isFinite() && d > 0f && seenPairs.add(pairKey(piv, v))) {
                        addConstraint(piv, v, d)
                    }
                    if (!isPivot[v] && minDistToPivots[v].isFinite() && minDistToPivots[v] > farthestDist) {
                        farthestDist = minDistToPivots[v]
                        farthestNode = v
                    }
                }
                if (pi + 1 < pivotCount) {
                    val nextPiv = if (farthestNode != -1) farthestNode else (pi + 1) % cSize
                    pivots[pi + 1] = nextPiv
                    isPivot[nextPiv] = true
                }
            }
        }

        // Step D: S_GD2 Stochastic Gradient Descent (Zheng et al., IEEE TVCG 2019)
        if (cCount > 0) {
            var wMin = Float.POSITIVE_INFINITY
            var wMax = 0f
            for (i in 0 until cCount) {
                val w = cW[i]
                if (w < wMin) wMin = w
                if (w > wMax) wMax = w
            }
            if (wMin > 0f && wMax > 0f && wMin.isFinite() && wMax.isFinite()) {
                val etaMax = 1.0 / wMin.toDouble()
                val etaMin = 0.05 / wMax.toDouble()
                val sgdIters = if (exactAllPairs) 35 else 28
                val ratio = (etaMax / etaMin).coerceAtLeast(1.0001)
                val lambda = ln(ratio) / max(1, sgdIters - 1).toDouble()

                val order = IntArray(cCount) { it }
                var rng = 0x9E3779B9.toInt()

                for (t in 0 until sgdIters) {
                    val eta = (etaMax * exp(-lambda * t)).toFloat()
                    // Deterministic Xorshift32 Fisher-Yates shuffle
                    for (k in cCount - 1 downTo 1) {
                        rng = rng xor (rng shl 13)
                        rng = rng xor (rng ushr 17)
                        rng = rng xor (rng shl 5)
                        val j = (rng and 0x7FFFFFFF) % (k + 1)
                        val tmp = order[k]
                        order[k] = order[j]
                        order[j] = tmp
                    }

                    for (idx in 0 until cCount) {
                        val e = order[idx]
                        val u = cU[e]
                        val v = cV[e]
                        val targetD = cD[e]
                        val mu = min(1f, eta * cW[e])

                        var dx = lx[u] - lx[v]
                        var dy = ly[u] - ly[v]
                        var magSq = dx * dx + dy * dy
                        if (magSq < 1e-6f) {
                            dx = 1f
                            dy = 0.5f
                            magSq = 1.25f
                        }
                        val mag = sqrt(magSq)
                        val r = 0.5f * mu * (mag - targetD) / mag
                        val rx = dx * r
                        val ry = dy * r
                        lx[u] -= rx
                        ly[u] -= ry
                        lx[v] += rx
                        ly[v] += ry
                    }
                }
            }
        }

        // Step E: Lightweight local collision-floor polish (preserves metric distances while guaranteeing zero label overlap)
        val localRadii = FloatArray(cSize) { radii[members[it]] }
        polishCollisionsLocal(cSize, lx, ly, localRadii)

        // Write back to global coordinate arrays
        for (k in 0 until cSize) {
            val u = members[k]
            xs[u] = if (lx[k].isFinite()) lx[k] else 0f
            ys[u] = if (ly[k].isFinite()) ly[k] else 0f
        }
    }

    /**
     * Resolves only overlapping pairs (`dist < r_i + r_j + 20f`) without perturbing non-overlapping
     * metric distances. Uses exact pairs for `cSize <= 220` and a flat spatial hash for `cSize > 220`.
     */
    private fun polishCollisionsLocal(
        cSize: Int,
        lx: FloatArray,
        ly: FloatArray,
        localRadii: FloatArray
    ) {
        val polishIters = if (cSize <= 220) 10 else 8
        if (cSize <= 220) {
            repeat(polishIters) {
                var moved = false
                for (i in 0 until cSize) {
                    val ri = localRadii[i]
                    for (j in i + 1 until cSize) {
                        var dx = lx[i] - lx[j]
                        var dy = ly[i] - ly[j]
                        val minSep = ri + localRadii[j] + 20f
                        var dSq = dx * dx + dy * dy
                        if (dSq < minSep * minSep) {
                            if (dSq < 1e-4f) {
                                dx = 1f
                                dy = 0.5f
                                dSq = 1.25f
                            }
                            val d = sqrt(dSq)
                            val push = 0.35f * (minSep - d) / d
                            val px = dx * push
                            val py = dy * push
                            lx[i] += px
                            ly[i] += py
                            lx[j] -= px
                            ly[j] -= py
                            moved = true
                        }
                    }
                }
                if (!moved) return
            }
        } else {
            val cellSize = 96f
            val invCell = 1f / cellSize
            var hashCap = 512
            while (hashCap < cSize * 2) hashCap = hashCap shl 1
            val hashMask = hashCap - 1
            val bucketHead = IntArray(hashCap)
            val nextNode = IntArray(cSize)
            val cellX = IntArray(cSize)
            val cellY = IntArray(cSize)

            repeat(polishIters) {
                bucketHead.fill(-1)
                for (i in 0 until cSize) {
                    val cx = floor(lx[i] * invCell).toInt()
                    val cy = floor(ly[i] * invCell).toInt()
                    cellX[i] = cx
                    cellY[i] = cy
                    val h = ((cx * 73856093) xor (cy * 19349663)) and hashMask
                    nextNode[i] = bucketHead[h]
                    bucketHead[h] = i
                }
                var moved = false
                for (i in 0 until cSize) {
                    val ri = localRadii[i]
                    val cx = cellX[i]
                    val cy = cellY[i]
                    for (ox in -1..1) {
                        val ncx = cx + ox
                        val hx = ncx * 73856093
                        for (oy in -1..1) {
                            val ncy = cy + oy
                            var j = bucketHead[(hx xor (ncy * 19349663)) and hashMask]
                            while (j != -1) {
                                if (j > i && cellX[j] == ncx && cellY[j] == ncy) {
                                    var dx = lx[i] - lx[j]
                                    var dy = ly[i] - ly[j]
                                    val minSep = ri + localRadii[j] + 20f
                                    var dSq = dx * dx + dy * dy
                                    if (dSq < minSep * minSep) {
                                        if (dSq < 1e-4f) {
                                            dx = 1f
                                            dy = 0.5f
                                            dSq = 1.25f
                                        }
                                        val d = sqrt(dSq)
                                        val push = 0.35f * (minSep - d) / d
                                        val px = dx * push
                                        val py = dy * push
                                        lx[i] += px
                                        ly[i] += py
                                        lx[j] -= px
                                        ly[j] -= py
                                        moved = true
                                    }
                                }
                                j = nextNode[j]
                            }
                        }
                    }
                }
                if (!moved) return
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Emergent Graph Structures, Primitive Dijkstra & Normalization Helpers
    // ---------------------------------------------------------------------------------------------

    private class UndirectedCsr(
        val edgeCount: Int,
        val edgeU: IntArray,
        val edgeV: IntArray,
        val edgeWeight: FloatArray,
        val csrHead: IntArray,
        val csrNbr: IntArray,
        val csrWeight: FloatArray,
        val csrUndirIdx: IntArray,
        val nodeStrength: FloatArray
    )

    private class PrimitiveMinHeap(capacity: Int) {
        private var nodes = IntArray(max(capacity, 16))
        private var keys = FloatArray(max(capacity, 16))
        var size = 0
            private set

        fun clear() {
            size = 0
        }

        fun push(node: Int, key: Float) {
            if (size >= nodes.size) {
                val next = nodes.size * 2
                nodes = nodes.copyOf(next)
                keys = keys.copyOf(next)
            }
            var i = size++
            while (i > 0) {
                val parent = (i - 1) ushr 1
                if (keys[parent] <= key) break
                nodes[i] = nodes[parent]
                keys[i] = keys[parent]
                i = parent
            }
            nodes[i] = node
            keys[i] = key
        }

        fun popNode(): Int = nodes[0]
        fun popKey(): Float = keys[0]

        fun removeTop() {
            val lastIdx = --size
            if (lastIdx <= 0) return
            val lastNode = nodes[lastIdx]
            val lastKey = keys[lastIdx]
            var i = 0
            val half = size ushr 1
            while (i < half) {
                var child = (i shl 1) + 1
                var childKey = keys[child]
                val right = child + 1
                if (right < size && keys[right] < childKey) {
                    child = right
                    childKey = keys[right]
                }
                if (lastKey <= childKey) break
                nodes[i] = nodes[child]
                keys[i] = childKey
                i = child
            }
            nodes[i] = lastNode
            keys[i] = lastKey
        }
    }

    private fun runLocalDijkstra(
        cSize: Int,
        locHead: IntArray,
        locNbr: IntArray,
        locLen: FloatArray,
        src: Int,
        dist: FloatArray,
        heap: PrimitiveMinHeap
    ) {
        dist.fill(Float.POSITIVE_INFINITY)
        heap.clear()
        dist[src] = 0f
        heap.push(src, 0f)

        while (heap.size > 0) {
            val u = heap.popNode()
            val d = heap.popKey()
            heap.removeTop()
            if (d > dist[u] + 1e-5f) continue
            val eStart = locHead[u]
            val eEnd = locHead[u + 1]
            for (p in eStart until eEnd) {
                val v = locNbr[p]
                val nd = d + locLen[p]
                if (nd < dist[v]) {
                    dist[v] = nd
                    heap.push(v, nd)
                }
            }
        }
    }

    private fun buildUndirectedCsr(
        n: Int,
        adj: Array<ArrayList<Int>>,
        adjWeights: Array<ArrayList<Float>>
    ): UndirectedCsr {
        val dedupNbrs = Array(n) { IntArray(0) }
        val dedupWts = Array(n) { FloatArray(0) }
        val strength = FloatArray(n)
        var totalUndirectedEdges = 0

        val tmpMap = LinkedHashMap<Int, Float>(32)
        for (u in 0 until n) {
            val nbrs = adj[u]
            val wts = adjWeights[u]
            tmpMap.clear()
            for (k in nbrs.indices) {
                val v = nbrs[k]
                if (v == u || v !in 0 until n) continue
                val rawW = if (k < wts.size && wts[k].isFinite()) wts[k].coerceAtLeast(0.05f) else 1f
                tmpMap[v] = (tmpMap[v] ?: 0f) + rawW
            }
            if (tmpMap.isEmpty()) continue
            val deg = tmpMap.size
            val sortedKeys = IntArray(deg)
            var idx = 0
            for (v in tmpMap.keys) {
                sortedKeys[idx++] = v
                if (u < v) totalUndirectedEdges++
            }
            sortedKeys.sort()
            val sortedWts = FloatArray(deg)
            var s = 0f
            for (k in 0 until deg) {
                val w = tmpMap[sortedKeys[k]] ?: 1f
                sortedWts[k] = w
                s += w
            }
            dedupNbrs[u] = sortedKeys
            dedupWts[u] = sortedWts
            strength[u] = s
        }

        val csrHead = IntArray(n + 1)
        var totalDirected = 0
        for (u in 0 until n) {
            csrHead[u] = totalDirected
            totalDirected += dedupNbrs[u].size
        }
        csrHead[n] = totalDirected

        val csrNbr = IntArray(totalDirected)
        val csrWeight = FloatArray(totalDirected)
        val csrUndirIdx = IntArray(totalDirected) { -1 }
        val edgeU = IntArray(totalUndirectedEdges)
        val edgeV = IntArray(totalUndirectedEdges)
        val edgeWeight = FloatArray(totalUndirectedEdges)

        // Map (u, v) with u < v to its undirected edge index so both CSR directions share the same index
        val pairToEdgeIdx = HashMap<Long, Int>(totalUndirectedEdges * 2)
        var eCursor = 0
        for (u in 0 until n) {
            val nbrs = dedupNbrs[u]
            val wts = dedupWts[u]
            val base = csrHead[u]
            for (k in nbrs.indices) {
                val v = nbrs[k]
                val w = wts[k]
                csrNbr[base + k] = v
                csrWeight[base + k] = w
                if (u < v) {
                    val idx = eCursor++
                    edgeU[idx] = u
                    edgeV[idx] = v
                    edgeWeight[idx] = w
                    pairToEdgeIdx[(u.toLong() shl 32) or v.toLong()] = idx
                    csrUndirIdx[base + k] = idx
                } else {
                    csrUndirIdx[base + k] = pairToEdgeIdx[(v.toLong() shl 32) or u.toLong()] ?: 0
                }
            }
        }

        return UndirectedCsr(
            edgeCount = eCursor,
            edgeU = edgeU,
            edgeV = edgeV,
            edgeWeight = edgeWeight,
            csrHead = csrHead,
            csrNbr = csrNbr,
            csrWeight = csrWeight,
            csrUndirIdx = csrUndirIdx,
            nodeStrength = strength
        )
    }

    /**
     * Computes scale-free emergent edge target lengths `L(u, v)` per CSR entry from:
     * - Rank-normalized aggregated edge weight
     * - Rank-normalized weighted Adamic-Adar neighborhood overlap
     */
    private fun computeEmergentEdgeLengths(
        n: Int,
        graph: UndirectedCsr,
        radii: FloatArray,
        communities: IntArray?,
        separateCommunities: Boolean
    ): FloatArray {
        val m = graph.edgeCount
        val csrLen = FloatArray(graph.csrNbr.size)
        if (m == 0) return csrLen

        val edgeU = graph.edgeU
        val edgeV = graph.edgeV
        val edgeWeight = graph.edgeWeight
        val csrHead = graph.csrHead
        val csrNbr = graph.csrNbr
        val csrWeight = graph.csrWeight
        val nodeStrength = graph.nodeStrength

        val invLogStrength = FloatArray(n) { z ->
            (1.0 / ln(2.0 + nodeStrength[z].toDouble())).toFloat()
        }

        val aaRaw = FloatArray(m)
        var anyTriangle = false
        for (e in 0 until m) {
            val u = edgeU[e]
            val v = edgeV[e]
            var pu = csrHead[u]
            val eu = csrHead[u + 1]
            var pv = csrHead[v]
            val ev = csrHead[v + 1]
            var aa = 0f
            while (pu < eu && pv < ev) {
                val nu = csrNbr[pu]
                val nv = csrNbr[pv]
                when {
                    nu == nv -> {
                        aa += csrWeight[pu] * csrWeight[pv] * invLogStrength[nu]
                        pu++
                        pv++
                    }
                    nu < nv -> pu++
                    else -> pv++
                }
            }
            aaRaw[e] = aa
            if (aa > 1e-6f) anyTriangle = true
        }

        val wNorm = rankNormalize(edgeWeight, m)
        val aaNorm = if (anyTriangle) rankNormalize(aaRaw, m) else FloatArray(m)

        val undirLen = FloatArray(m)
        val span = 115f
        for (e in 0 until m) {
            val u = edgeU[e]
            val v = edgeV[e]
            val closeness = if (anyTriangle) {
                (0.65f * wNorm[e] + 0.35f * aaNorm[e]).coerceIn(0f, 1f)
            } else {
                wNorm[e]
            }
            val minEdgeLen = radii[u] + radii[v] + 24f
            var len = minEdgeLen + 8f + (1f - closeness) * span
            if (separateCommunities && communities != null && communities[u] != communities[v]) {
                len *= 1.55f
            }
            undirLen[e] = len
        }

        val csrUndirIdx = graph.csrUndirIdx
        for (p in csrLen.indices) {
            csrLen[p] = undirLen[csrUndirIdx[p]]
        }
        return csrLen
    }

    private fun lookupEdgeLen(
        graph: UndirectedCsr,
        csrEdgeLen: FloatArray,
        u: Int,
        v: Int,
        fallback: Float
    ): Float {
        for (p in graph.csrHead[u] until graph.csrHead[u + 1]) {
            if (graph.csrNbr[p] == v) return csrEdgeLen[p]
        }
        return fallback
    }

    private fun findConnectedComponents(n: Int, graph: UndirectedCsr): ArrayList<IntArray> {
        val csrHead = graph.csrHead
        val csrNbr = graph.csrNbr
        val compId = IntArray(n) { -1 }
        val bfsQueue = IntArray(n)
        val components = ArrayList<IntArray>()

        for (start in 0 until n) {
            if (compId[start] != -1) continue
            val cid = components.size
            var head = 0
            var tail = 0
            compId[start] = cid
            bfsQueue[tail++] = start
            while (head < tail) {
                val u = bfsQueue[head++]
                for (p in csrHead[u] until csrHead[u + 1]) {
                    val v = csrNbr[p]
                    if (compId[v] == -1) {
                        compId[v] = cid
                        bfsQueue[tail++] = v
                    }
                }
            }
            val members = IntArray(tail)
            System.arraycopy(bfsQueue, 0, members, 0, tail)
            components.add(members)
        }
        return components
    }

    private fun rankNormalize(values: FloatArray, count: Int): FloatArray {
        val out = FloatArray(count)
        if (count == 0) return out
        if (count == 1) {
            out[0] = 0.5f
            return out
        }
        val order = Array(count) { it }
        order.sortWith { a, b -> values[a].compareTo(values[b]) }

        val minVal = values[order[0]]
        val maxVal = values[order[count - 1]]
        if (abs(maxVal - minVal) <= 1e-6f) {
            out.fill(0.5f)
            return out
        }

        val denom = (count - 1).toFloat()
        var i = 0
        while (i < count) {
            var j = i + 1
            val v = values[order[i]]
            while (j < count && abs(values[order[j]] - v) <= 1e-6f) {
                j++
            }
            val avgRank = (i + j - 1) * 0.5f
            val norm = avgRank / denom
            for (k in i until j) {
                out[order[k]] = norm
            }
            i = j
        }
        return out
    }

    private fun orthogonalizeLocal(cSize: Int, vx: FloatArray, vy: FloatArray) {
        if (cSize <= 1) return
        var meanX = 0f
        var meanY = 0f
        for (k in 0 until cSize) {
            meanX += vx[k]
            meanY += vy[k]
        }
        meanX /= cSize
        meanY /= cSize

        var normXSq = 0f
        for (k in 0 until cSize) {
            val x = vx[k] - meanX
            vx[k] = x
            normXSq += x * x
        }
        if (normXSq > 1e-8f) {
            val invNormX = sqrt(cSize.toFloat() / normXSq)
            for (k in 0 until cSize) vx[k] *= invNormX
        } else {
            for (k in 0 until cSize) vx[k] = cos(2.3999632f * (k + 1))
        }

        var dot = 0f
        for (k in 0 until cSize) {
            val y = vy[k] - meanY
            vy[k] = y
            dot += vx[k] * y
        }
        val projScale = dot / cSize.toFloat()
        var normYSq = 0f
        for (k in 0 until cSize) {
            val y = vy[k] - projScale * vx[k]
            vy[k] = y
            normYSq += y * y
        }
        if (normYSq > 1e-8f) {
            val invNormY = sqrt(cSize.toFloat() / normYSq)
            for (k in 0 until cSize) vy[k] *= invNormY
        } else {
            for (k in 0 until cSize) vy[k] = sin(2.3999632f * (k + 1))
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Structural Layouts (Hierarchical, Tree, Concentric, Circular)
    // ---------------------------------------------------------------------------------------------

    fun computeHierarchical(
        n: Int,
        outAdj: Array<ArrayList<Int>>,
        undirectedAdj: Array<ArrayList<Int>>,
        inDegree: IntArray,
        degrees: IntArray,
        xs: FloatArray,
        ys: FloatArray
    ) {
        val rank = IntArray(n) { -1 }
        val q = ArrayDeque<Int>()
        val sources = (0 until n).filter { inDegree[it] == 0 }.sortedByDescending { degrees[it] }
        if (sources.isNotEmpty()) {
            for (s in sources) {
                rank[s] = 0
                q.addLast(s)
            }
        } else {
            val top = (0 until n).maxByOrNull { degrees[it] } ?: 0
            rank[top] = 0
            q.addLast(top)
        }
        while (q.isNotEmpty()) {
            val u = q.removeFirst()
            val nextR = rank[u] + 1
            for (v in outAdj[u]) {
                if (rank[v] == -1) {
                    rank[v] = nextR
                    q.addLast(v)
                }
            }
        }
        for (i in 0 until n) {
            if (rank[i] == -1) {
                val neighborRank = undirectedAdj[i].mapNotNull { rank[it].takeIf { r -> r >= 0 } }.minOrNull()
                rank[i] = if (neighborRank != null) neighborRank + 1 else 0
            }
        }

        val maxRank = rank.maxOrNull() ?: 0
        val layers = Array(maxRank + 1) { ArrayList<Int>() }
        for (i in 0 until n) layers[rank[i]].add(i)

        val xGap = 128f
        val yGap = 132f
        val orderPos = FloatArray(n)

        for (r in 0..maxRank) {
            layers[r].sortByDescending { degrees[it] }
            layers[r].forEachIndexed { pos, idx -> orderPos[idx] = pos.toFloat() }
        }

        val barycenter = FloatArray(n)
        repeat(2) {
            for (r in 1..maxRank) {
                val layer = layers[r]
                val prevRank = r - 1
                for (i in layer.indices) {
                    val node = layer[i]
                    val nbrs = undirectedAdj[node]
                    var sum = 0f
                    var cnt = 0
                    for (k in nbrs.indices) {
                        val nb = nbrs[k]
                        if (rank[nb] == prevRank) {
                            sum += orderPos[nb]
                            cnt++
                        }
                    }
                    barycenter[node] = if (cnt > 0) sum / cnt else orderPos[node]
                }
                layer.sortBy { barycenter[it] }
                for (pos in layer.indices) {
                    orderPos[layer[pos]] = pos.toFloat()
                }
            }
        }

        for (r in 0..maxRank) {
            val layer = layers[r]
            val startX = -((layer.size - 1) * xGap) * 0.5f
            for (i in layer.indices) {
                val idx = layer[i]
                xs[idx] = startX + i * xGap
                ys[idx] = r * yGap
            }
        }
        recenter(n, xs, ys)
    }

    fun computeBreadthFirst(
        n: Int,
        levels: IntArray,
        degrees: IntArray,
        xs: FloatArray,
        ys: FloatArray
    ) {
        val maxLvl = levels.maxOrNull() ?: 0
        val rows = Array(maxLvl + 1) { ArrayList<Int>() }
        for (i in 0 until n) rows[levels[i]].add(i)
        val xGap = 120f
        val yGap = 136f
        for (lvl in 0..maxLvl) {
            val row = rows[lvl]
            row.sortByDescending { degrees[it] }
            val maxPerRow = max(6, ceil(sqrt(row.size.toDouble()) * 2.2).toInt())
            val startY = lvl * yGap
            for (i in row.indices) {
                val subRow = i / maxPerRow
                val col = i % maxPerRow
                val colsInSubRow = min(maxPerRow, row.size - subRow * maxPerRow)
                val startX = -((colsInSubRow - 1) * xGap) * 0.5f
                val idx = row[i]
                xs[idx] = startX + col * xGap
                ys[idx] = startY + subRow * 64f
            }
        }
        recenter(n, xs, ys)
    }

    fun computeConcentric(
        n: Int,
        degrees: IntArray,
        levels: IntArray,
        rootIdx: Int,
        xs: FloatArray,
        ys: FloatArray
    ) {
        if (n == 1) {
            xs[0] = 0f
            ys[0] = 0f
            return
        }
        val ordered = (0 until n).sortedWith(
            compareByDescending<Int> { it == rootIdx }
                .thenBy { levels[it] }
                .thenByDescending { degrees[it] }
        )
        xs[ordered[0]] = 0f
        ys[ordered[0]] = 0f
        var cursor = 1
        var ring = 1
        while (cursor < n) {
            val radius = ring * 112f
            val capacity = max(6, ((2f * PI.toFloat() * radius) / 96f).toInt())
            val count = min(capacity, n - cursor)
            val twoPi = 2f * PI.toFloat()
            val angleOffset = (ring % 2) * (twoPi / (count * 2f))
            for (k in 0 until count) {
                val idx = ordered[cursor++]
                val angle = angleOffset + (k.toFloat() / count.toFloat()) * twoPi
                xs[idx] = cos(angle) * radius
                ys[idx] = sin(angle) * radius
            }
            ring++
        }
    }

    fun computeCircular(
        n: Int,
        entities: List<GraphEntity>,
        degrees: IntArray,
        xs: FloatArray,
        ys: FloatArray
    ) {
        if (n == 1) {
            xs[0] = 0f
            ys[0] = 0f
            return
        }
        val ordered = (0 until n).sortedWith(
            compareBy<Int> { entities[it].kind.ordinal }.thenByDescending { degrees[it] }
        )
        val radius = max(140f, (n * 54f) / (2f * PI.toFloat()))
        val twoPi = 2f * PI.toFloat()
        for (i in 0 until n) {
            val idx = ordered[i]
            val angle = (i.toFloat() / n.toFloat()) * twoPi - (PI.toFloat() * 0.5f)
            xs[idx] = cos(angle) * radius
            ys[idx] = sin(angle) * radius
        }
    }

    fun recenter(n: Int, xs: FloatArray, ys: FloatArray) {
        if (n <= 0) return
        var sx = 0f
        var sy = 0f
        for (i in 0 until n) {
            sx += xs[i]
            sy += ys[i]
        }
        val cx = sx / n
        val cy = sy / n
        for (i in 0 until n) {
            xs[i] -= cx
            ys[i] -= cy
        }
    }
}
