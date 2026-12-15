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
 * 4a. Multi-person Merge sheet.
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
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    LaunchedEffect(allPeople) {
        val validIds = allPeople.mapTo(HashSet()) { it.id }
        val pruned = selectedIds.filter { it in validIds }
        if (pruned.size != selectedIds.size) {
            selectedIds = pruned
        }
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
                text = "Merge people",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )

            PeopleSheetSearchField(
                value = query,
                onValueChange = { query = it },
                placeholder = "Search people"
            )

            if (selectedPeople.size >= 2) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(selectedPeople, key = { "primary_${it.id}" }) { person ->
                        PeopleMinimalPill(
                            label = if (person.isNamed) person.displayName else "Unnamed · ${person.faceCount}",
                            selected = primaryTargetId == person.id,
                            leadingIcon = if (primaryTargetId == person.id) Icons.Default.Check else null,
                            onClick = { primaryTargetId = person.id }
                        )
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
                        shape = RoundedCornerShape(14.dp),
                        color = if (isSelected) MaterialTheme.colorScheme.secondaryContainer
                        else MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(
                            if (isSelected) 1.5.dp else 1.dp,
                            if (isSelected) MaterialTheme.colorScheme.outline
                            else MaterialTheme.colorScheme.outlineVariant
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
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
                            PersonAvatar(person = person, size = 38.dp)
                            Text(
                                text = if (person.isNamed) person.displayName else "Unnamed",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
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
                            if (isSelected) {
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = "Selected",
                                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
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
                    shape = CircleShape,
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
 * 4b. Split group sheet.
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
                text = "Split $personName",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )

            Button(
                onClick = onSelectFacesToSplit,
                shape = CircleShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
            ) {
                Icon(Icons.Default.SelectAll, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Select faces")
            }

            if (clusters.size > 1) {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(clusters, key = { it.id }) { cluster ->
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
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
                                        size = 42.dp,
                                        shape = CircleShape
                                    )
                                }
                                Text(
                                    text = "${cluster.faceCount} ${if (cluster.faceCount == 1) "face" else "faces"}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f)
                                )
                                OutlinedButton(
                                    onClick = {
                                        pendingClusterId = cluster.id
                                        newName = ""
                                    },
                                    shape = CircleShape,
                                    modifier = Modifier.height(36.dp)
                                ) {
                                    Text("Split", style = MaterialTheme.typography.labelMedium)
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
            title = "New person",
            description = "",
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
    @Suppress("UNUSED_PARAMETER") description: String = "",
    initialName: String = "",
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var name by remember(initialName) { mutableStateOf(initialName) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        titleContentColor = MaterialTheme.colorScheme.onSurface,
        textContentColor = MaterialTheme.colorScheme.onSurface,
        title = {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            PeopleSheetSearchField(
                value = name,
                onValueChange = { name = it },
                placeholder = "Name (optional)",
                leadingIcon = Icons.Default.Person
            )
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(name.trim()) },
                shape = CircleShape
            ) {
                Text("Create")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

/**
 * Proactive "Same person?" duplicate merge suggestions sheet.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DuplicateMergeSuggestionsSheet(
    suggestions: List<DuplicatePersonSuggestion>,
    peopleById: Map<String, PersonSummary>,
    onDismiss: () -> Unit,
    onMergePair: (sourceId: String, targetId: String) -> Unit,
    onDismissPair: (personAId: String, personBId: String) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val pairs = remember(suggestions, peopleById) {
        suggestions.mapNotNull { sug ->
            val a = peopleById[sug.personAId] ?: return@mapNotNull null
            val b = peopleById[sug.personBId] ?: return@mapNotNull null
            Triple(sug, a, b)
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
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = if (pairs.isNotEmpty()) "Same person? · ${pairs.size}" else "Same person?",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )

            if (pairs.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "No suggestions",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(pairs, key = { "${it.first.personAId}_${it.first.personBId}" }) { (sug, personA, personB) ->
                        // Prefer keeping named person (or larger face count) as target
                        val target = when {
                            personA.isNamed && !personB.isNamed -> personA
                            personB.isNamed && !personA.isNamed -> personB
                            personA.faceCount >= personB.faceCount -> personA
                            else -> personB
                        }
                        val source = if (target.id == personA.id) personB else personA

                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.fillMaxWidth()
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
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        PersonAvatar(person = personA, size = 58.dp)
                                        Text(
                                            text = if (personA.isNamed) personA.displayName else "Unnamed",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${personA.faceCount}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }

                                    Surface(
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.secondaryContainer
                                    ) {
                                        Text(
                                            text = "${sug.similarityPercent}%",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                        )
                                    }

                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        PersonAvatar(person = personB, size = 58.dp)
                                        Text(
                                            text = if (personB.isNamed) personB.displayName else "Unnamed",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${personB.faceCount}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = { onDismissPair(personA.id, personB.id) },
                                        shape = CircleShape,
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(40.dp)
                                    ) {
                                        Text("Not same", maxLines = 1)
                                    }
                                    Button(
                                        onClick = { onMergePair(source.id, target.id) },
                                        shape = CircleShape,
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(40.dp)
                                    ) {
                                        Text("Merge", maxLines = 1)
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
