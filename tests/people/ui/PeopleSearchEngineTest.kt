package com.amresalehin.emregallery.people.ui

import com.amresalehin.emregallery.core.catalog.MediaItem
import com.amresalehin.emregallery.people.data.PersonMediaIndex
import com.amresalehin.emregallery.people.data.PersonSummary
import com.amresalehin.emregallery.people.data.StoredFace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class PeopleSearchEngineTest {

    private val utc = TimeZone.getTimeZone("UTC")

    private fun millis(year: Int, month: Int, day: Int, hour: Int = 12): Long =
        Calendar.getInstance(utc).apply {
            clear()
            set(year, month - 1, day, hour, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

    private fun person(id: String, name: String, count: Int, named: Boolean = true) = PersonSummary(
        id = id,
        displayName = name,
        faceCount = count,
        sampleUri = null,
        isNamed = named
    )

    private fun photo(
        id: Long,
        uri: String,
        dateTakenMillis: Long,
        dateAddedSeconds: Long = dateTakenMillis / 1000L,
        relativePath: String = "DCIM/Camera/"
    ) = MediaItem(
        id = id,
        uri = uri,
        name = "IMG_$id.jpg",
        mimeType = "image/jpeg",
        dateAddedSeconds = dateAddedSeconds,
        dateTakenMillis = dateTakenMillis,
        sizeBytes = 1024L,
        width = 1920,
        height = 1080,
        relativePath = relativePath,
        isVideo = false
    )

    private val alice = person("p_alice", "Alice Roy", 4)
    private val bob = person("p_bob", "Bob Sen", 3)
    private val charlie = person("p_charlie", "Charlie Das", 2)
    private val allPeople = listOf(alice, bob, charlie)

    private val p1 = photo(1L, "content://media/1", millis(2024, 3, 15))
    private val p2 = photo(2L, "content://media/2", millis(2025, 1, 20))
    private val p3 = photo(3L, "content://media/3", millis(2025, 6, 10))
    private val p4 = photo(4L, "content://media/4", millis(2025, 11, 5), relativePath = "Pictures/Goa Trip/")
    private val p5 = photo(5L, "content://media/5", 0L, dateAddedSeconds = millis(2025, 2, 14) / 1000L)

    private val photoByUri = listOf(p1, p2, p3, p4, p5).associateBy { it.uri }

    private val personMediaIndex = mapOf(
        alice.id to PersonMediaIndex(4, setOf(p1.uri, p2.uri, p3.uri, p4.uri)),
        bob.id to PersonMediaIndex(3, setOf(p2.uri, p3.uri, p5.uri)),
        charlie.id to PersonMediaIndex(2, setOf(p3.uri, p5.uri))
    )

    private val placeByUri = mapOf(
        p1.uri to "Kolkata",
        p2.uri to "Kolkata",
        p3.uri to "Darjeeling",
        p5.uri to "Mumbai"
    )

    @Test
    fun searchByPersonNameMatchesExactPrefixAndFuzzyTypos() {
        val exact = PeopleSearchEngine.filterPeopleByName(allPeople, "Alice Roy")
        assertEquals(listOf("p_alice"), exact.map { it.id })

        val partial = PeopleSearchEngine.filterPeopleByName(allPeople, "bob")
        assertEquals(listOf("p_bob"), partial.map { it.id })

        val typo = PeopleSearchEngine.filterPeopleByName(allPeople, "Charlei")
        assertEquals(listOf("p_charlie"), typo.map { it.id })
    }

    @Test
    fun searchByMultiplePeopleAppearingTogetherIntersectsPhotos() {
        val aliceAndBob = PeopleSearchEngine.filterPeoplePhotos(
            photoByUri = photoByUri,
            personMediaIndex = personMediaIndex,
            placeByUri = placeByUri,
            selectedPersonIds = listOf(alice.id, bob.id)
        )
        assertEquals(listOf(p3.uri, p2.uri), aliceAndBob.map { it.uri })

        val allThree = PeopleSearchEngine.filterPeoplePhotos(
            photoByUri = photoByUri,
            personMediaIndex = personMediaIndex,
            placeByUri = placeByUri,
            selectedPersonIds = listOf(alice.id, bob.id, charlie.id)
        )
        assertEquals(listOf(p3.uri), allThree.map { it.uri })
    }

    @Test
    fun findCoAppearingPeopleRanksBySharedPhotoCount() {
        val coWithAlice = PeopleSearchEngine.findCoAppearingPeople(
            selectedPersonIds = listOf(alice.id),
            allPeople = allPeople,
            personMediaIndex = personMediaIndex,
            availablePhotoUris = photoByUri.keys
        )
        assertEquals(listOf("p_bob", "p_charlie"), coWithAlice.map { it.person.id })
        assertEquals(listOf(2, 1), coWithAlice.map { it.sharedPhotoCount })
    }

    @Test
    fun searchByPersonAndLocationMatchesReverseGeocodedPlaceAndFolderFallback() {
        val aliceInKolkata = PeopleSearchEngine.filterPeoplePhotos(
            photoByUri = photoByUri,
            personMediaIndex = personMediaIndex,
            placeByUri = placeByUri,
            selectedPersonIds = listOf(alice.id),
            locationQuery = "Kolkata"
        )
        assertEquals(listOf(p2.uri, p1.uri), aliceInKolkata.map { it.uri })

        val aliceInGoaFolder = PeopleSearchEngine.filterPeoplePhotos(
            photoByUri = photoByUri,
            personMediaIndex = personMediaIndex,
            placeByUri = placeByUri,
            selectedPersonIds = listOf(alice.id),
            locationQuery = "Goa"
        )
        assertEquals(listOf(p4.uri), aliceInGoaFolder.map { it.uri })
    }

    @Test
    fun searchByPersonAndDateRangeFiltersInclusiveAndFallsBackToDateAdded() {
        val range2025FirstHalf = millis(2025, 1, 1, 0)..millis(2025, 6, 30, 23)
        val alice2025H1 = PeopleSearchEngine.filterPeoplePhotos(
            photoByUri = photoByUri,
            personMediaIndex = personMediaIndex,
            placeByUri = placeByUri,
            selectedPersonIds = listOf(alice.id),
            dateRangeMillis = range2025FirstHalf
        )
        assertEquals(listOf(p3.uri, p2.uri), alice2025H1.map { it.uri })

        val bobFeb2025 = PeopleSearchEngine.filterPeoplePhotos(
            photoByUri = photoByUri,
            personMediaIndex = personMediaIndex,
            placeByUri = placeByUri,
            selectedPersonIds = listOf(bob.id),
            dateRangeMillis = millis(2025, 2, 1, 0)..millis(2025, 2, 28, 23)
        )
        assertEquals(listOf(p5.uri), bobFeb2025.map { it.uri })
    }

    @Test
    fun parseQuerySupportsMultiPersonLocationAndDateRangeTogether() {
        val now = millis(2025, 12, 1)
        val knownPlaces = placeByUri.values.toSet()

        val multi = PeopleSearchEngine.parseQuery("Alice Roy and Bob Sen", allPeople, knownPlaces, now, utc)
        assertTrue(multi.triggersPhotoSearch)
        assertEquals(listOf(alice.id, bob.id), multi.matchedPeople.map { it.id })

        val personLoc = PeopleSearchEngine.parseQuery("Alice Roy in Kolkata", allPeople, knownPlaces, now, utc)
        assertTrue(personLoc.triggersPhotoSearch)
        assertEquals(listOf(alice.id), personLoc.matchedPeople.map { it.id })
        assertEquals("Kolkata", personLoc.locationQuery)

        val personDate = PeopleSearchEngine.parseQuery(
            "Alice Roy from 2025-01-01 to 2025-06-30",
            allPeople,
            knownPlaces,
            now,
            utc
        )
        assertTrue(personDate.triggersPhotoSearch)
        assertEquals(listOf(alice.id), personDate.matchedPeople.map { it.id })
        assertNotNull(personDate.dateRangeMillis)

        val combined = PeopleSearchEngine.parseQuery(
            "Alice Roy & Bob Sen in Darjeeling 2025",
            allPeople,
            knownPlaces,
            now,
            utc
        )
        assertTrue(combined.triggersPhotoSearch)
        assertEquals(listOf(alice.id, bob.id), combined.matchedPeople.map { it.id })
        assertEquals("Darjeeling", combined.locationQuery)
        assertNotNull(combined.dateRangeMillis)

        val filtered = PeopleSearchEngine.filterPeoplePhotos(
            photoByUri = photoByUri,
            personMediaIndex = personMediaIndex,
            placeByUri = placeByUri,
            selectedPersonIds = combined.matchedPeople.map { it.id },
            locationQuery = combined.locationQuery,
            dateRangeMillis = combined.dateRangeMillis
        )
        assertEquals(listOf(p3.uri), filtered.map { it.uri })
    }

    @Test
    fun singleNameQueryDoesNotTriggerPhotoSearchMode() {
        val single = PeopleSearchEngine.parseQuery("Alice", allPeople, placeByUri.values.toSet())
        assertFalse(single.triggersPhotoSearch)
    }

    @Test
    fun utcDatePickerSelectionConvertsToInclusiveLocalDayBounds() {
        val startUtc = millis(2025, 3, 1, 0)
        val endUtc = millis(2025, 3, 10, 0)
        val custom = PeopleDateRange.fromUtcDatePickerSelection(startUtc, endUtc, utc)
        val range = custom.toMillisRange(timeZone = utc)

        assertTrue(millis(2025, 3, 1, 0) in range)
        assertTrue(millis(2025, 3, 10, 23) in range)
        assertFalse(millis(2025, 3, 11, 0) in range)
    }

    @Test
    fun filterAndParseMatchAliasesRelationshipAndMeFlag() {
        val mePerson = PersonSummary(
            id = "p_me",
            displayName = "Amre",
            faceCount = 10,
            sampleUri = null,
            isNamed = true,
            isMe = true,
            aliases = "Emre, Salehin",
            relationship = "Self"
        )
        val momPerson = PersonSummary(
            id = "p_mom",
            displayName = "Rina",
            faceCount = 6,
            sampleUri = null,
            isNamed = true,
            relationship = "Mom"
        )
        val roster = listOf(mePerson, momPerson, bob)

        assertEquals(listOf("p_me"), PeopleSearchEngine.filterPeopleByName(roster, "me").map { it.id })
        assertEquals(listOf("p_me"), PeopleSearchEngine.filterPeopleByName(roster, "Emre").map { it.id })
        assertEquals(listOf("p_mom"), PeopleSearchEngine.filterPeopleByName(roster, "Mom").map { it.id })

        val parsed = PeopleSearchEngine.parseQuery(
            rawQuery = "me and Mom in Kolkata",
            people = roster,
            knownPlaces = setOf("Kolkata"),
            nowMillis = millis(2025, 12, 1),
            timeZone = utc
        )
        assertTrue(parsed.triggersPhotoSearch)
        assertEquals(listOf("p_me", "p_mom"), parsed.matchedPeople.map { it.id })
        assertEquals("Kolkata", parsed.locationQuery)
    }

    @Test
    fun buildPersonHighlightsAndGroupMediaByYearWorkDeterministically() {
        val faces = listOf(
            StoredFace(mediaUri = p1.uri, faceIndex = 0, clusterId = "c1", embedding = FloatArray(0), confidence = 0.70f, quality = 0.40f),
            StoredFace(mediaUri = p2.uri, faceIndex = 0, clusterId = "c1", embedding = FloatArray(0), confidence = 0.99f, quality = 0.95f),
            StoredFace(mediaUri = p3.uri, faceIndex = 0, clusterId = "c1", embedding = FloatArray(0), confidence = 0.85f, quality = 0.70f)
        )
        val highlights = PeopleSearchEngine.buildPersonHighlights(listOf(p1, p2, p3), faces, maxItems = 2)
        assertEquals(listOf(p2.uri, p3.uri), highlights.map { it.uri })

        val byYear = PeopleSearchEngine.groupPersonMediaByYear(listOf(p1, p2, p3), timeZone = utc)
        assertEquals(listOf(2025, 2024), byYear.map { it.year })
        assertEquals(2, byYear.first().media.size)
    }

    @Test
    fun parseQueryCombinesExplicitYearAndMonthWithoutEmptyRange() {
        val now = millis(2026, 12, 1)
        val parsed = PeopleSearchEngine.parseQuery(
            rawQuery = "Alice Roy year:2024 month:mar",
            people = allPeople,
            knownPlaces = placeByUri.values.toSet(),
            nowMillis = now,
            timeZone = utc
        )
        assertNotNull(parsed.dateRangeMillis)
        val range = parsed.dateRangeMillis!!
        assertTrue(range.first <= range.last)
        assertTrue(millis(2024, 3, 15) in range)
        assertFalse(millis(2025, 3, 15) in range)
    }
}
