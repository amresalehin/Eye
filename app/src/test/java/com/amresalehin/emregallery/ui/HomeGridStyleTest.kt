package com.amresalehin.emregallery.ui

import androidx.compose.ui.unit.dp
import com.amresalehin.emregallery.data.MediaItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeGridStyleTest {

    private fun sampleItem(
        id: Long,
        width: Int,
        height: Int,
        orientationDegrees: Int = 0
    ) = MediaItem(
        id = id,
        uri = "content://media/$id",
        name = "IMG_$id.jpg",
        mimeType = "image/jpeg",
        dateAddedSeconds = 1_700_000_000L + id,
        dateTakenMillis = 1_700_000_000_000L + id,
        sizeBytes = 1024L,
        width = width,
        height = height,
        relativePath = "DCIM/Camera",
        isVideo = false,
        orientationDegrees = orientationDegrees
    )

    @Test
    fun normalizesCanonicalGridStyles() {
        assertEquals("square", normalizeHomeGridStyle("square"))
        assertEquals("masonry", normalizeHomeGridStyle("masonry"))
        assertEquals("mosaic", normalizeHomeGridStyle("mosaic"))
    }

    @Test
    fun acceptsLegacyGridStyleAliases() {
        assertEquals("square", normalizeHomeGridStyle("grid"))
    }

    @Test
    fun fallsBackToThePersistedDefaultForUnknownValues() {
        assertEquals("square", normalizeHomeGridStyle(""))
        assertEquals("square", normalizeHomeGridStyle("unknown"))
    }

    @Test
    fun trueMediaAspectRatioRespectsDimensionsAndVideoRotation() {
        assertEquals(16f / 9f, trueMediaAspectRatio(sampleItem(1, 1920, 1080)), 0.001f)
        assertEquals(9f / 16f, trueMediaAspectRatio(sampleItem(2, 1080, 1920)), 0.001f)
        assertEquals(9f / 16f, trueMediaAspectRatio(sampleItem(3, 1920, 1080, orientationDegrees = 90)), 0.001f)
        assertEquals(1f, trueMediaAspectRatio(sampleItem(4, 0, 0)), 0.001f)
        assertEquals(4.0f, trueMediaAspectRatio(sampleItem(5, 8000, 500)), 0.001f)
        assertEquals(0.25f, trueMediaAspectRatio(sampleItem(6, 500, 8000)), 0.001f)
    }

    @Test
    fun packTrueMosaicRowsPreservesOrderAndAdaptsRowCountsByAspectRatio() {
        val items = listOf(
            sampleItem(1, 1600, 900),   // 1.78
            sampleItem(2, 1600, 900),   // 1.78 -> row 1 has 2 wide items
            sampleItem(3, 900, 1600),   // 0.56
            sampleItem(4, 900, 1600),   // 0.56
            sampleItem(5, 900, 1600),   // 0.56
            sampleItem(6, 900, 1600),   // 0.56
            sampleItem(7, 900, 1600)    // 0.56 -> row 2 packs portraits together
        )

        val rows = packTrueMosaicRows(items, columns = 3)
        assertEquals(items, rows.flatten())
        assertEquals(2, rows[0].size)
        assertTrue(rows[1].size >= 4)
    }

    @Test
    fun computeTrueMosaicRowGeometryPreservesAspectRatioWithoutStretchingSparseTail() {
        val fullRow = listOf(
            sampleItem(1, 1600, 900),
            sampleItem(2, 900, 1600),
            sampleItem(3, 1200, 1600)
        )
        val fullGeometry = computeTrueMosaicRowGeometry(
            items = fullRow,
            containerWidth = 360.dp,
            columns = 3,
            isLastRowInGroup = false
        )
        assertTrue(fullGeometry.fillWidth)
        val totalGap = 8f
        val aspectSum = fullGeometry.aspectRatios.sum()
        val expectedHeight = (360f - totalGap) / aspectSum
        assertEquals(expectedHeight, fullGeometry.rowHeight.value, 0.05f)

        val sparseTail = listOf(sampleItem(4, 900, 1600))
        val tailGeometry = computeTrueMosaicRowGeometry(
            items = sparseTail,
            containerWidth = 360.dp,
            columns = 3,
            isLastRowInGroup = true
        )
        assertFalse(tailGeometry.fillWidth)
        assertTrue(tailGeometry.rowHeight.value < 150f)
    }
}
