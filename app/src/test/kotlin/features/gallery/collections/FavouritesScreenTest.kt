package com.amresalehin.emregallery.gallery.collections

import com.amresalehin.emregallery.core.catalog.MediaItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import com.amresalehin.emregallery.gallery.locked.*

class FavouritesScreenTest {

    private fun media(
        id: Long,
        name: String,
        dateTakenMillis: Long = 0L,
        dateAddedSeconds: Long = 0L,
        sizeBytes: Long = 0L,
        relativePath: String = "Pictures/Camera/"
    ) = MediaItem(
        id = id,
        uri = "content://media/$id",
        name = name,
        mimeType = "image/jpeg",
        dateAddedSeconds = dateAddedSeconds,
        dateTakenMillis = dateTakenMillis,
        sizeBytes = sizeBytes,
        width = 1200,
        height = 800,
        relativePath = relativePath,
        isVideo = false
    )

    @Test
    fun sortFavouriteItems_usesSelectedSortOrder() {
        val older = media(1, "zeta.jpg", dateTakenMillis = 1_000L, sizeBytes = 100L)
        val newer = media(2, "alpha.jpg", dateTakenMillis = 3_000L, sizeBytes = 300L)

        assertEquals(
            listOf(newer, older),
            sortFavouriteItems(listOf(older, newer), "date_taken_desc")
        )
        assertEquals(
            listOf(older, newer),
            sortFavouriteItems(listOf(newer, older), "name_desc")
        )
        assertEquals(
            listOf(older, newer),
            sortFavouriteItems(listOf(newer, older), "size_asc")
        )
    }

    @Test
    fun groupFavouriteItems_supportsFoldersAndInitials() {
        val camera = media(1, "alpha.jpg", relativePath = "Pictures/Camera/")
        val downloads = media(2, "beta.jpg", relativePath = "Download/")

        assertEquals(2, groupFavouriteItems(listOf(camera, downloads), "folder").size)
        assertEquals(
            listOf("A", "B"),
            groupFavouriteItems(listOf(camera, downloads), "initial").map { it.title }
        )
    }

    @Test
    fun groupFavouriteItems_noneKeepsItemsUngrouped() {
        val items = listOf(media(1, "alpha.jpg"), media(2, "beta.jpg"))

        val sections = groupFavouriteItems(items, "none")

        assertEquals(1, sections.size)
        assertEquals(null, sections.single().title)
        assertEquals(items, sections.single().items)
        assertTrue(sections.single().key == "all")
    }
}
