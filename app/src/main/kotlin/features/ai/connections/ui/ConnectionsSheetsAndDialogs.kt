package com.amresalehin.emre.ai.connections

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas as AndroidCanvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path as AndroidPath
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect as AndroidRect
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.util.Size
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DateRange
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Fullscreen
import androidx.compose.material.icons.outlined.FullscreenExit
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Photo
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.core.content.FileProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import com.amresalehin.emre.AskEmreIntent
import com.amresalehin.emre.core.catalog.MediaItem
import com.amresalehin.emre.notes.KnowledgeUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin
import com.amresalehin.emre.core.ui.EmreMicIcon
import com.amresalehin.emre.core.ui.rememberVoiceInputController
import com.amresalehin.emre.files.explorer.CenteredScrollablePillRow
import com.amresalehin.emre.files.explorer.FileToolScrollableChoicePillRow
import com.amresalehin.emre.gallery.home.FastScrollSection
import com.amresalehin.emre.gallery.home.HomeFastScrollbar
import com.amresalehin.emre.notes.InAppMarkdownNoteDialog
import com.amresalehin.emre.notes.isInAppEditableTextFile
import com.amresalehin.emre.batchorganizer.FileToolTextField


internal val MANUAL_LINK_TYPES = listOf(
    GraphRelationType.SUPPORTS,
    GraphRelationType.CONTRADICTS,
    GraphRelationType.SUPERSEDES,
    GraphRelationType.PART_OF,
    GraphRelationType.CAUSES,
    GraphRelationType.DEPENDS_ON,
    GraphRelationType.RELATES_TO
)

@Composable
internal fun VisualTypedManualLinkDialog(
    sourceNode: VisualGraphNode,
    targetNode: VisualGraphNode,
    onDismiss: () -> Unit,
    onConfirm: (GraphRelationType, String) -> Unit
) {
    var selectedType by remember { mutableStateOf(GraphRelationType.SUPPORTS) }
    var reason by remember { mutableStateOf("") }

    Dialog(onDismissRequest = onDismiss) {
        Card(
            shape = RoundedCornerShape(26.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Link",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "${sourceNode.label} → ${targetNode.label}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                )
                FileToolScrollableChoicePillRow(
                    options = MANUAL_LINK_TYPES,
                    selectedOption = selectedType,
                    labelFor = { VisualKnowledgeGraphEngine.formatRelationLabel(it).replaceFirstChar { c -> c.uppercase() } },
                    onSelect = { selectedType = it }
                )
                FileToolTextField(
                    value = reason,
                    onValueChange = { reason = it.take(160) },
                    placeholder = {
                        Text(
                            text = "Reason (optional)",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    },
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        color = MaterialTheme.colorScheme.onSurface
                    ),
                    singleLine = false,
                    minLines = 1,
                    maxLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    VisualChoicePill(label = "Cancel", selected = false, filledUnselected = true, onClick = onDismiss)
                    Spacer(Modifier.width(8.dp))
                    VisualChoicePill(
                        label = "Save",
                        selected = true,
                        onClick = { onConfirm(selectedType, reason) }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun VisualGraphTuneSheet(
    linkFilter: VisualLinkFilter,
    displayOptions: VisualGraphDisplayOptions,
    suggestedCount: Int,
    pinnedCount: Int,
    onSelectLinkFilter: (VisualLinkFilter) -> Unit,
    onUpdateDisplayOptions: ((VisualGraphDisplayOptions) -> VisualGraphDisplayOptions) -> Unit,
    onSetDisplayOptions: (VisualGraphDisplayOptions) -> Unit,
    onOpenSuggestions: () -> Unit,
    onRelayoutOrResetPins: () -> Unit,
    onAskGraph: () -> Unit,
    onDiscover: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Display",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
                VisualChoicePill(
                    label = if (displayOptions.isAllVisible) "Minimal" else "Show all",
                    selected = false,
                    filledUnselected = true,
                    onClick = {
                        onSetDisplayOptions(
                            if (displayOptions.isAllVisible) VisualGraphDisplayOptions.MINIMAL
                            else VisualGraphDisplayOptions.ALL
                        )
                    }
                )
            }

            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Elements",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("visual_elements_toggle_row")
                    ) {
                        VisualChoicePill(
                            label = "Labels",
                            selected = displayOptions.showLabels,
                            filledUnselected = true,
                            onClick = { onUpdateDisplayOptions { it.copy(showLabels = !it.showLabels) } }
                        )
                        VisualChoicePill(
                            label = "Edges",
                            selected = displayOptions.showEdges,
                            filledUnselected = true,
                            onClick = { onUpdateDisplayOptions { it.copy(showEdges = !it.showEdges) } }
                        )
                        VisualChoicePill(
                            label = "Edge labels",
                            selected = displayOptions.showEdgeLabels,
                            filledUnselected = true,
                            onClick = { onUpdateDisplayOptions { it.copy(showEdgeLabels = !it.showEdgeLabels) } }
                        )
                        VisualChoicePill(
                            label = "Groups",
                            selected = displayOptions.showClusters,
                            filledUnselected = true,
                            onClick = { onUpdateDisplayOptions { it.copy(showClusters = !it.showClusters) } }
                        )
                        VisualChoicePill(
                            label = "Thumbnails",
                            selected = displayOptions.showThumbnails,
                            filledUnselected = true,
                            onClick = { onUpdateDisplayOptions { it.copy(showThumbnails = !it.showThumbnails) } }
                        )
                        VisualChoicePill(
                            label = "Grid",
                            selected = displayOptions.showGrid,
                            filledUnselected = true,
                            onClick = { onUpdateDisplayOptions { it.copy(showGrid = !it.showGrid) } }
                        )
                        VisualChoicePill(
                            label = "Mini-map",
                            selected = displayOptions.showMiniMap,
                            filledUnselected = true,
                            onClick = { onUpdateDisplayOptions { it.copy(showMiniMap = !it.showMiniMap) } }
                        )
                        VisualChoicePill(
                            label = "Filters",
                            selected = displayOptions.showFilters,
                            filledUnselected = true,
                            onClick = { onUpdateDisplayOptions { it.copy(showFilters = !it.showFilters) } }
                        )
                    }
                }
            }

            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Links",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FileToolScrollableChoicePillRow(
                        options = VisualLinkFilter.entries,
                        selectedOption = linkFilter,
                        labelFor = { it.label },
                        onSelect = onSelectLinkFilter
                    )
                }
            }

            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Actions",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        VisualChoicePill(
                            label = if (suggestedCount > 0) "Suggested · $suggestedCount" else "Suggested",
                            selected = suggestedCount > 0,
                            filledUnselected = true,
                            onClick = onOpenSuggestions
                        )
                        VisualChoicePill(
                            label = if (pinnedCount > 0) "Reset pins ($pinnedCount)" else "Relayout",
                            selected = false,
                            filledUnselected = true,
                            onClick = onRelayoutOrResetPins
                        )
                        VisualChoicePill(
                            label = "Ask Graph",
                            selected = false,
                            filledUnselected = true,
                            onClick = onAskGraph
                        )
                        VisualChoicePill(
                            label = "Discover",
                            selected = true,
                            onClick = onDiscover
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun VisualSuggestedLinksSheet(
    suggestions: List<SuggestedGraphLink>,
    nodeById: Map<String, VisualGraphNode>,
    mediaByUri: Map<String, MediaItem>,
    isDiscovering: Boolean,
    onRunDiscovery: () -> Unit,
    onAccept: (SuggestedGraphLink, GraphRelationType) -> Unit,
    onDismissSuggestion: (SuggestedGraphLink) -> Unit,
    onFocusNode: (String) -> Unit,
    onClose: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .height(520.dp)
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Suggested",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
                VisualChoicePill(
                    label = if (isDiscovering) "Scanning…" else "Discover",
                    selected = !isDiscovering,
                    filledUnselected = true,
                    onClick = { if (!isDiscovering) onRunDiscovery() }
                )
            }

            if (isDiscovering) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(2.dp))
            }

            if (suggestions.isEmpty() && !isDiscovering) {
                Box(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "No suggested links",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            } else {
                val listState = rememberLazyListState()
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        items(suggestions, key = { "${it.sourceId}|${it.targetId}" }) { item ->
                            val srcNode = nodeById[item.sourceId]
                            val dstNode = nodeById[item.targetId]
                            val srcLabel = srcNode?.label ?: item.sourceId.substringAfterLast('/')
                            val dstLabel = dstNode?.label ?: item.targetId.substringAfterLast('/')
                            var chosenType by remember(item.sourceId, item.targetId) {
                                mutableStateOf(item.relationType)
                            }
                            var editingType by remember(item.sourceId, item.targetId) {
                                mutableStateOf(false)
                            }
                            val pct = (item.confidence * 100f).toInt().coerceIn(1, 99)

                            Card(
                                shape = RoundedCornerShape(22.dp),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        if (srcNode != null) {
                                            VisualNodeThumbnail(
                                                node = srcNode,
                                                mediaItem = mediaByUri[srcNode.id] ?: mediaByUri[srcNode.sourceUri],
                                                size = 38.dp,
                                                modifier = Modifier.clickable { onFocusNode(srcNode.id) }
                                            )
                                        }
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "$srcLabel → $dstLabel",
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                softWrap = false,
                                                modifier = Modifier.clickable { onFocusNode(item.sourceId) }.basicMarquee(iterations = Int.MAX_VALUE)
                                            )
                                            Text(
                                                text = "${VisualKnowledgeGraphEngine.formatPredicateOrType(if (chosenType == item.relationType) item.predicateLabel else "", chosenType)} · $pct%",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.clickable { editingType = !editingType }
                                            )
                                        }
                                        if (dstNode != null) {
                                            VisualNodeThumbnail(
                                                node = dstNode,
                                                mediaItem = mediaByUri[dstNode.id] ?: mediaByUri[dstNode.sourceUri],
                                                size = 38.dp,
                                                modifier = Modifier.clickable { onFocusNode(dstNode.id) }
                                            )
                                        }
                                    }

                                    if (editingType) {
                                        FileToolScrollableChoicePillRow(
                                            options = MANUAL_LINK_TYPES,
                                            selectedOption = chosenType,
                                            labelFor = { VisualKnowledgeGraphEngine.formatRelationLabel(it).replaceFirstChar { c -> c.uppercase() } },
                                            onSelect = {
                                                chosenType = it
                                                editingType = false
                                            }
                                        )
                                    }

                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        VisualChoicePill(
                                            label = "Accept",
                                            selected = true,
                                            onClick = { onAccept(item, chosenType) }
                                        )
                                        VisualChoicePill(
                                            label = "Dismiss",
                                            selected = false,
                                            filledUnselected = true,
                                            onClick = { onDismissSuggestion(item) }
                                        )
                                        VisualChoicePill(
                                            label = if (editingType) "Done" else "Type",
                                            selected = editingType,
                                            filledUnselected = true,
                                            onClick = { editingType = !editingType }
                                        )
                                    }
                                }
                            }
                        }
                    }
                    HomeFastScrollbar(
                        listState = listState,
                        topContentPadding = 0.dp,
                        bottomContentPadding = 16.dp,
                        thumbColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                    )
                }
            }
        }
    }
}
