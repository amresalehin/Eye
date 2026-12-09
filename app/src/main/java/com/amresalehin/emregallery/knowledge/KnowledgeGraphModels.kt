package com.amresalehin.emregallery.knowledge

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * Node kinds in Emre Gallery's evolving personal knowledge graph.
 * Models both episodic memory (MEDIA, EPISODE) and semantic memory
 * (PERSON, PLACE, CONCEPT, ALBUM, NOTE).
 */
enum class KnowledgeNodeType(val id: String, val displayLabel: String) {
    MEDIA("media", "Media"),
    PERSON("person", "People"),
    PLACE("place", "Places"),
    CONCEPT("concept", "Concepts"),
    EPISODE("episode", "Episodes"),
    ALBUM("album", "Albums"),
    NOTE("note", "Notes");

    companion object {
        fun fromId(id: String): KnowledgeNodeType =
            entries.firstOrNull { it.id == id } ?: CONCEPT
    }
}

/**
 * Directed semantic, episodic, and associative relationships between knowledge nodes.
 */
enum class KnowledgeRelationType(val id: String, val displayLabel: String) {
    APPEARS_IN("appears_in", "Appears in"),
    TAKEN_AT("taken_at", "Taken at"),
    ABOUT("about", "About"),
    PART_OF_EPISODE("part_of_episode", "Part of episode"),
    IN_ALBUM("in_album", "In album"),
    CO_OCCURS_WITH("co_occurs_with", "Co-occurs with"),
    SEMANTICALLY_RELATED("semantically_related", "Related to"),
    TEMPORALLY_NEXT("temporally_next", "Followed by"),
    LINKED_TO("linked_to", "Linked to"),
    REINFORCES("reinforces", "Reinforces"),
    EVOLVES_FROM("evolves_from", "Evolves from");

    companion object {
        fun fromId(id: String): KnowledgeRelationType =
            entries.firstOrNull { it.id == id } ?: LINKED_TO
    }
}

/**
 * Categories of consolidated or user-authored knowledge insights.
 */
enum class KnowledgeInsightCategory(val id: String, val displayLabel: String) {
    THEME("theme", "Core Theme"),
    CHAPTER("chapter", "Life Chapter"),
    CONNECTION("connection", "Connection"),
    TREND("trend", "Emerging Interest"),
    NOTE("note", "Personal Note"),
    AI_SYNTHESIS("ai_synthesis", "AI Synthesis");

    companion object {
        fun fromId(id: String): KnowledgeInsightCategory =
            entries.firstOrNull { it.id == id } ?: THEME
    }
}

/**
 * Event types logged as the knowledge system grows, consolidates, and refines understanding.
 */
enum class KnowledgeEvolutionType(val id: String, val displayLabel: String) {
    CONCEPT_EMERGED("concept_emerged", "Concept emerged"),
    CONNECTION_STRENGTHENED("connection_strengthened", "Connection strengthened"),
    EPISODE_CONSOLIDATED("episode_consolidated", "Episode consolidated"),
    INSIGHT_SYNTHESIZED("insight_synthesized", "Insight synthesized"),
    NOTE_RECORDED("note_recorded", "Note recorded");

    companion object {
        fun fromId(id: String): KnowledgeEvolutionType =
            entries.firstOrNull { it.id == id } ?: CONCEPT_EMERGED
    }
}

/**
 * A single unit of evolving knowledge with human-like memory dynamics
 * (synaptic strength, multi-modal confidence, evidence accumulation, and recall history).
 */
data class KnowledgeNode(
    val id: String,
    val type: KnowledgeNodeType,
    val canonicalKey: String,
    val label: String,
    val summary: String = "",
    val metadataJson: String = "{}",
    val strength: Float = 1.0f,
    val confidence: Float = 0.6f,
    val evidenceCount: Int = 1,
    val accessCount: Int = 0,
    val firstSeenMillis: Long = 0L,
    val lastSeenMillis: Long = 0L,
    val lastAccessedMillis: Long = 0L,
    val updatedAtMillis: Long = 0L
) {
    fun effectiveActivation(nowMillis: Long = System.currentTimeMillis()): Float =
        KnowledgeMemoryDynamics.computeEffectiveActivation(
            strength = strength,
            evidenceCount = evidenceCount,
            accessCount = accessCount,
            lastSeenMillis = lastSeenMillis,
            lastAccessedMillis = lastAccessedMillis,
            nowMillis = nowMillis
        )
}

/**
 * A weighted, evolving associative link between two knowledge nodes.
 */
data class KnowledgeEdge(
    val sourceId: String,
    val targetId: String,
    val relationType: KnowledgeRelationType,
    val weight: Float = 1.0f,
    val confidence: Float = 0.6f,
    val evidenceCount: Int = 1,
    val firstSeenMillis: Long = 0L,
    val lastSeenMillis: Long = 0L,
    val contextNote: String = ""
) {
    fun effectiveWeight(nowMillis: Long = System.currentTimeMillis()): Float =
        KnowledgeMemoryDynamics.computeEffectiveEdgeWeight(
            weight = weight,
            confidence = confidence,
            evidenceCount = evidenceCount,
            lastSeenMillis = lastSeenMillis,
            nowMillis = nowMillis
        )
}

/**
 * A neighbor connected to a focus node along with the connecting edge.
 */
data class ConnectedKnowledgeNode(
    val node: KnowledgeNode,
    val edge: KnowledgeEdge,
    val isOutgoing: Boolean
)

/**
 * A synthesized or user-authored insight distilled from interconnected memories.
 */
data class KnowledgeInsight(
    val id: String,
    val title: String,
    val body: String,
    val category: KnowledgeInsightCategory,
    val confidence: Float = 0.75f,
    val relatedNodeIds: List<String> = emptyList(),
    val sourceUris: List<String> = emptyList(),
    val createdAtMillis: Long = 0L,
    val updatedAtMillis: Long = 0L,
    val isPinned: Boolean = false,
    val isUserAuthored: Boolean = false
)

/**
 * Chronological record of how the knowledge system's understanding evolved over time.
 */
data class KnowledgeEvolutionEvent(
    val id: Long = 0L,
    val eventType: KnowledgeEvolutionType,
    val summary: String,
    val nodeId: String? = null,
    val timestampMillis: Long = 0L
)

/**
 * Result of spreading activation on a single node during associative recall.
 */
data class ActivatedNode(
    val node: KnowledgeNode,
    val activationScore: Float,
    val hopDistance: Int,
    val reason: String
)

/**
 * Result of associative recall across the evolving knowledge graph.
 */
data class AssociativeRecallResult(
    val query: String,
    val activatedConcepts: List<ActivatedNode>,
    val activatedMedia: List<ActivatedNode>,
    val relatedInsights: List<KnowledgeInsight>
)

/**
 * Connected knowledge snapshot for a single media item (shown in ViewerDetailsDrawer).
 */
data class MediaConnectedKnowledge(
    val mediaUri: String,
    val episode: KnowledgeNode?,
    val concepts: List<KnowledgeNode>,
    val people: List<KnowledgeNode>,
    val place: KnowledgeNode?,
    val notes: List<KnowledgeNode>,
    val relatedMedia: List<ActivatedNode>
) {
    val hasAnyContent: Boolean
        get() = episode != null ||
            concepts.isNotEmpty() ||
            people.isNotEmpty() ||
            place != null ||
            notes.isNotEmpty() ||
            relatedMedia.isNotEmpty()
}

/**
 * High-level summary of the evolving knowledge graph state.
 */
data class KnowledgeGraphSummary(
    val totalNodes: Int = 0,
    val totalEdges: Int = 0,
    val mediaCount: Int = 0,
    val conceptCount: Int = 0,
    val episodeCount: Int = 0,
    val personCount: Int = 0,
    val placeCount: Int = 0,
    val noteCount: Int = 0,
    val insightCount: Int = 0,
    val lastUpdatedMillis: Long = 0L
)

/**
 * Reactive event bus notifying Search, Viewer, and KnowledgeScreen whenever
 * the knowledge graph evolves.
 */
object KnowledgeGraphEvents {
    private val _updates = MutableSharedFlow<String>(extraBufferCapacity = 64)
    val updates: SharedFlow<String> = _updates.asSharedFlow()

    fun notifyUpdated(nodeOrUri: String = "") {
        _updates.tryEmit(nodeOrUri)
    }
}
