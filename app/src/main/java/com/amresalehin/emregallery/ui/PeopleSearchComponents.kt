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
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.amresalehin.emregallery.face.PersonMediaIndex
import com.amresalehin.emregallery.face.PersonSummary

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
    modifier: Modifier = Modifier
) {
    val hasActiveFilter = selectedPeople.isNotEmpty() ||
        !selectedLocation.isNullOrBlank() ||
        !selectedDateRangeLabel.isNullOrBlank()

    val peopleChipLabel = when {
        selectedPeople.isEmpty() -> if (isPersonDetailMode) "With..." else "Together"
        selectedPeople.size == 1 -> {
            val name = selectedPeople.first().displayName.ifBlank { "Person" }
            if (isPersonDetailMode) "With $name" else name
        }
        selectedPeople.size == 2 -> {
            val a = selectedPeople[0].displayName.ifBlank { "Person" }
            val b = selectedPeople[1].displayName.ifBlank { "Person" }
            if (isPersonDetailMode) "With $a & $b" else "$a & $b"
        }
        else -> {
            if (isPersonDetailMode) "With ${selectedPeople.size} people"
            else "${selectedPeople.size} people"
        }
    }

    LazyRow(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        item(key = "chip_people_together") {
            FilterChip(
                selected = selectedPeople.isNotEmpty(),
                onClick = onOpenPeoplePicker,
                label = {
                    Text(
                        text = peopleChipLabel,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.PersonAdd,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                },
                trailingIcon = if (selectedPeople.isNotEmpty()) {
                    {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Clear people filter",
                            modifier = Modifier
                                .size(16.dp)
                                .clickable(onClick = onClearPeople)
                        )
                    }
                } else null
            )
        }

        item(key = "chip_location") {
            FilterChip(
                selected = !selectedLocation.isNullOrBlank(),
                onClick = onOpenLocationPicker,
                label = {
                    Text(
                        text = selectedLocation?.takeIf { it.isNotBlank() } ?: "Location",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.LocationOn,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                },
                trailingIcon = if (!selectedLocation.isNullOrBlank()) {
                    {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Clear location filter",
                            modifier = Modifier
                                .size(16.dp)
                                .clickable(onClick = onClearLocation)
                        )
                    }
                } else null
            )
        }

        item(key = "chip_date_range") {
            FilterChip(
                selected = !selectedDateRangeLabel.isNullOrBlank(),
                onClick = onOpenDateRangePicker,
                label = {
                    Text(
                        text = selectedDateRangeLabel?.takeIf { it.isNotBlank() } ?: "Date range",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.DateRange,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                },
                trailingIcon = if (!selectedDateRangeLabel.isNullOrBlank()) {
                    {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Clear date range filter",
                            modifier = Modifier
                                .size(16.dp)
                                .clickable(onClick = onClearDateRange)
                        )
                    }
                } else null
            )
        }

        if (hasActiveFilter) {
            item(key = "chip_clear_all") {
                AssistChip(
                    onClick = onClearAll,
                    label = { Text("Clear") },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    }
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
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (people.isNotEmpty()) {
                val shown = people.take(3)
                Box(
                    modifier = Modifier.width((36 + (shown.size - 1) * 20).dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    shown.forEachIndexed { index, person ->
                        Surface(
                            shape = CircleShape,
                            border = BorderStroke(2.dp, MaterialTheme.colorScheme.surfaceContainerLow),
                            modifier = Modifier.offset(x = (index * 20).dp)
                        ) {
                            PersonAvatar(person = person, size = 36.dp)
                        }
                    }
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                val title = when {
                    people.isEmpty() -> "People photos"
                    people.size == 1 -> people.first().displayName.ifBlank { "Unnamed person" }
                    people.size == 2 -> "${people[0].displayName.ifBlank { "Unnamed" }} & ${people[1].displayName.ifBlank { "Unnamed" }}"
                    else -> "${people[0].displayName.ifBlank { "Unnamed" }}, ${people[1].displayName.ifBlank { "Unnamed" }} +${people.size - 2}"
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                val details = buildList {
                    if (!locationLabel.isNullOrBlank()) add(locationLabel)
                    if (!dateRangeLabel.isNullOrBlank()) add(dateRangeLabel)
                    add("$resultCount ${if (resultCount == 1) "photo" else "photos"}")
                }.joinToString(" · ")

                Text(
                    text = details,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            TextButton(onClick = onClear) {
                Text("Clear")
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PeopleMultiSelectSheet(
    title: String,
    subtitle: String,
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
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = if (sharedPreviewCount != null) {
                        "$sharedPreviewCount ${if (sharedPreviewCount == 1) "photo" else "photos"} together"
                    } else {
                        subtitle
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            OutlinedTextField(
                value = filterQuery,
                onValueChange = { filterQuery = it },
                singleLine = true,
                placeholder = { Text("Filter by person name") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = if (filterQuery.isNotEmpty()) {
                    {
                        IconButton(onClick = { filterQuery = "" }) {
                            Icon(Icons.Default.Close, contentDescription = "Clear name filter")
                        }
                    }
                } else null,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            )

            if (selectedSummaries.isNotEmpty()) {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    items(selectedSummaries, key = { "selected_${it.id}" }) { person ->
                        InputChip(
                            selected = true,
                            onClick = { draftSelectedIds = draftSelectedIds.filterNot { id -> id == person.id } },
                            label = {
                                Text(
                                    text = if (person.isNamed) person.displayName else "Unnamed",
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            trailingIcon = {
                                Icon(
                                    Icons.Default.Close,
                                    contentDescription = "Remove ${person.displayName}",
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        )
                    }
                }
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(candidatePeople, key = { it.id }) { person ->
                    val isSelected = person.id in draftSelectedIds
                    val sharedCount = coAppearanceMap[person.id]?.sharedPhotoCount
                    val secondaryLabel = when {
                        isSelected -> "Selected"
                        effectiveAnchorIds.isNotEmpty() && sharedCount != null ->
                            "$sharedCount ${if (sharedCount == 1) "shared photo" else "shared photos"}"
                        effectiveAnchorIds.isNotEmpty() -> "No shared photos"
                        else -> "${person.faceCount} ${if (person.faceCount == 1) "photo" else "photos"}"
                    }

                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (isSelected) {
                            MaterialTheme.colorScheme.secondaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerLow
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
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
                                    text = secondaryLabel,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Checkbox(
                                checked = isSelected,
                                onCheckedChange = { checked ->
                                    draftSelectedIds = if (checked) {
                                        (draftSelectedIds + person.id).distinct()
                                    } else {
                                        draftSelectedIds.filterNot { it == person.id }
                                    }
                                }
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (draftSelectedIds.isNotEmpty()) {
                    TextButton(onClick = { draftSelectedIds = emptyList() }) {
                        Text("Clear")
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text("Cancel")
                }
                Button(onClick = { onApply(draftSelectedIds) }) {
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

    val filteredLocations = remember(locations, query) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) locations
        else locations.filter { option ->
            option.name.contains(trimmed, ignoreCase = true) ||
                com.amresalehin.emregallery.data.FuzzySearchMatcher.matches(option.name, trimmed)
        }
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
                Text(
                    text = "Filter by location",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                if (!selectedLocation.isNullOrBlank()) {
                    TextButton(onClick = { onSelectLocation(null) }) {
                        Text("Clear")
                    }
                }
            }

            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                placeholder = { Text("Search city, place, or folder") },
                leadingIcon = { Icon(Icons.Default.LocationOn, contentDescription = null) },
                trailingIcon = if (query.isNotEmpty()) {
                    {
                        IconButton(onClick = { query = "" }) {
                            Icon(Icons.Default.Close, contentDescription = "Clear location input")
                        }
                    }
                } else null,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            )

            if (isLoadingLocations && locations.isEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text(
                        text = "Resolving photo locations...",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            val trimmedQuery = query.trim()
            if (trimmedQuery.isNotEmpty() && filteredLocations.none { it.name.equals(trimmedQuery, ignoreCase = true) }) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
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
                            imageVector = Icons.Default.Search,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Text(
                            text = "Filter by \"$trimmedQuery\"",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }
            }

            if (filteredLocations.isEmpty() && !isLoadingLocations) {
                Text(
                    text = if (locations.isEmpty()) {
                        "No geotagged places found yet. You can still type a place or folder name above."
                    } else {
                        "No saved places match \"$trimmedQuery\"."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 8.dp)
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(filteredLocations, key = { it.name }) { option ->
                        val isSelected = selectedLocation.equals(option.name, ignoreCase = true)
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (isSelected) {
                                MaterialTheme.colorScheme.secondaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerLow
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { onSelectLocation(option.name) }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.LocationOn,
                                    contentDescription = null,
                                    tint = if (isSelected) {
                                        MaterialTheme.colorScheme.onSecondaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = option.name,
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${option.photoCount} ${if (option.photoCount == 1) "photo" else "photos"}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (isSelected) {
                                    Icon(
                                        imageVector = Icons.Default.Check,
                                        contentDescription = "Selected",
                                        tint = MaterialTheme.colorScheme.onSecondaryContainer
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

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Filter by date range",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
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
                    shape = RoundedCornerShape(12.dp),
                    color = if (isSelected) {
                        MaterialTheme.colorScheme.secondaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerLow
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { onSelectDateRange(preset) }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.CalendarToday,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                            tint = if (isSelected) {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                        Text(
                            text = preset.label,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            modifier = Modifier.weight(1f)
                        )
                        if (isSelected) {
                            Icon(
                                imageVector = Icons.Default.Check,
                                contentDescription = "Selected",
                                tint = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                    }
                }
            }

            val isCustomSelected = selectedDateRange is PeopleDateRange.Custom
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = if (isCustomSelected) {
                    MaterialTheme.colorScheme.secondaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainerLow
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { showCustomCalendarDialog = true }
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.CalendarMonth,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                        tint = if (isCustomSelected) {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        } else {
                            MaterialTheme.colorScheme.primary
                        }
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Custom date range...",
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium
                        )
                        if (selectedDateRange is PeopleDateRange.Custom) {
                            Text(
                                text = selectedDateRange.label,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                    }
                    Icon(
                        imageVector = Icons.Default.ChevronRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }

    if (showCustomCalendarDialog) {
        val dateRangePickerState = rememberDateRangePickerState(
            initialSelectedStartDateMillis = (selectedDateRange as? PeopleDateRange.Custom)?.startMillis,
            initialSelectedEndDateMillis = (selectedDateRange as? PeopleDateRange.Custom)?.endMillis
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
