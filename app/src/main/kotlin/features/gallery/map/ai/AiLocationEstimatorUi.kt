package com.amresalehin.emre.gallery.map

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import com.amresalehin.emre.gallery.viewer.DetailCard
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.amresalehin.emre.core.catalog.MediaItem
import com.amresalehin.emre.core.media.ThumbnailUtils
import com.amresalehin.emre.files.explorer.CenteredScrollablePillRow
import com.amresalehin.emre.gallery.albums.CollectionBackToTopButton
import com.amresalehin.emre.gallery.home.FastScrollSection
import com.amresalehin.emre.gallery.home.HomeFastGridScrollbar
import com.amresalehin.emre.gallery.home.rememberGalleryFlingBehavior
import androidx.compose.ui.text.style.TextAlign
import org.osmdroid.util.GeoPoint
import java.text.SimpleDateFormat
import java.util.Date
import com.amresalehin.emre.files.explorer.FileToolScrollableChoicePillRow
import com.amresalehin.emre.metadata.MetadataWriteMode
import java.util.Locale

private fun formatAiEstimateLocalDate(epochMs: Long): String {
    if (epochMs <= 0L) return "Unknown date"
    return SimpleDateFormat("MMM d, yyyy", Locale.getDefault()).format(Date(epochMs))
}

private enum class AiEstimationSubTab {
    PHOTOS,
    SETTINGS
}

private enum class AiPrecisionMode(val label: String, val strict: Boolean) {
    STRICT("Strict A/A+", true),
    BALANCED("Balanced", false)
}

enum class AiApplyTarget(val label: String, val writeMode: MetadataWriteMode?) {
    MAP_ONLY("Map Only", null),
    SIDECAR("Sidecar .xmp", MetadataWriteMode.SIDECAR_ONLY),
    SMART_AUTO("Smart Auto", MetadataWriteMode.AUTO),
    EMBEDDED_ONLY("Embedded Only", MetadataWriteMode.EMBEDDED_ONLY)
}

/**
 * Separated Emre-style card container matching [TimelineSettingsCard] pixel-for-pixel.
 */
@Composable
internal fun AiSeparatedCard(
    title: String? = null,
    trailing: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (title != null || trailing != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    if (title != null) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    trailing?.invoke()
                }
            }
            content()
        }
    }
}

/**
 * Emre-style multi-toggle pill track matching Timeline's Clock/Toggle track in MapComponents.kt.
 */
@Composable
private fun AiTogglePillTrack(
    items: List<Triple<String, Boolean, () -> Unit>>,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
        modifier = modifier
            .fillMaxWidth()
            .height(40.dp)
    ) {
        CenteredScrollablePillRow(
            modifier = Modifier.fillMaxSize(),
            rowModifier = Modifier.fillMaxHeight(),
            spacing = 4.dp,
            contentPadding = PaddingValues(3.dp),
            outlinedRow = false
        ) {
            items.forEach { (label, isSelected, onClick) ->
                Surface(
                    onClick = onClick,
                    shape = CircleShape,
                    color = if (isSelected) MaterialTheme.colorScheme.inverseSurface else Color.Transparent,
                    modifier = Modifier.fillMaxHeight()
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.padding(horizontal = 12.dp)
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (isSelected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun VerificationGradeBadge(
    grade: VerificationGrade,
    modifier: Modifier = Modifier
) {
    val isTopTier = grade == VerificationGrade.A_PLUS || grade == VerificationGrade.A
    Surface(
        shape = CircleShape,
        color = if (isTopTier) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
        border = if (!isTopTier) BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)) else null,
        modifier = modifier
    ) {
        Text(
            text = grade.badge,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = if (isTopTier) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
        )
    }
}

@Composable
private fun AiInfoPillRow(
    labels: List<Pair<String, Boolean>>,
    modifier: Modifier = Modifier
) {
    if (labels.isEmpty()) return
    CenteredScrollablePillRow(
        modifier = modifier.fillMaxWidth(),
        spacing = 6.dp,
        contentPadding = PaddingValues(0.dp),
        outlinedRow = false
    ) {
        labels.forEach { (text, emphasized) ->
            Surface(
                shape = CircleShape,
                color = if (emphasized) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
                border = if (!emphasized) BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)) else null
            ) {
                Text(
                    text = text,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = if (emphasized) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (emphasized) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                        .basicMarquee(iterations = Int.MAX_VALUE)
                )
            }
        }
    }
}

/**
 * Full-tab Map drawer content for AI Location Estimation.
 * Runs process-scoped via [AiLocationEstimationManager] so navigating away from Map never cancels work,
 * and follows Emre's separated card + choice pill row + monochrome button design pixel-for-pixel.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PhotoMapAiEstimationTabContent(
    mediaItems: List<MediaItem>,
    estimatedMedia: List<Pair<MediaItem, GeoPoint>> = emptyList(),
    totalEstimatedCount: Int = estimatedMedia.size,
    unconfirmedEstimatedCount: Int = totalEstimatedCount,
    filteredBatchEstimates: List<AiLocationEstimate>? = null,
    excludedItemIds: Set<String> = emptySet(),
    onToggleReviewItem: (String) -> Unit = {},
    applyTarget: AiApplyTarget? = null,
    onSelectApplyTarget: ((AiApplyTarget) -> Unit)? = null,
    embeddedBlockedReason: String? = null,
    folderOptions: List<TimelineFolderOption> = emptyList(),
    selectedFolders: Set<String> = emptySet(),
    onToggleFolder: (String) -> Unit = {},
    onSelectAllFolders: () -> Unit = {},
    onClearFolders: () -> Unit = {},
    mediaScope: TimelineMediaScope = TimelineMediaScope.ALL,
    hasMatchedVideos: Boolean = false,
    onSelectMediaScope: (TimelineMediaScope) -> Unit = {},
    minVerificationGrade: VerificationGrade? = null,
    onSelectMinVerificationGrade: (VerificationGrade?) -> Unit = {},
    maxCep95Meters: Double? = null,
    onSelectMaxCep95Meters: (Double?) -> Unit = {},
    selectedUris: Set<String> = emptySet(),
    onToggleSelect: (String) -> Unit = {},
    onOpenPhoto: (MediaItem) -> Unit,
    showAiEstimatedOnMap: Boolean = true,
    onToggleShowAiEstimated: () -> Unit = {},
    onClearExcludedItems: () -> Unit = {},
    onRefreshMap: () -> Unit,
    onShowOnMap: (List<GeoPoint>?) -> Unit = {},
    onShowMessage: (String) -> Unit = {},
    isExpanded: Boolean = false,
    onToggleExpand: () -> Unit = {},
    onSetExpanded: (Boolean) -> Unit = {},
    onDragResizeDelta: ((Float) -> Unit)? = null,
    onDragResizeEnd: (() -> Unit)? = null,
    cornerRadius: Dp = 20.dp,
    outerPadding: PaddingValues = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 12.dp),
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val coroutineScope = rememberCoroutineScope()
    val selectionMode = selectedUris.isNotEmpty()
    val latestOnSetExpanded = rememberUpdatedState(onSetExpanded)
    val latestOnDragResizeDelta = rememberUpdatedState(onDragResizeDelta)
    val latestOnDragResizeEnd = rememberUpdatedState(onDragResizeEnd)
    val dragThresholdPx = with(density) { 40.dp.toPx() }
    val safeCornerRadius = cornerRadius.coerceAtLeast(0.dp)

    val batchState by AiLocationEstimationManager.batchState.collectAsStateWithLifecycle()
    val mediaByUri = remember(mediaItems) { mediaItems.associateBy { it.uri } }
    val batchEstimateByUri = remember(batchState.estimates) {
        batchState.estimates.associateBy { it.mediaUri }
    }
    var localApplyTarget by remember {
        mutableStateOf(
            AiApplyTarget.entries.firstOrNull {
                it.name == AiLocationSettingsStore.loadApplyTargetKey(context)
            } ?: AiApplyTarget.MAP_ONLY
        )
    }
    val effectiveApplyTarget = applyTarget ?: localApplyTarget
    val selectApplyTarget: (AiApplyTarget) -> Unit = { target ->
        if (onSelectApplyTarget != null) {
            onSelectApplyTarget(target)
        } else {
            localApplyTarget = target
            AiLocationSettingsStore.saveApplyTargetKey(context, target.name)
        }
    }

    val isEmbeddedTarget = effectiveApplyTarget == AiApplyTarget.SMART_AUTO ||
        effectiveApplyTarget == AiApplyTarget.EMBEDDED_ONLY
    val isBlockedForTarget = isEmbeddedTarget && !embeddedBlockedReason.isNullOrBlank()

    val applicableEstimates = remember(filteredBatchEstimates, batchState.estimates, excludedItemIds) {
        val base = filteredBatchEstimates ?: batchState.estimates
        if (excludedItemIds.isEmpty()) base else base.filterNot { it.mediaUri in excludedItemIds }
    }

    val hasAnyEstimates = totalEstimatedCount > 0 || batchState.estimates.isNotEmpty()
    val hasClearableEstimates = hasAnyEstimates || unconfirmedEstimatedCount > 0
    val activeCount = if (batchState.estimates.isNotEmpty()) applicableEstimates.size else totalEstimatedCount
    val confirmLabel = when {
        batchState.estimates.isEmpty() && totalEstimatedCount > 0 -> "Show $totalEstimatedCount on map"
        effectiveApplyTarget == AiApplyTarget.MAP_ONLY -> "Show ${applicableEstimates.size} on map"
        effectiveApplyTarget == AiApplyTarget.SIDECAR -> "Write ${applicableEstimates.size} .xmp"
        else -> "Apply to ${applicableEstimates.size}"
    }
    val clearAllEstimates: () -> Unit = {
        coroutineScope.launch {
            val removed = AiLocationEstimationManager.clearAllEstimates(context)
            onClearExcludedItems()
            onRefreshMap()
            onShowMessage(
                if (removed > 0) {
                    "Cleared $removed AI estimate${if (removed == 1) "" else "s"}"
                } else {
                    "No AI estimates to clear"
                }
            )
        }
    }
    var activeSubTab by remember(hasAnyEstimates) {
        mutableStateOf(if (hasAnyEstimates) AiEstimationSubTab.PHOTOS else AiEstimationSubTab.SETTINGS)
    }

    val photosGridState = rememberLazyGridState()
    val settingsScrollState = rememberScrollState()
    var showSubTabToggle by remember { mutableStateOf(true) }

    LaunchedEffect(activeSubTab, photosGridState, settingsScrollState, hasAnyEstimates) {
        if (!hasAnyEstimates) {
            showSubTabToggle = true
            return@LaunchedEffect
        }
        if (activeSubTab == AiEstimationSubTab.PHOTOS) {
            var prevIndex = photosGridState.firstVisibleItemIndex
            var prevOffset = photosGridState.firstVisibleItemScrollOffset
            snapshotFlow {
                photosGridState.firstVisibleItemIndex to photosGridState.firstVisibleItemScrollOffset
            }.collect { (idx, off) ->
                showSubTabToggle = when {
                    idx == 0 && off < 24 -> true
                    idx > prevIndex || (idx == prevIndex && off > prevOffset + 12) -> false
                    idx < prevIndex || (idx == prevIndex && off < prevOffset - 12) -> true
                    else -> showSubTabToggle
                }
                prevIndex = idx
                prevOffset = off
            }
        } else {
            var prevScroll = settingsScrollState.value
            snapshotFlow { settingsScrollState.value }.collect { pos ->
                showSubTabToggle = when {
                    pos < 24 -> true
                    pos > prevScroll + 12 -> false
                    pos < prevScroll - 12 -> true
                    else -> showSubTabToggle
                }
                prevScroll = pos
            }
        }
    }

    val calendarPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        AiLocationEstimationManager.updateOptions { it.copy(enableCalendarCrossCheck = granted) }
    }

    val precisionMode = if (batchState.options.strictPrecisionMode) {
        AiPrecisionMode.STRICT
    } else {
        AiPrecisionMode.BALANCED
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .padding(outerPadding)
            .testTag("photo_map_ai_drawer_card"),
        shape = RoundedCornerShape(safeCornerRadius),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = if (safeCornerRadius > 0.5.dp) {
            BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        } else {
            null
        },
        elevation = CardDefaults.cardElevation(defaultElevation = if (isExpanded) 0.dp else 2.dp)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Drag handle matching Explore / Places / Timeline drawers
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .pointerInput(dragThresholdPx) {
                        var cumulativeDrag = 0f
                        detectVerticalDragGestures(
                            onDragStart = { cumulativeDrag = 0f },
                            onDragEnd = {
                                val resizeEnd = latestOnDragResizeEnd.value
                                if (resizeEnd != null) {
                                    resizeEnd()
                                } else if (cumulativeDrag < -dragThresholdPx) {
                                    latestOnSetExpanded.value(true)
                                } else if (cumulativeDrag > dragThresholdPx) {
                                    latestOnSetExpanded.value(false)
                                }
                                cumulativeDrag = 0f
                            },
                            onDragCancel = {
                                latestOnDragResizeEnd.value?.invoke()
                                cumulativeDrag = 0f
                            },
                            onVerticalDrag = { change, dragAmount ->
                                val resizeDelta = latestOnDragResizeDelta.value
                                if (resizeDelta != null) {
                                    change.consume()
                                    resizeDelta(dragAmount)
                                } else {
                                    cumulativeDrag += dragAmount
                                }
                            }
                        )
                    }
                    .clickable(onClick = onToggleExpand)
                    .padding(top = 8.dp, bottom = 4.dp)
                    .testTag("photo_map_ai_drawer_handle"),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .width(36.dp)
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.32f))
                )
            }

            // Compact Photos | Settings pill toggle matching Timeline
            if (hasAnyEstimates) {
                AnimatedVisibility(
                    visible = showSubTabToggle,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically()
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 2.dp, bottom = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                            modifier = Modifier
                                .height(34.dp)
                                .testTag("photo_map_ai_subtab_toggle")
                        ) {
                            Row(
                                modifier = Modifier.padding(3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                val photosLabel = if (estimatedMedia.isNotEmpty()) {
                                    "Photos (${estimatedMedia.size})"
                                } else {
                                    "Photos"
                                }
                                listOf(
                                    AiEstimationSubTab.PHOTOS to photosLabel,
                                    AiEstimationSubTab.SETTINGS to "Settings"
                                ).forEach { (tab, label) ->
                                    val isSelected = activeSubTab == tab
                                    Surface(
                                        onClick = { activeSubTab = tab },
                                        shape = CircleShape,
                                        color = if (isSelected) MaterialTheme.colorScheme.inverseSurface else Color.Transparent,
                                        modifier = Modifier.fillMaxHeight()
                                    ) {
                                        Box(
                                            contentAlignment = Alignment.Center,
                                            modifier = Modifier.padding(horizontal = 12.dp)
                                        ) {
                                            Text(
                                                text = label,
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                                color = if (isSelected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                softWrap = false,
                                                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (activeSubTab == AiEstimationSubTab.PHOTOS && hasAnyEstimates) {
                if (estimatedMedia.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (totalEstimatedCount > 0) {
                                "No AI-estimated media in this area"
                            } else {
                                "No AI-estimated media yet"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    val aiDayGroups = remember(estimatedMedia) {
                        val grouped = LinkedHashMap<String, MutableList<MediaItem>>()
                        estimatedMedia
                            .map { it.first }
                            .sortedByDescending { item ->
                                if (item.dateTakenMillis > 0L) item.dateTakenMillis else item.dateAddedSeconds * 1000L
                            }
                            .forEach { item ->
                                val ts = if (item.dateTakenMillis > 0L) item.dateTakenMillis else item.dateAddedSeconds * 1000L
                                val dayLabel = formatAiEstimateLocalDate(ts)
                                grouped.getOrPut(dayLabel) { mutableListOf() }.add(item)
                            }
                        grouped.entries.map { it.key to it.value.toList() }
                    }

                    val showAiBackToTop by remember(photosGridState) {
                        derivedStateOf {
                            photosGridState.firstVisibleItemIndex > 0 ||
                                photosGridState.firstVisibleItemScrollOffset > 0
                        }
                    }
                    val showSavedQuickActions = batchState.estimates.isEmpty() && hasClearableEstimates
                    val aiHeaderOffset = (if (batchState.isRunning || batchState.isApplying) 1 else 0) +
                        (if (batchState.estimates.isNotEmpty() || showSavedQuickActions) 1 else 0)
                    val aiSections = remember(aiDayGroups, aiHeaderOffset) {
                        var cursor = aiHeaderOffset
                        buildList {
                            aiDayGroups.forEach { (day, entries) ->
                                add(FastScrollSection(itemIndex = cursor, label = day))
                                cursor += 1 + entries.size
                            }
                        }
                    }
                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    LazyVerticalGrid(
                        flingBehavior = rememberGalleryFlingBehavior(),
                        state = photosGridState,
                        columns = GridCells.Adaptive(minSize = 104.dp),
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("photo_map_ai_photos_grid"),
                        contentPadding = PaddingValues(
                            start = 12.dp,
                            end = 12.dp,
                            top = 10.dp,
                            bottom = if (selectionMode) 88.dp else 10.dp
                        ),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (batchState.isRunning || batchState.isApplying) {
                            item(key = "ai_grid_progress_card", span = { GridItemSpan(maxLineSpan) }) {
                                AiBatchStatusCard(
                                    batchState = batchState,
                                    hasClearableEstimates = hasClearableEstimates,
                                    showAiEstimatedOnMap = showAiEstimatedOnMap,
                                    onStart = { AiLocationEstimationManager.startBatchEstimation(context, mediaItems) },
                                    onStop = { AiLocationEstimationManager.cancelBatch(context) },
                                    onToggleShowAiEstimated = onToggleShowAiEstimated,
                                    onClear = clearAllEstimates
                                )
                            }
                        }

                        if (batchState.estimates.isNotEmpty()) {
                            item(key = "ai_grid_apply_card", span = { GridItemSpan(maxLineSpan) }) {
                                AiSeparatedCard(title = "Confirm / Write Metadata") {
                                    FileToolScrollableChoicePillRow(
                                        options = AiApplyTarget.entries,
                                        selectedOption = effectiveApplyTarget,
                                        labelFor = { it.label },
                                        onSelect = selectApplyTarget
                                    )
                                    if (isBlockedForTarget && !embeddedBlockedReason.isNullOrBlank()) {
                                        Text(
                                            text = embeddedBlockedReason,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.error,
                                            textAlign = TextAlign.Center,
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                    }
                                    Button(
                                        onClick = {
                                            val targetPoints = applicableEstimates.map { GeoPoint(it.latitude, it.longitude) }
                                            AiLocationEstimationManager.applyEstimates(
                                                context = context,
                                                mediaByUri = mediaByUri,
                                                estimates = applicableEstimates,
                                                writeToFileMode = effectiveApplyTarget.writeMode,
                                                onCompleted = { msg ->
                                                    onRefreshMap()
                                                    if (effectiveApplyTarget == AiApplyTarget.MAP_ONLY) {
                                                        onShowOnMap(targetPoints)
                                                    }
                                                    onShowMessage(msg)
                                                }
                                            )
                                        },
                                        enabled = !batchState.isApplying && !isBlockedForTarget && applicableEstimates.isNotEmpty(),
                                        shape = RoundedCornerShape(10.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = MaterialTheme.colorScheme.inverseSurface,
                                            contentColor = MaterialTheme.colorScheme.inverseOnSurface
                                        ),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(40.dp)
                                    ) {
                                        if (batchState.isApplying) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(15.dp),
                                                strokeWidth = 2.dp,
                                                color = MaterialTheme.colorScheme.inverseOnSurface
                                            )
                                            Spacer(Modifier.width(8.dp))
                                            Text("Applying…")
                                        } else {
                                            Icon(
                                                imageVector = if (effectiveApplyTarget == AiApplyTarget.MAP_ONLY) {
                                                    Icons.Outlined.LocationOn
                                                } else {
                                                    Icons.Outlined.Check
                                                },
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(Modifier.width(6.dp))
                                            Text(
                                                text = confirmLabel,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1
                                            )
                                        }
                                    }
                                    AiHideAndClearActionRow(
                                        showAiEstimatedOnMap = showAiEstimatedOnMap,
                                        enabled = !batchState.isRunning && !batchState.isApplying,
                                        onToggleHide = onToggleShowAiEstimated,
                                        onClear = clearAllEstimates
                                    )
                                }
                            }
                        } else if (showSavedQuickActions) {
                            item(key = "ai_grid_saved_actions_row", span = { GridItemSpan(maxLineSpan) }) {
                                AiHideAndClearActionRow(
                                    showAiEstimatedOnMap = showAiEstimatedOnMap,
                                    enabled = !batchState.isRunning && !batchState.isApplying,
                                    onToggleHide = onToggleShowAiEstimated,
                                    onClear = clearAllEstimates
                                )
                            }
                        }

                        aiDayGroups.forEach { (day, entries) ->
                            item(key = "ai_heading_$day", span = { GridItemSpan(maxLineSpan) }) {
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(top = 4.dp, bottom = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = day,
                                        modifier = Modifier.weight(1f),
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Text(
                                        text = "${entries.size}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            gridItems(entries, key = { it.uri }) { photo ->
                                val isSelected = photo.uri in selectedUris
                                val isIncluded = photo.uri !in excludedItemIds
                                val batchEst = batchEstimateByUri[photo.uri]
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .aspectRatio(1f)
                                        .clip(RoundedCornerShape(12.dp))
                                        .then(
                                            if (isSelected) {
                                                Modifier.border(
                                                    width = 2.dp,
                                                    color = MaterialTheme.colorScheme.inverseSurface,
                                                    shape = RoundedCornerShape(12.dp)
                                                )
                                            } else {
                                                Modifier
                                            }
                                        )
                                        .combinedClickable(
                                            onClick = {
                                                if (selectionMode) {
                                                    onToggleSelect(photo.uri)
                                                } else {
                                                    onOpenPhoto(photo)
                                                }
                                            },
                                            onLongClick = {
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                onToggleSelect(photo.uri)
                                            }
                                        )
                                ) {
                                    AsyncImage(
                                        model = remember(
                                            photo.uri,
                                            photo.dateModifiedSeconds,
                                            photo.sizeBytes,
                                            photo.durationMillis,
                                            photo.isVideo,
                                            context
                                        ) {
                                            ThumbnailUtils.buildThumbnailRequest(
                                                context = context,
                                                uri = photo.uri,
                                                cacheVersion = ThumbnailUtils.thumbnailVersionToken(photo)
                                            )
                                        },
                                        contentDescription = photo.name,
                                        contentScale = ContentScale.Crop,
                                        alpha = if (isIncluded) 1f else 0.42f,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                    if (isSelected) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .background(Color.Black.copy(alpha = 0.22f))
                                        )
                                    }
                                    if (photo.isVideo) {
                                        Surface(
                                            modifier = Modifier
                                                .align(Alignment.Center)
                                                .size(32.dp),
                                            shape = CircleShape,
                                            color = Color.Black.copy(alpha = 0.58f)
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(
                                                    Icons.Outlined.PlayArrow,
                                                    contentDescription = "Video",
                                                    tint = Color.White,
                                                    modifier = Modifier.size(22.dp)
                                                )
                                            }
                                        }
                                    }
                                    if (selectionMode) {
                                        Surface(
                                            shape = CircleShape,
                                            color = if (isSelected) {
                                                MaterialTheme.colorScheme.inverseSurface
                                            } else {
                                                Color.Black.copy(alpha = 0.35f)
                                            },
                                            border = BorderStroke(1.5.dp, Color.White.copy(alpha = 0.85f)),
                                            modifier = Modifier
                                                .align(Alignment.TopStart)
                                                .padding(6.dp)
                                                .size(22.dp)
                                        ) {
                                            if (isSelected) {
                                                Box(contentAlignment = Alignment.Center) {
                                                    Icon(
                                                        imageVector = Icons.Outlined.Check,
                                                        contentDescription = "Selected",
                                                        tint = MaterialTheme.colorScheme.inverseOnSurface,
                                                        modifier = Modifier.size(14.dp)
                                                    )
                                                }
                                            }
                                        }
                                    } else {
                                        Surface(
                                            onClick = { onToggleReviewItem(photo.uri) },
                                            shape = CircleShape,
                                            color = if (isIncluded) {
                                                MaterialTheme.colorScheme.inverseSurface
                                            } else {
                                                Color.Black.copy(alpha = 0.45f)
                                            },
                                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.7f)),
                                            modifier = Modifier
                                                .align(Alignment.TopEnd)
                                                .padding(6.dp)
                                                .size(22.dp)
                                        ) {
                                            if (isIncluded) {
                                                Box(contentAlignment = Alignment.Center) {
                                                    Icon(
                                                        imageVector = Icons.Outlined.Check,
                                                        contentDescription = null,
                                                        tint = MaterialTheme.colorScheme.inverseOnSurface,
                                                        modifier = Modifier.size(14.dp)
                                                    )
                                                }
                                            }
                                        }
                                        if (batchEst != null) {
                                            Surface(
                                                shape = RoundedCornerShape(6.dp),
                                                color = Color.Black.copy(alpha = 0.62f),
                                                modifier = Modifier
                                                    .align(Alignment.BottomStart)
                                                    .padding(5.dp)
                                            ) {
                                                Text(
                                                    text = batchEst.verificationGrade.badge,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = Color.White,
                                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    HomeFastGridScrollbar(
                        gridState = photosGridState,
                        thumbColor = MaterialTheme.colorScheme.primary,
                        sections = aiSections,
                        previewSections = aiSections
                    )
                    CollectionBackToTopButton(
                        visible = showAiBackToTop && !selectionMode,
                        onClick = { coroutineScope.launch { photosGridState.scrollToItem(0) } },
                        bottomPadding = 12.dp
                    )
                    }
                }
            } else {
                // Separated Settings Cards (matching Timeline Settings pixel-for-pixel)
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(settingsScrollState)
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    AiBatchStatusCard(
                        batchState = batchState,
                        hasClearableEstimates = hasClearableEstimates,
                        showAiEstimatedOnMap = showAiEstimatedOnMap,
                        onStart = { AiLocationEstimationManager.startBatchEstimation(context, mediaItems) },
                        onStop = { AiLocationEstimationManager.cancelBatch(context) },
                        onToggleShowAiEstimated = onToggleShowAiEstimated,
                        onClear = clearAllEstimates
                    )

                    AiSeparatedCard(title = "Target") {
                        FileToolScrollableChoicePillRow(
                            options = AiApplyTarget.entries,
                            selectedOption = effectiveApplyTarget,
                            labelFor = { it.label },
                            onSelect = selectApplyTarget
                        )
                        if (isBlockedForTarget && !embeddedBlockedReason.isNullOrBlank()) {
                            Text(
                                text = embeddedBlockedReason,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }

                    if (batchState.estimates.isNotEmpty()) {
                        AiSeparatedCard(title = "Confidence") {
                            val gradeOptions: List<VerificationGrade?> = listOf(
                                null,
                                VerificationGrade.A_PLUS,
                                VerificationGrade.A,
                                VerificationGrade.B,
                                VerificationGrade.C
                            )
                            FileToolScrollableChoicePillRow(
                                options = gradeOptions,
                                selectedOption = minVerificationGrade,
                                labelFor = { grade ->
                                    when (grade) {
                                        null -> "Any grade"
                                        else -> "${grade.badge}+"
                                    }
                                },
                                onSelect = onSelectMinVerificationGrade
                            )
                            val radiusOptions: List<Double?> = listOf(null, 50.0, 250.0, 500.0, 1000.0)
                            FileToolScrollableChoicePillRow(
                                options = radiusOptions,
                                selectedOption = radiusOptions.firstOrNull { opt ->
                                    (opt == null && maxCep95Meters == null) ||
                                        (opt != null && maxCep95Meters != null && kotlin.math.abs(opt - maxCep95Meters) < 1.0)
                                },
                                labelFor = { meters ->
                                    when {
                                        meters == null -> "Any radius"
                                        meters >= 1000.0 -> "±${(meters / 1000.0).toInt()} km"
                                        else -> "±${meters.toInt()}m"
                                    }
                                },
                                onSelect = onSelectMaxCep95Meters
                            )
                        }
                    }

                    if (folderOptions.isNotEmpty()) {
                        val allSelected = selectedFolders.size == folderOptions.size
                        AiSeparatedCard(
                            title = "Folders (${selectedFolders.size}/${folderOptions.size})",
                            trailing = {
                                Text(
                                    text = if (allSelected) "Clear" else "All",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable {
                                            if (allSelected) onClearFolders() else onSelectAllFolders()
                                        }
                                        .padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(40.dp)
                            ) {
                                CenteredScrollablePillRow(
                                    modifier = Modifier.fillMaxSize(),
                                    rowModifier = Modifier.fillMaxHeight(),
                                    spacing = 4.dp,
                                    contentPadding = PaddingValues(3.dp),
                                    outlinedRow = false
                                ) {
                                    folderOptions.forEach { folder ->
                                        val isSelected = folder.folderPath in selectedFolders
                                        Surface(
                                            onClick = { onToggleFolder(folder.folderPath) },
                                            shape = CircleShape,
                                            color = if (isSelected) MaterialTheme.colorScheme.inverseSurface else Color.Transparent,
                                            modifier = Modifier.fillMaxHeight()
                                        ) {
                                            Box(
                                                contentAlignment = Alignment.Center,
                                                modifier = Modifier.padding(horizontal = 12.dp)
                                            ) {
                                                Text(
                                                    text = "${folder.displayName} (${folder.matchedCount})",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                                    color = if (isSelected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    softWrap = false,
                                                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (hasMatchedVideos) {
                        AiSeparatedCard(title = "Scope") {
                            FileToolScrollableChoicePillRow(
                                options = TimelineMediaScope.entries,
                                selectedOption = mediaScope,
                                labelFor = { it.chipLabel },
                                onSelect = onSelectMediaScope
                            )
                        }
                    }

                    AiSeparatedCard(title = "Precision") {
                        FileToolScrollableChoicePillRow(
                            options = AiPrecisionMode.entries,
                            selectedOption = precisionMode,
                            labelFor = { it.label },
                            onSelect = { mode ->
                                AiLocationEstimationManager.updateOptions {
                                    it.copy(strictPrecisionMode = mode.strict)
                                }
                            }
                        )
                    }

                    AiSeparatedCard(title = "Signals") {
                        val opts = batchState.options
                        AiTogglePillTrack(
                            items = listOf(
                                Triple("Temporal", opts.enableTemporalAnchors) {
                                    AiLocationEstimationManager.updateOptions { it.copy(enableTemporalAnchors = !it.enableTemporalAnchors) }
                                },
                                Triple("Timeline", opts.enableTimelineSignal) {
                                    AiLocationEstimationManager.updateOptions { it.copy(enableTimelineSignal = !it.enableTimelineSignal) }
                                },
                                Triple("Visual", opts.enableVisualVpr) {
                                    AiLocationEstimationManager.updateOptions { it.copy(enableVisualVpr = !it.enableVisualVpr) }
                                },
                                Triple("Offline AI", opts.enableOfflineZeroShot) {
                                    AiLocationEstimationManager.updateOptions { it.copy(enableOfflineZeroShot = !it.enableOfflineZeroShot) }
                                },
                                Triple("OCR", opts.enableOcrClues) {
                                    AiLocationEstimationManager.updateOptions { it.copy(enableOcrClues = !it.enableOcrClues) }
                                },
                                Triple("People", opts.enableSocialCooccurrence) {
                                    AiLocationEstimationManager.updateOptions { it.copy(enableSocialCooccurrence = !it.enableSocialCooccurrence) }
                                },
                                Triple("Routine", opts.enableRoutinePrior) {
                                    AiLocationEstimationManager.updateOptions { it.copy(enableRoutinePrior = !it.enableRoutinePrior) }
                                },
                                Triple("Calendar", opts.enableCalendarCrossCheck) {
                                    if (!opts.enableCalendarCrossCheck) {
                                        val granted = ContextCompat.checkSelfPermission(
                                            context,
                                            Manifest.permission.READ_CALENDAR
                                        ) == PackageManager.PERMISSION_GRANTED
                                        if (granted) {
                                            AiLocationEstimationManager.updateOptions { it.copy(enableCalendarCrossCheck = true) }
                                        } else {
                                            calendarPermissionLauncher.launch(Manifest.permission.READ_CALENDAR)
                                        }
                                    } else {
                                        AiLocationEstimationManager.updateOptions { it.copy(enableCalendarCrossCheck = false) }
                                    }
                                },
                                Triple("Cloud VLM", opts.enableVlmReasoning) {
                                    AiLocationEstimationManager.updateOptions { it.copy(enableVlmReasoning = !it.enableVlmReasoning) }
                                }
                            )
                        )
                    }

                    AiSeparatedCard(title = "Verification") {
                        val opts = batchState.options
                        AiTogglePillTrack(
                            items = listOf(
                                Triple("Physics", opts.enablePhysicsVerification) {
                                    AiLocationEstimationManager.updateOptions { it.copy(enablePhysicsVerification = !it.enablePhysicsVerification) }
                                },
                                Triple("Camera Pair", opts.enableCameraAwarePairing) {
                                    AiLocationEstimationManager.updateOptions { it.copy(enableCameraAwarePairing = !it.enableCameraAwarePairing) }
                                },
                                Triple("Skip Junk", opts.skipScreenshotsAndDownloads) {
                                    AiLocationEstimationManager.updateOptions { it.copy(skipScreenshotsAndDownloads = !it.skipScreenshotsAndDownloads) }
                                },
                                Triple("File Time", opts.allowFileTimeFallback) {
                                    AiLocationEstimationManager.updateOptions { it.copy(allowFileTimeFallback = !it.allowFileTimeFallback) }
                                }
                            )
                        )
                    }

                    if (activeCount > 0 || hasClearableEstimates || batchState.isApplying) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 4.dp, bottom = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (activeCount > 0 || batchState.isApplying) {
                                val canApplyAi = !batchState.isApplying && !batchState.isRunning &&
                                    !(batchState.estimates.isNotEmpty() && isBlockedForTarget) && activeCount > 0
                                Surface(
                                    onClick = {
                                        if (batchState.estimates.isNotEmpty()) {
                                            val targetPoints = applicableEstimates.map { GeoPoint(it.latitude, it.longitude) }
                                            AiLocationEstimationManager.applyEstimates(
                                                context = context,
                                                mediaByUri = mediaByUri,
                                                estimates = applicableEstimates,
                                                writeToFileMode = effectiveApplyTarget.writeMode,
                                                onCompleted = { msg ->
                                                    onRefreshMap()
                                                    if (effectiveApplyTarget == AiApplyTarget.MAP_ONLY) {
                                                        onShowOnMap(targetPoints)
                                                    }
                                                    onShowMessage(msg)
                                                }
                                            )
                                        } else if (totalEstimatedCount > 0) {
                                            onShowOnMap(null)
                                        }
                                    },
                                    enabled = canApplyAi,
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (canApplyAi || batchState.isApplying) {
                                        MaterialTheme.colorScheme.inverseSurface
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerHigh
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(40.dp)
                                        .testTag("photo_map_ai_apply_button")
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.Center,
                                        modifier = Modifier.padding(horizontal = 14.dp)
                                    ) {
                                        val contentTint = if (canApplyAi || batchState.isApplying) {
                                            MaterialTheme.colorScheme.inverseOnSurface
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        }
                                        if (batchState.isApplying) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(15.dp),
                                                strokeWidth = 2.dp,
                                                color = contentTint
                                            )
                                            Spacer(Modifier.width(8.dp))
                                            Text(
                                                text = "Applying…",
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = contentTint
                                            )
                                        } else {
                                            Icon(
                                                imageVector = Icons.Outlined.Check,
                                                contentDescription = null,
                                                tint = contentTint,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(Modifier.width(6.dp))
                                            Text(
                                                text = confirmLabel,
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = contentTint,
                                                maxLines = 1,
                                                softWrap = false,
                                                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        Spacer(Modifier.height(10.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun AiHideAndClearActionRow(
    showAiEstimatedOnMap: Boolean,
    enabled: Boolean,
    onToggleHide: () -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            onClick = onToggleHide,
            enabled = enabled,
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
            modifier = Modifier
                .weight(1f)
                .height(40.dp)
                .testTag("photo_map_ai_hide_button")
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
                modifier = Modifier.padding(horizontal = 12.dp)
            ) {
                Icon(
                    imageVector = if (showAiEstimatedOnMap) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = if (showAiEstimatedOnMap) "Hide" else "Show",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
        Surface(
            onClick = onClear,
            enabled = enabled,
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
            modifier = Modifier
                .weight(1f)
                .height(40.dp)
                .testTag("photo_map_ai_clear_button")
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
                modifier = Modifier.padding(horizontal = 12.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.DeleteSweep,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "Clear",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

@Composable
private fun AiBatchStatusCard(
    batchState: AiLocationBatchState,
    hasClearableEstimates: Boolean = batchState.estimates.isNotEmpty(),
    showAiEstimatedOnMap: Boolean = true,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onToggleShowAiEstimated: () -> Unit = {},
    onClear: () -> Unit
) {
    val statusBadge = when {
        batchState.isRunning && batchState.totalCandidates > 0 ->
            "${batchState.processedCount} / ${batchState.totalCandidates}"
        batchState.isRunning -> "Running"
        batchState.estimates.isNotEmpty() -> "${batchState.estimates.size} found"
        else -> "Ready"
    }

    AiSeparatedCard(
        title = "AI Location",
        trailing = {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
            ) {
                Text(
                    text = statusBadge,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }
        }
    ) {
        val statusText = batchState.error ?: batchState.statusMessage?.takeIf { it.isNotBlank() }
        if (statusText != null) {
            Text(
                text = statusText,
                style = MaterialTheme.typography.bodySmall,
                color = if (batchState.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
            )
        }

        if (batchState.isRunning) {
            if (batchState.totalCandidates > 0) {
                val progress = (batchState.processedCount.toFloat() / batchState.totalCandidates.toFloat()).coerceIn(0f, 1f)
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(CircleShape),
                    color = MaterialTheme.colorScheme.inverseSurface,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHigh
                )
            } else {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(CircleShape),
                    color = MaterialTheme.colorScheme.inverseSurface,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHigh
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (batchState.isRunning) {
                Surface(
                    onClick = onStop,
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                    modifier = Modifier
                        .weight(1f)
                        .height(40.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                        modifier = Modifier.padding(horizontal = 12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "Stop",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            } else {
                Surface(
                    onClick = onStart,
                    enabled = !batchState.isApplying,
                    shape = RoundedCornerShape(10.dp),
                    color = if (!batchState.isApplying) {
                        MaterialTheme.colorScheme.inverseSurface
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    modifier = Modifier
                        .weight(1f)
                        .height(40.dp)
                        .testTag("photo_map_ai_start_button")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                        modifier = Modifier.padding(horizontal = 12.dp)
                    ) {
                        val tint = if (!batchState.isApplying) {
                            MaterialTheme.colorScheme.inverseOnSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                        Icon(
                            imageVector = Icons.Outlined.AutoAwesome,
                            contentDescription = null,
                            tint = tint,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (batchState.estimates.isNotEmpty()) "Re-scan" else "Estimate",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = tint,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                        )
                    }
                }
            }
        }
        if (!batchState.isRunning && hasClearableEstimates) {
            AiHideAndClearActionRow(
                showAiEstimatedOnMap = showAiEstimatedOnMap,
                enabled = !batchState.isApplying,
                onToggleHide = onToggleShowAiEstimated,
                onClear = onClear
            )
        }
    }
}

@Composable
private fun AiInlineEditRow(
    initialQuery: String,
    isSaving: Boolean,
    errorText: String?,
    onSave: (String) -> Unit,
    onCancel: () -> Unit
) {
    var text by remember(initialQuery) { mutableStateOf(initialQuery) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            placeholder = { Text("Place or lat, lon") },
            singleLine = true,
            isError = errorText != null,
            supportingText = errorText?.let { err -> { Text(err) } },
            shape = RoundedCornerShape(22.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = MaterialTheme.colorScheme.surface,
                unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                focusedBorderColor = MaterialTheme.colorScheme.primary,
                unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.75f)
            ),
            modifier = Modifier.fillMaxWidth()
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = { onSave(text) },
                enabled = !isSaving && text.isNotBlank(),
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface
                ),
                modifier = Modifier
                    .weight(1f)
                    .height(40.dp)
            ) {
                Text(if (isSaving) "Saving…" else "Save", fontWeight = FontWeight.SemiBold)
            }
            OutlinedButton(
                onClick = onCancel,
                enabled = !isSaving,
                shape = CircleShape,
                modifier = Modifier.height(40.dp)
            ) {
                Text("Cancel")
            }
        }
    }
}

@Composable
private fun AiEstimateResultCard(
    estimate: AiLocationEstimate,
    item: MediaItem?,
    showMiniMap: Boolean,
    onToggleMiniMap: () -> Unit,
    onOpenPhoto: () -> Unit,
    onConfirm: () -> Unit,
    onReject: () -> Unit
) {
    val context = LocalContext.current
    var isEditing by remember(estimate.mediaUri) { mutableStateOf(false) }
    var isSavingEdit by remember(estimate.mediaUri) { mutableStateOf(false) }
    var editError by remember(estimate.mediaUri) { mutableStateOf<String?>(null) }
    val coordText = String.format(Locale.US, "%.4f, %.4f", estimate.latitude, estimate.longitude)
    AiSeparatedCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (item != null) {
                AsyncImage(
                    model = item.uri,
                    contentDescription = item.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(56.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(onClick = onOpenPhoto)
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = estimate.placeName ?: coordText,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .weight(1f)
                            .basicMarquee(iterations = Int.MAX_VALUE)
                    )
                    Spacer(Modifier.width(8.dp))
                    VerificationGradeBadge(grade = estimate.verificationGrade)
                }
                Text(
                    text = buildString {
                        if (estimate.placeName != null) {
                            append(coordText)
                            append(" · ")
                        }
                        append(estimate.formatCep95())
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                )

            }
        }

        val pills = buildList {
            estimate.distinctSources.forEach { add(it.shortLabel to true) }
            if (estimate.signals.size >= 2) {
                val raimLabel = when {
                    estimate.raimExcludedCount > 0 -> "RAIM FDE −${estimate.raimExcludedCount}"
                    estimate.raimIntegrityPass -> "RAIM Pass"
                    else -> "RAIM Warn"
                }
                add(raimLabel to false)
            }
            estimate.mgrsCoordinate?.takeIf { it.isNotBlank() }?.let { add(it to false) }
        }
        AiInfoPillRow(labels = pills)

        if (showMiniMap) {
            AiLocationMiniMapPreview(
                estimate = estimate,
                height = 148.dp
            )
        }

        if (isEditing) {
            AiInlineEditRow(
                initialQuery = estimate.placeName ?: coordText,
                isSaving = isSavingEdit,
                errorText = editError,
                onSave = { query ->
                    isSavingEdit = true
                    editError = null
                    AiLocationEstimationManager.editEstimateLocation(
                        context = context,
                        mediaUri = estimate.mediaUri,
                        query = query,
                        saveToCacheDirectly = false,
                        onError = { err ->
                            editError = err
                            isSavingEdit = false
                        },
                        onCompleted = {
                            isSavingEdit = false
                            isEditing = false
                        }
                    )
                },
                onCancel = {
                    isEditing = false
                    editError = null
                }
            )
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = onConfirm,
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.inverseSurface,
                        contentColor = MaterialTheme.colorScheme.inverseOnSurface
                    ),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(40.dp)
                ) {
                    Icon(Icons.Outlined.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Confirm", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                }
                OutlinedButton(
                    onClick = { isEditing = true },
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                    modifier = Modifier.height(40.dp)
                ) {
                    Icon(Icons.Outlined.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Edit", style = MaterialTheme.typography.labelMedium)
                }
                OutlinedButton(
                    onClick = onToggleMiniMap,
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                    modifier = Modifier.height(40.dp)
                ) {
                    Icon(Icons.Outlined.LocationOn, contentDescription = null, modifier = Modifier.size(16.dp))
                }
                OutlinedButton(
                    onClick = onReject,
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                    modifier = Modifier.height(40.dp)
                ) {
                    Icon(Icons.Outlined.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}

/**
 * Compact header dropdown pill for AI Location precision mode, matching the
 * Description AI provider selector and People face engine selector in the Viewer sheet.
 */
@Composable
fun ViewerAiLocationPrecisionPill(
    modifier: Modifier = Modifier
) {
    val batchState by AiLocationEstimationManager.batchState.collectAsStateWithLifecycle()
    val precisionMode = if (batchState.options.strictPrecisionMode) {
        AiPrecisionMode.STRICT
    } else {
        AiPrecisionMode.BALANCED
    }
    var menuExpanded by remember { mutableStateOf(false) }

    Box(modifier = modifier) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
            modifier = Modifier.clickable { menuExpanded = true }
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = precisionMode.label,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    softWrap = false
                )
                Icon(
                    imageVector = Icons.Outlined.ArrowDropDown,
                    contentDescription = "Switch AI location precision",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
        DropdownMenu(
            expanded = menuExpanded,
            onDismissRequest = { menuExpanded = false }
        ) {
            AiPrecisionMode.entries.forEach { mode ->
                DropdownMenuItem(
                    text = { Text(mode.label) },
                    trailingIcon = if (mode == precisionMode) {
                        {
                            Icon(
                                imageVector = Icons.Outlined.Check,
                                contentDescription = "Selected precision mode",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    } else null,
                    onClick = {
                        menuExpanded = false
                        AiLocationEstimationManager.updateOptions {
                            it.copy(strictPrecisionMode = mode.strict)
                        }
                    }
                )
            }
        }
    }
}

/**
 * Inline AI Location Estimation controls inside the Photo Viewer details drawer.
 *
 * - Uses [DetailCard] and compact empty-state pills to match the Viewer detail sheet design.
 * - Process-scoped via [AiLocationEstimationManager.singleStates]: closing the details drawer
 *   never cancels an in-flight estimation, confirmation, or propagation.
 */
@Composable
fun ViewerAiLocationEstimationCard(
    item: MediaItem,
    hasExistingLocation: Boolean,
    isEstimatedLocation: Boolean,
    onEditLocation: () -> Unit,
    onConfirmCachedLocation: () -> Unit,
    onRejectCachedLocation: () -> Unit,
    onLocationUpdated: () -> Unit,
    onOpenMap: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val singleStates by AiLocationEstimationManager.singleStates.collectAsStateWithLifecycle()
    var isEditingInline by remember(item.uri) { mutableStateOf(false) }
    var isSavingEdit by remember(item.uri) { mutableStateOf(false) }
    var editError by remember(item.uri) { mutableStateOf<String?>(null) }
    val taskState = singleStates[item.uri]
    val est = taskState?.estimate

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("viewer_ai_location_card"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (taskState?.isRunning == true) {
            DetailCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "Estimating location…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .weight(1f)
                            .basicMarquee(iterations = Int.MAX_VALUE)
                    )
                    TextButton(
                        onClick = { AiLocationEstimationManager.cancelSinglePhotoEstimation(item.uri, context) },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text("Cancel", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        } else if (est != null) {
            DetailCard {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    val coordText = String.format(Locale.US, "%.5f, %.5f", est.latitude, est.longitude)
                    val isHighConfidence = taskState.isSavedConfirmed ||
                        est.verificationGrade == VerificationGrade.A_PLUS ||
                        est.verificationGrade == VerificationGrade.A
                    val badgeLabel = when {
                        taskState.isApplying -> "Saving…"
                        taskState.isSavedConfirmed -> "Confirmed"
                        else -> est.verificationGrade.badge
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (isHighConfidence) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHigh
                            },
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                        ) {
                            Text(
                                text = "AI Estimate · $badgeLabel",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = if (isHighConfidence) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                        IconButton(
                            onClick = {
                                AiLocationEstimationManager.startSinglePhotoEstimation(
                                    context = context,
                                    item = item
                                )
                            },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Refresh,
                                contentDescription = "Re-estimate location",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    AiLocationMiniMapPreview(
                        estimate = est,
                        height = 148.dp
                    )

                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = est.placeName ?: coordText,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                        )
                        Text(
                            text = buildString {
                                if (est.placeName != null) {
                                    append(coordText)
                                    append(" · ")
                                }
                                append(est.formatCep95())
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                        )
                    }

                    val pills = buildList {
                        est.distinctSources.forEach { add(it.shortLabel to true) }
                        if (est.signals.size >= 2) {
                            val raimLabel = when {
                                est.raimExcludedCount > 0 -> "RAIM FDE −${est.raimExcludedCount}"
                                est.raimIntegrityPass -> "RAIM Pass"
                                else -> "RAIM Warn"
                            }
                            add(raimLabel to false)
                        }
                        est.mgrsCoordinate?.takeIf { it.isNotBlank() }?.let { add(it to false) }
                    }
                    AiInfoPillRow(labels = pills)

                    if (taskState.isSavedConfirmed && taskState.similarMatches.isNotEmpty()) {
                        Button(
                            onClick = {
                                AiLocationEstimationManager.propagateSinglePhotoMatches(
                                    context = context,
                                    mediaUri = item.uri,
                                    estimate = est,
                                    matches = taskState.similarMatches.map { it.first },
                                    onCompleted = { onLocationUpdated() }
                                )
                            },
                            enabled = !taskState.isPropagating,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(42.dp)
                        ) {
                            Text(
                                text = if (taskState.isPropagating) "Applying…" else "Apply to ${taskState.similarMatches.size} matching",
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                AiLocationEstimationManager.confirmSinglePhotoEstimate(
                                    context = context,
                                    item = item,
                                    estimate = est,
                                    onCompleted = onLocationUpdated
                                )
                            },
                            enabled = !taskState.isApplying && !taskState.isSavedConfirmed,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(42.dp)
                        ) {
                            Icon(Icons.Outlined.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = if (taskState.isSavedConfirmed) "Confirmed" else "Confirm",
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                        }
                        OutlinedButton(
                            onClick = {
                                AiLocationEstimationManager.applyEstimates(
                                    context = context,
                                    mediaByUri = mapOf(item.uri to item),
                                    estimates = listOf(est),
                                    writeToFileMode = MetadataWriteMode.AUTO,
                                    onCompleted = { onLocationUpdated() }
                                )
                            },
                            enabled = !taskState.isApplying,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.height(42.dp)
                        ) {
                            Text("Write EXIF", fontWeight = FontWeight.Medium)
                        }
                    }

                    if (isEditingInline) {
                        AiInlineEditRow(
                            initialQuery = est.placeName ?: coordText,
                            isSaving = isSavingEdit,
                            errorText = editError,
                            onSave = { query ->
                                isSavingEdit = true
                                editError = null
                                AiLocationEstimationManager.editEstimateLocation(
                                    context = context,
                                    mediaUri = item.uri,
                                    query = query,
                                    saveToCacheDirectly = true,
                                    onError = { err ->
                                        editError = err
                                        isSavingEdit = false
                                    },
                                    onCompleted = {
                                        isSavingEdit = false
                                        isEditingInline = false
                                        onLocationUpdated()
                                    }
                                )
                            },
                            onCancel = {
                                isEditingInline = false
                                editError = null
                            }
                        )
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (onOpenMap != null) {
                                TextButton(
                                    onClick = onOpenMap,
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    modifier = Modifier.testTag("viewer_ai_show_on_map_button")
                                ) {
                                    Icon(Icons.Outlined.LocationOn, contentDescription = null, modifier = Modifier.size(15.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Show on map", style = MaterialTheme.typography.labelMedium)
                                }
                            }
                            TextButton(
                                onClick = { isEditingInline = true },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                Icon(Icons.Outlined.Edit, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Edit", style = MaterialTheme.typography.labelMedium)
                            }
                            TextButton(
                                onClick = {
                                    AiLocationEstimationManager.rejectSinglePhotoEstimate(
                                        context = context,
                                        mediaUri = item.uri,
                                        estimate = est,
                                        onCompleted = onLocationUpdated
                                    )
                                },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                modifier = Modifier.testTag("viewer_ai_clear_button")
                            ) {
                                Icon(
                                    Icons.Outlined.DeleteSweep,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    "Clear",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                }
            }
        } else {
            // Idle / Error / Cached Estimated state
            if (isEstimatedLocation) {
                DetailCard {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Button(
                                onClick = onConfirmCachedLocation,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(40.dp)
                            ) {
                                Icon(Icons.Outlined.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Confirm", fontWeight = FontWeight.SemiBold, maxLines = 1)
                            }
                            OutlinedButton(
                                onClick = {
                                    AiLocationEstimationManager.startSinglePhotoEstimation(
                                        context = context,
                                        item = item
                                    )
                                },
                                shape = RoundedCornerShape(12.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                                modifier = Modifier
                                    .height(40.dp)
                                    .testTag("viewer_ai_estimate_button")
                            ) {
                                Icon(Icons.Outlined.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(5.dp))
                                Text("Re-estimate", maxLines = 1)
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (onOpenMap != null) {
                                TextButton(
                                    onClick = onOpenMap,
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    modifier = Modifier.testTag("viewer_ai_show_on_map_button")
                                ) {
                                    Icon(Icons.Outlined.LocationOn, contentDescription = null, modifier = Modifier.size(15.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Show on map", style = MaterialTheme.typography.labelMedium)
                                }
                            }
                            TextButton(
                                onClick = onRejectCachedLocation,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                modifier = Modifier.testTag("viewer_ai_clear_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.DeleteSweep,
                                    contentDescription = "Clear estimated location",
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = "Clear",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                }
            } else {
                // Compact empty-state / action pills matching "Add to album" / "Add tag" / "Configure AI"
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.6f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)),
                        modifier = Modifier
                            .clickable {
                                AiLocationEstimationManager.startSinglePhotoEstimation(
                                    context = context,
                                    item = item
                                )
                            }
                            .testTag("viewer_ai_estimate_button")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.AutoAwesome,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = if (hasExistingLocation) "Re-estimate with AI" else "AI Estimate",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                    if (!hasExistingLocation) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.6f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)),
                            modifier = Modifier.clickable(onClick = onEditLocation)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Add,
                                    contentDescription = null,
                                    modifier = Modifier.size(14.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = "Add location",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            }

            taskState?.error?.let { err ->
                Text(
                    text = err,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            } ?: taskState?.statusMessage?.let { msg ->
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}


/**
 * Floating Emre-style bottom selection toolbar for long-tapped AI-estimated photos in [MapScreen].
 * Matches [HomeSelectionToolbar] container geometry and monochrome design tokens.
 */
@Composable
fun AiEstimateSelectionToolbar(
    allSelectedHidden: Boolean,
    onConfirm: () -> Unit,
    onWrong: () -> Unit,
    onDismissEstimate: () -> Unit,
    onToggleHide: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 6.dp,
        shadowElevation = 10.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier = modifier
            .fillMaxWidth()
            .height(64.dp)
            .testTag("ai_estimate_selection_toolbar")
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            AiSelectionToolbarAction(
                label = "Confirm",
                icon = Icons.Outlined.Check,
                tint = MaterialTheme.colorScheme.onSurface,
                testTag = "ai_selection_confirm_button",
                onClick = onConfirm,
                modifier = Modifier.weight(1f)
            )
            AiSelectionToolbarAction(
                label = "Wrong",
                icon = Icons.Outlined.Close,
                tint = MaterialTheme.colorScheme.error,
                testTag = "ai_selection_wrong_button",
                onClick = onWrong,
                modifier = Modifier.weight(1f)
            )
            AiSelectionToolbarAction(
                label = "Dismiss",
                icon = Icons.Outlined.DeleteSweep,
                tint = MaterialTheme.colorScheme.error,
                testTag = "ai_selection_dismiss_button",
                onClick = onDismissEstimate,
                modifier = Modifier.weight(1f)
            )
            AiSelectionToolbarAction(
                label = if (allSelectedHidden) "Show" else "Hide",
                icon = if (allSelectedHidden) Icons.Outlined.Visibility else Icons.Outlined.VisibilityOff,
                tint = MaterialTheme.colorScheme.onSurface,
                testTag = "ai_selection_hide_button",
                onClick = onToggleHide,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun AiSelectionToolbarAction(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tint: Color,
    testTag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        color = Color.Transparent,
        modifier = modifier
            .fillMaxHeight()
            .padding(vertical = 4.dp)
            .testTag(testTag)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = tint,
                modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
                color = tint,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}
