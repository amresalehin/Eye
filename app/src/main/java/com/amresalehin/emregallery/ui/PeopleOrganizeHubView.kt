package com.amresalehin.emregallery.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.MergeType
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.amresalehin.emregallery.face.DuplicatePersonSuggestion
import com.amresalehin.emregallery.face.NamedPersonPrototype
import com.amresalehin.emregallery.face.PersonSummary
import com.amresalehin.emregallery.face.ReviewSuggestion
import com.amresalehin.emregallery.face.StoredFace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal enum class PeopleOrganizeTab {
    FACE,
    REVIEW
}

/**
 * Unified 2-tab DigiKam-style face management hub:
 * - **Face**: individual unknown-face triage (grid, filters, bulk assign, edit box, dismiss)
 * - **Review**: suggested people to merge, borderline AI matches to confirm, and unknown faces
 *   grouped by visual similarity with one-tap identity suggestions
 */
@Composable
internal fun PeopleOrganizeHubView(
    activeTab: PeopleOrganizeTab,
    onSelectTab: (PeopleOrganizeTab) -> Unit,
    unknownFaces: List<StoredFace>,
    unknownFaceCount: Int,
    namedPrototypes: List<NamedPersonPrototype>,
    pendingSuggestions: List<ReviewSuggestion>,
    duplicateSuggestions: List<DuplicatePersonSuggestion>,
    allPeople: List<PersonSummary>,
    peopleById: Map<String, PersonSummary>,
    engineId: String,
    onBack: () -> Unit,
    onOpenManualMerge: () -> Unit,
    onAssignSingleFace: (StoredFace) -> Unit,
    onQuickAssignFaces: (List<FaceKey>, String) -> Unit,
    onBulkAssignFaces: (List<FaceKey>) -> Unit,
    onBulkCreatePerson: (List<FaceKey>) -> Unit,
    onDismissFaces: (List<FaceKey>) -> Unit,
    onEditFaceBox: (StoredFace) -> Unit,
    onAcceptSuggestions: (List<ReviewSuggestion>) -> Unit,
    onRejectSuggestions: (List<ReviewSuggestion>) -> Unit,
    onAssignOtherSuggestions: (List<ReviewSuggestion>) -> Unit,
    onMergeDuplicatePair: (sourceId: String, targetId: String) -> Unit,
    onDismissDuplicatePair: (personAId: String, personBId: String) -> Unit
) {
    val displayUnknownCount = if (unknownFaces.isNotEmpty()) unknownFaces.size else unknownFaceCount

    val similarityGroups by produceState<List<UnknownFaceGroup>>(
        initialValue = emptyList(),
        key1 = unknownFaces,
        key2 = namedPrototypes
    ) {
        value = if (unknownFaces.isEmpty()) {
            emptyList()
        } else {
            withContext(Dispatchers.Default) {
                UnknownFacesEngine.groupDuplicateUnknownFaces(
                    faces = unknownFaces,
                    namedPrototypes = namedPrototypes
                ).sortedWith(
                    compareByDescending<UnknownFaceGroup> { it.size > 1 }
                        .thenByDescending { it.suggestions.isNotEmpty() }
                        .thenByDescending { it.size }
                        .thenByDescending { it.averageQuality }
                )
            }
        }
    }

    val reviewActionableGroups = remember(similarityGroups) {
        similarityGroups.filter { it.size > 1 || it.suggestions.isNotEmpty() }
    }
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
    val reviewBadgeCount = duplicateSuggestions.size + pendingSuggestions.size + reviewActionableGroups.size

    Column(modifier = Modifier.fillMaxSize()) {
        PeopleFloatingTopBar(
            title = "Manage",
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
                .padding(bottom = 8.dp),
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            item(key = "tab_face") {
                PeopleMinimalPill(
                    label = if (displayUnknownCount > 0) "Face · $displayUnknownCount" else "Face",
                    selected = activeTab == PeopleOrganizeTab.FACE,
                    leadingIcon = Icons.Default.Face,
                    onClick = { onSelectTab(PeopleOrganizeTab.FACE) }
                )
            }
            item(key = "tab_review") {
                PeopleMinimalPill(
                    label = if (reviewBadgeCount > 0) "Review · $reviewBadgeCount" else "Review",
                    selected = activeTab == PeopleOrganizeTab.REVIEW,
                    leadingIcon = Icons.Default.AutoAwesome,
                    onClick = { onSelectTab(PeopleOrganizeTab.REVIEW) }
                )
            }
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            when (activeTab) {
                PeopleOrganizeTab.FACE -> {
                    UnknownFacesCollectionView(
                        unknownFaces = unknownFaces,
                        namedPrototypes = namedPrototypes,
                        peopleById = peopleById,
                        engineId = engineId,
                        onBack = onBack,
                        onAssignSingleFace = onAssignSingleFace,
                        onQuickAssignFaces = onQuickAssignFaces,
                        onBulkAssignFaces = onBulkAssignFaces,
                        onBulkCreatePerson = onBulkCreatePerson,
                        onDismissFaces = onDismissFaces,
                        onEditFaceBox = onEditFaceBox,
                        showHeader = false
                    )
                }

                PeopleOrganizeTab.REVIEW -> {
                    DigiKamReviewTabView(
                        duplicateSuggestions = duplicateSuggestions,
                        reviewSuggestionGroups = reviewSuggestionGroups,
                        similarityGroups = reviewActionableGroups,
                        peopleById = peopleById,
                        engineId = engineId,
                        onMergeDuplicatePair = onMergeDuplicatePair,
                        onDismissDuplicatePair = onDismissDuplicatePair,
                        onAcceptSuggestions = onAcceptSuggestions,
                        onRejectSuggestions = onRejectSuggestions,
                        onAssignOtherSuggestions = onAssignOtherSuggestions,
                        onAssignSingleFace = onAssignSingleFace,
                        onQuickAssignFaces = onQuickAssignFaces,
                        onBulkAssignFaces = onBulkAssignFaces,
                        onBulkCreatePerson = onBulkCreatePerson,
                        onDismissFaces = onDismissFaces
                    )
                }
            }
        }
    }
}

@Composable
private fun DigiKamReviewTabView(
    duplicateSuggestions: List<DuplicatePersonSuggestion>,
    reviewSuggestionGroups: List<ReviewSuggestionGroup>,
    similarityGroups: List<UnknownFaceGroup>,
    peopleById: Map<String, PersonSummary>,
    engineId: String,
    onMergeDuplicatePair: (sourceId: String, targetId: String) -> Unit,
    onDismissDuplicatePair: (personAId: String, personBId: String) -> Unit,
    onAcceptSuggestions: (List<ReviewSuggestion>) -> Unit,
    onRejectSuggestions: (List<ReviewSuggestion>) -> Unit,
    onAssignOtherSuggestions: (List<ReviewSuggestion>) -> Unit,
    onAssignSingleFace: (StoredFace) -> Unit,
    onQuickAssignFaces: (List<FaceKey>, String) -> Unit,
    onBulkAssignFaces: (List<FaceKey>) -> Unit,
    onBulkCreatePerson: (List<FaceKey>) -> Unit,
    onDismissFaces: (List<FaceKey>) -> Unit
) {
    val duplicatePairs = remember(duplicateSuggestions, peopleById) {
        duplicateSuggestions.mapNotNull { sug ->
            val a = peopleById[sug.personAId] ?: return@mapNotNull null
            val b = peopleById[sug.personBId] ?: return@mapNotNull null
            Triple(sug, a, b)
        }
    }

    if (duplicatePairs.isEmpty() && reviewSuggestionGroups.isEmpty() && similarityGroups.isEmpty()) {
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
                    text = "Nothing to review",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. Suggested people to merge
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

        // 2. Suggested matches, clustered by target identity and face similarity.
        if (reviewSuggestionGroups.isNotEmpty()) {
            item(key = "review_confirm_header") {
                Text(
                    text = "Suggested identity matches · ${reviewSuggestionGroups.size} groups",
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
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().clickable { expanded = !expanded },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            if (targetPerson != null) {
                                PersonAvatar(person = targetPerson, size = 52.dp)
                            } else {
                                Surface(
                                    modifier = Modifier.size(52.dp),
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.secondaryContainer
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(Icons.Default.Person, contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSecondaryContainer)
                                    }
                                }
                            }
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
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
                                    text = "${group.suggestions.size} similar candidate ${if (group.suggestions.size == 1) "face" else "faces"}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = "Best match ${group.bestSimilarityPercent}% · Average ${group.averageSimilarityPercent}%",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            IconButton(onClick = { expanded = !expanded }, modifier = Modifier.size(36.dp)) {
                                Icon(
                                    imageVector = if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                                    contentDescription = if (expanded) "Collapse group" else "Expand group"
                                )
                            }
                        }

                        if (expanded) {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(group.suggestions, key = { it.id }) { suggestion ->
                                    val isSelected = suggestion.id in selectedIds
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = if (isSelected) MaterialTheme.colorScheme.primaryContainer
                                            else MaterialTheme.colorScheme.surfaceContainerHigh,
                                        border = BorderStroke(
                                            if (isSelected) 2.dp else 1.dp,
                                            if (isSelected) MaterialTheme.colorScheme.primary
                                            else MaterialTheme.colorScheme.outlineVariant
                                        ),
                                        modifier = Modifier.width(96.dp).clickable {
                                            selectedIds = if (isSelected) selectedIds - suggestion.id
                                                else selectedIds + suggestion.id
                                        }
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(7.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Box(contentAlignment = Alignment.TopEnd) {
                                                FaceCropThumbnail(
                                                    mediaUri = suggestion.mediaUri,
                                                    faceIndex = suggestion.faceIndex,
                                                    engineId = engineId,
                                                    size = 68.dp,
                                                    shape = RoundedCornerShape(10.dp)
                                                )
                                                if (isSelected) {
                                                    Icon(Icons.Default.CheckCircle, contentDescription = "Selected",
                                                        tint = MaterialTheme.colorScheme.primary,
                                                        modifier = Modifier.size(22.dp).padding(2.dp))
                                                }
                                            }
                                            Text(
                                                text = "${((1f - suggestion.distance).coerceIn(0f, 1f) * 100f).toInt()}%",
                                                style = MaterialTheme.typography.labelLarge,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                            Text(
                                                text = "Quality ${(suggestion.quality.coerceIn(0f, 1f) * 100f).toInt()}%",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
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

                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                OutlinedButton(
                                    enabled = selectedSuggestions.isNotEmpty(),
                                    onClick = { onRejectSuggestions(selectedSuggestions); selectedIds = emptySet() },
                                    shape = CircleShape,
                                    modifier = Modifier.weight(1f).height(38.dp)
                                ) { Text("No", maxLines = 1) }
                                OutlinedButton(
                                    enabled = selectedSuggestions.isNotEmpty(),
                                    onClick = { onAssignOtherSuggestions(selectedSuggestions) },
                                    shape = CircleShape,
                                    modifier = Modifier.weight(1f).height(38.dp)
                                ) { Text("Other", maxLines = 1) }
                                Button(
                                    enabled = selectedSuggestions.isNotEmpty(),
                                    onClick = { onAcceptSuggestions(selectedSuggestions); selectedIds = emptySet() },
                                    shape = CircleShape,
                                    modifier = Modifier.weight(1f).height(38.dp)
                                ) { Text("Yes", maxLines = 1) }
                            }
                        }
                    }
                }
            }
        }

        // 3. Unknown faces grouped by similarity (DigiKam style)
        if (similarityGroups.isNotEmpty()) {
            item(key = "review_similar_header") {
                Text(
                    text = "Similar unknown faces · ${similarityGroups.size} groups",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(top = if (duplicatePairs.isNotEmpty() || reviewSuggestionGroups.isNotEmpty()) 4.dp else 0.dp)
                )
            }

            items(similarityGroups, key = { "sim_group_${it.id}" }) { group ->
                val groupKeys = remember(group.faces) { group.faces.map { it.toFaceKey() } }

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
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = if (group.size == 1) "1 face" else "${group.size} similar faces",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            IconButton(
                                onClick = { onDismissFaces(groupKeys) },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Delete,
                                    contentDescription = "Dismiss group",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }

                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(group.faces, key = { "${it.mediaUri}_${it.faceIndex}" }) { face ->
                                FaceCropThumbnail(
                                    mediaUri = face.mediaUri,
                                    faceIndex = face.faceIndex,
                                    engineId = engineId,
                                    bounds = face.toBoundsRect(),
                                    size = 68.dp,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable { onAssignSingleFace(face) }
                                )
                            }
                        }

                        if (group.suggestions.isNotEmpty()) {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(group.suggestions, key = { "sug_${group.id}_${it.personId}" }) { suggestion ->
                                    PeopleMinimalPill(
                                        label = "${suggestion.displayName} · ${suggestion.similarityPercent}%",
                                        selected = true,
                                        leadingIcon = Icons.Default.Check,
                                        onClick = { onQuickAssignFaces(groupKeys, suggestion.personId) }
                                    )
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = { onBulkCreatePerson(groupKeys) },
                                shape = CircleShape,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(38.dp)
                            ) {
                                Text("New person", maxLines = 1)
                            }
                            Button(
                                onClick = { onBulkAssignFaces(groupKeys) },
                                shape = CircleShape,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(38.dp)
                            ) {
                                Icon(Icons.Default.PersonAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Assign", maxLines = 1)
                            }
                        }
                    }
                }
            }
        }
    }
}
