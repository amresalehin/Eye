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
    shape: androidx.compose.ui.graphics.Shape = RoundedCornerShape(12.dp),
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
            contentDescription = "Face",
            contentScale = ContentScale.Crop,
            modifier = sizedModifier.clip(shape)
        )
    } else {
        Surface(
            modifier = sizedModifier,
            shape = shape,
            color = MaterialTheme.colorScheme.surfaceContainerLow
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Default.Face,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(24.dp)
                )
            }
        }
    }
}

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
    onEditFaceBox: (StoredFace) -> Unit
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

        if (unknownFaces.isNotEmpty()) {
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 6.dp),
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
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
        PeopleFloatingTopBar(
            title = if (suggestions.isNotEmpty()) "Review · ${suggestions.size}" else "Review",
            onBack = onBack
        )

        if (suggestions.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.AutoAwesome,
                        contentDescription = null,
                        modifier = Modifier.size(36.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "No pending reviews",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            val reviewListState = rememberLazyListState()
            val reviewScope = rememberCoroutineScope()
            val showReviewBackToTop by remember(reviewListState) {
                derivedStateOf {
                    reviewListState.firstVisibleItemIndex > 0 ||
                        reviewListState.firstVisibleItemScrollOffset > 0
                }
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
            LazyColumn(
                state = reviewListState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(suggestions, key = { it.id }) { suggestion ->
                    val targetPerson = peopleById[suggestion.suggestedPersonId]
                    val targetName = targetPerson?.takeIf { it.isNamed }?.displayName
                        ?: suggestion.suggestedPersonName.ifBlank { "Unnamed" }
                    val similarityPct = ((1f - suggestion.distance).coerceIn(0f, 1f) * 100f).toInt()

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
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                FaceCropThumbnail(
                                    mediaUri = suggestion.mediaUri,
                                    faceIndex = suggestion.faceIndex,
                                    engineId = engineId,
                                    size = 64.dp,
                                    shape = CircleShape
                                )

                                Column(
                                    modifier = Modifier.weight(1f),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = targetName,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        textAlign = TextAlign.Center,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Surface(
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.secondaryContainer
                                    ) {
                                        Text(
                                            text = "$similarityPct%",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                        )
                                    }
                                }

                                if (targetPerson != null) {
                                    PersonAvatar(person = targetPerson, size = 64.dp)
                                } else {
                                    Surface(
                                        modifier = Modifier.size(64.dp),
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.secondaryContainer
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                Icons.Default.Person,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onSecondaryContainer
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
                                    shape = CircleShape,
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(40.dp)
                                ) {
                                    Text("No", maxLines = 1)
                                }
                                OutlinedButton(
                                    onClick = { onAssignOther(suggestion) },
                                    shape = CircleShape,
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(40.dp)
                                ) {
                                    Text("Other", maxLines = 1)
                                }
                                Button(
                                    onClick = { onAccept(suggestion) },
                                    shape = CircleShape,
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(40.dp)
                                ) {
                                    Text("Yes", maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }
            HomeFastScrollbar(
                listState = reviewListState,
                topContentPadding = 8.dp,
                bottomContentPadding = 8.dp,
                thumbColor = MaterialTheme.colorScheme.primary
            )
            CollectionBackToTopButton(
                visible = showReviewBackToTop,
                onClick = { reviewScope.launch { reviewListState.animateScrollToItem(0) } },
                bottomPadding = 16.dp
            )
            }
        }
    }
}

/**
 * 5. Dedicated Hidden People Management section.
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
                            imageVector = Icons.Default.Restore,
                            contentDescription = "Restore all",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        )

        if (hiddenPeople.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize(),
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
            val hiddenListState = rememberLazyListState()
            val hiddenScope = rememberCoroutineScope()
            val showHiddenBackToTop by remember(hiddenListState) {
                derivedStateOf {
                    hiddenListState.firstVisibleItemIndex > 0 ||
                        hiddenListState.firstVisibleItemScrollOffset > 0
                }
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
            LazyColumn(
                state = hiddenListState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(hiddenPeople, key = { it.id }) { person ->
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { onInspectPerson(person) }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            PersonAvatar(person = person, size = 46.dp)
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (person.isNamed) person.displayName else "Unnamed",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${person.faceCount}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            OutlinedButton(
                                onClick = { onRestorePerson(person) },
                                shape = CircleShape,
                                modifier = Modifier.height(36.dp)
                            ) {
                                Text("Restore", style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
            }
            HomeFastScrollbar(
                listState = hiddenListState,
                topContentPadding = 8.dp,
                bottomContentPadding = 8.dp,
                thumbColor = MaterialTheme.colorScheme.primary
            )
            CollectionBackToTopButton(
                visible = showHiddenBackToTop,
                onClick = { hiddenScope.launch { hiddenListState.animateScrollToItem(0) } },
                bottomPadding = 16.dp
            )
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
 * Review sheet for ambiguous unknown face matches where 2+ named people compete closely.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AmbiguousMatchesReviewSheet(
    matches: List<AmbiguousFaceMatch>,
    peopleById: Map<String, PersonSummary>,
    engineId: String,
    onDismiss: () -> Unit,
    onSelectPerson: (StoredFace, String) -> Unit,
    onDismissFace: (StoredFace) -> Unit,
    onEditBox: (StoredFace) -> Unit
) {
    var skippedKeys by remember { mutableStateOf<Set<FaceKey>>(emptySet()) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val visibleMatches = remember(matches, skippedKeys) {
        matches.filter { it.face.toFaceKey() !in skippedKeys }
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
                text = if (visibleMatches.isNotEmpty()) "Ambiguous · ${visibleMatches.size}" else "Ambiguous",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )

            if (visibleMatches.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "No ambiguous matches",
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
                    items(visibleMatches, key = { "${it.face.mediaUri}#${it.face.faceIndex}" }) { match ->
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
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    FaceCropThumbnail(
                                        mediaUri = match.face.mediaUri,
                                        faceIndex = match.face.faceIndex,
                                        engineId = engineId,
                                        bounds = match.face.toBoundsRect(),
                                        size = 56.dp,
                                        shape = RoundedCornerShape(10.dp)
                                    )
                                    Text(
                                        text = "Q${(match.face.quality * 100f).roundToInt()} · C${(match.face.confidence * 100f).roundToInt()}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.weight(1f)
                                    )
                                    IconButton(
                                        onClick = { onEditBox(match.face) },
                                        modifier = Modifier.size(36.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.FilterCenterFocus,
                                            contentDescription = "Edit box",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }

                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    match.candidates.forEach { candidate ->
                                        val person = peopleById[candidate.personId]
                                        Surface(
                                            shape = RoundedCornerShape(12.dp),
                                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(12.dp))
                                                .clickable { onSelectPerson(match.face, candidate.personId) }
                                        ) {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                                            ) {
                                                if (person != null) {
                                                    PersonAvatar(person = person, size = 32.dp)
                                                } else {
                                                    Icon(Icons.Default.Person, contentDescription = null, modifier = Modifier.size(20.dp))
                                                }
                                                Text(
                                                    text = candidate.displayName,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    fontWeight = FontWeight.Medium,
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                    modifier = Modifier.weight(1f),
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = "${candidate.similarityPercent}%",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    TextButton(
                                        onClick = { skippedKeys = skippedKeys + match.face.toFaceKey() },
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("Skip")
                                    }
                                    TextButton(
                                        onClick = { onDismissFace(match.face) },
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("Dismiss")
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

private data class DecodedPreviewImage(
    val bitmap: Bitmap,
    val originalWidth: Float,
    val originalHeight: Float
)

/**
 * Interactive dialog for manually correcting a detected face's bounding box.
 */
@Composable
internal fun FaceBoundingBoxEditorDialog(
    face: StoredFace,
    title: String = "Edit box",
    confirmLabel: String = "Save",
    onDismiss: () -> Unit,
    onSave: (left: Float, top: Float, right: Float, bottom: Float) -> Unit
) {
    val context = LocalContext.current
    var decoded by remember(face.mediaUri) { mutableStateOf<DecodedPreviewImage?>(null) }
    var loadFailed by remember(face.mediaUri) { mutableStateOf(false) }

    var normLeft by remember(face) { mutableFloatStateOf(0.25f) }
    var normTop by remember(face) { mutableFloatStateOf(0.25f) }
    var normRight by remember(face) { mutableFloatStateOf(0.75f) }
    var normBottom by remember(face) { mutableFloatStateOf(0.75f) }
    var initialNorm by remember(face) { mutableStateOf(RectF(0.25f, 0.25f, 0.75f, 0.75f)) }

    LaunchedEffect(face.mediaUri, face.faceIndex, face.boxLeft, face.boxTop, face.boxRight, face.boxBottom) {
        loadFailed = false
        val result = withContext(Dispatchers.IO) {
            runCatching {
                val uri = Uri.parse(face.mediaUri)
                val oriented = FaceImageDecoder.decodeOrientedImage(
                    context = context,
                    uri = uri,
                    maxDimension = 1080
                ) ?: return@runCatching null
                DecodedPreviewImage(
                    bitmap = oriented.bitmap,
                    originalWidth = oriented.originalWidth.coerceAtLeast(1).toFloat(),
                    originalHeight = oriented.originalHeight.coerceAtLeast(1).toFloat()
                )
            }.getOrNull()
        }

        if (result == null) {
            loadFailed = true
        } else {
            decoded = result
            val hasStoredBox = face.boxRight > face.boxLeft && face.boxBottom > face.boxTop
            val l = if (hasStoredBox) (face.boxLeft / result.originalWidth).coerceIn(0f, 0.92f) else 0.25f
            val t = if (hasStoredBox) (face.boxTop / result.originalHeight).coerceIn(0f, 0.92f) else 0.25f
            val r = if (hasStoredBox) (face.boxRight / result.originalWidth).coerceIn((l + 0.05f).coerceAtMost(1f), 1f) else 0.75f
            val b = if (hasStoredBox) (face.boxBottom / result.originalHeight).coerceIn((t + 0.05f).coerceAtMost(1f), 1f) else 0.75f
            normLeft = l
            normTop = t
            normRight = r
            normBottom = b
            initialNorm = RectF(l, t, r, b)
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 24.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = "Close",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                val currentImage = decoded
                if (loadFailed) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(220.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerLow),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Photo unavailable",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else if (currentImage == null) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(220.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(strokeWidth = 2.dp)
                    }
                } else {
                    val aspect = (currentImage.originalWidth / currentImage.originalHeight).coerceIn(0.55f, 1.85f)
                    var boxCanvasSize by remember { mutableStateOf(IntSize.Zero) }
                    val imageBitmap = remember(currentImage.bitmap) { currentImage.bitmap.asImageBitmap() }
                    val strokeColor = MaterialTheme.colorScheme.inverseSurface

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 280.dp)
                            .aspectRatio(aspect, matchHeightConstraintsFirst = true)
                            .align(Alignment.CenterHorizontally)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color.Black)
                            .onSizeChanged { boxCanvasSize = it }
                            .pointerInput(currentImage) {
                                detectDragGestures { change, dragAmount ->
                                    change.consume()
                                    val w = boxCanvasSize.width.toFloat().coerceAtLeast(1f)
                                    val h = boxCanvasSize.height.toFloat().coerceAtLeast(1f)
                                    val dx = dragAmount.x / w
                                    val dy = dragAmount.y / h
                                    val boxW = (normRight - normLeft).coerceAtLeast(0.05f)
                                    val boxH = (normBottom - normTop).coerceAtLeast(0.05f)
                                    val newL = (normLeft + dx).coerceIn(0f, 1f - boxW)
                                    val newT = (normTop + dy).coerceIn(0f, 1f - boxH)
                                    normLeft = newL
                                    normRight = newL + boxW
                                    normTop = newT
                                    normBottom = newT + boxH
                                }
                            }
                    ) {
                        Image(
                            bitmap = imageBitmap,
                            contentDescription = "Photo",
                            contentScale = ContentScale.FillBounds,
                            modifier = Modifier.fillMaxSize()
                        )
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val leftPx = normLeft * size.width
                            val topPx = normTop * size.height
                            val rightPx = normRight * size.width
                            val bottomPx = normBottom * size.height
                            val rectW = (rightPx - leftPx).coerceAtLeast(4f)
                            val rectH = (bottomPx - topPx).coerceAtLeast(4f)

                            val scrim = Color.Black.copy(alpha = 0.45f)
                            drawRect(scrim, topLeft = Offset.Zero, size = Size(size.width, topPx))
                            drawRect(scrim, topLeft = Offset(0f, bottomPx), size = Size(size.width, size.height - bottomPx))
                            drawRect(scrim, topLeft = Offset(0f, topPx), size = Size(leftPx, rectH))
                            drawRect(scrim, topLeft = Offset(rightPx, topPx), size = Size(size.width - rightPx, rectH))

                            drawRect(
                                color = strokeColor,
                                topLeft = Offset(leftPx, topPx),
                                size = Size(rectW, rectH),
                                style = Stroke(width = 2.dp.toPx())
                            )
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        BoundingBoxEdgeSlider(
                            label = "L",
                            value = normLeft,
                            range = 0f..(normRight - 0.05f).coerceAtLeast(0.01f),
                            onValueChange = { normLeft = it }
                        )
                        BoundingBoxEdgeSlider(
                            label = "R",
                            value = normRight,
                            range = (normLeft + 0.05f).coerceAtMost(0.99f)..1f,
                            onValueChange = { normRight = it }
                        )
                        BoundingBoxEdgeSlider(
                            label = "T",
                            value = normTop,
                            range = 0f..(normBottom - 0.05f).coerceAtLeast(0.01f),
                            onValueChange = { normTop = it }
                        )
                        BoundingBoxEdgeSlider(
                            label = "B",
                            value = normBottom,
                            range = (normTop + 0.05f).coerceAtMost(0.99f)..1f,
                            onValueChange = { normBottom = it }
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        enabled = decoded != null,
                        onClick = {
                            normLeft = initialNorm.left
                            normTop = initialNorm.top
                            normRight = initialNorm.right
                            normBottom = initialNorm.bottom
                        }
                    ) {
                        Text("Reset")
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onDismiss) {
                        Text("Cancel")
                    }
                    Button(
                        enabled = decoded != null,
                        shape = CircleShape,
                        onClick = {
                            val img = decoded ?: return@Button
                            onSave(
                                normLeft * img.originalWidth,
                                normTop * img.originalHeight,
                                normRight * img.originalWidth,
                                normBottom * img.originalHeight
                            )
                        }
                    ) {
                        Text(confirmLabel)
                    }
                }
            }
        }
    }
}

@Composable
private fun BoundingBoxEdgeSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(20.dp)
        )
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onValueChange,
            valueRange = range,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = "${(value * 100f).roundToInt()}%",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(34.dp),
            textAlign = TextAlign.End
        )
    }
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

internal data class ViewerOverlayFace(
    val face: StoredFace,
    val personId: String?,
    val displayName: String,
    val isNamed: Boolean
)

/**
 * Interactive face bounding-box overlay for the photo viewer.
 * Draws subtle monochrome frames and tappable name pills aligned to the photo's fitted bounds.
 */
@Composable
internal fun ViewerFaceBoxesOverlay(
    faces: List<ViewerOverlayFace>,
    imageWidth: Int,
    imageHeight: Int,
    onTapFace: (ViewerOverlayFace) -> Unit,
    modifier: Modifier = Modifier
) {
    if (faces.isEmpty() || imageWidth <= 0 || imageHeight <= 0) return

    var containerSize by remember { mutableStateOf(IntSize.Zero) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { containerSize = it }
    ) {
        if (containerSize.width > 0 && containerSize.height > 0) {
            val cw = containerSize.width.toFloat()
            val ch = containerSize.height.toFloat()
            val iw = imageWidth.toFloat()
            val ih = imageHeight.toFloat()
            val scale = minOf(cw / iw, ch / ih)
            val displayW = iw * scale
            val displayH = ih * scale
            val offsetX = (cw - displayW) / 2f
            val offsetY = (ch - displayH) / 2f

            Canvas(modifier = Modifier.fillMaxSize()) {
                for (entry in faces) {
                    val f = entry.face
                    if (f.boxRight <= f.boxLeft || f.boxBottom <= f.boxTop) continue
                    val left = offsetX + f.boxLeft * scale
                    val top = offsetY + f.boxTop * scale
                    val width = (f.boxRight - f.boxLeft) * scale
                    val height = (f.boxBottom - f.boxTop) * scale
                    drawRoundRect(
                        color = Color.White.copy(alpha = 0.85f),
                        topLeft = Offset(left, top),
                        size = Size(width, height),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(10.dp.toPx(), 10.dp.toPx()),
                        style = Stroke(width = 1.75.dp.toPx())
                    )
                }
            }

            faces.forEach { entry ->
                val f = entry.face
                if (f.boxRight > f.boxLeft && f.boxBottom > f.boxTop) {
                    val leftPx = (offsetX + f.boxLeft * scale).roundToInt().coerceIn(0, (containerSize.width - 40).coerceAtLeast(0))
                    val bottomPx = (offsetY + f.boxBottom * scale).roundToInt().coerceIn(0, (containerSize.height - 32).coerceAtLeast(0))
                    Surface(
                        shape = CircleShape,
                        color = Color.Black.copy(alpha = 0.72f),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.35f)),
                        modifier = Modifier
                            .offset { IntOffset(leftPx, (bottomPx + 6).coerceAtMost((containerSize.height - 32).coerceAtLeast(0))) }
                            .clip(CircleShape)
                            .clickable { onTapFace(entry) }
                    ) {
                        Text(
                            text = if (entry.isNamed) entry.displayName else "Tag",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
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
