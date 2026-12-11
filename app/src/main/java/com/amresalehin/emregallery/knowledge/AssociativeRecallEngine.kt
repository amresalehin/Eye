package com.amresalehin.emregallery.knowledge

import android.content.Context
import com.amresalehin.emregallery.data.FuzzySearchMatcher
import com.amresalehin.emregallery.semantic.SemanticEmbeddingStore
import com.amresalehin.emregallery.semantic.SemanticIndexingSettings
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

/**
 * Human-like associative recall via Spreading Activation over [KnowledgeGraphStore].
 *
 * Given a natural-language query or a seed media item, activates matching nodes and propagates
 * activation across 1-2 hops with edge-weight attenuation and hub dampening (`1 / sqrt(degree)`),
 * surfacing interconnected concepts, episodes, people, places, notes, and related memories
 * together with human-readable association explanations.
 */
class AssociativeRecallEngine(
    private val store: KnowledgeGraphStore,
    private val context: Context? = null
) {

    /**
     * Runs spreading-activation recall for a free-text query.
     */
    fun recallForQuery(
        query: String,
        maxConcepts: Int = 18,
        maxMedia: Int = 36,
        reinforceRecalled: Boolean = false,
        nowMillis: Long = System.currentTimeMillis()
    ): AssociativeRecallResult {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            return AssociativeRecallResult(
                query = "",
                activatedConcepts = emptyList(),
                activatedMedia = emptyList(),
                relatedInsights = store.getInsights(limit = 12)
            )
        }

        val queryTokens = trimmed
            .lowercase(Locale.ROOT)
            .split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.length >= 2 }
            .distinct()

        val activations = HashMap<String, MutableActivation>()
        val mutedUris = store.getMutedMediaUris()

        // Step 1a: Uncapped FTS4 + LIKE + alias seed lookup across kg_nodes and kg_aliases
        val ftsMatchedMap = store.searchNodeIdsByText(trimmed, queryTokens, limit = 160)
        val ftsNodes = if (ftsMatchedMap.isNotEmpty()) {
            store.getNodesByIds(ftsMatchedMap.keys)
        } else {
            emptyMap()
        }
        for ((nodeId, matchedAlias) in ftsMatchedMap) {
            val node = ftsNodes[nodeId] ?: continue
            if (node.isMuted || node.type == KnowledgeNodeType.MEDIA) continue
            val directScore = scoreNodeMatch(node, trimmed, queryTokens)
            val aliasScore = if (matchedAlias.isNotBlank()) {
                scoreTextMatch(matchedAlias, trimmed, queryTokens) * 0.96f
            } else 0f
            val bestScore = maxOf(directScore, aliasScore)
            if (bestScore < MIN_SEED_SCORE) continue
            val baseActivation = bestScore * (0.65f + 0.35f * KnowledgeMemoryDynamics.normalizedSalience(node.effectiveActivation(nowMillis)))
            val reason = if (matchedAlias.isNotBlank() && aliasScore > directScore) {
                "Alias match ($matchedAlias)"
            } else {
                "Direct match"
            }
            activations[node.id] = MutableActivation(
                node = node,
                score = baseActivation,
                hop = 0,
                reason = reason
            )
        }

        // Step 1b: Fuzzy fallback over top active nodes when FTS yields few hits (handles typos)
        if (activations.size < 8) {
            val candidateNodes = store.getAllNonMediaNodes(limit = 600)
            for (node in candidateNodes) {
                if (node.isMuted || node.id in activations) continue
                val matchScore = scoreNodeMatch(node, trimmed, queryTokens)
                if (matchScore >= MIN_SEED_SCORE) {
                    val baseActivation = matchScore * (0.65f + 0.35f * KnowledgeMemoryDynamics.normalizedSalience(node.effectiveActivation(nowMillis)))
                    activations[node.id] = MutableActivation(
                        node = node,
                        score = baseActivation,
                        hop = 0,
                        reason = "Direct match"
                    )
                }
            }
        }

        // Step 1c: Grounded claim & verbatim evidence matching
        val matchedClaims = store.searchGroundedClaims(trimmed, queryTokens, limit = 16)
        if (matchedClaims.isNotEmpty()) {
            val claimNodeIds = matchedClaims.flatMap { (gc, _) ->
                listOfNotNull(
                    gc.claim.subjectNodeId,
                    gc.claim.objectNodeId,
                    KnowledgeMemoryDynamics.canonicalNodeId(KnowledgeNodeType.MEDIA, gc.claim.mediaUri)
                )
            }.distinct()
            val claimNodes = store.getNodesByIds(claimNodeIds)
            for ((gc, claimScore) in matchedClaims) {
                if (gc.claim.mediaUri in mutedUris) continue
                val reason = "Grounded fact: ${gc.claim.claimText.take(70)}"
                val subj = claimNodes[gc.claim.subjectNodeId]
                if (subj != null && !subj.isMuted) {
                    val existing = activations[subj.id]
                    val boost = claimScore * 0.92f
                    if (existing == null) {
                        activations[subj.id] = MutableActivation(subj, boost, 0, reason)
                    } else {
                        existing.score += boost * 0.6f
                    }
                }
                val obj = gc.claim.objectNodeId?.let { claimNodes[it] }
                if (obj != null && !obj.isMuted) {
                    val existing = activations[obj.id]
                    val boost = claimScore * 0.80f
                    if (existing == null) {
                        activations[obj.id] = MutableActivation(obj, boost, 1, reason)
                    } else {
                        existing.score += boost * 0.5f
                    }
                }
                val mediaId = KnowledgeMemoryDynamics.canonicalNodeId(KnowledgeNodeType.MEDIA, gc.claim.mediaUri)
                val mediaNode = claimNodes[mediaId]
                if (mediaNode != null && !mediaNode.isMuted) {
                    val existing = activations[mediaNode.id]
                    val boost = claimScore * 0.95f
                    if (existing == null) {
                        activations[mediaNode.id] = MutableActivation(mediaNode, boost, 0, reason)
                    } else {
                        existing.score += boost * 0.65f
                    }
                }
            }
        }

        val seedEntries = activations.values
            .filter { !it.node.isMuted && it.node.type != KnowledgeNodeType.MEDIA }
            .sortedByDescending { it.score }
            .take(10)

        // Step 2: 2-hop Spreading Activation with true-degree hub dampening
        val hop1Queue = ArrayList<MutableActivation>()
        for (seed in seedEntries) {
            val neighbors = store.getNeighbors(seed.node.id, limit = HOP1_NEIGHBOR_LIMIT)
            val trueDegree = store.getNodeDegree(seed.node.id).coerceAtLeast(neighbors.size)
            val dampening = KnowledgeMemoryDynamics.hubDampening(trueDegree)
            for (conn in neighbors) {
                if (conn.node.isMuted) continue
                if (conn.node.type == KnowledgeNodeType.MEDIA && conn.node.canonicalKey in mutedUris) continue
                val edgeWeight = conn.edge.effectiveWeight(nowMillis)
                val relBoost = relationMultiplier(conn.edge.relationType)
                val propagated = seed.score * HOP1_DECAY * dampening * (0.4f + 0.6f * (edgeWeight / (edgeWeight + 1.5f))) * relBoost
                if (propagated < MIN_ACTIVATION) continue

                val reason = buildReason(seed.node, conn.edge.relationType)
                val existing = activations[conn.node.id]
                if (existing == null) {
                    val created = MutableActivation(conn.node, propagated, 1, reason)
                    activations[conn.node.id] = created
                    if (conn.node.type != KnowledgeNodeType.MEDIA) {
                        hop1Queue.add(created)
                    }
                } else {
                    existing.score += propagated * 0.7f
                }
            }
        }

        // Hop 2: Spread from top non-media Hop-1 hubs to uncover indirect associations & related media
        val topHop1 = hop1Queue.sortedByDescending { it.score }.take(12)
        for (hub in topHop1) {
            val neighbors = store.getNeighbors(hub.node.id, limit = HOP2_NEIGHBOR_LIMIT)
            val trueDegree = store.getNodeDegree(hub.node.id).coerceAtLeast(neighbors.size)
            val dampening = KnowledgeMemoryDynamics.hubDampening(trueDegree)
            for (conn in neighbors) {
                if (conn.node.isMuted) continue
                if (conn.node.type == KnowledgeNodeType.MEDIA && conn.node.canonicalKey in mutedUris) continue
                val edgeWeight = conn.edge.effectiveWeight(nowMillis)
                val relBoost = relationMultiplier(conn.edge.relationType)
                val propagated = hub.score * HOP2_DECAY * dampening * (0.4f + 0.6f * (edgeWeight / (edgeWeight + 1.5f))) * relBoost
                if (propagated < MIN_ACTIVATION) continue

                val reason = buildReason(hub.node, conn.edge.relationType)
                val existing = activations[conn.node.id]
                if (existing == null) {
                    activations[conn.node.id] = MutableActivation(conn.node, propagated, 2, reason)
                } else {
                    existing.score += propagated * 0.45f
                }
            }
        }

        val sortedConcepts = activations.values
            .filter { !it.node.isMuted && it.node.type != KnowledgeNodeType.MEDIA }
            .sortedByDescending { it.score }
            .take(maxConcepts)
            .map { ActivatedNode(it.node, it.score, it.hop, it.reason) }

        val sortedMedia = activations.values
            .filter { !it.node.isMuted && it.node.type == KnowledgeNodeType.MEDIA && it.node.canonicalKey !in mutedUris }
            .sortedByDescending { it.score }
            .take(maxMedia)
            .map { ActivatedNode(it.node, it.score, it.hop, it.reason) }

        if (reinforceRecalled) {
            sortedConcepts.take(4).forEach { store.recordNodeAccess(it.node.id, nowMillis) }
        }

        val activeNodeIds = sortedConcepts.mapTo(HashSet()) { it.node.id }
        val insights = store.searchInsights(
            query = trimmed,
            queryTokens = queryTokens,
            relatedNodeIds = activeNodeIds,
            limit = 6
        )

        return AssociativeRecallResult(
            query = trimmed,
            activatedConcepts = sortedConcepts,
            activatedMedia = sortedMedia,
            relatedInsights = insights
        )
    }

    /**
     * Computes interconnected knowledge for a single media item (used in ViewerDetailsDrawer):
     * its Episode, Concepts, People, Place, linked Notes, and associatively related Media items.
     */
    fun recallConnectedToMedia(
        mediaUri: String,
        maxRelatedMedia: Int = 10,
        nowMillis: Long = System.currentTimeMillis()
    ): MediaConnectedKnowledge {
        val mediaNodeId = KnowledgeMemoryDynamics.canonicalNodeId(KnowledgeNodeType.MEDIA, mediaUri)
        val directNeighbors = store.getNeighbors(mediaNodeId, limit = HOP1_NEIGHBOR_LIMIT)
        if (directNeighbors.isEmpty()) {
            return MediaConnectedKnowledge(
                mediaUri = mediaUri,
                episode = null,
                concepts = emptyList(),
                people = emptyList(),
                place = null,
                notes = emptyList(),
                relatedMedia = emptyList()
            )
        }

        val mutedUris = store.getMutedMediaUris()
        var episode: KnowledgeNode? = null
        var bestEpisodeWeight = -1f
        var place: KnowledgeNode? = null
        var bestPlaceWeight = -1f
        val concepts = ArrayList<KnowledgeNode>()
        val people = ArrayList<KnowledgeNode>()
        val notes = ArrayList<KnowledgeNode>()
        val relatedMediaScores = HashMap<String, MutableActivation>()

        for (conn in directNeighbors) {
            if (conn.node.isMuted) continue
            when (conn.node.type) {
                KnowledgeNodeType.EPISODE -> {
                    val w = conn.edge.effectiveWeight(nowMillis)
                    if (episode == null || w > bestEpisodeWeight) {
                        episode = conn.node
                        bestEpisodeWeight = w
                    }
                }
                KnowledgeNodeType.PLACE -> {
                    val w = conn.edge.effectiveWeight(nowMillis)
                    if (place == null || w > bestPlaceWeight) {
                        place = conn.node
                        bestPlaceWeight = w
                    }
                }
                KnowledgeNodeType.CONCEPT -> concepts.add(conn.node)
                KnowledgeNodeType.PERSON -> people.add(conn.node)
                KnowledgeNodeType.NOTE -> notes.add(conn.node)
                KnowledgeNodeType.MEDIA -> {
                    if (conn.node.id != mediaNodeId && conn.node.canonicalKey !in mutedUris) {
                        val boost = if (conn.edge.relationType == KnowledgeRelationType.EVOLVES_FROM) 1.55f else 1.4f
                        val score = conn.edge.effectiveWeight(nowMillis) * boost
                        val fallbackReason = if (conn.edge.relationType == KnowledgeRelationType.EVOLVES_FROM) {
                            "Evolves across time"
                        } else {
                            "Semantically related"
                        }
                        relatedMediaScores[conn.node.id] = MutableActivation(
                            node = conn.node,
                            score = score,
                            hop = 1,
                            reason = conn.edge.contextNote.ifBlank { fallbackReason }
                        )
                    }
                }
                KnowledgeNodeType.ALBUM -> Unit
            }
        }

        // Spread 1 hop through shared People, Episode, Concepts, and Place to find conceptually linked memories,
        // giving an explicit associative boost to cross-year connections (same person, topic, or place across years).
        val focusMediaNode = store.getNode(mediaNodeId)
        val focusYear = extractYear(focusMediaNode?.lastSeenMillis ?: 0L)
        val bridgeNodes = buildList {
            episode?.takeUnless { it.isMuted }?.let { add(it to 1.25f) }
            people.filterNot { it.isMuted }.take(4).forEach { add(it to 1.20f) }
            concepts.filterNot { it.isMuted }.sortedByDescending { it.effectiveActivation(nowMillis) }.take(6).forEach { add(it to 1.05f) }
            place?.takeUnless { it.isMuted }?.let { add(it to 0.90f) }
        }

        for ((bridge, bridgePriority) in bridgeNodes) {
            val bridgeNeighbors = store.getNeighbors(bridge.id, limit = 200)
            val trueDegree = store.getNodeDegree(bridge.id).coerceAtLeast(bridgeNeighbors.size)
            val dampening = KnowledgeMemoryDynamics.hubDampening(trueDegree)
            for (conn in bridgeNeighbors) {
                if (conn.node.type != KnowledgeNodeType.MEDIA || conn.node.id == mediaNodeId) continue
                if (conn.node.isMuted || conn.node.canonicalKey in mutedUris) continue
                val candidateYear = extractYear(conn.node.lastSeenMillis)
                val yearGap = if (focusYear > 0 && candidateYear > 0) abs(focusYear - candidateYear) else 0
                val crossYearMultiplier = if (yearGap >= 1 && bridge.type != KnowledgeNodeType.EPISODE) 1.45f else 1.0f
                val propagated = bridgePriority * dampening * conn.edge.effectiveWeight(nowMillis) * crossYearMultiplier
                val yearSuffix = if (yearGap >= 1) " · $candidateYear" else ""
                val reason = when (bridge.type) {
                    KnowledgeNodeType.EPISODE -> "Same chapter · ${bridge.label}"
                    KnowledgeNodeType.PERSON -> "With ${bridge.label}$yearSuffix"
                    KnowledgeNodeType.PLACE -> "Also in ${bridge.label}$yearSuffix"
                    KnowledgeNodeType.CONCEPT -> "Shared topic · ${bridge.label}$yearSuffix"
                    else -> "Connected via ${bridge.label}$yearSuffix"
                }
                val existing = relatedMediaScores[conn.node.id]
                if (existing == null) {
                    relatedMediaScores[conn.node.id] = MutableActivation(conn.node, propagated, 2, reason)
                } else {
                    existing.score += propagated * 0.75f
                    if (yearGap >= 1 && !existing.reason.contains("$candidateYear")) {
                        existing.reason = reason
                    }
                }
            }
        }

        // Live on-demand visual-temporal lookup: surface visually similar memories >= 24h apart
        // even before full consolidation has run.
        val appCtx = context?.applicationContext
        if (appCtx != null) {
            val focusNode = store.getNode(mediaNodeId)
            val focusTs = focusNode?.lastSeenMillis ?: 0L
            val profile = runCatching { SemanticIndexingSettings.getSelectedProfile(appCtx) }.getOrNull()
            if (profile != null) {
                val hits = runCatching {
                    SemanticEmbeddingStore.getInstance(appCtx).findSimilarToMedia(
                        mediaUri = mediaUri,
                        minSimilarity = 0.72f,
                        limit = 16,
                        modelId = profile.visionModelId
                    )
                }.getOrDefault(emptyList())
                if (hits.isNotEmpty()) {
                    val hitIds = hits.map { KnowledgeMemoryDynamics.canonicalNodeId(KnowledgeNodeType.MEDIA, it.mediaUri) }
                    val hitNodes = store.getNodesByIds(hitIds)
                    val oneDayMillis = 86_400_000L
                    for (hit in hits) {
                        val hitId = KnowledgeMemoryDynamics.canonicalNodeId(KnowledgeNodeType.MEDIA, hit.mediaUri)
                        if (hitId == mediaNodeId || hit.mediaUri in mutedUris) continue
                        val hitNode = hitNodes[hitId] ?: continue
                        if (hitNode.isMuted) continue
                        val gap = if (focusTs > 0L && hitNode.lastSeenMillis > 0L) abs(focusTs - hitNode.lastSeenMillis) else oneDayMillis
                        if (gap < oneDayMillis) continue
                        val days = (gap / oneDayMillis).coerceAtLeast(1L)
                        val pct = (hit.similarity * 100f).toInt().coerceIn(1, 99)
                        val score = hit.similarity * 1.45f
                        val existing = relatedMediaScores[hitId]
                        if (existing == null) {
                            relatedMediaScores[hitId] = MutableActivation(
                                node = hitNode,
                                score = score,
                                hop = 1,
                                reason = "Visually similar · $pct% · ${days}d apart"
                            )
                        } else {
                            existing.score = maxOf(existing.score, score) + 0.15f
                        }
                    }
                }
            }
        }

        val relatedMedia = relatedMediaScores.values
            .sortedByDescending { it.score }
            .take(maxRelatedMedia)
            .map { ActivatedNode(it.node, it.score, it.hop, it.reason) }

        return MediaConnectedKnowledge(
            mediaUri = mediaUri,
            episode = episode?.takeUnless { it.isMuted },
            concepts = concepts.filterNot { it.isMuted }.distinctBy { it.id }.sortedByDescending { it.effectiveActivation(nowMillis) }.take(8),
            people = people.filterNot { it.isMuted }.distinctBy { it.id }.sortedByDescending { it.effectiveActivation(nowMillis) }.take(6),
            place = place?.takeUnless { it.isMuted },
            notes = notes.filterNot { it.isMuted }.distinctBy { it.id }.take(4),
            relatedMedia = relatedMedia
        )
    }

    private fun extractYear(epochMillis: Long): Int {
        if (epochMillis <= 0L) return 0
        val cal = java.util.Calendar.getInstance()
        cal.timeInMillis = epochMillis
        return cal.get(java.util.Calendar.YEAR)
    }

    /**
     * Builds a compact, high-signal interconnected knowledge brief for Grounded Q&A
     * (`CustomAiClient.answerFromMediaKnowledge`), giving the LLM longitudinal awareness
     * of episodes, recurring person-place-concept associations, and personal notes/insights.
     */
    fun buildGroundedGraphContext(
        query: String,
        candidateMediaUris: Collection<String>,
        nowMillis: Long = System.currentTimeMillis()
    ): String {
        val recall = recallForQuery(query, maxConcepts = 8, maxMedia = 12, reinforceRecalled = false, nowMillis = nowMillis)
        val connectedEpisodes = LinkedHashMap<String, KnowledgeNode>()
        val connectedConcepts = LinkedHashMap<String, KnowledgeNode>()
        val connectedPeople = LinkedHashMap<String, KnowledgeNode>()
        val connectedPlaces = LinkedHashMap<String, KnowledgeNode>()

        for (hit in recall.activatedConcepts) {
            when (hit.node.type) {
                KnowledgeNodeType.EPISODE -> connectedEpisodes[hit.node.id] = hit.node
                KnowledgeNodeType.CONCEPT -> connectedConcepts[hit.node.id] = hit.node
                KnowledgeNodeType.PERSON -> connectedPeople[hit.node.id] = hit.node
                KnowledgeNodeType.PLACE -> connectedPlaces[hit.node.id] = hit.node
                else -> Unit
            }
        }

        // Also pull direct episode/concept context from top candidate media items
        for (uri in candidateMediaUris.take(10)) {
            val mediaId = KnowledgeMemoryDynamics.canonicalNodeId(KnowledgeNodeType.MEDIA, uri)
            for (conn in store.getNeighbors(mediaId, limit = 24)) {
                if (conn.node.isMuted) continue
                when (conn.node.type) {
                    KnowledgeNodeType.EPISODE -> connectedEpisodes.putIfAbsent(conn.node.id, conn.node)
                    KnowledgeNodeType.PERSON -> connectedPeople.putIfAbsent(conn.node.id, conn.node)
                    KnowledgeNodeType.PLACE -> connectedPlaces.putIfAbsent(conn.node.id, conn.node)
                    KnowledgeNodeType.CONCEPT -> {
                        if (connectedConcepts.size < 10) connectedConcepts.putIfAbsent(conn.node.id, conn.node)
                    }
                    else -> Unit
                }
            }
        }

        val allFocusIds = (connectedEpisodes.keys + connectedPeople.keys + connectedPlaces.keys + connectedConcepts.keys).toSet()
        val coEdges = if (allFocusIds.size >= 2) {
            store.getEdgesAmong(allFocusIds)
                .filter { it.relationType == KnowledgeRelationType.CO_OCCURS_WITH || it.relationType == KnowledgeRelationType.TEMPORALLY_NEXT }
                .sortedByDescending { it.effectiveWeight(nowMillis) }
                .take(6)
        } else {
            emptyList()
        }
        val focusMap = connectedEpisodes + connectedPeople + connectedPlaces + connectedConcepts
        val dateFmt = SimpleDateFormat("MMM yyyy", Locale.US)

        val queryTokens = query.trim()
            .lowercase(Locale.ROOT)
            .split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.length >= 2 }
            .distinct()
        val groundedClaims = LinkedHashMap<String, GroundedClaim>()
        store.searchGroundedClaims(query, queryTokens, limit = 6).forEach { (gc, _) ->
            groundedClaims.putIfAbsent(gc.claim.id, gc)
        }
        for (uri in candidateMediaUris.take(6)) {
            if (groundedClaims.size >= 10) break
            store.getGroundedClaimsForMedia(uri, limit = 3).forEach { gc ->
                if (groundedClaims.size < 10) groundedClaims.putIfAbsent(gc.claim.id, gc)
            }
        }

        return buildString {
            if (groundedClaims.isNotEmpty()) {
                appendLine("Grounded factual claims & evidence:")
                groundedClaims.values.take(8).forEach { gc ->
                    val quote = gc.evidence?.quote?.takeIf { it.isNotBlank() && it != gc.claim.claimText }
                        ?.let { " [Evidence: \"${it.take(110)}\"]" }
                        .orEmpty()
                    appendLine("- ${gc.claim.claimText}$quote")
                }
            }
            if (connectedEpisodes.isNotEmpty()) {
                appendLine("Related life chapters / episodes:")
                connectedEpisodes.values.take(4).forEach { ep ->
                    val span = if (ep.firstSeenMillis > 0L) " (${dateFmt.format(Date(ep.firstSeenMillis))})" else ""
                    val desc = if (ep.summary.isNotBlank()) ": ${ep.summary}" else ""
                    appendLine("- ${ep.label}$span$desc")
                }
            }
            if (coEdges.isNotEmpty()) {
                appendLine("Recurring connections:")
                coEdges.forEach { edge ->
                    val src = focusMap[edge.sourceId]?.label ?: return@forEach
                    val dst = focusMap[edge.targetId]?.label ?: return@forEach
                    appendLine("- $src <-> $dst (${edge.evidenceCount} shared memories)")
                }
            }
            val evoEdges = store.getTopEdgesByRelation(KnowledgeRelationType.EVOLVES_FROM, limit = 6)
            if (evoEdges.isNotEmpty()) {
                val evoIds = evoEdges.flatMap { listOf(it.sourceId, it.targetId) }.toSet()
                val evoNodes = store.getNodesByIds(evoIds)
                val relevantEvo = evoEdges.filter { e ->
                    val srcUri = evoNodes[e.sourceId]?.canonicalKey
                    val dstUri = evoNodes[e.targetId]?.canonicalKey
                    srcUri in candidateMediaUris || dstUri in candidateMediaUris ||
                        e.sourceId in allFocusIds || e.targetId in allFocusIds
                }
                if (relevantEvo.isNotEmpty()) {
                    appendLine("Temporal progression (newer -> older):")
                    relevantEvo.take(4).forEach { e ->
                        val s = evoNodes[e.sourceId]?.label ?: return@forEach
                        val t = evoNodes[e.targetId]?.label ?: return@forEach
                        val note = if (e.contextNote.isNotBlank()) " [${e.contextNote}]" else ""
                        appendLine("- $s evolves from $t$note")
                    }
                }
            }
            if (recall.relatedInsights.isNotEmpty()) {
                appendLine("Evolving insights & personal notes:")
                recall.relatedInsights.take(4).forEach { ins ->
                    appendLine("- [${ins.category.displayLabel}] ${ins.title}: ${ins.body.take(220)}")
                }
            }
        }.trim()
    }

    private fun scoreTextMatch(text: String, rawQuery: String, queryTokens: List<String>): Float {
        val textLower = text.lowercase(Locale.ROOT).trim()
        val qLower = rawQuery.lowercase(Locale.ROOT).trim()
        if (textLower.isEmpty() || qLower.isEmpty()) return 0f
        if (textLower == qLower) return 1.0f

        val hasNonAscii = qLower.any { it.code > 127 }
        val textWords = textLower.split(TOKEN_SPLIT_REGEX).filter { it.isNotEmpty() }
        val qWords = qLower.split(TOKEN_SPLIT_REGEX).filter { it.isNotEmpty() }
        if (qWords.size == 1 && textWords.any { it == qLower }) return 0.90f
        if (textWords.size >= 1 && qWords.containsAll(textWords) && textLower.length >= 3) return 0.88f
        if ((qLower.length >= 4 || (hasNonAscii && qLower.length >= 2)) && textLower.startsWith(qLower)) return 0.82f
        if ((qLower.length >= 4 || (hasNonAscii && qLower.length >= 2)) && textLower.contains(qLower)) return 0.74f

        var weightedHits = 0f
        for (tok in queryTokens) {
            val tokNonAscii = tok.any { it.code > 127 }
            when {
                textWords.any { it == tok } -> weightedHits += 1.0f
                (tok.length >= 4 || tokNonAscii) && textWords.any { it.startsWith(tok) || (tokNonAscii && it.contains(tok)) } ->
                    weightedHits += 0.75f
            }
        }
        if (weightedHits > 0f) {
            val ratio = (weightedHits / queryTokens.size.coerceAtLeast(1)).coerceAtMost(1f)
            return (0.42f + 0.40f * ratio).coerceAtMost(0.84f)
        }
        if (qLower.length >= 4) {
            val fuzzy = FuzzySearchMatcher.score(text, rawQuery)
            if (fuzzy >= 65) return (fuzzy / 130f).coerceIn(0.38f, 0.72f)
        }
        return 0f
    }

    private fun scoreNodeMatch(node: KnowledgeNode, rawQuery: String, queryTokens: List<String>): Float {
        val labelScore = scoreTextMatch(node.label, rawQuery, queryTokens)
        if (labelScore >= 0.74f) return labelScore
        if (node.summary.isBlank()) return labelScore

        val summaryLower = node.summary.lowercase(Locale.ROOT)
        val summaryWords = summaryLower.split(TOKEN_SPLIT_REGEX).filter { it.isNotEmpty() }
        val labelWords = node.label.lowercase(Locale.ROOT).split(TOKEN_SPLIT_REGEX).filter { it.isNotEmpty() }
        var weightedHits = 0f
        for (tok in queryTokens) {
            val tokNonAscii = tok.any { it.code > 127 }
            when {
                labelWords.any { it == tok } -> weightedHits += 1.0f
                summaryWords.any { it == tok } -> weightedHits += 0.85f
                (tok.length >= 4 || tokNonAscii) && labelWords.any { it.startsWith(tok) || (tokNonAscii && it.contains(tok)) } ->
                    weightedHits += 0.75f
                (tok.length >= 4 || tokNonAscii) && summaryWords.any { it.startsWith(tok) || (tokNonAscii && it.contains(tok)) } ->
                    weightedHits += 0.60f
            }
        }
        val combined = if (weightedHits > 0f) {
            val ratio = (weightedHits / queryTokens.size.coerceAtLeast(1)).coerceAtMost(1f)
            (0.40f + 0.38f * ratio).coerceAtMost(0.80f)
        } else {
            0f
        }
        return maxOf(labelScore, combined)
    }

    private fun relationMultiplier(rel: KnowledgeRelationType): Float = when (rel) {
        KnowledgeRelationType.CO_OCCURS_WITH -> 1.15f
        KnowledgeRelationType.PART_OF_EPISODE -> 1.10f
        KnowledgeRelationType.APPEARS_IN -> 1.08f
        KnowledgeRelationType.ABOUT -> 1.05f
        KnowledgeRelationType.SEMANTICALLY_RELATED -> 1.12f
        KnowledgeRelationType.LINKED_TO, KnowledgeRelationType.REINFORCES -> 1.10f
        KnowledgeRelationType.TAKEN_AT -> 0.95f
        KnowledgeRelationType.TEMPORALLY_NEXT -> 0.85f
        KnowledgeRelationType.IN_ALBUM -> 0.90f
        KnowledgeRelationType.EVOLVES_FROM -> 1.05f
    }

    private fun buildReason(fromNode: KnowledgeNode, relation: KnowledgeRelationType): String = when (relation) {
        KnowledgeRelationType.PART_OF_EPISODE -> "Part of ${fromNode.label}"
        KnowledgeRelationType.APPEARS_IN -> "Features ${fromNode.label}"
        KnowledgeRelationType.TAKEN_AT -> "Captured at ${fromNode.label}"
        KnowledgeRelationType.ABOUT -> "Related to ${fromNode.label}"
        KnowledgeRelationType.CO_OCCURS_WITH -> "Often connected with ${fromNode.label}"
        KnowledgeRelationType.SEMANTICALLY_RELATED -> "Semantically close to ${fromNode.label}"
        KnowledgeRelationType.TEMPORALLY_NEXT -> "Follows ${fromNode.label}"
        KnowledgeRelationType.IN_ALBUM -> "In album ${fromNode.label}"
        KnowledgeRelationType.LINKED_TO, KnowledgeRelationType.REINFORCES, KnowledgeRelationType.EVOLVES_FROM ->
            "Linked to ${fromNode.label}"
    }

    private class MutableActivation(
        val node: KnowledgeNode,
        var score: Float,
        var hop: Int,
        var reason: String
    )

    companion object {
        private const val HOP1_DECAY = 0.62f
        private const val HOP2_DECAY = 0.34f
        private const val MIN_ACTIVATION = 0.08f
        private const val MIN_SEED_SCORE = 0.35f
        private const val HOP1_NEIGHBOR_LIMIT = 250
        private const val HOP2_NEIGHBOR_LIMIT = 120
        private val TOKEN_SPLIT_REGEX = Regex("[^\\p{L}\\p{N}]+")
    }
}
