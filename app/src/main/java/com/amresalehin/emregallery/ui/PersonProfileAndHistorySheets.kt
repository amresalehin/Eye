package com.amresalehin.emregallery.ui

import android.graphics.Bitmap
import android.graphics.RectF
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.amresalehin.emregallery.face.CorrectionHistoryEntry
import com.amresalehin.emregallery.face.DuplicatePersonSuggestion
import com.amresalehin.emregallery.face.FaceClusterSummary
import com.amresalehin.emregallery.face.FaceImageDecoder
import com.amresalehin.emregallery.face.FaceThumbnailHelper
import com.amresalehin.emregallery.face.NamedPersonPrototype
import com.amresalehin.emregallery.face.PersonSummary
import com.amresalehin.emregallery.face.ReviewSuggestion
import com.amresalehin.emregallery.face.StoredFace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch

/**
 * Person profile & preferences sheet (Name, Relationship, Aliases, Birthday, Pin, Me, Pet, Show less).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PersonProfileSheet(
    person: PersonSummary,
    onDismiss: () -> Unit,
    onSave: (
        name: String,
        relationship: String,
        aliases: String,
        birthday: String,
        isPinned: Boolean,
        isMe: Boolean,
        isPet: Boolean,
        showLess: Boolean,
        allowRecognition: Boolean,
        allowMemories: Boolean,
        allowSearch: Boolean
    ) -> Unit
) {
    var name by remember(person.id, person.displayName) {
        mutableStateOf(if (person.isNamed) person.displayName else "")
    }
    var relationship by remember(person.id, person.relationship) { mutableStateOf(person.relationship) }
    var aliases by remember(person.id, person.aliases) { mutableStateOf(person.aliases) }
    var birthday by remember(person.id, person.birthday) { mutableStateOf(person.birthday) }
    var isPinned by remember(person.id, person.isPinned) { mutableStateOf(person.isPinned) }
    var isMe by remember(person.id, person.isMe) { mutableStateOf(person.isMe) }
    var isPet by remember(person.id, person.isPet) { mutableStateOf(person.isPet) }
    var showLess by remember(person.id, person.showLess) { mutableStateOf(person.showLess) }
    var allowRecognition by remember(person.id, person.allowRecognition) { mutableStateOf(person.allowRecognition) }
    var allowMemories by remember(person.id, person.allowMemories) { mutableStateOf(person.allowMemories) }
    var allowSearch by remember(person.id, person.allowSearch) { mutableStateOf(person.allowSearch) }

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
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Profile",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )

            PeopleSheetSearchField(
                value = name,
                onValueChange = { name = it },
                placeholder = "Name",
                leadingIcon = Icons.Default.Person
            )

            PeopleSheetSearchField(
                value = relationship,
                onValueChange = { relationship = it },
                placeholder = "Relationship",
                leadingIcon = Icons.Default.Star
            )

            PeopleSheetSearchField(
                value = aliases,
                onValueChange = { aliases = it },
                placeholder = "Aliases (comma-separated)",
                leadingIcon = Icons.Default.Edit
            )

            PeopleSheetSearchField(
                value = birthday,
                onValueChange = { birthday = it },
                placeholder = "Birthday (YYYY-MM-DD)",
                leadingIcon = Icons.Default.CalendarToday
            )

            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    PersonProfileToggleRow(
                        label = "Pin to top",
                        checked = isPinned,
                        onCheckedChange = { isPinned = it }
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    PersonProfileToggleRow(
                        label = "This is me",
                        checked = isMe,
                        onCheckedChange = {
                            isMe = it
                            if (it) isPet = false
                        }
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    PersonProfileToggleRow(
                        label = if (person.isAutoDetectedPet && person.petSpecies.isNotBlank()) {
                            "Pet (auto-detected ${person.petSpecies})"
                        } else {
                            "Categorize as pet"
                        },
                        checked = isPet,
                        onCheckedChange = {
                            isPet = it
                            if (it) isMe = false
                        }
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    PersonProfileToggleRow(
                        label = "Show less",
                        checked = showLess,
                        onCheckedChange = { showLess = it }
                    )
                }
            }

            Text(
                text = "Privacy",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )

            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    PersonProfileToggleRow(
                        label = "Auto-recognition",
                        checked = allowRecognition,
                        onCheckedChange = { allowRecognition = it }
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    PersonProfileToggleRow(
                        label = "Show in memories",
                        checked = allowMemories,
                        onCheckedChange = { allowMemories = it }
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    PersonProfileToggleRow(
                        label = "Show in search",
                        checked = allowSearch,
                        onCheckedChange = { allowSearch = it }
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)
            ) {
                TextButton(onClick = onDismiss) { Text("Cancel") }
                Button(
                    shape = CircleShape,
                    onClick = {
                        onSave(
                            name.trim(),
                            relationship.trim(),
                            aliases.trim(),
                            birthday.trim(),
                            isPinned,
                            isMe,
                            isPet,
                            showLess,
                            allowRecognition,
                            allowMemories,
                            allowSearch
                        )
                    }
                ) {
                    Text("Save")
                }
            }
        }
    }
}

@Composable
private fun PersonProfileToggleRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange
        )
    }
}

/**
 * Face-crop cover photo picker sheet for a person, with Auto reset option.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PersonCoverFacePickerSheet(
    faces: List<StoredFace>,
    currentCoverUri: String?,
    engineId: String,
    onDismiss: () -> Unit,
    onSelectFace: (StoredFace) -> Unit,
    onResetAuto: () -> Unit,
    currentCoverFaceIndex: Int? = null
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
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Cover face",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                TextButton(onClick = onResetAuto) {
                    Text("Auto")
                }
            }

            if (faces.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "No faces",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(4),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    gridItems(
                        items = faces,
                        key = { "${it.mediaUri}#${it.faceIndex}" }
                    ) { face ->
                        val isCurrent = currentCoverUri != null &&
                            face.mediaUri == currentCoverUri &&
                            (currentCoverFaceIndex == null || face.faceIndex == currentCoverFaceIndex)
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(CircleShape)
                                .then(
                                    if (isCurrent) {
                                        Modifier.border(
                                            width = 2.dp,
                                            color = MaterialTheme.colorScheme.primary,
                                            shape = CircleShape
                                        )
                                    } else Modifier
                                )
                                .clickable { onSelectFace(face) }
                        ) {
                            FaceCropThumbnail(
                                mediaUri = face.mediaUri,
                                faceIndex = face.faceIndex,
                                engineId = engineId,
                                bounds = face.toBoundsRect(),
                                size = null,
                                shape = CircleShape,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Persistent correction history sheet allowing users to inspect and undo past face/person
 * corrections even after app restarts.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CorrectionHistorySheet(
    entries: List<CorrectionHistoryEntry>,
    onDismiss: () -> Unit,
    onUndoEntry: (CorrectionHistoryEntry) -> Unit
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
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Correction history",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )

            if (entries.isEmpty()) {
                Text(
                    text = "No recoverable corrections recorded yet.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 380.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(entries, key = { it.id }) { entry ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = entry.summary.ifBlank { entry.actionType.name },
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = if (entry.isReverted || entry.revertedAt != null) "Undone" else entry.actionType.name.lowercase().replace('_', ' '),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (!entry.isReverted && entry.revertedAt == null) {
                                    TextButton(onClick = { onUndoEntry(entry) }) {
                                        Text("Undo")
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

/**
 * Minimal per-person confirmation prompt ("Is this <Name>?") shown at the top of a
 * person's detail screen when duplicate-cluster merge candidates or borderline face
 * review suggestions exist for that person. Matches the exact card shape, typography,
 * similarity pill, and circular-pill action buttons of FaceReviewQueueView and
 * DuplicateMergeSuggestionsSheet.
 */
@Composable
internal fun PersonDetailSuggestionPromptCard(
    person: PersonSummary,
    duplicateCandidates: List<Pair<DuplicatePersonSuggestion, PersonSummary>>,
    reviewSuggestions: List<ReviewSuggestion>,
    engineId: String,
    onMergeCandidate: (candidatePersonId: String) -> Unit,
    onDismissDuplicate: (personAId: String, personBId: String) -> Unit,
    onAcceptReview: (ReviewSuggestion) -> Unit,
    onRejectReview: (ReviewSuggestion) -> Unit,
    modifier: Modifier = Modifier
) {
    val totalCount = duplicateCandidates.size + reviewSuggestions.size
    if (totalCount == 0) return

    val promptTitle = if (person.isNamed) {
        "Is this ${person.displayName}?"
    } else {
        "Same person?"
    }

    val topDuplicate = duplicateCandidates.firstOrNull()
    val topReview = if (topDuplicate == null) reviewSuggestions.firstOrNull() else null

    val similarityPct = when {
        topDuplicate != null -> topDuplicate.first.similarityPercent
        topReview != null -> ((1f - topReview.distance).coerceIn(0f, 1f) * 100f).toInt()
        else -> return
    }

    val subtitle = buildList {
        if (topDuplicate != null) {
            val count = topDuplicate.second.faceCount
            add(if (count == 1) "1 photo" else "$count photos")
        }
        if (totalCount > 1) add("1 of $totalCount")
    }.joinToString(" · ")

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (topDuplicate != null) {
                    PersonAvatar(person = topDuplicate.second, size = 56.dp)
                } else if (topReview != null) {
                    FaceCropThumbnail(
                        mediaUri = topReview.mediaUri,
                        faceIndex = topReview.faceIndex,
                        engineId = engineId,
                        bounds = topReview.toBoundsRect(),
                        size = 56.dp,
                        shape = CircleShape
                    )
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Text(
                        text = promptTitle,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (subtitle.isNotEmpty()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.secondaryContainer
                ) {
                    Text(
                        text = "$similarityPct%",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        if (topDuplicate != null) {
                            onDismissDuplicate(topDuplicate.first.personAId, topDuplicate.first.personBId)
                        } else if (topReview != null) {
                            onRejectReview(topReview)
                        }
                    },
                    shape = CircleShape,
                    modifier = Modifier
                        .weight(1f)
                        .height(40.dp)
                ) {
                    Text("No", maxLines = 1)
                }
                Button(
                    onClick = {
                        if (topDuplicate != null) {
                            onMergeCandidate(topDuplicate.second.id)
                        } else if (topReview != null) {
                            onAcceptReview(topReview)
                        }
                    },
                    shape = CircleShape,
                    modifier = Modifier
                        .weight(1f)
                        .height(40.dp)
                ) {
                    Text(if (topDuplicate != null) "Merge" else "Yes", maxLines = 1)
                }
            }
        }
    }
}
