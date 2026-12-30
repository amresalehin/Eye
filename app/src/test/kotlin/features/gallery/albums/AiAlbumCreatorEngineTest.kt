package com.amresalehin.emre.gallery.albums

import com.amresalehin.emre.core.catalog.CustomAlbum
import com.amresalehin.emre.core.catalog.MediaItem
import com.amresalehin.emre.search.MediaTypeFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AiAlbumCreatorEngineTest {

    private fun fakeMedia(
        uri: String,
        takenMillis: Long = 1000L,
        relativePath: String = "DCIM/Camera/",
        name: String = "$uri.jpg",
        width: Int = 1000,
        height: Int = 1000,
        sizeBytes: Long = 1024L,
        isVideo: Boolean = false
    ): MediaItem = MediaItem(
        id = uri.hashCode().toLong(),
        uri = uri,
        name = name,
        mimeType = if (isVideo) "video/mp4" else "image/jpeg",
        dateAddedSeconds = takenMillis / 1000L,
        dateTakenMillis = takenMillis,
        sizeBytes = sizeBytes,
        width = width,
        height = height,
        relativePath = relativePath,
        isVideo = isVideo
    )

    @Test
    fun deriveFallbackAlbumTitle_stripsLeadingActionAndMediaFiller() {
        assertEquals(
            "Sunset Beach Goa",
            AiAlbumCreatorEngine.deriveFallbackAlbumTitle("Create an album of photos from sunset beach goa!")
        )
        assertEquals(
            "Receipts and Bills 2025",
            AiAlbumCreatorEngine.deriveFallbackAlbumTitle("make album for receipts and bills 2025")
        )
        assertEquals(
            "Smart Album",
            AiAlbumCreatorEngine.deriveFallbackAlbumTitle("   ")
        )
    }

    @Test
    fun parseAiAlbumPlanJson_parsesMarkdownFencedJsonAndMatchesParent() {
        val existing = listOf(
            CustomAlbum(id = "1", name = "Trips", parentPath = ""),
            CustomAlbum(id = "2", name = "India", parentPath = "Trips")
        )
        val raw = """
            ```json
            {
              "albumName": "Goa Sunsets",
              "parentPath": "Trips / India",
              "queries": ["goa sunset beach", "golden hour ocean"],
              "mediaType": "photos",
              "favoritesOnly": true
            }
            ```
        """.trimIndent()

        val plan = AiAlbumCreatorEngine.parseAiAlbumPlanJson(raw, "goa sunsets", existing)
        assertTrue(plan.usedLlm)
        assertEquals("Goa Sunsets", plan.albumName)
        assertEquals("Trips / India", plan.parentPath)
        assertEquals(listOf("goa sunset beach", "golden hour ocean"), plan.queries)
        assertEquals(MediaTypeFilter.PHOTOS, plan.mediaType)
        assertTrue(plan.favoritesOnly)
    }

    @Test
    fun parseAiAlbumPlanJson_fallsBackGracefullyOnInvalidJson() {
        val plan = AiAlbumCreatorEngine.parseAiAlbumPlanJson(
            rawResponse = "Sure, I can help with that!",
            fallbackPrompt = "make an album of mountain hikes",
            existingAlbums = emptyList()
        )
        assertFalse(plan.usedLlm)
        assertEquals("Mountain Hikes", plan.albumName)
        assertEquals(listOf("make an album of mountain hikes"), plan.queries)
        assertEquals(MediaTypeFilter.ALL, plan.mediaType)
        assertFalse(plan.favoritesOnly)
    }

    @Test
    fun fuseRankedResults_prioritizesItemsMatchingMultipleQueries() {
        val a = fakeMedia("content://a", 100L)
        val b = fakeMedia("content://b", 200L)
        val c = fakeMedia("content://c", 300L)

        // b appears in both lists (1/62 + 1/61), a is rank 0 (1/61), c is rank 1 (1/62)
        val fused = AiAlbumCreatorEngine.fuseRankedResults(
            listOf(
                listOf(a, b),
                listOf(b, c)
            )
        )
        assertEquals(listOf("content://b", "content://a", "content://c"), fused.map { it.uri })

        // When single-query items tie on rank (both rank 0 -> 1/61), newer timestamp wins
        val tied = AiAlbumCreatorEngine.fuseRankedResults(
            listOf(
                listOf(a, b),
                listOf(c, b)
            )
        )
        assertEquals(listOf("content://b", "content://c", "content://a"), tied.map { it.uri })
    }

    @Test
    fun deduplicateBursts_keepsHighestResolutionFrameWithinWindow() {
        val burstLow = fakeMedia("content://b1", takenMillis = 10_000L, width = 800, height = 600, sizeBytes = 500L)
        val burstHigh = fakeMedia("content://b2", takenMillis = 11_200L, width = 4000, height = 3000, sizeBytes = 5_000L)
        val separate = fakeMedia("content://b3", takenMillis = 30_000L, width = 1200, height = 900, sizeBytes = 1_000L)

        val deduped = AiAlbumCreatorEngine.deduplicateBursts(listOf(burstLow, burstHigh, separate))
        assertEquals(listOf("content://b2", "content://b3"), deduped.map { it.uri })
    }

    @Test
    fun applyRefinements_filtersScreenshotsAndSortsChronologically() {
        val shot = fakeMedia("content://shot", takenMillis = 5_000L, relativePath = "Pictures/Screenshots/", name = "Screenshot_1.png")
        val oldPhoto = fakeMedia("content://old", takenMillis = 1_000L)
        val newPhoto = fakeMedia("content://new", takenMillis = 9_000L)

        val refined = AiAlbumCreatorEngine.applyRefinements(
            items = listOf(oldPhoto, shot, newPhoto),
            options = AiAlbumRefineOptions(
                excludeScreenshots = true,
                chronologicalSort = true
            ),
            favourites = emptySet()
        )
        assertEquals(listOf("content://new", "content://old"), refined.map { it.uri })
        assertTrue(AiAlbumCreatorEngine.isScreenshotMedia(shot))
        assertFalse(AiAlbumCreatorEngine.isScreenshotMedia(oldPhoto))
    }

    @Test
    fun customAlbum_isSmartAlbumReflectsSavedDescription() {
        val staticAlbum = CustomAlbum(id = "1", name = "Vacation")
        val smartAlbum = CustomAlbum(id = "2", name = "Receipts", aiDescription = "receipts and invoices", autoSync = true)
        assertFalse(staticAlbum.isSmartAlbum)
        assertTrue(smartAlbum.isSmartAlbum)
    }
}
