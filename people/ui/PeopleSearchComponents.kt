package com.amresalehin.emregallery.people.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DateRange
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.amresalehin.emregallery.people.data.PersonMediaIndex
import com.amresalehin.emregallery.people.data.PersonSummary
import com.amresalehin.emregallery.core.media.destinationTopBarEntrance
import com.amresalehin.emregallery.core.ui.EmreMicIcon
import com.amresalehin.emregallery.core.ui.rememberVoiceInputController
import com.amresalehin.emregallery.gallery.home.rememberGalleryFlingBehavior
import com.amresalehin.emregallery.navigation.LocalViewerCoordinatedProgress

/**
 * Shared minimal floating capsule top bar matching FavouritesScreen / BinScreen.
 */
@Composable
internal fun PeopleFloatingTopBar(
    title: String,
    onBack: () -> Unit,
    leadingIcon: ImageVector = Icons.Outlined.ArrowBack,
    leadingContentDescription: String = "Back",
    actions: @Composable RowScope.() -> Unit = {},
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 4.dp,
            shadowElevation = 8.dp,
            border = BorderStroke(
                1.dp,
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .destinationTopBarEntrance(LocalViewerCoordinatedProgress.current)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.size(40.dp)
                ) {
                    Icon(
                        imageVector = leadingIcon,
                        contentDescription = leadingContentDescription,
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 4.dp)
                )
                actions()
            }
        }
    }
}

/**
 * Compact monochrome capsule search input used inside modal sheets.
 */
@Composable
internal fun PeopleSheetSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    leadingIcon: ImageVector = Icons.Outlined.Search,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
        modifier = modifier
            .fillMaxWidth()
            .height(44.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.CenterStart
            ) {
                if (value.isEmpty()) {
                    Text(
                        text = placeholder,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        color = MaterialTheme.colorScheme.onSurface
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = {}),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            val peopleVoice = rememberVoiceInputController(
                onPartialResult = { partial -> onValueChange(partial) },
                onFinalResult = { finalText -> onValueChange(finalText) },
                onError = {}
            )
            IconButton(
                onClick = peopleVoice.toggleListening,
                modifier = Modifier
                    .size(28.dp)
                    .testTag("people_search_voice_button")
            ) {
                if (peopleVoice.isTranscribing) {
                    CircularProgressIndicator(
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(14.dp)
                    )
                } else {
                    Icon(
                        imageVector = EmreMicIcon,
                        contentDescription = if (peopleVoice.isListening) "Stop listening" else "Voice search",
                        tint = if (peopleVoice.isListening) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
            if (value.isNotEmpty()) {
                IconButton(
                    onClick = { onValueChange("") },
                    modifier = Modifier.size(28.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "Clear",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}

/**
 * Minimal monochrome pill matching Emre Gallery's restrained Material 3 styling.
 */
@Composable
internal fun PeopleMinimalPill(
    label: String,
    onClick: () -> Unit,
    selected: Boolean = false,
    leadingIcon: ImageVector? = null,
    onClear: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val containerColor = if (selected) {
        MaterialTheme.colorScheme.inverseSurface
    } else {
        MaterialTheme.colorScheme.surfaceContainerLow
    }
    val contentColor = if (selected) {
        MaterialTheme.colorScheme.inverseOnSurface
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    val borderColor = if (selected) {
        MaterialTheme.colorScheme.inverseSurface
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
    }

    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = containerColor,
        contentColor = contentColor,
        border = BorderStroke(1.dp, borderColor),
        modifier = modifier.height(34.dp)
    ) {
        Row(
            modifier = Modifier.padding(
                start = if (leadingIcon != null) 10.dp else 12.dp,
                end = if (onClear != null) 8.dp else 12.dp
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)
        ) {
            if (leadingIcon != null) {
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(15.dp)
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (onClear != null) {
                Icon(
                    imageVector = Icons.Outlined.Close,
                    contentDescription = "Clear",
                    tint = contentColor,
                    modifier = Modifier
                        .size(14.dp)
                        .clickable(onClick = onClear)
                )
            }
        }
    }
}

@Composable
internal fun PeopleSearchFilterRow(
    selectedPeople: List<PersonSummary>,
    selectedLocation: String?,
    selectedDateRangeLabel: String?,
    isPersonDetailMode: Boolean,
    onOpenPeoplePicker: () -> Unit,
    onOpenLocationPicker: () -> Unit,
    onOpenDateRangePicker: () -> Unit,
    onClearPeople: () -> Unit,
    onClearLocation: () -> Unit,
    onClearDateRange: () -> Unit,
    onClearAll: () -> Unit,
    showManagementShortcuts: Boolean = false,
    hasPets: Boolean = false,
    selectedCategory: String = "all",
    onSelectCategory: (String) -> Unit = {},
    hasExtraActiveFilter: Boolean = false,
    extraPills: (LazyListScope.() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val hasActiveFilter = selectedPeople.isNotEmpty() ||
        !selectedLocation.isNullOrBlank() ||
        !selectedDateRangeLabel.isNullOrBlank() ||
        hasExtraActiveFilter

    val peopleChipLabel = when {
        selectedPeople.isEmpty() -> if (isPersonDetailMode) "With" else "Together"
        selectedPeople.size == 1 -> {
            val name = selectedPeople.first().displayName.ifBlank { "Unnamed" }
            if (isPersonDetailMode) "With $name" else name
        }
        selectedPeople.size == 2 -> {
            val a = selectedPeople[0].displayName.ifBlank { "Unnamed" }
            val b = selectedPeople[1].displayName.ifBlank { "Unnamed" }
            if (isPersonDetailMode) "$a & $b" else "$a & $b"
        }
        else -> "${selectedPeople.size} people"
    }

    LazyRow(
        flingBehavior = rememberGalleryFlingBehavior(),
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically
    ) {
        item(key = "chip_people_together") {
            PeopleMinimalPill(
                label = peopleChipLabel,
                selected = selectedPeople.isNotEmpty(),
                leadingIcon = Icons.Default.PersonAdd,
                onClick = onOpenPeoplePicker,
                onClear = if (selectedPeople.isNotEmpty()) onClearPeople else null
            )
        }

        item(key = "chip_location") {
            PeopleMinimalPill(
                label = selectedLocation?.takeIf { it.isNotBlank() } ?: "Location",
                selected = !selectedLocation.isNullOrBlank(),
                leadingIcon = Icons.Outlined.LocationOn,
                onClick = onOpenLocationPicker,
                onClear = if (!selectedLocation.isNullOrBlank()) onClearLocation else null
            )
        }

        item(key = "chip_date_range") {
            PeopleMinimalPill(
                label = selectedDateRangeLabel?.takeIf { it.isNotBlank() } ?: "Date",
                selected = !selectedDateRangeLabel.isNullOrBlank(),
                leadingIcon = Icons.Outlined.DateRange,
                onClick = onOpenDateRangePicker,
                onClear = if (!selectedDateRangeLabel.isNullOrBlank()) onClearDateRange else null
            )
        }

        if (hasActiveFilter) {
            item(key = "chip_clear_all") {
                PeopleMinimalPill(
                    label = "Clear",
                    leadingIcon = Icons.Outlined.Close,
                    onClick = onClearAll
                )
            }
        }

        extraPills?.invoke(this)

        if (showManagementShortcuts && hasPets) {
            item(key = "cat_people") {
                PeopleMinimalPill(
                    label = "People",
                    selected = selectedCategory == "people",
                    onClick = { onSelectCategory(if (selectedCategory == "people") "all" else "people") }
                )
            }
            item(key = "cat_pets") {
                PeopleMinimalPill(
                    label = "Pets",
                    selected = selectedCategory == "pets",
                    onClick = { onSelectCategory(if (selectedCategory == "pets") "all" else "pets") }
                )
            }
        }
    }
}

@Composable
internal fun PeopleSearchResultsHeader(
    people: List<PersonSummary>,
    locationLabel: String?,
    dateRangeLabel: String?,
    resultCount: Int,
    onClear: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (people.isNotEmpty()) {
                val shown = people.take(3)
                Box(
                    modifier = Modifier.width((32 + (shown.size - 1) * 18).dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    shown.forEachIndexed { index, person ->
                        Surface(
                            shape = CircleShape,
                            border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.surfaceContainerLow),
                            modifier = Modifier.offset(x = (index * 18).dp)
                        ) {
                            PersonAvatar(person = person, size = 32.dp)
                        }
                    }
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(1.dp)
            ) {
                val title = when {
                    people.isEmpty() -> "Photos"
                    people.size == 1 -> people.first().displayName.ifBlank { "Unnamed" }
                    people.size == 2 -> "${people[0].displayName.ifBlank { "Unnamed" }} & ${people[1].displayName.ifBlank { "Unnamed" }}"
                    else -> "${people[0].displayName.ifBlank { "Unnamed" }}, ${people[1].displayName.ifBlank { "Unnamed" }} +${people.size - 2}"
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                val details = buildList {
                    if (!locationLabel.isNullOrBlank()) add(locationLabel)
                    if (!dateRangeLabel.isNullOrBlank()) add(dateRangeLabel)
                    add("$resultCount")
                }.joinToString(" · ")

                Text(
                    text = details,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            IconButton(
                onClick = onClear,
                modifier = Modifier.size(32.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.Close,
                    contentDescription = "Clear",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PeopleMultiSelectSheet(
    title: String,
    allPeople: List<PersonSummary>,
    pinnedPersonIds: Set<String>,
    initialSelectedIds: List<String>,
    personMediaIndex: Map<String, PersonMediaIndex>,
    availablePhotoUris: Set<String>,
    onDismiss: () -> Unit,
    onApply: (List<String>) -> Unit
) {
    var filterQuery by remember { mutableStateOf("") }
    var draftSelectedIds by remember(initialSelectedIds) {
        mutableStateOf(initialSelectedIds.distinct())
    }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val effectiveAnchorIds = remember(pinnedPersonIds, draftSelectedIds) {
        (pinnedPersonIds + draftSelectedIds).toSet()
    }

    val coAppearanceMap = remember(effectiveAnchorIds, allPeople, personMediaIndex, availablePhotoUris) {
        if (effectiveAnchorIds.isEmpty()) {
            emptyMap()
        } else {
            PeopleSearchEngine.findCoAppearingPeople(
                selectedPersonIds = effectiveAnchorIds,
                allPeople = allPeople,
                personMediaIndex = personMediaIndex,
                availablePhotoUris = availablePhotoUris
            ).associateBy { it.person.id }
        }
    }

    val candidatePeople = remember(allPeople, pinnedPersonIds, filterQuery, coAppearanceMap, draftSelectedIds, effectiveAnchorIds) {
        val selectable = allPeople.filterNot { it.id in pinnedPersonIds }
        val filtered = if (filterQuery.isBlank()) {
            selectable
        } else {
            PeopleSearchEngine.filterPeopleByName(selectable, filterQuery)
        }
        if (effectiveAnchorIds.isEmpty()) {
            filtered
        } else {
            filtered.sortedWith(
                compareByDescending<PersonSummary> { it.id in draftSelectedIds }
                    .thenByDescending { coAppearanceMap[it.id]?.sharedPhotoCount ?: 0 }
                    .thenByDescending { it.faceCount }
            )
        }
    }

    val selectedSummaries = remember(draftSelectedIds, allPeople) {
        val byId = allPeople.associateBy { it.id }
        draftSelectedIds.mapNotNull { byId[it] }
    }

    val sharedPreviewCount = remember(effectiveAnchorIds, personMediaIndex, availablePhotoUris) {
        if (effectiveAnchorIds.isEmpty()) null
        else PeopleSearchEngine.intersectPersonMediaUris(effectiveAnchorIds, personMediaIndex)
            .count { it in availablePhotoUris }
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
                    text = if (sharedPreviewCount != null) "$title · $sharedPreviewCount" else title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (draftSelectedIds.isNotEmpty()) {
                    TextButton(onClick = { draftSelectedIds = emptyList() }) {
                        Text("Clear")
                    }
                }
            }

            PeopleSheetSearchField(
                value = filterQuery,
                onValueChange = { filterQuery = it },
                placeholder = "Search people"
            )

            if (selectedSummaries.isNotEmpty()) {
                LazyRow(
                    flingBehavior = rememberGalleryFlingBehavior(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    items(selectedSummaries, key = { "selected_${it.id}" }) { person ->
                        PeopleMinimalPill(
                            label = if (person.isNamed) person.displayName else "Unnamed",
                            selected = true,
                            onClick = { draftSelectedIds = draftSelectedIds.filterNot { id -> id == person.id } },
                            onClear = { draftSelectedIds = draftSelectedIds.filterNot { id -> id == person.id } }
                        )
                    }
                }
            }

            LazyColumn(
                flingBehavior = rememberGalleryFlingBehavior(),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 340.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(candidatePeople, key = { it.id }) { person ->
                    val isSelected = person.id in draftSelectedIds
                    val sharedCount = coAppearanceMap[person.id]?.sharedPhotoCount
                    val countText = when {
                        effectiveAnchorIds.isNotEmpty() && sharedCount != null -> "$sharedCount"
                        effectiveAnchorIds.isNotEmpty() -> "0"
                        else -> "${person.faceCount}"
                    }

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
                                draftSelectedIds = if (isSelected) {
                                    draftSelectedIds.filterNot { it == person.id }
                                } else {
                                    draftSelectedIds + person.id
                                }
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
                                text = countText,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (isSelected) {
                                Icon(
                                    imageVector = Icons.Outlined.Check,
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
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onDismiss) {
                    Text("Cancel")
                }
                Button(
                    onClick = { onApply(draftSelectedIds) },
                    shape = CircleShape
                ) {
                    Text("Apply")
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PeopleLocationPickerSheet(
    locations: List<PeopleLocationOption>,
    selectedLocation: String?,
    isLoadingLocations: Boolean,
    onDismiss: () -> Unit,
    onSelectLocation: (String?) -> Unit
) {
    var query by remember(selectedLocation) { mutableStateOf(selectedLocation.orEmpty()) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val filteredLocations = remember(locations, query) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) locations
        else locations.filter { option ->
            option.name.contains(trimmed, ignoreCase = true) ||
                com.amresalehin.emregallery.search.FuzzySearchMatcher.matches(option.name, trimmed)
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
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Location",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (!selectedLocation.isNullOrBlank()) {
                    TextButton(onClick = { onSelectLocation(null) }) {
                        Text("Clear")
                    }
                }
            }

            PeopleSheetSearchField(
                value = query,
                onValueChange = { query = it },
                placeholder = "Place or folder",
                leadingIcon = Icons.Outlined.LocationOn
            )

            if (isLoadingLocations && locations.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                }
            }

            val trimmedQuery = query.trim()
            if (trimmedQuery.isNotEmpty() && filteredLocations.none { it.name.equals(trimmedQuery, ignoreCase = true) }) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .clickable { onSelectLocation(trimmedQuery) }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Search,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = trimmedQuery,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                }
            }

            if (filteredLocations.isEmpty() && !isLoadingLocations) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 20.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "No locations",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(
                    flingBehavior = rememberGalleryFlingBehavior(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(filteredLocations, key = { it.name }) { option ->
                        val isSelected = selectedLocation.equals(option.name, ignoreCase = true)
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
                                .clickable { onSelectLocation(option.name) }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.LocationOn,
                                    contentDescription = null,
                                    tint = if (isSelected) MaterialTheme.colorScheme.onSecondaryContainer
                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = option.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = "${option.photoCount}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (isSelected) {
                                    Icon(
                                        imageVector = Icons.Outlined.Check,
                                        contentDescription = "Selected",
                                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PeopleDateRangePickerSheet(
    selectedDateRange: PeopleDateRange?,
    onDismiss: () -> Unit,
    onSelectDateRange: (PeopleDateRange?) -> Unit
) {
    var showCustomCalendarDialog by remember { mutableStateOf(false) }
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
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Date",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (selectedDateRange != null) {
                    TextButton(onClick = { onSelectDateRange(null) }) {
                        Text("Clear")
                    }
                }
            }

            PeopleDateRange.presets.forEach { preset ->
                val isSelected = selectedDateRange == preset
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
                        .clickable { onSelectDateRange(preset) }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.CalendarToday,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = if (isSelected) MaterialTheme.colorScheme.onSecondaryContainer
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = preset.label,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                        if (isSelected) {
                            Icon(
                                imageVector = Icons.Outlined.Check,
                                contentDescription = "Selected",
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }

            val isCustomSelected = selectedDateRange is PeopleDateRange.Custom
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = if (isCustomSelected) MaterialTheme.colorScheme.secondaryContainer
                else MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(
                    if (isCustomSelected) 1.5.dp else 1.dp,
                    if (isCustomSelected) MaterialTheme.colorScheme.outline
                    else MaterialTheme.colorScheme.outlineVariant
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .clickable { showCustomCalendarDialog = true }
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.CalendarMonth,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = if (isCustomSelected) MaterialTheme.colorScheme.onSecondaryContainer
                        else MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = (selectedDateRange as? PeopleDateRange.Custom)?.label ?: "Custom range",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = if (isCustomSelected) FontWeight.SemiBold else FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                    Icon(
                        imageVector = Icons.Default.ChevronRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }

    if (showCustomCalendarDialog) {
        val customRange = selectedDateRange as? PeopleDateRange.Custom
        fun localMillisToUtcMidnight(localMillis: Long): Long {
            val localCal = java.util.Calendar.getInstance().apply { timeInMillis = localMillis }
            return java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")).apply {
                clear()
                set(
                    localCal.get(java.util.Calendar.YEAR),
                    localCal.get(java.util.Calendar.MONTH),
                    localCal.get(java.util.Calendar.DAY_OF_MONTH)
                )
            }.timeInMillis
        }
        val dateRangePickerState = rememberDateRangePickerState(
            initialSelectedStartDateMillis = customRange?.startMillis?.let(::localMillisToUtcMidnight),
            initialSelectedEndDateMillis = customRange?.endMillis?.let(::localMillisToUtcMidnight)
        )
        DatePickerDialog(
            onDismissRequest = { showCustomCalendarDialog = false },
            confirmButton = {
                TextButton(
                    enabled = dateRangePickerState.selectedStartDateMillis != null,
                    onClick = {
                        val startUtc = dateRangePickerState.selectedStartDateMillis
                        if (startUtc != null) {
                            val custom = PeopleDateRange.fromUtcDatePickerSelection(
                                startUtcMillis = startUtc,
                                endUtcMillis = dateRangePickerState.selectedEndDateMillis
                            )
                            showCustomCalendarDialog = false
                            onSelectDateRange(custom)
                        }
                    }
                ) {
                    Text("Apply")
                }
            },
            dismissButton = {
                TextButton(onClick = { showCustomCalendarDialog = false }) {
                    Text("Cancel")
                }
            }
        ) {
            DateRangePicker(
                state = dateRangePickerState,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(460.dp)
            )
        }
    }
}
