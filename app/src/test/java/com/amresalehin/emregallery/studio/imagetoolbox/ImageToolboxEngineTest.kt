package com.amresalehin.emregallery.studio.imagetoolbox

import android.graphics.Bitmap
import android.graphics.BitmapFactory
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

    @Test
    fun normalizedCropRect_fitToAspect_preservesBoundsAtExtremeRatio() {
        val fitted = NormalizedCropRect.FULL.fitToAspect(16f / 9f, 1000, 4000)
        assertTrue(fitted.left >= 0f && fitted.right <= 1f)
        assertTrue(fitted.top >= 0f && fitted.bottom <= 1f)
        assertTrue(fitted.width >= NormalizedCropRect.MIN_SIZE)
        assertTrue(fitted.height >= NormalizedCropRect.MIN_SIZE)
    }

    @Test
    fun computeTargetDimensions_respectsPreventUpscale() {
        val pctNoUpscale = ImageToolboxEngine.computeTargetDimensions(
            800, 600,
            ResizeConvertOptions(mode = ResizeMode.PERCENTAGE, scalePercent = 200, preventUpscale = true)
        )
        assertEquals(800 to 600, pctNoUpscale)

        val dimLockedNoUpscale = ImageToolboxEngine.computeTargetDimensions(
            800, 600,
            ResizeConvertOptions(mode = ResizeMode.DIMENSIONS, widthPx = 1920, heightPx = 1080, lockAspectRatio = true, preventUpscale = true)
        )
        assertEquals(800 to 600, dimLockedNoUpscale)

        val dimUnlockedNoUpscale = ImageToolboxEngine.computeTargetDimensions(
            800, 600,
            ResizeConvertOptions(mode = ResizeMode.DIMENSIONS, widthPx = 1920, heightPx = 400, lockAspectRatio = false, preventUpscale = true)
        )
        assertEquals(800 to 400, dimUnlockedNoUpscale)
    }

    @Test
    fun encodeBitmap_jpegCompositesTransparencyOntoAlphaBackground() {
        val transparent = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        transparent.eraseColor(Color.TRANSPARENT)
        val jpegBytes = ImageToolboxEngine.encodeBitmap(transparent, OutputImageFormat.JPEG, 95, alphaBackgroundArgb = Color.WHITE)
        val decoded = BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size)
        assertNotNull(decoded)
        val px = decoded!!.getPixel(16, 16)
        assertTrue(Color.red(px) >= 250 && Color.green(px) >= 250 && Color.blue(px) >= 250)
        decoded.recycle()
        transparent.recycle()
    }

    @Test
    fun compressToTargetSize_fallsBackLosslessToJpegAndTracksTargetMet() {
        val src = createTestBitmap(200, 150)
        val encoded = ImageToolboxEngine.compressToTargetSize(src, OutputImageFormat.PNG, targetSizeKb = 32)
        assertEquals(OutputImageFormat.JPEG, encoded.format)
        assertTrue(encoded.bytes.isNotEmpty())
        assertTrue(encoded.targetMet)
        assertTrue(encoded.bytes.size <= 32 * 1024)
        src.recycle()
    }

    @Test
    fun applyMarkupStrokes_interpolatesPixelateBrushAndHandlesSinglePointShapes() {
        val src = Bitmap.createBitmap(120, 40, Bitmap.Config.ARGB_8888)
        for (y in 0 until 40) {
            for (x in 0 until 120) {
                src.setPixel(x, y, if ((x + y) % 2 == 0) Color.RED else Color.BLUE)
            }
        }
        val strokes = listOf(
            MarkupStroke(
                tool = MarkupToolType.PIXELATE_BRUSH,
                points = listOf(NormalizedPoint(0.05f, 0.5f), NormalizedPoint(0.95f, 0.5f)),
                colorArgb = Color.BLACK,
                widthFraction = 0.12f
            ),
            MarkupStroke(
                tool = MarkupToolType.ARROW,
                points = listOf(NormalizedPoint(0.5f, 0.5f)),
                colorArgb = Color.GREEN
            )
        )
        val out = ImageToolboxEngine.applyMarkupStrokes(src, strokes)
        // Midpoint should be averaged (purple-ish) rather than untouched pure red/blue
        val midPx = out.getPixel(60, 20)
        assertTrue(Color.red(midPx) in 40..215 && Color.blue(midPx) in 40..215)
        out.recycle()
        src.recycle()
    }

    @Test
    fun samplePixelColor_returnsExactHexForSolidBitmap() {
        val red = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        red.eraseColor(Color.RED)
        val swatch = ImageToolboxEngine.samplePixelColor(red, 0.5f, 0.5f)
        assertEquals("#FF0000", swatch.hex)
        red.recycle()
    }

    @Test
    fun decodeFromBase64_subsamplesLargeImagesWhenMaxEdgeSpecified() {
        val src = createTestBitmap(128, 128)
        val dataUri = ImageToolboxEngine.encodeToBase64DataUri(src, OutputImageFormat.PNG, 100)
        val decoded = ImageToolboxEngine.decodeFromBase64(dataUri, maxEdgePx = 32)
        assertNotNull(decoded)
        assertTrue(decoded!!.width <= 64 && decoded.height <= 64)
        decoded.recycle()
        src.recycle()
    }

    @Test
    fun autoTrimSolidBorders_removesUniformPadding() {
        val padded = Bitmap.createBitmap(100, 80, Bitmap.Config.ARGB_8888)
        padded.eraseColor(Color.WHITE)
        for (y in 20 until 60) {
            for (x in 15 until 85) {
                padded.setPixel(x, y, Color.BLUE)
            }
        }
        val trimmed = ImageToolboxEngine.autoTrimSolidBorders(padded)
        assertEquals(70, trimmed.width)
        assertEquals(40, trimmed.height)
        trimmed.recycle()
        padded.recycle()
    }

    @Test
    fun applyTransform_circleAndSquircleShapesMaskCornersTransparent() {
        val src = Bitmap.createBitmap(80, 80, Bitmap.Config.ARGB_8888)
        src.eraseColor(Color.RED)
        for (shape in listOf(CropShape.CIRCLE, CropShape.SQUIRCLE, CropShape.ROUNDED)) {
            val out = ImageToolboxEngine.applyTransform(src, TransformState(cropShape = shape))
            assertEquals(0, Color.alpha(out.getPixel(0, 0)))
            assertEquals(255, Color.alpha(out.getPixel(40, 40)))
            out.recycle()
        }
        src.recycle()
    }

    @Test
    fun applyAdjustmentsAndFilter_fadeLiftsBlackPoint() {
        val black = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        black.eraseColor(Color.BLACK)
        val out = ImageToolboxEngine.applyAdjustmentsAndFilter(
            black,
            ImageAdjustments(fade = 0.8f, shadows = 0.4f, highlights = -0.2f)
        )
        val px = out.getPixel(16, 16)
        assertTrue(Color.red(px) >= 25 && Color.green(px) >= 25 && Color.blue(px) >= 25)
        out.recycle()
        black.recycle()
    }

    @Test
    fun applyMarkupStrokes_blurBrushAndEraserRestoreOriginalPixels() {
        val src = Bitmap.createBitmap(80, 80, Bitmap.Config.ARGB_8888)
        src.eraseColor(Color.BLUE)
        val strokes = listOf(
            MarkupStroke(
                tool = MarkupToolType.PEN,
                points = listOf(NormalizedPoint(0.2f, 0.5f), NormalizedPoint(0.8f, 0.5f)),
                colorArgb = Color.RED,
                widthFraction = 0.1f
            ),
            MarkupStroke(
                tool = MarkupToolType.ERASER,
                points = listOf(NormalizedPoint(0.5f, 0.5f)),
                colorArgb = Color.TRANSPARENT,
                widthFraction = 0.15f
            ),
            MarkupStroke(
                tool = MarkupToolType.BLUR_BRUSH,
                points = listOf(NormalizedPoint(0.2f, 0.2f), NormalizedPoint(0.3f, 0.2f)),
                colorArgb = Color.WHITE,
                widthFraction = 0.1f
            )
        )
        val out = ImageToolboxEngine.applyMarkupStrokes(src, strokes)
        val centerPx = out.getPixel(40, 40)
        assertEquals(Color.BLUE, centerPx)
        out.recycle()
        src.recycle()
    }

    @Test
    fun applyWatermark_supportsImageLogoOverlay() {
        val src = Bitmap.createBitmap(120, 120, Bitmap.Config.ARGB_8888)
        src.eraseColor(Color.BLACK)
        val logo = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888)
        logo.eraseColor(Color.GREEN)
        val out = ImageToolboxEngine.applyWatermark(
            source = src,
            options = WatermarkOptions(
                text = "",
                imageUri = "content://logo",
                anchor = WatermarkAnchor.CENTER,
                opacity = 1f,
                imageScaleRatio = 0.3f
            ),
            watermarkBitmap = logo
        )
        val centerPx = out.getPixel(60, 60)
        assertTrue(Color.green(centerPx) >= 240)
        out.recycle()
        logo.recycle()
        src.recycle()
    }

    @Test
    fun splitImageGrid_producesExactTileCountAndCoversFullBounds() {
        val src = createTestBitmap(100, 75)
        val tiles = ImageToolboxEngine.splitImageGrid(src, GridSplitOptions(rows = 2, cols = 3))
        assertEquals(6, tiles.size)
        val firstRowWidth = tiles[0].width + tiles[1].width + tiles[2].width
        val firstColHeight = tiles[0].height + tiles[3].height
        assertEquals(100, firstRowWidth)
        assertEquals(75, firstColHeight)
        tiles.forEach { it.recycle() }
        src.recycle()
    }
}
