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
 * 1. Dedicated Unknown Faces management view matching Emre Gallery's monochrome minimalism.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun UnknownFacesCollectionView(
    unknownFaces: List<StoredFace>,
    namedPrototypes: List<NamedPersonPrototype>,
    peopleById: Map<String, PersonSummary>,
    engineId: String,
    onBack: () -> Unit,
    onAssignSingleFace: (StoredFace) -> Unit,
    onQuickAssignFaces: (List<FaceKey>, String) -> Unit,
    onBulkAssignFaces: (List<FaceKey>) -> Unit,
    onBulkCreatePerson: (List<FaceKey>) -> Unit,
    onDismissFaces: (List<FaceKey>) -> Unit,
    onEditFaceBox: (StoredFace) -> Unit,
    showHeader: Boolean = true
) {
    var selectionMode by remember { mutableStateOf(false) }
    var selectedKeys by remember { mutableStateOf<Set<FaceKey>>(emptySet()) }
    var qualityFilter by remember { mutableStateOf(FaceQualityFilter.ALL) }
    var confidenceFilter by remember { mutableStateOf(FaceConfidenceFilter.ALL) }
    var groupDuplicates by remember { mutableStateOf(false) }
    var showQualityMenu by remember { mutableStateOf(false) }
    var showConfidenceMenu by remember { mutableStateOf(false) }
    var showAmbiguousSheet by remember { mutableStateOf(false) }

    val filteredFaces = remember(unknownFaces, qualityFilter, confidenceFilter) {
        UnknownFacesEngine.filterUnknownFaces(
            faces = unknownFaces,
            qualityFilter = qualityFilter,
            confidenceFilter = confidenceFilter
        )
    }

    val suggestionsByFaceKey by produceState<Map<FaceKey, List<IdentitySuggestion>>>(
        initialValue = emptyMap(),
        key1 = filteredFaces,
        key2 = namedPrototypes
    ) {
        value = if (namedPrototypes.isEmpty() || filteredFaces.isEmpty()) {
            emptyMap()
        } else {
            withContext(Dispatchers.Default) {
                filteredFaces.associate { face ->
                    face.toFaceKey() to UnknownFacesEngine.suggestIdentitiesForFace(
                        face = face,
                        namedPrototypes = namedPrototypes,
                        maxSuggestions = 2
                    )
                }
            }
        }
    }

    val duplicateGroups by produceState<List<UnknownFaceGroup>>(
        initialValue = emptyList(),
        key1 = filteredFaces,
        key2 = namedPrototypes,
        key3 = groupDuplicates
    ) {
        value = if (!groupDuplicates || filteredFaces.isEmpty()) {
            emptyList()
        } else {
            withContext(Dispatchers.Default) {
                UnknownFacesEngine.groupDuplicateUnknownFaces(
                    faces = filteredFaces,
                    namedPrototypes = namedPrototypes
                )
            }
        }
    }

    val ambiguousMatches by produceState<List<AmbiguousFaceMatch>>(
        initialValue = emptyList(),
        key1 = unknownFaces,
        key2 = namedPrototypes
    ) {
        value = if (unknownFaces.isEmpty() || namedPrototypes.size < 2) {
            emptyList()
        } else {
            withContext(Dispatchers.Default) {
                UnknownFacesEngine.findAmbiguousIdentityMatches(
                    unknownFaces = unknownFaces,
                    namedPrototypes = namedPrototypes
                )
            }
        }
    }

    val hasActiveFilters = qualityFilter != FaceQualityFilter.ALL || confidenceFilter != FaceConfidenceFilter.ALL

    LaunchedEffect(filteredFaces) {
        val valid = filteredFaces.map { it.toFaceKey() }.toSet()
        selectedKeys = selectedKeys.intersect(valid)
        if (selectedKeys.isEmpty()) selectionMode = false
    }

    val topBarTitle = when {
        selectionMode -> "${selectedKeys.size} selected"
        hasActiveFilters -> "Unknown · ${filteredFaces.size}/${unknownFaces.size}"
        unknownFaces.isNotEmpty() -> "Unknown · ${unknownFaces.size}"
        else -> "Unknown"
    }

    Column(modifier = Modifier.fillMaxSize()) {
        if (showHeader) {
            PeopleFloatingTopBar(
                title = topBarTitle,
                leadingIcon = if (selectionMode) Icons.Default.Close else Icons.Default.ArrowBack,
                leadingContentDescription = if (selectionMode) "Exit selection" else "Back",
                onBack = {
                    if (selectionMode) {
                        selectionMode = false
                        selectedKeys = emptySet()
                    } else {
                        onBack()
                    }
                },
                actions = {
                    if (filteredFaces.isNotEmpty() && !groupDuplicates) {
                        if (selectionMode) {
                            val allSelected = selectedKeys.size == filteredFaces.size
                            IconButton(
                                onClick = {
                                    selectedKeys = if (allSelected) emptySet()
                                    else filteredFaces.map { it.toFaceKey() }.toSet()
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
                        } else {
                            IconButton(
                                onClick = { selectionMode = true },
                                modifier = Modifier.size(40.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.SelectAll,
                                    contentDescription = "Select",
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }
            )
        } else if (selectionMode) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    IconButton(
                        onClick = {
                            selectionMode = false
                            selectedKeys = emptySet()
                        },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Exit selection",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Text(
                        text = "${selectedKeys.size} selected",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                if (filteredFaces.isNotEmpty() && !groupDuplicates) {
                    val allSelected = selectedKeys.size == filteredFaces.size
                    IconButton(
                        onClick = {
                            selectedKeys = if (allSelected) emptySet()
                            else filteredFaces.map { it.toFaceKey() }.toSet()
                        },
                        modifier = Modifier.size(36.dp)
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
        }

        if (unknownFaces.isNotEmpty()) {
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 6.dp),
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (!showHeader && !selectionMode && !groupDuplicates && filteredFaces.isNotEmpty()) {
                    item(key = "filter_select_mode") {
                        PeopleMinimalPill(
                            label = "Select",
                            leadingIcon = Icons.Default.SelectAll,
                            onClick = { selectionMode = true }
                        )
                    }
                }
                item(key = "uf_group_toggle") {
                    PeopleMinimalPill(
                        label = "Group similar",
                        selected = groupDuplicates,
                        leadingIcon = Icons.Default.Layers,
                        onClick = {
                            groupDuplicates = !groupDuplicates
                            selectionMode = false
                            selectedKeys = emptySet()
                        }
                    )
                }

                if (ambiguousMatches.isNotEmpty()) {
                    item(key = "uf_ambiguous") {
                        PeopleMinimalPill(
                            label = "Ambiguous · ${ambiguousMatches.size}",
                            selected = showAmbiguousSheet,
                            leadingIcon = Icons.Default.CompareArrows,
                            onClick = { showAmbiguousSheet = true }
                        )
                    }
                }

                item(key = "uf_quality") {
                    Box {
                        PeopleMinimalPill(
                            label = if (qualityFilter == FaceQualityFilter.ALL) "Quality" else qualityFilter.label,
                            selected = qualityFilter != FaceQualityFilter.ALL,
                            leadingIcon = Icons.Default.Tune,
                            onClick = { showQualityMenu = true },
                            onClear = if (qualityFilter != FaceQualityFilter.ALL) {
                                { qualityFilter = FaceQualityFilter.ALL }
                            } else null
                        )
                        DropdownMenu(
                            expanded = showQualityMenu,
                            onDismissRequest = { showQualityMenu = false }
                        ) {
                            FaceQualityFilter.entries.forEach { preset ->
                                DropdownMenuItem(
                                    text = { Text(preset.label) },
                                    trailingIcon = if (qualityFilter == preset) {
                                        { Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp)) }
                                    } else null,
                                    onClick = {
                                        qualityFilter = preset
                                        showQualityMenu = false
                                    }
                                )
                            }
                        }
                    }
                }

                item(key = "uf_confidence") {
                    Box {
                        PeopleMinimalPill(
                            label = if (confidenceFilter == FaceConfidenceFilter.ALL) "Confidence" else confidenceFilter.label,
                            selected = confidenceFilter != FaceConfidenceFilter.ALL,
                            leadingIcon = Icons.Default.FilterList,
                            onClick = { showConfidenceMenu = true },
                            onClear = if (confidenceFilter != FaceConfidenceFilter.ALL) {
                                { confidenceFilter = FaceConfidenceFilter.ALL }
                            } else null
                        )
                        DropdownMenu(
                            expanded = showConfidenceMenu,
                            onDismissRequest = { showConfidenceMenu = false }
                        ) {
                            FaceConfidenceFilter.entries.forEach { preset ->
                                DropdownMenuItem(
                                    text = { Text(preset.label) },
                                    trailingIcon = if (confidenceFilter == preset) {
                                        { Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp)) }
                                    } else null,
                                    onClick = {
                                        confidenceFilter = preset
                                        showConfidenceMenu = false
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }

        if (unknownFaces.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Face,
                        contentDescription = null,
                        modifier = Modifier.size(36.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "No unknown faces",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else if (filteredFaces.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.FilterList,
                        contentDescription = null,
                        modifier = Modifier.size(36.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "No matches",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    TextButton(
                        onClick = {
                            qualityFilter = FaceQualityFilter.ALL
                            confidenceFilter = FaceConfidenceFilter.ALL
                        }
                    ) {
                        Text("Reset")
                    }
                }
            }
        } else if (groupDuplicates) {
            val unknownGroupListState = rememberLazyListState()
            val unknownGroupScope = rememberCoroutineScope()
            val showUnknownGroupBackToTop by remember(unknownGroupListState) {
                derivedStateOf {
                    unknownGroupListState.firstVisibleItemIndex > 0 ||
                        unknownGroupListState.firstVisibleItemScrollOffset > 0
                }
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
            LazyColumn(
                state = unknownGroupListState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(duplicateGroups, key = { it.id }) { group ->
                    val groupKeys = group.faces.map { it.toFaceKey() }
                    val topSuggestion = group.suggestions.firstOrNull()
                    val qPct = (group.averageQuality * 100f).roundToInt()
                    val cPct = (group.averageConfidence * 100f).roundToInt()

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
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${group.size} · Q$qPct · C$cPct",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (topSuggestion != null) {
                                    Surface(
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.secondaryContainer
                                    ) {
                                        Text(
                                            text = "${topSuggestion.displayName} ${topSuggestion.similarityPercent}%",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }

                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                items(group.faces, key = { "${it.mediaUri}#${it.faceIndex}" }) { face ->
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(10.dp))
                                            .clickable { onAssignSingleFace(face) }
                                    ) {
                                        FaceCropThumbnail(
                                            mediaUri = face.mediaUri,
                                            faceIndex = face.faceIndex,
                                            engineId = engineId,
                                            bounds = face.toBoundsRect(),
                                            size = 64.dp,
                                            shape = RoundedCornerShape(10.dp)
                                        )
                                    }
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                IconButton(
                                    onClick = { onDismissFaces(groupKeys) },
                                    modifier = Modifier.size(38.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.DeleteOutline,
                                        contentDescription = "Dismiss",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                if (topSuggestion != null) {
                                    Button(
                                        onClick = { onQuickAssignFaces(groupKeys, topSuggestion.personId) },
                                        shape = CircleShape,
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(40.dp)
                                    ) {
                                        Text(
                                            text = topSuggestion.displayName,
                                            style = MaterialTheme.typography.labelLarge,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    OutlinedButton(
                                        onClick = { onBulkAssignFaces(groupKeys) },
                                        shape = CircleShape,
                                        modifier = Modifier.height(40.dp)
                                    ) {
                                        Text("Other", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                                    }
                                } else {
                                    OutlinedButton(
                                        onClick = { onBulkCreatePerson(groupKeys) },
                                        shape = CircleShape,
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(40.dp)
                                    ) {
                                        Text("New", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                                    }
                                    Button(
                                        onClick = { onBulkAssignFaces(groupKeys) },
                                        shape = CircleShape,
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(40.dp)
                                    ) {
                                        Text("Assign", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            HomeFastScrollbar(
                listState = unknownGroupListState,
                topContentPadding = 8.dp,
                bottomContentPadding = 8.dp,
                thumbColor = MaterialTheme.colorScheme.primary
            )
            CollectionBackToTopButton(
                visible = showUnknownGroupBackToTop,
                onClick = { unknownGroupScope.launch { unknownGroupListState.animateScrollToItem(0) } },
                bottomPadding = 16.dp
            )
            }
        } else {
            val unknownGridState = rememberLazyGridState()
            val unknownGridScope = rememberCoroutineScope()
            val showUnknownGridBackToTop by remember(unknownGridState) {
                derivedStateOf {
                    unknownGridState.firstVisibleItemIndex > 0 ||
                        unknownGridState.firstVisibleItemScrollOffset > 0
                }
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
            LazyVerticalGrid(
                state = unknownGridState,
                columns = GridCells.Fixed(3),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                gridItems(
                    items = filteredFaces,
                    key = { "${it.mediaUri}#${it.faceIndex}" }
                ) { face ->
                    val key = face.toFaceKey()
                    val isSelected = key in selectedKeys
                    val topSuggestion = suggestionsByFaceKey[key]?.firstOrNull()
                    val qPct = (face.quality.coerceIn(0f, 1f) * 100f).roundToInt()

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
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        )

                        if (!selectionMode) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.72f),
                                modifier = Modifier
                                    .align(Alignment.TopStart)
                                    .padding(5.dp)
                            ) {
                                Text(
                                    text = "$qPct%",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.inverseOnSurface,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }

                        if (topSuggestion != null && !selectionMode) {
                            Surface(
                                shape = RoundedCornerShape(bottomStart = 12.dp, bottomEnd = 12.dp),
                                color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.78f),
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .fillMaxWidth()
                            ) {
                                Text(
                                    text = "${topSuggestion.displayName} ${topSuggestion.similarityPercent}%",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.inverseOnSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                                )
                            }
                        }

                        if (selectionMode) {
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
            }
            HomeFastGridScrollbar(
                gridState = unknownGridState,
                thumbColor = MaterialTheme.colorScheme.primary
            )
            CollectionBackToTopButton(
                visible = showUnknownGridBackToTop,
                onClick = { unknownGridScope.launch { unknownGridState.animateScrollToItem(0) } },
                bottomPadding = 16.dp
            )
            }
        }

        if (selectionMode && selectedKeys.isNotEmpty()) {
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
                        onClick = {
                            val keys = selectedKeys.toList()
                            selectionMode = false
                            selectedKeys = emptySet()
                            onDismissFaces(keys)
                        },
                        shape = CircleShape,
                        modifier = Modifier.height(42.dp)
                    ) {
                        Text("Dismiss", maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = { onBulkCreatePerson(selectedKeys.toList()) },
                        shape = CircleShape,
                        modifier = Modifier
                            .weight(1f)
                            .height(42.dp)
                    ) {
                        Text("New", maxLines = 1)
                    }
                    Button(
                        onClick = { onBulkAssignFaces(selectedKeys.toList()) },
                        shape = CircleShape,
                        modifier = Modifier
                            .weight(1f)
                            .height(42.dp)
                    ) {
                        Text("Assign (${selectedKeys.size})", maxLines = 1)
                    }
                }
            }
        }
    }

    if (showAmbiguousSheet) {
        AmbiguousMatchesReviewSheet(
            matches = ambiguousMatches,
            peopleById = peopleById,
            engineId = engineId,
            onDismiss = { showAmbiguousSheet = false },
            onSelectPerson = { face, personId ->
                onQuickAssignFaces(listOf(face.toFaceKey()), personId)
            },
            onDismissFace = { face ->
                onDismissFaces(listOf(face.toFaceKey()))
            },
            onEditBox = { face ->
                showAmbiguousSheet = false
                onEditFaceBox(face)
            }
        )
    }
}
