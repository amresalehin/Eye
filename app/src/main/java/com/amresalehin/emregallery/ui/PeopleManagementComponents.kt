package com.amresalehin.emregallery.ui

import android.graphics.RectF
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.amresalehin.emregallery.face.FaceClusterSummary
import com.amresalehin.emregallery.face.FaceThumbnailHelper
import com.amresalehin.emregallery.face.PersonSummary
import com.amresalehin.emregallery.face.ReviewSuggestion
import com.amresalehin.emregallery.face.StoredFace

internal typealias FaceKey = Pair<String, Int>

internal fun StoredFace.toFaceKey(): FaceKey = mediaUri to faceIndex

internal fun StoredFace.toBoundsRect(): RectF? =
    if (boxRight > boxLeft && boxBottom > boxTop) RectF(boxLeft, boxTop, boxRight, boxBottom) else null

@Composable
internal fun FaceCropThumbnail(
    mediaUri: String,
    faceIndex: Int,
    engineId: String,
    bounds: RectF? = null,
    size: Dp? = 84.dp,
    shape: androidx.compose.ui.graphics.Shape = RoundedCornerShape(14.dp),
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val parsedUri = remember(mediaUri) { runCatching { Uri.parse(mediaUri) }.getOrNull() }
    var bitmap by remember(mediaUri, faceIndex, engineId, bounds) {
        mutableStateOf(
            parsedUri?.let { uri ->
                FaceThumbnailHelper.peekMemoryCache(
                    uri = uri,
                    faceIndex = faceIndex,
                    engineId = engineId,
                    providedBounds = bounds,
                    cropExpansion = 0.55f,
                    squareCrop = true
                )
            }
        )
    }

    LaunchedEffect(mediaUri, faceIndex, engineId, bounds) {
        if (bitmap != null) return@LaunchedEffect
        val uri = parsedUri ?: return@LaunchedEffect
        bitmap = FaceThumbnailHelper.getFaceCropSuspending(
            context = context,
            uri = uri,
            faceIndex = faceIndex,
            engineId = engineId,
            providedBounds = bounds,
            cropExpansion = 0.55f,
            squareCrop = true
        )
    }

    val sizedModifier = if (size != null) modifier.size(size) else modifier.aspectRatio(1f)
    val imageBitmap = remember(bitmap) { bitmap?.asImageBitmap() }

    if (imageBitmap != null) {
        Image(
            bitmap = imageBitmap,
            contentDescription = "Detected face",
            contentScale = ContentScale.Crop,
            modifier = sizedModifier.clip(shape)
        )
    } else {
        Surface(
            modifier = sizedModifier,
            shape = shape,
            color = MaterialTheme.colorScheme.surfaceContainerHighest
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Default.Face,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(28.dp)
                )
            }
        }
    }
}

@Composable
internal fun PeopleManagementShortcutsRow(
    unknownFaceCount: Int,
    reviewCount: Int,
    hiddenCount: Int,
    canMerge: Boolean,
    onOpenUnknownFaces: () -> Unit,
    onOpenReviewQueue: () -> Unit,
    onOpenMergePeople: () -> Unit,
    onOpenHiddenPeople: () -> Unit,
    modifier: Modifier = Modifier
) {
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        item(key = "mgmt_unknown") {
            AssistChip(
                onClick = onOpenUnknownFaces,
                label = {
                    Text(
                        if (unknownFaceCount > 0) "Unknown ($unknownFaceCount)" else "Unknown faces",
                        maxLines = 1
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.Face,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                }
            )
        }

        item(key = "mgmt_review") {
            FilterChip(
                selected = reviewCount > 0,
                onClick = onOpenReviewQueue,
                label = {
                    Text(
                        if (reviewCount > 0) "Review ($reviewCount)" else "Review queue",
                        maxLines = 1
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.AutoAwesome,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                }
            )
        }

        if (canMerge) {
            item(key = "mgmt_merge") {
                AssistChip(
                    onClick = onOpenMergePeople,
                    label = { Text("Merge people", maxLines = 1) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.MergeType,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                )
            }
        }

        item(key = "mgmt_hidden") {
            AssistChip(
                onClick = onOpenHiddenPeople,
                label = {
                    Text(
                        if (hiddenCount > 0) "Hidden ($hiddenCount)" else "Hidden people",
                        maxLines = 1
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.VisibilityOff,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                }
            )
        }
    }
}

/**
 * 1. Dedicated Unknown Faces collection + 6. Bulk Face Management.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun UnknownFacesCollectionView(
    unknownFaces: List<StoredFace>,
    engineId: String,
    onBack: () -> Unit,
    onAssignSingleFace: (StoredFace) -> Unit,
    onBulkAssignFaces: (List<FaceKey>) -> Unit,
    onBulkCreatePerson: (List<FaceKey>) -> Unit
) {
    var selectionMode by remember { mutableStateOf(false) }
    var selectedKeys by remember { mutableStateOf<Set<FaceKey>>(emptySet()) }

    LaunchedEffect(unknownFaces) {
        val valid = unknownFaces.map { it.toFaceKey() }.toSet()
        selectedKeys = selectedKeys.intersect(valid)
        if (selectedKeys.isEmpty()) selectionMode = false
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 6.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            IconButton(
                onClick = {
                    if (selectionMode) {
                        selectionMode = false
                        selectedKeys = emptySet()
                    } else {
                        onBack()
                    }
                }
            ) {
                Icon(
                    imageVector = if (selectionMode) Icons.Default.Close else Icons.Default.ArrowBack,
                    contentDescription = if (selectionMode) "Exit selection" else "Back to people"
                )
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (selectionMode) "${selectedKeys.size} selected" else "Unknown Faces",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = if (selectionMode) {
                        "Assign or group selected faces"
                    } else {
                        "${unknownFaces.size} unidentified ${if (unknownFaces.size == 1) "face" else "faces"}"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (unknownFaces.isNotEmpty()) {
                if (selectionMode) {
                    val allSelected = selectedKeys.size == unknownFaces.size
                    IconButton(
                        onClick = {
                            selectedKeys = if (allSelected) emptySet()
                            else unknownFaces.map { it.toFaceKey() }.toSet()
                        }
                    ) {
                        Icon(
                            imageVector = if (allSelected) Icons.Default.Deselect else Icons.Default.SelectAll,
                            contentDescription = if (allSelected) "Deselect all" else "Select all"
                        )
                    }
                } else {
                    TextButton(onClick = { selectionMode = true }) {
                        Text("Select")
                    }
                }
            }
        }

        if (unknownFaces.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(28.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Face,
                        contentDescription = null,
                        modifier = Modifier.size(48.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "No unknown faces",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = "All detected faces are already assigned to named people.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                gridItems(
                    items = unknownFaces,
                    key = { "${it.mediaUri}#${it.faceIndex}" }
                ) { face ->
                    val key = face.toFaceKey()
                    val isSelected = key in selectedKeys
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .then(
                                if (isSelected) {
                                    Modifier.border(
                                        width = 2.5.dp,
                                        color = MaterialTheme.colorScheme.primary,
                                        shape = RoundedCornerShape(14.dp)
                                    )
                                } else Modifier
                            )
                            .combinedClickable(
                                onClick = {
                                    if (selectionMode) {
                                        selectedKeys = if (isSelected) selectedKeys - key else selectedKeys + key
                                    } else {
                                        onAssignSingleFace(face)
                                    }
                                },
                                onLongClick = {
                                    selectionMode = true
                                    selectedKeys = selectedKeys + key
                                }
                            )
                    ) {
                        FaceCropThumbnail(
                            mediaUri = face.mediaUri,
                            faceIndex = face.faceIndex,
                            engineId = engineId,
                            bounds = face.toBoundsRect(),
                            size = null,
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (selectionMode) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(6.dp)
                                    .size(24.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (isSelected) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.surface.copy(alpha = 0.85f)
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = if (isSelected) Icons.Default.Check else Icons.Default.CheckBoxOutlineBlank,
                                    contentDescription = null,
                                    tint = if (isSelected) MaterialTheme.colorScheme.onPrimary
                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        if (selectionMode && selectedKeys.isNotEmpty()) {
            Surface(
                tonalElevation = 3.dp,
                shadowElevation = 6.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = { onBulkCreatePerson(selectedKeys.toList()) },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.PersonAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("New person", maxLines = 1)
                    }
                    Button(
                        onClick = { onBulkAssignFaces(selectedKeys.toList()) },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Person, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Assign (${selectedKeys.size})", maxLines = 1)
                    }
                }
            }
        }
    }
}

/**
 * 2. Dedicated Face Review Queue for uncertain identity matches.
 */
@Composable
internal fun FaceReviewQueueView(
    suggestions: List<ReviewSuggestion>,
    peopleById: Map<String, PersonSummary>,
    engineId: String,
    onBack: () -> Unit,
    onAccept: (ReviewSuggestion) -> Unit,
    onReject: (ReviewSuggestion) -> Unit,
    onAssignOther: (ReviewSuggestion) -> Unit
) {
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 6.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.Default.ArrowBack, contentDescription = "Back to people")
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Face Review Queue",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "${suggestions.size} pending ${if (suggestions.size == 1) "match" else "matches"} to review",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        if (suggestions.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(28.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.AutoAwesome,
                        contentDescription = null,
                        modifier = Modifier.size(48.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "All caught up",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = "There are no uncertain face matches waiting for review right now.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(suggestions, key = { it.id }) { suggestion ->
                    val targetPerson = peopleById[suggestion.suggestedPersonId]
                    val targetName = targetPerson?.takeIf { it.isNamed }?.displayName
                        ?: suggestion.suggestedPersonName.ifBlank { "this person" }
                    val similarityPct = ((1f - suggestion.distance).coerceIn(0f, 1f) * 100f).toInt()

                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                FaceCropThumbnail(
                                    mediaUri = suggestion.mediaUri,
                                    faceIndex = suggestion.faceIndex,
                                    engineId = engineId,
                                    size = 72.dp,
                                    shape = CircleShape
                                )

                                Column(
                                    modifier = Modifier.weight(1f),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = "Is this $targetName?",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        textAlign = TextAlign.Center,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Surface(
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.secondaryContainer
                                    ) {
                                        Text(
                                            text = "$similarityPct% similarity",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                        )
                                    }
                                }

                                if (targetPerson != null) {
                                    PersonAvatar(person = targetPerson, size = 72.dp)
                                } else {
                                    Surface(
                                        modifier = Modifier.size(72.dp),
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.primaryContainer
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                Icons.Default.Person,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onPrimaryContainer
                                            )
                                        }
                                    }
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = { onReject(suggestion) },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Default.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("No", maxLines = 1)
                                }
                                OutlinedButton(
                                    onClick = { onAssignOther(suggestion) },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("Other...", maxLines = 1)
                                }
                                Button(
                                    onClick = { onAccept(suggestion) },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Yes", maxLines = 1)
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
 * 5. Dedicated Hidden People Management section to view and restore hidden people.
 */
@Composable
internal fun HiddenPeopleManagementView(
    hiddenPeople: List<PersonSummary>,
    onBack: () -> Unit,
    onInspectPerson: (PersonSummary) -> Unit,
    onRestorePerson: (PersonSummary) -> Unit,
    onRestoreAll: () -> Unit
) {
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 6.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.Default.ArrowBack, contentDescription = "Back to people")
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Hidden People",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "${hiddenPeople.size} hidden ${if (hiddenPeople.size == 1) "person" else "people"}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (hiddenPeople.size > 1) {
                TextButton(onClick = onRestoreAll) {
                    Text("Restore all")
                }
            }
        }

        if (hiddenPeople.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(28.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.VisibilityOff,
                        contentDescription = null,
                        modifier = Modifier.size(48.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "No hidden people",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = "People you hide from the main grid will appear here so you can restore them anytime.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(hiddenPeople, key = { it.id }) { person ->
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .clickable { onInspectPerson(person) }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            PersonAvatar(person = person, size = 52.dp)
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (person.isNamed) person.displayName else "Unnamed person",
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${person.faceCount} ${if (person.faceCount == 1) "face" else "faces"}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            FilledTonalButton(onClick = { onRestorePerson(person) }) {
                                Icon(Icons.Default.Restore, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Restore")
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 6. Bulk Face Management view inside a Person's detail page.
 */
@Composable
internal fun PersonBulkFaceManagerView(
    personName: String,
    faces: List<StoredFace>,
    engineId: String,
    onExit: () -> Unit,
    onBulkReassign: (List<FaceKey>) -> Unit,
    onBulkSplit: (List<FaceKey>) -> Unit,
    onBulkRemove: (List<FaceKey>) -> Unit
) {
    var selectedKeys by remember { mutableStateOf<Set<FaceKey>>(emptySet()) }

    LaunchedEffect(faces) {
        val valid = faces.map { it.toFaceKey() }.toSet()
        selectedKeys = selectedKeys.intersect(valid)
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 6.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            IconButton(onClick = onExit) {
                Icon(Icons.Default.Close, contentDescription = "Exit bulk manage")
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (selectedKeys.isEmpty()) "Select faces" else "${selectedKeys.size} selected",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Manage faces in $personName",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (faces.isNotEmpty()) {
                val allSelected = selectedKeys.size == faces.size
                IconButton(
                    onClick = {
                        selectedKeys = if (allSelected) emptySet()
                        else faces.map { it.toFaceKey() }.toSet()
                    }
                ) {
                    Icon(
                        imageVector = if (allSelected) Icons.Default.Deselect else Icons.Default.SelectAll,
                        contentDescription = if (allSelected) "Deselect all" else "Select all"
                    )
                }
            }
        }

        if (faces.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "No faces in this group",
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                gridItems(
                    items = faces,
                    key = { "${it.mediaUri}#${it.faceIndex}" }
                ) { face ->
                    val key = face.toFaceKey()
                    val isSelected = key in selectedKeys
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .then(
                                if (isSelected) {
                                    Modifier.border(
                                        width = 2.5.dp,
                                        color = MaterialTheme.colorScheme.primary,
                                        shape = RoundedCornerShape(14.dp)
                                    )
                                } else Modifier
                            )
                            .clickable {
                                selectedKeys = if (isSelected) selectedKeys - key else selectedKeys + key
                            }
                    ) {
                        FaceCropThumbnail(
                            mediaUri = face.mediaUri,
                            faceIndex = face.faceIndex,
                            engineId = engineId,
                            bounds = face.toBoundsRect(),
                            size = null,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(6.dp)
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(
                                    if (isSelected) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.surface.copy(alpha = 0.85f)
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (isSelected) Icons.Default.Check else Icons.Default.CheckBoxOutlineBlank,
                                contentDescription = null,
                                tint = if (isSelected) MaterialTheme.colorScheme.onPrimary
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
        }

        Surface(
            tonalElevation = 3.dp,
            shadowElevation = 6.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    enabled = selectedKeys.isNotEmpty(),
                    onClick = { onBulkRemove(selectedKeys.toList()) },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Remove", maxLines = 1)
                }
                OutlinedButton(
                    enabled = selectedKeys.isNotEmpty(),
                    onClick = { onBulkSplit(selectedKeys.toList()) },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Split", maxLines = 1)
                }
                Button(
                    enabled = selectedKeys.isNotEmpty(),
                    onClick = { onBulkReassign(selectedKeys.toList()) },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Reassign", maxLines = 1)
                }
            }
        }
    }
}

/**
 * 3. Manual Face Assignment sheet — assign or reassign 1 or more faces to an existing person
 *    or create a new named person.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AssignFacesSheet(
    faceCount: Int,
    allPeople: List<PersonSummary>,
    excludePersonId: String? = null,
    onOpenPhoto: (() -> Unit)? = null,
    onDismiss: () -> Unit,
    onAssignToExisting: (PersonSummary) -> Unit,
    onCreateNewPerson: (String) -> Unit
) {
    var query by remember { mutableStateOf("") }
    val candidates = remember(allPeople, excludePersonId, query) {
        val base = allPeople.filter { it.id != excludePersonId }
        if (query.isBlank()) base else PeopleSearchEngine.filterPeopleByName(base, query)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (faceCount == 1) "Assign face to person" else "Assign $faceCount faces",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Choose an existing person or type a new name",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (onOpenPhoto != null) {
                    TextButton(onClick = onOpenPhoto) {
                        Text("View photo")
                    }
                }
            }

            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                placeholder = { Text("Search or type new person name") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = if (query.isNotEmpty()) {
                    {
                        IconButton(onClick = { query = "" }) {
                            Icon(Icons.Default.Close, contentDescription = "Clear")
                        }
                    }
                } else null,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            )

            val trimmed = query.trim()
            if (trimmed.isNotEmpty()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { onCreateNewPerson(trimmed) }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            Icons.Default.PersonAdd,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Text(
                            text = "Create new person \"$trimmed\"",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 320.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(candidates, key = { it.id }) { person ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onAssignToExisting(person) }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            PersonAvatar(person = person, size = 40.dp)
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (person.isNamed) person.displayName else "Unnamed person",
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${person.faceCount} ${if (person.faceCount == 1) "face" else "faces"}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Icon(
                                Icons.Default.ChevronRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * 4a. Split & Merge UI — Multi-person Merge sheet to merge 2+ duplicate people.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MergeMultiplePeopleSheet(
    allPeople: List<PersonSummary>,
    initialSelectedIds: List<String> = emptyList(),
    onDismiss: () -> Unit,
    onConfirmMerge: (sourceIds: List<String>, targetId: String) -> Unit
) {
    var query by remember { mutableStateOf("") }
    var selectedIds by remember(initialSelectedIds) { mutableStateOf(initialSelectedIds.distinct()) }
    var primaryTargetId by remember(initialSelectedIds) {
        mutableStateOf(initialSelectedIds.firstOrNull())
    }

    LaunchedEffect(selectedIds) {
        if (primaryTargetId == null || primaryTargetId !in selectedIds) {
            primaryTargetId = selectedIds.firstOrNull()
        }
    }

    val filteredPeople = remember(allPeople, query) {
        if (query.isBlank()) allPeople else PeopleSearchEngine.filterPeopleByName(allPeople, query)
    }
    val selectedPeople = remember(selectedIds, allPeople) {
        val byId = allPeople.associateBy { it.id }
        selectedIds.mapNotNull { byId[it] }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "Merge duplicate people",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Select 2 or more people to combine into one identity",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                placeholder = { Text("Search people") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            )

            if (selectedPeople.size >= 2) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Keep name & profile from:",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(selectedPeople, key = { "primary_${it.id}" }) { person ->
                            FilterChip(
                                selected = primaryTargetId == person.id,
                                onClick = { primaryTargetId = person.id },
                                label = {
                                    Text(
                                        if (person.isNamed) person.displayName else "Unnamed (${person.faceCount})",
                                        maxLines = 1
                                    )
                                }
                            )
                        }
                    }
                }
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 300.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(filteredPeople, key = { it.id }) { person ->
                    val isSelected = person.id in selectedIds
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (isSelected) MaterialTheme.colorScheme.secondaryContainer
                        else MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable {
                                selectedIds = if (isSelected) selectedIds.filterNot { it == person.id }
                                else selectedIds + person.id
                            }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            PersonAvatar(person = person, size = 40.dp)
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (person.isNamed) person.displayName else "Unnamed person",
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${person.faceCount} ${if (person.faceCount == 1) "face" else "faces"}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Checkbox(
                                checked = isSelected,
                                onCheckedChange = { checked ->
                                    selectedIds = if (checked) (selectedIds + person.id).distinct()
                                    else selectedIds.filterNot { it == person.id }
                                }
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)
            ) {
                TextButton(onClick = onDismiss) { Text("Cancel") }
                Button(
                    enabled = selectedIds.size >= 2 && primaryTargetId != null,
                    onClick = {
                        val target = primaryTargetId ?: return@Button
                        val sources = selectedIds.filterNot { it == target }
                        onConfirmMerge(sources, target)
                    }
                ) {
                    Text("Merge (${selectedIds.size})")
                }
            }
        }
    }
}

/**
 * 4b. Split & Merge UI — Split incorrect sub-clusters or launch face-level split selection.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SplitPersonGroupSheet(
    personName: String,
    clusters: List<FaceClusterSummary>,
    engineId: String,
    onDismiss: () -> Unit,
    onSplitCluster: (clusterId: String, newName: String) -> Unit,
    onSelectFacesToSplit: () -> Unit
) {
    var pendingClusterId by remember { mutableStateOf<String?>(null) }
    var newName by remember { mutableStateOf("") }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Split $personName",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "Separate mixed faces into a new person group.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Button(
                onClick = onSelectFacesToSplit,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.CheckBox, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Select specific faces to split")
            }

            if (clusters.size > 1) {
                HorizontalDivider()
                Text(
                    text = "Sub-clusters (${clusters.size})",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(clusters, key = { it.id }) { cluster ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                if (cluster.sampleUri != null) {
                                    FaceCropThumbnail(
                                        mediaUri = cluster.sampleUri,
                                        faceIndex = 0,
                                        engineId = engineId,
                                        size = 44.dp,
                                        shape = CircleShape
                                    )
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "${cluster.faceCount} ${if (cluster.faceCount == 1) "face" else "faces"}",
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Text(
                                        text = "Sub-cluster",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                FilledTonalButton(
                                    onClick = {
                                        pendingClusterId = cluster.id
                                        newName = ""
                                    }
                                ) {
                                    Text("Split")
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    val activeClusterId = pendingClusterId
    if (activeClusterId != null) {
        SplitIntoNewPersonDialog(
            title = "Split sub-cluster",
            description = "Optionally name the new person created from this sub-cluster.",
            initialName = newName,
            onDismiss = { pendingClusterId = null },
            onConfirm = { chosenName ->
                pendingClusterId = null
                onSplitCluster(activeClusterId, chosenName)
            }
        )
    }
}

@Composable
internal fun SplitIntoNewPersonDialog(
    title: String,
    description: String,
    initialName: String = "",
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var name by remember(initialName) { mutableStateOf(initialName) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    singleLine = true,
                    label = { Text("New person name (optional)") },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(name.trim()) }) {
                Text("Create")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
