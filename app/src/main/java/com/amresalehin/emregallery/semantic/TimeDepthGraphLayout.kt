package com.amresalehin.emregallery.semantic

import com.amresalehin.emregallery.pkm.GraphEntity
import com.amresalehin.emregallery.pkm.GraphNodeKind
import com.amresalehin.emregallery.pkm.GraphRelation
import com.amresalehin.emregallery.pkm.TemporalDateRange
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sin

enum class TimeBucketGranularity {
    DAY,
    MONTH
}

data class SpatialGraphNode(
    val id: String,
    val kind: GraphNodeKind,
    val label: String,
    /** Normalized coordinates in [-1f, 1f] compatible with ConstellationScreen / project3D. */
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
 * Pure-Kotlin deterministic time-depth spatial layout engine ported from
 * `paulvisciano/knowledge-graph`'s `ui/src/lib/components/canvas/Layout.ts`
 * and normalized into Emre Gallery's `[-1f, 1f]` 3D Constellation coordinate space.
 *
 * Axes:
 * - **Z = Time depth**: Newest time bucket at front (`z = +0.92f`), older buckets
 *   receding toward `-0.92f`, so dollying/zooming in travels back through time.
 * - **Y = Cluster / hub band**: Entities grouped by connected hub or kind band.
 * - **X = Relationship hop depth**: When a node is focused, 0 = focused + 1-hop,
 *   1 = 2-hop, 2 = peripheral; spreads deterministically when unfocused.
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

        val entityById = entities.associateBy { it.id }
        val adjacency = HashMap<String, MutableList<String>>(entities.size)
        val validEdges = ArrayList<GraphRelation>(relations.size)
        for (rel in relations) {
            if (rel.sourceId !in entityById || rel.targetId !in entityById) continue
            validEdges.add(rel)
            adjacency.getOrPut(rel.sourceId) { ArrayList() }.add(rel.targetId)
            adjacency.getOrPut(rel.targetId) { ArrayList() }.add(rel.sourceId)
        }

        // 1. Compute time bucket per entity (inheriting median neighbor timestamp if timeless)
        val bucketKeyById = HashMap<String, String>(entities.size)
        val rawDateById = HashMap<String, LocalDate>(entities.size)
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

        // 2. Compute hop depth from focused node (0 = focused/1-hop, 1 = 2-hop, 2 = far)
        val hopDepthById = computeHopDepths(focusedNodeId, adjacency)

        // 3. Deterministic cluster band by highest-degree connected hub (or node kind)
        val degreeMap = entities.associate { it.id to (adjacency[it.id]?.size ?: 0) }
        val hubOf = HashMap<String, String>(entities.size)
        for (e in entities) {
            val neighbors = adjacency[e.id].orEmpty()
            val bestHub = neighbors.maxByOrNull { degreeMap[it] ?: 0 } ?: e.kind.wire
            hubOf[e.id] = bestHub
        }
        val distinctHubs = hubOf.values.distinct().sorted()
        val bandOfHub = distinctHubs.withIndex().associate { it.value to it.index }
        val maxBand = max(1, distinctHubs.size - 1)

        // 4. Assign deterministic normalized 3D coordinates in [-0.92f, +0.92f]
        val nodes = ArrayList<SpatialGraphNode>(entities.size)
        val bucketAccum = HashMap<String, FloatArray>() // [sumX, sumY, sumZ, count]

        for (e in entities) {
            val bucketKey = bucketKeyById[e.id] ?: "undated"
            val bIdx = bucketIndexMap[bucketKey] ?: maxBucketIdx
            val band = bandOfHub[hubOf[e.id]] ?: 0
            val hop = hopDepthById[e.id] ?: 0

            val seed = hashStr(e.id)
            val jitterAngle = seededRandom(seed) * (2.0 * Math.PI)
            val jitterRadius = 0.04f + seededRandom(seed + 17) * 0.14f

            // Z: newest at +0.90f, oldest at -0.90f
            val baseZ = 0.90f - (bIdx.toFloat() / maxBucketIdx.toFloat()) * 1.80f
            val z = (baseZ + (seededRandom(seed + 31) - 0.5f) * 0.04f).coerceIn(-0.96f, 0.96f)

            // Y: spread cluster bands cleanly across [-0.82f, +0.82f]
            val baseY = if (distinctHubs.size <= 1) {
                0f
            } else {
                -0.82f + (band.toFloat() / maxBand.toFloat()) * 1.64f
            }
            val y = (baseY + (sin(jitterAngle) * jitterRadius).toFloat()).coerceIn(-0.94f, 0.94f)

            // X: hop-depth parallax when focused, deterministic spread when unfocused
            val baseX = if (focusedNodeId != null) {
                when (hop) {
                    0 -> 0f
                    1 -> if (seed % 2 == 0) 0.42f else -0.42f
                    else -> if (seed % 2 == 0) 0.78f else -0.78f
                }
            } else {
                (seededRandom(seed + 53) * 1.64f - 0.82f)
            }
            val x = (baseX + (cos(jitterAngle) * jitterRadius).toFloat()).coerceIn(-0.94f, 0.94f)

            nodes.add(
                SpatialGraphNode(
                    id = e.id,
                    kind = e.kind,
                    label = e.label,
                    x = x,
                    y = y,
                    z = z,
                    timeBucketKey = bucketKey,
                    timeBucketIndex = bIdx,
                    hopDepth = hop,
                    clusterBand = band
                )
            )

            val acc = bucketAccum.getOrPut(bucketKey) { FloatArray(4) }
            acc[0] += x
            acc[1] += y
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

    private fun hashStr(s: String): Int {
        var h = 0
        for (ch in s) {
            h = (h * 31) + ch.code
        }
        return abs(h)
    }

    private fun seededRandom(seed: Int): Float {
        val x = sin(seed.toDouble() * 9999.0) * 10000.0
        return (x - floor(x)).toFloat()
    }
}
