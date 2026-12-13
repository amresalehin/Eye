package com.amresalehin.emregallery.ui

import com.amresalehin.emregallery.face.PersonSummary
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
        assertEquals(listOf("9 faces", "3 faces", "6 faces"), sections.map { it.label })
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
}
