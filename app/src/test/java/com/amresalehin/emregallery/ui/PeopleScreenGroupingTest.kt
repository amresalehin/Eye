package com.amresalehin.emregallery.ui

import com.amresalehin.emregallery.face.PersonSummary
import org.junit.Assert.assertEquals
import org.junit.Test

class PeopleScreenGroupingTest {

    private fun person(
        id: String,
        name: String,
        count: Int,
        named: Boolean = true
    ) = PersonSummary(
        id = id,
        displayName = name,
        faceCount = count,
        sampleUri = null,
        isNamed = named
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
}
