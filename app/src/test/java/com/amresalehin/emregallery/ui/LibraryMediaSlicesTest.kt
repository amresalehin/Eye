package com.amresalehin.emregallery.ui

import com.amresalehin.emregallery.data.MediaItem
import org.junit.Assert.assertEquals
import org.junit.Test

class LibraryMediaSlicesTest {
    private fun item(id: Long, name: String, video: Boolean = false, trashed: Boolean = false, dateAddedSeconds: Long = 0L) =
        MediaItem(
            id = id,
            uri = "content://media/$id",
            name = name,
            mimeType = if (video) "video/mp4" else "image/jpeg",
            dateAddedSeconds = dateAddedSeconds,
            dateTakenMillis = 0L,
            sizeBytes = 10L,
            width = 10,
            height = 10,
            relativePath = "Pictures/",
            isVideo = video,
            isTrashed = trashed
        )

    @Test
    fun buildsDestinationSlicesWithoutOverlappingHiddenTrashOrArchiveItems() {
        val media = listOf(
            item(1, "favourite.jpg", dateAddedSeconds = 1_000L),
            item(2, "clip.mp4", video = true, dateAddedSeconds = 1_000L),
            item(3, "trashed.jpg", trashed = true),
            item(4, "hidden.jpg"),
            item(5, "archived.jpg"),
            item(6, "in-bin.jpg"),
            item(7, "hidden-favourite.jpg")
        )
        val slices = buildLibraryMediaSlices(
            media = media,
            hidden = setOf("content://media/4", "content://media/7"),
            inBin = setOf("content://media/6"),
            archive = setOf("content://media/5"),
            favourites = setOf("content://media/1", "content://media/7"),
            nowMillis = 1_000_000L
        )
        assertEquals(listOf(1L, 2L), slices.available.map { it.id })
        assertEquals(listOf(1L), slices.favourites.map { it.id })
        assertEquals(listOf(2L), slices.videos.map { it.id })
        assertEquals(listOf(1L, 2L), slices.recentlyAdded.map { it.id })
        assertEquals(listOf(3L, 6L), slices.bin.map { it.id })
        assertEquals(listOf(4L, 7L), slices.locked.map { it.id })
        assertEquals(listOf(5L), slices.archived.map { it.id })
    }

    @Test
    fun emptyMediaProducesEmptySlices() {
        val slices = buildLibraryMediaSlices(emptyList(), emptySet(), emptySet(), emptySet(), emptySet(), 1_000_000L)
        assertEquals(0, slices.available.size)
        assertEquals(0, slices.bin.size)
        assertEquals(0, slices.locked.size)
    }
}
