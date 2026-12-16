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
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * 1. Dedicated Unknown Faces management view matching Emre Gallery's monochrome minimalism.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun UnknownFacesCollectionView(
    modifier: Modifier = Modifier,
    unknownFaces: List<StoredFace>,
    isLoading: Boolean = false,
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
    rejectedPersonIdsByFace: Map<FaceKey, Set<String>> = emptyMap(),
    onRejectGroupSuggestion: (List<FaceKey>, String) -> Unit = { _, _ -> },
    onLoadEmbeddings: suspend (List<FaceKey>) -> Map<FaceKey, FloatArray> = { emptyMap() },
    onLoadAllFacesWithEmbeddings: suspend () -> List<StoredFace> = { unknownFaces },
    showHeader: Boolean = true,
    bottomContentPadding: Dp = 16.dp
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

    val unknownGridState = rememberLazyGridState()

    // Viewport-only lazy identity suggestions so opening Unknown never blocks on scoring thousands of faces.
    val suggestionsByFaceKey = remember(engineId, namedPrototypes) {
        mutableStateMapOf<FaceKey, List<IdentitySuggestion>>()
    }

    LaunchedEffect(unknownGridState, filteredFaces, namedPrototypes, groupDuplicates) {
        if (groupDuplicates || namedPrototypes.isEmpty() || filteredFaces.isEmpty()) return@LaunchedEffect
        snapshotFlow {
            val visible = unknownGridState.layoutInfo.visibleItemsInfo
            if (visible.isEmpty()) 0..minOf(23, filteredFaces.lastIndex)
            else {
                val first = (visible.first().index - 6).coerceAtLeast(0)
                val last = (visible.last().index + 12).coerceAtMost(filteredFaces.lastIndex)
                first..last
            }
        }
            .distinctUntilChanged()
            .collect { range ->
                val toScore = ArrayList<StoredFace>()
                for (i in range) {
                    if (i !in filteredFaces.indices) continue
                    val face = filteredFaces[i]
                    if (face.toFaceKey() !in suggestionsByFaceKey) {
                        toScore.add(face)
                    }
                }
                if (toScore.isEmpty()) return@collect

                val missingKeys = toScore.filter { it.embedding.isEmpty() }.map { it.toFaceKey() }
                val fetchedEmbeddings = if (missingKeys.isNotEmpty()) {
                    onLoadEmbeddings(missingKeys)
                } else {
                    emptyMap()
                }
                val computed = withContext(Dispatchers.Default) {
                    toScore.associate { face ->
                        val key = face.toFaceKey()
                        val emb = if (face.embedding.isNotEmpty()) face.embedding else fetchedEmbeddings[key]
                        val scored = if (emb != null && emb.isNotEmpty()) {
                            UnknownFacesEngine.suggestIdentitiesForFace(
                                face = if (face.embedding.isNotEmpty()) face else face.copy(embedding = emb),
                                namedPrototypes = namedPrototypes,
                                maxSuggestions = 2
                            )
                        } else {
                            emptyList()
                        }
                        key to scored
                    }
                }
                suggestionsByFaceKey.putAll(computed)
            }
    }

    // On-demand full embedding cache for "Group similar" and "Ambiguous" actions only.
    var facesWithEmbeddings by remember(engineId, unknownFaces) {
        mutableStateOf<List<StoredFace>?>(
            if (unknownFaces.isNotEmpty() && unknownFaces.all { it.embedding.isNotEmpty() }) unknownFaces else null
        )
    }
    var isGroupingDuplicates by remember { mutableStateOf(false) }
    var duplicateGroups by remember { mutableStateOf<List<UnknownFaceGroup>>(emptyList()) }

    LaunchedEffect(groupDuplicates, filteredFaces, namedPrototypes, facesWithEmbeddings) {
        if (!groupDuplicates || filteredFaces.isEmpty()) {
            duplicateGroups = emptyList()
            isGroupingDuplicates = false
            return@LaunchedEffect
        }
        isGroupingDuplicates = true
        try {
            val allWithEmb = facesWithEmbeddings ?: onLoadAllFacesWithEmbeddings().also { facesWithEmbeddings = it }
            val filteredWithEmb = UnknownFacesEngine.filterUnknownFaces(
                faces = allWithEmb,
                qualityFilter = qualityFilter,
                confidenceFilter = confidenceFilter
            )
            duplicateGroups = withContext(Dispatchers.Default) {
                UnknownFacesEngine.groupDuplicateUnknownFaces(
                    faces = filteredWithEmb,
                    namedPrototypes = namedPrototypes
                )
            }
        } finally {
            isGroupingDuplicates = false
        }
    }

    var ambiguousMatches by remember(engineId, unknownFaces, namedPrototypes) {
        mutableStateOf<List<AmbiguousFaceMatch>>(emptyList())
    }
    var isLoadingAmbiguous by remember { mutableStateOf(false) }

    LaunchedEffect(showAmbiguousSheet, unknownFaces, namedPrototypes) {
        if (!showAmbiguousSheet || unknownFaces.isEmpty() || namedPrototypes.size < 2) return@LaunchedEffect
        isLoadingAmbiguous = true
        try {
            val allWithEmb = facesWithEmbeddings ?: onLoadAllFacesWithEmbeddings().also { facesWithEmbeddings = it }
            ambiguousMatches = withContext(Dispatchers.Default) {
                UnknownFacesEngine.findAmbiguousIdentityMatches(
                    unknownFaces = allWithEmb,
                    namedPrototypes = namedPrototypes
                )
            }
        } finally {
            isLoadingAmbiguous = false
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

    Column(modifier = modifier.fillMaxSize()) {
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
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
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

                if (namedPrototypes.size >= 2) {
                    item(key = "uf_ambiguous") {
                        PeopleMinimalPill(
                            label = if (ambiguousMatches.isNotEmpty()) "Ambiguous · ${ambiguousMatches.size}" else "Ambiguous",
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

        if (isLoading && unknownFaces.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(bottom = bottomContentPadding),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.5.dp)
            }
        } else if (unknownFaces.isEmpty()) {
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
                    .fillMaxWidth()
                    .padding(bottom = bottomContentPadding),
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
        } else if (groupDuplicates && isGroupingDuplicates && duplicateGroups.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(bottom = bottomContentPadding),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.5.dp)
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
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = bottomContentPadding),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(duplicateGroups, key = { it.id }) { group ->
                    val groupKeys = group.faces.map { it.toFaceKey() }
                    // A candidate is hidden for this group only after it has been rejected
                    // for every face represented by the group.
                    val groupSuggestions = group.suggestions.filterNot { candidate ->
                        group.faces.isNotEmpty() && group.faces.all { face ->
                            candidate.personId in rejectedPersonIdsByFace[face.toFaceKey()].orEmpty()
                        }
                    }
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
                                    text = "${group.size} faces · Q$qPct · C$cPct",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = if (groupSuggestions.isEmpty()) "No candidates" else "${groupSuggestions.size} matches",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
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

                            if (groupSuggestions.isNotEmpty()) {
                                Text(
                                    text = "Suggested people",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    items(groupSuggestions, key = { it.personId }) { suggestion ->
                                        val targetPerson = peopleById[suggestion.personId]
                                        val displayName = targetPerson?.takeIf { it.isNamed }?.displayName
                                            ?: suggestion.displayName
                                        Surface(
                                            shape = RoundedCornerShape(12.dp),
                                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                            modifier = Modifier.width(176.dp)
                                        ) {
                                            Column(
                                                modifier = Modifier.padding(9.dp),
                                                verticalArrangement = Arrangement.spacedBy(7.dp)
                                            ) {
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                                                ) {
                                                    if (targetPerson != null) {
                                                        PersonAvatar(person = targetPerson, size = 42.dp)
                                                    } else {
                                                        Surface(
                                                            modifier = Modifier.size(42.dp),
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
                                                    Column(
                                                        modifier = Modifier.weight(1f),
                                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                                    ) {
                                                        Text(
                                                            text = displayName,
                                                            style = MaterialTheme.typography.labelLarge,
                                                            fontWeight = FontWeight.SemiBold,
                                                            color = MaterialTheme.colorScheme.onSurface,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                        Text(
                                                            text = "${suggestion.similarityPercent}% match",
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                                        )
                                                    }
                                                }
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                ) {
                                                    OutlinedButton(
                                                        onClick = { onRejectGroupSuggestion(groupKeys, suggestion.personId) },
                                                        shape = CircleShape,
                                                        modifier = Modifier.weight(1f).height(34.dp),
                                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                                                    ) {
                                                        Text("No", style = MaterialTheme.typography.labelMedium, maxLines = 1)
                                                    }
                                                    Button(
                                                        onClick = { onQuickAssignFaces(groupKeys, suggestion.personId) },
                                                        shape = CircleShape,
                                                        modifier = Modifier.weight(1f).height(34.dp),
                                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                                                    ) {
                                                        Text("Assign", style = MaterialTheme.typography.labelMedium, maxLines = 1)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            } else {
                                Text(
                                    text = if (group.suggestions.isNotEmpty()) {
                                        "All suggested matches were rejected. Choose another person or create a new one."
                                    } else {
                                        "No named person passed the similarity threshold."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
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
                                OutlinedButton(
                                    onClick = { onBulkCreatePerson(groupKeys) },
                                    shape = CircleShape,
                                    modifier = Modifier.weight(1f).height(40.dp)
                                ) {
                                    Text("New person", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                                }
                                Button(
                                    onClick = { onBulkAssignFaces(groupKeys) },
                                    shape = CircleShape,
                                    modifier = Modifier.weight(1f).height(40.dp)
                                ) {
                                    Text("Other", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }
            HomeFastScrollbar(
                listState = unknownGroupListState,
                topContentPadding = 8.dp,
                bottomContentPadding = bottomContentPadding,
                thumbColor = MaterialTheme.colorScheme.primary
            )
            CollectionBackToTopButton(
                visible = showUnknownGroupBackToTop,
                onClick = { unknownGroupScope.launch { unknownGroupListState.animateScrollToItem(0) } },
                bottomPadding = bottomContentPadding
            )
            }
        } else {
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
            val gridBottomPadding = if (selectionMode && selectedKeys.isNotEmpty()) 12.dp else bottomContentPadding
            LazyVerticalGrid(
                state = unknownGridState,
                columns = GridCells.Fixed(3),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = gridBottomPadding),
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
                bottomPadding = gridBottomPadding
            )
            }
        }

        if (selectionMode && selectedKeys.isNotEmpty()) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                tonalElevation = 4.dp,
                shadowElevation = 6.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = bottomContentPadding)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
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
            isLoading = isLoadingAmbiguous,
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
