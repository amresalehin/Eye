package com.amresalehin.emregallery.imagetoolbox

import android.graphics.Bitmap
import android.graphics.Color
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
class ImageToolboxEngineTest {

    private fun createTestBitmap(width: Int = 120, height: Int = 80): Bitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val r = ((x * 255) / width).coerceIn(0, 255)
                val g = ((y * 255) / height).coerceIn(0, 255)
                val b = (((x + y) * 127) / (width + height)).coerceIn(0, 255)
                bmp.setPixel(x, y, Color.rgb(r, g, b))
            }
        }
        return bmp
    }

    @Test
    fun normalizedCropRect_clampsAndFitsAspectRatio() {
        val clamped = NormalizedCropRect(-0.5f, -0.2f, 1.4f, 1.8f).clamped()
        assertEquals(0f, clamped.left, 0.0001f)
        assertEquals(0f, clamped.top, 0.0001f)
        assertEquals(1f, clamped.right, 0.0001f)
        assertEquals(1f, clamped.bottom, 0.0001f)

        val squareOnLandscape = NormalizedCropRect.FULL.fitToAspect(1f, 2000, 1000)
        val pixelW = squareOnLandscape.width * 2000f
        val pixelH = squareOnLandscape.height * 1000f
        assertEquals(pixelW, pixelH, 2f)
    }

    @Test
    fun computeTargetDimensions_handlesAllResizeModes() {
        val keep = ImageToolboxEngine.computeTargetDimensions(
            4000, 3000, ResizeConvertOptions(mode = ResizeMode.KEEP_SIZE)
        )
        assertEquals(4000 to 3000, keep)

        val pct = ImageToolboxEngine.computeTargetDimensions(
            2000, 1000, ResizeConvertOptions(mode = ResizeMode.PERCENTAGE, scalePercent = 50)
        )
        assertEquals(1000 to 500, pct)

        val locked = ImageToolboxEngine.computeTargetDimensions(
            2000, 1000, ResizeConvertOptions(mode = ResizeMode.DIMENSIONS, widthPx = 1000, heightPx = 1000, lockAspectRatio = true)
        )
        assertEquals(1000 to 500, locked)

        val unlocked = ImageToolboxEngine.computeTargetDimensions(
            2000, 1000, ResizeConvertOptions(mode = ResizeMode.DIMENSIONS, widthPx = 800, heightPx = 800, lockAspectRatio = false)
        )
        assertEquals(800 to 800, unlocked)
    }

    @Test
    fun applyTransform_cropsRotatesAndFlips() {
        val src = createTestBitmap(120, 80)
        val cropped = ImageToolboxEngine.applyTransform(
            src,
            TransformState(
                cropRect = NormalizedCropRect(0.25f, 0.25f, 0.75f, 0.75f),
                rotationDegrees = 90,
                flipHorizontal = true
            )
        )
        assertEquals(40, cropped.width)
        assertEquals(60, cropped.height)
        cropped.recycle()
        src.recycle()
    }

    @Test
    fun applyAdjustmentsAndFilter_supportsAllPresets() {
        val src = createTestBitmap(64, 48)
        for (preset in ImageFilterPreset.entries) {
            val out = ImageToolboxEngine.applyAdjustmentsAndFilter(
                src,
                ImageAdjustments(preset = preset, vignette = 0.2f, blurRadius = 1, grain = 0.1f)
            )
            assertEquals(64, out.width)
            assertEquals(48, out.height)
            out.recycle()
        }
        src.recycle()
    }

    @Test
    fun applyMarkupStrokes_rendersPenAndPixelateBrush() {
        val src = createTestBitmap(80, 80)
        val strokes = listOf(
            MarkupStroke(
                tool = MarkupToolType.PEN,
                points = listOf(NormalizedPoint(0.1f, 0.1f), NormalizedPoint(0.9f, 0.9f)),
                colorArgb = Color.WHITE
            ),
            MarkupStroke(
                tool = MarkupToolType.PIXELATE_BRUSH,
                points = listOf(NormalizedPoint(0.5f, 0.5f)),
                colorArgb = Color.BLACK,
                widthFraction = 0.08f
            )
        )
        val out = ImageToolboxEngine.applyMarkupStrokes(src, strokes)
        assertEquals(80, out.width)
        assertEquals(80, out.height)
        out.recycle()
        src.recycle()
    }

    @Test
    fun applyWatermark_rendersSingleAndTiled() {
        val src = createTestBitmap(120, 80)
        val single = ImageToolboxEngine.applyWatermark(
            src,
            WatermarkOptions(text = "Emre Gallery", tiled = false)
        )
        val tiled = ImageToolboxEngine.applyWatermark(
            src,
            WatermarkOptions(text = "Emre Gallery", tiled = true, rotationDegrees = -25f)
        )
        assertEquals(120, single.width)
        assertEquals(120, tiled.width)
        single.recycle()
        tiled.recycle()
        src.recycle()
    }

    @Test
    fun composeStitchOrCollage_handlesAllLayouts() {
        val a = createTestBitmap(100, 80)
        val b = createTestBitmap(80, 100)
        val c = createTestBitmap(100, 100)
        for (layout in StitchCollageLayout.entries) {
            val composed = ImageToolboxEngine.composeStitchOrCollage(
                listOf(a, b, c),
                StitchCollageOptions(layout = layout, targetMaxEdgePx = 512)
            )
            assertNotNull(composed)
            assertTrue(composed!!.width > 0 && composed.height > 0)
            composed.recycle()
        }
        a.recycle()
        b.recycle()
        c.recycle()
    }

    @Test
    fun extractDominantPalette_andBase64RoundTrip() {
        val src = createTestBitmap(64, 64)
        val palette = ImageToolboxEngine.extractDominantPalette(src, maxColors = 5)
        assertTrue(palette.isNotEmpty())
        assertTrue(palette.first().hex.startsWith("#"))

        val dataUri = ImageToolboxEngine.encodeToBase64DataUri(src, OutputImageFormat.PNG, 100)
        assertTrue(dataUri.startsWith("data:image/png;base64,"))
        val decoded = ImageToolboxEngine.decodeFromBase64(dataUri)
        assertNotNull(decoded)
        assertEquals(64, decoded!!.width)
        assertEquals(64, decoded.height)
        decoded.recycle()
        src.recycle()
    }

    @Test
    fun studioEditSnapshot_tracksIdentityAccurately() {
        val clean = StudioEditSnapshot()
        assertFalse(clean.hasChanges)
        val edited = clean.copy(adjustments = ImageAdjustments(preset = ImageFilterPreset.NOIR))
        assertTrue(edited.hasChanges)
    }
}
