package com.amresalehin.emregallery.people.ui

import com.amresalehin.emregallery.people.data.PersonMediaIndex
import com.amresalehin.emregallery.people.data.PersonSummary
import org.junit.Assert.assertEquals
import org.junit.Test

class PeopleScreenGroupingTest {

    private fun person(
        id: String,
        name: String,
        count: Int,
        named: Boolean = true,
        pinned: Boolean = false
    ) = PersonSummary(
        id = id,
        displayName = name,
        faceCount = count,
        sampleUri = null,
        isNamed = named,
        isPinned = pinned
    )

    @Test
    fun sortByCountOrdersLargestGroupsFirst() {
        val people = listOf(
            person("b", "Bob", 4),
            person("a", "Alice", 9),
            person("c", "Charlie", 2)
        )

        assertEquals(
            listOf("a", "b", "c"),
            sortPeopleSummaries(people, "count").map { it.id }
        )
    }

    @Test
    fun sortByInitialOrdersNamedPeopleAlphabeticallyAndUnnamedLast() {
        val people = listOf(
            person("z", "Zara", 10),
            person("b", "Bob", 5),
            person("a", "Alice", 2),
            person("unknown", "Unknown", 30, named = false)
        )

        assertEquals(
            listOf("a", "b", "z", "unknown"),
            sortPeopleSummaries(people, "initial").map { it.id }
        )
    }


    @Test
    fun sortByCountCanOrderSmallestGroupsFirst() {
        val people = listOf(
            person("b", "Bob", 4),
            person("a", "Alice", 9),
            person("c", "Charlie", 2)
        )

        assertEquals(
            listOf("c", "b", "a"),
            sortPeopleSummaries(people, "count", "asc").map { it.id }
        )
    }

    @Test
    fun sortByInitialCanOrderZToA() {
        val people = listOf(
            person("z", "Zara", 10),
            person("b", "Bob", 5),
            person("a", "Alice", 2),
            person("unknown", "Unknown", 30, named = false)
        )

        assertEquals(
            listOf("z", "b", "a", "unknown"),
            sortPeopleSummaries(people, "initial", "desc").map { it.id }
        )
    }

    @Test
    fun groupedInitialsFollowDescendingInitialSortAndKeepUnnamedLast() {
        val people = listOf(
            person("z", "Zara", 1),
            person("b", "Bob", 2),
            person("a", "Alice", 3),
            person("unknown", "Unknown", 5, named = false)
        )

        val sorted = sortPeopleSummaries(people, "initial", "desc")
        val groups = groupPeopleByInitial(sorted, "initial", "desc")

        assertEquals(listOf("Z", "B", "A", "#"), groups.map { it.first })
    }


    @Test
    fun initialSortDefaultsToAscending() {
        val people = listOf(
            person("z", "Zara", 10),
            person("b", "Bob", 5),
            person("a", "Alice", 2)
        )

        assertEquals(
            listOf("a", "b", "z"),
            sortPeopleSummaries(people, "initial").map { it.id }
        )
    }

    @Test
    fun peopleGroupDotsMatchInitialHeaderIndices() {
        val people = listOf(
            person("a1", "Alice", 9),
            person("a2", "Amira", 3),
            person("b", "Bob", 6)
        )
        val groups = groupPeopleByInitial(people)
        val sections = buildPeopleGroupFastScrollSections(groups)

        assertEquals(listOf(0, 3), sections.map { it.itemIndex })
        assertEquals(listOf("A", "B"), sections.map { it.label })
    }

    @Test
    fun peopleSortPillAnchorsMatchCellsAfterGroupHeaders() {
        val people = listOf(
            person("a1", "Alice", 9),
            person("a2", "Amira", 3),
            person("b", "Bob", 6)
        )
        val groups = groupPeopleByInitial(people)
        val sections = buildPeopleSortPreviewSections(
            people = people,
            groupedByInitials = true,
            initialGroups = groups,
            sortBy = "count"
        )

        assertEquals(listOf(1, 2, 4), sections.map { it.itemIndex })
        assertEquals(listOf("9 photos", "3 photos", "6 photos"), sections.map { it.label })
    }

    @Test
    fun groupByInitialCreatesAlphabeticalGroupsAndPlacesUnnamedLast() {
        val people = listOf(
            person("z", "Zara", 1),
            person("b", "Bob", 2),
            person("a1", "Alice", 3),
            person("a2", "Amira", 4),
            person("unknown", "Unknown", 5, named = false)
        )

        val groups = groupPeopleByInitial(people)

        assertEquals(listOf("A", "B", "Z", "#"), groups.map { it.first })
        assertEquals(listOf("a1", "a2"), groups.first().second.map { it.id })
        assertEquals(listOf("unknown"), groups.last().second.map { it.id })
    }

    @Test
    fun sortByCountPrioritizesNamedPeopleAheadOfUnnamed() {
        val people = listOf(
            person("u1", "", 50, named = false),
            person("n1", "Bob", 5, named = true),
            person("p1", "", 2, named = false, pinned = true),
            person("n2", "Alice", 20, named = true),
            person("u2", "", 10, named = false)
        )

        val desc = sortPeopleSummaries(people, sortBy = "count", sortDirection = "desc")
        assertEquals(listOf("p1", "n2", "n1", "u1", "u2"), desc.map { it.id })

        val asc = sortPeopleSummaries(people, sortBy = "count", sortDirection = "asc")
        assertEquals(listOf("p1", "n1", "n2", "u2", "u1"), asc.map { it.id })
    }


    @Test
    fun resolveVisiblePeopleKeepsCachedPeopleAndCoversUntilMediaCatalogIsReady() {
        val named = person("named", "Alice", 12, named = true).copy(
            sampleUri = "content://media/older-named-sample",
            portraitUri = "content://media/older-named-cover",
            portraitFaceIndex = 4
        )
        val unnamed = person("unnamed", "", 5, named = false).copy(
            sampleUri = "content://media/older-unnamed-sample",
            portraitUri = "content://media/older-unnamed-cover",
            portraitFaceIndex = 2
        )

        val resolved = resolveVisiblePeopleSummaries(
            allPeople = listOf(named, unnamed),
            personMediaIndex = emptyMap(),
            availableUris = setOf("content://media/recent-only"),
            hasLoadedMediaIndex = true,
            isMediaCatalogReady = false
        )

        assertEquals(listOf("named", "unnamed"), resolved.map { it.id })
        assertEquals(listOf(12, 5), resolved.map { it.faceCount })
        assertEquals(
            listOf("content://media/older-named-sample", "content://media/older-unnamed-sample"),
            resolved.map { it.sampleUri }
        )
        assertEquals(
            listOf("content://media/older-named-cover", "content://media/older-unnamed-cover"),
            resolved.map { it.portraitUri }
        )
        assertEquals(listOf(4, 2), resolved.map { it.portraitFaceIndex })
    }

    @Test
    fun resolveVisiblePeopleKeepsSmallUnnamedGroupsAndUsesUniqueVisiblePhotoCount() {
        val people = listOf(
            person("p1", "Alice", count = 12, named = true),
            person("p2", "", count = 1, named = false),
            person("p3", "", count = 2, named = false),
            person("p4", "", count = 5, named = false)
        )
        val mediaIndex = mapOf(
            // 5 detections across only 3 unique visible photos (plus 1 stale URI not in availableUris)
            "p1" to PersonMediaIndex(faceCount = 5, mediaUris = linkedSetOf("u1", "u2", "u3", "stale")),
            "p2" to PersonMediaIndex(faceCount = 1, mediaUris = linkedSetOf("u4")),
            "p3" to PersonMediaIndex(faceCount = 4, mediaUris = linkedSetOf("u5", "u6"))
            // p4 has no visible media URIs
        )
        val availableUris = setOf("u1", "u2", "u3", "u4", "u5", "u6")

        val resolved = resolveVisiblePeopleSummaries(
            allPeople = people,
            personMediaIndex = mediaIndex,
            availableUris = availableUris,
            hasLoadedMediaIndex = true
        )

        // All people with >=1 visible photo remain visible (including 1- and 2-photo unnamed people),
        // while unnamed 0-visible-photo people are filtered out.
        assertEquals(listOf("p1", "p2", "p3"), resolved.map { it.id })
        // Each person's count matches exact unique visible photo count (Individual People screen count).
        assertEquals(listOf(3, 1, 2), resolved.map { it.faceCount })
    }
}
