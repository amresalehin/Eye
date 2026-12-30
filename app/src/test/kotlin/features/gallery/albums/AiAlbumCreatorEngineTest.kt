package com.amresalehin.emre.gallery.albums

import com.amresalehin.emre.core.catalog.CustomAlbum
import com.amresalehin.emre.core.catalog.MediaItem
import com.amresalehin.emre.search.MediaTypeFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
              "excludeQueries": ["screenshots"],
              "mediaType": "photos",
              "favoritesOnly": true,
              "requiresLlmJudge": true
            }
            ```
        """.trimIndent()

        val plan = AiAlbumCreatorEngine.parseAiAlbumPlanJson(raw, "goa sunsets without screenshots", existing)
        assertTrue(plan.usedLlm)
        assertEquals("Goa Sunsets", plan.albumName)
        assertEquals("Trips / India", plan.parentPath)
        assertEquals(listOf("goa sunset beach", "golden hour ocean"), plan.queries)
        assertEquals(listOf("screenshots"), plan.excludeQueries)
        assertEquals(MediaTypeFilter.PHOTOS, plan.mediaType)
        assertTrue(plan.favoritesOnly)
        assertTrue(plan.requiresLlmJudge)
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

    @Test
    fun computePrototypeVector_pushesAwayFromNegativeExemplars() {
        val pos1 = floatArrayOf(1f, 0f, 0f)
        val pos2 = floatArrayOf(0.8f, 0.6f, 0f)
        val neg = floatArrayOf(0f, 1f, 0f)

        val proto = AiAlbumCreatorEngine.computePrototypeVector(
            positiveVectors = listOf(pos1, pos2),
            negativeVectors = listOf(neg),
            negativeWeight = 0.5f
        )
        assertNotNull(proto)
        // Positive x-axis dominates; y-axis is pulled down by negative exemplar
        assertTrue(proto!![0] > 0.9f)
        assertTrue(proto[1] < 0f)
    }

    @Test
    fun needsLogicVerification_detectsNegationAndThresholdsOnly() {
        assertTrue(AiAlbumCreatorEngine.needsLogicVerification("beach photos without people"))
        assertTrue(AiAlbumCreatorEngine.needsLogicVerification("receipts over ₹5000"))
        assertTrue(AiAlbumCreatorEngine.needsLogicVerification("unpaid invoices from 2025"))
        assertFalse(AiAlbumCreatorEngine.needsLogicVerification("goa sunset beach"))
        assertFalse(AiAlbumCreatorEngine.needsLogicVerification("photos with family"))
    }

    @Test
    fun parseLlmJudgeApprovedIds_parsesObjectAndArrayFormatsSafely() {
        val fromObj = AiAlbumCreatorEngine.parseLlmJudgeApprovedIds(
            rawResponse = "```json\n{\"keep\": [0, 2, 99, -1]}\n```",
            maxIndex = 4
        )
        assertEquals(setOf(0, 2), fromObj)

        val fromArr = AiAlbumCreatorEngine.parseLlmJudgeApprovedIds(
            rawResponse = "[1, 3]",
            maxIndex = 3
        )
        assertEquals(setOf(1, 3), fromArr)
    }

    @Test
    fun applyScoreCutoff_enforcesStrictnessAndHardExclusions() {
        val high = fakeMedia("content://high", 300L)
        val mid = fakeMedia("content://mid", 200L)
        val low = fakeMedia("content://low", 100L)
        val rejected = fakeMedia("content://rejected", 400L)

        val scored = listOf(high to 0.72f, mid to 0.44f, low to 0.22f, rejected to 0.95f)

        val strict = AiAlbumCreatorEngine.applyScoreCutoff(scored, AiAlbumStrictness.STRICT, setOf("content://rejected"))
        assertEquals(listOf("content://high"), strict.map { it.first.uri })

        val balanced = AiAlbumCreatorEngine.applyScoreCutoff(scored, AiAlbumStrictness.BALANCED, setOf("content://rejected"))
        assertEquals(listOf("content://high", "content://mid"), balanced.map { it.first.uri })

        val broad = AiAlbumCreatorEngine.applyScoreCutoff(scored, AiAlbumStrictness.BROAD, setOf("content://rejected"))
        assertEquals(listOf("content://high", "content://mid", "content://low"), broad.map { it.first.uri })
    }

    @Test
    fun clusterTripEvents_unifiesCrossMonthTripAndSplitsDistantEvents() {
        val hour = 3_600_000L
        val jan31 = 1_738_300_000_000L
        val feb1 = jan31 + 18 * hour
        val weekLater = jan31 + 7 * 24 * hour

        val clusters = AiAlbumCreatorEngine.clusterTripEvents(
            listOf(
                GeoTaggedMedia(fakeMedia("content://g1", jan31), 15.2993, 74.1240, "Goa", jan31),
                GeoTaggedMedia(fakeMedia("content://g2", feb1), 15.3100, 74.1300, "Goa", feb1),
                GeoTaggedMedia(fakeMedia("content://k1", weekLater), 22.5726, 88.3639, "Kolkata", weekLater)
            )
        )
        assertEquals(2, clusters.size)
        assertEquals(listOf("content://g1", "content://g2"), clusters[0].map { it.item.uri })
        assertEquals(listOf("content://k1"), clusters[1].map { it.item.uri })
    }
}
