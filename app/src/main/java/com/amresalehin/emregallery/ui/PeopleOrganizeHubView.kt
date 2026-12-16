package com.amresalehin.emregallery.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MergeType
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.amresalehin.emregallery.face.DuplicatePersonSuggestion
import com.amresalehin.emregallery.face.NamedPersonPrototype
import com.amresalehin.emregallery.face.PersonSummary
import com.amresalehin.emregallery.face.ReviewSuggestion
import com.amresalehin.emregallery.face.StoredFace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class ReviewSegment(val label: String) {
    SUGGESTIONS("Suggestions"),
    UNKNOWN("Unknown")
}

/**
 * Dedicated Review tab for People Management.
 * Unifies suggested merges, borderline identity matches, and unknown faces
 * with a minimal monochrome segment switcher and zero nested scrolling.
 */
@Composable
internal fun PeopleReviewView(
    pendingSuggestions: List<ReviewSuggestion>,
    duplicateSuggestions: List<DuplicatePersonSuggestion>,
    unknownFaces: List<StoredFace>,
    unknownFaceCount: Int = unknownFaces.size,
    namedPrototypes: List<NamedPersonPrototype>,
    rejectedPersonIdsByFace: Map<FaceKey, Set<String>>,
    allPeople: List<PersonSummary>,
    peopleById: Map<String, PersonSummary>,
    engineId: String,
    onBack: () -> Unit,
    onOpenManualMerge: () -> Unit,
    onAcceptSuggestions: (List<ReviewSuggestion>) -> Unit,
    onRejectSuggestions: (List<ReviewSuggestion>) -> Unit,
    onAssignOtherSuggestions: (List<ReviewSuggestion>) -> Unit,
    onMergeDuplicatePair: (sourceId: String, targetId: String) -> Unit,
    onDismissDuplicatePair: (personAId: String, personBId: String) -> Unit,
    onAssignSingleFace: (StoredFace) -> Unit,
    onQuickAssignFaces: (List<FaceKey>, String) -> Unit,
    onRejectGroupSuggestion: (List<FaceKey>, String) -> Unit,
    onBulkAssignFaces: (List<FaceKey>) -> Unit,
    onBulkCreatePerson: (List<FaceKey>) -> Unit,
    onDismissFaces: (List<FaceKey>) -> Unit,
    onEditFaceBox: (StoredFace) -> Unit,
    onUnknownSegmentActiveChanged: (Boolean) -> Unit = {},
    suggestionsListState: LazyListState = rememberLazyListState(),
    bottomContentPadding: Dp = PEOPLE_FLOATING_BAR_CLEARANCE
) {
    val reviewSuggestionGroups by produceState<List<ReviewSuggestionGroup>>(
        initialValue = emptyList(),
        key1 = pendingSuggestions
    ) {
        value = if (pendingSuggestions.isEmpty()) emptyList() else {
            withContext(Dispatchers.Default) {
                UnknownFacesEngine.groupReviewSuggestions(pendingSuggestions)
            }
        }
    }

    val duplicatePairs = remember(duplicateSuggestions, peopleById) {
        duplicateSuggestions.mapNotNull { sug ->
            val a = peopleById[sug.personAId] ?: return@mapNotNull null
            val b = peopleById[sug.personBId] ?: return@mapNotNull null
            Triple(sug, a, b)
        }
    }

    val suggestionsCount = duplicatePairs.size + pendingSuggestions.size
    val effectiveUnknownCount = maxOf(unknownFaceCount, unknownFaces.size)
    val totalReviewCount = suggestionsCount + effectiveUnknownCount

    var hasUserPickedSegment by remember(engineId) { mutableStateOf(false) }
    var activeSegment by remember(engineId) {
        mutableStateOf(
            if (suggestionsCount == 0 && effectiveUnknownCount > 0) ReviewSegment.UNKNOWN
            else ReviewSegment.SUGGESTIONS
        )
    }

    LaunchedEffect(suggestionsCount, effectiveUnknownCount, hasUserPickedSegment) {
        if (!hasUserPickedSegment) {
            activeSegment = if (suggestionsCount == 0 && effectiveUnknownCount > 0) {
                ReviewSegment.UNKNOWN
            } else {
                ReviewSegment.SUGGESTIONS
            }
        }
    }

    LaunchedEffect(activeSegment) {
        onUnknownSegmentActiveChanged(activeSegment == ReviewSegment.UNKNOWN)
    }
    DisposableEffect(Unit) {
        onDispose { onUnknownSegmentActiveChanged(false) }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        PeopleFloatingTopBar(
            title = if (totalReviewCount > 0) "Review · $totalReviewCount" else "Review",
            onBack = onBack,
            actions = {
                if (allPeople.size >= 2) {
                    IconButton(
                        onClick = onOpenManualMerge,
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.MergeType,
                            contentDescription = "Merge people",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        )

        LazyRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 6.dp),
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            item(key = "review_seg_suggestions") {
                PeopleMinimalPill(
                    label = if (suggestionsCount > 0) "Suggestions · $suggestionsCount" else "Suggestions",
                    selected = activeSegment == ReviewSegment.SUGGESTIONS,
                    leadingIcon = Icons.Default.AutoAwesome,
                    onClick = {
                        hasUserPickedSegment = true
                        activeSegment = ReviewSegment.SUGGESTIONS
                    }
                )
            }
            item(key = "review_seg_unknown") {
                PeopleMinimalPill(
                    label = if (effectiveUnknownCount > 0) "Unknown · $effectiveUnknownCount" else "Unknown",
                    selected = activeSegment == ReviewSegment.UNKNOWN,
                    leadingIcon = Icons.Default.Face,
                    onClick = {
                        hasUserPickedSegment = true
                        activeSegment = ReviewSegment.UNKNOWN
                    }
                )
            }
        }

        when (activeSegment) {
            ReviewSegment.SUGGESTIONS -> {
                PeopleSuggestionsReviewList(
                    duplicatePairs = duplicatePairs,
                    reviewSuggestionGroups = reviewSuggestionGroups,
                    peopleById = peopleById,
                    engineId = engineId,
                    listState = suggestionsListState,
                    bottomContentPadding = bottomContentPadding,
                    onMergeDuplicatePair = onMergeDuplicatePair,
                    onDismissDuplicatePair = onDismissDuplicatePair,
                    onAcceptSuggestions = onAcceptSuggestions,
                    onRejectSuggestions = onRejectSuggestions,
                    onAssignOtherSuggestions = onAssignOtherSuggestions,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                )
            }

            ReviewSegment.UNKNOWN -> {
                UnknownFacesCollectionView(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    unknownFaces = unknownFaces,
                    namedPrototypes = namedPrototypes,
                    peopleById = peopleById,
                    engineId = engineId,
                    rejectedPersonIdsByFace = rejectedPersonIdsByFace,
                    onRejectGroupSuggestion = onRejectGroupSuggestion,
                    onBack = onBack,
                    onAssignSingleFace = onAssignSingleFace,
                    onQuickAssignFaces = onQuickAssignFaces,
                    onBulkAssignFaces = onBulkAssignFaces,
                    onBulkCreatePerson = onBulkCreatePerson,
                    onDismissFaces = onDismissFaces,
                    onEditFaceBox = onEditFaceBox,
                    showHeader = false,
                    bottomContentPadding = bottomContentPadding
                )
            }
        }
    }
}

@Composable
private fun PeopleSuggestionsReviewList(
    duplicatePairs: List<Triple<DuplicatePersonSuggestion, PersonSummary, PersonSummary>>,
    reviewSuggestionGroups: List<ReviewSuggestionGroup>,
    peopleById: Map<String, PersonSummary>,
    engineId: String,
    listState: LazyListState,
    bottomContentPadding: Dp,
    onMergeDuplicatePair: (sourceId: String, targetId: String) -> Unit,
    onDismissDuplicatePair: (personAId: String, personBId: String) -> Unit,
    onAcceptSuggestions: (List<ReviewSuggestion>) -> Unit,
    onRejectSuggestions: (List<ReviewSuggestion>) -> Unit,
    onAssignOtherSuggestions: (List<ReviewSuggestion>) -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val showBackToTop by remember(listState) {
        derivedStateOf {
            listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0
        }
    }

    if (duplicatePairs.isEmpty() && reviewSuggestionGroups.isEmpty()) {
        Box(
            modifier = modifier.padding(bottom = bottomContentPadding),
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
                    text = "Nothing to review",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        return
    }

    Box(modifier = modifier) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 6.dp,
                bottom = bottomContentPadding
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (duplicatePairs.isNotEmpty()) {
                item(key = "review_merge_header") {
                    Text(
                        text = "Suggested merges · ${duplicatePairs.size}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }

                items(duplicatePairs, key = { "dup_${it.first.personAId}_${it.first.personBId}" }) { (sug, personA, personB) ->
                    val target = when {
                        personA.isNamed && !personB.isNamed -> personA
                        personB.isNamed && !personA.isNamed -> personB
                        personA.faceCount >= personB.faceCount -> personA
                        else -> personB
                    }
                    val source = if (target.id == personA.id) personB else personA

                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)),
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
                                    PersonAvatar(person = personA, size = 56.dp)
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
                                    PersonAvatar(person = personB, size = 56.dp)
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
                                    onClick = { onDismissDuplicatePair(personA.id, personB.id) },
                                    shape = CircleShape,
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(38.dp)
                                ) {
                                    Text("Not same", maxLines = 1)
                                }
                                Button(
                                    onClick = { onMergeDuplicatePair(source.id, target.id) },
                                    shape = CircleShape,
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(38.dp)
                                ) {
                                    Text("Merge", maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }

            if (reviewSuggestionGroups.isNotEmpty()) {
                item(key = "review_confirm_header") {
                    Text(
                        text = "Identity matches · ${reviewSuggestionGroups.size}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(top = if (duplicatePairs.isNotEmpty()) 4.dp else 0.dp)
                    )
                }

                items(reviewSuggestionGroups, key = { "review_match_${it.id}" }) { group ->
                    val targetPerson = peopleById[group.suggestedPersonId]
                    val groupFaceIds = remember(group.suggestions) { group.suggestions.map { it.id }.toSet() }
                    var selectedIds by remember(group.id, groupFaceIds) { mutableStateOf(emptySet<String>()) }
                    var expanded by remember(group.id) { mutableStateOf(true) }
                    val selectedSuggestions = remember(group.suggestions, selectedIds) {
                        group.suggestions.filter { it.id in selectedIds }
                    }
                    val allSelected = groupFaceIds.isNotEmpty() && selectedIds.containsAll(groupFaceIds)

                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { expanded = !expanded },
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                if (targetPerson != null) {
                                    PersonAvatar(person = targetPerson, size = 48.dp)
                                } else {
                                    Surface(
                                        modifier = Modifier.size(48.dp),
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
                                        text = targetPerson?.takeIf { it.isNamed }?.displayName
                                            ?: group.suggestedPersonName.ifBlank { "Person" },
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${group.suggestions.size} ${if (group.suggestions.size == 1) "face" else "faces"} · ${group.bestSimilarityPercent}%",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                IconButton(onClick = { expanded = !expanded }, modifier = Modifier.size(36.dp)) {
                                    Icon(
                                        imageVector = if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                                        contentDescription = if (expanded) "Collapse" else "Expand"
                                    )
                                }
                            }

                            if (expanded) {
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    items(group.suggestions, key = { it.id }) { suggestion ->
                                        val isSelected = suggestion.id in selectedIds
                                        Surface(
                                            shape = RoundedCornerShape(12.dp),
                                            color = if (isSelected) MaterialTheme.colorScheme.secondaryContainer
                                            else MaterialTheme.colorScheme.surfaceContainerHigh,
                                            border = BorderStroke(
                                                if (isSelected) 1.5.dp else 1.dp,
                                                if (isSelected) MaterialTheme.colorScheme.onSurface
                                                else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
                                            ),
                                            modifier = Modifier
                                                .width(92.dp)
                                                .clickable {
                                                    selectedIds = if (isSelected) selectedIds - suggestion.id
                                                    else selectedIds + suggestion.id
                                                }
                                        ) {
                                            Column(
                                                modifier = Modifier.padding(6.dp),
                                                horizontalAlignment = Alignment.CenterHorizontally,
                                                verticalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                Box(contentAlignment = Alignment.TopEnd) {
                                                    FaceCropThumbnail(
                                                        mediaUri = suggestion.mediaUri,
                                                        faceIndex = suggestion.faceIndex,
                                                        engineId = engineId,
                                                        bounds = suggestion.toBoundsRect(),
                                                        size = 68.dp,
                                                        shape = RoundedCornerShape(10.dp)
                                                    )
                                                    if (isSelected) {
                                                        Icon(
                                                            Icons.Default.CheckCircle,
                                                            contentDescription = "Selected",
                                                            tint = MaterialTheme.colorScheme.onSurface,
                                                            modifier = Modifier
                                                                .size(20.dp)
                                                                .padding(2.dp)
                                                        )
                                                    }
                                                }
                                                Text(
                                                    text = "${((1f - suggestion.distance).coerceIn(0f, 1f) * 100f).toInt()}%",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = MaterialTheme.colorScheme.onSurface
                                                )
                                            }
                                        }
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "${selectedSuggestions.size} of ${group.suggestions.size} selected",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    TextButton(onClick = {
                                        selectedIds = if (allSelected) emptySet() else groupFaceIds
                                    }) {
                                        Text(if (allSelected) "Clear" else "Select all")
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedButton(
                                        enabled = selectedSuggestions.isNotEmpty(),
                                        onClick = { onRejectSuggestions(selectedSuggestions); selectedIds = emptySet() },
                                        shape = CircleShape,
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(38.dp)
                                    ) { Text("No", maxLines = 1) }
                                    OutlinedButton(
                                        enabled = selectedSuggestions.isNotEmpty(),
                                        onClick = { onAssignOtherSuggestions(selectedSuggestions) },
                                        shape = CircleShape,
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(38.dp)
                                    ) { Text("Other", maxLines = 1) }
                                    Button(
                                        enabled = selectedSuggestions.isNotEmpty(),
                                        onClick = { onAcceptSuggestions(selectedSuggestions); selectedIds = emptySet() },
                                        shape = CircleShape,
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(38.dp)
                                    ) { Text("Yes", maxLines = 1) }
                                }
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
            visible = showBackToTop,
            onClick = { scope.launch { listState.animateScrollToItem(0) } },
            bottomPadding = bottomContentPadding
        )
    }
}
