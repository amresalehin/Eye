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
                EpisodicEventsTabContent(
                    episodes = episodes,
                    isDiscovering = isDiscovering,
                    resynthesizingEpisodeId = resynthesizingEpisodeId,
                    context = context,
                    scope = scope,
                    onRunDiscovery = onRunDiscovery,
                    onResynthesizeEpisode = onResynthesizeEpisode,
                    onFocusNode = onFocusNode,
                    onShowMessage = onShowMessage,
                    onClose = onClose
                )
            } else {
                EpisodicSuggestionsTabContent(
                    suggestions = suggestions,
                    filteredSuggestions = filteredSuggestions,
                    highConfLinks = highConfLinks,
                    isDiscovering = isDiscovering,
                    suggestionFilter = suggestionFilter,
                    onSelectFilter = { suggestionFilter = it },
                    nodeById = nodeById,
                    onAccept = onAccept,
                    onAcceptBatch = onAcceptBatch,
                    onDismissSuggestion = onDismissSuggestion,
                    onFocusNode = onFocusNode,
                    onClose = onClose
                )
            }
        }
    }
}
