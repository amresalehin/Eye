package com.amresalehin.emregallery.people.ui

import android.graphics.RectF
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CompareArrows
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.FilterCenterFocus
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.MergeType
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.outlined.ArrowForward
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.amresalehin.emregallery.people.engine.BuffaloLFaceEngine
import com.amresalehin.emregallery.people.data.CorrectionActionType
import com.amresalehin.emregallery.people.data.CorrectionHistoryEntry
import com.amresalehin.emregallery.people.data.CorrectionHistoryFaceRef
import com.amresalehin.emregallery.people.data.CorrectionHistoryVisual
import com.amresalehin.emregallery.people.data.PersonSummary
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.material3.ExperimentalMaterial3Api
import com.amresalehin.emregallery.files.explorer.CenteredScrollablePillRow
import com.amresalehin.emregallery.gallery.albums.CollectionBackToTopButton
import com.amresalehin.emregallery.gallery.home.HomeFastScrollbar
import com.amresalehin.emregallery.gallery.home.rememberGalleryFlingBehavior
import com.amresalehin.emregallery.gallery.viewer.FaceCropThumbnail

internal enum class HistoryFilter(val label: String) {
    ALL("All"),
    ACTIVE("Active"),
    UNDONE("Undone")
}

internal fun filterCorrectionHistory(
    entries: List<CorrectionHistoryEntry>,
    filter: HistoryFilter
): List<CorrectionHistoryEntry> = when (filter) {
    HistoryFilter.ALL -> entries
    HistoryFilter.ACTIVE -> entries.filter { !it.isReverted && it.revertedAt == null }
    HistoryFilter.UNDONE -> entries.filter { it.isReverted || it.revertedAt != null }
}

internal fun historyActionLabel(actionType: CorrectionActionType): String = when (actionType) {
    CorrectionActionType.MERGE_PEOPLE -> "Merge"
    CorrectionActionType.RENAME_PERSON -> "Rename"
    CorrectionActionType.ASSIGN_FACES -> "Assign"
    CorrectionActionType.SPLIT_FACES -> "Split"
    CorrectionActionType.DISMISS_FACES -> "Dismiss"
    CorrectionActionType.UPDATE_PRIVACY -> "Privacy"
    CorrectionActionType.UPDATE_FACE_BOX -> "Face box"
}

private fun historyActionIcon(actionType: CorrectionActionType): ImageVector = when (actionType) {
    CorrectionActionType.MERGE_PEOPLE -> Icons.Default.MergeType
    CorrectionActionType.RENAME_PERSON -> Icons.Outlined.Edit
    CorrectionActionType.ASSIGN_FACES -> Icons.Default.PersonAdd
    CorrectionActionType.SPLIT_FACES -> Icons.Default.CompareArrows
    CorrectionActionType.DISMISS_FACES -> Icons.Default.VisibilityOff
    CorrectionActionType.UPDATE_PRIVACY -> Icons.Default.Shield
    CorrectionActionType.UPDATE_FACE_BOX -> Icons.Default.FilterCenterFocus
}

internal fun formatHistoryRelativeTime(
    timestampMillis: Long,
    nowMillis: Long = System.currentTimeMillis()
): String {
    if (timestampMillis <= 0L) return ""
    val diff = (nowMillis - timestampMillis).coerceAtLeast(0L)
    val minuteMs = 60_000L
    val hourMs = 60 * minuteMs
    val dayMs = 24 * hourMs
    return when {
        diff < minuteMs -> "Just now"
        diff < hourMs -> "${diff / minuteMs}m ago"
        diff < dayMs -> "${diff / hourMs}h ago"
        diff < 7 * dayMs -> "${diff / dayMs}d ago"
        else -> SimpleDateFormat("d MMM", Locale.getDefault()).format(Date(timestampMillis))
    }
}

private fun CorrectionHistoryFaceRef.toBoundsRect(): RectF? =
    if (boxRight > boxLeft && boxBottom > boxTop) RectF(boxLeft, boxTop, boxRight, boxBottom) else null

/**
 * Dedicated History tab screen showing recoverable face/person management actions
 * with inline visual previews of affected faces, avatars, and before/after changes.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PeopleHistoryView(
    entries: List<CorrectionHistoryEntry>,
    peopleById: Map<String, PersonSummary> = emptyMap(),
    engineId: String = BuffaloLFaceEngine.ENGINE_ID,
    onBack: () -> Unit,
    onUndoEntry: (CorrectionHistoryEntry) -> Unit,
    onClearHistory: () -> Unit,
    listState: LazyListState = rememberLazyListState(),
    bottomContentPadding: Dp = PEOPLE_FLOATING_BAR_CLEARANCE,
    isRefreshing: Boolean = false,
    onRefresh: (() -> Unit)? = null
) {
    var activeFilter by remember { mutableStateOf(HistoryFilter.ALL) }
    var showClearDialog by remember { mutableStateOf(false) }

    val activeCount = remember(entries) {
        entries.count { !it.isReverted && it.revertedAt == null }
    }
    val undoneCount = entries.size - activeCount
    val showFilterRow = activeCount > 0 && undoneCount > 0

    val visibleEntries = remember(entries, activeFilter, showFilterRow) {
        if (!showFilterRow) entries else filterCorrectionHistory(entries, activeFilter)
    }

    val scope = rememberCoroutineScope()
    val showBackToTop by remember(listState) {
        derivedStateOf {
            listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        PeopleFloatingTopBar(
            title = if (activeCount > 0) "History · $activeCount" else "History",
            onBack = onBack,
            actions = {
                if (entries.isNotEmpty()) {
                    IconButton(
                        onClick = { showClearDialog = true },
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.DeleteSweep,
                            contentDescription = "Clear history",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        )

        if (showFilterRow) {
            CenteredScrollablePillRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 6.dp),
                spacing = 8.dp,
                contentPadding = PaddingValues(horizontal = 16.dp)
            ) {
                HistoryFilter.entries.forEach { filter ->
                    val label = when (filter) {
                        HistoryFilter.ALL -> "All · ${entries.size}"
                        HistoryFilter.ACTIVE -> "Active · $activeCount"
                        HistoryFilter.UNDONE -> "Undone · $undoneCount"
                    }
                    PeopleMinimalPill(
                        label = label,
                        selected = activeFilter == filter,
                        onClick = { activeFilter = filter }
                    )
                }
            }
        }

        if (visibleEntries.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(bottom = bottomContentPadding),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.History,
                        contentDescription = null,
                        modifier = Modifier.size(36.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "No history yet",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                val historyHaptic = LocalHapticFeedback.current
                val historyPullState = rememberPullToRefreshState()
                PullToRefreshBox(
                    isRefreshing = isRefreshing,
                    onRefresh = {
                        historyHaptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onRefresh?.invoke()
                    },
                    modifier = Modifier.fillMaxSize(),
                    state = historyPullState,
                    indicator = {
                        PullToRefreshDefaults.Indicator(
                            state = historyPullState,
                            isRefreshing = isRefreshing,
                            modifier = Modifier.align(Alignment.TopCenter)
                        )
                    }
                ) {
                LazyColumn(
                    state = listState,
                    flingBehavior = rememberGalleryFlingBehavior(),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        top = 6.dp,
                        bottom = bottomContentPadding
                    ),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(visibleEntries, key = { it.id }) { entry ->
                        val isUndone = entry.isReverted || entry.revertedAt != null
                        val timeText = formatHistoryRelativeTime(
                            if (isUndone) entry.revertedAt ?: entry.createdAt else entry.createdAt
                        )
                        val metaLine = buildList {
                            add(if (isUndone) "Undone" else historyActionLabel(entry.actionType))
                            if (timeText.isNotBlank()) add(timeText)
                        }.joinToString(" · ")

                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(
                                1.dp,
                                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Surface(
                                        shape = CircleShape,
                                        color = if (isUndone) {
                                            MaterialTheme.colorScheme.surfaceContainerHigh
                                        } else {
                                            MaterialTheme.colorScheme.secondaryContainer
                                        },
                                        modifier = Modifier.size(36.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = historyActionIcon(entry.actionType),
                                                contentDescription = null,
                                                tint = if (isUndone) {
                                                    MaterialTheme.colorScheme.onSurfaceVariant
                                                } else {
                                                    MaterialTheme.colorScheme.onSecondaryContainer
                                                },
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }

                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        Text(
                                            text = entry.summary.ifBlank { historyActionLabel(entry.actionType) },
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium,
                                            color = if (isUndone) {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            } else {
                                                MaterialTheme.colorScheme.onSurface
                                            },
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = metaLine,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }

                                    if (!isUndone) {
                                        OutlinedButton(
                                            onClick = { onUndoEntry(entry) },
                                            shape = CircleShape,
                                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                                            modifier = Modifier.height(34.dp)
                                        ) {
                                            Text("Undo", style = MaterialTheme.typography.labelMedium)
                                        }
                                    }
                                }

                                entry.visual?.let { visual ->
                                    HistoryActionVisualStrip(
                                        actionType = entry.actionType,
                                        visual = visual,
                                        peopleById = peopleById,
                                        engineId = entry.engineId.ifBlank { engineId },
                                        isUndone = isUndone
                                    )
                                }
                            }
                        }
                    }
                }
                }

                HomeFastScrollbar(
                    listState = listState,
                    topContentPadding = 6.dp,
                    bottomContentPadding = bottomContentPadding,
                    thumbColor = MaterialTheme.colorScheme.primary
                )
                CollectionBackToTopButton(
                    visible = showBackToTop,
                    onClick = { scope.launch { listState.animateScrollToItem(0) } },
                    bottomPadding = bottomContentPadding
                )
            }
        }
    }

    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            containerColor = MaterialTheme.colorScheme.surface,
            titleContentColor = MaterialTheme.colorScheme.onSurface,
            textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            title = {
                Text(
                    text = "Clear history?",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = "Past changes will no longer be undoable.",
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            dismissButton = {
                TextButton(onClick = { showClearDialog = false }) {
                    Text("Cancel")
                }
            },
            confirmButton = {
                Button(
                    shape = CircleShape,
                    onClick = {
                        showClearDialog = false
                        onClearHistory()
                    }
                ) {
                    Text("Clear")
                }
            }
        )
    }
}

@Composable
private fun HistoryActionVisualStrip(
    actionType: CorrectionActionType,
    visual: CorrectionHistoryVisual,
    peopleById: Map<String, PersonSummary>,
    engineId: String,
    isUndone: Boolean
) {
    val contentAlpha = if (isUndone) 0.58f else 1f
    val primaryPerson = visual.primaryPersonId?.let { peopleById[it] }
    val secondaryPerson = visual.secondaryPersonIds.firstOrNull()?.let { peopleById[it] }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.7f),
        modifier = Modifier
            .fillMaxWidth()
            .alpha(contentAlpha)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            when (actionType) {
                CorrectionActionType.MERGE_PEOPLE,
                CorrectionActionType.ASSIGN_FACES -> {
                    HistoryFaceStrip(
                        faceRefs = visual.faceRefs,
                        totalCount = visual.totalFaceCount,
                        engineId = engineId,
                        maxShown = 3
                    )
                    HistoryArrowIcon()
                    HistoryPersonBadge(
                        person = primaryPerson,
                        fallbackLabel = if (actionType == CorrectionActionType.MERGE_PEOPLE) "Merged" else "Person"
                    )
                }

                CorrectionActionType.SPLIT_FACES -> {
                    if (secondaryPerson != null) {
                        HistoryPersonBadge(person = secondaryPerson, fallbackLabel = "Original")
                        HistoryArrowIcon()
                    }
                    HistoryFaceStrip(
                        faceRefs = visual.faceRefs,
                        totalCount = visual.totalFaceCount,
                        engineId = engineId,
                        maxShown = 3
                    )
                    if (primaryPerson != null) {
                        HistoryArrowIcon()
                        HistoryPersonBadge(person = primaryPerson, fallbackLabel = "New")
                    }
                }

                CorrectionActionType.RENAME_PERSON -> {
                    HistoryPersonBadge(person = primaryPerson, fallbackLabel = null)
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        HistoryTagPill(
                            text = visual.previousLabel.orEmpty().ifBlank { "Unnamed" },
                            strikeThrough = !isUndone
                        )
                        HistoryArrowIcon()
                        HistoryTagPill(
                            text = visual.newLabel.orEmpty().ifBlank { "Unnamed" },
                            highlighted = !isUndone
                        )
                    }
                }

                CorrectionActionType.DISMISS_FACES -> {
                    HistoryFaceStrip(
                        faceRefs = visual.faceRefs,
                        totalCount = visual.totalFaceCount,
                        engineId = engineId,
                        maxShown = 4,
                        dimmed = true
                    )
                    HistoryTagPill(
                        text = if (visual.totalFaceCount <= 1) "Removed" else "${visual.totalFaceCount} removed"
                    )
                }

                CorrectionActionType.UPDATE_PRIVACY -> {
                    HistoryPersonBadge(person = primaryPerson, fallbackLabel = null)
                    LazyRow(
                        flingBehavior = rememberGalleryFlingBehavior(),
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        items(visual.detailChips) { chip ->
                            HistoryTagPill(text = chip, highlighted = !isUndone)
                        }
                    }
                }

                CorrectionActionType.UPDATE_FACE_BOX -> {
                    HistoryFaceStrip(
                        faceRefs = visual.faceRefs,
                        totalCount = visual.totalFaceCount,
                        engineId = engineId,
                        maxShown = 1
                    )
                    HistoryTagPill(text = "Crop adjusted")
                }
            }
        }
    }
}

@Composable
private fun HistoryFaceStrip(
    faceRefs: List<CorrectionHistoryFaceRef>,
    totalCount: Int,
    engineId: String,
    maxShown: Int = 3,
    dimmed: Boolean = false
) {
    if (faceRefs.isEmpty()) return
    val shown = faceRefs.take(maxShown)
    val overflow = (totalCount - shown.size).coerceAtLeast(0)

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        shown.forEach { ref ->
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(8.dp))
            ) {
                FaceCropThumbnail(
                    mediaUri = ref.mediaUri,
                    faceIndex = ref.faceIndex,
                    engineId = engineId,
                    bounds = ref.toBoundsRect(),
                    size = 36.dp,
                    shape = RoundedCornerShape(8.dp),
                    modifier = if (dimmed) Modifier.alpha(0.65f) else Modifier
                )
            }
        }
        if (overflow > 0) {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier.size(36.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = "+$overflow",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                }
            }
        }
    }
}

@Composable
private fun HistoryPersonBadge(
    person: PersonSummary?,
    fallbackLabel: String?
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (person != null) {
            PersonAvatar(person = person, size = 36.dp)
        } else {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier.size(36.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Outlined.Person,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
        val label = person?.takeIf { it.isNamed }?.displayName ?: fallbackLabel
        if (!label.isNullOrBlank()) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun HistoryArrowIcon() {
    Icon(
        imageVector = Icons.Outlined.ArrowForward,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(15.dp)
    )
}

@Composable
private fun HistoryTagPill(
    text: String,
    highlighted: Boolean = false,
    strikeThrough: Boolean = false
) {
    Surface(
        shape = CircleShape,
        color = if (highlighted) {
            MaterialTheme.colorScheme.inverseSurface
        } else {
            MaterialTheme.colorScheme.surfaceContainerLowest
        },
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (highlighted) FontWeight.SemiBold else FontWeight.Medium,
            textDecoration = if (strikeThrough) TextDecoration.LineThrough else TextDecoration.None,
            color = if (highlighted) {
                MaterialTheme.colorScheme.inverseOnSurface
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}
