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
import com.amresalehin.emregallery.face.FaceVectorMath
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
        PeopleFloatingTopBar(
            title = if (selectedKeys.isEmpty()) personName else "${selectedKeys.size} selected",
            leadingIcon = Icons.Default.Close,
            leadingContentDescription = "Close",
            onBack = onExit,
            actions = {
                if (faces.isNotEmpty()) {
                    val allSelected = selectedKeys.size == faces.size
                    IconButton(
                        onClick = {
                            selectedKeys = if (allSelected) emptySet()
                            else faces.map { it.toFaceKey() }.toSet()
                        },
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(
                            imageVector = if (allSelected) Icons.Default.Deselect else Icons.Default.SelectAll,
                            contentDescription = if (allSelected) "Deselect all" else "Select all",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        )

        if (faces.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "No faces",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            val bulkGridState = rememberLazyGridState()
            val bulkScope = rememberCoroutineScope()
            val showBulkBackToTop by remember(bulkGridState) {
                derivedStateOf {
                    bulkGridState.firstVisibleItemIndex > 0 ||
                        bulkGridState.firstVisibleItemScrollOffset > 0
                }
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
            LazyVerticalGrid(
                state = bulkGridState,
                columns = GridCells.Fixed(3),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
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
                            .clip(RoundedCornerShape(12.dp))
                            .then(
                                if (isSelected) {
                                    Modifier.border(
                                        width = 2.dp,
                                        color = MaterialTheme.colorScheme.primary,
                                        shape = RoundedCornerShape(12.dp)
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
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(6.dp)
                                .size(22.dp)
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
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }
                }
            }
            HomeFastGridScrollbar(
                gridState = bulkGridState,
                thumbColor = MaterialTheme.colorScheme.primary
            )
            CollectionBackToTopButton(
                visible = showBulkBackToTop,
                onClick = { bulkScope.launch { bulkGridState.animateScrollToItem(0) } },
                bottomPadding = 16.dp
            )
            }
        }

        Surface(
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    enabled = selectedKeys.isNotEmpty(),
                    onClick = { onBulkRemove(selectedKeys.toList()) },
                    shape = CircleShape,
                    modifier = Modifier
                        .weight(1f)
                        .height(42.dp)
                ) {
                    Text("Remove", maxLines = 1)
                }
                OutlinedButton(
                    enabled = selectedKeys.isNotEmpty(),
                    onClick = { onBulkSplit(selectedKeys.toList()) },
                    shape = CircleShape,
                    modifier = Modifier
                        .weight(1f)
                        .height(42.dp)
                ) {
                    Text("Split", maxLines = 1)
                }
                Button(
                    enabled = selectedKeys.isNotEmpty(),
                    onClick = { onBulkReassign(selectedKeys.toList()) },
                    shape = CircleShape,
                    modifier = Modifier
                        .weight(1f)
                        .height(42.dp)
                ) {
                    Text("Reassign", maxLines = 1)
                }
            }
        }
    }
}

/**
 * 3. Manual Face Assignment sheet.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AssignFacesSheet(
    faceCount: Int,
    allPeople: List<PersonSummary>,
    excludePersonId: String? = null,
    suggestedIdentities: List<IdentitySuggestion> = emptyList(),
    onOpenPhoto: (() -> Unit)? = null,
    onEditBoundingBox: (() -> Unit)? = null,
    onDismissDetection: (() -> Unit)? = null,
    onDismiss: () -> Unit,
    onAssignToExisting: (PersonSummary) -> Unit,
    onCreateNewPerson: (String) -> Unit
) {
    var query by remember { mutableStateOf("") }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val candidates = remember(allPeople, excludePersonId, query) {
        val base = allPeople.filter { it.id != excludePersonId }
        if (query.isBlank()) base else PeopleSearchEngine.filterPeopleByName(base, query)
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
                    text = if (faceCount == 1) "Assign face" else "Assign $faceCount faces",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (onOpenPhoto != null) {
                    TextButton(onClick = onOpenPhoto) {
                        Text("Photo")
                    }
                }
            }

            if (onEditBoundingBox != null || onDismissDetection != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (onEditBoundingBox != null) {
                        PeopleMinimalPill(
                            label = "Edit box",
                            leadingIcon = Icons.Default.FilterCenterFocus,
                            onClick = onEditBoundingBox
                        )
                    }
                    if (onDismissDetection != null) {
                        PeopleMinimalPill(
                            label = "Dismiss",
                            leadingIcon = Icons.Default.DeleteOutline,
                            onClick = onDismissDetection
                        )
                    }
                }
            }

            if (suggestedIdentities.isNotEmpty() && query.isBlank()) {
                val peopleLookup = remember(allPeople) { allPeople.associateBy { it.id } }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(suggestedIdentities, key = { "sug_${it.personId}" }) { suggestion ->
                        val person = peopleLookup[suggestion.personId]
                        if (person != null) {
                            PeopleMinimalPill(
                                label = "${suggestion.displayName} · ${suggestion.similarityPercent}%",
                                selected = true,
                                leadingIcon = Icons.Default.AutoAwesome,
                                onClick = { onAssignToExisting(person) }
                            )
                        }
                    }
                }
            }

            PeopleSheetSearchField(
                value = query,
                onValueChange = { query = it },
                placeholder = "Name"
            )

            val trimmed = query.trim()
            if (trimmed.isNotEmpty()) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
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
                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "New \"$trimmed\"",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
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
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { onAssignToExisting(person) }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            PersonAvatar(person = person, size = 38.dp)
                            Text(
                                text = if (person.isNamed) person.displayName else "Unnamed",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = "${person.faceCount}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Icon(
                                Icons.Default.ChevronRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * A suggested existing identity for a face, ranked by cosine distance.
 */
data class IdentitySuggestion(
    val personId: String,
    val displayName: String,
    val distance: Float,
    val similarityPercent: Int
)

internal fun suggestIdentitiesForFace(
    face: StoredFace,
    namedPrototypes: List<NamedPersonPrototype>,
    maxSuggestions: Int = 3,
    maxCosineDistance: Float = 0.58f
): List<IdentitySuggestion> {
    if (namedPrototypes.isEmpty() || face.embedding.isEmpty() || maxSuggestions <= 0) {
        return emptyList()
    }
    val normalizedFace = FaceVectorMath.normalize(face.embedding)
    val matches = mutableListOf<IdentitySuggestion>()
    for (proto in namedPrototypes) {
        var bestDistance = Float.MAX_VALUE
        for (centroid in proto.centroids) {
            if (centroid.size != normalizedFace.size) continue
            val distance = FaceVectorMath.cosineDistance(normalizedFace, centroid)
            if (distance < bestDistance) {
                bestDistance = distance
            }
        }
        if (bestDistance <= maxCosineDistance) {
            val similarityPct = ((1f - bestDistance).coerceIn(0f, 1f) * 100f).roundToInt()
            matches += IdentitySuggestion(
                personId = proto.personId,
                displayName = proto.displayName,
                distance = bestDistance,
                similarityPercent = similarityPct
            )
        }
    }
    return matches
        .sortedWith(compareBy<IdentitySuggestion> { it.distance }.thenBy { it.displayName.lowercase() })
        .take(maxSuggestions)
}
