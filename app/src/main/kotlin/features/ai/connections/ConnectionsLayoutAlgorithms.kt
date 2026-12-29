package com.amresalehin.emre.ai.connections

import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

internal object ConnectionsLayoutAlgorithms {

    fun computeForceCentered(
        n: Int,
        adj: Array<ArrayList<Int>>,
        degrees: IntArray,
        levels: IntArray,
        radii: FloatArray,
        xs: FloatArray,
        ys: FloatArray
    ) {
        if (n == 1) {
            xs[0] = 0f
            ys[0] = 0f
            return
        }
        val goldenAngle = 2.3999632f
        val baseSpacing = 74f
        val order = (0 until n).sortedWith(compareBy<Int> { levels[it] }.thenByDescending { degrees[it] })
        for (rank in 0 until n) {
            val idx = order[rank]
            val r = baseSpacing * sqrt(rank + 0.5f)
            val theta = goldenAngle * rank
            xs[idx] = cos(theta) * r
            ys[idx] = sin(theta) * r
        }

        val fx = FloatArray(n)
        val fy = FloatArray(n)
        val idealLen = 115f
        val repulseStrength = 22000f
        val springStrength = 0.045f
        val gravity = 0.028f
        val iterations = when {
            n <= 180 -> 95
            n <= 500 -> 65
            n <= 2500 -> 42
            n <= 6000 -> 28
            else -> 20
        }
        val cellSize = 180f
        val invCellSize = 1f / cellSize
        val maxCellDistSq = cellSize * cellSize * 2.25f
        // Preallocated flat spatial hash table (zero per-iteration ArrayList / Long boxing allocations)
        var hashCap = 1024
        while (hashCap < n * 2) hashCap = hashCap shl 1
        val hashMask = hashCap - 1
        val bucketHead = IntArray(hashCap) { -1 }
        val nextNode = IntArray(n) { -1 }
        val cellXArr = IntArray(n)
        val cellYArr = IntArray(n)
        val invIterations = 1f / iterations.toFloat()

        for (iter in 0 until iterations) {
            fx.fill(0f)
            fy.fill(0f)
            val cooling = 1f - (iter * invIterations)
            val maxStep = (42f * cooling).coerceAtLeast(1.8f)

            if (n <= 220) {
                for (i in 0 until n) {
                    val xi = xs[i]
                    val yi = ys[i]
                    val ri = radii[i]
                    for (j in i + 1 until n) {
                        var dx = xi - xs[j]
                        var dy = yi - ys[j]
                        var distSq = dx * dx + dy * dy
                        if (distSq < 1f) {
                            dx = 1f
                            dy = 0.5f
                            distSq = 1.25f
                        }
                        val dist = sqrt(distSq)
                        val minSep = ri + radii[j] + 34f
                        val overlapBoost = if (dist < minSep) 2.2f else 1f
                        val scale = ((repulseStrength * overlapBoost) / (distSq + 60f)) / dist
                        val ux = dx * scale
                        val uy = dy * scale
                        fx[i] += ux
                        fy[i] += uy
                        fx[j] -= ux
                        fy[j] -= uy
                    }
                }
            } else {
                bucketHead.fill(-1)
                for (i in 0 until n) {
                    val cx = kotlin.math.floor(xs[i] * invCellSize).toInt()
                    val cy = kotlin.math.floor(ys[i] * invCellSize).toInt()
                    cellXArr[i] = cx
                    cellYArr[i] = cy
                    val h = ((cx * 73856093) xor (cy * 19349663)) and hashMask
                    nextNode[i] = bucketHead[h]
                    bucketHead[h] = i
                }
                for (i in 0 until n) {
                    val xi = xs[i]
                    val yi = ys[i]
                    val ri = radii[i]
                    val cx = cellXArr[i]
                    val cy = cellYArr[i]
                    for (ox in -1..1) {
                        val ncx = cx + ox
                        val hx = ncx * 73856093
                        for (oy in -1..1) {
                            val ncy = cy + oy
                            var j = bucketHead[(hx xor (ncy * 19349663)) and hashMask]
                            while (j != -1) {
                                if (j > i && cellXArr[j] == ncx && cellYArr[j] == ncy) {
                                    var dx = xi - xs[j]
                                    var dy = yi - ys[j]
                                    var distSq = dx * dx + dy * dy
                                    if (distSq < 1f) {
                                        dx = 1f
                                        dy = 0.5f
                                        distSq = 1.25f
                                    }
                                    if (distSq <= maxCellDistSq) {
                                        val dist = sqrt(distSq)
                                        val minSep = ri + radii[j] + 34f
                                        val overlapBoost = if (dist < minSep) 2.4f else 1f
                                        val scale = ((repulseStrength * overlapBoost) / (distSq + 80f)) / dist
                                        val ux = dx * scale
                                        val uy = dy * scale
                                        fx[i] += ux
                                        fy[i] += uy
                                        fx[j] -= ux
                                        fy[j] -= uy
                                    }
                                }
                                j = nextNode[j]
                            }
                        }
                    }
                }
            }

            for (u in 0 until n) {
                val xu = xs[u]
                val yu = ys[u]
                val neighbors = adj[u]
                for (k in neighbors.indices) {
                    val v = neighbors[k]
                    if (v <= u) continue
                    val dx = xs[v] - xu
                    val dy = ys[v] - yu
                    val dist = sqrt(dx * dx + dy * dy).coerceAtLeast(1f)
                    val scale = ((dist - idealLen) * springStrength) / dist
                    val ux = dx * scale
                    val uy = dy * scale
                    fx[u] += ux
                    fy[u] += uy
                    fx[v] -= ux
                    fy[v] -= uy
                }
            }

            for (i in 0 until n) {
                val hubPull = 1f + min(degrees[i], 12) * 0.08f
                val gPull = gravity * hubPull
                val fxi = fx[i] - xs[i] * gPull
                val fyi = fy[i] - ys[i] * gPull
                val magSq = fxi * fxi + fyi * fyi
                if (magSq > 0.000001f) {
                    val mag = sqrt(magSq)
                    val stepScale = min(mag, maxStep) / mag
                    xs[i] += fxi * stepScale
                    ys[i] += fyi * stepScale
                }
            }
        }
        recenter(n, xs, ys)
    }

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
