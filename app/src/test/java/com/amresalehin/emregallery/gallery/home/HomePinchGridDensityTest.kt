package com.amresalehin.emregallery.gallery.home

import com.amresalehin.emregallery.core.catalog.MediaItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomePinchGridDensityTest {

    private fun sampleItem(id: Long) = MediaItem(
        id = id,
        uri = "content://media/$id",
        name = "IMG_$id.jpg",
        mimeType = "image/jpeg",
        dateAddedSeconds = 1_700_000_000L + id,
        dateTakenMillis = 1_700_000_000_000L + id,
        sizeBytes = 1024L,
        width = 1080,
        height = 1080,
        relativePath = "DCIM/Camera",
        isVideo = false
    )

    @Test
    fun pinchInIncreasesColumnCountAndResetsZoom() {
        val mid = computePinchGridStep(currentColumns = 3, accumulatedZoom = 1f, zoomChange = 0.90f)
        assertFalse(mid.stepped)
        assertEquals(3, mid.columns)

        val stepped = computePinchGridStep(currentColumns = mid.columns, accumulatedZoom = mid.remainingZoom, zoomChange = 0.90f)
        assertTrue(stepped.stepped)
        assertEquals(4, stepped.columns)
        assertEquals(1f, stepped.remainingZoom, 0.0001f)
    }

    @Test
    fun spreadOutDecreasesColumnCountAndResetsZoom() {
        val stepped = computePinchGridStep(currentColumns = 3, accumulatedZoom = 1f, zoomChange = 1.25f)
        assertTrue(stepped.stepped)
        assertEquals(2, stepped.columns)
        assertEquals(1f, stepped.remainingZoom, 0.0001f)
    }

    @Test
    fun boundaryPinchDoesNotAccumulateReverseDebt() {
        val atMax = computePinchGridStep(currentColumns = 6, accumulatedZoom = 1f, zoomChange = 0.70f)
        assertFalse(atMax.stepped)
        assertEquals(6, atMax.columns)
        assertEquals(1f, atMax.remainingZoom, 0.0001f)

        val atMin = computePinchGridStep(currentColumns = 1, accumulatedZoom = 1f, zoomChange = 1.50f)
        assertFalse(atMin.stepped)
        assertEquals(1, atMin.columns)
        assertEquals(1f, atMin.remainingZoom, 0.0001f)
    }

    @Test
    fun ignoresInvalidZoomValues() {
        val nanStep = computePinchGridStep(currentColumns = 3, accumulatedZoom = 1.05f, zoomChange = Float.NaN)
        assertFalse(nanStep.stepped)
        assertEquals(3, nanStep.columns)
        assertEquals(1.05f, nanStep.remainingZoom, 0.0001f)

        val zeroStep = computePinchGridStep(currentColumns = 3, accumulatedZoom = 1.05f, zoomChange = 0f)
        assertFalse(zeroStep.stepped)
        assertEquals(3, zeroStep.columns)
        assertEquals(1.05f, zeroStep.remainingZoom, 0.0001f)
    }

    @Test
    fun resolveAnchoredLazyListIndexAccountsForBannerHeadersAndCollapsedGroups() {
        val g1Items = listOf(sampleItem(1), sampleItem(2), sampleItem(3))
        val g2Items = listOf(sampleItem(4), sampleItem(5))
        val g1 = DayGroup(dayKey = 1_797_206_400_000L, dayLabel = "Today", items = g1Items)
        val g2 = DayGroup(dayKey = 1_797_120_000_000L, dayLabel = "Yesterday", items = g2Items)
        val groupedRows = listOf(
            g1 to listOf(listOf(g1Items[0], g1Items[1]), listOf(g1Items[2])),
            g2 to listOf(listOf(g2Items[0], g2Items[1]))
        )

        // With no banner and all expanded:
        // 0: Today header, 1: g1 row 0, 2: g1 row 1, 3: Yesterday header, 4: g2 row 0
        assertEquals(
            4,
            resolveAnchoredLazyListIndex(
                groupedRows = groupedRows,
                collapsedGroupLabels = emptySet(),
                hasTopAlbumBanner = false,
                anchorUri = "content://media/5"
            )
        )

        // With banner (+1) and Today collapsed (-2 rows):
        // 0: banner, 1: Today header, 2: Yesterday header, 3: g2 row 0
        assertEquals(
            3,
            resolveAnchoredLazyListIndex(
                groupedRows = groupedRows,
                collapsedGroupLabels = setOf("Today"),
                hasTopAlbumBanner = true,
                anchorUri = "content://media/5"
            )
        )
    }
}
