package com.amresalehin.emregallery.gallery.home

import androidx.compose.ui.unit.dp
import com.amresalehin.emregallery.core.catalog.MediaItem
import org.junit.Assert.assertEquals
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
    fun packTrueMosaicRowsPreservesOrderAndAvoidsSingleItemOrphans() {
        val items = (1L..6L).map { id -> sampleItem(id, 1600, 900) }
        val blocks = packTrueMosaicRows(items, columns = 3)
        assertEquals(items, blocks.flatten())
        assertEquals(2, blocks.size)
        assertEquals(3, blocks[0].size)
        assertEquals(3, blocks[1].size)
    }

    @Test
    fun computeTrueMosaicQuiltLayoutCreatesTrue2DTilesPreservingAspectRatio() {
        val mixed = listOf(
            sampleItem(1, 1000, 1500),  // 0.67 portrait
            sampleItem(2, 1500, 1000),  // 1.50 landscape
            sampleItem(3, 1000, 1000),  // 1.00 square
            sampleItem(4, 900, 1600),   // 0.56 portrait
            sampleItem(5, 1600, 900)    // 1.78 landscape
        )
        val quilt = computeTrueMosaicQuiltLayout(
            items = mixed,
            containerWidth = 360.dp,
            columns = 3,
            blockIndex = 0,
            isLastBlockInGroup = false
        )
        assertEquals(mixed.size, quilt.tiles.size)
        // True 2D layout: neither all tiles share the same y (horizontal strip)
        // nor all tiles share the same width (uniform vertical column lanes).
        val distinctYs = quilt.tiles.map { it.y.value.toInt() }.toSet()
        val distinctWidths = quilt.tiles.map { it.width.value.toInt() }.toSet()
        assertTrue("Expected multiple vertical offsets in 2D quilt", distinctYs.size >= 2)
        assertTrue("Expected varied tile widths in 2D quilt", distinctWidths.size >= 2)

        // Every tile preserves its true aspect ratio within tight gap tolerance (< 5%).
        quilt.tiles.forEach { tile ->
            val renderedRatio = tile.width.value / tile.height.value
            val relativeError = kotlin.math.abs(renderedRatio - tile.trueAspectRatio) / tile.trueAspectRatio
            assertTrue("Tile ${tile.item.id} aspect ratio drift too high: $relativeError", relativeError < 0.05f)
        }
    }
}
