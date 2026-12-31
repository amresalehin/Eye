package com.amresalehin.emre.people.ui

import android.graphics.RectF
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CompareArrows
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.DriveFileMove
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Face
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Photo
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.SortByAlpha
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.amresalehin.emre.core.catalog.MediaItem
import com.amresalehin.emre.people.data.CoAppearanceSummary
import com.amresalehin.emre.people.data.PersonFact
import com.amresalehin.emre.people.data.PersonRelation
import com.amresalehin.emre.people.data.PersonRelationType
import com.amresalehin.emre.people.data.PersonSummary
import com.amresalehin.emre.people.data.StoredFace
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Reusable Material 3 sheet action row with leading icon, label, optional trailing badge/check,
 * and optional destructive tint.
 */
@Composable
private fun PeopleSheetActionRow(
    icon: ImageVector,
    label: String,
    subtitle: String? = null,
    trailingBadge: String? = null,
    selected: Boolean = false,
    destructive: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val contentColor = when {
        destructive -> MaterialTheme.colorScheme.error
        selected -> MaterialTheme.colorScheme.onSecondaryContainer
        else -> MaterialTheme.colorScheme.onSurface
    }
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = if (selected) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        border = when {
            destructive -> BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f))
            selected -> BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline)
            else -> BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        },
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(22.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    color = contentColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (!trailingBadge.isNullOrBlank()) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHighest
                ) {
                    Text(
                        text = trailingBadge,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }
            if (selected) {
                Icon(
                    imageVector = Icons.Outlined.Check,
                    contentDescription = "Selected",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun PeopleSheetSectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
    )
}

/**
 * Structured Material 3 bottom sheet replacing the 9-item DropdownMenu in PersonDetailView.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PersonActionsBottomSheet(
    person: PersonSummary,
    photoCount: Int,
    relationsCount: Int,
    factsCount: Int,
    hasUndoHistory: Boolean,
    hasFacesForCover: Boolean,
    onDismiss: () -> Unit,
    onRename: () -> Unit,
    onChangeCover: () -> Unit,
    onTogglePin: () -> Unit,
    onMerge: () -> Unit,
    onToggleMe: () -> Unit,
    onTogglePet: () -> Unit,
    onManageRelations: () -> Unit,
    onManageFacts: () -> Unit,
    onUndoLast: () -> Unit,
    onToggleHidden: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        sheetState = sheetState,
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Person identity header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                PeopleFaceThumbnail(
                    mediaUri = person.portraitUri,
                    faceIndex = person.portraitFaceIndex,
                    engineId = person.engineId,
                    bounds = person.portraitBounds,
                    fallbackText = person.displayName,
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = when {
                            person.displayName.isNotBlank() && person.isMe -> "${person.displayName} · Me"
                            person.isMe -> "Me"
                            person.displayName.isNotBlank() -> person.displayName
                            else -> "Unnamed person"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "$photoCount photos · ${person.faceCount} faces",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 6.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
            )

            PeopleSheetSectionLabel("Quick actions")
            PeopleSheetActionRow(
                icon = Icons.Outlined.Edit,
                label = if (person.displayName.isBlank()) "Add name" else "Rename",
                onClick = { onDismiss(); onRename() }
            )
            if (hasFacesForCover) {
                PeopleSheetActionRow(
                    icon = Icons.Outlined.Photo,
                    label = "Change cover photo",
                    onClick = { onDismiss(); onChangeCover() }
                )
            }
            PeopleSheetActionRow(
                icon = Icons.Outlined.Star,
                label = if (person.isPinned) "Unpin from top" else "Pin to top",
                selected = person.isPinned,
                onClick = { onDismiss(); onTogglePin() }
            )
            PeopleSheetActionRow(
                icon = PeopleMergeIcon,
                label = "Merge with another person",
                onClick = { onDismiss(); onMerge() }
            )

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 6.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
            )

            PeopleSheetSectionLabel("Profile & info")
            PeopleSheetActionRow(
                icon = Icons.Outlined.Person,
                label = if (person.isMe) "Unmark as Me" else "Mark as Me",
                selected = person.isMe,
                onClick = { onDismiss(); onToggleMe() }
            )
            PeopleSheetActionRow(
                icon = Icons.Outlined.AutoAwesome,
                label = when {
                    person.autoDetectedPet && person.petSpecies.isNotBlank() ->
                        "Pet · ${person.petSpecies.replaceFirstChar { it.uppercase() }}"
                    person.isPet -> "Remove pet label"
                    else -> "Categorize as pet"
                },
                selected = person.isPet,
                onClick = { onDismiss(); onTogglePet() }
            )
            PeopleSheetActionRow(
                icon = Icons.Outlined.Face,
                label = "Relationships",
                trailingBadge = relationsCount.takeIf { it > 0 }?.toString(),
                onClick = { onDismiss(); onManageRelations() }
            )
            PeopleSheetActionRow(
                icon = Icons.Outlined.Description,
                label = "Notes & facts",
                trailingBadge = factsCount.takeIf { it > 0 }?.toString(),
                onClick = { onDismiss(); onManageFacts() }
            )

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 6.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
            )

            PeopleSheetSectionLabel("Manage")
            if (hasUndoHistory) {
                PeopleSheetActionRow(
                    icon = Icons.Outlined.History,
                    label = "Undo last edit",
                    onClick = { onDismiss(); onUndoLast() }
                )
            }
            PeopleSheetActionRow(
                icon = if (person.isHidden) Icons.Outlined.Visibility else Icons.Outlined.VisibilityOff,
                label = if (person.isHidden) "Unhide person" else "Hide person",
                destructive = !person.isHidden,
                onClick = { onDismiss(); onToggleHidden() }
            )
        }
    }
}

/**
 * Direct cover-photo face grid picker bottom sheet.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CoverPhotoPickerBottomSheet(
    person: PersonSummary,
    faces: List<StoredFace>,
    onSelectFace: (StoredFace) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        sheetState = sheetState,
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Choose cover photo",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            LazyVerticalGrid(
                columns = GridCells.Fixed(4),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 140.dp, max = 420.dp)
            ) {
                items(faces, key = { "${it.mediaUri}#${it.faceIndex}" }) { face ->
                    val isCurrent = person.portraitUri == face.mediaUri && person.portraitFaceIndex == face.faceIndex
                    Box(
                        modifier = Modifier
                            .aspectRatio(1f)
                            .clip(CircleShape)
                            .clickable {
                                onSelectFace(face)
                                onDismiss()
                            }
                    ) {
                        PeopleFaceThumbnail(
                            mediaUri = face.mediaUri,
                            faceIndex = face.faceIndex,
                            engineId = face.engineId,
                            bounds = RectF(face.boxLeft, face.boxTop, face.boxRight, face.boxBottom),
                            fallbackText = person.displayName,
                            modifier = Modifier.fillMaxSize()
                        )
                        if (isCurrent) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .padding(4.dp)
                                    .size(22.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Outlined.Check,
                                        contentDescription = "Current cover",
                                        tint = MaterialTheme.colorScheme.onPrimary,
                                        modifier = Modifier.size(14.dp)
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

/**
 * Standard Material 3 bottom sheet for single-face / photo actions, replacing the centered AlertDialog.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FaceOptionsBottomSheet(
    person: PersonSummary,
    face: StoredFace,
    mediaItem: MediaItem?,
    isFacesTab: Boolean,
    onDismiss: () -> Unit,
    onOpenPhoto: (MediaItem) -> Unit,
    onSetCover: (StoredFace) -> Unit,
    onMoveToAnotherPerson: (StoredFace) -> Unit,
    onSplitIntoNewPerson: (StoredFace) -> Unit,
    onRemoveFace: (StoredFace) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val isCurrentCover = person.portraitUri == face.mediaUri && person.portraitFaceIndex == face.faceIndex
    val dateText = remember(mediaItem?.dateTakenMillis, mediaItem?.dateAddedSeconds) {
        val ts = mediaItem?.dateTakenMillis?.takeIf { it > 0L }
            ?: mediaItem?.dateAddedSeconds?.takeIf { it > 0L }?.times(1000L)
            ?: 0L
        if (ts > 0L) SimpleDateFormat("MMM d, yyyy", Locale.getDefault()).format(Date(ts)) else ""
    }

    ModalBottomSheet(
        sheetState = sheetState,
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                PeopleFaceThumbnail(
                    mediaUri = face.mediaUri,
                    faceIndex = face.faceIndex,
                    engineId = face.engineId,
                    bounds = RectF(face.boxLeft, face.boxTop, face.boxRight, face.boxBottom),
                    fallbackText = person.displayName,
                    modifier = Modifier
                        .size(52.dp)
                        .clip(CircleShape)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isFacesTab) "Face options" else "Photo options",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    val subtitle = listOfNotNull(
                        if (isCurrentCover) "Current cover" else null,
                        dateText.ifBlank { null },
                        mediaItem?.name?.ifBlank { null }
                    ).joinToString(" · ")
                    if (subtitle.isNotBlank()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                        )
                    }
                }
            }

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 6.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
            )

            if (mediaItem != null) {
                PeopleSheetActionRow(
                    icon = Icons.Outlined.Photo,
                    label = "Open photo",
                    onClick = { onDismiss(); onOpenPhoto(mediaItem) }
                )
            }
            PeopleSheetActionRow(
                icon = Icons.Outlined.Photo,
                label = if (isCurrentCover) "Current cover photo" else "Set as cover photo",
                selected = isCurrentCover,
                onClick = {
                    onDismiss()
                    if (!isCurrentCover) onSetCover(face)
                }
            )
            PeopleSheetActionRow(
                icon = Icons.Outlined.DriveFileMove,
                label = "Move to another person",
                onClick = { onDismiss(); onMoveToAnotherPerson(face) }
            )
            PeopleSheetActionRow(
                icon = Icons.Outlined.CompareArrows,
                label = "Split into new person",
                onClick = { onDismiss(); onSplitIntoNewPerson(face) }
            )
            HorizontalDivider(
                modifier = Modifier.padding(vertical = 6.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
            )
            PeopleSheetActionRow(
                icon = Icons.Outlined.DeleteOutline,
                label = "Not this person",
                destructive = true,
                onClick = { onDismiss(); onRemoveFace(face) }
            )
        }
    }
}

/**
 * Date filter bottom sheet replacing the centered AlertDialog.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun PersonDateFilterBottomSheet(
    current: PersonDateFilter,
    onSelect: (PersonDateFilter) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        sheetState = sheetState,
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = "Filter by date",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                PersonDateFilter.entries.forEach { opt ->
                    PeopleMinimalPill(
                        label = opt.label,
                        selected = current == opt,
                        onClick = {
                            onSelect(opt)
                            onDismiss()
                        }
                    )
                }
            }
        }
    }
}

/**
 * Folder filter bottom sheet replacing the centered AlertDialog.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PersonFolderFilterBottomSheet(
    availableFolders: List<Pair<String, Int>>,
    selectedFolder: String?,
    onSelect: (String?) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        sheetState = sheetState,
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "Filter by folder",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 8.dp)
            )
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 380.dp),
                contentPadding = PaddingValues(bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                item(key = "__all_folders__") {
                    PeopleSheetActionRow(
                        icon = Icons.Outlined.Folder,
                        label = "All folders",
                        selected = selectedFolder == null,
                        onClick = { onSelect(null); onDismiss() }
                    )
                }
                items(availableFolders, key = { it.first }) { (folder, count) ->
                    PeopleSheetActionRow(
                        icon = Icons.Outlined.Folder,
                        label = folder,
                        trailingBadge = count.toString(),
                        selected = selectedFolder == folder,
                        onClick = { onSelect(folder); onDismiss() }
                    )
                }
            }
        }
    }
}

/**
 * Searchable "With people" co-appearance filter bottom sheet replacing the centered AlertDialog.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PersonWithPeopleBottomSheet(
    person: PersonSummary,
    allPeople: List<PersonSummary>,
    coAppearances: List<CoAppearanceSummary>,
    selectedCoPersonIds: Set<String>,
    exactComboOnly: Boolean,
    onTogglePerson: (String) -> Unit,
    onToggleExactOnly: () -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit
) {
    var withQuery by remember(person.id) { mutableStateOf("") }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val coCountById = remember(coAppearances) {
        coAppearances.associate { it.person.id to it.sharedPhotoCount }
    }
    val orderedOtherPeople = remember(allPeople, coAppearances, person.id) {
        val topCo = coAppearances.map { it.person }.filter { it.id != person.id }
        val coIds = topCo.mapTo(LinkedHashSet()) { it.id }
        val rest = allPeople.filter { it.id != person.id && it.id !in coIds }
        (topCo + rest).distinctBy { it.id }
    }
    val filteredOtherPeople = remember(orderedOtherPeople, withQuery) {
        val q = withQuery.trim()
        if (q.isEmpty()) orderedOtherPeople else orderedOtherPeople.filter { other ->
            val name = other.displayName.ifBlank { if (other.isMe) "Me" else "Unnamed" }
            name.contains(q, ignoreCase = true)
        }
    }

    ModalBottomSheet(
        sheetState = sheetState,
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Photos with",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (selectedCoPersonIds.isNotEmpty()) {
                        TextButton(onClick = { onClear(); onDismiss() }) {
                            Text("Clear")
                        }
                    }
                    TextButton(onClick = onDismiss) {
                        Text("Done")
                    }
                }
            }

            if (orderedOtherPeople.size > 6) {
                PeopleSheetSearchField(
                    value = withQuery,
                    onValueChange = { withQuery = it },
                    placeholder = "Search people"
                )
            }

            if (selectedCoPersonIds.isNotEmpty()) {
                PeopleMinimalPill(
                    label = "Just us (no other people)",
                    selected = exactComboOnly,
                    onClick = onToggleExactOnly
                )
            }

            if (filteredOtherPeople.isEmpty()) {
                Text(
                    text = "No matching people",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 16.dp)
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 120.dp, max = 380.dp),
                    contentPadding = PaddingValues(bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(filteredOtherPeople, key = { it.id }) { other ->
                        val isSelected = other.id in selectedCoPersonIds
                        val baseName = other.displayName.ifBlank { if (other.isMe) "Me" else "Unnamed" }
                        val sharedCount = coCountById[other.id]
                        val pillBg = if (isSelected) {
                            MaterialTheme.colorScheme.inverseSurface
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.65f)
                        }
                        val pillFg = if (isSelected) {
                            MaterialTheme.colorScheme.inverseOnSurface
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        }
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = pillBg,
                            contentColor = pillFg,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onTogglePerson(other.id) }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                PeopleFaceThumbnail(
                                    mediaUri = other.portraitUri,
                                    faceIndex = other.portraitFaceIndex,
                                    engineId = other.engineId,
                                    bounds = other.portraitBounds,
                                    fallbackText = baseName,
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(CircleShape)
                                )
                                Text(
                                    text = baseName,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                if (sharedCount != null) {
                                    Text(
                                        text = "$sharedCount shared",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (isSelected) pillFg.copy(alpha = 0.8f) else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (isSelected) {
                                    Icon(
                                        imageVector = Icons.Outlined.Check,
                                        contentDescription = "Selected",
                                        modifier = Modifier.size(18.dp)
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

/**
 * Scrollable, searchable Relationships editor bottom sheet replacing ManageRelationsDialog.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun ManageRelationsBottomSheet(
    person: PersonSummary,
    allPeople: List<PersonSummary>,
    existingRelations: List<PersonRelation>,
    onDismiss: () -> Unit,
    onAddRelation: (otherPersonId: String, relationType: String, customLabel: String) -> Unit,
    onDeleteRelation: (Long) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val candidates = remember(allPeople, person.id) {
        allPeople.filter { it.id != person.id }.sortedByDescending { it.isMe }
    }
    var personQuery by remember(person.id) { mutableStateOf("") }
    val filteredCandidates = remember(candidates, personQuery) {
        val q = personQuery.trim()
        if (q.isEmpty()) candidates else candidates.filter { other ->
            val label = other.displayName.ifBlank { if (other.isMe) "Me" else "Unnamed" }
            label.contains(q, ignoreCase = true)
        }
    }
    var selectedOtherId by remember(candidates) { mutableStateOf(candidates.firstOrNull()?.id) }
    var selectedType by remember { mutableStateOf(PersonRelationType.SIBLING) }
    var customLabel by remember { mutableStateOf("") }

    ModalBottomSheet(
        sheetState = sheetState,
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Relationships",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                TextButton(onClick = onDismiss) { Text("Done") }
            }

            if (existingRelations.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    existingRelations.forEach { rel ->
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh
                        ) {
                            Row(
                                modifier = Modifier.padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = "${rel.label} · ${rel.otherPersonName}",
                                    style = MaterialTheme.typography.labelMedium
                                )
                                IconButton(
                                    onClick = { onDeleteRelation(rel.id) },
                                    modifier = Modifier.size(20.dp)
                                ) {
                                    Icon(Icons.Outlined.Close, contentDescription = "Remove", modifier = Modifier.size(14.dp))
                                }
                            }
                        }
                    }
                }
            }

            if (candidates.isEmpty()) {
                Text(
                    text = "No other people to link yet.",
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Text("Related to", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Medium)
                if (candidates.size > 6) {
                    PeopleSheetSearchField(
                        value = personQuery,
                        onValueChange = { personQuery = it },
                        placeholder = "Search person"
                    )
                }
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp, max = 180.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(filteredCandidates, key = { it.id }) { other ->
                        val isSelected = selectedOtherId == other.id
                        val label = when {
                            other.isMe -> if (other.displayName.isNotBlank()) "${other.displayName} (Me)" else "Me"
                            other.displayName.isNotBlank() -> other.displayName
                            else -> "Unnamed"
                        }
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (isSelected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { selectedOtherId = other.id }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                PeopleFaceThumbnail(
                                    mediaUri = other.portraitUri,
                                    faceIndex = other.portraitFaceIndex,
                                    engineId = other.engineId,
                                    bounds = other.portraitBounds,
                                    fallbackText = label,
                                    modifier = Modifier
                                        .size(30.dp)
                                        .clip(CircleShape)
                                )
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                if (isSelected) {
                                    Icon(
                                        imageVector = Icons.Outlined.Check,
                                        contentDescription = "Selected",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                Text("Relationship", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Medium)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    PersonRelationType.entries.forEach { relType ->
                        PeopleMinimalPill(
                            label = relType.defaultLabel,
                            selected = selectedType == relType,
                            onClick = { selectedType = relType }
                        )
                    }
                }

                OutlinedTextField(
                    value = customLabel,
                    onValueChange = { customLabel = it },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    placeholder = { Text("Custom label (optional)") },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                        unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.75f)
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                Button(
                    enabled = selectedOtherId != null,
                    onClick = {
                        selectedOtherId?.let { otherId ->
                            onAddRelation(
                                otherId,
                                selectedType.key,
                                customLabel.trim().ifBlank { selectedType.defaultLabel }
                            )
                            customLabel = ""
                        }
                    },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Add relationship")
                }
            }
        }
    }
}

/**
 * Scrollable Notes & facts editor bottom sheet replacing ManageFactsDialog.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun ManageFactsBottomSheet(
    person: PersonSummary,
    existingFacts: List<PersonFact>,
    onDismiss: () -> Unit,
    onAddFact: (key: String, value: String) -> Unit,
    onDeleteFact: (Long) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val presetKeys = listOf("Nickname", "Birthday", "Work", "Location", "Note")
    var selectedKey by remember { mutableStateOf("Nickname") }
    var factValue by remember { mutableStateOf("") }

    ModalBottomSheet(
        sheetState = sheetState,
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Notes · ${person.displayName.ifBlank { "Person" }}",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onDismiss) { Text("Done") }
            }

            if (existingFacts.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    existingFacts.forEach { fact ->
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = fact.key,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = fact.value,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                                IconButton(
                                    onClick = { onDeleteFact(fact.id) },
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(Icons.Outlined.Close, contentDescription = "Delete", modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                presetKeys.forEach { key ->
                    PeopleMinimalPill(
                        label = key,
                        selected = selectedKey == key,
                        onClick = { selectedKey = key }
                    )
                }
            }

            OutlinedTextField(
                value = factValue,
                onValueChange = { factValue = it },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                placeholder = { Text("Add $selectedKey") },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.75f)
                ),
                modifier = Modifier.fillMaxWidth()
            )

            Button(
                enabled = factValue.isNotBlank(),
                onClick = {
                    onAddFact(selectedKey, factValue.trim())
                    factValue = ""
                },
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Save note")
            }
        }
    }
}

/**
 * View options & Manage sheet for the top-level People screen.
 * Includes grid columns, sort, pet filter, and Manage entries (Hidden people, Edit history, Face indexing).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PeopleViewOptionsBottomSheet(
    activeTab: PeopleTab = PeopleTab.HOME,
    gridColumns: Int,
    sortMode: PeopleSortMode,
    mergeSortMode: PeopleMergeSortMode = PeopleMergeSortMode.BEST_MATCH,
    selectedCategory: String,
    hasPets: Boolean,
    hiddenCount: Int,
    historyCount: Int,
    onGridColumnsChange: (Int) -> Unit,
    onSortModeChange: (PeopleSortMode) -> Unit,
    onMergeSortModeChange: (PeopleMergeSortMode) -> Unit = {},
    onRefreshMergeSuggestions: () -> Unit = {},
    onCategoryChange: (String) -> Unit,
    onOpenHidden: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenIndexStatus: () -> Unit,
    onDismiss: () -> Unit
) {
    var tempColumns by remember(gridColumns) { mutableIntStateOf(gridColumns.coerceIn(2, 5)) }
    var tempSortMode by remember(sortMode) { mutableStateOf(sortMode) }
    var tempMergeSortMode by remember(mergeSortMode) { mutableStateOf(mergeSortMode) }
    var tempCategory by remember(selectedCategory) { mutableStateOf(selectedCategory) }
    val isMergeTab = activeTab == PeopleTab.MERGE

    val applyChanges = {
        onGridColumnsChange(tempColumns)
        onSortModeChange(tempSortMode)
        onMergeSortModeChange(tempMergeSortMode)
        onCategoryChange(tempCategory)
    }

    val applyAndDismiss = {
        applyChanges()
        onDismiss()
    }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        sheetState = sheetState,
        onDismissRequest = applyAndDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            if (isMergeTab) {
                Text(
                    text = "Sort Suggestions",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                val mergeSortOptions = listOf(
                    Triple(PeopleMergeSortMode.BEST_MATCH, "Best match", Icons.Outlined.AutoAwesome),
                    Triple(PeopleMergeSortMode.MOST_PHOTOS, "Most photos", Icons.Outlined.Photo)
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    mergeSortOptions.forEach { (mode, label, icon) ->
                        val isSelected = tempMergeSortMode == mode
                        Surface(
                            onClick = { tempMergeSortMode = mode },
                            shape = RoundedCornerShape(14.dp),
                            color = if (isSelected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                            contentColor = MaterialTheme.colorScheme.onSurface,
                            border = if (isSelected) {
                                BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline)
                            } else {
                                BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                            },
                            modifier = Modifier
                                .weight(1f)
                                .height(74.dp)
                                .testTag("people_merge_sort_card_${mode.name.lowercase(Locale.ROOT)}")
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 8.dp, vertical = 8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center
                            ) {
                                Icon(
                                    imageVector = icon,
                                    contentDescription = null,
                                    modifier = Modifier.size(22.dp),
                                    tint = if (isSelected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface
                                )
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                    maxLines = 1,
                                    softWrap = false,
                                    color = if (isSelected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                )
                            }
                        }
                    }
                }
                PeopleSheetActionRow(
                    icon = Icons.Outlined.Refresh,
                    label = "Refresh suggestions",
                    subtitle = "Re-scan clusters for new merge pairs",
                    onClick = {
                        applyChanges()
                        onRefreshMergeSuggestions()
                    },
                    modifier = Modifier.testTag("people_merge_refresh_button")
                )
            } else {
            // 1. Columns section
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Columns",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.width(16.dp))
                Icon(
                    imageVector = Icons.Default.GridView,
                    contentDescription = null,
                    modifier = Modifier.size(22.dp),
                    tint = MaterialTheme.colorScheme.onSurface
                )
                Slider(
                    value = tempColumns.toFloat(),
                    onValueChange = { tempColumns = it.roundToInt() },
                    valueRange = 2f..5f,
                    steps = 2,
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 8.dp)
                        .testTag("people_view_columns_slider"),
                    colors = SliderDefaults.colors(
                        thumbColor = MaterialTheme.colorScheme.primary,
                        activeTrackColor = MaterialTheme.colorScheme.primary,
                        inactiveTrackColor = MaterialTheme.colorScheme.surfaceVariant,
                        activeTickColor = MaterialTheme.colorScheme.onPrimary,
                        inactiveTickColor = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                )
                Icon(
                    imageVector = Icons.Outlined.Apps,
                    contentDescription = null,
                    modifier = Modifier.size(22.dp),
                    tint = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "$tempColumns",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }

            // 2. Sort By section
            Text(
                text = "Sort By",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            val sortOptions = listOf(
                Triple(PeopleSortMode.COUNT, "Most photos", Icons.Outlined.Photo),
                Triple(PeopleSortMode.NAME, "Name", Icons.Outlined.SortByAlpha),
                Triple(PeopleSortMode.RECENT, "Recent", Icons.Outlined.History)
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                sortOptions.forEach { (mode, label, icon) ->
                    val isSelected = tempSortMode == mode
                    Surface(
                        onClick = { tempSortMode = mode },
                        shape = RoundedCornerShape(14.dp),
                        color = if (isSelected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        border = if (isSelected) {
                            BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline)
                        } else {
                            BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(74.dp)
                            .testTag("people_sort_card_${mode.name.lowercase(Locale.ROOT)}")
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 8.dp, vertical = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                imageVector = icon,
                                contentDescription = null,
                                modifier = Modifier.size(22.dp),
                                tint = if (isSelected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                                softWrap = false,
                                color = if (isSelected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                            )
                        }
                    }
                }
            }

            if (hasPets) {
                Text(
                    text = "Filter",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                val filterOptions = listOf(
                    "all" to "All",
                    "people" to "People",
                    "pets" to "Pets"
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    filterOptions.forEach { (key, label) ->
                        val isSelected = tempCategory == key
                        Surface(
                            onClick = { tempCategory = key },
                            shape = RoundedCornerShape(14.dp),
                            color = if (isSelected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                            border = if (isSelected) {
                                BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline)
                            } else {
                                BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                            },
                            modifier = Modifier
                                .weight(1f)
                                .height(46.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                    color = if (isSelected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            }

            }

            // 3. Manage section (Hidden people, Edit history, Face indexing)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Manage",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.height(2.dp))
                PeopleSheetActionRow(
                    icon = Icons.Outlined.VisibilityOff,
                    label = "Hidden people",
                    trailingBadge = hiddenCount.takeIf { it > 0 }?.toString(),
                    onClick = {
                        applyChanges()
                        onOpenHidden()
                    },
                    modifier = Modifier.testTag("people_view_options_hidden")
                )
                PeopleSheetActionRow(
                    icon = Icons.Outlined.History,
                    label = "Edit history",
                    trailingBadge = historyCount.takeIf { it > 0 }?.toString(),
                    onClick = {
                        applyChanges()
                        onOpenHistory()
                    },
                    modifier = Modifier.testTag("people_view_options_history")
                )
                PeopleSheetActionRow(
                    icon = Icons.Outlined.Tune,
                    label = "Face indexing",
                    onClick = {
                        applyChanges()
                        onOpenIndexStatus()
                    },
                    modifier = Modifier.testTag("people_view_options_indexing")
                )
            }

            // 4. Reset to Default pill
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center
            ) {
                PeopleMinimalPill(
                    label = "Reset to Default",
                    selected = false,
                    onClick = {
                        tempColumns = 3
                        tempSortMode = PeopleSortMode.COUNT
                        tempMergeSortMode = PeopleMergeSortMode.BEST_MATCH
                        tempCategory = "all"
                    }
                )
            }
        }
    }
}

@Composable
internal fun RenamePersonDialog(
    initialName: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var name by remember(initialName) { mutableStateOf(initialName) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        title = { Text("Name person", style = MaterialTheme.typography.titleMedium) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                placeholder = { Text("Name") },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.75f)
                ),
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(name) }) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
