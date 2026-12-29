package com.amresalehin.emre.ai.connections

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.amresalehin.emre.notes.KnowledgeLinkEvents
import com.amresalehin.emre.notes.KnowledgeVaultManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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

/**
 * Monochrome two-tab intelligence hub for Auto-Synthesized Episodic Events and
 * AI-Verified / HippoRAG Link Suggestions inside Emre's Visual Knowledge Graph.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun EpisodicAndSuggestionsSheet(
    nodes: List<VisualGraphNode>,
    edges: List<VisualGraphEdge>,
    suggestions: List<SuggestedGraphLink>,
    nodeById: Map<String, VisualGraphNode>,
    isDiscovering: Boolean,
    resynthesizingEpisodeId: String?,
    graphHealth: GraphHealthReport? = null,
    onRunDiscovery: () -> Unit,
    onResynthesizeEpisode: (String) -> Unit,
    onAccept: (SuggestedGraphLink, GraphRelationType) -> Unit,
    onAcceptBatch: (List<SuggestedGraphLink>) -> Unit,
    onDismissSuggestion: (SuggestedGraphLink) -> Unit,
    onFocusNode: (String) -> Unit,
    onShowMessage: (String) -> Unit,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val episodes = remember(nodes, edges) {
        EpisodicIntelligenceHelper.buildEpisodicCards(nodes, edges)
    }

    var activeTab by remember {
        mutableStateOf(
            if (episodes.isNotEmpty() && suggestions.isEmpty()) EpisodicHubTab.EPISODES
            else if (suggestions.isNotEmpty()) EpisodicHubTab.SUGGESTIONS
            else EpisodicHubTab.EPISODES
        )
    }
    var suggestionFilter by remember { mutableStateOf(SuggestionFilter.ALL) }

    val filteredSuggestions = remember(suggestions, nodeById, suggestionFilter) {
        EpisodicIntelligenceHelper.filterSuggestions(suggestions, nodeById, suggestionFilter)
    }
    val highConfLinks = remember(filteredSuggestions) {
        EpisodicIntelligenceHelper.highConfidenceSuggestions(filteredSuggestions, minConfidence = 0.85f)
    }

    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .height(600.dp)
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 16.dp)
                .testTag("episodic_and_suggestions_sheet"),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Episodes & Links",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "${episodes.size} episodes · ${suggestions.size} pending links",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                EpisodicPillButton(
                    label = if (isDiscovering) "Synthesizing…" else "AI Consolidate",
                    icon = Icons.Outlined.AutoAwesome,
                    primary = true,
                    enabled = !isDiscovering,
                    onClick = onRunDiscovery
                )
                IconButton(onClick = onClose, modifier = Modifier.size(34.dp)) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "Close",
                        modifier = Modifier.size(19.dp)
                    )
                }
            }

            if (isDiscovering) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().height(2.dp),
                    color = MaterialTheme.colorScheme.onSurface
                )
            }

            if (graphHealth != null && graphHealth.totalNodes > 0) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Health ${graphHealth.freshnessScore}%",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "${graphHealth.orphanCount} isolated",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "${graphHealth.stubCount} gaps",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (graphHealth.staleCount > 0) {
                            Text(
                                text = "${graphHealth.staleCount} stale",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (graphHealth.brokenLinkCount > 0) {
                            Text(
                                text = "${graphHealth.brokenLinkCount} broken",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }

            // Segmented Tabs
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                EpisodicTabPill(
                    label = "Episodes (${episodes.size})",
                    selected = activeTab == EpisodicHubTab.EPISODES,
                    onClick = { activeTab = EpisodicHubTab.EPISODES },
                    modifier = Modifier.weight(1f)
                )
                EpisodicTabPill(
                    label = "Suggested (${suggestions.size})",
                    selected = activeTab == EpisodicHubTab.SUGGESTIONS,
                    onClick = { activeTab = EpisodicHubTab.SUGGESTIONS },
                    modifier = Modifier.weight(1f)
                )
            }

            if (activeTab == EpisodicHubTab.EPISODES) {
                if (episodes.isEmpty() && !isDiscovering) {
                    Box(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(horizontal = 24.dp)
                        ) {
                            Text(
                                text = "No episodic events yet",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Tap AI Consolidate to synthesize cross-modal episodes from your photos, notes, files, and web clips.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentPadding = PaddingValues(bottom = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        items(episodes, key = { it.eventId }) { ep ->
                            val isRewriting = resynthesizingEpisodeId == ep.eventId
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(18.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    // Top meta row: Date + Location + AI/Local badge
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = buildList {
                                                if (ep.dateLabel.isNotBlank()) add(ep.dateLabel)
                                                if (!ep.locationLabel.isNullOrBlank()) add(ep.locationLabel)
                                            }.joinToString(" · "),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f).basicMarquee()
                                        )
                                        Surface(
                                            shape = CircleShape,
                                            color = if (ep.isAiSynthesized) {
                                                MaterialTheme.colorScheme.onSurface
                                            } else {
                                                MaterialTheme.colorScheme.surfaceContainerHighest
                                            }
                                        ) {
                                            Text(
                                                text = if (ep.isAiSynthesized) "AI" else "Local",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = if (ep.isAiSynthesized) {
                                                    MaterialTheme.colorScheme.surface
                                                } else {
                                                    MaterialTheme.colorScheme.onSurface
                                                },
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                            )
                                        }
                                    }

                                    // Title & Narrative Summary
                                    Text(
                                        text = ep.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = ep.summary,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )

                                    // People & modality breakdown chips
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        if (ep.photoCount > 0) EpisodicMetaBadge("${ep.photoCount} photo${if (ep.photoCount == 1) "" else "s"}")
                                        if (ep.noteCount > 0) EpisodicMetaBadge("${ep.noteCount} note${if (ep.noteCount == 1) "" else "s"}")
                                        if (ep.fileCount > 0) EpisodicMetaBadge("${ep.fileCount} file${if (ep.fileCount == 1) "" else "s"}")
                                        if (ep.webCount > 0) EpisodicMetaBadge("${ep.webCount} clip${if (ep.webCount == 1) "" else "s"}")
                                        ep.peopleLabels.forEach { person ->
                                            EpisodicMetaBadge(person)
                                        }
                                    }

                                    // Clickable member previews (first 4)
                                    if (ep.members.isNotEmpty()) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .horizontalScroll(rememberScrollState()),
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            ep.members.take(5).forEach { member ->
                                                Surface(
                                                    shape = CircleShape,
                                                    color = MaterialTheme.colorScheme.surface,
                                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                                    modifier = Modifier.clickable { onFocusNode(member.id) }
                                                ) {
                                                    Text(
                                                        text = member.label.take(24),
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.onSurface,
                                                        maxLines = 1,
                                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    // Episode actions: Focus, AI Rewrite, Save to Vault
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        EpisodicPillButton(
                                            label = "Focus",
                                            icon = Icons.Outlined.Search,
                                            primary = true,
                                            enabled = true,
                                            onClick = { onFocusNode(ep.eventId) }
                                        )
                                        if (isRewriting) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(18.dp),
                                                strokeWidth = 2.dp,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                        } else {
                                            EpisodicPillButton(
                                                label = "AI Rewrite",
                                                icon = Icons.Outlined.Refresh,
                                                primary = false,
                                                enabled = resynthesizingEpisodeId == null,
                                                onClick = { onResynthesizeEpisode(ep.eventId) }
                                            )
                                        }
                                        EpisodicPillButton(
                                            label = "Vault",
                                            icon = Icons.Default.BookmarkAdd,
                                            primary = false,
                                            enabled = true,
                                            onClick = {
                                                scope.launch {
                                                    val file = withContext(Dispatchers.IO) {
                                                        EpisodicIntelligenceHelper.exportEpisodeToVaultNote(context, ep)
                                                    }
                                                    onShowMessage(
                                                        if (file != null) "Saved episode to Vault: ${file.name}"
                                                        else "Could not export episode"
                                                    )
                                                }
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                // Suggested Links tab: filter row + high-confidence batch accept
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SuggestionFilter.entries.forEach { f ->
                        val selected = f == suggestionFilter
                        Surface(
                            shape = CircleShape,
                            color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.surfaceContainerLow,
                            border = if (selected) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.clickable { suggestionFilter = f }
                        ) {
                            Text(
                                text = f.label,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (selected) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                    }
                    if (highConfLinks.size >= 2) {
                        EpisodicPillButton(
                            label = "Accept ≥85% (${highConfLinks.size})",
                            icon = Icons.Outlined.Check,
                            primary = true,
                            enabled = !isDiscovering,
                            onClick = { onAcceptBatch(highConfLinks) }
                        )
                    }
                }

                if (filteredSuggestions.isEmpty() && !isDiscovering) {
                    Box(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (suggestions.isEmpty()) {
                                "No pending link suggestions. Tap AI Consolidate to discover cross-modal & 2-hop bridges."
                            } else {
                                "No suggestions match this filter."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 24.dp)
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentPadding = PaddingValues(bottom = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        items(filteredSuggestions, key = { "${it.sourceId}|${it.targetId}" }) { item ->
                            val srcNode = nodeById[item.sourceId]
                            val dstNode = nodeById[item.targetId]
                            val srcLabel = srcNode?.label ?: item.sourceId.substringAfterLast('/')
                            val dstLabel = dstNode?.label ?: item.targetId.substringAfterLast('/')
                            var chosenType by remember(item.sourceId, item.targetId) {
                                mutableStateOf(item.relationType)
                            }
                            var showRelationPicker by remember(item.sourceId, item.targetId) {
                                mutableStateOf(false)
                            }
                            val pct = (item.confidence * 100f).toInt().coerceIn(1, 99)

                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(18.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    // Confidence + Method + Editable Relation Pill
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            EpisodicMetaBadge(EpisodicIntelligenceHelper.methodDisplayLabel(item.method))
                                            EpisodicMetaBadge("$pct%")
                                        }
                                        Surface(
                                            shape = CircleShape,
                                            color = MaterialTheme.colorScheme.surface,
                                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                            modifier = Modifier.clickable { showRelationPicker = !showRelationPicker }
                                        ) {
                                            Text(
                                                text = VisualKnowledgeGraphEngine.formatPredicateOrType(if (chosenType == item.relationType) item.predicateLabel else "", chosenType),
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                            )
                                        }
                                    }

                                    // Source -> Target clickable labels
                                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(
                                            text = "${srcNode?.kind?.wire?.uppercase(Locale.ROOT) ?: "ITEM"} · $srcLabel",
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier
                                                .clickable { onFocusNode(item.sourceId) }
                                                .basicMarquee()
                                        )
                                        Text(
                                            text = "→ ${dstNode?.kind?.wire?.uppercase(Locale.ROOT) ?: "ITEM"} · $dstLabel",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier
                                                .clickable { onFocusNode(item.targetId) }
                                                .basicMarquee()
                                        )
                                    }

                                    if (item.reason.isNotBlank()) {
                                        Text(
                                            text = item.reason,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }

                                    if (showRelationPicker) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .horizontalScroll(rememberScrollState()),
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            EpisodicIntelligenceHelper.editableRelationTypes().forEach { rel ->
                                                val sel = rel == chosenType
                                                Surface(
                                                    shape = CircleShape,
                                                    color = if (sel) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.surface,
                                                    border = if (sel) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                                    modifier = Modifier.clickable {
                                                        chosenType = rel
                                                        showRelationPicker = false
                                                    }
                                                ) {
                                                    Text(
                                                        text = VisualKnowledgeGraphEngine.formatRelationLabel(rel),
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = if (sel) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onSurface,
                                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    // Accept / Dismiss actions
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        EpisodicPillButton(
                                            label = "Accept",
                                            icon = Icons.Outlined.Check,
                                            primary = true,
                                            enabled = true,
                                            onClick = { onAccept(item, chosenType) },
                                            modifier = Modifier.weight(1f)
                                        )
                                        EpisodicPillButton(
                                            label = "Dismiss",
                                            icon = Icons.Outlined.Close,
                                            primary = false,
                                            enabled = true,
                                            onClick = { onDismissSuggestion(item) },
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EpisodicTabPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = CircleShape,
        color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.surfaceContainerLow,
        border = if (selected) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier.clickable(onClick = onClick)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = if (selected) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun EpisodicMetaBadge(label: String) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHighest
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}

@Composable
private fun EpisodicPillButton(
    label: String,
    icon: ImageVector,
    primary: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = CircleShape,
        color = if (primary) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.surface,
        border = if (primary) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier.clickable(enabled = enabled, onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (primary) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(15.dp)
            )
            Spacer(Modifier.size(5.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = if (primary) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onSurface
            )
        }
    }
}
