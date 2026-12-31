package com.amresalehin.emre.people.ui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CompareArrows
import androidx.compose.material.icons.outlined.Deselect
import androidx.compose.material.icons.outlined.Face
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Photo
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale

internal enum class PeopleTab(val label: String, val icon: ImageVector) {
    HOME("People", Icons.Outlined.Face),
    MERGE("Merge", Icons.Outlined.CompareArrows),
    HIDDEN("Hidden", Icons.Outlined.VisibilityOff),
    HISTORY("History", Icons.Outlined.History)
}

internal enum class PersonDetailTab(val label: String, val icon: ImageVector) {
    PHOTOS("Photos", Icons.Outlined.Photo),
    FACES("Faces", Icons.Outlined.Face),
    REVIEW("Review", Icons.Outlined.AutoAwesome)
}

internal val PEOPLE_FLOATING_BAR_CLEARANCE = 96.dp

internal data class PeopleSelectionAction(
    val label: String,
    val icon: ImageVector,
    val testTag: String,
    val onClick: () -> Unit
)

/**
 * Single floating capsule top bar matching Emre's [FloatingSearchPill] / [FileToolFloatingTopBar] design.
 */
@Composable
internal fun PeopleFloatingTopBarContainer(
    modifier: Modifier = Modifier,
    testTag: String = "people_floating_top_bar",
    content: @Composable RowScope.() -> Unit
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 4.dp,
            shadowElevation = 8.dp,
            border = BorderStroke(
                1.dp,
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .testTag(testTag)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                content = content
            )
        }
    }
}

/**
 * Single floating selection top bar matching [PeopleFloatingTopBarContainer] & [CollectionSelectionTopBar].
 */
@Composable
internal fun PeopleFloatingSelectionTopBar(
    selectedCount: Int,
    allSelected: Boolean,
    onClose: () -> Unit,
    onToggleSelectAll: () -> Unit,
    modifier: Modifier = Modifier,
    testTag: String = "people_selection_top_bar"
) {
    PeopleFloatingTopBarContainer(modifier = modifier, testTag = testTag) {
        IconButton(
            onClick = onClose,
            modifier = Modifier.size(44.dp)
        ) {
            Icon(
                imageVector = Icons.Outlined.Close,
                contentDescription = "Clear selection",
                tint = MaterialTheme.colorScheme.onSurface
            )
        }
        Text(
            text = "$selectedCount selected",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 8.dp)
        )
        IconButton(
            onClick = onToggleSelectAll,
            modifier = Modifier.size(44.dp)
        ) {
            Icon(
                imageVector = if (allSelected) Icons.Outlined.Deselect else Icons.Outlined.SelectAll,
                contentDescription = if (allSelected) "Deselect all" else "Select all",
                tint = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

private data class PeopleNavBarItem(
    val label: String,
    val icon: ImageVector,
    val selected: Boolean,
    val badgeCount: Int = 0,
    val showDotBadge: Boolean = false,
    val testTag: String,
    val onClick: () -> Unit
)

/**
 * Floating capsule bottom navigation bar matching Emre's monochrome [FloatingNavigationBar] design.
 */
@Composable
private fun PeopleCapsuleBottomNavigationBar(
    items: List<PeopleNavBarItem>,
    barTestTag: String,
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
            .testTag(barTestTag)
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            items.forEach { item ->
                val interactionSource = remember { MutableInteractionSource() }
                val isPressed by interactionSource.collectIsPressedAsState()
                val scale by animateFloatAsState(
                    targetValue = if (isPressed) 0.94f else 1.0f,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessHigh
                    ),
                    label = "people_nav_item_press"
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                        }
                        .clip(RoundedCornerShape(20.dp))
                        .clickable(
                            interactionSource = interactionSource,
                            indication = ripple(bounded = true, radius = 32.dp),
                            onClick = item.onClick
                        )
                        .padding(vertical = 4.dp)
                        .testTag(item.testTag),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = if (item.selected) {
                                MaterialTheme.colorScheme.secondaryContainer
                            } else {
                                Color.Transparent
                            },
                            modifier = Modifier
                                .height(30.dp)
                                .width(if (item.selected) 52.dp else 36.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                val iconTint = if (item.selected) {
                                    MaterialTheme.colorScheme.onSecondaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                                when {
                                    item.showDotBadge -> {
                                        BadgedBox(
                                            badge = {
                                                Badge(
                                                    containerColor = MaterialTheme.colorScheme.onSurface,
                                                    modifier = Modifier.size(7.dp)
                                                )
                                            }
                                        ) {
                                            Icon(
                                                imageVector = item.icon,
                                                contentDescription = item.label,
                                                tint = iconTint,
                                                modifier = Modifier.size(22.dp)
                                            )
                                        }
                                    }
                                    item.badgeCount > 0 -> {
                                        BadgedBox(
                                            badge = {
                                                Badge {
                                                    Text(item.badgeCount.coerceAtMost(99).toString())
                                                }
                                            }
                                        ) {
                                            Icon(
                                                imageVector = item.icon,
                                                contentDescription = item.label,
                                                tint = iconTint,
                                                modifier = Modifier.size(22.dp)
                                            )
                                        }
                                    }
                                    else -> {
                                        Icon(
                                            imageVector = item.icon,
                                            contentDescription = item.label,
                                            tint = iconTint,
                                            modifier = Modifier.size(22.dp)
                                        )
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = item.label,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (item.selected) FontWeight.Bold else FontWeight.Medium,
                            color = if (item.selected) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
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
internal fun PeopleFloatingNavigationBar(
    current: PeopleTab,
    @Suppress("UNUSED_PARAMETER") hiddenBadgeCount: Int = 0,
    mergeBadgeCount: Int = 0,
    onSelect: (PeopleTab) -> Unit,
    modifier: Modifier = Modifier
) {
    val primaryTabs = listOf(PeopleTab.HOME, PeopleTab.MERGE)
    PeopleCapsuleBottomNavigationBar(
        items = primaryTabs.map { tab ->
            PeopleNavBarItem(
                label = tab.label,
                icon = tab.icon,
                selected = current == tab,
                badgeCount = if (tab == PeopleTab.MERGE) mergeBadgeCount else 0,
                showDotBadge = false,
                testTag = "people_nav_${tab.label.lowercase(Locale.ROOT)}",
                onClick = { onSelect(tab) }
            )
        },
        barTestTag = "people_floating_navigation_bar",
        modifier = modifier
    )
}

@Composable
internal fun PersonDetailFloatingNavigationBar(
    current: PersonDetailTab,
    onSelect: (PersonDetailTab) -> Unit,
    showReviewTab: Boolean = false,
    reviewBadgeCount: Int = 0,
    modifier: Modifier = Modifier
) {
    val visibleTabs = if (showReviewTab) {
        PersonDetailTab.entries
    } else {
        PersonDetailTab.entries.filter { it != PersonDetailTab.REVIEW }
    }
    PeopleCapsuleBottomNavigationBar(
        items = visibleTabs.map { tab ->
            PeopleNavBarItem(
                label = tab.label,
                icon = tab.icon,
                selected = current == tab,
                badgeCount = if (tab == PersonDetailTab.REVIEW) reviewBadgeCount else 0,
                testTag = "person_detail_nav_${tab.label.lowercase(Locale.ROOT)}",
                onClick = { onSelect(tab) }
            )
        },
        barTestTag = "person_detail_floating_navigation_bar",
        modifier = modifier
    )
}

@Composable
internal fun PeopleFloatingSelectionActionBar(
    actions: List<PeopleSelectionAction>,
    modifier: Modifier = Modifier,
    barTestTag: String = "people_selection_action_bar"
) {
    PeopleCapsuleBottomNavigationBar(
        items = actions.map { action ->
            PeopleNavBarItem(
                label = action.label,
                icon = action.icon,
                selected = false,
                testTag = action.testTag,
                onClick = action.onClick
            )
        },
        barTestTag = barTestTag,
        modifier = modifier
    )
}

/**
 * Long-tap + drag/scroll-to-select controller for ID-keyed grids (e.g. People avatars).
 * Mirrors [com.amresalehin.emre.gallery.home.HomeSlideSelectionController] behavior.
 */
@Stable
internal class PeopleIdSlideSelectionController {
    private val coordinatesById = linkedMapOf<String, LayoutCoordinates>()
    private var orderedIds: List<String> = emptyList()
    private var indexById: Map<String, Int> = emptyMap()
    private var selectedIds: Set<String> = emptySet()
    private var onSelectionChange: (Set<String>) -> Unit = {}
    private var baseSelection: Set<String> = emptySet()
    private var anchorIndex: Int = -1
    private var selectAction: Boolean = true
    private var viewportBounds: Rect? = null
    private var edgeZonePx: Float = 0f
    private var maxEdgeVelocityPxPerSec: Float = 0f

    fun updateState(
        orderedIds: List<String>,
        selectedIds: Set<String>,
        onSelectionChange: (Set<String>) -> Unit
    ) {
        this.orderedIds = orderedIds
        this.indexById = orderedIds.withIndex().associate { (i, id) -> id to i }
        this.selectedIds = selectedIds
        this.onSelectionChange = onSelectionChange
    }

    fun updateViewport(bounds: Rect, edgeZonePx: Float, maxEdgeVelocityPxPerSec: Float) {
        this.viewportBounds = bounds
        this.edgeZonePx = edgeZonePx
        this.maxEdgeVelocityPxPerSec = maxEdgeVelocityPxPerSec
    }

    fun register(id: String, coordinates: LayoutCoordinates) {
        coordinatesById[id] = coordinates
    }

    fun unregister(id: String) {
        coordinatesById.remove(id)
    }

    fun findIdAtRootPosition(rootPos: Offset): String? {
        for ((id, coords) in coordinatesById) {
            if (!coords.isAttached) continue
            if (coords.boundsInRoot().contains(rootPos)) return id
        }
        return null
    }

    fun beginDragSelection(anchorId: String): Boolean {
        val idx = indexById[anchorId] ?: return false
        anchorIndex = idx
        baseSelection = selectedIds
        selectAction = anchorId !in selectedIds
        val updated = if (selectAction) baseSelection + anchorId else baseSelection - anchorId
        selectedIds = updated
        onSelectionChange(updated)
        return true
    }

    fun updateDragSelection(currentId: String) {
        if (anchorIndex < 0) return
        val curIdx = indexById[currentId] ?: return
        val start = minOf(anchorIndex, curIdx)
        val end = maxOf(anchorIndex, curIdx)
        val range = orderedIds.subList(start, end + 1)
        val updated = if (selectAction) baseSelection + range else baseSelection - range.toSet()
        if (updated != selectedIds) {
            selectedIds = updated
            onSelectionChange(updated)
        }
    }

    fun endDragSelection() {
        anchorIndex = -1
    }

    fun edgeScrollVelocity(rootY: Float): Float {
        val bounds = viewportBounds ?: return 0f
        if (edgeZonePx <= 0f) return 0f
        val topDist = rootY - bounds.top
        val bottomDist = bounds.bottom - rootY
        return when {
            topDist < edgeZonePx -> {
                val ratio = (1f - (topDist / edgeZonePx).coerceIn(0f, 1f))
                -maxEdgeVelocityPxPerSec * ratio * ratio
            }
            bottomDist < edgeZonePx -> {
                val ratio = (1f - (bottomDist / edgeZonePx).coerceIn(0f, 1f))
                maxEdgeVelocityPxPerSec * ratio * ratio
            }
            else -> 0f
        }
    }
}

@Composable
internal fun rememberPeopleGridSlideSelectionTargetModifier(
    id: String,
    controller: PeopleIdSlideSelectionController
): Modifier {
    DisposableEffect(id, controller) {
        onDispose { controller.unregister(id) }
    }
    return Modifier.onGloballyPositioned { coords ->
        controller.register(id, coords)
    }
}

@Composable
internal fun rememberPeopleGridSlideSelectionGestureModifier(
    controller: PeopleIdSlideSelectionController,
    gridState: LazyGridState
): Modifier {
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    var gridCoordinates by remember(gridState, controller) { mutableStateOf<LayoutCoordinates?>(null) }
    val latestCoords = rememberUpdatedState(gridCoordinates)

    return Modifier
        .onGloballyPositioned { coords ->
            gridCoordinates = coords
            controller.updateViewport(
                bounds = coords.boundsInRoot(),
                edgeZonePx = with(density) { 120.dp.toPx() },
                maxEdgeVelocityPxPerSec = with(density) { 1_800.dp.toPx() }
            )
        }
        .pointerInput(controller, gridState) {
            val touchSlop = viewConfiguration.touchSlop
            val longPressMs = viewConfiguration.longPressTimeoutMillis
            coroutineScope {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    if (gridState.isScrollInProgress) return@awaitEachGesture
                    val coords = latestCoords.value?.takeIf { it.isAttached } ?: return@awaitEachGesture
                    val downRoot = coords.localToRoot(down.position)
                    val anchorId = controller.findIdAtRootPosition(downRoot) ?: return@awaitEachGesture

                    var longPressed = false
                    var movedTooFar = false
                    var released = false
                    var lastLocal = down.position

                    val timerJob = launch {
                        delay(longPressMs)
                        if (!movedTooFar && !released) {
                            longPressed = true
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            controller.beginDragSelection(anchorId)
                        }
                    }

                    var autoScrollJob: Job? = null
                    try {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            lastLocal = change.position
                            if (change.changedToUpIgnoreConsumed()) {
                                released = true
                                if (longPressed) change.consume()
                                break
                            }
                            if (!longPressed) {
                                if ((change.position - down.position).getDistance() > touchSlop) {
                                    movedTooFar = true
                                    timerJob.cancel()
                                    break
                                }
                            } else {
                                change.consume()
                                val currentCoords = latestCoords.value?.takeIf { it.isAttached } ?: continue
                                val rootPos = currentCoords.localToRoot(change.position)
                                controller.findIdAtRootPosition(rootPos)?.let { hitId ->
                                    controller.updateDragSelection(hitId)
                                }
                                val velocity = controller.edgeScrollVelocity(rootPos.y)
                                if (velocity != 0f && autoScrollJob?.isActive != true) {
                                    autoScrollJob = launch {
                                        while (isActive) {
                                            val c = latestCoords.value?.takeIf { it.isAttached } ?: break
                                            val rPos = c.localToRoot(lastLocal)
                                            val v = controller.edgeScrollVelocity(rPos.y)
                                            if (v == 0f) break
                                            gridState.scrollBy(v * (16f / 1000f))
                                            controller.findIdAtRootPosition(rPos)?.let { hit ->
                                                controller.updateDragSelection(hit)
                                            }
                                            delay(16L)
                                        }
                                    }
                                } else if (velocity == 0f) {
                                    autoScrollJob?.cancel()
                                    autoScrollJob = null
                                }
                            }
                        }
                    } finally {
                        timerJob.cancel()
                        autoScrollJob?.cancel()
                        if (longPressed) controller.endDragSelection()
                    }
                }
            }
        }
}
