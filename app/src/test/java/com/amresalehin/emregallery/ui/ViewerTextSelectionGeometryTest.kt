package com.amresalehin.emregallery.ui

import com.amresalehin.emregallery.ocr.OcrPoint
import com.amresalehin.emregallery.ocr.OcrTextBox
import org.junit.Assert.assertEquals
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
}
