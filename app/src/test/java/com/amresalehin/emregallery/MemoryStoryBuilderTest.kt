package com.amresalehin.emregallery

import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.data.MemoryStoryBuilder
import com.amresalehin.emregallery.data.ProactiveSignalInput
import com.amresalehin.emregallery.data.StoryKind
import com.amresalehin.emregallery.data.StoryLocation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryStoryBuilderTest {
    private fun item(id: Long, time: Long) = MediaItem(
        id = id,
        uri = "content://media/external/images/media/$id",
        name = "IMG_$id.jpg",
        mimeType = "image/jpeg",
        dateAddedSeconds = time / 1000L,
        dateTakenMillis = time,
        sizeBytes = 1024L,
        width = 1600,
        height = 1200,
        relativePath = "DCIM/Camera",
        isVideo = false
    )

    @Test
    fun createsSeparateStoriesForDistinctLocationEvents() {
        val start = 1_735_689_600_000L
        val firstEvent = (1L..6L).map { item(it, start + it * 5L * 60L * 1000L) }
        val secondEvent = (7L..12L).map { item(it, start + 7L * 24L * 60L * 60L * 1000L + it * 5L * 60L * 1000L) }
        val allItems = firstEvent + secondEvent
        val locations = buildMap {
            firstEvent.forEach { put(it.uri, StoryLocation(48.8566, 2.3522)) }
            secondEvent.forEach { put(it.uri, StoryLocation(51.5072, -0.1276)) }
        }
        val places = buildMap {
            firstEvent.forEach { put(it.uri, "Paris") }
            secondEvent.forEach { put(it.uri, "London") }
        }

        val stories = MemoryStoryBuilder.build(
            source = allItems,
            locations = locations,
            cachedPlaceNames = places
        )

        assertEquals(2, stories.size)
        assertEquals(setOf("At Paris", "At London"), stories.map { it.title }.toSet())
        assertEquals(6, stories[0].items.size)
        assertEquals(6, stories[1].items.size)
    }

    @Test
    fun doesNotTurnAnOrdinaryDateBucketIntoAStory() {
        val start = 1_735_689_600_000L
        val ordinaryDay = (1L..8L).map { item(it, start + it * 10L * 60L * 1000L) }

        val stories = MemoryStoryBuilder.build(source = ordinaryDay, locations = emptyMap())

        assertTrue(stories.isEmpty())
    }

    @Test
    fun usesNamedPeopleAsStoryContext() {
        val start = 1_735_689_600_000L
        val event = (1L..6L).map { item(it, start + it * 10L * 60L * 1000L) }
        val people = event.take(4).associate { it.uri to setOf("Alice") }

        val stories = MemoryStoryBuilder.build(
            source = event,
            locations = emptyMap(),
            peopleByUri = people
        )

        assertEquals(1, stories.size)
        assertEquals("With Alice", stories.single().title)
    }

    @Test
    fun usesMeaningfulUserTagsInsteadOfDates() {
        val start = 1_735_689_600_000L
        val event = (1L..6L).map { item(it, start + it * 10L * 60L * 1000L) }
        val tags = event.take(5).associate { it.uri to setOf("birthday_party") }

        val stories = MemoryStoryBuilder.build(
            source = event,
            locations = emptyMap(),
            tagsByUri = tags
        )

        assertEquals(1, stories.size)
        assertEquals("Birthday Party moments", stories.single().title)
    }

    @Test
    fun buildsProactiveDigestsAndExcludesMutedAndFreshMedia() {
        val now = 1_765_000_000_000L
        val tenDaysAgo = now - 10L * 24L * 60L * 60L * 1000L
        val oneHourAgo = now - 60L * 60L * 1000L

        val receipt = item(101L, tenDaysAgo)
        val whiteboard = item(102L, tenDaysAgo)
        val mutedMeme = item(103L, tenDaysAgo)
        val freshReceipt = item(104L, oneHourAgo)

        val signals = mapOf(
            receipt.uri to ProactiveSignalInput(
                ocrText = "Electricity bill invoice due 15 Dec total Rs 2450",
                aiCategory = "receipt"
            ),
            whiteboard.uri to ProactiveSignalInput(
                aiDescription = "Neurology ward whiteboard differential diagnosis",
                groundedClaims = listOf("Whiteboard from Neurology ward", "Differential diagnosis protocol"),
                isPinnedOrVerified = true
            ),
            mutedMeme.uri to ProactiveSignalInput(
                ocrText = "invoice deadline meme"
            ),
            freshReceipt.uri to ProactiveSignalInput(
                ocrText = "receipt due tomorrow"
            )
        )

        val digests = MemoryStoryBuilder.buildProactiveDigests(
            source = listOf(receipt, whiteboard, mutedMeme, freshReceipt),
            signalsByUri = signals,
            mutedUris = setOf(mutedMeme.uri),
            nowMillis = now
        )

        val actionable = digests.first { it.kind == StoryKind.ACTIONABLE_DIGEST }
        val important = digests.first { it.kind == StoryKind.IMPORTANT_DIGEST }
        val interesting = digests.first { it.kind == StoryKind.INTERESTING_DIGEST }

        assertEquals(listOf(receipt.uri), actionable.items.map { it.uri })
        assertTrue(whiteboard.uri in important.items.map { it.uri })
        assertEquals(listOf(whiteboard.uri), interesting.items.map { it.uri })
    }
}
