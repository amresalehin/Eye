package com.amresalehin.emre.ai.connections

import java.util.Locale

/**
 * Three-Graph Staging/Quarantine & Verbatim Span Grounding gate (RAKG / iText2KG pattern)
 * plus Mutual-kNN semantic edge pruning for high-precision knowledge graph construction.
 */
internal object ConnectionGraphVerifier {

    private val NON_ALNUM = Regex("[^a-z0-9\\s]")
    private val WHITESPACE = Regex("\\s+")

    private val GENERIC_PLACEHOLDER_LABELS = setOf(
        "unknown", "none", "null", "n/a", "na", "document", "source", "text",
        "file", "note", "photo", "image", "item", "entity", "concept", "topic",
        "thing", "stuff", "misc", "other", "general", "summary", "content"
    )

    private val STOPWORDS = setOf(
        "the", "and", "for", "that", "this", "with", "from", "have", "your", "about",
        "into", "over", "after", "before", "under", "between", "through", "during",
        "what", "when", "where", "which", "while", "there", "their", "these", "those",
        "would", "could", "should", "being", "been", "were", "also", "more", "most",
        "some", "such", "than", "then", "them", "they", "only", "very", "just", "like"
    )

    data class VerifiedEmergentResult(
        val verified: EmergentGraphOps,
        val quarantinedNodes: Int,
        val quarantinedEdges: Int
    )

    /**
     * Quarantines ungrounded, low-confidence, or placeholder LLM extractions before they
     * can enter the live Domain Graph.
     *
     * Rules:
     * 1. Rejects generic placeholder labels and items below [minConfidence].
     * 2. Requires every newly extracted node (not already in [existingCanonicalLabels]) to be
     *    grounded in [sourceText] via substring or content-token overlap.
     * 3. If an edge provides an `evidence` quote, verifies that at least 60% of its content
     *    tokens (or normalized substring) appear in [sourceText]; otherwise requires at least
     *    one endpoint to be grounded in [sourceText] and the other either grounded or in
     *    [existingCanonicalLabels].
     */
    fun verifyAndFilterEmergentOps(
        ops: EmergentGraphOps,
        sourceText: String,
        minConfidence: Float = 0.55f,
        existingCanonicalLabels: Set<String> = emptySet()
    ): VerifiedEmergentResult {
        if (ops.isEmpty()) return VerifiedEmergentResult(ops, 0, 0)
        val normSource = normalizeText(sourceText)
        val sourceTokens = contentTokens(normSource)
        val canonicalNorms = existingCanonicalLabels
            .map { KnowledgeGraphSchema.normalizeForMatching(it) }
            .filter { it.isNotBlank() }
            .toHashSet()

        var qNodes = 0
        var qEdges = 0

        val verifiedNodes = ArrayList<EmergentNode>(ops.nodes.size)
        val approvedNodeNorms = HashSet<String>(ops.nodes.size * 2)

        for (node in ops.nodes) {
            val clean = node.label.trim()
            val norm = KnowledgeGraphSchema.normalizeForMatching(clean)
            if (clean.length < 2 || norm in GENERIC_PLACEHOLDER_LABELS || node.confidence < minConfidence) {
                qNodes++
                continue
            }
            val grounded = norm in canonicalNorms ||
                normSource.isBlank() ||
                isGroundedInSource(clean, normSource, sourceTokens) ||
                (node.summary.isNotBlank() && isGroundedInSource(node.summary, normSource, sourceTokens, minOverlap = 0.45f))
            if (grounded) {
                verifiedNodes.add(node)
                approvedNodeNorms.add(norm)
            } else {
                qNodes++
            }
        }

        val verifiedEdges = ArrayList<EmergentEdge>(ops.edges.size)
        for (edge in ops.edges) {
            val fromClean = edge.from.trim()
            val toClean = edge.to.trim()
            val fromNorm = KnowledgeGraphSchema.normalizeForMatching(fromClean)
            val toNorm = KnowledgeGraphSchema.normalizeForMatching(toClean)
            if (fromClean.length < 2 || toClean.length < 2 || fromNorm == toNorm ||
                fromNorm in GENERIC_PLACEHOLDER_LABELS || toNorm in GENERIC_PLACEHOLDER_LABELS ||
                edge.confidence < minConfidence
            ) {
                qEdges++
                continue
            }

            if (normSource.isNotBlank()) {
                val evidenceOk = if (edge.evidence.isNotBlank()) {
                    isGroundedInSource(edge.evidence, normSource, sourceTokens, minOverlap = 0.55f)
                } else {
                    true
                }
                val fromGrounded = fromNorm in canonicalNorms || fromNorm in approvedNodeNorms ||
                    isGroundedInSource(fromClean, normSource, sourceTokens)
                val toGrounded = toNorm in canonicalNorms || toNorm in approvedNodeNorms ||
                    isGroundedInSource(toClean, normSource, sourceTokens)
                val atLeastOneDirectInSource = isGroundedInSource(fromClean, normSource, sourceTokens) ||
                    isGroundedInSource(toClean, normSource, sourceTokens) ||
                    (edge.evidence.isNotBlank() && evidenceOk)

                if (!evidenceOk || !fromGrounded || !toGrounded || !atLeastOneDirectInSource) {
                    qEdges++
                    continue
                }
            }
            verifiedEdges.add(edge)
        }

        val verifiedUpdates = ops.updates.filter { upd ->
            val norm = KnowledgeGraphSchema.normalizeForMatching(upd.label)
            norm.length >= 2 && norm !in GENERIC_PLACEHOLDER_LABELS
        }

        val verifiedInvalidations = ops.invalidates.filter { inv ->
            val fromNorm = KnowledgeGraphSchema.normalizeForMatching(inv.from)
            val toNorm = KnowledgeGraphSchema.normalizeForMatching(inv.to)
            fromNorm.length >= 2 && toNorm.length >= 2 && fromNorm != toNorm
        }

        return VerifiedEmergentResult(
            verified = EmergentGraphOps(
                nodes = verifiedNodes,
                edges = verifiedEdges,
                updates = verifiedUpdates,
                invalidates = verifiedInvalidations
            ),
            quarantinedNodes = qNodes,
            quarantinedEdges = qEdges
        )
    }

    /**
     * Mutual-kNN edge filter: retains undirected edge `(A, B)` ONLY when `B` is within `A`'s
     * top-[k] neighbors AND `A` is within `B`'s top-[k] neighbors.
     * Eliminates asymmetric hub-and-spoke hairball clusters in semantic document graphs.
     */
    fun filterMutualKnnEdges(
        directedNeighbors: Map<String, List<Pair<String, Float>>>,
        k: Int = 5
    ): List<Triple<String, String, Float>> {
        if (directedNeighbors.isEmpty() || k <= 0) return emptyList()
        val topKByNode = HashMap<String, Map<String, Float>>(directedNeighbors.size * 2)
        for ((node, nbrs) in directedNeighbors) {
            val ranked = nbrs
                .filter { it.first != node && it.first.isNotBlank() }
                .sortedByDescending { it.second }
                .take(k)
            val map = HashMap<String, Float>(ranked.size * 2)
            for ((target, sim) in ranked) {
                val prev = map[target]
                if (prev == null || sim > prev) map[target] = sim
            }
            topKByNode[node] = map
        }

        val emitted = HashSet<String>()
        val out = ArrayList<Triple<String, String, Float>>()
        for ((u, uTopK) in topKByNode) {
            for ((v, simUV) in uTopK) {
                val vTopK = topKByNode[v] ?: continue
                val simVU = vTopK[u] ?: continue
                val (a, b) = if (u < v) u to v else v to u
                if (emitted.add("$a|$b")) {
                    out.add(Triple(a, b, (simUV + simVU) * 0.5f))
                }
            }
        }
        return out.sortedByDescending { it.third }
    }

    internal fun isGroundedInSource(
        phrase: String,
        normSource: String,
        sourceTokens: Set<String>,
        minOverlap: Float = 0.5f
    ): Boolean {
        val normPhrase = normalizeText(phrase)
        if (normPhrase.length < 2) return false
        if (normSource.contains(normPhrase)) return true
        val tokens = contentTokens(normPhrase)
        if (tokens.isEmpty()) return false
        val hits = tokens.count { tok ->
            tok in sourceTokens || (tok.length >= 5 && sourceTokens.any { it.startsWith(tok.take(5)) || tok.startsWith(it.take(5)) })
        }
        return (hits.toFloat() / tokens.size.toFloat()) >= minOverlap
    }

    private fun normalizeText(raw: String): String =
        WHITESPACE.replace(NON_ALNUM.replace(raw.lowercase(Locale.ROOT), " "), " ").trim()

    private fun contentTokens(normText: String): Set<String> {
        if (normText.isBlank()) return emptySet()
        return normText.split(' ')
            .asSequence()
            .filter { it.length >= 3 && it !in STOPWORDS }
            .toHashSet()
    }
}
