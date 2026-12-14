package com.amresalehin.emregallery.semantic

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

data class EmbeddingGraphNode(
    val uri: String,
    /** Normalized coordinates in [-1f, 1f]. */
    val x: Float,
    val y: Float,
    val z: Float,
    val clusterId: Int,
    val degree: Int
)

data class EmbeddingGraphEdge(
    val sourceUri: String,
    val targetUri: String,
    val similarity: Float
)

data class EmbeddingCluster(
    val id: Int,
    val memberUris: List<String>,
    val coverUri: String,
    val centerX: Float,
    val centerY: Float,
    val centerZ: Float,
    val colorIndex: Int
)

data class EmbeddingGraphSnapshot(
    val modelId: String,
    val nodes: List<EmbeddingGraphNode>,
    val edges: List<EmbeddingGraphEdge>,
    val clusters: List<EmbeddingCluster>,
    val signatureHash: String,
    val computedAtMillis: Long = System.currentTimeMillis()
)

data class ProjectedPoint3D(
    val screenX: Float,
    val screenY: Float,
    val depth: Float,
    val perspectiveScale: Float
)

/**
 * Pure-Kotlin high-dimensional image embedding projection & clustering engine.
 *
 * Pipeline (zero LLM / claim / evidence dependencies):
 * 1. Deterministic 3D PCA via deflated power iteration (works for 512-dim CLIP or 768-dim SigLIP 2).
 * 2. k-NN cosine similarity graph (exact for <= 2,500 images; multi-table random-hyperplane LSH above that).
 * 3. 3D UMAP-style force-directed refinement (k-NN attraction + grid-accelerated short-range repulsion).
 * 4. Weighted label propagation clustering with medoid cover selection.
 */
object EmbeddingGraphEngine {

    private const val EXACT_KNN_LIMIT = 2500
    private const val LSH_TABLES = 4
    private const val LSH_BITS = 8

    /** Deterministic content signature for cache invalidation. */
    fun computeSignature(modelId: String, uris: Collection<String>): String {
        val sorted = uris.sorted()
        var h1 = 1125899906842597L
        var h2 = -3750763034362895579L
        for (u in sorted) {
            for (ch in u) {
                h1 = h1 * 31L + ch.code
                h2 = (h2 xor ch.code.toLong()) * 1099511628211L
            }
            h1 = h1 * 31L + 7L
        }
        return "$modelId:${sorted.size}:${java.lang.Long.toHexString(h1)}:${java.lang.Long.toHexString(h2)}"
    }

    fun buildGraph(
        vectors: Map<String, FloatArray>,
        modelId: String,
        kNeighbors: Int = 6,
        minSimilarity: Float = 0.52f,
        exactKnnLimit: Int = EXACT_KNN_LIMIT
    ): EmbeddingGraphSnapshot {
        val validEntries = vectors.entries
            .asSequence()
            .filter { it.key.isNotBlank() && it.value.isNotEmpty() }
            .sortedBy { it.key }
            .toList()

        val signature = computeSignature(modelId, validEntries.map { it.key })
        if (validEntries.isEmpty()) {
            return EmbeddingGraphSnapshot(
                modelId = modelId,
                nodes = emptyList(),
                edges = emptyList(),
                clusters = emptyList(),
                signatureHash = signature
            )
        }

        val n = validEntries.size
        val dim = validEntries.first().value.size
        val uris = Array(n) { validEntries[it].key }
        val vecs = Array(n) { idx ->
            val raw = validEntries[idx].value
            if (raw.size == dim) raw else FloatArray(dim) { i -> if (i < raw.size) raw[i] else 0f }
        }

        if (n == 1) {
            val uri = uris[0]
            return EmbeddingGraphSnapshot(
                modelId = modelId,
                nodes = listOf(EmbeddingGraphNode(uri, 0f, 0f, 0f, clusterId = 0, degree = 0)),
                edges = emptyList(),
                clusters = listOf(
                    EmbeddingCluster(
                        id = 0,
                        memberUris = listOf(uri),
                        coverUri = uri,
                        centerX = 0f,
                        centerY = 0f,
                        centerZ = 0f,
                        colorIndex = 0
                    )
                ),
                signatureHash = signature
            )
        }

        // 1. Build k-NN cosine similarity graph
        val safeK = kNeighbors.coerceIn(1, min(12, n - 1))
        val neighborIdx = Array(n) { IntArray(0) }
        val neighborSim = Array(n) { FloatArray(0) }

        if (n <= exactKnnLimit) {
            computeExactKnn(vecs, safeK, minSimilarity, neighborIdx, neighborSim)
        } else {
            computeLshKnn(vecs, dim, safeK, minSimilarity, neighborIdx, neighborSim)
        }

        // Deduplicated undirected edge list + degree counts
        val edgeMap = LinkedHashMap<Long, Float>(n * safeK)
        val degrees = IntArray(n)
        for (i in 0 until n) {
            val nbrs = neighborIdx[i]
            val sims = neighborSim[i]
            for (m in nbrs.indices) {
                val j = nbrs[m]
                if (i == j) continue
                val a = min(i, j)
                val b = max(i, j)
                val key = (a.toLong() shl 32) or (b.toLong() and 0xffffffffL)
                val prev = edgeMap[key]
                if (prev == null || sims[m] > prev) {
                    edgeMap[key] = sims[m]
                }
            }
        }
        val edgeCount = edgeMap.size
        val edgeSrc = IntArray(edgeCount)
        val edgeDst = IntArray(edgeCount)
        val edgeSim = FloatArray(edgeCount)
        var ei = 0
        for ((key, sim) in edgeMap) {
            val a = (key ushr 32).toInt()
            val b = (key and 0xffffffffL).toInt()
            edgeSrc[ei] = a
            edgeDst[ei] = b
            edgeSim[ei] = sim
            degrees[a]++
            degrees[b]++
            ei++
        }

        // 2. Deterministic 3D PCA initialization
        val coordsX = FloatArray(n)
        val coordsY = FloatArray(n)
        val coordsZ = FloatArray(n)
        computePca3D(vecs, dim, coordsX, coordsY, coordsZ)
        normalizeCoords(coordsX, coordsY, coordsZ)

        // 3. 3D force-directed refinement to pull visual neighborhoods into crisp islands
        val iterations = when {
            n <= 600 -> 55
            n <= 2000 -> 40
            else -> 26
        }
        refineForceLayout3D(
            n = n,
            x = coordsX,
            y = coordsY,
            z = coordsZ,
            edgeSrc = edgeSrc,
            edgeDst = edgeDst,
            edgeSim = edgeSim,
            iterations = iterations
        )
        normalizeCoords(coordsX, coordsY, coordsZ)

        // 4. Weighted label propagation clustering on the k-NN graph
        val rawLabels = clusterLabelPropagation(
            n = n,
            edgeSrc = edgeSrc,
            edgeDst = edgeDst,
            edgeSim = edgeSim
        )

        // Group members by cluster label and sort clusters largest-first
        val grouped = LinkedHashMap<Int, MutableList<Int>>()
        for (i in 0 until n) {
            grouped.getOrPut(rawLabels[i]) { ArrayList() }.add(i)
        }
        val sortedGroups = grouped.values.sortedWith(
            compareByDescending<List<Int>> { it.size }.thenBy { it.first() }
        )

        val finalClusterId = IntArray(n)
        val clusters = ArrayList<EmbeddingCluster>(sortedGroups.size)
        for ((newCid, members) in sortedGroups.withIndex()) {
            var sumX = 0f
            var sumY = 0f
            var sumZ = 0f
            for (idx in members) {
                finalClusterId[idx] = newCid
                sumX += coordsX[idx]
                sumY += coordsY[idx]
                sumZ += coordsZ[idx]
            }
            val inv = 1f / members.size.toFloat()
            val coverIdx = pickClusterMedoid(members, vecs)
            clusters.add(
                EmbeddingCluster(
                    id = newCid,
                    memberUris = members.map { uris[it] },
                    coverUri = uris[coverIdx],
                    centerX = sumX * inv,
                    centerY = sumY * inv,
                    centerZ = sumZ * inv,
                    colorIndex = newCid % 10
                )
            )
        }

        val nodes = List(n) { i ->
            EmbeddingGraphNode(
                uri = uris[i],
                x = coordsX[i],
                y = coordsY[i],
                z = coordsZ[i],
                clusterId = finalClusterId[i],
                degree = degrees[i]
            )
        }

        val edges = List(edgeCount) { idx ->
            EmbeddingGraphEdge(
                sourceUri = uris[edgeSrc[idx]],
                targetUri = uris[edgeDst[idx]],
                similarity = edgeSim[idx]
            )
        }

        return EmbeddingGraphSnapshot(
            modelId = modelId,
            nodes = nodes,
            edges = edges,
            clusters = clusters,
            signatureHash = signature
        )
    }

    /**
     * Perspective projection of normalized 3D coordinates `[-1, 1]` onto a 2D canvas
     * given orbital camera rotation (`yawRad`, `pitchRad`) and zoom `scale`.
     */
    fun project3D(
        x: Float,
        y: Float,
        z: Float,
        yawRad: Float,
        pitchRad: Float,
        canvasWidth: Float,
        canvasHeight: Float,
        scale: Float,
        panX: Float = 0f,
        panY: Float = 0f
    ): ProjectedPoint3D {
        val cosY = cos(yawRad)
        val sinY = sin(yawRad)
        val cosP = cos(pitchRad)
        val sinP = sin(pitchRad)

        // Rotate around Y (yaw)
        val rx = x * cosY + z * sinY
        val rz1 = -x * sinY + z * cosY
        // Rotate around X (pitch)
        val ry = y * cosP - rz1 * sinP
        val rz = y * sinP + rz1 * cosP

        val cameraDist = 3.2f
        val depthClamped = (cameraDist - rz).coerceAtLeast(0.65f)
        val persp = cameraDist / depthClamped
        val baseSpan = min(canvasWidth, canvasHeight) * 0.36f * scale

        val sx = canvasWidth * 0.5f + rx * baseSpan * persp + panX
        val sy = canvasHeight * 0.5f + ry * baseSpan * persp + panY
        return ProjectedPoint3D(
            screenX = sx,
            screenY = sy,
            depth = rz,
            perspectiveScale = persp.coerceIn(0.45f, 1.85f)
        )
    }

    private fun computeExactKnn(
        vecs: Array<FloatArray>,
        k: Int,
        minSimilarity: Float,
        outIdx: Array<IntArray>,
        outSim: Array<FloatArray>
    ) {
        val n = vecs.size
        val topIdx = IntArray(k)
        val topSim = FloatArray(k)
        val fallbackMin = min(minSimilarity, 0.35f)

        for (i in 0 until n) {
            val vi = vecs[i]
            var count = 0
            var bestFallbackIdx = -1
            var bestFallbackSim = Float.NEGATIVE_INFINITY

            for (j in 0 until n) {
                if (i == j) continue
                val sim = SemanticVectorMath.dotProduct(vi, vecs[j])
                if (sim > bestFallbackSim) {
                    bestFallbackSim = sim
                    bestFallbackIdx = j
                }
                if (sim < minSimilarity) continue

                if (count < k) {
                    var pos = count
                    while (pos > 0 && topSim[pos - 1] < sim) {
                        topSim[pos] = topSim[pos - 1]
                        topIdx[pos] = topIdx[pos - 1]
                        pos--
                    }
                    topSim[pos] = sim
                    topIdx[pos] = j
                    count++
                } else if (sim > topSim[k - 1]) {
                    var pos = k - 1
                    while (pos > 0 && topSim[pos - 1] < sim) {
                        topSim[pos] = topSim[pos - 1]
                        topIdx[pos] = topIdx[pos - 1]
                        pos--
                    }
                    topSim[pos] = sim
                    topIdx[pos] = j
                }
            }

            if (count == 0 && bestFallbackIdx >= 0 && bestFallbackSim >= fallbackMin) {
                outIdx[i] = intArrayOf(bestFallbackIdx)
                outSim[i] = floatArrayOf(bestFallbackSim)
            } else {
                outIdx[i] = topIdx.copyOf(count)
                outSim[i] = topSim.copyOf(count)
            }
        }
    }

    /**
     * Multi-table random-hyperplane LSH k-NN for large galleries (> 2,500 images).
     * Keeps candidate comparisons per item bounded while finding visual neighborhoods accurately.
     */
    private fun computeLshKnn(
        vecs: Array<FloatArray>,
        dim: Int,
        k: Int,
        minSimilarity: Float,
        outIdx: Array<IntArray>,
        outSim: Array<FloatArray>
    ) {
        val n = vecs.size
        val rng = DeterministicRng(0x5EED1234L)
        val numBuckets = 1 shl LSH_BITS
        val tables = Array(LSH_TABLES) { Array<MutableList<Int>?>(numBuckets) { null } }
        val hashes = Array(LSH_TABLES) { IntArray(n) }

        for (t in 0 until LSH_TABLES) {
            val planes = Array(LSH_BITS) {
                FloatArray(dim) { rng.nextGaussian() }
            }
            for (i in 0 until n) {
                val v = vecs[i]
                var code = 0
                for (b in 0 until LSH_BITS) {
                    if (SemanticVectorMath.dotProduct(v, planes[b]) >= 0f) {
                        code = code or (1 shl b)
                    }
                }
                hashes[t][i] = code
                val bucket = tables[t][code] ?: ArrayList<Int>().also { tables[t][code] = it }
                bucket.add(i)
            }
        }

        val visitedStamp = IntArray(n)
        var stamp = 0
        val topIdx = IntArray(k)
        val topSim = FloatArray(k)
        val fallbackMin = min(minSimilarity, 0.35f)

        for (i in 0 until n) {
            stamp++
            visitedStamp[i] = stamp
            val vi = vecs[i]
            var count = 0
            var bestFallbackIdx = -1
            var bestFallbackSim = Float.NEGATIVE_INFINITY
            var candidatesChecked = 0
            val maxCandidates = 320

            for (t in 0 until LSH_TABLES) {
                if (candidatesChecked >= maxCandidates) break
                val code = hashes[t][i]
                // Probe exact bucket plus 1-bit flips if bucket is small
                val primaryBucket = tables[t][code]
                if (primaryBucket != null) {
                    for (j in primaryBucket) {
                        if (visitedStamp[j] == stamp) continue
                        visitedStamp[j] = stamp
                        candidatesChecked++
                        val sim = SemanticVectorMath.dotProduct(vi, vecs[j])
                        if (sim > bestFallbackSim) {
                            bestFallbackSim = sim
                            bestFallbackIdx = j
                        }
                        if (sim >= minSimilarity) {
                            count = insertTopK(j, sim, topIdx, topSim, count, k)
                        }
                        if (candidatesChecked >= maxCandidates) break
                    }
                }
                if (candidatesChecked < 64) {
                    for (b in 0 until LSH_BITS) {
                        val flipped = tables[t][code xor (1 shl b)] ?: continue
                        for (j in flipped) {
                            if (visitedStamp[j] == stamp) continue
                            visitedStamp[j] = stamp
                            candidatesChecked++
                            val sim = SemanticVectorMath.dotProduct(vi, vecs[j])
                            if (sim > bestFallbackSim) {
                                bestFallbackSim = sim
                                bestFallbackIdx = j
                            }
                            if (sim >= minSimilarity) {
                                count = insertTopK(j, sim, topIdx, topSim, count, k)
                            }
                            if (candidatesChecked >= maxCandidates) break
                        }
                        if (candidatesChecked >= maxCandidates) break
                    }
                }
            }

            if (count == 0 && bestFallbackIdx >= 0 && bestFallbackSim >= fallbackMin) {
                outIdx[i] = intArrayOf(bestFallbackIdx)
                outSim[i] = floatArrayOf(bestFallbackSim)
            } else {
                outIdx[i] = topIdx.copyOf(count)
                outSim[i] = topSim.copyOf(count)
            }
        }
    }

    private fun insertTopK(
        candidate: Int,
        sim: Float,
        topIdx: IntArray,
        topSim: FloatArray,
        currentCount: Int,
        k: Int
    ): Int {
        if (currentCount < k) {
            var pos = currentCount
            while (pos > 0 && topSim[pos - 1] < sim) {
                topSim[pos] = topSim[pos - 1]
                topIdx[pos] = topIdx[pos - 1]
                pos--
            }
            topSim[pos] = sim
            topIdx[pos] = candidate
            return currentCount + 1
        }
        if (sim > topSim[k - 1]) {
            var pos = k - 1
            while (pos > 0 && topSim[pos - 1] < sim) {
                topSim[pos] = topSim[pos - 1]
                topIdx[pos] = topIdx[pos - 1]
                pos--
            }
            topSim[pos] = sim
            topIdx[pos] = candidate
        }
        return currentCount
    }

    /**
     * Computes top 3 principal components via deflated power iteration without forming
     * a `dim x dim` covariance matrix (runs in `O(n * dim)` per iteration).
     */
    private fun computePca3D(
        vecs: Array<FloatArray>,
        dim: Int,
        outX: FloatArray,
        outY: FloatArray,
        outZ: FloatArray
    ) {
        val n = vecs.size
        val mean = FloatArray(dim)
        for (i in 0 until n) {
            val v = vecs[i]
            for (d in 0 until dim) {
                mean[d] += v[d]
            }
        }
        val invN = 1f / n.toFloat()
        for (d in 0 until dim) {
            mean[d] *= invN
        }

        // Centered copy (lightweight: for 3,000 x 768 floats that's ~9 MB transient)
        val centered = Array(n) { i ->
            val v = vecs[i]
            FloatArray(dim) { d -> v[d] - mean[d] }
        }

        val components = Array(3) { FloatArray(dim) }
        val rng = DeterministicRng(0xCAFEBABEL)
        val scores = FloatArray(n)
        val nextW = FloatArray(dim)

        for (c in 0 until 3) {
            val w = FloatArray(dim) { rng.nextGaussian() }
            normalizeInPlace(w)

            repeat(18) {
                // scores = X * w
                for (i in 0 until n) {
                    scores[i] = SemanticVectorMath.dotProduct(centered[i], w)
                }
                // nextW = X^T * scores
                nextW.fill(0f)
                for (i in 0 until n) {
                    val s = scores[i]
                    if (s == 0f) continue
                    val row = centered[i]
                    for (d in 0 until dim) {
                        nextW[d] += row[d] * s
                    }
                }
                // Gram-Schmidt orthogonalization against previous components
                for (prev in 0 until c) {
                    val dot = SemanticVectorMath.dotProduct(nextW, components[prev])
                    val p = components[prev]
                    for (d in 0 until dim) {
                        nextW[d] -= dot * p[d]
                    }
                }
                val norm = normalizeInPlace(nextW)
                if (norm <= 1e-8f) {
                    // Degenerate axis (e.g. n < 3); assign deterministic fallback basis
                    nextW.fill(0f)
                    nextW[c % dim] = 1f
                }
                System.arraycopy(nextW, 0, w, 0, dim)
            }

            // Deterministic sign convention so layout never flips arbitrarily
            var maxAbsIdx = 0
            var maxAbsVal = 0f
            for (d in 0 until dim) {
                val a = abs(w[d])
                if (a > maxAbsVal) {
                    maxAbsVal = a
                    maxAbsIdx = d
                }
            }
            if (w[maxAbsIdx] < 0f) {
                for (d in 0 until dim) w[d] = -w[d]
            }
            components[c] = w

            // Project and deflate centered matrix
            for (i in 0 until n) {
                val proj = SemanticVectorMath.dotProduct(centered[i], w)
                when (c) {
                    0 -> outX[i] = proj
                    1 -> outY[i] = proj
                    else -> outZ[i] = proj
                }
                val row = centered[i]
                for (d in 0 until dim) {
                    row[d] -= proj * w[d]
                }
            }
        }
    }

    private fun normalizeInPlace(v: FloatArray): Float {
        var sumSq = 0.0
        for (x in v) sumSq += x.toDouble() * x.toDouble()
        val norm = sqrt(sumSq).toFloat()
        if (norm > 1e-10f && norm.isFinite()) {
            val inv = 1f / norm
            for (i in v.indices) v[i] *= inv
        }
        return norm
    }

    /**
     * 3D UMAP-inspired attraction/repulsion refinement using spatial grid hashing
     * for short-range repulsion so even multi-thousand-photo galleries finish quickly.
     */
    private fun refineForceLayout3D(
        n: Int,
        x: FloatArray,
        y: FloatArray,
        z: FloatArray,
        edgeSrc: IntArray,
        edgeDst: IntArray,
        edgeSim: FloatArray,
        iterations: Int
    ) {
        if (n < 2) return
        val fx = FloatArray(n)
        val fy = FloatArray(n)
        val fz = FloatArray(n)

        val idealDist = (1.65f / sqrt(n.toFloat().coerceAtLeast(4f))).coerceIn(0.055f, 0.32f)
        val repulseCutoff = idealDist * 3.2f
        val repulseCutoffSq = repulseCutoff * repulseCutoff
        val cellSize = repulseCutoff.coerceAtLeast(0.08f)
        val invCell = 1f / cellSize

        val useGrid = n > 280
        val grid = if (useGrid) HashMap<Long, MutableList<Int>>(n * 2) else null

        for (iter in 0 until iterations) {
            val progress = iter.toFloat() / iterations.toFloat()
            val step = (1f - progress * 0.82f) * 0.14f
            fx.fill(0f)
            fy.fill(0f)
            fz.fill(0f)

            // 1. Repulsion (all-pairs for small N, 3D spatial grid for larger N)
            if (!useGrid) {
                for (i in 0 until n) {
                    val xi = x[i]
                    val yi = y[i]
                    val zi = z[i]
                    for (j in i + 1 until n) {
                        var dx = xi - x[j]
                        var dy = yi - y[j]
                        var dz = zi - z[j]
                        val distSq = dx * dx + dy * dy + dz * dz
                        if (distSq > repulseCutoffSq) continue
                        if (distSq < 1e-6f) {
                            dx = if ((i + j) % 2 == 0) 0.01f else -0.01f
                            dy = if ((i * 3 + j) % 2 == 0) 0.008f else -0.008f
                            dz = 0.005f
                        }
                        val safeDistSq = max(distSq, 0.0004f)
                        val dist = sqrt(safeDistSq)
                        val rep = (idealDist * idealDist) / (safeDistSq + 0.004f)
                        val ux = (dx / dist) * rep * 0.16f
                        val uy = (dy / dist) * rep * 0.16f
                        val uz = (dz / dist) * rep * 0.16f
                        fx[i] += ux; fy[i] += uy; fz[i] += uz
                        fx[j] -= ux; fy[j] -= uy; fz[j] -= uz
                    }
                }
            } else {
                val map = grid!!
                map.clear()
                for (i in 0 until n) {
                    val cx = floor(x[i] * invCell).toInt()
                    val cy = floor(y[i] * invCell).toInt()
                    val cz = floor(z[i] * invCell).toInt()
                    val key = packCell3D(cx, cy, cz)
                    map.getOrPut(key) { ArrayList(6) }.add(i)
                }
                for (i in 0 until n) {
                    val xi = x[i]
                    val yi = y[i]
                    val zi = z[i]
                    val cx = floor(xi * invCell).toInt()
                    val cy = floor(yi * invCell).toInt()
                    val cz = floor(zi * invCell).toInt()
                    for (ox in -1..1) {
                        for (oy in -1..1) {
                            for (oz in -1..1) {
                                val bucket = map[packCell3D(cx + ox, cy + oy, cz + oz)] ?: continue
                                for (j in bucket) {
                                    if (j <= i) continue
                                    var dx = xi - x[j]
                                    var dy = yi - y[j]
                                    var dz = zi - z[j]
                                    val distSq = dx * dx + dy * dy + dz * dz
                                    if (distSq > repulseCutoffSq) continue
                                    if (distSq < 1e-6f) {
                                        dx = if ((i + j) % 2 == 0) 0.01f else -0.01f
                                        dy = if ((i * 3 + j) % 2 == 0) 0.008f else -0.008f
                                        dz = 0.005f
                                    }
                                    val safeDistSq = max(distSq, 0.0004f)
                                    val dist = sqrt(safeDistSq)
                                    val rep = (idealDist * idealDist) / (safeDistSq + 0.004f)
                                    val ux = (dx / dist) * rep * 0.16f
                                    val uy = (dy / dist) * rep * 0.16f
                                    val uz = (dz / dist) * rep * 0.16f
                                    fx[i] += ux; fy[i] += uy; fz[i] += uz
                                    fx[j] -= ux; fy[j] -= uy; fz[j] -= uz
                                }
                            }
                        }
                    }
                }
            }

            // 2. Attraction along k-NN cosine similarity edges
            for (e in edgeSrc.indices) {
                val u = edgeSrc[e]
                val v = edgeDst[e]
                val sim = edgeSim[e].coerceIn(0.2f, 1f)
                val dx = x[v] - x[u]
                val dy = y[v] - y[u]
                val dz = z[v] - z[u]
                val dist = sqrt(dx * dx + dy * dy + dz * dz + 1e-6f)
                // Higher similarity -> tighter spring
                val targetDist = idealDist * (1.35f - 0.85f * sim)
                val pull = (dist - targetDist) * sim * 0.58f
                val ax = (dx / dist) * pull
                val ay = (dy / dist) * pull
                val az = (dz / dist) * pull
                fx[u] += ax; fy[u] += ay; fz[u] += az
                fx[v] -= ax; fy[v] -= ay; fz[v] -= az
            }

            // 3. Gentle gravity toward origin + clamped position update
            val maxMove = step * 1.8f
            for (i in 0 until n) {
                val gx = fx[i] - x[i] * 0.025f
                val gy = fy[i] - y[i] * 0.025f
                val gz = fz[i] - z[i] * 0.025f
                val mag = sqrt(gx * gx + gy * gy + gz * gz)
                if (mag > 1e-6f) {
                    val move = min(mag * step, maxMove)
                    val s = move / mag
                    x[i] += gx * s
                    y[i] += gy * s
                    z[i] += gz * s
                }
            }
        }
    }

    private fun packCell3D(cx: Int, cy: Int, cz: Int): Long {
        val bx = (cx + 524288).toLong() and 0xFFFFFL
        val by = (cy + 524288).toLong() and 0xFFFFFL
        val bz = (cz + 524288).toLong() and 0xFFFFFL
        return (bx shl 40) or (by shl 20) or bz
    }

    private fun normalizeCoords(x: FloatArray, y: FloatArray, z: FloatArray) {
        val n = x.size
        if (n == 0) return
        var minX = Float.POSITIVE_INFINITY; var maxX = Float.NEGATIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY; var maxY = Float.NEGATIVE_INFINITY
        var minZ = Float.POSITIVE_INFINITY; var maxZ = Float.NEGATIVE_INFINITY
        for (i in 0 until n) {
            if (!x[i].isFinite()) x[i] = 0f
            if (!y[i].isFinite()) y[i] = 0f
            if (!z[i].isFinite()) z[i] = 0f
            if (x[i] < minX) minX = x[i]; if (x[i] > maxX) maxX = x[i]
            if (y[i] < minY) minY = y[i]; if (y[i] > maxY) maxY = y[i]
            if (z[i] < minZ) minZ = z[i]; if (z[i] > maxZ) maxZ = z[i]
        }
        val midX = (minX + maxX) * 0.5f
        val midY = (minY + maxY) * 0.5f
        val midZ = (minZ + maxZ) * 0.5f
        val halfSpan = maxOf(
            (maxX - minX) * 0.5f,
            (maxY - minY) * 0.5f,
            (maxZ - minZ) * 0.5f,
            1e-5f
        )
        val inv = 1f / halfSpan
        for (i in 0 until n) {
            x[i] = ((x[i] - midX) * inv).coerceIn(-1f, 1f)
            y[i] = ((y[i] - midY) * inv).coerceIn(-1f, 1f)
            z[i] = ((z[i] - midZ) * inv).coerceIn(-1f, 1f)
        }
    }

    /**
     * Deterministic weighted label propagation on the cosine-similarity k-NN graph.
     * Naturally discovers visual clusters without specifying a fixed K.
     */
    private fun clusterLabelPropagation(
        n: Int,
        edgeSrc: IntArray,
        edgeDst: IntArray,
        edgeSim: FloatArray
    ): IntArray {
        val labels = IntArray(n) { it }
        if (edgeSrc.isEmpty()) return labels

        val adjIdx = Array(n) { ArrayList<Int>(6) }
        val adjW = Array(n) { ArrayList<Float>(6) }
        for (e in edgeSrc.indices) {
            val u = edgeSrc[e]
            val v = edgeDst[e]
            val w = edgeSim[e] * edgeSim[e] // Sharpen weight toward high-similarity pairs
            adjIdx[u].add(v); adjW[u].add(w)
            adjIdx[v].add(u); adjW[v].add(w)
        }

        // Deterministic traversal order shuffled once to avoid directional bias
        val order = IntArray(n) { it }
        val rng = DeterministicRng(0x42C1057EL)
        for (i in n - 1 downTo 1) {
            val j = rng.nextInt(i + 1)
            val tmp = order[i]; order[i] = order[j]; order[j] = tmp
        }

        val scoreMap = HashMap<Int, Float>(16)
        repeat(18) {
            var changed = false
            for (u in order) {
                val nbrs = adjIdx[u]
                if (nbrs.isEmpty()) continue
                val weights = adjW[u]
                scoreMap.clear()
                for (m in nbrs.indices) {
                    val lbl = labels[nbrs[m]]
                    scoreMap[lbl] = (scoreMap[lbl] ?: 0f) + weights[m]
                }
                var bestLabel = labels[u]
                var bestScore = -1f
                for ((lbl, sc) in scoreMap) {
                    if (sc > bestScore + 1e-6f || (abs(sc - bestScore) <= 1e-6f && lbl < bestLabel)) {
                        bestScore = sc
                        bestLabel = lbl
                    }
                }
                if (bestLabel != labels[u]) {
                    labels[u] = bestLabel
                    changed = true
                }
            }
            if (!changed) return labels
        }
        return labels
    }

    private fun pickClusterMedoid(members: List<Int>, vecs: Array<FloatArray>): Int {
        if (members.size <= 2) return members.first()
        val sample = if (members.size <= 48) {
            members
        } else {
            val step = members.size.toFloat() / 48f
            List(48) { i -> members[(i * step).toInt().coerceIn(0, members.lastIndex)] }
        }
        // Compute mean centroid of sample, then pick member closest to centroid
        val dim = vecs[sample.first()].size
        val centroid = FloatArray(dim)
        for (idx in sample) {
            val v = vecs[idx]
            for (d in 0 until dim) centroid[d] += v[d]
        }
        val normCentroid = SemanticVectorMath.l2Normalize(centroid)
        var bestIdx = sample.first()
        var bestSim = Float.NEGATIVE_INFINITY
        for (idx in sample) {
            val sim = SemanticVectorMath.dotProduct(vecs[idx], normCentroid)
            if (sim > bestSim) {
                bestSim = sim
                bestIdx = idx
            }
        }
        return bestIdx
    }

    /** Fast deterministic PRNG (xorshift64*) so graph layouts are 100% reproducible. */
    private class DeterministicRng(seed: Long) {
        private var state: Long = if (seed == 0L) 0x9E3779B97F4A7C15UL.toLong() else seed

        fun nextLong(): Long {
            var x = state
            x = x xor (x ushr 12)
            x = x xor (x shl 25)
            x = x xor (x ushr 27)
            state = x
            return x * 0x2545F4914F6CDD1DL
        }

        fun nextInt(bound: Int): Int {
            if (bound <= 1) return 0
            val v = (nextLong() ushr 1) % bound.toLong()
            return v.toInt()
        }

        fun nextFloat(): Float {
            return ((nextLong() ushr 40).toInt() and 0xFFFFFF) / 16777216f
        }

        fun nextGaussian(): Float {
            // Irwin-Hall approximation (sum of 6 uniforms - 3): fast, zero log/trig NaN risk
            var s = 0f
            repeat(6) { s += nextFloat() }
            return s - 3f
        }
    }
}
