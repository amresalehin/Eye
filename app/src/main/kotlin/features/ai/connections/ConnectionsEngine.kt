package com.amresalehin.emre.ai.connections

import com.amresalehin.emre.notes.KnowledgeUri
import kotlin.math.ln
import kotlin.math.max

/**
 * Pure-Kotlin 2D Visual Knowledge Graph snapshot builder, Project/Folder inheritance scoping,
 * and Ask Emre subgraph prompt engine. Delegates layouts to [ConnectionsLayoutAlgorithms]
 * and search/community detection to [ConnectionsCommunityEngine].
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

    private val GENERIC_KIND_LABELS = setOf(
        "concept", "concepts", "entity", "entities", "topic", "topics",
        "item", "items", "node", "nodes", "other", "general", "misc", "unknown"
    )

    fun buildSnapshot(
        entities: List<GraphEntity>,
        relations: List<GraphRelation>,
        layout: VisualGraphLayout = VisualGraphLayout.FREE,
        enabledKinds: Set<GraphNodeKind>,
        folderScope: String? = null,
        selectedKindLabel: String? = null,
        clusterEntityIds: Set<String>? = null,
        focusNodeId: String? = null,
        scope: VisualGraphScope = VisualGraphScope.ALL,
        pinnedPositions: Map<String, Pair<Float, Float>> = emptyMap(),
        linkFilter: VisualLinkFilter = VisualLinkFilter.SIGNAL
    ): VisualGraphSnapshot {
        val kindCounts = LinkedHashMap<GraphNodeKind, Int>()
        val kindLabelCounts = LinkedHashMap<String, Int>()
        val folderCounts = HashMap<String, Int>()
        val entityFolders = HashMap<String, String?>(entities.size)

        for (entity in entities) {
            kindCounts[entity.kind] = (kindCounts[entity.kind] ?: 0) + 1
            val rawLabel = entity.kindLabel.trim()
            if (rawLabel.isNotEmpty() && rawLabel.lowercase() !in GENERIC_KIND_LABELS) {
                val normalized = rawLabel.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
                kindLabelCounts[normalized] = (kindLabelCounts[normalized] ?: 0) + 1
            }
            val folder = extractFolderScope(entity)
            entityFolders[entity.id] = folder
            if (!folder.isNullOrBlank()) {
                folderCounts[folder] = (folderCounts[folder] ?: 0) + 1
            }
        }

        val availableKindLabels = kindLabelCounts.entries
            .filter { it.value >= 2 }
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key.lowercase() })
            .map { it.key to it.value }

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
                availableKindLabels = availableKindLabels,
                availableFolders = availableFolders
            )
        }

        // 0a. Optional Emergent Community Cluster filter
        val clusterFiltered: List<GraphEntity> = if (clusterEntityIds.isNullOrEmpty()) {
            entities
        } else {
            entities.filter { it.id in clusterEntityIds || it.id == focusNodeId }
        }

        // 0b. Optional Folder/Project Inheritance filter: keep entities in that folder + their 1-hop linked entities
        val folderFiltered: List<GraphEntity> = if (folderScope.isNullOrBlank()) {
            clusterFiltered
        } else {
            val directIds = HashSet<String>()
            for (e in clusterFiltered) {
                if (entityFolders[e.id].equals(folderScope, ignoreCase = true) || e.id == focusNodeId) {
                    directIds.add(e.id)
                }
            }
            val inheritedIds = HashSet<String>(directIds)
            for (rel in relations) {
                if (rel.sourceId in directIds) inheritedIds.add(rel.targetId)
                if (rel.targetId in directIds) inheritedIds.add(rel.sourceId)
            }
            clusterFiltered.filter { it.id in inheritedIds }
        }

        // 0c. Optional Emergent KindLabel filter (e.g. Medication, Article, Project)
        val labelFiltered: List<GraphEntity> = if (selectedKindLabel.isNullOrBlank()) {
            folderFiltered
        } else {
            folderFiltered.filter {
                it.kindLabel.trim().equals(selectedKindLabel.trim(), ignoreCase = true) || it.id == focusNodeId
            }
        }

        // 1. Filter by enabled kinds (empty set = all kinds enabled)
        val kindFilterActive = enabledKinds.isNotEmpty()
        val filteredByKind = if (!kindFilterActive) {
            labelFiltered
        } else {
            labelFiltered.filter { it.kind in enabledKinds || it.id == focusNodeId }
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
                availableKindLabels = availableKindLabels,
                availableFolders = availableFolders
            )
        }

        val kindAllowedIds = HashSet<String>(filteredByKind.size * 2)
        for (e in filteredByKind) kindAllowedIds.add(e.id)

        val rawAdjacency = HashMap<String, MutableList<String>>(filteredByKind.size)
        val validEdges = ArrayList<GraphRelation>(relations.size.coerceAtLeast(16))
        val degreeMap = HashMap<String, Int>(filteredByKind.size)
        for (rel in relations) {
            if (!rel.isActive) continue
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
            // Preserve distinct emergent predicates between the same pair so parallel meanings reinforce closeness
            val predKey = rel.predicateLabel.trim().lowercase()
            val key = "${rel.sourceId}->${rel.targetId}:${rel.relationType.wire}:$predKey"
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
        val adjWeights = Array(n) { ArrayList<Float>() }
        val outAdjIdx = Array(n) { ArrayList<Int>() }
        val inDegree = IntArray(n)
        val degrees = IntArray(n)
        for (e in keptEdges) {
            val u = indexById[e.sourceId] ?: continue
            val v = indexById[e.targetId] ?: continue
            adjIdx[u].add(v)
            adjWeights[u].add(e.weight)
            adjIdx[v].add(u)
            adjWeights[v].add(e.weight)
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

        // Deterministic multi-level Leiden community detection for natural community hulls & bridges.
        val communities = ConnectionsCommunityEngine.detectCommunitiesLeiden(n, adjIdx, adjWeights)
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

        val xs = FloatArray(n)
        val ys = FloatArray(n)

        ConnectionsLayoutAlgorithms.computeForceCentered(
            n = n,
            adj = adjIdx,
            adjWeights = adjWeights,
            degrees = degrees,
            levels = levels,
            radii = radii,
            xs = xs,
            ys = ys,
            communities = communities,
            separateCommunities = false
        )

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

        val clusters = ConnectionsCommunityEngine.buildCommunityClusters(nodes)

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
            availableKindLabels = availableKindLabels,
            availableFolders = availableFolders,
            clusters = clusters
        )
    }

    fun searchNodes(nodes: List<VisualGraphNode>, query: String): List<String> =
        ConnectionsCommunityEngine.searchNodes(nodes, query)

    fun findShortestPath(
        edges: List<VisualGraphEdge>,
        startId: String,
        endId: String
    ): List<String> = ConnectionsCommunityEngine.findShortestPath(edges, startId, endId)
}
