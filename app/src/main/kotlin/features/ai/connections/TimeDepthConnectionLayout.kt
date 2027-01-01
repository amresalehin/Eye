package com.amresalehin.emre.ai.connections

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.PriorityQueue
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max

enum class TimeBucketGranularity {
    DAY,
    MONTH
}

data class SpatialGraphNode(
    val id: String,
    val kind: GraphNodeKind,
    val label: String,
    /** Normalized coordinates in [-1f, 1f] compatible with Gallery3DScreen / project3D. */
    val x: Float,
    val y: Float,
    val z: Float,
    val timeBucketKey: String,
    val timeBucketIndex: Int,
    val hopDepth: Int,
    val clusterBand: Int
)

data class TimeBucketCameraTarget(
    val bucketKey: String,
    val centerX: Float,
    val centerY: Float,
    val centerZ: Float,
    val matchingNodeCount: Int
)

data class SpatialGraphSnapshot(
    val nodes: List<SpatialGraphNode>,
    val edges: List<GraphRelation>,
    val bucketTargets: Map<String, TimeBucketCameraTarget>
)

/**
 * Pure-Kotlin deterministic time-depth spatial layout engine normalized into Emre's `[-1f, 1f]`
 * 3D Constellation coordinate space:
 *
 * - **Z = Time depth**: Newest time bucket at front (`z = +0.90f`), older buckets receding toward
 *   `-0.90f`, so dollying/zooming in travels back through time.
 * - **X & Y = Emergent meaning plane**: Derived directly from `ConnectionsLayoutAlgorithms`
 *   metric-stress coordinates (zero random scatter, zero alphabetical hub sorting), with Leiden
 *   communities populating `clusterBand`. When a node is focused, `X` smoothly maps weighted
 *   semantic Dijkstra distance from the focused node while preserving directional orientation.
 */
object TimeDepthGraphLayout {

    fun buildLayout(
        entities: List<GraphEntity>,
        relations: List<GraphRelation>,
        focusedNodeId: String? = null,
        granularity: TimeBucketGranularity = TimeBucketGranularity.MONTH,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): SpatialGraphSnapshot {
        if (entities.isEmpty()) {
            return SpatialGraphSnapshot(emptyList(), emptyList(), emptyMap())
        }

        val n = entities.size
        val indexById = HashMap<String, Int>(n * 2)
        for (i in 0 until n) indexById[entities[i].id] = i

        val adjacency = HashMap<String, MutableList<String>>(n)
        val adjIdx = Array(n) { ArrayList<Int>() }
        val adjWeights = Array(n) { ArrayList<Float>() }
        val degrees = IntArray(n)
        val validEdges = ArrayList<GraphRelation>(relations.size)

        for (rel in relations) {
            if (!rel.isActive) continue
            val u = indexById[rel.sourceId] ?: continue
            val v = indexById[rel.targetId] ?: continue
            if (u == v) continue
            validEdges.add(rel)
            adjacency.getOrPut(rel.sourceId) { ArrayList() }.add(rel.targetId)
            adjacency.getOrPut(rel.targetId) { ArrayList() }.add(rel.sourceId)
            val w = if (rel.weight.isFinite()) rel.weight.coerceAtLeast(0.05f) else 1f
            adjIdx[u].add(v)
            adjWeights[u].add(w)
            adjIdx[v].add(u)
            adjWeights[v].add(w)
            degrees[u]++
            degrees[v]++
        }

        // 1. Compute time bucket per entity (inheriting median neighbor timestamp if timeless)
        val bucketKeyById = HashMap<String, String>(n)
        val rawDateById = HashMap<String, LocalDate>(n)
        for (e in entities) {
            if (e.timestampMillis > 0L) {
                rawDateById[e.id] = Instant.ofEpochMilli(e.timestampMillis).atZone(zoneId).toLocalDate()
            }
        }
        for (e in entities) {
            val date = rawDateById[e.id] ?: inferDateFromNeighbors(e.id, adjacency, rawDateById)
            bucketKeyById[e.id] = if (date != null) formatBucket(date, granularity) else "undated"
        }

        // Sort distinct time buckets newest -> oldest (undated last)
        val sortedBuckets = bucketKeyById.values
            .distinct()
            .sortedWith(compareByDescending<String> { it != "undated" }.thenByDescending { it })
        val bucketIndexMap = sortedBuckets.withIndex().associate { it.value to it.index }
        val maxBucketIdx = max(1, sortedBuckets.size - 1)

        // 2. Compute hop depth + weighted semantic distance from focused node
        val hopDepthById = computeHopDepths(focusedNodeId, adjacency)
        val focusedIdx = focusedNodeId?.let { indexById[it] }
        val focusedDist = if (focusedIdx != null) {
            computeWeightedDistances(n, adjIdx, adjWeights, focusedIdx)
        } else {
            null
        }

        // 3. Leiden communities + emergent 2D metric-stress XY coordinates
        val communities = ConnectionsCommunityEngine.detectCommunitiesLeiden(n, adjIdx, adjWeights)
        val radii = FloatArray(n) { i ->
            (13f + ln((degrees[i] + 1).toDouble()).toFloat() * 3.5f).coerceIn(11f, 26f)
        }
        val levels = IntArray(n)
        val rawX = FloatArray(n)
        val rawY = FloatArray(n)
        ConnectionsLayoutAlgorithms.computeForceCentered(
            n = n,
            adj = adjIdx,
            adjWeights = adjWeights,
            degrees = degrees,
            levels = levels,
            radii = radii,
            xs = rawX,
            ys = rawY,
            communities = communities,
            separateCommunities = true
        )

        var maxAbsX = 1f
        var maxAbsY = 1f
        for (i in 0 until n) {
            val ax = abs(rawX[i])
            val ay = abs(rawY[i])
            if (ax.isFinite() && ax > maxAbsX) maxAbsX = ax
            if (ay.isFinite() && ay > maxAbsY) maxAbsY = ay
        }

        var maxFiniteFocusDist = 1.0
        if (focusedDist != null) {
            var mfd = 0.0
            for (d in focusedDist) {
                if (d.isFinite() && d > mfd) mfd = d
            }
            if (mfd > 1e-6) maxFiniteFocusDist = mfd
        }

        // 4. Assign deterministic normalized 3D coordinates in [-0.94f, +0.94f]
        val nodes = ArrayList<SpatialGraphNode>(n)
        val bucketAccum = HashMap<String, FloatArray>() // [sumX, sumY, sumZ, count]

        for (i in 0 until n) {
            val e = entities[i]
            val bucketKey = bucketKeyById[e.id] ?: "undated"
            val bIdx = bucketIndexMap[bucketKey] ?: maxBucketIdx
            val band = communities[i]
            val hop = hopDepthById[e.id] ?: 0

            // Z: newest at +0.90f, oldest at -0.90f
            val baseZ = 0.90f - (bIdx.toFloat() / maxBucketIdx.toFloat()) * 1.80f
            val z = baseZ.coerceIn(-0.94f, 0.94f)

            // Y: emergent metric-stress semantic coordinate normalized to [-0.88f, +0.88f]
            val normY = ((rawY[i] / maxAbsY) * 0.88f).coerceIn(-0.92f, 0.92f)

            // X: unfocused = emergent metric-stress X; focused = weighted Dijkstra distance from focus
            val normX = if (focusedIdx != null && focusedDist != null) {
                if (i == focusedIdx) {
                    0f
                } else {
                    val d = focusedDist[i]
                    val sign = if (rawX[i] >= rawX[focusedIdx]) 1f else -1f
                    val mag = if (d.isFinite()) {
                        (0.14f + (d / maxFiniteFocusDist).toFloat() * 0.72f)
                    } else {
                        0.90f
                    }
                    (sign * mag).coerceIn(-0.92f, 0.92f)
                }
            } else {
                ((rawX[i] / maxAbsX) * 0.88f).coerceIn(-0.92f, 0.92f)
            }

            nodes.add(
                SpatialGraphNode(
                    id = e.id,
                    kind = e.kind,
                    label = e.label,
                    x = normX,
                    y = normY,
                    z = z,
                    timeBucketKey = bucketKey,
                    timeBucketIndex = bIdx,
                    hopDepth = hop,
                    clusterBand = band
                )
            )

            val acc = bucketAccum.getOrPut(bucketKey) { FloatArray(4) }
            acc[0] += normX
            acc[1] += normY
            acc[2] += z
            acc[3] += 1f
        }

        val targets = bucketAccum.mapValues { (key, acc) ->
            val count = max(1f, acc[3])
            TimeBucketCameraTarget(
                bucketKey = key,
                centerX = acc[0] / count,
                centerY = acc[1] / count,
                centerZ = acc[2] / count,
                matchingNodeCount = acc[3].toInt()
            )
        }

        return SpatialGraphSnapshot(nodes = nodes, edges = validEdges, bucketTargets = targets)
    }

    /**
     * Resolves an AI/user temporal navigation target (e.g. from `TemporalQueryParser.scanDateRange`)
     * to the best matching 3D camera target in [snapshot].
     */
    fun resolveCameraTarget(
        snapshot: SpatialGraphSnapshot,
        range: TemporalDateRange,
        granularity: TimeBucketGranularity = TimeBucketGranularity.MONTH
    ): TimeBucketCameraTarget? {
        if (snapshot.bucketTargets.isEmpty()) return null
        val desiredKey = formatBucket(range.endDate, granularity)
        snapshot.bucketTargets[desiredKey]?.let { return it }

        val startKey = formatBucket(range.startDate, granularity)
        return snapshot.bucketTargets.entries
            .filter { it.key != "undated" && it.key >= startKey && it.key <= desiredKey }
            .maxByOrNull { it.key }
            ?.value
            ?: snapshot.bucketTargets.entries
                .filter { it.key != "undated" }
                .minByOrNull { abs(it.key.compareTo(desiredKey)) }
                ?.value
    }

    private fun computeWeightedDistances(
        n: Int,
        adjIdx: Array<ArrayList<Int>>,
        adjWeights: Array<ArrayList<Float>>,
        src: Int
    ): DoubleArray {
        val dist = DoubleArray(n) { Double.POSITIVE_INFINITY }
        dist[src] = 0.0
        val pq = PriorityQueue<Pair<Int, Double>>(compareBy { it.second })
        pq.add(src to 0.0)
        while (pq.isNotEmpty()) {
            val (u, d) = pq.poll() ?: break
            if (d > dist[u] + 1e-9) continue
            val nbrs = adjIdx[u]
            val wts = adjWeights[u]
            for (k in nbrs.indices) {
                val v = nbrs[k]
                val w = wts[k].toDouble().coerceAtLeast(0.05)
                val nd = d + (1.0 / w)
                if (nd < dist[v]) {
                    dist[v] = nd
                    pq.add(v to nd)
                }
            }
        }
        return dist
    }

    private fun inferDateFromNeighbors(
        nodeId: String,
        adjacency: Map<String, List<String>>,
        rawDateById: Map<String, LocalDate>
    ): LocalDate? {
        val dates = adjacency[nodeId].orEmpty().mapNotNull { rawDateById[it] }.sorted()
        return if (dates.isEmpty()) null else dates[dates.size / 2]
    }

    private fun computeHopDepths(
        focusedNodeId: String?,
        adjacency: Map<String, List<String>>
    ): Map<String, Int> {
        if (focusedNodeId.isNullOrBlank()) return emptyMap()
        val depth = HashMap<String, Int>()
        depth[focusedNodeId] = 0
        val queue = ArrayDeque<String>()
        queue.add(focusedNodeId)
        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            val curD = depth[cur] ?: continue
            if (curD >= 2) continue
            for (next in adjacency[cur].orEmpty()) {
                if (next !in depth) {
                    depth[next] = if (curD == 0) 0 else 1
                    queue.add(next)
                }
            }
        }
        return depth
    }

    private fun formatBucket(date: LocalDate, granularity: TimeBucketGranularity): String =
        when (granularity) {
            TimeBucketGranularity.DAY -> date.toString()
            TimeBucketGranularity.MONTH -> String.format(java.util.Locale.US, "%04d-%02d", date.year, date.monthValue)
        }
}
