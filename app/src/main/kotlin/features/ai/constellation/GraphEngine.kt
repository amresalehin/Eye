package com.amresalehin.emregallery.ai.constellation

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import com.amresalehin.emregallery.ai.embeddings.*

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
    /** Positive camera-space forward distance (smaller = closer; <= INTERIOR_NEAR_PLANE = behind camera). */
    val depth: Float,
    val perspectiveScale: Float,
    val visible: Boolean = true
)

/**
 * Pure-Kotlin high-dimensional image embedding projection & clustering engine built to
 * scale smoothly from small galleries to 50,000-200,000+ photos on mobile hardware.
 *
 * - **<= 2,500 photos**: Exact Int8 k-NN cosine graph + zero-copy 3D PCA + 3D force-directed
 *   refinement + weighted label propagation clustering.
 * - **> 2,500 photos (Hierarchical 50k+ path)**: Zero-copy subsampled 3D PCA (<= 1,600 sample) +
 *   mini-batch spherical k-means coarse clustering (up to 220 visual clusters) + centroid-level
 *   3D force-directed layout + local intra-cluster neighborhood placement & bounded edges.
 */
object EmbeddingGraphEngine {

    private const val EXACT_PIPELINE_LIMIT = 2500
    private const val PCA_SAMPLE_LIMIT = 1600
    private const val KMEANS_SEED_SAMPLE = 2000
    private const val KMEANS_BATCH_SIZE = 1024
    private const val MAX_HIERARCHICAL_EDGES = 24000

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
        return "v2:$modelId:${sorted.size}:${java.lang.Long.toHexString(h1)}:${java.lang.Long.toHexString(h2)}"
    }

    /**
     * Filters a canonical [EmbeddingGraphSnapshot] to only the currently visible gallery URIs
     * without recomputing PCA, k-NN, force layout, or clustering.
     */
    fun filterSnapshotToUris(
        snapshot: EmbeddingGraphSnapshot,
        visibleUris: Set<String>
    ): EmbeddingGraphSnapshot {
        if (snapshot.nodes.isEmpty()) return snapshot
        if (visibleUris.isEmpty()) {
            return snapshot.copy(
                nodes = emptyList(),
                edges = emptyList(),
                clusters = emptyList()
            )
        }
        val filteredNodes = snapshot.nodes.filter { it.uri in visibleUris }
        if (filteredNodes.size == snapshot.nodes.size) return snapshot
        if (filteredNodes.isEmpty()) {
            return snapshot.copy(
                nodes = emptyList(),
                edges = emptyList(),
                clusters = emptyList()
            )
        }
        val filteredEdges = snapshot.edges.filter {
            it.sourceUri in visibleUris && it.targetUri in visibleUris
        }
        val degreeByUri = HashMap<String, Int>(filteredNodes.size * 2)
        for (edge in filteredEdges) {
            degreeByUri[edge.sourceUri] = (degreeByUri[edge.sourceUri] ?: 0) + 1
            degreeByUri[edge.targetUri] = (degreeByUri[edge.targetUri] ?: 0) + 1
        }
        val updatedNodes = filteredNodes.map { node ->
            val newDegree = degreeByUri[node.uri] ?: 0
            if (newDegree == node.degree) node else node.copy(degree = newDegree)
        }
        val nodeByUri = HashMap<String, EmbeddingGraphNode>(updatedNodes.size * 2)
        for (node in updatedNodes) nodeByUri[node.uri] = node

        val filteredClusters = ArrayList<EmbeddingCluster>(snapshot.clusters.size)
        for (cluster in snapshot.clusters) {
            val members = cluster.memberUris.filter { it in visibleUris }
            if (members.isEmpty()) continue
            val cover = if (cluster.coverUri in visibleUris) cluster.coverUri else members.first()
            var sx = 0f
            var sy = 0f
            var sz = 0f
            var count = 0
            for (uri in members) {
                val n = nodeByUri[uri] ?: continue
                sx += n.x
                sy += n.y
                sz += n.z
                count++
            }
            val cx = if (count > 0) sx / count else cluster.centerX
            val cy = if (count > 0) sy / count else cluster.centerY
            val cz = if (count > 0) sz / count else cluster.centerZ
            filteredClusters.add(
                cluster.copy(
                    memberUris = members,
                    coverUri = cover,
                    centerX = cx,
                    centerY = cy,
                    centerZ = cz
                )
            )
        }
        return snapshot.copy(
            nodes = updatedNodes,
            edges = filteredEdges,
            clusters = filteredClusters
        )
    }

    /**
     * Fast incremental pruning for minor deletions: if no new embeddings were added
     * (`currentValidUris` is a strict subset of `cached.nodes`) and at least [minRetainedRatio]
     * of nodes remain, prunes removed nodes/edges/clusters in O(N) without a full rebuild.
     */
    fun tryPruneCachedSnapshot(
        cached: EmbeddingGraphSnapshot,
        currentValidUris: Set<String>,
        targetSignature: String,
        minRetainedRatio: Float = 0.90f,
        minBaseNodes: Int = 10
    ): EmbeddingGraphSnapshot? {
        val baseCount = cached.nodes.size
        if (baseCount < minBaseNodes || currentValidUris.isEmpty()) return null
        if (currentValidUris.size >= baseCount) return null
        val minAllowed = (baseCount * minRetainedRatio).toInt()
        if (currentValidUris.size < minAllowed) return null

        val cachedUris = HashSet<String>(baseCount * 2)
        for (node in cached.nodes) cachedUris.add(node.uri)
        for (uri in currentValidUris) {
            if (uri !in cachedUris) return null
        }

        return filterSnapshotToUris(cached, currentValidUris).copy(
            signatureHash = targetSignature,
            computedAtMillis = System.currentTimeMillis()
        )
    }

    /** Convenience entry point for Float32 vectors (used by tests and callers with FloatArrays). */
    fun buildGraph(
        vectors: Map<String, FloatArray>,
        modelId: String,
        kNeighbors: Int = 6,
        minSimilarity: Float = 0.52f,
        exactKnnLimit: Int = EXACT_PIPELINE_LIMIT
    ): EmbeddingGraphSnapshot {
        val quantized = HashMap<String, QuantizedVector>(vectors.size)
        for ((uri, vec) in vectors) {
            if (uri.isNotBlank() && vec.isNotEmpty()) {
                quantized[uri] = SemanticVectorMath.quantizeInt8(SemanticVectorMath.l2Normalize(vec))
            }
        }
        return buildGraphQuantized(
            vectors = quantized,
            modelId = modelId,
            kNeighbors = kNeighbors,
            minSimilarity = minSimilarity,
            exactPipelineLimit = exactKnnLimit
        )
    }

    /**
     * Selects a single consistent vector dimension (modal dimension, breaking ties deterministically
     * toward the larger dimension) so mixed-dimension caches can never cause out-of-bounds access.
     */
    internal fun selectConsistentDimension(dims: Sequence<Int>): Int {
        val counts = HashMap<Int, Int>()
        for (d in dims) {
            if (d > 0) {
                counts[d] = (counts[d] ?: 0) + 1
            }
        }
        if (counts.isEmpty()) return 0
        var bestDim = 0
        var bestCount = -1
        for ((d, c) in counts) {
            if (c > bestCount || (c == bestCount && d > bestDim)) {
                bestDim = d
                bestCount = c
            }
        }
        return bestDim
    }

    /**
     * Primary memory-safe entry point operating directly on compact Int8 [QuantizedVector]s
     * (4x lower RAM than Float32, zero full-matrix copies).
     */
    fun buildGraphQuantized(
        vectors: Map<String, QuantizedVector>,
        modelId: String,
        kNeighbors: Int = 6,
        minSimilarity: Float = 0.52f,
        exactPipelineLimit: Int = EXACT_PIPELINE_LIMIT
    ): EmbeddingGraphSnapshot {
        val nonEmptyEntries = vectors.entries
            .asSequence()
            .filter { it.key.isNotBlank() && it.value.dim > 0 }
            .sortedBy { it.key }
            .toList()
        val expectedDim = selectConsistentDimension(nonEmptyEntries.asSequence().map { it.value.dim })
        val validEntries = if (expectedDim > 0) {
            nonEmptyEntries.filter { it.value.dim == expectedDim }
        } else {
            emptyList()
        }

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
        val dim = validEntries.first().value.dim
        val uris = Array(n) { validEntries[it].key }
        val vecs = Array(n) { validEntries[it].value }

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

        return if (n <= exactPipelineLimit) {
            buildExactSmallMediumGraph(uris, vecs, dim, modelId, signature, kNeighbors, minSimilarity)
        } else {
            buildHierarchicalLargeGraph(uris, vecs, dim, modelId, signature, minSimilarity)
        }
    }

    /**
     * Exact k-NN + 3D PCA + 3D force-directed + label propagation pipeline for <= 2,500 photos.
     */
    private fun buildExactSmallMediumGraph(
        uris: Array<String>,
        vecs: Array<QuantizedVector>,
        dim: Int,
        modelId: String,
        signature: String,
        kNeighbors: Int,
        minSimilarity: Float
    ): EmbeddingGraphSnapshot {
        val n = uris.size
        val safeK = kNeighbors.coerceIn(1, min(12, n - 1))
        val neighborIdx = Array(n) { IntArray(0) }
        val neighborSim = Array(n) { FloatArray(0) }
        computeExactKnnQuantized(vecs, safeK, minSimilarity, neighborIdx, neighborSim)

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

        val coordsX = FloatArray(n)
        val coordsY = FloatArray(n)
        val coordsZ = FloatArray(n)
        computeSubsampledPca3D(vecs, dim, coordsX, coordsY, coordsZ)
        normalizeCoords(coordsX, coordsY, coordsZ)

        val iterations = if (n <= 600) 55 else 38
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
        separateNearDuplicates3D(coordsX, coordsY, coordsZ)
        normalizeCoords(coordsX, coordsY, coordsZ)

        val rawLabels = clusterLabelPropagation(n, edgeSrc, edgeDst, edgeSim)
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
            var sumX = 0f; var sumY = 0f; var sumZ = 0f
            for (idx in members) {
                finalClusterId[idx] = newCid
                sumX += coordsX[idx]; sumY += coordsY[idx]; sumZ += coordsZ[idx]
            }
            val inv = 1f / members.size.toFloat()
            val coverIdx = pickClusterMedoidQuantized(members, vecs, dim)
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
            EmbeddingGraphNode(uris[i], coordsX[i], coordsY[i], coordsZ[i], finalClusterId[i], degrees[i])
        }
        val edges = List(edgeCount) { idx ->
            EmbeddingGraphEdge(uris[edgeSrc[idx]], uris[edgeDst[idx]], edgeSim[idx])
        }
        return EmbeddingGraphSnapshot(modelId, nodes, edges, clusters, signature)
    }

    /**
     * Hierarchical 50k-200k+ pipeline:
     * 1. Zero-copy subsampled 3D PCA (O(N * dim), < 5 MB transient RAM).
     * 2. Mini-batch spherical k-means into K <= 220 coarse visual clusters.
     * 3. 3D force-directed layout on the K cluster centroids (< 15 ms).
     * 4. Local PCA placement of each photo inside its cluster island + bounded similarity edges.
     */
    private fun buildHierarchicalLargeGraph(
        uris: Array<String>,
        vecs: Array<QuantizedVector>,
        dim: Int,
        modelId: String,
        signature: String,
        minSimilarity: Float
    ): EmbeddingGraphSnapshot {
        val n = uris.size
        val targetK = (1.6f * sqrt(n.toFloat())).toInt().coerceIn(24, 220).coerceAtMost(n)

        // 1. Zero-copy subsampled 3D PCA across all N vectors
        val pcaX = FloatArray(n)
        val pcaY = FloatArray(n)
        val pcaZ = FloatArray(n)
        computeSubsampledPca3D(vecs, dim, pcaX, pcaY, pcaZ)
        normalizeCoords(pcaX, pcaY, pcaZ)

        // 2. Mini-batch spherical k-means on Int8 vectors
        val (centroids, assignments) = runMiniBatchSphericalKMeans(vecs, dim, targetK)

        // Group members by cluster and discard empty centroids
        val groupedRaw = Array(centroids.size) { ArrayList<Int>() }
        for (i in 0 until n) {
            groupedRaw[assignments[i]].add(i)
        }
        val nonEmpty = ArrayList<Pair<FloatArray, ArrayList<Int>>>(centroids.size)
        for (c in centroids.indices) {
            if (groupedRaw[c].isNotEmpty()) {
                nonEmpty.add(centroids[c] to groupedRaw[c])
            }
        }
        nonEmpty.sortWith(compareByDescending<Pair<FloatArray, ArrayList<Int>>> { it.second.size }.thenBy { it.second.first() })

        val k = nonEmpty.size
        val activeCentroids = Array(k) { SemanticVectorMath.quantizeInt8(nonEmpty[it].first) }
        val clusterMembers = Array(k) { nonEmpty[it].second }
        val finalClusterId = IntArray(n)
        for (c in 0 until k) {
            for (idx in clusterMembers[c]) finalClusterId[idx] = c
        }

        // 3. Layout the K cluster centroids in 3D via k-NN + force refinement (< 15 ms)
        val cX = FloatArray(k)
        val cY = FloatArray(k)
        val cZ = FloatArray(k)
        for (c in 0 until k) {
            val members = clusterMembers[c]
            var sx = 0f; var sy = 0f; var sz = 0f
            for (idx in members) {
                sx += pcaX[idx]; sy += pcaY[idx]; sz += pcaZ[idx]
            }
            val inv = 1f / members.size.toFloat()
            cX[c] = sx * inv; cY[c] = sy * inv; cZ[c] = sz * inv
        }
        normalizeCoords(cX, cY, cZ)

        val cNeighborIdx = Array(k) { IntArray(0) }
        val cNeighborSim = Array(k) { FloatArray(0) }
        val ck = min(5, max(1, k - 1))
        computeExactKnnQuantized(activeCentroids, ck, min(minSimilarity, 0.42f), cNeighborIdx, cNeighborSim)

        val cEdgeMap = LinkedHashMap<Long, Float>(k * ck)
        for (i in 0 until k) {
            for (m in cNeighborIdx[i].indices) {
                val j = cNeighborIdx[i][m]
                if (i == j) continue
                val a = min(i, j); val b = max(i, j)
                val key = (a.toLong() shl 32) or (b.toLong() and 0xffffffffL)
                val prev = cEdgeMap[key]
                if (prev == null || cNeighborSim[i][m] > prev) cEdgeMap[key] = cNeighborSim[i][m]
            }
        }
        val cEdgeSrc = IntArray(cEdgeMap.size)
        val cEdgeDst = IntArray(cEdgeMap.size)
        val cEdgeSim = FloatArray(cEdgeMap.size)
        var cei = 0
        for ((key, sim) in cEdgeMap) {
            cEdgeSrc[cei] = (key ushr 32).toInt()
            cEdgeDst[cei] = (key and 0xffffffffL).toInt()
            cEdgeSim[cei] = sim
            cei++
        }

        refineForceLayout3D(k, cX, cY, cZ, cEdgeSrc, cEdgeDst, cEdgeSim, iterations = 65)
        normalizeCoords(cX, cY, cZ)

        // 4. Place member photos cleanly inside each cluster island using local PCA offsets
        val coordsX = FloatArray(n)
        val coordsY = FloatArray(n)
        val coordsZ = FloatArray(n)
        val medoidIndices = IntArray(k)
        val baseIslandRadius = (0.72f / sqrt(k.toFloat().coerceAtLeast(4f))).coerceIn(0.045f, 0.16f)

        for (c in 0 until k) {
            val members = clusterMembers[c]
            medoidIndices[c] = pickClusterMedoidQuantized(members, vecs, dim)
            if (members.size == 1) {
                val idx = members[0]
                coordsX[idx] = cX[c]; coordsY[idx] = cY[c]; coordsZ[idx] = cZ[c]
                continue
            }
            var mx = 0f; var my = 0f; var mz = 0f
            for (idx in members) {
                mx += pcaX[idx]; my += pcaY[idx]; mz += pcaZ[idx]
            }
            val inv = 1f / members.size.toFloat()
            mx *= inv; my *= inv; mz *= inv

            val localRadii = FloatArray(members.size)
            for (mIdx in members.indices) {
                val idx = members[mIdx]
                val dx = pcaX[idx] - mx
                val dy = pcaY[idx] - my
                val dz = pcaZ[idx] - mz
                localRadii[mIdx] = sqrt(dx * dx + dy * dy + dz * dz)
            }
            val p90LocalR = percentileFloat(localRadii, 0.90f).coerceAtLeast(1e-4f)
            // Scale island radius gently with sqrt(cluster size) so large clusters breathe
            val sizeBoost = (0.72f + 0.34f * sqrt(members.size.toFloat() / (n.toFloat() / k.toFloat()).coerceAtLeast(1f)))
                .coerceIn(0.68f, 1.65f)
            val radius = baseIslandRadius * sizeBoost
            val scaleLocal = (radius * 0.85f) / p90LocalR
            val goldenAngle = 2.3999632f
            for (mIdx in members.indices) {
                val idx = members[mIdx]
                var dx = (pcaX[idx] - mx) * scaleLocal
                var dy = (pcaY[idx] - my) * scaleLocal
                var dz = (pcaZ[idx] - mz) * scaleLocal
                val r = sqrt(dx * dx + dy * dy + dz * dz)
                if (r < radius * 0.08f && members.size > 2) {
                    // Fan out near-identical burst shots on a gentle golden-angle phyllotaxis spiral
                    val frac = (mIdx + 1).toFloat() / members.size.toFloat()
                    val spiralR = radius * (0.14f + 0.42f * sqrt(frac))
                    val theta = mIdx * goldenAngle
                    val phi = (frac - 0.5f) * 1.4f
                    dx = cos(theta) * cos(phi) * spiralR
                    dy = sin(theta) * cos(phi) * spiralR
                    dz = sin(phi) * spiralR
                } else if (r > radius * 0.85f) {
                    // Soft-compress cluster outliers so one odd photo never squishes the cluster core
                    val excess = r - radius * 0.85f
                    val targetR = radius * 0.85f + radius * 0.30f * (excess / (excess + radius * 0.45f))
                    val s = targetR / r
                    dx *= s; dy *= s; dz *= s
                }
                coordsX[idx] = cX[c] + dx
                coordsY[idx] = cY[c] + dy
                coordsZ[idx] = cZ[c] + dz
            }
        }
        normalizeCoords(coordsX, coordsY, coordsZ)

        // Recompute exact cluster centers after final normalization
        val clusters = ArrayList<EmbeddingCluster>(k)
        for (c in 0 until k) {
            val members = clusterMembers[c]
            var sx = 0f; var sy = 0f; var sz = 0f
            for (idx in members) {
                sx += coordsX[idx]; sy += coordsY[idx]; sz += coordsZ[idx]
            }
            val inv = 1f / members.size.toFloat()
            clusters.add(
                EmbeddingCluster(
                    id = c,
                    memberUris = members.map { uris[it] },
                    coverUri = uris[medoidIndices[c]],
                    centerX = sx * inv,
                    centerY = sy * inv,
                    centerZ = sz * inv,
                    colorIndex = c % 10
                )
            )
        }

        // 5. Build bounded visual similarity edges:
        //    (a) inter-cluster medoid bridges + (b) fast intra-cluster star/local links
        val degrees = IntArray(n)
        val edges = ArrayList<EmbeddingGraphEdge>(min(MAX_HIERARCHICAL_EDGES, n + cEdgeSrc.size))
        for (e in cEdgeSrc.indices) {
            val u = medoidIndices[cEdgeSrc[e]]
            val v = medoidIndices[cEdgeDst[e]]
            if (u != v) {
                edges.add(EmbeddingGraphEdge(uris[u], uris[v], cEdgeSim[e]))
                degrees[u]++; degrees[v]++
            }
        }
        val remainingBudget = (MAX_HIERARCHICAL_EDGES - edges.size).coerceAtLeast(0)
        val perClusterEdgeCap = max(4, remainingBudget / max(1, k))
        for (c in 0 until k) {
            val members = clusterMembers[c]
            if (members.size < 2) continue
            val medoid = medoidIndices[c]
            val medVec = vecs[medoid]
            var added = 0
            val step = max(1, members.size / perClusterEdgeCap)
            var idxPos = 0
            while (idxPos < members.size && added < perClusterEdgeCap && edges.size < MAX_HIERARCHICAL_EDGES) {
                val m = members[idxPos]
                if (m != medoid) {
                    val sim = SemanticVectorMath.dotProductQuantized(medVec, vecs[m]).coerceIn(0f, 1f)
                    if (sim >= minSimilarity * 0.85f) {
                        edges.add(EmbeddingGraphEdge(uris[medoid], uris[m], sim))
                        degrees[medoid]++; degrees[m]++
                        added++
                    }
                }
                idxPos += step
            }
        }

        val nodes = List(n) { i ->
            EmbeddingGraphNode(uris[i], coordsX[i], coordsY[i], coordsZ[i], finalClusterId[i], degrees[i])
        }
        return EmbeddingGraphSnapshot(modelId, nodes, edges, clusters, signature)
    }

    const val INTERIOR_NEAR_PLANE = 0.14f
    const val INTERIOR_MIN_RADIUS = 0.42f
    const val INTERIOR_MAX_RADIUS = 1.35f
    const val INTERIOR_FOCAL_FACTOR = 0.68f

    /**
     * C1-continuous mapping from 3D scale to uncapped dolly offset along the camera's forward axis:
     * - `scale == 1.0f` -> `0.0f` (spawns right inside the center of the constellation globe)
     * - `scale < 1.0f` -> pulls back smoothly without cap
     * - `scale > 1.0f` -> glides asymptotically forward toward `-1.15f` via `tanh(ln(scale))`
     * Both branches share value `0f` and slope `-1.15f` at `scale == 1.0f` for kink-free zooming.
     */
    fun dollyDistanceForScale(scale: Float): Float {
        val s = scale.coerceAtLeast(1e-4f)
        return if (s <= 1f) {
            (1f / s - 1f) * 1.15f
        } else {
            val s2 = s * s
            -1.15f * (s2 - 1f) / (s2 + 1f)
        }
    }

    /**
     * C1-continuous uncapped optical telescope zoom that blends in smoothly for `scale > 1f`
     * with zero derivative kink at `scale == 1f` so parallax never freezes abruptly.
     */
    fun dollyFovZoomForScale(scale: Float): Float {
        if (scale <= 1f) return 1f
        val d = scale - 1f
        return 1f + 0.18f * d * d / (1f + 0.4f * d)
    }

    /** Exact inverse of [dollyDistanceForScale] for computing fit-to-bounds camera scale. */
    fun scaleForDollyDistance(dollyDist: Float): Float = if (dollyDist >= 0f) {
        (1.15f / (dollyDist + 1.15f)).coerceAtLeast(1e-3f)
    } else {
        val t = (-dollyDist / 1.15f).coerceIn(0f, 0.96f)
        sqrt((1f + t) / (1f - t))
    }

    /**
     * Remaps normalized [-1, 1]^3 node coordinates into a hollow spherical shell
     * [INTERIOR_MIN_RADIUS..INTERIOR_MAX_RADIUS] around the origin so the user stands
     * inside the constellation globe while preserving exact semantic direction and depth order.
     */
    fun mapToInteriorShell(
        x: Float,
        y: Float,
        z: Float,
        index: Int,
        outX: FloatArray,
        outY: FloatArray,
        outZ: FloatArray
    ) {
        val r = sqrt(x * x + y * y + z * z)
        if (r < 1e-4f) {
            val angle = index * 2.3999632f // golden angle
            outX[index] = cos(angle) * INTERIOR_MIN_RADIUS
            outY[index] = 0f
            outZ[index] = sin(angle) * INTERIOR_MIN_RADIUS
            return
        }
        val normR = (r / 1.7320508f).coerceIn(0f, 1f)
        val targetR = INTERIOR_MIN_RADIUS + normR * (INTERIOR_MAX_RADIUS - INTERIOR_MIN_RADIUS)
        val s = targetR / r
        outX[index] = x * s
        outY[index] = y * s
        outZ[index] = z * s
    }

    /**
     * 360° interior pinhole projection from the center of the constellation globe (0, 0, 0),
     * looking along +Z at yawRad = 0, pitchRad = 0.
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

        val dollyDist = dollyDistanceForScale(scale)
        val fovZoom = dollyFovZoomForScale(scale)
        val rx = x * cosY - z * sinY
        val rz1 = x * sinY + z * cosY
        val ry = y * cosP - rz1 * sinP
        val camZ = y * sinP + rz1 * cosP + dollyDist

        if (camZ <= INTERIOR_NEAR_PLANE) {
            return ProjectedPoint3D(
                screenX = Float.NaN,
                screenY = Float.NaN,
                depth = camZ,
                perspectiveScale = 0f,
                visible = false
            )
        }

        val focal = min(canvasWidth, canvasHeight) * INTERIOR_FOCAL_FACTOR * fovZoom
        val invZ = 1f / camZ
        val sx = canvasWidth * 0.5f + rx * focal * invZ + panX
        val sy = canvasHeight * 0.5f + ry * focal * invZ + panY
        // True 1/z pinhole angular scale: distant photos shrink to tiny stars, nearby ones loom like planets
        val pScale = (fovZoom * invZ).coerceAtLeast(0.02f)
        return ProjectedPoint3D(
            screenX = sx,
            screenY = sy,
            depth = camZ,
            perspectiveScale = pScale,
            visible = true
        )
    }

    /**
     * Zero-allocation batch 360° interior perspective projection into caller-owned primitive arrays
     * for 60fps looking around inside the constellation globe without GC churn.
     */
    fun project3DBatch(
        xs: FloatArray,
        ys: FloatArray,
        zs: FloatArray,
        count: Int,
        yawRad: Float,
        pitchRad: Float,
        canvasWidth: Float,
        canvasHeight: Float,
        scale: Float,
        outScreenX: FloatArray,
        outScreenY: FloatArray,
        outDepth: FloatArray,
        outScale: FloatArray,
        outVisible: BooleanArray? = null,
        outCamX: FloatArray? = null,
        outCamY: FloatArray? = null
    ) {
        val cosY = cos(yawRad)
        val sinY = sin(yawRad)
        val cosP = cos(pitchRad)
        val sinP = sin(pitchRad)
        val halfW = canvasWidth * 0.5f
        val halfH = canvasHeight * 0.5f
        val dollyDist = dollyDistanceForScale(scale)
        val fovZoom = dollyFovZoomForScale(scale)
        val focal = min(canvasWidth, canvasHeight) * INTERIOR_FOCAL_FACTOR * fovZoom

        var i = 0
        while (i < count) {
            val x = xs[i]
            val y = ys[i]
            val z = zs[i]
            val rx = x * cosY - z * sinY
            val rz1 = x * sinY + z * cosY
            val ry = y * cosP - rz1 * sinP
            val camZ = y * sinP + rz1 * cosP + dollyDist

            outDepth[i] = camZ
            outCamX?.set(i, rx)
            outCamY?.set(i, ry)

            if (camZ <= INTERIOR_NEAR_PLANE) {
                outVisible?.set(i, false)
                outScreenX[i] = Float.NaN
                outScreenY[i] = Float.NaN
                outScale[i] = 0f
            } else {
                val invZ = 1f / camZ
                outVisible?.set(i, true)
                outScreenX[i] = halfW + rx * focal * invZ
                outScreenY[i] = halfH + ry * focal * invZ
                outScale[i] = (fovZoom * invZ).coerceAtLeast(0.02f)
            }
            i++
        }
    }

    /**
     * Zero-copy subsampled 3D PCA: fits top 3 principal axes on <= 1,600 evenly sampled vectors
     * (< 5 MB transient RAM even for 200k photos) and projects all N vectors on the fly.
     */
    private fun computeSubsampledPca3D(
        vecs: Array<QuantizedVector>,
        dim: Int,
        outX: FloatArray,
        outY: FloatArray,
        outZ: FloatArray
    ) {
        val n = vecs.size
        val sampleCount = min(n, PCA_SAMPLE_LIMIT)
        val sampleStep = n.toDouble() / sampleCount.toDouble()
        val mean = FloatArray(dim)

        // Dequantize ONLY the small sample (<= 1,600 vectors)
        val sample = Array(sampleCount) { s ->
            val idx = (s * sampleStep).toInt().coerceIn(0, n - 1)
            val f = SemanticVectorMath.dequantizeInt8(vecs[idx])
            for (d in 0 until dim) mean[d] += f[d]
            f
        }
        val invSample = 1f / sampleCount.toFloat()
        for (d in 0 until dim) mean[d] *= invSample
        for (s in 0 until sampleCount) {
            val row = sample[s]
            for (d in 0 until dim) row[d] -= mean[d]
        }

        val components = Array(3) { FloatArray(dim) }
        val rng = DeterministicRng(0xCAFEBABEL)
        val scores = FloatArray(sampleCount)
        val nextW = FloatArray(dim)

        for (c in 0 until 3) {
            val w = FloatArray(dim) { rng.nextGaussian() }
            normalizeInPlace(w)

            repeat(18) {
                for (s in 0 until sampleCount) {
                    scores[s] = SemanticVectorMath.dotProduct(sample[s], w)
                }
                nextW.fill(0f)
                for (s in 0 until sampleCount) {
                    val sc = scores[s]
                    if (sc == 0f) continue
                    val row = sample[s]
                    for (d in 0 until dim) nextW[d] += row[d] * sc
                }
                for (prev in 0 until c) {
                    val dot = SemanticVectorMath.dotProduct(nextW, components[prev])
                    val p = components[prev]
                    for (d in 0 until dim) nextW[d] -= dot * p[d]
                }
                val norm = normalizeInPlace(nextW)
                if (norm <= 1e-8f) {
                    var found = false
                    for (offset in 0 until dim) {
                        nextW.fill(0f)
                        nextW[(c + offset) % dim] = 1f
                        for (prev in 0 until c) {
                            val dot = SemanticVectorMath.dotProduct(nextW, components[prev])
                            val p = components[prev]
                            for (d in 0 until dim) nextW[d] -= dot * p[d]
                        }
                        if (normalizeInPlace(nextW) > 1e-6f) {
                            found = true
                            break
                        }
                    }
                    if (!found) {
                        nextW.fill(0f)
                        nextW[c % dim] = 1f
                    }
                }
                System.arraycopy(nextW, 0, w, 0, dim)
            }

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

            // Deflate sample only
            for (s in 0 until sampleCount) {
                val proj = SemanticVectorMath.dotProduct(sample[s], w)
                val row = sample[s]
                for (d in 0 until dim) row[d] -= proj * w[d]
            }
        }

        // Stream all N quantized vectors once without allocating any FloatArray copies
        val w0 = components[0]
        val w1 = components[1]
        val w2 = components[2]
        val m0 = SemanticVectorMath.dotProduct(mean, w0)
        val m1 = SemanticVectorMath.dotProduct(mean, w1)
        val m2 = SemanticVectorMath.dotProduct(mean, w2)
        for (i in 0 until n) {
            val qv = vecs[i]
            outX[i] = SemanticVectorMath.dotProductFloatQuantized(w0, qv) - m0
            outY[i] = SemanticVectorMath.dotProductFloatQuantized(w1, qv) - m1
            outZ[i] = SemanticVectorMath.dotProductFloatQuantized(w2, qv) - m2
        }
    }

    /**
     * Deterministic mini-batch spherical k-means on Int8 quantized vectors.
     * Clusters 50,000 x 768-dim images into K <= 220 visual clusters in ~1-2 seconds with < 15 MB transient RAM.
     */
    private fun runMiniBatchSphericalKMeans(
        vecs: Array<QuantizedVector>,
        dim: Int,
        k: Int
    ): Pair<Array<FloatArray>, IntArray> {
        val n = vecs.size
        val rng = DeterministicRng(0x50F1CA1L)

        // 1. Farthest-point seeding on a deterministic subsample (<= 2,000 vectors)
        val seedPoolSize = min(n, KMEANS_SEED_SAMPLE)
        val poolStep = n.toDouble() / seedPoolSize.toDouble()
        val pool = IntArray(seedPoolSize) { s -> (s * poolStep).toInt().coerceIn(0, n - 1) }

        val centroids = Array(k) { FloatArray(dim) }
        val qCentroids = arrayOfNulls<QuantizedVector>(k)
        val firstIdx = pool[0]
        centroids[0] = SemanticVectorMath.l2Normalize(SemanticVectorMath.dequantizeInt8(vecs[firstIdx]))
        qCentroids[0] = SemanticVectorMath.quantizeInt8(centroids[0])

        val maxSimToSeed = FloatArray(seedPoolSize) { s ->
            SemanticVectorMath.dotProductQuantized(vecs[pool[s]], qCentroids[0]!!)
        }
        for (c in 1 until k) {
            var farthestPos = 0
            var lowestSim = Float.POSITIVE_INFINITY
            for (s in 0 until seedPoolSize) {
                if (maxSimToSeed[s] < lowestSim) {
                    lowestSim = maxSimToSeed[s]
                    farthestPos = s
                }
            }
            val chosen = pool[farthestPos]
            centroids[c] = SemanticVectorMath.l2Normalize(SemanticVectorMath.dequantizeInt8(vecs[chosen]))
            val qc = SemanticVectorMath.quantizeInt8(centroids[c])
            qCentroids[c] = qc
            for (s in 0 until seedPoolSize) {
                val sim = SemanticVectorMath.dotProductQuantized(vecs[pool[s]], qc)
                if (sim > maxSimToSeed[s]) maxSimToSeed[s] = sim
            }
        }

        // 2. Mini-batch updates (10 fast passes)
        val counts = IntArray(k)
        val batchSize = min(n, KMEANS_BATCH_SIZE)
        val batchIndices = IntArray(batchSize)
        val batchAssign = IntArray(batchSize)

        repeat(10) {
            for (b in 0 until batchSize) {
                val idx = rng.nextInt(n)
                batchIndices[b] = idx
                val qv = vecs[idx]
                var bestC = 0
                var bestSim = Float.NEGATIVE_INFINITY
                for (c in 0 until k) {
                    val sim = SemanticVectorMath.dotProductQuantized(qv, qCentroids[c]!!)
                    if (sim > bestSim) {
                        bestSim = sim
                        bestC = c
                    }
                }
                batchAssign[b] = bestC
            }

            // Streaming learning-rate update per assigned centroid
            for (b in 0 until batchSize) {
                val c = batchAssign[b]
                val qv = vecs[batchIndices[b]]
                counts[c]++
                val eta = 1f / counts[c].toFloat()
                val oneMinusEta = 1f - eta
                val cent = centroids[c]
                val qData = qv.data
                val qScale = qv.scale * eta
                for (d in 0 until dim) {
                    cent[d] = cent[d] * oneMinusEta + qData[d].toInt() * qScale
                }
            }
            for (c in 0 until k) {
                normalizeInPlace(centroids[c])
                qCentroids[c] = SemanticVectorMath.quantizeInt8(centroids[c])
            }
        }

        // 3. Final assignment pass over all N vectors
        val assignments = IntArray(n)
        for (i in 0 until n) {
            val qv = vecs[i]
            var bestC = 0
            var bestSim = Float.NEGATIVE_INFINITY
            for (c in 0 until k) {
                val sim = SemanticVectorMath.dotProductQuantized(qv, qCentroids[c]!!)
                if (sim > bestSim) {
                    bestSim = sim
                    bestC = c
                }
            }
            assignments[i] = bestC
        }
        return centroids to assignments
    }

    private fun computeExactKnnQuantized(
        vecs: Array<QuantizedVector>,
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
                val sim = SemanticVectorMath.dotProductQuantized(vi, vecs[j])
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
            fx.fill(0f); fy.fill(0f); fz.fill(0f)

            if (!useGrid) {
                for (i in 0 until n) {
                    val xi = x[i]; val yi = y[i]; val zi = z[i]
                    for (j in i + 1 until n) {
                        var dx = xi - x[j]; var dy = yi - y[j]; var dz = zi - z[j]
                        val distSq = dx * dx + dy * dy + dz * dz
                        if (distSq > repulseCutoffSq) continue
                        var effDistSq = distSq
                        if (effDistSq < 1e-6f) {
                            dx = if ((i + j) % 2 == 0) 0.01f else -0.01f
                            dy = if ((i * 3 + j) % 2 == 0) 0.008f else -0.008f
                            dz = if ((i + j * 5) % 2 == 0) 0.005f else -0.005f
                            effDistSq = dx * dx + dy * dy + dz * dz
                        }
                        val safeDistSq = max(effDistSq, 0.0004f)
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
                    val key = packCell3D(
                        floor(x[i] * invCell).toInt(),
                        floor(y[i] * invCell).toInt(),
                        floor(z[i] * invCell).toInt()
                    )
                    map.getOrPut(key) { ArrayList(6) }.add(i)
                }
                for (i in 0 until n) {
                    val xi = x[i]; val yi = y[i]; val zi = z[i]
                    val cx = floor(xi * invCell).toInt()
                    val cy = floor(yi * invCell).toInt()
                    val cz = floor(zi * invCell).toInt()
                    for (ox in -1..1) {
                        for (oy in -1..1) {
                            for (oz in -1..1) {
                                val bucket = map[packCell3D(cx + ox, cy + oy, cz + oz)] ?: continue
                                for (j in bucket) {
                                    if (j <= i) continue
                                    var dx = xi - x[j]; var dy = yi - y[j]; var dz = zi - z[j]
                                    val distSq = dx * dx + dy * dy + dz * dz
                                    if (distSq > repulseCutoffSq) continue
                                    var effDistSq = distSq
                                    if (effDistSq < 1e-6f) {
                                        dx = if ((i + j) % 2 == 0) 0.01f else -0.01f
                                        dy = if ((i * 3 + j) % 2 == 0) 0.008f else -0.008f
                                        dz = if ((i + j * 5) % 2 == 0) 0.005f else -0.005f
                                        effDistSq = dx * dx + dy * dy + dz * dz
                                    }
                                    val safeDistSq = max(effDistSq, 0.0004f)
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

            for (e in edgeSrc.indices) {
                val u = edgeSrc[e]; val v = edgeDst[e]
                val sim = edgeSim[e].coerceIn(0.2f, 1f)
                val dx = x[v] - x[u]; val dy = y[v] - y[u]; val dz = z[v] - z[u]
                val dist = sqrt(dx * dx + dy * dy + dz * dz + 1e-6f)
                val targetDist = idealDist * (1.35f - 0.85f * sim)
                val pull = (dist - targetDist) * sim * 0.58f
                val ax = (dx / dist) * pull
                val ay = (dy / dist) * pull
                val az = (dz / dist) * pull
                fx[u] += ax; fy[u] += ay; fz[u] += az
                fx[v] -= ax; fy[v] -= ay; fz[v] -= az
            }

            val maxMove = step * 1.8f
            for (i in 0 until n) {
                val gx = fx[i] - x[i] * 0.025f
                val gy = fy[i] - y[i] * 0.025f
                val gz = fz[i] - z[i] * 0.025f
                val mag = sqrt(gx * gx + gy * gy + gz * gz)
                if (mag > 1e-6f) {
                    val move = min(mag * step, maxMove)
                    val s = move / mag
                    x[i] += gx * s; y[i] += gy * s; z[i] += gz * s
                }
            }
        }
    }

    private fun packCell3D(cx: Int, cy: Int, cz: Int): Long {
        val bx = (cx.coerceIn(-524288, 524287) + 524288).toLong() and 0xFFFFFL
        val by = (cy.coerceIn(-524288, 524287) + 524288).toLong() and 0xFFFFFL
        val bz = (cz.coerceIn(-524288, 524287) + 524288).toLong() and 0xFFFFFL
        return (bx shl 40) or (by shl 20) or bz
    }

    /**
     * Fast 2-pass spatial-grid separation for near-duplicate / burst photos that collapsed onto
     * nearly identical coordinates during force layout, fanning them into a clean organic cloud.
     */
    private fun separateNearDuplicates3D(x: FloatArray, y: FloatArray, z: FloatArray) {
        val n = x.size
        if (n < 3) return
        val minSpacing = (0.52f / sqrt(n.toFloat().coerceAtLeast(8f))).coerceIn(0.020f, 0.070f)
        val minSpacingSq = minSpacing * minSpacing
        val invCell = 1f / minSpacing.coerceAtLeast(0.02f)
        val grid = HashMap<Long, MutableList<Int>>(n * 2)

        repeat(2) {
            grid.clear()
            for (i in 0 until n) {
                val key = packCell3D(
                    floor(x[i] * invCell).toInt(),
                    floor(y[i] * invCell).toInt(),
                    floor(z[i] * invCell).toInt()
                )
                grid.getOrPut(key) { ArrayList(4) }.add(i)
            }
            for (i in 0 until n) {
                val cx = floor(x[i] * invCell).toInt()
                val cy = floor(y[i] * invCell).toInt()
                val cz = floor(z[i] * invCell).toInt()
                for (ox in -1..1) {
                    for (oy in -1..1) {
                        for (oz in -1..1) {
                            val bucket = grid[packCell3D(cx + ox, cy + oy, cz + oz)] ?: continue
                            for (j in bucket) {
                                if (j <= i) continue
                                var dx = x[i] - x[j]
                                var dy = y[i] - y[j]
                                var dz = z[i] - z[j]
                                val dSq = dx * dx + dy * dy + dz * dz
                                if (dSq >= minSpacingSq) continue
                                if (dSq < 1e-8f) {
                                    val angle = (i * 2.3999632f) + j * 0.7f
                                    dx = cos(angle) * 0.005f
                                    dy = sin(angle) * 0.005f
                                    dz = if ((i + j) % 2 == 0) 0.003f else -0.003f
                                }
                                val d = sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(1e-5f)
                                val push = (minSpacing - d) * 0.42f
                                val px = (dx / d) * push
                                val py = (dy / d) * push
                                val pz = (dz / d) * push
                                x[i] += px; y[i] += py; z[i] += pz
                                x[j] -= px; y[j] -= py; z[j] -= pz
                            }
                        }
                    }
                }
            }
        }
    }

    private fun percentileFloat(values: FloatArray, q: Float): Float {
        if (values.isEmpty()) return 0f
        val sample = if (values.size <= 4096) {
            values.copyOf()
        } else {
            val step = values.size.toDouble() / 4096.0
            FloatArray(4096) { idx -> values[(idx * step).toInt().coerceIn(0, values.lastIndex)] }
        }
        sample.sort()
        val pos = ((sample.size - 1) * q.coerceIn(0f, 1f)).toInt().coerceIn(0, sample.lastIndex)
        return sample[pos]
    }

    /**
     * Median-centered 92nd-percentile normalization with smooth radial soft-compression for
     * extreme outliers. Ensures the user sits fairly in the middle of the cloud in 360° mode
     * and prevents a few outlier photos from squishing 95% of the library into a tight clump.
     */
    private fun normalizeCoords(x: FloatArray, y: FloatArray, z: FloatArray) {
        val n = x.size
        if (n == 0) return
        for (i in 0 until n) {
            if (!x[i].isFinite()) x[i] = 0f
            if (!y[i].isFinite()) y[i] = 0f
            if (!z[i].isFinite()) z[i] = 0f
        }
        val medX = if (n <= 4) x.average().toFloat() else percentileFloat(x, 0.50f)
        val medY = if (n <= 4) y.average().toFloat() else percentileFloat(y, 0.50f)
        val medZ = if (n <= 4) z.average().toFloat() else percentileFloat(z, 0.50f)

        val radii = FloatArray(n) { i ->
            val dx = x[i] - medX
            val dy = y[i] - medY
            val dz = z[i] - medZ
            sqrt(dx * dx + dy * dy + dz * dz)
        }
        val p92Radius = percentileFloat(radii, 0.92f).coerceAtLeast(1e-5f)
        val coreLimit = 0.86f
        val baseScale = coreLimit / p92Radius

        for (i in 0 until n) {
            var nx = (x[i] - medX) * baseScale
            var ny = (y[i] - medY) * baseScale
            var nz = (z[i] - medZ) * baseScale
            val rn = sqrt(nx * nx + ny * ny + nz * nz)
            if (rn > coreLimit) {
                val excess = rn - coreLimit
                val compressed = coreLimit + 0.13f * (excess / (excess + 0.45f))
                val s = compressed / rn
                nx *= s; ny *= s; nz *= s
            }
            x[i] = nx.coerceIn(-1f, 1f)
            y[i] = ny.coerceIn(-1f, 1f)
            z[i] = nz.coerceIn(-1f, 1f)
        }
    }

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
            val u = edgeSrc[e]; val v = edgeDst[e]
            val w = edgeSim[e] * edgeSim[e]
            adjIdx[u].add(v); adjW[u].add(w)
            adjIdx[v].add(u); adjW[v].add(w)
        }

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

    private fun pickClusterMedoidQuantized(
        members: List<Int>,
        vecs: Array<QuantizedVector>,
        dim: Int
    ): Int {
        if (members.size <= 2) return members.first()
        val sample = if (members.size <= 48) {
            members
        } else {
            val step = members.size.toFloat() / 48f
            List(48) { i -> members[(i * step).toInt().coerceIn(0, members.lastIndex)] }
        }
        val centroid = FloatArray(dim)
        for (idx in sample) {
            val q = vecs[idx]
            val data = q.data
            val scale = q.scale
            for (d in 0 until dim) centroid[d] += data[d].toInt() * scale
        }
        val normCentroid = SemanticVectorMath.l2Normalize(centroid)
        var bestIdx = sample.first()
        var bestSim = Float.NEGATIVE_INFINITY
        for (idx in sample) {
            val sim = SemanticVectorMath.dotProductFloatQuantized(normCentroid, vecs[idx])
            if (sim > bestSim) {
                bestSim = sim
                bestIdx = idx
            }
        }
        return bestIdx
    }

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
            return ((nextLong() ushr 1) % bound.toLong()).toInt()
        }

        fun nextFloat(): Float = ((nextLong() ushr 40).toInt() and 0xFFFFFF) / 16777216f

        fun nextGaussian(): Float {
            var s = 0f
            repeat(6) { s += nextFloat() }
            return s - 3f
        }
    }
}
