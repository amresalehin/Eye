package com.amresalehin.emregallery.people.ui

import com.amresalehin.emregallery.people.data.PersonMediaIndex
import com.amresalehin.emregallery.people.data.PersonSummary
import java.text.Normalizer
import java.util.Locale
import com.amresalehin.emregallery.gallery.home.FastScrollSection
import com.amresalehin.emregallery.gallery.home.buildGroupedFastScrollSections

/** A stable initial key for named people; unnamed/invalid names share the final # group. */
internal fun peopleInitialKey(person: PersonSummary): String {
    if (!person.isNamed) return "#"
    val trimmed = person.displayName.trim()
    if (trimmed.isEmpty()) return "#"
    val firstCp = trimmed.codePointAt(0)
    if (!Character.isLetterOrDigit(firstCp)) return "#"
    val rawChar = String(Character.toChars(firstCp))
    val folded = Normalizer.normalize(rawChar, Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "")
        .ifEmpty { rawChar }
    return folded.uppercase(Locale.getDefault())
}

/** Sorts the complete filtered list before optional grouping is applied. */
internal fun sortPeopleSummaries(
    people: List<PersonSummary>,
    sortBy: String,
    sortDirection: String = if (sortBy == "count") "desc" else "asc"
): List<PersonSummary> = when (sortBy) {
    "initial" -> {
        val namedPeople = people.filter { peopleInitialKey(it) != "#" }
        val unnamedPeople = people.filter { peopleInitialKey(it) == "#" }
        val namedComparator = if (sortDirection == "desc") {
            compareByDescending<PersonSummary> { peopleInitialKey(it) }
                .thenByDescending { it.displayName.trim().lowercase(Locale.getDefault()) }
                .thenByDescending { it.faceCount }
        } else {
            compareBy<PersonSummary> { peopleInitialKey(it) }
                .thenBy { it.displayName.trim().lowercase(Locale.getDefault()) }
                .thenByDescending { it.faceCount }
        }
        namedPeople.sortedWith(namedComparator) +
            unnamedPeople.sortedWith(
                compareByDescending<PersonSummary> { it.faceCount }
                    .thenBy { it.displayName.trim().lowercase(Locale.getDefault()) }
            )
    }
    else -> {
        if (sortDirection == "asc") {
            people.sortedWith(
                compareByDescending<PersonSummary> { it.isPinned }
                    .thenByDescending { it.isNamed }
                    .thenBy { it.faceCount }
                    .thenBy { it.displayName.trim().lowercase(Locale.getDefault()) }
                    .thenBy { it.id }
            )
        } else {
            people.sortedWith(
                compareByDescending<PersonSummary> { it.isPinned }
                    .thenByDescending { it.isNamed }
                    .thenByDescending { it.faceCount }
                    .thenBy { it.displayName.trim().lowercase(Locale.getDefault()) }
                    .thenBy { it.id }
            )
        }
    }
}

/** Returns initial groups in the active initial-sort direction; unnamed people stay under #. */
internal fun groupPeopleByInitial(
    people: List<PersonSummary>,
    sortBy: String = "count",
    sortDirection: String = if (sortBy == "count") "desc" else "asc"
): List<Pair<String, List<PersonSummary>>> {
    val grouped = people.groupBy(::peopleInitialKey)
    val namedKeys = grouped.keys.filter { it != "#" }
    val orderedNamedKeys = if (sortBy == "initial" && sortDirection == "desc") {
        namedKeys.sortedDescending()
    } else {
        namedKeys.sorted()
    }
    val orderedKeys = orderedNamedKeys + if ("#" in grouped) listOf("#") else emptyList()
    return orderedKeys.mapNotNull { initial ->
        grouped[initial]?.let { initial to it }
    }
}

/** Group-dot anchors matching the exact full-span header indices in the People LazyGrid. */
internal fun buildPeopleGroupFastScrollSections(
    groups: List<Pair<String, List<PersonSummary>>>
): List<FastScrollSection> = buildGroupedFastScrollSections(
    groups.map { (initial, members) -> initial to members.size }
)

/** Sort-value pill anchors matching the exact cells and optional headers in the People LazyGrid. */
internal fun buildPeopleSortPreviewSections(
    people: List<PersonSummary>,
    groupedByInitials: Boolean,
    initialGroups: List<Pair<String, List<PersonSummary>>>,
    sortBy: String
): List<FastScrollSection> {
    val visibleGroups = if (groupedByInitials) {
        initialGroups
    } else {
        listOf("" to people)
    }
    val sections = ArrayList<FastScrollSection>(people.size)
    var itemIndex = 0

    visibleGroups.forEach { (initial, members) ->
        if (groupedByInitials && initial.isNotBlank()) {
            itemIndex++ // The full-span initial header is a LazyGrid item.
        }
        members.forEach { person ->
            val label = if (sortBy == "count") {
                val suffix = if (person.faceCount == 1) "photo" else "photos"
                "${person.faceCount} $suffix"
            } else {
                peopleInitialKey(person)
            }
            sections += FastScrollSection(itemIndex = itemIndex, label = label)
            itemIndex++
        }
    }
    return sections
}

/**
 * Projects raw person summaries onto the currently visible gallery media so PeopleScreen,
 * AlbumsScreen's People card, the fast-scroll indicator, and Individual Person screens all
 * agree on both which people appear and their exact unique visible photo count.
 */
internal fun resolveVisiblePeopleSummaries(
    allPeople: List<PersonSummary>,
    personMediaIndex: Map<String, PersonMediaIndex>,
    availableUris: Set<String>,
    hasLoadedMediaIndex: Boolean,
    isMediaCatalogReady: Boolean = true
): List<PersonSummary> {
    if (allPeople.isEmpty()) return emptyList()
    // Keep every cached identity and its persisted cover URI while the gallery is still
    // exposing only its fast recent-media preview. Reconciliation resumes with the full catalogue.
    if (!isMediaCatalogReady) return allPeople
    return allPeople.mapNotNull { person ->
        val index = personMediaIndex[person.id]
        val photoCount = when {
            index != null -> index.mediaUris.count { it in availableUris }
            !hasLoadedMediaIndex && personMediaIndex.isEmpty() -> if (availableUris.isEmpty()) 0 else person.faceCount
            else -> 0
        }
        if (photoCount <= 0 && !person.isNamed) {
            null
        } else {
            val resolvedSampleUri = when {
                person.sampleUri != null && person.sampleUri in availableUris -> person.sampleUri
                else -> index?.mediaUris?.firstOrNull { it in availableUris }
                    ?: person.sampleUri
            }
            val keepPortrait = person.portraitUri == null ||
                person.portraitUri in availableUris
            person.copy(
                faceCount = photoCount,
                sampleUri = resolvedSampleUri,
                portraitUri = if (keepPortrait) person.portraitUri else null,
                portraitFaceIndex = if (keepPortrait) person.portraitFaceIndex else null,
                portraitBounds = if (keepPortrait) person.portraitBounds else null
            )
        }
    }
}
