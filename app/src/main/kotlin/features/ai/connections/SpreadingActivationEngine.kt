package com.amresalehin.emre.ai.connections

import kotlin.math.ln

internal object SpreadingActivationEngine {

    private const val HIPPORAG_PPR_DAMPING = 0.5f
    private const val HIPPORAG_PPR_ITERATIONS = 18
    private const val HIPPORAG_PASSAGE_WEIGHT = 0.5f

    private val LOW_SIGNAL_PPR_RELATIONS = setOf(
        GraphRelationType.CO_OCCURS,
        GraphRelationType.CAPTURED_WITH
    )

    /**
     * Runs HippoRAG 2 Personalized PageRank spreading activation from [seedNodeId] over the
     * in-memory visual graph using primitive arrays (zero per-iteration allocations).
     *
     * Returns up to [maxResults] **non-direct (2–3 hop)** associative recall hits ranked by
     * steady-state activation mass, together with the primary bridge node (`viaLabel`) explaining
     * how activation reached each recalled node.
     */
    fun computeSpreadingActivation(
        seedNodeId: String,
        nodes: List<VisualGraphNode>,
        edges: List<VisualGraphEdge>,
        maxResults: Int = Int.MAX_VALUE
    ): List<AssociativeRecallHit> {
        val n = nodes.size
        if (n < 3 || edges.isEmpty() || maxResults <= 0) return emptyList()

        val indexById = HashMap<String, Int>(n * 2)
        for (i in 0 until n) indexById[nodes[i].id] = i
        val seedIdx = indexById[seedNodeId] ?: return emptyList()

        // Build weighted undirected adjacency excluding low-signal CO_OCCURS / CAMERA spokes
        val adjTargets = Array(n) { ArrayList<Int>(4) }
        val adjWeights = Array(n) { ArrayList<Float>(4) }
        val directNeighbors = BooleanArray(n)
        directNeighbors[seedIdx] = true

        for (e in edges) {
            if (e.relationType in LOW_SIGNAL_PPR_RELATIONS) continue
            val u = indexById[e.sourceId] ?: continue
            val v = indexById[e.targetId] ?: continue
            if (u == v) continue
            val w = relationActivationWeight(e.relationType, e.weight)
            adjTargets[u].add(v)
            adjWeights[u].add(w)
            adjTargets[v].add(u)
            adjWeights[v].add(w)
            if (u == seedIdx) directNeighbors[v] = true
            else if (v == seedIdx) directNeighbors[u] = true
        }

        if (adjTargets[seedIdx].isEmpty()) return emptyList()

        // HippoRAG node-specificity damping: 1 / (1 + ln(1 + deg)) penalizes ubiquitous hubs
        val specificity = FloatArray(n) { i ->
            val deg = adjTargets[i].size
            if (deg == 0) 0f else (1.0 / (1.0 + ln(1.0 + deg.toDouble()))).toFloat()
        }

        // Precompute outgoing weighted degree denominator per node
        val outWeightSum = FloatArray(n)
        for (u in 0 until n) {
            val targets = adjTargets[u]
            val weights = adjWeights[u]
            var sum = 0f
            for (k in targets.indices) {
                sum += weights[k] * specificity[targets[k]]
            }
            outWeightSum[u] = sum
        }

        // Power iteration: p_{t+1} = (1 - alpha) * e_seed + alpha * P^T * p_t
        var curr = FloatArray(n)
        var next = FloatArray(n)
        curr[seedIdx] = 1f
        val alpha = HIPPORAG_PPR_DAMPING
        val restart = 1f - alpha

        repeat(HIPPORAG_PPR_ITERATIONS) {
            next.fill(0f)
            next[seedIdx] = restart
            for (u in 0 until n) {
                val mass = curr[u]
                if (mass <= 1e-7f) continue
                val denom = outWeightSum[u]
                if (denom <= 0f) {
                    next[seedIdx] += alpha * mass
                    continue
                }
                val scale = (alpha * mass) / denom
                val targets = adjTargets[u]
                val weights = adjWeights[u]
                for (k in targets.indices) {
                    val v = targets[k]
                    next[v] += scale * weights[k] * specificity[v]
                }
            }
            val tmp = curr
            curr = next
            next = tmp
        }

        // Compute shortest hop distances (up to 3 hops) + highest-activation bridge parent
        val hops = IntArray(n) { -1 }
        val bridgeIdx = IntArray(n) { -1 }
        val queue = IntArray(n)
        var head = 0
        var tail = 0
        hops[seedIdx] = 0
        queue[tail++] = seedIdx
        while (head < tail) {
            val u = queue[head++]
            val nextHop = hops[u] + 1
            if (nextHop > 3) continue
            val targets = adjTargets[u]
            for (k in targets.indices) {
                val v = targets[k]
                if (hops[v] == -1) {
                    hops[v] = nextHop
                    bridgeIdx[v] = if (nextHop == 2) u else bridgeIdx[u]
                    queue[tail++] = v
                } else if (hops[v] == nextHop && nextHop == 2) {
                    val prevBridge = bridgeIdx[v]
                    if (prevBridge >= 0 && curr[u] > curr[prevBridge]) {
                        bridgeIdx[v] = u
                    }
                }
            }
        }

        // Collect top non-direct (2–3 hop) associative recalls, preferring content & semantic nodes
        val candidates = ArrayList<Int>(32)
        for (i in 0 until n) {
            if (directNeighbors[i]) continue
            if (hops[i] !in 2..3) continue
            if (curr[i] <= 1e-4f) continue
            if (nodes[i].kind == GraphNodeKind.CAMERA) continue
            candidates.add(i)
        }
        if (candidates.isEmpty()) return emptyList()

        candidates.sortByDescending { curr[it] }
        val top = candidates.take(maxResults)
        return top.map { idx ->
            val node = nodes[idx]
            val via = bridgeIdx[idx].takeIf { it in 0 until n }?.let { nodes[it] }
            AssociativeRecallHit(
                nodeId = node.id,
                label = node.label,
                kind = node.kind,
                score = curr[idx],
                hops = hops[idx],
                viaNodeId = via?.id,
                viaLabel = via?.label
            )
        }
    }

    /**
     * HippoRAG 2 + LightRAG **Multi-Seed Dual-Level Personalized PageRank** over the full
     * entity-passage graph:
     * - Combines local entity seed scores ([entitySeeds]) with passage/document seed scores
     *   ([passageSeeds], weighted by `w_chunk = 0.5`).
     * - Strictly filters out bi-temporally invalidated edges (`!rel.isActive`).
     * - Incorporates Cognee usage feedback reinforcement (`1 + 0.08 * ln(1 + usageCount)`).
     */
    fun computeMultiSeedDualLevelPpr(
        entities: List<GraphEntity>,
        relations: List<GraphRelation>,
        entitySeeds: Map<String, Float>,
        passageSeeds: Map<String, Float> = emptyMap(),
        passageWeight: Float = HIPPORAG_PASSAGE_WEIGHT,
        damping: Float = HIPPORAG_PPR_DAMPING,
        maxResults: Int = 20,
        excludeSeeds: Boolean = false
    ): List<AssociativeRecallHit> {
        val n = entities.size
        if (n < 2 || maxResults <= 0) return emptyList()

        val indexById = HashMap<String, Int>(n * 2)
        for (i in 0 until n) indexById[entities[i].id] = i

        val restartVec = FloatArray(n)
        val isSeed = BooleanArray(n)
        var seedSum = 0f
        for ((id, score) in entitySeeds) {
            val idx = indexById[id] ?: continue
            val w = score.coerceAtLeast(0f)
            if (w > 0f) {
                restartVec[idx] += w
                isSeed[idx] = true
                seedSum += w
            }
        }
        for ((id, score) in passageSeeds) {
            val idx = indexById[id] ?: continue
            val w = score.coerceAtLeast(0f) * passageWeight.coerceIn(0.1f, 2f)
            if (w > 0f) {
                restartVec[idx] += w
                isSeed[idx] = true
                seedSum += w
            }
        }
        if (seedSum <= 1e-7f) return emptyList()
        for (i in 0 until n) restartVec[i] /= seedSum

        val adjTargets = Array(n) { ArrayList<Int>(4) }
        val adjWeights = Array(n) { ArrayList<Float>(4) }
        for (rel in relations) {
            if (!rel.isActive) continue
            if (rel.relationType in LOW_SIGNAL_PPR_RELATIONS) continue
            val u = indexById[rel.sourceId] ?: continue
            val v = indexById[rel.targetId] ?: continue
            if (u == v) continue
            val usageBoost = 1f + 0.08f * ln(1.0 + rel.usageCount.coerceAtLeast(0).toDouble()).toFloat()
            val w = relationActivationWeight(rel.relationType, rel.weight) * usageBoost
            adjTargets[u].add(v)
            adjWeights[u].add(w)
            adjTargets[v].add(u)
            adjWeights[v].add(w)
        }

        val specificity = FloatArray(n) { i ->
            val deg = adjTargets[i].size
            if (deg == 0) 0f else (1.0 / (1.0 + ln(1.0 + deg.toDouble()))).toFloat()
        }

        val outWeightSum = FloatArray(n)
        for (u in 0 until n) {
            val targets = adjTargets[u]
            val weights = adjWeights[u]
            var sum = 0f
            for (k in targets.indices) {
                sum += weights[k] * specificity[targets[k]]
            }
            outWeightSum[u] = sum
        }

        val alpha = damping.coerceIn(0.1f, 0.9f)
        val restart = 1f - alpha
        var curr = restartVec.copyOf()
        var next = FloatArray(n)

        repeat(HIPPORAG_PPR_ITERATIONS) {
            for (i in 0 until n) next[i] = restart * restartVec[i]
            var danglingMass = 0f
            for (u in 0 until n) {
                val mass = curr[u]
                if (mass <= 1e-7f) continue
                val denom = outWeightSum[u]
                if (denom <= 0f) {
                    danglingMass += alpha * mass
                    continue
                }
                val scale = (alpha * mass) / denom
                val targets = adjTargets[u]
                val weights = adjWeights[u]
                for (k in targets.indices) {
                    val v = targets[k]
                    next[v] += scale * weights[k] * specificity[v]
                }
            }
            if (danglingMass > 0f) {
                for (i in 0 until n) {
                    if (restartVec[i] > 0f) next[i] += danglingMass * restartVec[i]
                }
            }
            val tmp = curr
            curr = next
            next = tmp
        }

        // Shortest hop distance from any seed for interpretability
        val hops = IntArray(n) { -1 }
        val bridgeIdx = IntArray(n) { -1 }
        val queue = IntArray(n)
        var head = 0
        var tail = 0
        for (i in 0 until n) {
            if (isSeed[i]) {
                hops[i] = 0
                queue[tail++] = i
            }
        }
        while (head < tail) {
            val u = queue[head++]
            val nextHop = hops[u] + 1
            if (nextHop > 3) continue
            for (v in adjTargets[u]) {
                if (hops[v] == -1) {
                    hops[v] = nextHop
                    bridgeIdx[v] = if (nextHop >= 2) u else -1
                    queue[tail++] = v
                }
            }
        }

        val candidates = ArrayList<Int>(n)
        for (i in 0 until n) {
            if (excludeSeeds && isSeed[i]) continue
            if (curr[i] <= 1e-4f) continue
            if (entities[i].kind == GraphNodeKind.CAMERA) continue
            candidates.add(i)
        }
        candidates.sortByDescending { curr[it] }

        return candidates.take(maxResults).map { idx ->
            val entity = entities[idx]
            val via = bridgeIdx[idx].takeIf { it in 0 until n }?.let { entities[it] }
            AssociativeRecallHit(
                nodeId = entity.id,
                label = entity.label,
                kind = entity.kind,
                score = curr[idx],
                hops = hops[idx].coerceAtLeast(0),
                viaNodeId = via?.id,
                viaLabel = via?.label
            )
        }
    }

    private fun relationActivationWeight(type: GraphRelationType, rawWeight: Float): Float {
        val base = rawWeight.coerceIn(0.15f, 1.5f)
        val semanticBoost = when (type) {
            GraphRelationType.SUPPORTS,
            GraphRelationType.CONTRADICTS,
            GraphRelationType.SUPERSEDES,
            GraphRelationType.CAUSES,
            GraphRelationType.PART_OF,
            GraphRelationType.DEPENDS_ON,
            GraphRelationType.WIKILINK,
            GraphRelationType.MEDIA_EMBED -> 1.35f
            GraphRelationType.FEATURES_PERSON,
            GraphRelationType.SIMILAR_TO,
            GraphRelationType.AUTHORED_BY,
            GraphRelationType.RELATES_TO -> 1.1f
            GraphRelationType.TAKEN_AT,
            GraphRelationType.MENTIONS_DATE,
            GraphRelationType.APPEARS_IN -> 0.85f
            GraphRelationType.TAKEN_ON,
            GraphRelationType.TAGGED_WITH -> 0.45f
            GraphRelationType.CO_OCCURS,
            GraphRelationType.CAPTURED_WITH -> 0.1f
        }
        return base * semanticBoost
    }
}
