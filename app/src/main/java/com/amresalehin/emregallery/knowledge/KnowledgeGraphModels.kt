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
            entries.firstOrNull { it.id.equals(id.trim(), ignoreCase = true) } ?: CONCEPT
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
 * Source modality that produced a grounded piece of evidence.
 */
enum class KnowledgeModality(val id: String, val displayLabel: String) {
    MULTIMODAL_AI("multimodal_ai", "Multimodal AI"),
    OCR("ocr", "OCR"),
    VISION("vision", "Vision"),
    FACE("face", "Face"),
    LOCATION("location", "Location"),
    EXIF("exif", "EXIF"),
    USER_TAG("user_tag", "User Tag"),
    USER_NOTE("user_note", "Personal Note"),
    VECTOR_BRIDGE("vector_bridge", "Vector Bridge");

    companion object {
        fun fromId(id: String): KnowledgeModality =
            entries.firstOrNull { it.id == id } ?: MULTIMODAL_AI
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
    NOTE_RECORDED("note_recorded", "Note recorded"),
    USER_CORRECTION("user_correction", "User correction");

    companion object {
        fun fromId(id: String): KnowledgeEvolutionType =
            entries.firstOrNull { it.id == id } ?: CONCEPT_EMERGED
    }
}

/**
 * Provenance source distinguishing automated extraction from explicit user verification.
 * Nodes and claims marked [USER_VERIFIED] are never overwritten by background re-indexing.
 */
enum class KnowledgeSource(val id: String) {
    AUTO_EXTRACTED("auto_extracted"),
    USER_VERIFIED("user_verified");

    companion object {
        fun fromId(id: String?): KnowledgeSource =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: AUTO_EXTRACTED
    }
}

/**
 * Human-in-the-loop correction actions persisted in `kg_fact_overrides`.
 */
enum class FactOverrideAction(val id: String) {
    EDIT("edit"),
    PIN("pin"),
    MUTE("mute");

    companion object {
        fun fromId(id: String?): FactOverrideAction =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: EDIT
    }
}

/**
 * Persisted human-in-the-loop correction or pinned memory override.
 */
data class FactOverride(
    val id: String,
    val targetKind: String,          // "media" | "node" | "claim" | "insight"
    val targetId: String,
    val action: FactOverrideAction,
    val source: KnowledgeSource = KnowledgeSource.USER_VERIFIED,
    val overrideLabel: String? = null,
    val overrideBody: String? = null,
    val reason: String = "",
    val createdAtMillis: Long = System.currentTimeMillis(),
    val updatedAtMillis: Long = System.currentTimeMillis()
)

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
    val updatedAtMillis: Long = 0L,
    val source: KnowledgeSource = KnowledgeSource.AUTO_EXTRACTED,
    val isPinned: Boolean = false,
    val isMuted: Boolean = false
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
 * First-class verifiable provenance record tying an extracted claim or entity back to
 * an exact media item, modality, verbatim quote/cue, and optional normalized OCR bounding box.
 */
data class KnowledgeEvidence(
    val id: String,
    val mediaUri: String,
    val modality: KnowledgeModality,
    val quote: String,
    val bboxJson: String? = null,
    val extractorVersion: String = "v2",
    val confidence: Float = 0.75f,
    val observedAtMillis: Long = 0L
)

/**
 * An atomic, evidence-grounded factual claim or relation extracted from a media item.
 */
data class KnowledgeClaim(
    val id: String,
    val mediaUri: String,
    val subjectNodeId: String,
    val predicate: String,
    val objectNodeId: String? = null,
    val objectText: String = "",
    val claimText: String,
    val evidenceId: String,
    val confidence: Float = 0.75f,
    val observedAtMillis: Long = 0L,
    val source: KnowledgeSource = KnowledgeSource.AUTO_EXTRACTED
)

/**
 * A claim hydrated with its backing [KnowledgeEvidence] for grounded reasoning & Q&A.
 */
data class GroundedClaim(
    val claim: KnowledgeClaim,
    val evidence: KnowledgeEvidence?,
    val subjectLabel: String = "",
    val objectLabel: String = ""
)

/**
 * Canonical entity alias mapping surface forms (abbreviations, synonyms, formatting variants)
 * onto a single canonical [KnowledgeNode].
 */
data class KnowledgeEntityAlias(
    val aliasKey: String,
    val nodeId: String,
    val rawAlias: String,
    val confidence: Float = 0.85f
)

/**
 * Structured entity emitted by multimodal VLM/LLM extraction.
 */
data class ExtractedEntity(
    val label: String,
    val type: KnowledgeNodeType = KnowledgeNodeType.CONCEPT,
    val aliases: List<String> = emptyList(),
    val summary: String = "",
    val quote: String = "",
    val confidence: Float = 0.82f
)

/**
 * Structured atomic claim emitted by multimodal VLM/LLM extraction.
 */
data class ExtractedClaim(
    val subject: String,
    val predicate: String,
    val objectValue: String,
    val claimText: String,
    val quote: String = "",
    val confidence: Float = 0.82f
)

/**
 * Complete evidence-grounded extraction result for a single media item.
 */
data class ExtractedKnowledgeBundle(
    val mediaCategory: String = "photo",
    val summary: String = "",
    val entities: List<ExtractedEntity> = emptyList(),
    val claims: List<ExtractedClaim> = emptyList(),
    val modality: KnowledgeModality = KnowledgeModality.MULTIMODAL_AI,
    val extractorVersion: String = "multimodal_v2"
) {
    val isEmpty: Boolean get() = summary.isBlank() && entities.isEmpty() && claims.isEmpty()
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
    val isUserAuthored: Boolean = false,
    val source: KnowledgeSource = KnowledgeSource.AUTO_EXTRACTED,
    val isMuted: Boolean = false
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
    val claimCount: Int = 0,
    val evidenceCount: Int = 0,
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
