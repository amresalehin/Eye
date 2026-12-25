package com.amresalehin.emregallery.gallery.viewer

import com.amresalehin.emregallery.intelligence.ocr.OcrPoint
import com.amresalehin.emregallery.intelligence.ocr.OcrTextBox
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ViewerTextSelectionGeometryTest {

    @Test
    fun computeFittedImageRectCentersLandscapeAndPortraitPhotos() {
        // Landscape 2000x1000 inside 1000x2000 portrait screen -> width=1000, height=500, top=750
        val landscape = ViewerTextSelectionGeometry.computeFittedImageRect(1000f, 2000f, 2000, 1000)
        assertEquals(0f, landscape.left, 0.01f)
        assertEquals(750f, landscape.top, 0.01f)
        assertEquals(1000f, landscape.width, 0.01f)
        assertEquals(500f, landscape.height, 0.01f)

        // Portrait 1000x2000 inside 2000x1000 landscape screen -> width=500, height=1000, left=750
        val portrait = ViewerTextSelectionGeometry.computeFittedImageRect(2000f, 1000f, 1000, 2000)
        assertEquals(750f, portrait.left, 0.01f)
        assertEquals(0f, portrait.top, 0.01f)
        assertEquals(500f, portrait.width, 0.01f)
        assertEquals(1000f, portrait.height, 0.01f)
    }

    @Test
    fun hitTestDetectsTapInsideNormalizedPolygonAndIgnoresOutside() {
        val rect = FittedImageRect(left = 100f, top = 200f, width = 400f, height = 200f)
        val boxes = listOf(
            OcrTextBox(
                text = "Line One",
                points = listOf(
                    OcrPoint(0.1f, 0.1f),
                    OcrPoint(0.5f, 0.1f),
                    OcrPoint(0.5f, 0.3f),
                    OcrPoint(0.1f, 0.3f)
                )
            ),
            OcrTextBox(
                text = "Line Two",
                points = listOf(
                    OcrPoint(0.1f, 0.6f),
                    OcrPoint(0.8f, 0.6f),
                    OcrPoint(0.8f, 0.8f),
                    OcrPoint(0.1f, 0.8f)
                )
            )
        )

        // Center of box 0: x = 100 + 0.3*400 = 220, y = 200 + 0.2*200 = 240
        assertEquals(0, ViewerTextSelectionGeometry.hitTestBoxIndex(220f, 240f, boxes, rect))
        // Center of box 1: x = 100 + 0.45*400 = 280, y = 200 + 0.7*200 = 340
        assertEquals(1, ViewerTextSelectionGeometry.hitTestBoxIndex(280f, 340f, boxes, rect))
        // Far outside
        assertEquals(-1, ViewerTextSelectionGeometry.hitTestBoxIndex(10f, 10f, boxes, rect))
    }

    @Test
    fun joinSelectedTextPreservesReadingOrder() {
        val boxes = listOf(
            OcrTextBox("Header", listOf(OcrPoint(0f, 0f), OcrPoint(1f, 0f), OcrPoint(1f, 0.1f))),
            OcrTextBox("Body", listOf(OcrPoint(0f, 0.2f), OcrPoint(1f, 0.2f), OcrPoint(1f, 0.3f))),
            OcrTextBox("Footer", listOf(OcrPoint(0f, 0.8f), OcrPoint(1f, 0.8f), OcrPoint(1f, 0.9f)))
        )
        assertEquals("Header\nFooter", ViewerTextSelectionGeometry.joinSelectedText(boxes, setOf(2, 0)))
    }

    @Test
    fun hitTestPrefersExactPolygonMatchOverPreviousBoxPadding() {
        val rect = FittedImageRect(left = 0f, top = 0f, width = 100f, height = 100f)
        val boxes = listOf(
            // Line 0: y in [10, 20] (with default 8px padding reaches y = 28)
            OcrTextBox(
                text = "Line 1",
                points = listOf(
                    OcrPoint(0.1f, 0.10f),
                    OcrPoint(0.9f, 0.10f),
                    OcrPoint(0.9f, 0.20f),
                    OcrPoint(0.1f, 0.20f)
                )
            ),
            // Line 1: y in [22, 32]
            OcrTextBox(
                text = "Line 2",
                points = listOf(
                    OcrPoint(0.1f, 0.22f),
                    OcrPoint(0.9f, 0.22f),
                    OcrPoint(0.9f, 0.32f),
                    OcrPoint(0.1f, 0.32f)
                )
            )
        )

        // Tap at y = 25 is strictly inside Line 2's polygon even though it also lies within Line 1's 8px padding.
        assertEquals(1, ViewerTextSelectionGeometry.hitTestBoxIndex(50f, 25f, boxes, rect))
    }

    @Test
    fun hitTestDetectsExactEdgeAndPicksClosestPaddedBox() {
        val rect = FittedImageRect(left = 0f, top = 0f, width = 100f, height = 100f)
        val boxes = listOf(
            OcrTextBox("Top", listOf(OcrPoint(0.1f, 0.1f), OcrPoint(0.9f, 0.1f), OcrPoint(0.9f, 0.2f), OcrPoint(0.1f, 0.2f))),
            OcrTextBox("Bottom", listOf(OcrPoint(0.1f, 0.30f), OcrPoint(0.9f, 0.30f), OcrPoint(0.9f, 0.40f), OcrPoint(0.1f, 0.40f)))
        )
        // Exact top edge of box 0 (y = 10f)
        assertEquals(0, ViewerTextSelectionGeometry.hitTestBoxIndex(50f, 10f, boxes, rect))
        // y = 27f is in both boxes' 8px padding (20+8=28, 30-8=22), closer to Bottom (centroid y=35 vs y=15) -> box 1
        assertEquals(1, ViewerTextSelectionGeometry.hitTestBoxIndex(50f, 27f, boxes, rect))
    }

    @Test
    fun joinSelectedTextJoinsSameLineWithSpaceAndDifferentLinesWithNewline() {
        val boxes = listOf(
            OcrTextBox("World", listOf(OcrPoint(0.5f, 0.1f), OcrPoint(0.9f, 0.1f), OcrPoint(0.9f, 0.2f), OcrPoint(0.5f, 0.2f))),
            OcrTextBox("Hello", listOf(OcrPoint(0.1f, 0.1f), OcrPoint(0.4f, 0.1f), OcrPoint(0.4f, 0.2f), OcrPoint(0.1f, 0.2f))),
            OcrTextBox("Next", listOf(OcrPoint(0.1f, 0.4f), OcrPoint(0.5f, 0.4f), OcrPoint(0.5f, 0.5f), OcrPoint(0.1f, 0.5f)))
        )
        assertEquals("Hello World\nNext", ViewerTextSelectionGeometry.joinSelectedText(boxes, setOf(0, 1, 2)))
    }

    @Test
    fun hasSelectableTextFiltersOutEmptyNoiseAndSingleCharFalsePositives() {
        val validQuad = listOf(
            OcrPoint(0.1f, 0.1f),
            OcrPoint(0.4f, 0.1f),
            OcrPoint(0.4f, 0.2f),
            OcrPoint(0.1f, 0.2f)
        )
        assertFalse(ViewerTextSelectionGeometry.hasSelectableText(emptyList()))
        assertFalse(ViewerTextSelectionGeometry.hasSelectableText(listOf(OcrTextBox("   ", validQuad))))
        assertFalse(ViewerTextSelectionGeometry.hasSelectableText(listOf(OcrTextBox("---...", validQuad))))
        assertFalse(ViewerTextSelectionGeometry.hasSelectableText(listOf(OcrTextBox("I", validQuad))))
        assertFalse(
            ViewerTextSelectionGeometry.hasSelectableText(
                listOf(OcrTextBox("Hello", listOf(OcrPoint(0.1f, 0.1f), OcrPoint(0.2f, 0.1f))))
            )
        )
        assertTrue(ViewerTextSelectionGeometry.hasSelectableText(listOf(OcrTextBox("OK", validQuad))))
        assertTrue(ViewerTextSelectionGeometry.hasSelectableText(listOf(OcrTextBox("42", validQuad))))
        assertTrue(ViewerTextSelectionGeometry.hasSelectableText(listOf(OcrTextBox("বাংলা", validQuad))))
    }
}
