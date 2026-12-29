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


@Composable
internal fun VisualNodeInspectorCard(
    node: VisualGraphNode,
    mediaItem: MediaItem?,
    nodeById: Map<String, VisualGraphNode>,
    mediaByUri: Map<String, MediaItem>,
    neighbors: List<VisualGraphNeighbor>,
    recalls: List<AssociativeRecallHit>,
    scope: VisualGraphScope,
    canOpen: Boolean,
    canEnrich: Boolean,
    isEnriching: Boolean,
    isPathActive: Boolean,
    isLinking: Boolean,
    nodeInsight: String?,
    isGeneratingInsight: Boolean,
    pathInsight: String?,
    isExplainingPath: Boolean,
    onGenerateInsight: () -> Unit,
    onScopeChange: (VisualGraphScope) -> Unit,
    onToggleLink: () -> Unit,
    onUnpin: () -> Unit,
    onOpen: () -> Unit,
    onAskEmre: () -> Unit,
    onTogglePath: () -> Unit,
    onEnrich: () -> Unit,
    onSelectNeighbor: (VisualGraphNeighbor) -> Unit,
    onSelectRecall: (AssociativeRecallHit) -> Unit,
    onClose: () -> Unit
) {
    var detailsExpanded by remember(node.id) { mutableStateOf(false) }
    val hasExpandableDetails = neighbors.isNotEmpty() || recalls.isNotEmpty() || scope != VisualGraphScope.ALL

    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                VisualNodeThumbnail(
                    node = node,
                    mediaItem = mediaItem,
                    size = 40.dp,
                    modifier = if (canOpen) {
                        Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(onClick = onOpen)
                    } else {
                        Modifier
                    }
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = node.label,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                    )
                    Text(
                        text = "${VisualKnowledgeGraphEngine.formatNodeKindLabel(node)} · ${neighbors.size} links",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                    )
                }
                if (hasExpandableDetails) {
                    IconButton(
                        onClick = { detailsExpanded = !detailsExpanded },
                        modifier = Modifier
                            .size(32.dp)
                            .testTag("visual_inspector_expand_button")
                    ) {
                        Icon(
                            imageVector = if (detailsExpanded) Icons.Outlined.KeyboardArrowDown else Icons.Outlined.KeyboardArrowUp,
                            contentDescription = if (detailsExpanded) "Hide links" else "Show links",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                IconButton(
                    onClick = onClose,
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "Dismiss",
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            // Single Compact Action Row
            CenteredScrollablePillRow(
                rowModifier = Modifier.testTag("visual_inspector_actions_row"),
                spacing = 4.dp,
                outlinedRow = true
            ) {
                if (canOpen) {
                    VisualChoicePill(label = "Open", selected = true, onClick = onOpen)
                }
                VisualChoicePill(
                    label = if (isGeneratingInsight) "Thinking…" else "AI Insight",
                    selected = isGeneratingInsight || !nodeInsight.isNullOrBlank(),
                    onClick = { if (!isGeneratingInsight) onGenerateInsight() }
                )
                VisualChoicePill(label = "Ask", selected = false, onClick = onAskEmre)
                VisualChoicePill(label = "Link", selected = isLinking, onClick = onToggleLink)
                VisualChoicePill(label = "Path", selected = isPathActive, onClick = onTogglePath)
                if (node.isPinned) {
                    VisualChoicePill(label = "Unpin", selected = false, onClick = onUnpin)
                }
                if (canEnrich) {
                    VisualChoicePill(
                        label = if (isEnriching) "Enriching…" else "Enrich",
                        selected = isEnriching,
                        onClick = { if (!isEnriching) onEnrich() }
                    )
                }
            }

            if (!pathInsight.isNullOrBlank() || isExplainingPath) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = if (isExplainingPath) "Analyzing connection path with AI…" else pathInsight.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
                    )
                }
            }

            if (!nodeInsight.isNullOrBlank() || isGeneratingInsight) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = if (isGeneratingInsight) "Synthesizing AI insight…" else nodeInsight.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
                    )
                }
            }

            // Collapsible Secondary Details: Scope + Connected Neighbors + Related Recalls
            AnimatedVisibility(visible = detailsExpanded && hasExpandableDetails) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FileToolScrollableChoicePillRow(
                        options = VisualGraphScope.entries,
                        selectedOption = scope,
                        labelFor = { it.label },
                        onSelect = onScopeChange
                    )

                    if (neighbors.isNotEmpty()) {
                        var showAllNeighbors by remember(node.id) { mutableStateOf(false) }
                        val visibleNeighbors = if (showAllNeighbors || neighbors.size <= 12) {
                            neighbors
                        } else {
                            neighbors.take(12)
                        }
                        CenteredScrollablePillRow(
                            rowModifier = Modifier.testTag("visual_inspector_neighbors_row"),
                            spacing = 4.dp,
                            outlinedRow = true
                        ) {
                            visibleNeighbors.forEach { nb ->
                                VisualNodeChipPill(
                                    label = nb.node.label.take(20),
                                    node = nb.node,
                                    mediaItem = mediaByUri[nb.node.id] ?: mediaByUri[nb.node.sourceUri],
                                    onClick = { onSelectNeighbor(nb) }
                                )
                            }
                            if (!showAllNeighbors && neighbors.size > 12) {
                                VisualChoicePill(
                                    label = "+${neighbors.size - 12}",
                                    selected = true,
                                    onClick = { showAllNeighbors = true }
                                )
                            }
                        }
                    }

                    if (recalls.isNotEmpty()) {
                        CenteredScrollablePillRow(
                            rowModifier = Modifier.testTag("visual_inspector_recalls_row"),
                            spacing = 6.dp,
                            outlinedRow = false
                        ) {
                            recalls.forEach { hit ->
                                val recallNode = nodeById[hit.nodeId]
                                VisualNodeChipPill(
                                    label = hit.label.take(20),
                                    node = recallNode,
                                    mediaItem = recallNode?.let { mediaByUri[it.id] ?: mediaByUri[it.sourceUri] },
                                    filledUnselected = true,
                                    onClick = { onSelectRecall(hit) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
