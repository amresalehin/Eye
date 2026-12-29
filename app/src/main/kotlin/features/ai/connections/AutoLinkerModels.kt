package com.amresalehin.emre.ai.connections

data class SuggestedGraphLink(
    val sourceId: String,
    val targetId: String,
    val relationType: GraphRelationType,
    val confidence: Float,
    val reason: String,
    val method: String,
    val createdAt: Long = System.currentTimeMillis(),
    val predicateLabel: String = ""
)

data class AssociativeRecallHit(
    val nodeId: String,
    val label: String,
    val kind: GraphNodeKind,
    val score: Float,
    val hops: Int,
    val viaNodeId: String?,
    val viaLabel: String?
)

data class IntelligentConsolidationReport(
    val eventsSynthesized: Int,
    val suggestionsAdded: Int,
    val usedLlm: Boolean,
    val message: String
)

    internal data class SynthesizedEpisodeNarrative(
        val title: String,
        val summary: String,
        val aiGenerated: Boolean
    )

    internal data class EpisodeDraft(
        val eventId: String,
        val dayKey: String,
        val dayPretty: String,
        val firstTs: Long,
        val anchorId: String?,
        val anchorLabel: String?,
        val members: List<GraphEntity>,
        val people: List<GraphEntity>,
        val excerpts: List<String>,
        val fallback: SynthesizedEpisodeNarrative
    )
