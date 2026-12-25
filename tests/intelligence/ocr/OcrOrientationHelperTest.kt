package com.amresalehin.emregallery.intelligence.ocr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

class OcrOrientationHelperTest {

    @Test
    fun unrotatePoint_invertsQuarterTurnsExactly() {
        val original = OcrPoint(0.2f, 0.35f)

        // Forward 90° CW: (x', y') = (1 - y, x)
        val rot90 = OcrPoint(1f - original.y, original.x)
        val back90 = OcrOrientationHelper.unrotatePoint(rot90, 90)
        assertEquals(original.x, back90.x, 1e-4f)
        assertEquals(original.y, back90.y, 1e-4f)

        // Forward 180°: (x', y') = (1 - x, 1 - y)
        val rot180 = OcrPoint(1f - original.x, 1f - original.y)
        val back180 = OcrOrientationHelper.unrotatePoint(rot180, 180)
        assertEquals(original.x, back180.x, 1e-4f)
        assertEquals(original.y, back180.y, 1e-4f)

        // Forward 270° CW: (x', y') = (y, 1 - x)
        val rot270 = OcrPoint(original.y, 1f - original.x)
        val back270 = OcrOrientationHelper.unrotatePoint(rot270, 270)
        assertEquals(original.x, back270.x, 1e-4f)
        assertEquals(original.y, back270.y, 1e-4f)
    }

    @Test
    fun unrotateResults_preservesTextAndMapsBoxesBack() {
        val box = OcrTextBox(
            text = "Hello World",
            points = listOf(
                OcrPoint(0.1f, 0.2f),
                OcrPoint(0.5f, 0.2f),
                OcrPoint(0.5f, 0.3f),
                OcrPoint(0.1f, 0.3f)
            ),
            confidence = 0.95f
        )
        val res = OcrLanguageResult(
            languageCode = "en",
            languageName = "English",
            engine = "pp_ocrv5",
            status = OcrResultStatus.SUCCESS,
            text = "Hello World",
            boxes = listOf(box)
        )
        val unrotated = OcrOrientationHelper.unrotateResults(listOf(res), 90)
        assertEquals(1, unrotated.size)
        assertEquals("Hello World", unrotated[0].text)
        val pts = unrotated[0].boxes[0].points
        assertEquals(0.2f, pts[0].x, 1e-4f)
        assertEquals(0.9f, pts[0].y, 1e-4f)
    }

    @Test
    fun needsOrientationFallback_skipsStrongUprightAndTriggersOnEmptyOrNoise() {
        val strongBox = OcrTextBox(
            text = "Invoice Total 2026 Summary",
            points = listOf(
                OcrPoint(0.1f, 0.1f),
                OcrPoint(0.9f, 0.1f),
                OcrPoint(0.9f, 0.2f),
                OcrPoint(0.1f, 0.2f)
            ),
            confidence = 0.94f
        )
        val strongResult = listOf(
            OcrLanguageResult(
                languageCode = "en",
                languageName = "English",
                engine = "google_mlkit",
                status = OcrResultStatus.SUCCESS,
                text = strongBox.text,
                boxes = listOf(strongBox)
            )
        )
        assertFalse(OcrOrientationHelper.needsOrientationFallback(strongResult, likelySideways = false))

        val emptyResult = listOf(
            OcrLanguageResult(
                languageCode = "en",
                languageName = "English",
                engine = "google_mlkit",
                status = OcrResultStatus.EMPTY,
                text = ""
            )
        )
        assertTrue(OcrOrientationHelper.needsOrientationFallback(emptyResult, likelySideways = false))

        val noisyBox = OcrTextBox(
            text = "| ; .",
            points = strongBox.points,
            confidence = 0.3f
        )
        val noisyResult = listOf(
            OcrLanguageResult(
                languageCode = "en",
                languageName = "English",
                engine = "tesseract",
                status = OcrResultStatus.SUCCESS,
                text = noisyBox.text,
                boxes = listOf(noisyBox)
            )
        )
        assertTrue(OcrOrientationHelper.needsOrientationFallback(noisyResult, likelySideways = false))
        assertTrue(
            OcrOrientationHelper.isBetterOrientation(
                candidateScore = OcrOrientationHelper.scoreOrientationResults(strongResult),
                baselineScore = OcrOrientationHelper.scoreOrientationResults(noisyResult)
            )
        )
    }

    @Test
    fun computeOrientedQuad_returnsTiltedQuadForDiagonalTextLine() {
        val angleRad = Math.toRadians(30.0)
        val cosA = cos(angleRad)
        val sinA = sin(angleRad)
        val xs = IntArray(120)
        val ys = IntArray(120)
        var count = 0
        var minX = Int.MAX_VALUE
        var maxX = Int.MIN_VALUE
        var minY = Int.MAX_VALUE
        var maxY = Int.MIN_VALUE
        for (u in -20..20 step 2) {
            for (v in -2..2 step 2) {
                if (count >= xs.size) break
                val px = (100.0 + u * cosA - v * sinA).roundToInt()
                val py = (100.0 + u * sinA + v * cosA).roundToInt()
                xs[count] = px
                ys[count] = py
                count++
                if (px < minX) minX = px
                if (px > maxX) maxX = px
                if (py < minY) minY = py
                if (py > maxY) maxY = py
            }
        }
        val quad = OcrOrientationHelper.computeOrientedQuad(
            xs = xs,
            ys = ys,
            count = count,
            minX = minX,
            maxX = maxX,
            minY = minY,
            maxY = maxY,
            mapWidth = 200,
            mapHeight = 200,
            unclipRatio = 1.5f
        )
        assertNotNull(quad)
        assertEquals(4, quad!!.size)
        // Top edge should be visibly tilted (y1 != y0) rather than flat axis-aligned.
        assertTrue(kotlin.math.abs(quad[1].y - quad[0].y) > 0.05f)
    }

    @Test
    fun prioritizeCandidateRotations_ordersSidewaysFirstWhenDetected() {
        assertEquals(listOf(90, 270, 180), OcrOrientationHelper.prioritizeCandidateRotations(true))
        assertEquals(listOf(180, 90, 270), OcrOrientationHelper.prioritizeCandidateRotations(false))
    }

    @Test
    fun computeAdaptiveTiles_skipsSmallImagesAndTilesHighResAndLongScreenshots() {
        assertTrue(OcrOrientationHelper.computeAdaptiveTiles(800, 600).isEmpty())

        val highRes = OcrOrientationHelper.computeAdaptiveTiles(2200, 1650)
        assertTrue(highRes.size in 2..6)
        assertTrue(highRes.all { it.width > 0 && it.height > 0 && it.left + it.width <= 2200 && it.top + it.height <= 1650 })

        val longShot = OcrOrientationHelper.computeAdaptiveTiles(720, 2200)
        assertTrue(longShot.size in 2..6)
        assertTrue(longShot.first().top == 0)
        assertTrue(longShot.last().top + longShot.last().height == 2200)
    }

    @Test
    fun mapTilePolygonToFull_and_deduplicatePolygons_workAcrossOverlap() {
        val tile = OcrOrientationHelper.TileRect(left = 500, top = 1000, width = 1000, height = 1000)
        val local = listOf(
            OcrPoint(0.1f, 0.2f),
            OcrPoint(0.5f, 0.2f),
            OcrPoint(0.5f, 0.3f),
            OcrPoint(0.1f, 0.3f)
        )
        val mapped = OcrOrientationHelper.mapTilePolygonToFull(local, tile, fullWidth = 2000, fullHeight = 2000)
        assertEquals(0.3f, mapped[0].x, 1e-4f)
        assertEquals(0.6f, mapped[0].y, 1e-4f)
        assertEquals(0.5f, mapped[1].x, 1e-4f)

        val nearDuplicate = mapped.map { OcrPoint(it.x + 0.005f, it.y) }
        val distinct = listOf(
            OcrPoint(0.1f, 0.1f),
            OcrPoint(0.2f, 0.1f),
            OcrPoint(0.2f, 0.15f),
            OcrPoint(0.1f, 0.15f)
        )
        val deduped = OcrOrientationHelper.deduplicatePolygons(listOf(mapped, nearDuplicate, distinct))
        assertEquals(2, deduped.size)
    }
}
