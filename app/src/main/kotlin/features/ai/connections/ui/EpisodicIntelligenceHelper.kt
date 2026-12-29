package com.amresalehin.emre.ai.connections

import android.content.Context
import com.amresalehin.emre.notes.KnowledgeLinkEvents
import com.amresalehin.emre.notes.KnowledgeVaultManager
import java.io.File
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale

enum class EpisodicHubTab(val label: String) {
    EPISODES("Episodes"),
    SUGGESTIONS("Suggested Links")
}

enum class SuggestionFilter(val label: String) {
    ALL("All"),
    AI_VERIFIED("AI Verified"),
    TWO_HOP("2-Hop"),
    CROSS_MODAL("Cross-Modal")
}

data class EpisodicEventCardModel(
    val eventId: String,
    val title: String,
    val summary: String,
    val isAiSynthesized: Boolean,
    val timestampMillis: Long,
    val dateLabel: String,
    val locationLabel: String?,
    val peopleLabels: List<String>,
    val members: List<VisualGraphNode>,
    val photoCount: Int,
    val noteCount: Int,
    val fileCount: Int,
    val webCount: Int
)

/**
 * Pure helper utilities for assembling Episodic Event timeline cards, filtering AI link
 * suggestions, and exporting episodic memories to the Knowledge Vault.
 */
object EpisodicIntelligenceHelper {

    private val DATE_FORMATTER: DateTimeFormatter =
        DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.getDefault())

    private val EDITABLE_RELATION_TYPES = listOf(
        GraphRelationType.RELATES_TO,
        GraphRelationType.SUPPORTS,
        GraphRelationType.CONTRADICTS,
        GraphRelationType.SUPERSEDES,
        GraphRelationType.PART_OF,
        GraphRelationType.CAUSES,
        GraphRelationType.SIMILAR_TO
    )

    fun editableRelationTypes(): List<GraphRelationType> = EDITABLE_RELATION_TYPES

    fun buildEpisodicCards(
        nodes: List<VisualGraphNode>,
        edges: List<VisualGraphEdge>
    ): List<EpisodicEventCardModel> {
        val events = nodes.filter { it.kind == GraphNodeKind.EVENT }
        if (events.isEmpty()) return emptyList()

        val nodeById = nodes.associateBy { it.id }
        val neighborsByEvent = HashMap<String, MutableList<VisualGraphNode>>()
        val eventIds = events.mapTo(HashSet()) { it.id }

        for (edge in edges) {
            if (edge.sourceId in eventIds) {
                nodeById[edge.targetId]?.let { n ->
                    neighborsByEvent.getOrPut(edge.sourceId) { ArrayList() }.add(n)
                }
            } else if (edge.targetId in eventIds) {
                nodeById[edge.sourceId]?.let { n ->
                    neighborsByEvent.getOrPut(edge.targetId) { ArrayList() }.add(n)
                }
            }
        }

        val zone = ZoneId.systemDefault()
        return events.map { ev ->
            val connected = neighborsByEvent[ev.id].orEmpty().distinctBy { it.id }
            val location = connected.firstOrNull { it.kind == GraphNodeKind.LOCATION }?.label
            val people = connected.filter { it.kind == GraphNodeKind.PERSON }.map { it.label }.distinct().take(6)
            val members = connected.filter {
                it.kind in setOf(
                    GraphNodeKind.PHOTO,
                    GraphNodeKind.NOTE,
                    GraphNodeKind.FILE,
                    GraphNodeKind.WEB_CLIP
                )
            }
            val rawDesc = ev.description.trim()
            val isAi = rawDesc.startsWith("AI · ")
            val cleanDesc = rawDesc.removePrefix("AI · ").trim()
            val dateLabel = if (ev.timestampMillis > 0L) {
                runCatching {
                    Instant.ofEpochMilli(ev.timestampMillis).atZone(zone).toLocalDate().format(DATE_FORMATTER)
                }.getOrDefault("")
            } else ""

            EpisodicEventCardModel(
                eventId = ev.id,
                title = ev.label.trim().ifBlank { "Untitled Episode" },
                summary = cleanDesc.ifBlank { "${members.size} connected items" },
                isAiSynthesized = isAi,
                timestampMillis = ev.timestampMillis,
                dateLabel = dateLabel,
                locationLabel = location,
                peopleLabels = people,
                members = members,
                photoCount = members.count { it.kind == GraphNodeKind.PHOTO },
                noteCount = members.count { it.kind == GraphNodeKind.NOTE },
                fileCount = members.count { it.kind == GraphNodeKind.FILE },
                webCount = members.count { it.kind == GraphNodeKind.WEB_CLIP }
            )
        }.sortedByDescending { it.timestampMillis }
    }

    fun filterSuggestions(
        suggestions: List<SuggestedGraphLink>,
        nodeById: Map<String, VisualGraphNode>,
        filter: SuggestionFilter
    ): List<SuggestedGraphLink> = when (filter) {
        SuggestionFilter.ALL -> suggestions
        SuggestionFilter.AI_VERIFIED -> suggestions.filter {
            it.method == "llm_verified" || it.method == "local_llm_verified"
        }
        SuggestionFilter.TWO_HOP -> suggestions.filter {
            it.method == "hipporag_bridge" || it.reason.contains("2-hop", ignoreCase = true)
        }
        SuggestionFilter.CROSS_MODAL -> suggestions.filter { link ->
            val a = nodeById[link.sourceId]?.kind
            val b = nodeById[link.targetId]?.kind
            a != null && b != null && a != b
        }
    }

    fun highConfidenceSuggestions(
        suggestions: List<SuggestedGraphLink>,
        minConfidence: Float = 0.85f
    ): List<SuggestedGraphLink> = suggestions.filter { it.confidence >= minConfidence }

    fun methodDisplayLabel(method: String): String = when (method) {
        "llm_verified" -> "AI Verified"
        "local_llm_verified" -> "On-Device AI"
        "hipporag_bridge" -> "2-Hop Recall"
        "embedding_bridge" -> "Semantic"
        else -> "Suggested"
    }

    fun exportEpisodeToVaultNote(
        context: Context,
        episode: EpisodicEventCardModel
    ): File? {
        val appCtx = context.applicationContext
        return runCatching {
            val root = KnowledgeVaultManager.resolveVaultRoot(appCtx)
            val dir = File(root, "episodes")
            if (!dir.exists()) dir.mkdirs()
            val safeName = episode.title
                .replace(Regex("[^a-zA-Z0-9._\\- ]+"), "_")
                .trim()
                .take(64)
                .ifBlank { "episode_${System.currentTimeMillis()}" }
            var outFile = File(dir, "$safeName.md")
            if (outFile.exists()) {
                val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                outFile = File(dir, "${safeName}_$stamp.md")
            }
            val yaml = buildString {
                appendLine("---")
                appendLine("title: \"${episode.title.replace("\"", "'")}\"")
                appendLine("type: episode")
                if (episode.dateLabel.isNotBlank()) appendLine("date: \"${episode.dateLabel}\"")
                if (!episode.locationLabel.isNullOrBlank()) {
                    appendLine("location: \"${episode.locationLabel.replace("\"", "'")}\"")
                }
                if (episode.peopleLabels.isNotEmpty()) {
                    appendLine("people: [${episode.peopleLabels.joinToString(", ") { "\"${it.replace("\"", "'")}\"" }}]")
                }
                appendLine("synthesized_by: \"${if (episode.isAiSynthesized) "AI" else "Local"}\"")
                appendLine("tags: [episode, memory]")
                appendLine("---")
                appendLine()
                appendLine("# ${episode.title}")
                appendLine()
                appendLine(episode.summary)
                if (episode.members.isNotEmpty()) {
                    appendLine()
                    appendLine("## Connected Items")
                    episode.members.forEach { m ->
                        appendLine("- **${m.kind.wire.uppercase(Locale.ROOT)}**: ${m.label}")
                    }
                }
            }
            outFile.writeText(yaml, Charsets.UTF_8)
            KnowledgeLinkEvents.notifyChanged()
            outFile
        }.getOrNull()
    }
}
