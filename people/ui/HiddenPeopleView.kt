package com.amresalehin.emregallery.people.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.amresalehin.emregallery.people.data.PersonSummary
import kotlinx.coroutines.launch
import com.amresalehin.emregallery.gallery.albums.CatalogueSelectionAction
import com.amresalehin.emregallery.gallery.albums.CatalogueSelectionBadge
import com.amresalehin.emregallery.gallery.albums.CollectionBackToTopButton
import com.amresalehin.emregallery.gallery.albums.CollectionSelectionActionBar
import com.amresalehin.emregallery.gallery.albums.CollectionSelectionTopBar
import com.amresalehin.emregallery.gallery.home.HomeFastScrollbar
import com.amresalehin.emregallery.gallery.home.rememberGalleryFlingBehavior

/**
 * Dedicated Hidden People Management section.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun HiddenPeopleManagementView(
    hiddenPeople: List<PersonSummary>,
    onBack: () -> Unit,
    onInspectPerson: (PersonSummary) -> Unit,
    onRestorePerson: (PersonSummary) -> Unit,
    onRestoreAll: () -> Unit,
    onRestoreSelected: ((List<PersonSummary>) -> Unit)? = null,
    listState: LazyListState = rememberLazyListState(),
    bottomContentPadding: Dp = PEOPLE_FLOATING_BAR_CLEARANCE
) {
    val hapticFeedback = LocalHapticFeedback.current
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    val selectionMode = selectedIds.isNotEmpty()
    val allVisibleIds = remember(hiddenPeople) { hiddenPeople.mapTo(LinkedHashSet()) { it.id } }
    val allSelected = allVisibleIds.isNotEmpty() && allVisibleIds.all { it in selectedIds }

    LaunchedEffect(hiddenPeople) {
        if (selectedIds.isNotEmpty()) {
            val valid = hiddenPeople.mapTo(HashSet(hiddenPeople.size)) { it.id }
            val pruned = selectedIds.filterTo(LinkedHashSet()) { it in valid }
            if (pruned.size != selectedIds.size) selectedIds = pruned
        }
    }

    BackHandler(enabled = selectionMode) {
        selectedIds = emptySet()
    }

    Column(modifier = Modifier.fillMaxSize()) {
        if (selectionMode) {
            CollectionSelectionTopBar(
                selectedCount = selectedIds.size,
                allSelected = allSelected,
                onClose = { selectedIds = emptySet() },
                onToggleSelectAll = {
                    selectedIds = if (allSelected) emptySet() else allVisibleIds
                },
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
            )
        } else {
            PeopleFloatingTopBar(
                title = if (hiddenPeople.isNotEmpty()) "Hidden · ${hiddenPeople.size}" else "Hidden",
                onBack = onBack,
                actions = {
                    if (hiddenPeople.size > 1) {
                        IconButton(
                            onClick = onRestoreAll,
                            modifier = Modifier.size(40.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Restore,
                                contentDescription = "Restore all",
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            )
        }

        if (hiddenPeople.isEmpty()) {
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
                        imageVector = Icons.Default.VisibilityOff,
                        contentDescription = null,
                        modifier = Modifier.size(36.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "No hidden people",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            val hiddenScope = rememberCoroutineScope()
            val showHiddenBackToTop by remember(listState) {
                derivedStateOf {
                    listState.firstVisibleItemIndex > 0 ||
                        listState.firstVisibleItemScrollOffset > 0
                }
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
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
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(hiddenPeople, key = { it.id }) { person ->
                        val isSelected = person.id in selectedIds
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = if (isSelected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(
                                width = if (isSelected) 1.5.dp else 1.dp,
                                color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .combinedClickable(
                                    onClick = {
                                        if (selectionMode) {
                                            selectedIds = if (isSelected) selectedIds - person.id else selectedIds + person.id
                                        } else {
                                            onInspectPerson(person)
                                        }
                                    },
                                    onLongClick = {
                                        hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                                        selectedIds = if (isSelected) selectedIds - person.id else selectedIds + person.id
                                    }
                                )
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                PersonAvatar(person = person, size = 48.dp)
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = if (person.isNamed) person.displayName else "Unnamed",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = if (person.faceCount == 1) "1 photo" else "${person.faceCount} photos",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (selectionMode) {
                                    CatalogueSelectionBadge(selected = isSelected)
                                } else {
                                    OutlinedButton(
                                        onClick = { onRestorePerson(person) },
                                        shape = CircleShape,
                                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                                        modifier = Modifier.height(34.dp)
                                    ) {
                                        Text("Restore", style = MaterialTheme.typography.labelMedium)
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
                    visible = showHiddenBackToTop && !selectionMode,
                    onClick = { hiddenScope.launch { listState.animateScrollToItem(0) } },
                    bottomPadding = bottomContentPadding
                )
                if (selectionMode) {
                    val targets = hiddenPeople.filter { it.id in selectedIds }
                    if (targets.isNotEmpty()) {
                        CollectionSelectionActionBar(
                            actions = listOf(
                                CatalogueSelectionAction(
                                    label = "Restore",
                                    icon = Icons.Outlined.Restore,
                                    testTag = "hidden_people_selection_restore",
                                    onClick = {
                                        selectedIds = emptySet()
                                        if (onRestoreSelected != null) {
                                            onRestoreSelected(targets)
                                        } else {
                                            targets.forEach(onRestorePerson)
                                        }
                                    }
                                )
                            ),
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(horizontal = 16.dp, vertical = 12.dp)
                        )
                    }
                }
            }
        }
    }
}
