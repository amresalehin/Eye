package com.amresalehin.emre.ai.connections

import com.amresalehin.emre.notes.KnowledgeUri
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 2D layout algorithms ported from RobRoyce/knowledge's Cytoscape GraphLayouts
 * (`graph.layouts.ts`) into pure native Kotlin for smooth 60/120fps Android Compose Canvas rendering.
 */
enum class VisualGraphLayout(val label: String) {
    CENTERED("Centered"),
    HIERARCHICAL("Hierarchical"),
    BREADTH_FIRST("Tree"),
    CONCENTRIC("Concentric"),
    CIRCULAR("Circular"),
    CLUSTER("Cluster")
}

/**
 * Ego-graph scoping depth modeled after RobRoyce/knowledge's scoped project views.
 */
enum class VisualGraphScope(val label: String, val maxHops: Int) {
    ALL("All", Int.MAX_VALUE),
    ONE_HOP("1-Hop", 1),
    TWO_HOP("2-Hop", 2)
}

enum class VisualLinkFilter(val label: String) {
    SIGNAL("Signal"),
    SEMANTIC("Semantic"),
    ALL("All")
}

data class VisualGraphNode(
    val id: String,
    val kind: GraphNodeKind,
    val label: String,
    val description: String,
    val sourceUri: String,
    val folderScope: String?,
    val timestampMillis: Long,
    val x: Float,
    val y: Float,
    val radius: Float,
    val degree: Int,
    val level: Int,
    val isHub: Boolean,
    val communityId: Int = 0,
    val isBridge: Boolean = false,
    val isPinned: Boolean = false,
    val kindLabel: String = ""
)

data class VisualGraphEdge(
    val sourceId: String,
    val targetId: String,
    val relationType: GraphRelationType,
    val weight: Float,
    val description: String,
    val predicateLabel: String = ""
)

data class VisualGraphBounds(
    val minX: Float,
    val maxX: Float,
    val minY: Float,
    val maxY: Float
) {
    val width: Float get() = (maxX - minX).coerceAtLeast(1f)
    val height: Float get() = (maxY - minY).coerceAtLeast(1f)
    val centerX: Float get() = (minX + maxX) * 0.5f
    val centerY: Float get() = (minY + maxY) * 0.5f
}

data class VisualGraphCluster(
    val id: Int,
    val label: String,
    val nodeCount: Int,
    val centerX: Float,
    val centerY: Float,
    val hullPoints: List<Pair<Float, Float>>,
    val summary: String = "",
    val isAiLabeled: Boolean = false
)

data class VisualGraphSnapshot(
    val layout: VisualGraphLayout,
    val nodes: List<VisualGraphNode>,
    val edges: List<VisualGraphEdge>,
    val bounds: VisualGraphBounds,
    val totalEntityCount: Int,
    val totalRelationCount: Int,
    val kindCounts: Map<GraphNodeKind, Int>,
    val availableFolders: List<Pair<String, Int>> = emptyList(),
    val clusters: List<VisualGraphCluster> = emptyList()
)

/**
 * Pure-Kotlin 2D Visual Knowledge Graph layout, Project/Folder inheritance scoping,
 * search, shortest-path, and Ask Emre subgraph prompt engine.
 */
object VisualKnowledgeGraphEngine {

    private const val MAX_RENDER_NODES = Int.MAX_VALUE
    private const val MAX_RENDER_EDGES = Int.MAX_VALUE

    private val SEMANTIC_LINK_TYPES = setOf(
        GraphRelationType.SUPPORTS,
        GraphRelationType.CONTRADICTS,
        GraphRelationType.SUPERSEDES,
        GraphRelationType.CAUSES,
        GraphRelationType.PART_OF,
        GraphRelationType.DEPENDS_ON,
        GraphRelationType.AUTHORED_BY,
        GraphRelationType.RELATES_TO,
        GraphRelationType.SIMILAR_TO,
        GraphRelationType.WIKILINK,
        GraphRelationType.MEDIA_EMBED
    )

    fun formatNodeKindLabel(node: VisualGraphNode): String =
        node.kindLabel.trim().takeIf { it.isNotBlank() }
            ?.replaceFirstChar { it.uppercase() }
            ?: formatKindSingular(node.kind)

    fun formatEdgeLabel(edge: VisualGraphEdge): String =
        formatPredicateOrType(edge.predicateLabel, edge.relationType)

    fun formatPredicateOrType(predicateLabel: String, type: GraphRelationType): String =
        predicateLabel.trim().takeIf { it.isNotBlank() } ?: formatRelationLabel(type)

    fun formatRelationLabel(type: GraphRelationType): String = when (type) {
        GraphRelationType.TAKEN_ON -> "taken on"
        GraphRelationType.TAKEN_AT -> "taken at"
        GraphRelationType.CAPTURED_WITH -> "camera"
        GraphRelationType.FEATURES_PERSON -> "person"
        GraphRelationType.APPEARS_IN -> "appears in"
        GraphRelationType.WIKILINK -> "links to"
        GraphRelationType.MEDIA_EMBED -> "embeds"
        GraphRelationType.MENTIONS_DATE -> "mentions date"
        GraphRelationType.TAGGED_WITH -> "tagged"
        GraphRelationType.CO_OCCURS -> "co-occurs"
        GraphRelationType.PART_OF -> "part of"
        GraphRelationType.CAUSES -> "causes"
        GraphRelationType.RELATES_TO -> "relates to"
        GraphRelationType.AUTHORED_BY -> "authored by"
        GraphRelationType.CONTRADICTS -> "contradicts"
        GraphRelationType.DEPENDS_ON -> "depends on"
        GraphRelationType.SUPPORTS -> "supports"
        GraphRelationType.SUPERSEDES -> "supersedes"
        GraphRelationType.SIMILAR_TO -> "similar to"
    }

    fun formatKindLabel(kind: GraphNodeKind): String = when (kind) {
        GraphNodeKind.PHOTO -> "Photos"
        GraphNodeKind.NOTE -> "Notes"
        GraphNodeKind.PERSON -> "People"
        GraphNodeKind.LOCATION -> "Places"
        GraphNodeKind.DATE -> "Dates"
        GraphNodeKind.CAMERA -> "Cameras"
        GraphNodeKind.EVENT -> "Events"
        GraphNodeKind.CONCEPT -> "Concepts"
        GraphNodeKind.TAG -> "Tags"
        GraphNodeKind.WEB_CLIP -> "Web"
        GraphNodeKind.FILE -> "Files"
    }

    fun formatKindSingular(kind: GraphNodeKind): String = when (kind) {
        GraphNodeKind.PHOTO -> "Photo"
        GraphNodeKind.NOTE -> "Note"
        GraphNodeKind.PERSON -> "Person"
        GraphNodeKind.LOCATION -> "Place"
        GraphNodeKind.DATE -> "Date"
        GraphNodeKind.CAMERA -> "Camera"
        GraphNodeKind.EVENT -> "Event"
        GraphNodeKind.CONCEPT -> "Concept"
        GraphNodeKind.TAG -> "Tag"
        GraphNodeKind.WEB_CLIP -> "Web clip"
        GraphNodeKind.FILE -> "File"
    }

    /**
     * Derives a clean project/folder scope label from an entity's source URI or ID
     * (e.g., `/storage/emulated/0/Documents/Medical/Renal.md` -> `Medical`).
     */
    fun extractFolderScope(entity: GraphEntity): String? {
        val candidate = entity.sourceUri.ifBlank { entity.id }
        val localPath = KnowledgeUri.extractLocalPath(candidate)
            ?: candidate.takeIf { it.startsWith("/") }
        if (!localPath.isNullOrBlank()) {
            val parts = localPath.replace('\\', '/').trim('/').split('/')
            if (parts.size >= 2) {
                val parent = parts[parts.size - 2].trim()
                if (parent.isNotBlank() && parent !in setOf("0", "emulated", "storage", "sdcard")) {
                    return parent
                }
            }
        }
        val webUrl = KnowledgeUri.extractWebUrl(candidate)
        if (!webUrl.isNullOrBlank()) return "Web Clips"
        return null
    }

    /**
     * Builds a grounded prompt summarizing a focused node and its neighborhood
     * for one-tap handoff into Ask Emre.
     */
    fun buildAskEmreSubgraphPrompt(
        focus: VisualGraphNode,
        neighbors: List<Pair<VisualGraphNode, GraphRelationType>>
    ): String = buildString {
        append("Analyze my knowledge graph around ")
        append(formatKindSingular(focus.kind).lowercase())
        append(" \"")
        append(focus.label)
        append("\"")
        if (focus.description.isNotBlank()) {
            append(" (")
            append(focus.description.take(160))
            append(")")
        }
        appendLine(".")
        if (neighbors.isNotEmpty()) {
            appendLine("Connected nodes in my storage:")
            for ((nb, rel) in neighbors) {
                append("- [")
                append(formatRelationLabel(rel))
                append("] ")
                append(nb.label)
                append(" (")
                append(formatKindSingular(nb.kind))
                appendLine(")")
            }
        }
        append("Summarize how these items connect and surface any key insights or gaps.")
    }

    /**
     * Synthesizes a compact Microsoft GraphRAG-style global briefing across all detected
     * topic communities, bridge nodes, and cross-cluster relations for vault-wide Ask Emre queries.
     */
    fun buildGlobalGraphRagPrompt(
        clusters: List<VisualGraphCluster>,
        nodes: List<VisualGraphNode>,
        edges: List<VisualGraphEdge>,
        folderScope: String? = null
    ): String = buildString {
        appendLine("Analyze the global structure of my personal Knowledge Graph${if (!folderScope.isNullOrBlank()) " (Project: $folderScope)" else ""}:")
        appendLine("- Visible entities: ${nodes.size} · Connections: ${edges.size} · Detected communities: ${clusters.size}")
        if (clusters.isNotEmpty()) {
            appendLine()
            appendLine("Topic Communities:")
            val nodesByComm = nodes.groupBy { it.communityId }
            for (c in clusters) {
                val members = nodesByComm[c.id].orEmpty().sortedByDescending { it.degree }
                val hubs = members.joinToString(", ") { "${it.label} (${formatKindSingular(it.kind)})" }
                appendLine("- [${c.label}] (${c.nodeCount} nodes): $hubs")
            }
        }
        val bridges = nodes.filter { it.isBridge }.sortedByDescending { it.degree }
        if (bridges.isNotEmpty()) {
            appendLine()
            appendLine("Key Bridge Entities connecting different communities:")
            for (b in bridges) {
                appendLine("- ${b.label} (${formatKindSingular(b.kind)}, ${b.degree} links)")
            }
        }
        val nodeById = nodes.associateBy { it.id }
        val crossEdges = edges.asSequence()
            .filter { e ->
                val a = nodeById[e.sourceId]
                val b = nodeById[e.targetId]
                a != null && b != null && a.communityId != b.communityId
            }
            .sortedByDescending { it.weight }
            .toList()
        if (crossEdges.isNotEmpty()) {
            appendLine()
            appendLine("Notable Cross-Community Links:")
            for (e in crossEdges) {
                val a = nodeById[e.sourceId] ?: continue
                val b = nodeById[e.targetId] ?: continue
                appendLine("- ${a.label} —[${formatEdgeLabel(e)}]→ ${b.label}")
            }
        }
        appendLine()
        append("Summarize the overarching themes, how these communities connect through the bridge entities, and any surprising patterns or missing links worth exploring.")
    }

    fun buildSnapshot(
        entities: List<GraphEntity>,
        relations: List<GraphRelation>,
        layout: VisualGraphLayout,
        enabledKinds: Set<GraphNodeKind>,
        folderScope: String? = null,
        focusNodeId: String? = null,
        scope: VisualGraphScope = VisualGraphScope.ALL,
        pinnedPositions: Map<String, Pair<Float, Float>> = emptyMap(),
        linkFilter: VisualLinkFilter = VisualLinkFilter.SIGNAL
    ): VisualGraphSnapshot {
        val kindCounts = LinkedHashMap<GraphNodeKind, Int>()
        val folderCounts = HashMap<String, Int>()
        val entityFolders = HashMap<String, String?>(entities.size)

        for (entity in entities) {
            kindCounts[entity.kind] = (kindCounts[entity.kind] ?: 0) + 1
            val folder = extractFolderScope(entity)
            entityFolders[entity.id] = folder
            if (!folder.isNullOrBlank()) {
                folderCounts[folder] = (folderCounts[folder] ?: 0) + 1
            }
        }

        val availableFolders = folderCounts.entries
            .filter { it.value >= 2 }
            .sortedByDescending { it.value }
            .map { it.key to it.value }

        if (entities.isEmpty()) {
            return VisualGraphSnapshot(
                layout = layout,
                nodes = emptyList(),
                edges = emptyList(),
                bounds = VisualGraphBounds(-100f, 100f, -100f, 100f),
                totalEntityCount = 0,
                totalRelationCount = 0,
                kindCounts = kindCounts,
                availableFolders = availableFolders
            )
        }

        // 0. Optional Folder/Project Inheritance filter: keep entities in that folder + their 1-hop linked concepts/entities
        val folderFiltered: List<GraphEntity> = if (folderScope.isNullOrBlank()) {
            entities
        } else {
            val directIds = HashSet<String>()
            for (e in entities) {
                if (entityFolders[e.id].equals(folderScope, ignoreCase = true) || e.id == focusNodeId) {
                    directIds.add(e.id)
                }
            }
            val inheritedIds = HashSet<String>(directIds)
            for (rel in relations) {
                if (rel.sourceId in directIds) inheritedIds.add(rel.targetId)
                if (rel.targetId in directIds) inheritedIds.add(rel.sourceId)
            }
            entities.filter { it.id in inheritedIds }
        }

        // 1. Filter by enabled kinds (empty set = all kinds enabled)
        val kindFilterActive = enabledKinds.isNotEmpty()
        val filteredByKind = if (!kindFilterActive) {
            folderFiltered
        } else {
            folderFiltered.filter { it.kind in enabledKinds || it.id == focusNodeId }
        }
        if (filteredByKind.isEmpty()) {
            return VisualGraphSnapshot(
                layout = layout,
                nodes = emptyList(),
                edges = emptyList(),
                bounds = VisualGraphBounds(-100f, 100f, -100f, 100f),
                totalEntityCount = entities.size,
                totalRelationCount = relations.size,
                kindCounts = kindCounts,
                availableFolders = availableFolders
            )
        }

        val kindAllowedIds = HashSet<String>(filteredByKind.size * 2)
        for (e in filteredByKind) kindAllowedIds.add(e.id)

        val rawAdjacency = HashMap<String, MutableList<String>>(filteredByKind.size)
        val validEdges = ArrayList<GraphRelation>(relations.size.coerceAtLeast(16))
        val degreeMap = HashMap<String, Int>(filteredByKind.size)
        for (rel in relations) {
            if (rel.sourceId == rel.targetId) continue
            if (rel.sourceId !in kindAllowedIds || rel.targetId !in kindAllowedIds) continue
            val passesLinkFilter = when (linkFilter) {
                VisualLinkFilter.ALL -> true
                VisualLinkFilter.SIGNAL -> rel.relationType != GraphRelationType.CO_OCCURS &&
                    rel.relationType != GraphRelationType.CAPTURED_WITH
                VisualLinkFilter.SEMANTIC -> rel.relationType in SEMANTIC_LINK_TYPES
            }
            if (!passesLinkFilter) continue
            validEdges.add(rel)
            rawAdjacency.getOrPut(rel.sourceId) { ArrayList() }.add(rel.targetId)
            rawAdjacency.getOrPut(rel.targetId) { ArrayList() }.add(rel.sourceId)
            degreeMap[rel.sourceId] = (degreeMap[rel.sourceId] ?: 0) + 1
            degreeMap[rel.targetId] = (degreeMap[rel.targetId] ?: 0) + 1
        }

        // 2. Optional Ego-Graph scoping (1-Hop / 2-Hop around focusNodeId)
        val scopedEntities: List<GraphEntity>
        val effectiveFocusId = focusNodeId?.takeIf { it in kindAllowedIds }
        if (effectiveFocusId != null && scope != VisualGraphScope.ALL) {
            val allowedEgo = HashSet<String>()
            val queue = ArrayDeque<Pair<String, Int>>()
            allowedEgo.add(effectiveFocusId)
            queue.addLast(effectiveFocusId to 0)
            while (queue.isNotEmpty()) {
                val (curr, depth) = queue.removeFirst()
                if (depth >= scope.maxHops) continue
                for (next in rawAdjacency[curr].orEmpty()) {
                    if (allowedEgo.add(next)) {
                        queue.addLast(next to (depth + 1))
                    }
                }
            }
            scopedEntities = filteredByKind.filter { it.id in allowedEgo }
        } else {
            scopedEntities = filteredByKind
        }

        // 3. Cap to top MAX_RENDER_NODES by priority (focused > degree > non-photo hubs > recency)
        val keptEntities = if (scopedEntities.size <= MAX_RENDER_NODES) {
            scopedEntities
        } else {
            scopedEntities.sortedWith(
                compareByDescending<GraphEntity> { it.id == effectiveFocusId }
                    .thenByDescending { degreeMap[it.id] ?: 0 }
                    .thenByDescending { it.kind != GraphNodeKind.PHOTO }
                    .thenByDescending { it.timestampMillis }
            ).take(MAX_RENDER_NODES)
        }

        val keptIds = HashSet<String>(keptEntities.size * 2)
        for (e in keptEntities) keptIds.add(e.id)

        val seenEdgeKeys = HashSet<String>(validEdges.size)
        val keptEdges = ArrayList<VisualGraphEdge>(validEdges.size.coerceAtLeast(16))
        val sortedEdges = if (validEdges.size > MAX_RENDER_EDGES) {
            validEdges.sortedWith(
                compareByDescending<GraphRelation> {
                    effectiveFocusId != null && (it.sourceId == effectiveFocusId || it.targetId == effectiveFocusId)
                }.thenByDescending { it.weight }
            )
        } else {
            validEdges
        }
        for (rel in sortedEdges) {
            if (keptEdges.size >= MAX_RENDER_EDGES) break
            if (rel.sourceId !in keptIds || rel.targetId !in keptIds) continue
            val key = "${rel.sourceId}->${rel.targetId}:${rel.relationType.wire}"
            if (seenEdgeKeys.add(key)) {
                keptEdges.add(
                    VisualGraphEdge(
                        sourceId = rel.sourceId,
                        targetId = rel.targetId,
                        relationType = rel.relationType,
                        weight = rel.weight,
                        description = rel.description,
                        predicateLabel = rel.predicateLabel
                    )
                )
            }
        }

        val n = keptEntities.size
        val indexById = HashMap<String, Int>(n * 2)
        for (i in 0 until n) indexById[keptEntities[i].id] = i

        val adjIdx = Array(n) { ArrayList<Int>() }
        val outAdjIdx = Array(n) { ArrayList<Int>() }
        val inDegree = IntArray(n)
        val degrees = IntArray(n)
        for (e in keptEdges) {
            val u = indexById[e.sourceId] ?: continue
            val v = indexById[e.targetId] ?: continue
            adjIdx[u].add(v)
            adjIdx[v].add(u)
            outAdjIdx[u].add(v)
            inDegree[v]++
            degrees[u]++
            degrees[v]++
        }

        val rootIdx = effectiveFocusId?.let { indexById[it] }
            ?: (0 until n).maxByOrNull { degrees[it] } ?: 0
        val levels = IntArray(n) { -1 }
        run {
            val q = IntArray(n)
            var head = 0
            var tail = 0
            levels[rootIdx] = 0
            q[tail++] = rootIdx
            while (head < tail) {
                val u = q[head++]
                val nextLvl = levels[u] + 1
                for (v in adjIdx[u]) {
                    if (levels[v] == -1) {
                        levels[v] = nextLvl
                        q[tail++] = v
                    }
                }
            }
            val maxLvl = levels.maxOrNull()?.coerceAtLeast(0) ?: 0
            for (i in 0 until n) {
                if (levels[i] == -1) levels[i] = maxLvl + 1
            }
        }

        val maxDeg = degrees.maxOrNull()?.coerceAtLeast(1) ?: 1
        val hubThreshold = max(3, (maxDeg * 0.45f).toInt())
        val radii = FloatArray(n) { i ->
            val degFactor = ln((degrees[i] + 1).toDouble()).toFloat()
            val base = when (keptEntities[i].kind) {
                GraphNodeKind.NOTE, GraphNodeKind.CONCEPT, GraphNodeKind.PERSON -> 15f
                GraphNodeKind.PHOTO -> 12f
                else -> 13.5f
            }
            (base + degFactor * 4.2f).coerceIn(11f, 30f)
        }

        val xs = FloatArray(n)
        val ys = FloatArray(n)

        when (layout) {
            VisualGraphLayout.CENTERED,
            VisualGraphLayout.CLUSTER -> computeForceCentered(n, adjIdx, degrees, levels, radii, xs, ys)
            VisualGraphLayout.HIERARCHICAL -> computeHierarchical(n, outAdjIdx, adjIdx, inDegree, degrees, xs, ys)
            VisualGraphLayout.BREADTH_FIRST -> computeBreadthFirst(n, levels, degrees, xs, ys)
            VisualGraphLayout.CONCENTRIC -> computeConcentric(n, degrees, levels, rootIdx, xs, ys)
            VisualGraphLayout.CIRCULAR -> computeCircular(n, keptEntities, degrees, xs, ys)
        }

        // Fast primitive-array Label Propagation community detection + bridge detection (< 2 ms)
        val communities = detectCommunitiesLabelPropagation(n, adjIdx, degrees)
        val isBridgeArr = BooleanArray(n)
        for (i in 0 until n) {
            if (degrees[i] < 3) continue
            val myComm = communities[i]
            var otherComm = -1
            var distinctOther = 0
            val nbrs = adjIdx[i]
            for (k in nbrs.indices) {
                val c = communities[nbrs[k]]
                if (c != myComm && c != otherComm) {
                    otherComm = c
                    distinctOther++
                    if (distinctOther >= 2) break
                }
            }
            if (distinctOther >= 1) isBridgeArr[i] = true
        }

        var minX = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY

        val nodes = ArrayList<VisualGraphNode>(n)
        for (i in 0 until n) {
            val e = keptEntities[i]
            val pinned = pinnedPositions[e.id]
            val x = pinned?.first ?: xs[i]
            val y = pinned?.second ?: ys[i]
            val r = radii[i]
            if (x - r < minX) minX = x - r
            if (x + r > maxX) maxX = x + r
            if (y - r < minY) minY = y - r
            if (y + r > maxY) maxY = y + r
            nodes.add(
                VisualGraphNode(
                    id = e.id,
                    kind = e.kind,
                    label = e.label.ifBlank { e.id.substringAfterLast('/') },
                    description = e.description,
                    sourceUri = e.sourceUri,
                    folderScope = entityFolders[e.id],
                    timestampMillis = e.timestampMillis,
                    x = x,
                    y = y,
                    radius = r,
                    degree = degrees[i],
                    level = levels[i],
                    isHub = degrees[i] >= hubThreshold || i == rootIdx,
                    communityId = communities[i],
                    isBridge = isBridgeArr[i],
                    isPinned = pinned != null,
                    kindLabel = e.kindLabel
                )
            )
        }

        val clusters = if (layout == VisualGraphLayout.CENTERED || layout == VisualGraphLayout.CLUSTER) {
            buildCommunityClusters(nodes)
        } else {
            emptyList()
        }

        val pad = 48f
        val bounds = if (minX.isFinite() && maxX.isFinite()) {
            VisualGraphBounds(minX - pad, maxX + pad, minY - pad, maxY + pad)
        } else {
            VisualGraphBounds(-100f, 100f, -100f, 100f)
        }

        return VisualGraphSnapshot(
            layout = layout,
            nodes = nodes,
            edges = keptEdges,
            bounds = bounds,
            totalEntityCount = entities.size,
            totalRelationCount = relations.size,
            kindCounts = kindCounts,
            availableFolders = availableFolders,
            clusters = clusters
        )
    }

    fun searchNodes(nodes: List<VisualGraphNode>, query: String): List<String> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return emptyList()
        return nodes.asSequence()
            .mapNotNull { node ->
                val lbl = node.label.lowercase()
                val desc = node.description.lowercase()
                val kind = formatKindSingular(node.kind).lowercase()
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

    private fun computeForceCentered(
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

    private fun computeHierarchical(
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

    private fun computeBreadthFirst(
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

    private fun computeConcentric(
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

    private fun computeCircular(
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

    private fun recenter(n: Int, xs: FloatArray, ys: FloatArray) {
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

    /**
     * Lightweight deterministic Label Propagation on primitive IntArrays (10 iterations).
     * Runs in < 2 ms for 1,200 nodes with zero heap churn inside the inner loop.
     */
    private fun detectCommunitiesLabelPropagation(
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

    private fun buildCommunityClusters(nodes: List<VisualGraphNode>): List<VisualGraphCluster> {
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
    private fun convexHull(points: List<Pair<Float, Float>>): List<Pair<Float, Float>> {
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
