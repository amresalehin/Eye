package com.amresalehin.emregallery

import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.ui.groupMediaByFolder
import org.junit.Assert.assertEquals
import org.junit.Test

class FolderSortOrderTest {

    private fun item(id: Long, path: String, date: Long): MediaItem = MediaItem(
        id = id,
        uri = "content://media/$id",
        name = "item_$id.jpg",
        mimeType = "image/jpeg",
        dateAddedSeconds = date / 1_000L,
        dateTakenMillis = date,
        sizeBytes = 1_024L,
        width = 100,
        height = 100,
        relativePath = "$path/item_$id.jpg",
        isVideo = false
    )

    private val media = listOf(
        item(1L, "Pictures/Zeta", 300L),
        item(2L, "DCIM/Camera", 100L),
        item(3L, "Downloads/Camera", 200L),
        item(4L, "Pictures/Zeta", 400L),
        item(5L, "DCIM/Camera", 500L)
    )

    @Test
    fun sameNamedFoldersRemainSeparateAndSortAlphabetically() {
        val groups = groupMediaByFolder(media, "name_asc")
        assertEquals(listOf("Camera", "Camera", "Zeta"), groups.map { it.dayLabel })
        assertEquals(listOf(2L, 5L), groups[0].items.map { it.id })
        assertEquals(listOf(3L), groups[1].items.map { it.id })
    }

    @Test
    fun folderSortDoesNotChangeMediaOrderWithinEachGroup() {
        val groups = groupMediaByFolder(media, "name_desc")
        assertEquals(listOf("Zeta", "Camera", "Camera"), groups.map { it.dayLabel })
        assertEquals(listOf(1L, 4L), groups.first().items.map { it.id })
    }

    @Test
    fun newestAndOldestUseFolderMediaTimestamps() {
        assertEquals(
            listOf("DCIM/Camera", "Pictures/Zeta", "Downloads/Camera"),
            groupMediaByFolder(media, "newest").map { group ->
                when (group.dayLabel to group.items.first().id) {
                    "Camera" to 2L -> "DCIM/Camera"
                    "Camera" to 3L -> "Downloads/Camera"
                    else -> "Pictures/Zeta"
                }
            }
        )
        assertEquals(
            listOf(2L, 3L, 1L),
            groupMediaByFolder(media, "oldest").map { it.items.first().id }
        )
    }

    @Test
    fun itemCountSortUsesFolderSize() {
        assertEquals(
            listOf(2L, 1L, 3L),
            groupMediaByFolder(media, "most_items").map { it.items.first().id }
        )
        assertEquals(
            listOf(3L, 2L, 1L),
            groupMediaByFolder(media, "fewest_items").map { it.items.first().id }
        )
    }
}
