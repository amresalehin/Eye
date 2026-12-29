package com.amresalehin.emre.ai.connections

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ColumnScope.EpisodicEventsTabContent(
    episodes: List<EpisodicEventCardModel>,
    isDiscovering: Boolean,
    resynthesizingEpisodeId: String?,
    context: Context,
    scope: CoroutineScope,
    onRunDiscovery: () -> Unit,
    onResynthesizeEpisode: (String) -> Unit,
    onFocusNode: (String) -> Unit,
    onShowMessage: (String) -> Unit,
    onClose: () -> Unit
) {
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
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ColumnScope.EpisodicSuggestionsTabContent(
    suggestions: List<SuggestedGraphLink>,
    filteredSuggestions: List<SuggestedGraphLink>,
    highConfLinks: List<SuggestedGraphLink>,
    isDiscovering: Boolean,
    suggestionFilter: SuggestionFilter,
    onSelectFilter: (SuggestionFilter) -> Unit,
    nodeById: Map<String, VisualGraphNode>,
    onAccept: (SuggestedGraphLink, GraphRelationType) -> Unit,
    onAcceptBatch: (List<SuggestedGraphLink>) -> Unit,
    onDismissSuggestion: (SuggestedGraphLink) -> Unit,
    onFocusNode: (String) -> Unit,
    onClose: () -> Unit
) {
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
                            modifier = Modifier.clickable { onSelectFilter(f) }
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

@Composable
internal fun EpisodicTabPill(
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
internal fun EpisodicMetaBadge(label: String) {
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
internal fun EpisodicPillButton(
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
