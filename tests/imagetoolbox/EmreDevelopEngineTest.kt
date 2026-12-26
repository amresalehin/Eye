package com.amresalehin.emregallery.studio.imagetoolbox

import android.graphics.Bitmap
import android.graphics.Color
import com.amresalehin.emregallery.studio.imagetoolbox.develop.BandAdjustment
import com.amresalehin.emregallery.studio.imagetoolbox.develop.CameraCalibrationSettings
import com.amresalehin.emregallery.studio.imagetoolbox.develop.ChannelMixerSettings
import com.amresalehin.emregallery.studio.imagetoolbox.develop.ColorGradingSettings
import com.amresalehin.emregallery.studio.imagetoolbox.develop.ColorMixerBand
import com.amresalehin.emregallery.studio.imagetoolbox.develop.ColorMixerSettings
import com.amresalehin.emregallery.studio.imagetoolbox.develop.ColorSettings
import com.amresalehin.emregallery.studio.imagetoolbox.develop.CurvePoint
import com.amresalehin.emregallery.studio.imagetoolbox.develop.DetailSettings
import com.amresalehin.emregallery.studio.imagetoolbox.develop.DevelopMaskLayer
import com.amresalehin.emregallery.studio.imagetoolbox.develop.DevelopTreatment
import com.amresalehin.emregallery.studio.imagetoolbox.develop.EffectsSettings
import com.amresalehin.emregallery.studio.imagetoolbox.develop.EmreColorScience
import com.amresalehin.emregallery.studio.imagetoolbox.develop.EmreDevelopEngine
import com.amresalehin.emregallery.studio.imagetoolbox.develop.EmreDevelopPresets
import com.amresalehin.emregallery.studio.imagetoolbox.develop.EmreDevelopSettings
import com.amresalehin.emregallery.studio.imagetoolbox.develop.GeometrySettings
import com.amresalehin.emregallery.studio.imagetoolbox.develop.GradingWheel
import com.amresalehin.emregallery.studio.imagetoolbox.develop.GrainSettings
import com.amresalehin.emregallery.studio.imagetoolbox.develop.LensBlurFocusMode
import com.amresalehin.emregallery.studio.imagetoolbox.develop.LensBlurSettings
import com.amresalehin.emregallery.studio.imagetoolbox.develop.LightSettings
import com.amresalehin.emregallery.studio.imagetoolbox.develop.LocalMaskAdjustments
import com.amresalehin.emregallery.studio.imagetoolbox.develop.MaskShapeKind
import com.amresalehin.emregallery.studio.imagetoolbox.develop.NegativeSettings
import com.amresalehin.emregallery.studio.imagetoolbox.develop.OpticsSettings
import com.amresalehin.emregallery.studio.imagetoolbox.develop.PointColorEntry
import com.amresalehin.emregallery.studio.imagetoolbox.develop.RedEyeEntry
import com.amresalehin.emregallery.studio.imagetoolbox.develop.SpotRemovalEntry
import com.amresalehin.emregallery.studio.imagetoolbox.develop.SpotRemovalKind
import com.amresalehin.emregallery.studio.imagetoolbox.develop.ToneCurveSettings
import com.amresalehin.emregallery.studio.imagetoolbox.develop.VignetteSettings
import com.amresalehin.emregallery.studio.imagetoolbox.develop.VignetteStyle
import com.amresalehin.emregallery.studio.imagetoolbox.develop.WhiteBalancePreset
import com.amresalehin.emregallery.studio.imagetoolbox.develop.WhiteBalanceSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EmreDevelopEngineTest {

    private fun createGradientBitmap(width: Int = 96, height: Int = 64): Bitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val r = ((x * 240) / width + 8).coerceIn(0, 255)
                val g = ((y * 240) / height + 8).coerceIn(0, 255)
                val b = (((x + y) * 180) / (width + height) + 20).coerceIn(0, 255)
                bmp.setPixel(x, y, Color.rgb(r, g, b))
            }
        }
        return bmp
    }

    private fun createSolidBitmap(color: Int, width: Int = 48, height: Int = 32): Bitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(color)
        return bmp
    }

    @Test
    fun colorScience_srgbLutExactRoundtrip() {
        for (v in 0..255) {
            val lin = EmreColorScience.decodeSrgb8(v)
            val back = EmreColorScience.encodeSrgb8(lin)
            assertEquals("sRGB LUT roundtrip failed at $v", v, back)
        }
    }

    @Test
    fun colorScience_oklabRoundtripAndNeutralGrey() {
        val lab = FloatArray(3)
        val rgb = FloatArray(3)
        EmreColorScience.oklabFrom2020(0.18f, 0.18f, 0.18f, lab)
        assertTrue(abs(lab[1]) < 2e-3f && abs(lab[2]) < 2e-3f)

        val samples = listOf(
            floatArrayOf(0.1f, 0.5f, 0.9f),
            floatArrayOf(0.8f, 0.2f, 0.1f),
            floatArrayOf(0.05f, 0.08f, 0.03f)
        )
        for (s in samples) {
            EmreColorScience.oklabFrom2020(s[0], s[1], s[2], lab)
            EmreColorScience.oklabTo2020(lab[0], lab[1], lab[2], rgb)
            for (i in 0..2) {
                assertEquals(s[i], rgb[i], 2e-3f)
            }
        }
    }

    @Test
    fun colorScience_bradfordWhiteBalanceIsFiniteAndNeutral() {
        val (d65Temp, d65Tint) = EmreColorScience.xyToTempTint(EmreColorScience.D65)
        assertTrue("D65 temp expected ~6504K, got $d65Temp", abs(d65Temp - 6504.0) < 80.0)
        assertTrue("D65 tint expected small positive, got $d65Tint", abs(d65Tint) < 20.0)

        // Extreme warm + green tint must never produce NaN or Inf
        val extreme = EmreColorScience.whiteBalanceMatrix2020(2000.0, -150.0)
        assertTrue(extreme.all { it.isFinite() })
    }

    @Test
    fun colorScience_monotoneCurveHasNoOvershoot() {
        val curve = EmreColorScience.MonotoneCurve(
            listOf(0f to 0f, 0.4f to 0.5f, 0.6f to 0.5f, 1f to 1f)
        )
        var prev = -1.0
        for (i in 0..200) {
            val y = curve.eval(i / 200.0)
            assertTrue("Non-monotone at $i: $y < $prev", y >= prev - 1e-9)
            prev = y
        }
        assertEquals(0.5, curve.eval(0.5), 1e-6)
    }

    @Test
    fun developEngine_identityIsPixelExact() {
        val src = createGradientBitmap(48, 32)
        val out = EmreDevelopEngine.render(src, EmreDevelopSettings())
        for (y in 0 until src.height) {
            for (x in 0 until src.width) {
                assertEquals(src.getPixel(x, y), out.getPixel(x, y))
            }
        }
    }

    @Test
    fun developEngine_exposureAndShoulderPreserveHighlights() {
        val src = createGradientBitmap(64, 48)
        val brighter = EmreDevelopEngine.render(
            src,
            EmreDevelopSettings(light = LightSettings(exposure = 1.2f))
        )
        val srcMid = Color.green(src.getPixel(32, 24))
        val outMid = Color.green(brighter.getPixel(32, 24))
        assertTrue("Positive exposure should brighten midtone ($srcMid -> $outMid)", outMid > srcMid)

        // Shoulder scale must never exceed 1.0 and must keep white at white
        val scale = EmreDevelopEngine.exposureShoulderScale(2.0f, 2.0f, 2.0f, 2.0f, 0.5f)
        assertEquals(0.5f, scale, 1e-4f)
    }

    @Test
    fun developEngine_bwTreatmentProducesNeutralMonochrome() {
        val src = createGradientBitmap(48, 32)
        val bw = EmreDevelopEngine.render(
            src,
            EmreDevelopSettings(
                treatment = DevelopTreatment.BLACK_AND_WHITE,
                mixer = ColorMixerSettings(bwMix = listOf(20f, 10f, 0f, -15f, -20f, -30f, 0f, 0f))
            )
        )
        for (y in 4 until bw.height - 4 step 4) {
            for (x in 4 until bw.width - 4 step 4) {
                val c = bw.getPixel(x, y)
                val r = Color.red(c)
                val g = Color.green(c)
                val b = Color.blue(c)
                assertTrue("Expected monochrome pixel, got ($r,$g,$b)", abs(r - g) <= 2 && abs(g - b) <= 2)
            }
        }
    }

    @Test
    fun developEngine_channelMixerInfraredSwapSwapsRedAndBlue() {
        val src = createSolidBitmap(Color.rgb(220, 60, 30), 32, 24)
        val swapped = EmreDevelopEngine.render(
            src,
            EmreDevelopSettings(channelMixer = ChannelMixerSettings.INFRARED_SWAP)
        )
        val center = swapped.getPixel(16, 12)
        assertTrue(
            "Expected blue > red after infrared R<->B swap, got (${Color.red(center)}, ${Color.green(center)}, ${Color.blue(center)})",
            Color.blue(center) > Color.red(center) + 100
        )
    }

    @Test
    fun developEngine_convertNegativeInvertsLuminanceAndMonochromeWorks() {
        val src = createGradientBitmap(64, 48)
        val invColor = EmreDevelopEngine.render(
            src,
            EmreDevelopSettings(
                negative = NegativeSettings(enabled = true, isMonochrome = false, densityGamma = 0.65f)
            )
        )
        // Top-left is dark in source gradient, bottom-right is bright; inversion flips ordering
        val topLeftLuma = Color.green(invColor.getPixel(4, 4))
        val botRightLuma = Color.green(invColor.getPixel(60, 44))
        assertTrue("Negative inversion should make dark source brighter than bright source", topLeftLuma > botRightLuma)

        val invMono = EmreDevelopEngine.render(
            src,
            EmreDevelopSettings(
                negative = NegativeSettings(enabled = true, isMonochrome = true)
            )
        )
        val c = invMono.getPixel(32, 24)
        assertTrue(abs(Color.red(c) - Color.green(c)) <= 2 && abs(Color.green(c) - Color.blue(c)) <= 2)
    }

    @Test
    fun developEngine_opticsGeometryAndDefringeRunCleanly() {
        val src = createGradientBitmap(64, 48)
        val out = EmreDevelopEngine.render(
            src,
            EmreDevelopSettings(
                optics = OpticsSettings(
                    distortion = -25f,
                    vignetting = 30f,
                    vignetteMidpoint = 45f,
                    caRed = 15f,
                    caBlue = -15f,
                    defringePurple = 40f,
                    defringeGreen = 30f
                ),
                geometry = GeometrySettings(
                    vertical = 15f,
                    horizontal = -10f,
                    rotate = 3.5f,
                    aspect = 10f,
                    scale = 108f,
                    constrainCrop = true
                )
            )
        )
        assertEquals(src.width, out.width)
        assertEquals(src.height, out.height)
    }

    @Test
    fun developEngine_localMasksCoverAllShapeKinds() {
        val src = createGradientBitmap(64, 48)
        val masks = MaskShapeKind.entries.mapIndexed { idx, kind ->
            DevelopMaskLayer(
                id = (idx + 1).toLong(),
                name = kind.label,
                kind = kind,
                inverted = idx % 2 == 1,
                opacity = 85f,
                adjust = LocalMaskAdjustments(
                    exposure = 0.25f,
                    contrast = 10f,
                    saturation = 12f,
                    tempShift = 8f
                )
            )
        }
        val out = EmreDevelopEngine.render(src, EmreDevelopSettings(masks = masks), draft = false)
        assertEquals(src.width, out.width)
        assertEquals(src.height, out.height)
    }

    @Test
    fun developEngine_spotRemovalRedEyeAndLensBlurRunCleanly() {
        val src = createGradientBitmap(64, 48)
        // Paint a bright red dot at center for red-eye check
        for (y in 21..27) {
            for (x in 29..35) {
                src.setPixel(x, y, Color.rgb(235, 30, 30))
            }
        }
        val out = EmreDevelopEngine.render(
            src,
            EmreDevelopSettings(
                spots = listOf(
                    SpotRemovalEntry(id = 1L, kind = SpotRemovalKind.HEAL, x = 0.25f, y = 0.25f, sourceX = 0.15f, sourceY = 0.25f, radius = 0.06f),
                    SpotRemovalEntry(id = 2L, kind = SpotRemovalKind.CLONE, x = 0.75f, y = 0.75f, sourceX = 0.65f, sourceY = 0.75f, radius = 0.06f)
                ),
                redEyes = listOf(
                    RedEyeEntry(id = 1L, x = 0.5f, y = 0.5f, radius = 0.08f, darken = 75f, petEye = false),
                    RedEyeEntry(id = 2L, x = 0.8f, y = 0.2f, radius = 0.05f, darken = 60f, petEye = true)
                ),
                lensBlur = LensBlurSettings(
                    enabled = true,
                    amount = 60f,
                    bokehBoost = 40f,
                    focusMode = LensBlurFocusMode.RADIAL,
                    focusX = 0.5f,
                    focusY = 0.5f,
                    focusRadius = 0.25f
                )
            ),
            draft = false
        )
        assertEquals(src.width, out.width)
        assertEquals(src.height, out.height)
        // Red-eye center pixel should be darkened/desaturated vs original bright red
        val eyePixel = out.getPixel(32, 24)
        assertTrue("Red-eye correction should reduce redness", Color.red(eyePixel) < 190)
    }

    @Test
    fun developEngine_pointColorCalibrationVignetteStylesAndSectionToggle() {
        val src = createGradientBitmap(64, 48)
        val settings = EmreDevelopSettings(
            light = LightSettings(exposure = 1.0f),
            pointColors = listOf(
                PointColorEntry(id = 1L, targetHueDeg = 40f, hueShift = 25f, satShift = 30f, lumShift = -10f, range = 60f)
            ),
            calibration = CameraCalibrationSettings(
                shadowTint = 15f,
                redHue = 10f,
                redSat = 12f,
                blueHue = -20f,
                blueSat = 15f
            ),
            vignette = VignetteSettings(amount = -40f, style = VignetteStyle.PAINT_OVERLAY)
        )
        val enabledOut = EmreDevelopEngine.render(src, settings)
        assertEquals(src.width, enabledOut.width)

        // Disabling "light" section via Eye toggle must skip exposure gain
        val lightDisabled = EmreDevelopSettings(
            light = LightSettings(exposure = 1.5f),
            disabledSections = setOf("light")
        )
        val skippedOut = EmreDevelopEngine.render(src, lightDisabled)
        assertEquals(src.getPixel(32, 24), skippedOut.getPixel(32, 24))
    }

    @Test
    fun developEngine_fullPipelineRunsCleanly() {
        val src = createGradientBitmap(80, 60)
        val rich = EmreDevelopSettings(
            wb = WhiteBalanceSettings(preset = WhiteBalancePreset.CUSTOM, tempK = 7400f, tint = 12f),
            light = LightSettings(
                exposure = 0.35f,
                contrast = 18f,
                highlights = -25f,
                shadows = 30f,
                whites = 10f,
                blacks = -10f
            ),
            curve = ToneCurveSettings(
                parametricHighlights = -10f,
                parametricShadows = 15f,
                rgbPoints = listOf(CurvePoint(0f, 0.03f), CurvePoint(0.5f, 0.54f), CurvePoint(1f, 0.97f))
            ),
            color = ColorSettings(vibrance = 25f, saturation = 5f),
            mixer = ColorMixerSettings().withBand(
                ColorMixerBand.BLUE,
                BandAdjustment(hue = -15f, saturation = 20f, luminance = -10f)
            ),
            grading = ColorGradingSettings(
                shadows = GradingWheel(hue = 210f, saturation = 20f, luminance = -5f),
                highlights = GradingWheel(hue = 42f, saturation = 18f, luminance = 5f)
            ),
            effects = EffectsSettings(texture = 20f, clarity = 22f, dehaze = 25f),
            vignette = VignetteSettings(amount = -24f, highlights = 40f, style = VignetteStyle.COLOR_PRIORITY),
            grain = GrainSettings(amount = 18f, size = 30f, roughness = 50f),
            detail = DetailSettings(
                sharpenAmount = 35f,
                sharpenRadius = 1.2f,
                sharpenDetail = 40f,
                sharpenMasking = 25f,
                luminanceNr = 15f,
                colorNr = 20f
            )
        )

        val rendered = EmreDevelopEngine.render(src, rich, draft = false)
        assertEquals(src.width, rendered.width)
        assertEquals(src.height, rendered.height)

        val hist = EmreDevelopEngine.computeHistogram(rendered)
        assertTrue(hist.maxBin > 0)
        assertTrue(hist.luma.sum() > 0)

        val auto = EmreDevelopEngine.computeAutoDevelop(src, EmreDevelopSettings())
        assertTrue(auto.light.exposure in -1.5f..1.5f)
    }

    @Test
    fun presetsAndJsonRoundtrip_preserveCoreAndAdvancedFields() {
        val cinema = EmreDevelopPresets.ALL.first { it.id == "cine_teal_orange" }
        val zero = EmreDevelopPresets.applyScaled(cinema, 0f)
        assertTrue("0% preset should be identity", zero.isIdentity)

        val full = EmreDevelopPresets.applyScaled(cinema, 100f).copy(
            vignette = VignetteSettings(amount = -28f, style = VignetteStyle.PAINT_OVERLAY),
            detail = DetailSettings(sharpenAmount = 42f, sharpenDetail = 55f),
            pointColors = listOf(PointColorEntry(id = 7L, targetHueDeg = 185f, hueShift = -12f, satShift = 22f)),
            calibration = CameraCalibrationSettings(shadowTint = -8f, redHue = 14f, blueSat = 18f),
            channelMixer = ChannelMixerSettings.INFRARED_SWAP,
            optics = OpticsSettings(distortion = -18f, vignetting = 22f, defringePurple = 35f),
            geometry = GeometrySettings(vertical = 12f, rotate = -2.5f, scale = 105f),
            masks = listOf(
                DevelopMaskLayer(
                    id = 3L,
                    name = "Sky",
                    kind = MaskShapeKind.SKY,
                    adjust = LocalMaskAdjustments(exposure = -0.45f, dehaze = 20f)
                )
            ),
            spots = listOf(SpotRemovalEntry(id = 9L, kind = SpotRemovalKind.HEAL, x = 0.3f, y = 0.4f)),
            redEyes = listOf(RedEyeEntry(id = 4L, x = 0.52f, y = 0.48f, darken = 65f, petEye = true)),
            lensBlur = LensBlurSettings(enabled = true, amount = 50f, focusMode = LensBlurFocusMode.TILT_SHIFT),
            negative = NegativeSettings(enabled = true, isMonochrome = true, densityGamma = 0.72f),
            disabledSections = setOf("grain", "optics")
        )
        assertFalse(full.isIdentity)
        assertEquals("cine_teal_orange", full.activePresetId)

        val json = full.toJsonString()
        val decoded = EmreDevelopSettings.fromJsonString(json)
        assertNotNull(decoded)
        val d = decoded!!
        assertEquals(full.light.contrast, d.light.contrast, 0.01f)
        assertEquals(VignetteStyle.PAINT_OVERLAY, d.vignette.style)
        assertEquals(55f, d.detail.sharpenDetail, 0.01f)
        assertEquals(1, d.pointColors.size)
        assertEquals(-12f, d.pointColors[0].hueShift, 0.01f)
        assertEquals(14f, d.calibration.redHue, 0.01f)
        assertEquals(100f, d.channelMixer.rb, 0.01f)
        assertEquals(-18f, d.optics.distortion, 0.01f)
        assertEquals(12f, d.geometry.vertical, 0.01f)
        assertEquals(1, d.masks.size)
        assertEquals(MaskShapeKind.SKY, d.masks[0].kind)
        assertEquals(-0.45f, d.masks[0].adjust.exposure, 0.01f)
        assertEquals(1, d.spots.size)
        assertEquals(1, d.redEyes.size)
        assertTrue(d.redEyes[0].petEye)
        assertTrue(d.lensBlur.enabled)
        assertEquals(LensBlurFocusMode.TILT_SHIFT, d.lensBlur.focusMode)
        assertTrue(d.negative.enabled)
        assertTrue(d.negative.isMonochrome)
        assertEquals(setOf("grain", "optics"), d.disabledSections)
    }
}
