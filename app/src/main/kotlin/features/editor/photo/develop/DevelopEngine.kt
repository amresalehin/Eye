package com.amresalehin.emre.imagestudio.develop

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.amresalehin.emre.video.cinema.EmreFilmColorPipeline
import java.util.concurrent.ConcurrentHashMap
import android.graphics.Color
import java.util.concurrent.Callable
import java.util.concurrent.ForkJoinPool
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * High-performance 32-bit float Linear Rec.2020 non-destructive photo develop engine,
 * ported and optimized from LightCraft (`storytold/lightcraft`, Apache-2.0 / MIT).
 *
 * Pipeline stages:
 *  1. sRGB 8-bit -> Linear sRGB -> Linear Rec.2020 (SoA FloatArray planes)
 *  2. Bradford Chromatic Adaptation White Balance (Temp K + Tint)
 *  3. Exposure with LightCraft V22 display-referred highlight shoulder (no hard clipping)
 *  4. Dark-Channel Prior Dehaze with Guided Filter refinement
 *  5. Edge-aware Log-Luminance Highlights, Shadows, Clarity & Texture
 *  6. Filmic S-Curve Contrast, Whites, Blacks & Fritsch-Carlson Monotone Tone Curves
 *  7. Perceptual OkLCh Stage: 8-Band Color Mixer, Skin-Protecting Vibrance, Saturation,
 *     8-Band B&W Mix, and 3-Way + Global OkLab Color Grading Wheels
 *  8. Detail Stage: Guided Luminance/Color NR + Edge-Masked Unsharp Mask Sharpening
 *  9. Post-Crop Highlight-Priority Vignette + Resolution-Independent Film Grain
 * 10. Linear Rec.2020 -> Linear sRGB -> Gamut-Preserving Clip -> Sqrt-LUT sRGB 8-bit + Bayer Dither
 */
/**
 * Thread-safe in-memory registry of parsed `.cube` / `.3dl` LUTs keyed by URI string,
 * allowing [EmreDevelopEngine.render] to apply tetrahedral 3D LUTs without requiring a [Context].
 */
object DevelopLutRegistry {
    private val cache = ConcurrentHashMap<String, EmreFilmColorPipeline.ParsedLut>()

    fun register(uriKey: String, lut: EmreFilmColorPipeline.ParsedLut) {
        if (uriKey.isNotBlank()) {
            cache[uriKey] = lut
        }
    }

    fun resolve(uriKey: String?): EmreFilmColorPipeline.ParsedLut? {
        if (uriKey.isNullOrBlank()) return null
        return cache[uriKey]
    }

    fun loadAndRegister(
        context: Context,
        uri: Uri,
        fileName: String? = null
    ): EmreFilmColorPipeline.ParsedLut? {
        val key = uri.toString()
        cache[key]?.let { return it }
        val parsed = EmreFilmColorPipeline.loadLutFromUri(context, uri, fileName) ?: return null
        cache[key] = parsed
        return parsed
    }

    fun clearForTests() {
        cache.clear()
    }
}

object EmreDevelopEngine {

    private const val EXPOSURE_KNEE = 0.50f
    private const val SKIN_HUE_RAD = 0.88f // ~50 deg in OkLCh (human skin tones)

    // 4x4 Bayer ordered dithering matrix normalized to [-0.5/255 .. +0.5/255]
    private val BAYER_4X4 = floatArrayOf(
        0f, 8f, 2f, 10f,
        12f, 4f, 14f, 6f,
        3f, 11f, 1f, 9f,
        15f, 7f, 13f, 5f
    ).map { (it / 16f - 0.46875f) / 255f }.toFloatArray()

    /**
     * Renders [source] through the full non-destructive develop pipeline.
     * Set [draft] = true for real-time interactive preview during slider drags.
     */
    fun render(
        source: Bitmap,
        settings: EmreDevelopSettings,
        draft: Boolean = false
    ): Bitmap {
        val w = source.width
        val h = source.height
        if (w <= 0 || h <= 0) return source.copy(Bitmap.Config.ARGB_8888, false)
        if (settings.isIdentity) {
            return source.copy(Bitmap.Config.ARGB_8888, false)
        }

        val n = w * h
        val pixels = IntArray(n)
        source.getPixels(pixels, 0, w, 0, 0, w, h)

        val alphaPlane = IntArray(n)
        val rPlane = FloatArray(n)
        val gPlane = FloatArray(n)
        val bPlane = FloatArray(n)

        // Stage 1: sRGB 8-bit -> Linear Rec.2020
        val to2020 = EmreColorScience.SRGB_TO_REC2020
        val m00 = to2020[0]; val m01 = to2020[1]; val m02 = to2020[2]
        val m10 = to2020[3]; val m11 = to2020[4]; val m12 = to2020[5]
        val m20 = to2020[6]; val m21 = to2020[7]; val m22 = to2020[8]

        val useWb = settings.sectionEnabled("wb") && !settings.wb.isIdentity
        val useOptics = settings.sectionEnabled("optics") && !settings.optics.isIdentity
        val useGeometry = settings.sectionEnabled("geometry") && !settings.geometry.isIdentity
        val useNegative = settings.sectionEnabled("negative") && settings.negative.isActive

        // Fuse Bradford WB into Stage 1 when neither Negative nor Geometry/Optics precedes it
        val fuseWbInStage1 = useWb && !useNegative
        val wbMat = if (useWb) {
            EmreColorScience.whiteBalanceMatrix2020(
                settings.wb.tempK.toDouble(),
                settings.wb.tint.toDouble()
            )
        } else null

        val stage1Mat = if (fuseWbInStage1 && wbMat != null) {
            FloatArray(9).also { out ->
                for (row in 0 until 3) {
                    for (col in 0 until 3) {
                        out[row * 3 + col] =
                            wbMat[row * 3 + 0] * to2020[0 * 3 + col] +
                            wbMat[row * 3 + 1] * to2020[1 * 3 + col] +
                            wbMat[row * 3 + 2] * to2020[2 * 3 + col]
                    }
                }
            }
        } else to2020

        val f00 = stage1Mat[0]; val f01 = stage1Mat[1]; val f02 = stage1Mat[2]
        val f10 = stage1Mat[3]; val f11 = stage1Mat[4]; val f12 = stage1Mat[5]
        val f20 = stage1Mat[6]; val f21 = stage1Mat[7]; val f22 = stage1Mat[8]

        parallelRows(h) { yStart, yEnd ->
            var idx = yStart * w
            val end = yEnd * w
            while (idx < end) {
                val argb = pixels[idx]
                alphaPlane[idx] = argb ushr 24
                val sr = EmreColorScience.decodeSrgb8((argb ushr 16) and 0xFF)
                val sg = EmreColorScience.decodeSrgb8((argb ushr 8) and 0xFF)
                val sb = EmreColorScience.decodeSrgb8(argb and 0xFF)
                rPlane[idx] = (f00 * sr + f01 * sg + f02 * sb).coerceAtLeast(0f)
                gPlane[idx] = (f10 * sr + f11 * sg + f12 * sb).coerceAtLeast(0f)
                bPlane[idx] = (f20 * sr + f21 * sg + f22 * sb).coerceAtLeast(0f)
                idx++
            }
        }

        // Stage 1b: Unified Geometry (Perspective) & Optics (Distortion, Lateral CA, Optical Vignette)
        if (useGeometry || (useOptics && settings.optics.hasWarp)) {
            EmreDevelopAdvancedStages.applyGeometryAndOpticsWarp(
                rPlane, gPlane, bPlane, alphaPlane, w, h,
                geometry = if (useGeometry) settings.geometry else GeometrySettings(),
                optics = if (useOptics) settings.optics else OpticsSettings()
            )
        }

        // Stage 1c: Convert Film Negative in Optical Density Space
        if (useNegative) {
            EmreDevelopAdvancedStages.applyConvertNegative(rPlane, gPlane, bPlane, w, h, settings.negative)
            if (wbMat != null) {
                val w00 = wbMat[0]; val w01 = wbMat[1]; val w02 = wbMat[2]
                val w10 = wbMat[3]; val w11 = wbMat[4]; val w12 = wbMat[5]
                val w20 = wbMat[6]; val w21 = wbMat[7]; val w22 = wbMat[8]
                for (i in 0 until n) {
                    val r = rPlane[i]; val g = gPlane[i]; val b = bPlane[i]
                    rPlane[i] = (w00 * r + w01 * g + w02 * b).coerceAtLeast(0f)
                    gPlane[i] = (w10 * r + w11 * g + w12 * b).coerceAtLeast(0f)
                    bPlane[i] = (w20 * r + w21 * g + w22 * b).coerceAtLeast(0f)
                }
            }
        }

        // Stage 1d: Camera Calibration & RGB Channel Mixer (scene-linear Rec.2020)
        val useCalib = settings.sectionEnabled("calibration") && !settings.calibration.isIdentity
        val useChMix = settings.sectionEnabled("channelMixer") && !settings.channelMixer.isIdentity
        if (useCalib || useChMix) {
            EmreDevelopAdvancedStages.applyCalibrationAndChannelMixer(
                rPlane, gPlane, bPlane, n,
                calibration = if (useCalib) settings.calibration else CameraCalibrationSettings(),
                channelMixer = if (useChMix) settings.channelMixer else ChannelMixerSettings.IDENTITY
            )
        }

        // Stage 1e: Spot Removal (Heal/Clone) & Red-Eye / Pet-Eye
        if (settings.sectionEnabled("spots") && settings.spots.isNotEmpty()) {
            EmreDevelopAdvancedStages.applySpots(rPlane, gPlane, bPlane, w, h, settings.spots)
        }
        if (settings.sectionEnabled("redEye") && settings.redEyes.isNotEmpty()) {
            EmreDevelopAdvancedStages.applyRedEyes(rPlane, gPlane, bPlane, w, h, settings.redEyes)
        }

        // Stage 1f: Lens Blur (scene-linear bokeh before exposure, matching LightCraft lens_blur.rs)
        if (settings.sectionEnabled("lensBlur") && settings.lensBlur.isActive) {
            EmreDevelopAdvancedStages.applyLensBlur(rPlane, gPlane, bPlane, w, h, settings.lensBlur, draft)
        }

        // Stage 2 & 3: Exposure + Dark-Channel Prior Dehaze
        val useLight = settings.sectionEnabled("light")
        val useEffects = settings.sectionEnabled("effects")
        val exposureGain = if (useLight && abs(settings.light.exposure) >= 0.005f) {
            2.0.pow(settings.light.exposure.toDouble()).toFloat()
        } else 1f
        val dehazeAmount = if (useEffects) (settings.effects.dehaze / 100f).coerceIn(-1f, 1f) else 0f
        val useDehaze = abs(dehazeAmount) >= 0.005f
        val hazeModel = if (useDehaze) {
            EmreDevelopFilters.buildHazeModel(
                rPlane, gPlane, bPlane, w, h,
                maxProxyEdge = if (draft) 160 else 288
            )
        } else null

        if (exposureGain != 1f || hazeModel != null) {
            val invW = 1f / w.toFloat()
            val invH = 1f / h.toFloat()
            parallelRows(h) { yStart, yEnd ->
                val tmp = FloatArray(3)
                for (y in yStart until yEnd) {
                    val ny = (y + 0.5f) * invH
                    val rowOff = y * w
                    for (x in 0 until w) {
                        val idx = rowOff + x
                        var r = rPlane[idx]
                        var g = gPlane[idx]
                        var b = bPlane[idx]

                        // Positive dehaze runs before highlight compression; negative after.
                        if (hazeModel != null && dehazeAmount > 0f) {
                            EmreDevelopFilters.applyDehazePixel(
                                r, g, b, (x + 0.5f) * invW, ny, hazeModel, dehazeAmount, tmp
                            )
                            r = tmp[0]; g = tmp[1]; b = tmp[2]
                        }

                        if (exposureGain != 1f) {
                            val er = r * exposureGain
                            val eg = g * exposureGain
                            val eb = b * exposureGain
                            val scale = exposureShoulderScale(er, eg, eb, exposureGain, EXPOSURE_KNEE)
                            r = er * scale
                            g = eg * scale
                            b = eb * scale
                        }

                        if (hazeModel != null && dehazeAmount < 0f) {
                            EmreDevelopFilters.applyDehazePixel(
                                r, g, b, (x + 0.5f) * invW, ny, hazeModel, dehazeAmount, tmp
                            )
                            r = tmp[0]; g = tmp[1]; b = tmp[2]
                        }

                        rPlane[idx] = r
                        gPlane[idx] = g
                        bPlane[idx] = b
                    }
                }
            }
        }

        // Stage 4: Edge-Aware Local Tone (Highlights, Shadows, Clarity, Texture)
        val highlights = if (useLight) (settings.light.highlights / 100f).coerceIn(-1f, 1f) else 0f
        val shadows = if (useLight) (settings.light.shadows / 100f).coerceIn(-1f, 1f) else 0f
        val clarity = if (useEffects) (settings.effects.clarity / 100f).coerceIn(-1f, 1f) else 0f
        val rawTexture = if (useEffects) (settings.effects.texture / 100f).coerceIn(-1f, 1f) else 0f
        // LightCraft V13: negative texture smooths at 0.67x strength.
        val texture = if (rawTexture < 0f) rawTexture * 0.67f else rawTexture

        val needLocalTone = abs(highlights) >= 0.005f ||
            abs(shadows) >= 0.005f ||
            abs(clarity) >= 0.005f ||
            abs(texture) >= 0.005f

        if (needLocalTone) {
            applyLocalToneStage(
                rPlane, gPlane, bPlane, w, h,
                highlights = highlights,
                shadows = shadows,
                clarity = clarity,
                texture = texture,
                draft = draft
            )
        }

        // Stage 4b: Local Masking (Sky, Subject, Background, Linear, Radial, Luma/Color Range)
        if (settings.sectionEnabled("masks") && settings.masks.any { it.isActive }) {
            EmreDevelopAdvancedStages.applyMasks(rPlane, gPlane, bPlane, w, h, settings.masks, draft)
        }

        // Stage 5: Global Tone Map (Contrast, Whites, Blacks) + Tone Curves (Parametric & Point)
        val contrast = if (useLight) (settings.light.contrast / 100f).coerceIn(-1f, 1f) else 0f
        val whites = if (useLight) (settings.light.whites / 100f).coerceIn(-1f, 1f) else 0f
        val blacks = if (useLight) (settings.light.blacks / 100f).coerceIn(-1f, 1f) else 0f
        val curveLuts = if (settings.sectionEnabled("curve")) buildToneCurveLuts(settings.curve) else null

        val needGlobalTone = abs(contrast) >= 0.005f ||
            abs(whites) >= 0.005f ||
            abs(blacks) >= 0.005f ||
            curveLuts != null

        if (needGlobalTone) {
            applyGlobalToneAndCurves(
                rPlane, gPlane, bPlane, w, h,
                contrast = contrast,
                whites = whites,
                blacks = blacks,
                curveLuts = curveLuts
            )
        }

        // Stage 6: Perceptual OkLCh Color Stage (8-Band Mixer, Vibrance, Saturation, B&W Mix, 3-Way Grading)
        val needColorStage = settings.treatment == DevelopTreatment.BLACK_AND_WHITE ||
            (settings.sectionEnabled("color") && !settings.color.isIdentity) ||
            (settings.sectionEnabled("mixer") && !settings.mixer.isMixerIdentity) ||
            (settings.sectionEnabled("grading") && !settings.grading.isIdentity)

        if (needColorStage) {
            applyPerceptualColorStage(rPlane, gPlane, bPlane, w, h, settings)
        }

        // Stage 6b: Point Color targeted OkLCh adjustments
        if (settings.sectionEnabled("pointColor") && settings.pointColors.any { !it.isIdentity }) {
            EmreDevelopAdvancedStages.applyPointColors(rPlane, gPlane, bPlane, n, settings.pointColors)
        }

        // Stage 6c: Optics Defringe (Purple / Green chromatic aberration)
        if (useOptics && settings.optics.hasDefringe) {
            EmreDevelopAdvancedStages.applyDefringe(rPlane, gPlane, bPlane, w, h, settings.optics)
        }

        // Stage 7: Detail Stage (Luminance NR, Color NR, Edge-Masked Sharpening)
        if (settings.sectionEnabled("detail") && !settings.detail.isIdentity) {
            applyDetailStage(rPlane, gPlane, bPlane, w, h, settings.detail, draft)
        }

        // Stage 8 & 9: Post-Crop Vignette + Custom 3D/1D LUT + Film Grain + Rec.2020 -> sRGB + Bayer Ordered Dither
        val useVignette = settings.sectionEnabled("vignette") && !settings.vignette.isIdentity
        val useGrain = settings.sectionEnabled("grain") && !settings.grain.isIdentity
        val activeLut = if (settings.sectionEnabled("lut") && settings.lut.isActive) {
            DevelopLutRegistry.resolve(settings.lut.uri)
        } else null
        val lutIntensity = (settings.lut.intensity / 100f).coerceIn(0f, 1f)
        val toSrgb = EmreColorScience.REC2020_TO_SRGB
        val s00 = toSrgb[0]; val s01 = toSrgb[1]; val s02 = toSrgb[2]
        val s10 = toSrgb[3]; val s11 = toSrgb[4]; val s12 = toSrgb[5]
        val s20 = toSrgb[6]; val s21 = toSrgb[7]; val s22 = toSrgb[8]

        // Precompute vignette parameters (LightCraft finish.rs)
        val vigAmount = (settings.vignette.amount / 100f).coerceIn(-1f, 1f)
        val vigStart = 0.15f + (settings.vignette.midpoint / 100f) * 0.95f
        val vigWidth = 0.05f + (settings.vignette.feather / 100f) * 1.10f
        val vigRound = (settings.vignette.roundness / 100f).coerceIn(-1f, 1f)
        val vigAspectMix = ((vigRound + 1f) * 0.5f).coerceIn(0f, 1f)
        val vigPower = if (vigRound >= 0f) 2f else 2f + (-vigRound) * 6f
        val vigHighlights = (settings.vignette.highlights / 100f).coerceIn(0f, 1f)
        val aspect = w.toFloat() / h.toFloat()

        // Precompute grain parameters (resolution-independent)
        val grainAmount = (settings.grain.amount / 100f).coerceIn(0f, 1f) * 0.11f
        val grainScale = 240f / (0.35f + (settings.grain.size / 100f) * 2.15f)
        val grainRoughness = (settings.grain.roughness / 100f).coerceIn(0f, 1f)

        val invW = 1f / w.toFloat()
        val invH = 1f / h.toFloat()

        parallelRows(h) { yStart, yEnd ->
            val lutScratch = if (activeLut != null) FloatArray(3) else null
            for (y in yStart until yEnd) {
                val ny = (y + 0.5f) * invH
                val cy = (ny - 0.5f) * 2f
                val rowOff = y * w
                val bayerRow = (y and 3) shl 2
                for (x in 0 until w) {
                    val idx = rowOff + x
                    var r = rPlane[idx]
                    var g = gPlane[idx]
                    var b = bPlane[idx]

                    if (useVignette) {
                        val nx = (x + 0.5f) * invW
                        val cx = (nx - 0.5f) * 2f
                        val ax = if (aspect > 1f) abs(cx) * (1f + (aspect - 1f) * vigAspectMix) else abs(cx)
                        val ay = if (aspect < 1f) abs(cy) * (1f + (1f / aspect - 1f) * vigAspectMix) else abs(cy)
                        val dist = if (vigPower == 2f) {
                            hypot(ax, ay)
                        } else {
                            (ax.toDouble().pow(vigPower.toDouble()) + ay.toDouble().pow(vigPower.toDouble()))
                                .pow(1.0 / vigPower.toDouble()).toFloat()
                        }
                        val t = EmreColorScience.smoothstep(vigStart, vigStart + vigWidth, dist)
                        if (t > 0f) {
                            val lum = EmreColorScience.luminance2020(r, g, b).coerceIn(0f, 1f)
                            val paintOverlay = settings.vignette.style == VignetteStyle.PAINT_OVERLAY
                            if (vigAmount < 0f) {
                                if (paintOverlay) {
                                    val k = (-vigAmount) * t
                                    val paintLevel = 0.03f
                                    r = r * (1f - k) + paintLevel * k
                                    g = g * (1f - k) + paintLevel * k
                                    b = b * (1f - k) + paintLevel * k
                                } else {
                                    var f = 1f + vigAmount * t
                                    if (settings.vignette.style == VignetteStyle.HIGHLIGHT_PRIORITY && vigHighlights > 0f) {
                                        f += (1f - f) * vigHighlights * EmreColorScience.smoothstep(0.4f, 1.0f, lum)
                                    }
                                    r *= f; g *= f; b *= f
                                }
                            } else {
                                val k = vigAmount * t * 0.85f
                                val target = if (paintOverlay) 0.97f else 1f
                                r += (target - r).coerceAtLeast(0f) * k
                                g += (target - g).coerceAtLeast(0f) * k
                                b += (target - b).coerceAtLeast(0f) * k
                            }
                        }
                    }

                    // Linear Rec.2020 -> Linear sRGB with gamut-preserving soft desaturation
                    var sr = s00 * r + s01 * g + s02 * b
                    var sg = s10 * r + s11 * g + s12 * b
                    var sb = s20 * r + s21 * g + s22 * b

                    val minC = min(sr, min(sg, sb))
                    if (minC < 0f) {
                        val lum = (0.2126f * sr + 0.7152f * sg + 0.0722f * sb).coerceAtLeast(0f)
                        val denom = lum - minC
                        if (denom > 1e-6f) {
                            val t = lum / denom
                            sr = lum + (sr - lum) * t
                            sg = lum + (sg - lum) * t
                            sb = lum + (sb - lum) * t
                        }
                    }

                    if (activeLut != null && lutScratch != null && lutIntensity > 0f) {
                        applyLutToLinearSrgb(sr, sg, sb, activeLut, lutIntensity, lutScratch)
                        sr = lutScratch[0]
                        sg = lutScratch[1]
                        sb = lutScratch[2]
                    }

                    if (useGrain) {
                        val nx = (x + 0.5f) * invW
                        val nVal = EmreDevelopFilters.grainNoise(nx, ny, grainScale, grainRoughness)
                        val lum = (0.2126f * sr + 0.7152f * sg + 0.0722f * sb).coerceIn(0f, 1f)
                        // Fades smoothly out in deep blacks and specular whites (LightCraft V7).
                        val envelope = 4f * lum * (1f - lum)
                        val delta = nVal * grainAmount * (0.25f + 0.75f * envelope)
                        sr += delta
                        sg += delta
                        sb += delta
                    }

                    val dither = BAYER_4X4[bayerRow + (x and 3)]
                    val r8 = EmreColorScience.encodeSrgb8(sr + dither)
                    val g8 = EmreColorScience.encodeSrgb8(sg + dither)
                    val b8 = EmreColorScience.encodeSrgb8(sb + dither)
                    pixels[idx] = (alphaPlane[idx] shl 24) or (r8 shl 16) or (g8 shl 8) or b8
                }
            }
        }

        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            setPixels(pixels, 0, w, 0, 0, w, h)
        }
    }

    /**
     * Evaluates a display-referred `.cube` / `.3dl` [lut] on a linear sRGB triplet `(sr, sg, sb)`,
     * blending by [intensity] in `[0f, 1f]` and writing the resulting linear sRGB triplet into [out].
     */
    internal fun applyLutToLinearSrgb(
        sr: Float,
        sg: Float,
        sb: Float,
        lut: EmreFilmColorPipeline.ParsedLut,
        intensity: Float,
        out: FloatArray
    ) {
        val k = intensity.coerceIn(0f, 1f)
        if (k <= 0f) {
            out[0] = sr; out[1] = sg; out[2] = sb
            return
        }
        val dispR = EmreColorScience.linearToSrgb(sr.coerceIn(0f, 1f)).coerceIn(0f, 1f)
        val dispG = EmreColorScience.linearToSrgb(sg.coerceIn(0f, 1f)).coerceIn(0f, 1f)
        val dispB = EmreColorScience.linearToSrgb(sb.coerceIn(0f, 1f)).coerceIn(0f, 1f)
        lut.apply(dispR, dispG, dispB, out)
        val blendedR = (dispR + (out[0] - dispR) * k).coerceIn(0f, 1f)
        val blendedG = (dispG + (out[1] - dispG) * k).coerceIn(0f, 1f)
        val blendedB = (dispB + (out[2] - dispB) * k).coerceIn(0f, 1f)
        out[0] = EmreColorScience.srgbToLinear(blendedR)
        out[1] = EmreColorScience.srgbToLinear(blendedG)
        out[2] = EmreColorScience.srgbToLinear(blendedB)
    }

    // -------------------------------------------------------------------------
    // Stage 2: LightCraft V22 Display-Referred Exposure Shoulder
    // -------------------------------------------------------------------------

    internal fun exposureShoulderScale(r: Float, g: Float, b: Float, gain: Float, knee: Float): Float {
        val y = max(r, max(g, b))
        if (knee <= 0f || gain <= 1f || y <= knee) return 1f
        val m = y / gain
        val f = if (m >= 1f) {
            1f + (m - 1f) * gain
        } else {
            val zw = (gain - knee) / (1f - knee)
            val z = (y - knee) / (1f - knee)
            knee + (1f - knee) * z * (1f + z / (zw * zw)) / (1f + z)
        }
        return f / y
    }

    // -------------------------------------------------------------------------
    // Stage 4: Edge-Aware Local Tone (Highlights, Shadows, Clarity, Texture)
    // -------------------------------------------------------------------------

    private fun applyLocalToneStage(
        rPlane: FloatArray,
        gPlane: FloatArray,
        bPlane: FloatArray,
        w: Int,
        h: Int,
        highlights: Float,
        shadows: Float,
        clarity: Float,
        texture: Float,
        draft: Boolean
    ) {
        val n = w * h
        val logLum = FloatArray(n)
        parallelRows(h) { yStart, yEnd ->
            var i = yStart * w
            val end = yEnd * w
            while (i < end) {
                val lum = EmreColorScience.luminance2020(rPlane[i], gPlane[i], bPlane[i]).coerceAtLeast(1e-4f)
                // Log2 luminance centered near middle grey (0.18 -> ~0)
                logLum[i] = (ln(lum / 0.18f) / 0.6931472f)
                i++
            }
        }

        val longEdge = max(w, h)
        val proxyMax = if (draft) 192 else 384
        val scale = if (longEdge > proxyMax) proxyMax.toFloat() / longEdge.toFloat() else 1f
        val pw = max(4, (w * scale).roundToInt())
        val ph = max(4, (h * scale).roundToInt())

        val needBase = abs(highlights) >= 0.005f || abs(shadows) >= 0.005f || abs(clarity) >= 0.005f
        val baseProxy = if (needBase) {
            val down = EmreDevelopFilters.downsamplePlane(logLum, w, h, pw, ph)
            val rad = max(2, (0.045f * max(pw, ph)).roundToInt())
            EmreDevelopFilters.guidedSelfFilter(down, pw, ph, rad, eps = 0.25f)
        } else null

        val textureBlur = if (abs(texture) >= 0.005f) {
            val texRad = max(1, (0.0035f * longEdge).roundToInt().coerceIn(1, if (draft) 3 else 6))
            EmreDevelopFilters.boxBlur(logLum, w, h, texRad)
        } else null

        val invW = 1f / w.toFloat()
        val invH = 1f / h.toFloat()

        parallelRows(h) { yStart, yEnd ->
            for (y in yStart until yEnd) {
                val ny = (y + 0.5f) * invH
                val rowOff = y * w
                for (x in 0 until w) {
                    val idx = rowOff + x
                    val ll = logLum[idx]
                    var deltaEv = 0f

                    if (baseProxy != null) {
                        val base = EmreDevelopFilters.sampleBilinear(baseProxy, pw, ph, (x + 0.5f) * invW, ny)
                        if (abs(shadows) >= 0.005f) {
                            val weight = 1f - EmreColorScience.smoothstep(-4.8f, 0.3f, base)
                            deltaEv += shadows * 1.55f * weight * sqrt(weight.coerceAtLeast(0f))
                        }
                        if (abs(highlights) >= 0.005f) {
                            deltaEv += highlights * 1.55f * EmreColorScience.smoothstep(-1.0f, 2.8f, base)
                        }
                        if (abs(clarity) >= 0.005f) {
                            val detail = (ll - base).coerceIn(-2.5f, 2.5f)
                            val midtone = exp(-((base / 3.2f) * (base / 3.2f)))
                            deltaEv += clarity * 0.85f * detail * (0.35f + 0.65f * midtone)
                        }
                    }

                    if (textureBlur != null) {
                        val detail = (ll - textureBlur[idx]).coerceIn(-1.0f, 1.0f)
                        val tame = 1f - 0.6f * EmreColorScience.smoothstep(0.4f, 1.6f, abs(detail))
                        deltaEv += texture * 1.1f * detail * tame
                    }

                    if (abs(deltaEv) > 1e-4f) {
                        val mult = 2.0.pow(deltaEv.coerceIn(-4f, 4f).toDouble()).toFloat()
                        rPlane[idx] = (rPlane[idx] * mult).coerceAtLeast(0f)
                        gPlane[idx] = (gPlane[idx] * mult).coerceAtLeast(0f)
                        bPlane[idx] = (bPlane[idx] * mult).coerceAtLeast(0f)
                    }
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // Stage 5: Global Tone Map (Contrast, Whites, Blacks) & Tone Curves
    // -------------------------------------------------------------------------

    private data class ResolvedCurves(
        val master: FloatArray?,
        val red: FloatArray?,
        val green: FloatArray?,
        val blue: FloatArray?
    )

    private fun buildToneCurveLuts(curve: ToneCurveSettings): ResolvedCurves? {
        if (curve.isIdentity) return null

        val hasParametric = abs(curve.parametricHighlights) >= 0.1f ||
            abs(curve.parametricLights) >= 0.1f ||
            abs(curve.parametricDarks) >= 0.1f ||
            abs(curve.parametricShadows) >= 0.1f

        val hasRgbPoint = !ToneCurveSettings.isIdentityPoints(curve.rgbPoints)
        val masterLut = if (hasParametric || hasRgbPoint) {
            val baseLut = if (hasRgbPoint) {
                EmreColorScience.MonotoneCurve(curve.rgbPoints.map { it.x to it.y }).toLut(1024)
            } else {
                FloatArray(1024) { it / 1023f }
            }
            if (hasParametric) {
                val pSh = curve.parametricShadows / 100f
                val pDk = curve.parametricDarks / 100f
                val pLt = curve.parametricLights / 100f
                val pHi = curve.parametricHighlights / 100f
                FloatArray(1024) { i ->
                    val x = baseLut[i]
                    val wSh = gaussianBell(x, 0.12f, 0.16f) * (1f - x)
                    val wDk = gaussianBell(x, 0.32f, 0.18f)
                    val wLt = gaussianBell(x, 0.68f, 0.18f)
                    val wHi = gaussianBell(x, 0.88f, 0.16f) * x
                    val delta = (pSh * wSh + pDk * wDk + pLt * wLt + pHi * wHi) * 0.24f
                    (x + delta).coerceIn(0f, 1f)
                }
            } else {
                baseLut
            }
        } else null

        val rLut = if (!ToneCurveSettings.isIdentityPoints(curve.redPoints)) {
            EmreColorScience.MonotoneCurve(curve.redPoints.map { it.x to it.y }).toLut(1024)
        } else null
        val gLut = if (!ToneCurveSettings.isIdentityPoints(curve.greenPoints)) {
            EmreColorScience.MonotoneCurve(curve.greenPoints.map { it.x to it.y }).toLut(1024)
        } else null
        val bLut = if (!ToneCurveSettings.isIdentityPoints(curve.bluePoints)) {
            EmreColorScience.MonotoneCurve(curve.bluePoints.map { it.x to it.y }).toLut(1024)
        } else null

        return ResolvedCurves(masterLut, rLut, gLut, bLut)
    }

    private fun gaussianBell(x: Float, center: Float, sigma: Float): Float {
        val d = (x - center) / sigma
        return exp(-0.5f * d * d)
    }

    private fun applyGlobalToneAndCurves(
        rPlane: FloatArray,
        gPlane: FloatArray,
        bPlane: FloatArray,
        w: Int,
        h: Int,
        contrast: Float,
        whites: Float,
        blacks: Float,
        curveLuts: ResolvedCurves?
    ) {
        val whiteScale = 1f + whites * 0.45f
        val blackLift = blacks * 0.06f
        val contrastPow = if (contrast >= 0f) 1f + contrast * 0.75f else 1f / (1f - contrast * 0.65f)

        parallelRows(h) { yStart, yEnd ->
            var i = yStart * w
            val end = yEnd * w
            while (i < end) {
                var r = rPlane[i]
                var g = gPlane[i]
                var b = bPlane[i]

                // Apply Whites / Blacks & Contrast in perceptual display-gamma domain (hue-preserving luminance scaling)
                if (abs(contrast) >= 0.005f || abs(whites) >= 0.005f || abs(blacks) >= 0.005f) {
                    val lum = EmreColorScience.luminance2020(r, g, b).coerceAtLeast(0f)
                    val s = EmreColorScience.linearToSrgb(lum.coerceIn(0f, 1.5f))
                    var outS = (s * whiteScale + blackLift).coerceIn(0f, 1.25f)
                    if (abs(contrast) >= 0.005f) {
                        val c = outS.coerceIn(0f, 1f)
                        // Filmic S-curve around perceptual midpoint 0.5
                        outS = if (c <= 0.5f) {
                            0.5f * (2f * c).toDouble().pow(contrastPow.toDouble()).toFloat()
                        } else {
                            1f - 0.5f * (2f * (1f - c)).toDouble().pow(contrastPow.toDouble()).toFloat()
                        }
                    }
                    val targetLum = EmreColorScience.srgbToLinear(outS.coerceIn(0f, 1f))
                    if (lum > 1e-5f) {
                        val ratio = (targetLum / lum).coerceIn(0f, 8f)
                        r *= ratio; g *= ratio; b *= ratio
                    } else if (targetLum > 0f) {
                        r += targetLum; g += targetLum; b += targetLum
                    }
                }

                // Tone curves in sRGB-encoded perceptual domain
                if (curveLuts != null) {
                    if (curveLuts.master != null) {
                        val lum = EmreColorScience.luminance2020(r, g, b).coerceAtLeast(0f)
                        val s = EmreColorScience.linearToSrgb(lum.coerceIn(0f, 1f))
                        val mappedS = EmreColorScience.sampleLut(curveLuts.master, s)
                        val mappedLin = EmreColorScience.srgbToLinear(mappedS)
                        if (lum > 1e-5f) {
                            val ratio = (mappedLin / lum).coerceIn(0f, 8f)
                            r *= ratio; g *= ratio; b *= ratio
                        } else {
                            r = mappedLin; g = mappedLin; b = mappedLin
                        }
                    }
                    if (curveLuts.red != null) {
                        r = EmreColorScience.srgbToLinear(
                            EmreColorScience.sampleLut(curveLuts.red, EmreColorScience.linearToSrgb(r.coerceIn(0f, 1f)))
                        )
                    }
                    if (curveLuts.green != null) {
                        g = EmreColorScience.srgbToLinear(
                            EmreColorScience.sampleLut(curveLuts.green, EmreColorScience.linearToSrgb(g.coerceIn(0f, 1f)))
                        )
                    }
                    if (curveLuts.blue != null) {
                        b = EmreColorScience.srgbToLinear(
                            EmreColorScience.sampleLut(curveLuts.blue, EmreColorScience.linearToSrgb(b.coerceIn(0f, 1f)))
                        )
                    }
                }

                rPlane[i] = r.coerceAtLeast(0f)
                gPlane[i] = g.coerceAtLeast(0f)
                bPlane[i] = b.coerceAtLeast(0f)
                i++
            }
        }
    }

    // -------------------------------------------------------------------------
    // Stage 6: Perceptual OkLCh Color Stage (Mixer, Vibrance, Saturation, B&W, Grading)
    // -------------------------------------------------------------------------

    private data class ResolvedWheel(
        val aTint: Float,
        val bTint: Float,
        val lumDelta: Float
    )

    private fun resolveWheel(w: GradingWheel, scale: Float): ResolvedWheel {
        val sat = (w.saturation / 100f).coerceIn(0f, 1f) * 0.14f * scale
        val rad = Math.toRadians(w.hue.toDouble())
        return ResolvedWheel(
            aTint = (cos(rad) * sat).toFloat(),
            bTint = (sin(rad) * sat).toFloat(),
            lumDelta = (w.luminance / 100f).coerceIn(-1f, 1f) * 0.14f
        )
    }

    private fun applyPerceptualColorStage(
        rPlane: FloatArray,
        gPlane: FloatArray,
        bPlane: FloatArray,
        w: Int,
        h: Int,
        settings: EmreDevelopSettings
    ) {
        val isBw = settings.treatment == DevelopTreatment.BLACK_AND_WHITE
        val useMixer = !isBw && settings.sectionEnabled("mixer") && !settings.mixer.isMixerIdentity
        val useBwMix = isBw && settings.sectionEnabled("mixer") && !settings.mixer.isBwMixIdentity
        val useColor = settings.sectionEnabled("color")
        val vibrance = if (useColor) (settings.color.vibrance / 100f).coerceIn(-1f, 1f) else 0f
        val saturation = if (useColor) (settings.color.saturation / 100f).coerceIn(-1f, 1f) else 0f
        val useGrading = settings.sectionEnabled("grading") && !settings.grading.isIdentity

        val bandHues = FloatArray(8) { settings.mixer.bands[it].hue / 100f * 0.55f }
        val bandSats = FloatArray(8) { settings.mixer.bands[it].saturation / 100f }
        val bandLums = FloatArray(8) { settings.mixer.bands[it].luminance / 100f * 0.28f }
        val bwWeights = FloatArray(8) { settings.mixer.bwMix[it] / 100f * 0.35f }
        val bands = ColorMixerBand.entries

        // Color Grading wheels (LightCraft V13 global wheel = 0.45x tint)
        val shWheel = resolveWheel(settings.grading.shadows, 1.0f)
        val midWheel = resolveWheel(settings.grading.midtones, 1.0f)
        val hiWheel = resolveWheel(settings.grading.highlights, 1.0f)
        val glWheel = resolveWheel(settings.grading.global, 0.45f)
        val balance = (settings.grading.balance / 100f).coerceIn(-1f, 1f) * 0.25f
        val blendWidth = 0.15f + (settings.grading.blending / 100f).coerceIn(0f, 1f) * 0.55f

        parallelRows(h) { yStart, yEnd ->
            val lab = FloatArray(3)
            val rgb = FloatArray(3)
            var i = yStart * w
            val end = yEnd * w
            while (i < end) {
                EmreColorScience.oklabFrom2020(rPlane[i], gPlane[i], bPlane[i], lab, 0)
                var l = lab[0]
                var a = lab[1]
                var b = lab[2]
                var c = hypot(a, b)
                var hueRad = atan2(b, a)

                // 8-Band OkLCh Color Mixer
                if (useMixer && c > 1e-4f) {
                    val hueDeg = ((Math.toDegrees(hueRad.toDouble()).toFloat() % 360f) + 360f) % 360f
                    var dHue = 0f
                    var dSat = 0f
                    var dLum = 0f
                    for (bi in 0 until 8) {
                        val band = bands[bi]
                        val diff = EmreColorScience.wrapAngleDeg(hueDeg - band.oklchCenterDeg)
                        val sigma = if (diff < 0f) band.leftSigmaDeg else band.rightSigmaDeg
                        val z = diff / sigma
                        val weight = exp(-0.5f * z * z)
                        if (weight > 1e-3f) {
                            dHue += weight * bandHues[bi]
                            dSat += weight * bandSats[bi]
                            dLum += weight * bandLums[bi]
                        }
                    }
                    val chromaMask = min(1f, c / 0.12f)
                    hueRad += dHue * chromaMask
                    c = (c * (1f + dSat).coerceAtLeast(0f))
                    l = (l + dLum * chromaMask * sqrt(l.coerceAtLeast(0.05f))).coerceIn(0f, 1.2f)
                }

                // Skin-tone-protecting Vibrance & Saturation (LightCraft colorops.rs)
                if (!isBw) {
                    if (abs(vibrance) >= 0.005f) {
                        val low = 1f - (c / 0.22f).coerceIn(0f, 1f)
                        val skinAngle = EmreColorScience.wrapAngleRad(hueRad - SKIN_HUE_RAD)
                        val skinProtect = if (vibrance > 0f) {
                            1f - 0.6f * exp(-((skinAngle / 0.35f) * (skinAngle / 0.35f)))
                        } else 1f
                        c *= (1f + vibrance * low * low * skinProtect * 1.2f).coerceAtLeast(0f)
                    }
                    if (abs(saturation) >= 0.005f) {
                        c *= (1f + saturation).coerceAtLeast(0f)
                    }
                } else {
                    // Black & White 8-Band Luminance Mix
                    if (useBwMix && c > 1e-4f) {
                        val hueDeg = ((Math.toDegrees(hueRad.toDouble()).toFloat() % 360f) + 360f) % 360f
                        var dLum = 0f
                        for (bi in 0 until 8) {
                            val band = bands[bi]
                            val diff = EmreColorScience.wrapAngleDeg(hueDeg - band.oklchCenterDeg)
                            val sigma = if (diff < 0f) band.leftSigmaDeg else band.rightSigmaDeg
                            val z = diff / sigma
                            dLum += exp(-0.5f * z * z) * bwWeights[bi]
                        }
                        val chromaMask = min(1f, c / 0.10f)
                        l = (l + dLum * chromaMask).coerceIn(0f, 1.2f)
                    }
                    c = 0f
                }

                a = c * cos(hueRad)
                b = c * sin(hueRad)

                // 3-Way + Global Color Grading Wheels in OkLab
                if (useGrading) {
                    val lClamped = l.coerceIn(0f, 1f)
                    val pivot = (0.5f + balance).coerceIn(0.15f, 0.85f)
                    val wSh = 1f - EmreColorScience.smoothstep(pivot - blendWidth, pivot + blendWidth * 0.4f, lClamped)
                    val wHi = EmreColorScience.smoothstep(pivot - blendWidth * 0.4f, pivot + blendWidth, lClamped)
                    val wMid = (4f * lClamped * (1f - lClamped)).coerceIn(0f, 1f)
                    val wGl = (0.25f + 0.75f * wMid)

                    // Damp tint slightly on already-saturated pixels to keep highlights/shadows natural
                    val chromaDamp = 1f - 0.35f * (c / 0.25f).coerceIn(0f, 1f)

                    a += (shWheel.aTint * wSh + midWheel.aTint * wMid + hiWheel.aTint * wHi + glWheel.aTint * wGl) * chromaDamp
                    b += (shWheel.bTint * wSh + midWheel.bTint * wMid + hiWheel.bTint * wHi + glWheel.bTint * wGl) * chromaDamp
                    l = (l + shWheel.lumDelta * wSh + midWheel.lumDelta * wMid + hiWheel.lumDelta * wHi + glWheel.lumDelta * wGl)
                        .coerceIn(0f, 1.2f)
                }

                EmreColorScience.oklabTo2020(l, a, b, rgb, 0)
                rPlane[i] = rgb[0].coerceAtLeast(0f)
                gPlane[i] = rgb[1].coerceAtLeast(0f)
                bPlane[i] = rgb[2].coerceAtLeast(0f)
                i++
            }
        }
    }

    // -------------------------------------------------------------------------
    // Stage 7: Detail Stage (Luminance NR, Color NR, Edge-Masked Sharpening)
    // -------------------------------------------------------------------------

    private fun applyDetailStage(
        rPlane: FloatArray,
        gPlane: FloatArray,
        bPlane: FloatArray,
        w: Int,
        h: Int,
        detail: DetailSettings,
        draft: Boolean
    ) {
        val n = w * h
        val lumNr = (detail.luminanceNr / 100f).coerceIn(0f, 1f)
        val colNr = (detail.colorNr / 100f).coerceIn(0f, 1f)
        val sharpAmt = (detail.sharpenAmount / 100f).coerceIn(0f, 1.5f)
        val sharpMask = (detail.sharpenMasking / 100f).coerceIn(0f, 1f)

        // Luminance & Color Noise Reduction on Y, (R-Y), (B-Y) (LightCraft V6 model)
        if (lumNr >= 0.01f || colNr >= 0.01f) {
            val yPlane = FloatArray(n)
            val ryPlane = FloatArray(n)
            val byPlane = FloatArray(n)
            for (i in 0 until n) {
                val y = EmreColorScience.luminance2020(rPlane[i], gPlane[i], bPlane[i])
                yPlane[i] = y
                ryPlane[i] = rPlane[i] - y
                byPlane[i] = bPlane[i] - y
            }

            val smoothY = if (lumNr >= 0.01f) {
                val rad = if (draft) 2 else 3
                val eps = 0.0005f + lumNr * lumNr * 0.012f
                EmreDevelopFilters.guidedSelfFilter(yPlane, w, h, rad, eps)
            } else yPlane

            val smoothRy = if (colNr >= 0.01f) {
                val rad = if (draft) 2 else 4
                EmreDevelopFilters.boxBlur(ryPlane, w, h, rad)
            } else ryPlane

            val smoothBy = if (colNr >= 0.01f) {
                val rad = if (draft) 2 else 4
                EmreDevelopFilters.boxBlur(byPlane, w, h, rad)
            } else byPlane

            val invG = 1f / 0.6780f
            parallelRows(h) { yStart, yEnd ->
                var i = yStart * w
                val end = yEnd * w
                while (i < end) {
                    val y = yPlane[i] + (smoothY[i] - yPlane[i]) * (lumNr * 0.85f)
                    val ry = ryPlane[i] + (smoothRy[i] - ryPlane[i]) * (colNr * 0.90f)
                    val by = byPlane[i] + (smoothBy[i] - byPlane[i]) * (colNr * 0.90f)
                    val r = (y + ry).coerceAtLeast(0f)
                    val b = (y + by).coerceAtLeast(0f)
                    val g = ((y - 0.2627f * r - 0.0593f * b) * invG).coerceAtLeast(0f)
                    rPlane[i] = r; gPlane[i] = g; bPlane[i] = b
                    i++
                }
            }
        }

        // Edge-Masked Unsharp Mask Sharpening on luminance
        if (sharpAmt >= 0.01f) {
            val lum = FloatArray(n) { i ->
                EmreColorScience.linearToSrgb(
                    EmreColorScience.luminance2020(rPlane[i], gPlane[i], bPlane[i]).coerceIn(0f, 1f)
                )
            }
            val rad = detail.sharpenRadius.roundToInt().coerceIn(1, if (draft) 2 else 4)
            val blurred = EmreDevelopFilters.boxBlur(lum, w, h, rad)
            val maskThresh = sharpMask * 0.08f

            parallelRows(h) { yStart, yEnd ->
                var i = yStart * w
                val end = yEnd * w
                while (i < end) {
                    val diff = lum[i] - blurred[i]
                    val absDiff = abs(diff)
                    val maskWeight = if (maskThresh > 0f) {
                        EmreColorScience.smoothstep(maskThresh * 0.5f, maskThresh * 2.0f, absDiff)
                    } else 1f
                    val boost = diff.coerceIn(-0.25f, 0.25f) * sharpAmt * 1.35f * maskWeight
                    if (abs(boost) > 1e-4f) {
                        val oldLum = EmreColorScience.luminance2020(rPlane[i], gPlane[i], bPlane[i])
                        val newLum = EmreColorScience.srgbToLinear((lum[i] + boost).coerceIn(0f, 1f))
                        if (oldLum > 1e-5f) {
                            val ratio = (newLum / oldLum).coerceIn(0.25f, 3.0f)
                            rPlane[i] *= ratio
                            gPlane[i] *= ratio
                            bPlane[i] *= ratio
                        }
                    }
                    i++
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // Auto Tone, Auto White Balance & Live RGB Histogram
    // -------------------------------------------------------------------------

    /**
     * LightCraft-inspired Auto Fix: estimates neutral white balance (gray-world with
     * specular/dark exclusion) and optimal Exposure, Contrast, Highlights, Shadows,
     * Whites, Blacks, and Vibrance from luminance percentiles.
     */
    fun computeAutoDevelop(source: Bitmap, current: EmreDevelopSettings): EmreDevelopSettings {
        val w = source.width
        val h = source.height
        if (w <= 0 || h <= 0) return current

        val step = max(1, max(w, h) / 256)
        val lumSamples = ArrayList<Float>((w / step + 1) * (h / step + 1))
        var sumR = 0.0
        var sumG = 0.0
        var sumB = 0.0
        var wbCount = 0
        var satSum = 0.0

        var y = 0
        while (y < h) {
            var x = 0
            while (x < w) {
                val c = source.getPixel(x, y)
                val r = EmreColorScience.decodeSrgb8(Color.red(c))
                val g = EmreColorScience.decodeSrgb8(Color.green(c))
                val b = EmreColorScience.decodeSrgb8(Color.blue(c))
                val lum = 0.2126f * r + 0.7152f * g + 0.0722f * b
                lumSamples.add(lum)

                val maxC = max(r, max(g, b))
                val minC = min(r, min(g, b))
                if (maxC > 1e-4f) {
                    satSum += ((maxC - minC) / maxC).toDouble()
                }
                // Exclude clipped highlights and noisy shadows from WB estimation
                if (lum in 0.03f..0.85f) {
                    sumR += r; sumG += g; sumB += b; wbCount++
                }
                x += step
            }
            y += step
        }

        if (lumSamples.isEmpty()) return current
        lumSamples.sort()
        fun pct(p: Float): Float = lumSamples[((lumSamples.size - 1) * p).roundToInt().coerceIn(0, lumSamples.lastIndex)]

        val p02 = pct(0.02f)
        val p15 = pct(0.15f)
        val p50 = pct(0.50f)
        val p85 = pct(0.85f)
        val p98 = pct(0.98f)

        // Target median linear luminance around 0.18 (middle grey)
        val targetMid = 0.19f
        val safeMid = p50.coerceIn(0.015f, 0.85f)
        val rawEv = (ln(targetMid / safeMid) / 0.6931472f) * 0.65f
        val exposure = rawEv.coerceIn(-1.5f, 1.5f)

        val dynamicRange = p98 - p02
        val contrast = ((0.65f - dynamicRange) * 45f).coerceIn(-15f, 28f)
        val highlights = if (p98 > 0.85f) (-((p98 - 0.82f) * 180f)).coerceIn(-45f, 0f) else ((0.75f - p85) * 30f).coerceIn(-10f, 18f)
        val shadows = if (p15 < 0.06f) ((0.08f - p15) * 480f).coerceIn(0f, 45f) else 0f
        val whites = if (p98 < 0.78f) ((0.85f - p98) * 55f).coerceIn(0f, 25f) else 0f
        val blacks = if (p02 > 0.025f) (-(p02 * 260f)).coerceIn(-25f, 0f) else 0f

        val meanSat = (satSum / lumSamples.size.toDouble()).toFloat()
        val vibrance = ((0.42f - meanSat) * 55f).coerceIn(0f, 24f)

        // Estimate Auto White Balance (with gentle 55% damping to preserve natural mood)
        var wb = current.wb
        if (wbCount > 32 && sumG > 1e-4) {
            val avgR = sumR / wbCount
            val avgG = sumG / wbCount
            val avgB = sumB / wbCount
            val xyz = EmreColorScience.mulVec3(EmreColorScience.SRGB.toXyz(), doubleArrayOf(avgR, avgG, avgB))
            val sumXyz = xyz[0] + xyz[1] + xyz[2]
            if (sumXyz > 1e-6) {
                val (estTemp, estTint) = EmreColorScience.xyToTempTint(
                    EmreColorScience.Xy(xyz[0] / sumXyz, xyz[1] / sumXyz)
                )
                val dampedTemp = (6500.0 + (estTemp - 6500.0) * 0.55).coerceIn(3200.0, 9500.0).toFloat()
                val dampedTint = (estTint * 0.45).coerceIn(-35.0, 35.0).toFloat()
                wb = WhiteBalanceSettings(
                    preset = WhiteBalancePreset.AUTO,
                    tempK = dampedTemp,
                    tint = dampedTint
                )
            }
        }

        return current.copy(
            wb = wb,
            light = LightSettings(
                exposure = (exposure * 20f).roundToInt() / 20f,
                contrast = contrast.roundToInt().toFloat(),
                highlights = highlights.roundToInt().toFloat(),
                shadows = shadows.roundToInt().toFloat(),
                whites = whites.roundToInt().toFloat(),
                blacks = blacks.roundToInt().toFloat()
            ),
            color = current.color.copy(vibrance = vibrance.roundToInt().toFloat())
        )
    }

    /**
     * Computes a fast 256-bin RGB + Luma histogram for live preview feedback.
     */
    fun computeHistogram(bitmap: Bitmap): DevelopHistogram {
        val w = bitmap.width
        val h = bitmap.height
        val red = IntArray(256)
        val green = IntArray(256)
        val blue = IntArray(256)
        val luma = IntArray(256)
        if (w <= 0 || h <= 0) {
            return DevelopHistogram(red, green, blue, luma, 1, false, false)
        }

        val step = max(1, max(w, h) / 240)
        val rowBuf = IntArray(w)
        var total = 0
        var y = 0
        while (y < h) {
            bitmap.getPixels(rowBuf, 0, w, 0, y, w, 1)
            var x = 0
            while (x < w) {
                val c = rowBuf[x]
                val r = (c ushr 16) and 0xFF
                val g = (c ushr 8) and 0xFF
                val b = c and 0xFF
                val l = ((r * 54 + g * 183 + b * 19) ushr 8).coerceIn(0, 255)
                red[r]++
                green[g]++
                blue[b]++
                luma[l]++
                total++
                x += step
            }
            y += step
        }

        // Ignore extreme 0 and 255 spikes when scaling histogram height for readability
        var maxBin = 1
        for (i in 2..253) {
            maxBin = max(maxBin, max(luma[i], max(red[i], max(green[i], blue[i]))))
        }
        val clipThresh = max(1, (total * 0.015f).roundToInt())
        val shadowClipped = luma[0] + luma[1] > clipThresh
        val highlightClipped = luma[254] + luma[255] > clipThresh

        return DevelopHistogram(
            red = red,
            green = green,
            blue = blue,
            luma = luma,
            maxBin = maxBin,
            shadowClipped = shadowClipped,
            highlightClipped = highlightClipped
        )
    }

    // -------------------------------------------------------------------------
    // Parallel Row-Stripe Execution Helper
    // -------------------------------------------------------------------------

    private fun parallelRows(height: Int, task: (yStart: Int, yEnd: Int) -> Unit) {
        val cores = Runtime.getRuntime().availableProcessors().coerceIn(1, 8)
        if (cores <= 1 || height < 96) {
            task(0, height)
            return
        }
        val chunks = min(cores, height / 32).coerceAtLeast(1)
        if (chunks <= 1) {
            task(0, height)
            return
        }
        val pool = ForkJoinPool.commonPool()
        val tasks = ArrayList<Callable<Unit>>(chunks)
        val rowsPerChunk = (height + chunks - 1) / chunks
        for (c in 0 until chunks) {
            val yStart = c * rowsPerChunk
            val yEnd = min(height, yStart + rowsPerChunk)
            if (yStart < yEnd) {
                tasks.add(Callable { task(yStart, yEnd) })
            }
        }
        pool.invokeAll(tasks)
    }
}
