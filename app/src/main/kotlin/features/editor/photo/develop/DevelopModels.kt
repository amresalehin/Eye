package com.amresalehin.emre.imagestudio.develop

import androidx.compose.runtime.Immutable
import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

enum class DevelopTreatment(val label: String) {
    COLOR("Color"),
    BLACK_AND_WHITE("B&W")
}

enum class WhiteBalancePreset(
    val label: String,
    val tempK: Float?,
    val tint: Float?
) {
    AS_SHOT("As Shot", null, null),
    AUTO("Auto", null, null),
    DAYLIGHT("Daylight", 5500f, 10f),
    CLOUDY("Cloudy", 6500f, 10f),
    SHADE("Shade", 7500f, 10f),
    TUNGSTEN("Tungsten", 2850f, 0f),
    FLUORESCENT("Fluorescent", 3800f, 21f),
    FLASH("Flash", 5500f, 0f),
    CUSTOM("Custom", null, null)
}

@Immutable
data class WhiteBalanceSettings(
    val preset: WhiteBalancePreset = WhiteBalancePreset.AS_SHOT,
    val tempK: Float = 6500f,  // 2000..15000 K (D65 neutral = 6500)
    val tint: Float = 0f       // -100..+100 (negative = green, positive = magenta)
) {
    val isIdentity: Boolean
        get() = abs(tempK - 6500f) < 1f && abs(tint) < 0.05f
}

@Immutable
data class LightSettings(
    val exposure: Float = 0f,     // -5.0..+5.0 EV
    val contrast: Float = 0f,     // -100..+100
    val highlights: Float = 0f,   // -100..+100
    val shadows: Float = 0f,      // -100..+100
    val whites: Float = 0f,       // -100..+100
    val blacks: Float = 0f        // -100..+100
) {
    val isIdentity: Boolean
        get() = abs(exposure) < 0.005f &&
            abs(contrast) < 0.1f &&
            abs(highlights) < 0.1f &&
            abs(shadows) < 0.1f &&
            abs(whites) < 0.1f &&
            abs(blacks) < 0.1f
}

@Immutable
data class CurvePoint(
    val x: Float,
    val y: Float
)

enum class CurveChannel(val label: String) {
    RGB("RGB"),
    RED("Red"),
    GREEN("Green"),
    BLUE("Blue")
}

@Immutable
data class ToneCurveSettings(
    val parametricHighlights: Float = 0f,  // -100..+100
    val parametricLights: Float = 0f,      // -100..+100
    val parametricDarks: Float = 0f,       // -100..+100
    val parametricShadows: Float = 0f,     // -100..+100
    val rgbPoints: List<CurvePoint> = DEFAULT_POINTS,
    val redPoints: List<CurvePoint> = DEFAULT_POINTS,
    val greenPoints: List<CurvePoint> = DEFAULT_POINTS,
    val bluePoints: List<CurvePoint> = DEFAULT_POINTS
) {
    val isIdentity: Boolean
        get() = abs(parametricHighlights) < 0.1f &&
            abs(parametricLights) < 0.1f &&
            abs(parametricDarks) < 0.1f &&
            abs(parametricShadows) < 0.1f &&
            isIdentityPoints(rgbPoints) &&
            isIdentityPoints(redPoints) &&
            isIdentityPoints(greenPoints) &&
            isIdentityPoints(bluePoints)

    fun pointsFor(channel: CurveChannel): List<CurvePoint> = when (channel) {
        CurveChannel.RGB -> rgbPoints
        CurveChannel.RED -> redPoints
        CurveChannel.GREEN -> greenPoints
        CurveChannel.BLUE -> bluePoints
    }

    fun withPoints(channel: CurveChannel, points: List<CurvePoint>): ToneCurveSettings = when (channel) {
        CurveChannel.RGB -> copy(rgbPoints = points)
        CurveChannel.RED -> copy(redPoints = points)
        CurveChannel.GREEN -> copy(greenPoints = points)
        CurveChannel.BLUE -> copy(bluePoints = points)
    }

    companion object {
        val DEFAULT_POINTS: List<CurvePoint> = listOf(
            CurvePoint(0f, 0f),
            CurvePoint(1f, 1f)
        )

        fun isIdentityPoints(pts: List<CurvePoint>): Boolean {
            if (pts.size < 2) return true
            return pts.all { abs(it.x - it.y) < 0.002f }
        }
    }
}

@Immutable
data class ColorSettings(
    val vibrance: Float = 0f,    // -100..+100 (skin-tone-protecting OkLCh chroma)
    val saturation: Float = 0f   // -100..+100
) {
    val isIdentity: Boolean
        get() = abs(vibrance) < 0.1f && abs(saturation) < 0.1f
}

/**
 * 8-band perceptual Color Mixer bands anchored in OkLCh hue degrees (LightCraft V18).
 */
enum class ColorMixerBand(
    val label: String,
    val oklchCenterDeg: Float,
    val leftSigmaDeg: Float,
    val rightSigmaDeg: Float,
    val swatchArgb: Long
) {
    RED("Red", 29f, 24f, 20f, 0xFFE53935),
    ORANGE("Orange", 52f, 18f, 24f, 0xFFFB8C00),
    YELLOW("Yellow", 102f, 26f, 24f, 0xFFFDD835),
    GREEN("Green", 142f, 26f, 30f, 0xFF43A047),
    AQUA("Aqua", 195f, 28f, 30f, 0xFF00ACC1),
    BLUE("Blue", 262f, 34f, 28f, 0xFF1E88E5),
    PURPLE("Purple", 304f, 22f, 24f, 0xFF8E24AA),
    MAGENTA("Magenta", 342f, 22f, 24f, 0xFFD81B60)
}

@Immutable
data class BandAdjustment(
    val hue: Float = 0f,         // -100..+100
    val saturation: Float = 0f,  // -100..+100
    val luminance: Float = 0f    // -100..+100
) {
    val isIdentity: Boolean
        get() = abs(hue) < 0.1f && abs(saturation) < 0.1f && abs(luminance) < 0.1f
}

@Immutable
data class ColorMixerSettings(
    val bands: List<BandAdjustment> = List(8) { BandAdjustment() },
    val bwMix: List<Float> = List(8) { 0f } // -100..+100 per band when Treatment == BLACK_AND_WHITE
) {
    val isMixerIdentity: Boolean
        get() = bands.all { it.isIdentity }

    val isBwMixIdentity: Boolean
        get() = bwMix.all { abs(it) < 0.1f }

    fun band(band: ColorMixerBand): BandAdjustment =
        bands.getOrElse(band.ordinal) { BandAdjustment() }

    fun withBand(band: ColorMixerBand, value: BandAdjustment): ColorMixerSettings {
        val next = bands.toMutableList()
        while (next.size < 8) next.add(BandAdjustment())
        next[band.ordinal] = value
        return copy(bands = next)
    }

    fun bwWeight(band: ColorMixerBand): Float = bwMix.getOrElse(band.ordinal) { 0f }

    fun withBwWeight(band: ColorMixerBand, value: Float): ColorMixerSettings {
        val next = bwMix.toMutableList()
        while (next.size < 8) next.add(0f)
        next[band.ordinal] = value
        return copy(bwMix = next)
    }
}

enum class GradingWheelKind(val label: String) {
    SHADOWS("Shadows"),
    MIDTONES("Midtones"),
    HIGHLIGHTS("Highlights"),
    GLOBAL("Global")
}

@Immutable
data class GradingWheel(
    val hue: Float = 0f,         // 0..360 deg
    val saturation: Float = 0f,  // 0..100
    val luminance: Float = 0f    // -100..+100
) {
    val isIdentity: Boolean
        get() = saturation < 0.1f && abs(luminance) < 0.1f
}

@Immutable
data class ColorGradingSettings(
    val shadows: GradingWheel = GradingWheel(),
    val midtones: GradingWheel = GradingWheel(),
    val highlights: GradingWheel = GradingWheel(),
    val global: GradingWheel = GradingWheel(),
    val blending: Float = 50f,   // 0..100
    val balance: Float = 0f      // -100..+100
) {
    val isIdentity: Boolean
        get() = shadows.isIdentity &&
            midtones.isIdentity &&
            highlights.isIdentity &&
            global.isIdentity

    fun wheel(kind: GradingWheelKind): GradingWheel = when (kind) {
        GradingWheelKind.SHADOWS -> shadows
        GradingWheelKind.MIDTONES -> midtones
        GradingWheelKind.HIGHLIGHTS -> highlights
        GradingWheelKind.GLOBAL -> global
    }

    fun withWheel(kind: GradingWheelKind, wheel: GradingWheel): ColorGradingSettings = when (kind) {
        GradingWheelKind.SHADOWS -> copy(shadows = wheel)
        GradingWheelKind.MIDTONES -> copy(midtones = wheel)
        GradingWheelKind.HIGHLIGHTS -> copy(highlights = wheel)
        GradingWheelKind.GLOBAL -> copy(global = wheel)
    }
}

@Immutable
data class EffectsSettings(
    val texture: Float = 0f,   // -100..+100
    val clarity: Float = 0f,   // -100..+100
    val dehaze: Float = 0f     // -100..+100 (Dark-Channel Prior + Guided Filter)
) {
    val isIdentity: Boolean
        get() = abs(texture) < 0.1f && abs(clarity) < 0.1f && abs(dehaze) < 0.1f
}

@Immutable
data class VignetteSettings(
    val amount: Float = 0f,       // -100..+100 (negative darkens corners, positive lightens)
    val midpoint: Float = 50f,    // 0..100
    val roundness: Float = 0f,    // -100..+100
    val feather: Float = 50f,     // 0..100
    val highlights: Float = 0f,   // 0..100 (Highlight Priority preservation)
    val style: VignetteStyle = VignetteStyle.HIGHLIGHT_PRIORITY
) {
    val isIdentity: Boolean
        get() = abs(amount) < 0.1f
}

@Immutable
data class GrainSettings(
    val amount: Float = 0f,       // 0..100
    val size: Float = 25f,        // 0..100
    val roughness: Float = 50f    // 0..100
) {
    val isIdentity: Boolean
        get() = amount < 0.1f
}

@Immutable
data class DetailSettings(
    val sharpenAmount: Float = 0f,   // 0..150
    val sharpenRadius: Float = 1.0f, // 0.5..3.0
    val sharpenDetail: Float = 25f,  // 0..100
    val sharpenMasking: Float = 0f,  // 0..100
    val luminanceNr: Float = 0f,     // 0..100
    val colorNr: Float = 0f          // 0..100
) {
    val isIdentity: Boolean
        get() = sharpenAmount < 0.1f && luminanceNr < 0.1f && colorNr < 0.1f
}

@Immutable
data class DevelopLutSettings(
    val uri: String? = null,
    val name: String = "",
    val intensity: Float = 100f // 0..100%
) {
    val isActive: Boolean
        get() = !uri.isNullOrBlank() && intensity > 0.5f
}

@Immutable
data class EmreDevelopSettings(
    val treatment: DevelopTreatment = DevelopTreatment.COLOR,
    val wb: WhiteBalanceSettings = WhiteBalanceSettings(),
    val light: LightSettings = LightSettings(),
    val curve: ToneCurveSettings = ToneCurveSettings(),
    val color: ColorSettings = ColorSettings(),
    val mixer: ColorMixerSettings = ColorMixerSettings(),
    val pointColors: List<PointColorEntry> = emptyList(),
    val grading: ColorGradingSettings = ColorGradingSettings(),
    val effects: EffectsSettings = EffectsSettings(),
    val vignette: VignetteSettings = VignetteSettings(),
    val grain: GrainSettings = GrainSettings(),
    val detail: DetailSettings = DetailSettings(),
    val optics: OpticsSettings = OpticsSettings(),
    val geometry: GeometrySettings = GeometrySettings(),
    val masks: List<DevelopMaskLayer> = emptyList(),
    val spots: List<SpotRemovalEntry> = emptyList(),
    val redEyes: List<RedEyeEntry> = emptyList(),
    val lensBlur: LensBlurSettings = LensBlurSettings(),
    val calibration: CameraCalibrationSettings = CameraCalibrationSettings(),
    val channelMixer: ChannelMixerSettings = ChannelMixerSettings.IDENTITY,
    val negative: NegativeSettings = NegativeSettings(),
    val lut: DevelopLutSettings = DevelopLutSettings(),
    val disabledSections: Set<String> = emptySet(),
    val activePresetId: String? = null,
    val presetAmount: Float = 100f // 0..200%
) {
    fun sectionEnabled(id: String): Boolean = id !in disabledSections

    fun withSectionToggled(id: String): EmreDevelopSettings =
        copy(disabledSections = if (id in disabledSections) disabledSections - id else disabledSections + id)

    fun activeCopyGroups(): Set<DevelopCopyGroup> = buildSet {
        if (sectionEnabled("light") && !light.isIdentity) add(DevelopCopyGroup.LIGHT)
        if (treatment != DevelopTreatment.COLOR ||
            (sectionEnabled("wb") && !wb.isIdentity) ||
            (sectionEnabled("color") && !color.isIdentity) ||
            (sectionEnabled("mixer") && !mixer.isMixerIdentity) ||
            (sectionEnabled("pointColor") && pointColors.any { !it.isIdentity }) ||
            (sectionEnabled("calibration") && !calibration.isIdentity) ||
            (sectionEnabled("channelMixer") && !channelMixer.isIdentity)
        ) {
            add(DevelopCopyGroup.COLOR)
        }
        if (sectionEnabled("curve") && !curve.isIdentity) add(DevelopCopyGroup.CURVE)
        if (sectionEnabled("grading") && !grading.isIdentity) add(DevelopCopyGroup.GRADING)
        if ((sectionEnabled("effects") && !effects.isIdentity) ||
            (sectionEnabled("vignette") && !vignette.isIdentity) ||
            (sectionEnabled("grain") && !grain.isIdentity) ||
            (sectionEnabled("negative") && negative.isActive)
        ) {
            add(DevelopCopyGroup.EFFECTS)
        }
        if (sectionEnabled("detail") && !detail.isIdentity) add(DevelopCopyGroup.DETAIL)
        if (sectionEnabled("lut") && lut.isActive) add(DevelopCopyGroup.LUT)
        if ((sectionEnabled("optics") && !optics.isIdentity) ||
            (sectionEnabled("geometry") && !geometry.isIdentity) ||
            (sectionEnabled("lensBlur") && lensBlur.isActive)
        ) {
            add(DevelopCopyGroup.OPTICS_GEOMETRY)
        }
    }

    fun mergeFrom(
        source: EmreDevelopSettings,
        groups: Set<DevelopCopyGroup>
    ): EmreDevelopSettings {
        if (groups.isEmpty()) return this
        val nextDisabled = disabledSections.toMutableSet()
        fun syncDisabled(vararg ids: String) {
            ids.forEach { id ->
                if (id in source.disabledSections) nextDisabled.add(id) else nextDisabled.remove(id)
            }
        }
        val copyLight = DevelopCopyGroup.LIGHT in groups
        val copyColor = DevelopCopyGroup.COLOR in groups
        val copyCurve = DevelopCopyGroup.CURVE in groups
        val copyGrading = DevelopCopyGroup.GRADING in groups
        val copyEffects = DevelopCopyGroup.EFFECTS in groups
        val copyDetail = DevelopCopyGroup.DETAIL in groups
        val copyLut = DevelopCopyGroup.LUT in groups
        val copyOptics = DevelopCopyGroup.OPTICS_GEOMETRY in groups

        if (copyLight) syncDisabled("light")
        if (copyColor) syncDisabled("wb", "color", "mixer", "pointColor", "calibration", "channelMixer")
        if (copyCurve) syncDisabled("curve")
        if (copyGrading) syncDisabled("grading")
        if (copyEffects) syncDisabled("effects", "vignette", "grain", "negative")
        if (copyDetail) syncDisabled("detail")
        if (copyLut) syncDisabled("lut")
        if (copyOptics) syncDisabled("optics", "geometry", "lensBlur")

        return copy(
            treatment = if (copyColor) source.treatment else treatment,
            wb = if (copyColor) source.wb else wb,
            light = if (copyLight) source.light else light,
            curve = if (copyCurve) source.curve else curve,
            color = if (copyColor) source.color else color,
            mixer = if (copyColor) source.mixer else mixer,
            pointColors = if (copyColor) source.pointColors else pointColors,
            grading = if (copyGrading) source.grading else grading,
            effects = if (copyEffects) source.effects else effects,
            vignette = if (copyEffects) source.vignette else vignette,
            grain = if (copyEffects) source.grain else grain,
            detail = if (copyDetail) source.detail else detail,
            optics = if (copyOptics) source.optics else optics,
            geometry = if (copyOptics) source.geometry else geometry,
            lensBlur = if (copyOptics) source.lensBlur else lensBlur,
            calibration = if (copyColor) source.calibration else calibration,
            channelMixer = if (copyColor) source.channelMixer else channelMixer,
            negative = if (copyEffects) source.negative else negative,
            lut = if (copyLut) source.lut else lut,
            disabledSections = nextDisabled,
            activePresetId = if (groups.size == DevelopCopyGroup.entries.size) source.activePresetId else activePresetId,
            presetAmount = if (groups.size == DevelopCopyGroup.entries.size) source.presetAmount else presetAmount
        )
    }

    val isIdentity: Boolean
        get() = treatment == DevelopTreatment.COLOR &&
            (!sectionEnabled("wb") || wb.isIdentity) &&
            (!sectionEnabled("light") || light.isIdentity) &&
            (!sectionEnabled("curve") || curve.isIdentity) &&
            (!sectionEnabled("color") || color.isIdentity) &&
            (!sectionEnabled("mixer") || mixer.isMixerIdentity) &&
            (!sectionEnabled("pointColor") || pointColors.none { !it.isIdentity }) &&
            (!sectionEnabled("grading") || grading.isIdentity) &&
            (!sectionEnabled("effects") || effects.isIdentity) &&
            (!sectionEnabled("vignette") || vignette.isIdentity) &&
            (!sectionEnabled("grain") || grain.isIdentity) &&
            (!sectionEnabled("detail") || detail.isIdentity) &&
            (!sectionEnabled("optics") || optics.isIdentity) &&
            (!sectionEnabled("geometry") || geometry.isIdentity) &&
            (!sectionEnabled("masks") || masks.none { it.isActive }) &&
            (!sectionEnabled("spots") || spots.isEmpty()) &&
            (!sectionEnabled("redEye") || redEyes.isEmpty()) &&
            (!sectionEnabled("lensBlur") || !lensBlur.isActive) &&
            (!sectionEnabled("calibration") || calibration.isIdentity) &&
            (!sectionEnabled("channelMixer") || channelMixer.isIdentity) &&
            (!sectionEnabled("negative") || !negative.isActive) &&
            (!sectionEnabled("lut") || !lut.isActive)

    fun toJsonString(): String {
        val root = JSONObject()
        root.put("treatment", treatment.name)
        root.put("wb", JSONObject().apply {
            put("preset", wb.preset.name)
            put("tempK", wb.tempK.toDouble())
            put("tint", wb.tint.toDouble())
        })
        root.put("light", JSONObject().apply {
            put("exposure", light.exposure.toDouble())
            put("contrast", light.contrast.toDouble())
            put("highlights", light.highlights.toDouble())
            put("shadows", light.shadows.toDouble())
            put("whites", light.whites.toDouble())
            put("blacks", light.blacks.toDouble())
        })
        root.put("curve", JSONObject().apply {
            put("pHighlights", curve.parametricHighlights.toDouble())
            put("pLights", curve.parametricLights.toDouble())
            put("pDarks", curve.parametricDarks.toDouble())
            put("pShadows", curve.parametricShadows.toDouble())
            put("rgb", encodeCurvePoints(curve.rgbPoints))
            put("red", encodeCurvePoints(curve.redPoints))
            put("green", encodeCurvePoints(curve.greenPoints))
            put("blue", encodeCurvePoints(curve.bluePoints))
        })
        root.put("color", JSONObject().apply {
            put("vibrance", color.vibrance.toDouble())
            put("saturation", color.saturation.toDouble())
        })
        root.put("mixer", JSONObject().apply {
            val bArr = JSONArray()
            mixer.bands.forEach { b ->
                bArr.put(JSONObject().apply {
                    put("h", b.hue.toDouble())
                    put("s", b.saturation.toDouble())
                    put("l", b.luminance.toDouble())
                })
            }
            put("bands", bArr)
            val bwArr = JSONArray()
            mixer.bwMix.forEach { bwArr.put(it.toDouble()) }
            put("bwMix", bwArr)
        })
        root.put("grading", JSONObject().apply {
            put("shadows", encodeWheel(grading.shadows))
            put("midtones", encodeWheel(grading.midtones))
            put("highlights", encodeWheel(grading.highlights))
            put("global", encodeWheel(grading.global))
            put("blending", grading.blending.toDouble())
            put("balance", grading.balance.toDouble())
        })
        root.put("effects", JSONObject().apply {
            put("texture", effects.texture.toDouble())
            put("clarity", effects.clarity.toDouble())
            put("dehaze", effects.dehaze.toDouble())
        })
        root.put("vignette", JSONObject().apply {
            put("amount", vignette.amount.toDouble())
            put("midpoint", vignette.midpoint.toDouble())
            put("roundness", vignette.roundness.toDouble())
            put("feather", vignette.feather.toDouble())
            put("highlights", vignette.highlights.toDouble())
            put("style", vignette.style.name)
        })
        root.put("grain", JSONObject().apply {
            put("amount", grain.amount.toDouble())
            put("size", grain.size.toDouble())
            put("roughness", grain.roughness.toDouble())
        })
        root.put("detail", JSONObject().apply {
            put("sharpenAmount", detail.sharpenAmount.toDouble())
            put("sharpenRadius", detail.sharpenRadius.toDouble())
            put("sharpenDetail", detail.sharpenDetail.toDouble())
            put("sharpenMasking", detail.sharpenMasking.toDouble())
            put("luminanceNr", detail.luminanceNr.toDouble())
            put("colorNr", detail.colorNr.toDouble())
        })
        root.put("optics", JSONObject().apply {
            put("distortion", optics.distortion.toDouble())
            put("vignetting", optics.vignetting.toDouble())
            put("vignetteMidpoint", optics.vignetteMidpoint.toDouble())
            put("caRed", optics.caRed.toDouble())
            put("caBlue", optics.caBlue.toDouble())
            put("defringePurple", optics.defringePurple.toDouble())
            put("defringeGreen", optics.defringeGreen.toDouble())
        })
        root.put("geometry", JSONObject().apply {
            put("vertical", geometry.vertical.toDouble())
            put("horizontal", geometry.horizontal.toDouble())
            put("rotate", geometry.rotate.toDouble())
            put("aspect", geometry.aspect.toDouble())
            put("scale", geometry.scale.toDouble())
            put("offsetX", geometry.offsetX.toDouble())
            put("offsetY", geometry.offsetY.toDouble())
            put("constrainCrop", geometry.constrainCrop)
        })
        root.put("calibration", JSONObject().apply {
            put("shadowTint", calibration.shadowTint.toDouble())
            put("redHue", calibration.redHue.toDouble())
            put("redSat", calibration.redSat.toDouble())
            put("greenHue", calibration.greenHue.toDouble())
            put("greenSat", calibration.greenSat.toDouble())
            put("blueHue", calibration.blueHue.toDouble())
            put("blueSat", calibration.blueSat.toDouble())
        })
        root.put("channelMixer", JSONObject().apply {
            put("rr", channelMixer.rr.toDouble()); put("rg", channelMixer.rg.toDouble()); put("rb", channelMixer.rb.toDouble())
            put("gr", channelMixer.gr.toDouble()); put("gg", channelMixer.gg.toDouble()); put("gb", channelMixer.gb.toDouble())
            put("br", channelMixer.br.toDouble()); put("bg", channelMixer.bg.toDouble()); put("bb", channelMixer.bb.toDouble())
        })
        root.put("lensBlur", JSONObject().apply {
            put("enabled", lensBlur.enabled)
            put("amount", lensBlur.amount.toDouble())
            put("bokehBoost", lensBlur.bokehBoost.toDouble())
            put("focusMode", lensBlur.focusMode.name)
            put("focusX", lensBlur.focusX.toDouble())
            put("focusY", lensBlur.focusY.toDouble())
            put("focusRadius", lensBlur.focusRadius.toDouble())
            put("transition", lensBlur.transition.toDouble())
        })
        root.put("negative", JSONObject().apply {
            put("enabled", negative.enabled)
            put("isMonochrome", negative.isMonochrome)
            put("densityGamma", negative.densityGamma.toDouble())
            put("blackPoint", negative.blackPoint.toDouble())
            put("whitePoint", negative.whitePoint.toDouble())
            put("warmth", negative.warmth.toDouble())
            put("tint", negative.tint.toDouble())
        })
        if (pointColors.isNotEmpty()) {
            root.put("pointColors", JSONArray().apply {
                pointColors.forEach { pc ->
                    put(JSONObject().apply {
                        put("id", pc.id)
                        put("targetHueDeg", pc.targetHueDeg.toDouble())
                        put("targetChroma", pc.targetChroma.toDouble())
                        put("targetLightness", pc.targetLightness.toDouble())
                        put("hueShift", pc.hueShift.toDouble())
                        put("satShift", pc.satShift.toDouble())
                        put("lumShift", pc.lumShift.toDouble())
                        put("range", pc.range.toDouble())
                    })
                }
            })
        }
        if (masks.isNotEmpty()) {
            root.put("masks", JSONArray().apply {
                masks.forEach { m ->
                    put(JSONObject().apply {
                        put("id", m.id)
                        put("name", m.name)
                        put("kind", m.kind.name)
                        put("enabled", m.enabled)
                        put("inverted", m.inverted)
                        put("opacity", m.opacity.toDouble())
                        put("x0", m.x0.toDouble())
                        put("y0", m.y0.toDouble())
                        put("x1", m.x1.toDouble())
                        put("y1", m.y1.toDouble())
                        put("radiusX", m.radiusX.toDouble())
                        put("radiusY", m.radiusY.toDouble())
                        put("feather", m.feather.toDouble())
                        put("rangeMin", m.rangeMin.toDouble())
                        put("rangeMax", m.rangeMax.toDouble())
                        put("rangeSmooth", m.rangeSmooth.toDouble())
                        put("targetHueDeg", m.targetHueDeg.toDouble())
                        put("adjust", JSONObject().apply {
                            put("exposure", m.adjust.exposure.toDouble())
                            put("contrast", m.adjust.contrast.toDouble())
                            put("highlights", m.adjust.highlights.toDouble())
                            put("shadows", m.adjust.shadows.toDouble())
                            put("tempShift", m.adjust.tempShift.toDouble())
                            put("tintShift", m.adjust.tintShift.toDouble())
                            put("saturation", m.adjust.saturation.toDouble())
                            put("hueShift", m.adjust.hueShift.toDouble())
                            put("clarity", m.adjust.clarity.toDouble())
                            put("dehaze", m.adjust.dehaze.toDouble())
                        })
                    })
                }
            })
        }
        if (spots.isNotEmpty()) {
            root.put("spots", JSONArray().apply {
                spots.forEach { s ->
                    put(JSONObject().apply {
                        put("id", s.id)
                        put("kind", s.kind.name)
                        put("x", s.x.toDouble())
                        put("y", s.y.toDouble())
                        put("sourceX", s.sourceX.toDouble())
                        put("sourceY", s.sourceY.toDouble())
                        put("radius", s.radius.toDouble())
                        put("feather", s.feather.toDouble())
                        put("opacity", s.opacity.toDouble())
                    })
                }
            })
        }
        if (redEyes.isNotEmpty()) {
            root.put("redEyes", JSONArray().apply {
                redEyes.forEach { re ->
                    put(JSONObject().apply {
                        put("id", re.id)
                        put("x", re.x.toDouble())
                        put("y", re.y.toDouble())
                        put("radius", re.radius.toDouble())
                        put("darken", re.darken.toDouble())
                        put("petEye", re.petEye)
                    })
                }
            })
        }
        if (!lut.uri.isNullOrBlank()) {
            root.put("lut", JSONObject().apply {
                put("uri", lut.uri)
                put("name", lut.name)
                put("intensity", lut.intensity.toDouble())
            })
        }
        if (disabledSections.isNotEmpty()) {
            root.put("disabledSections", JSONArray().apply { disabledSections.forEach { put(it) } })
        }
        if (activePresetId != null) root.put("activePresetId", activePresetId)
        root.put("presetAmount", presetAmount.toDouble())
        return root.toString()
    }

    companion object {
        private fun encodeCurvePoints(pts: List<CurvePoint>): JSONArray = JSONArray().apply {
            pts.forEach { p ->
                put(JSONArray().apply {
                    put(p.x.toDouble())
                    put(p.y.toDouble())
                })
            }
        }

        private fun decodeCurvePoints(arr: JSONArray?): List<CurvePoint> {
            if (arr == null || arr.length() < 2) return ToneCurveSettings.DEFAULT_POINTS
            val out = ArrayList<CurvePoint>(arr.length())
            for (i in 0 until arr.length()) {
                val pair = arr.optJSONArray(i) ?: continue
                if (pair.length() >= 2) {
                    out.add(
                        CurvePoint(
                            x = pair.optDouble(0, 0.0).toFloat().coerceIn(0f, 1f),
                            y = pair.optDouble(1, 0.0).toFloat().coerceIn(0f, 1f)
                        )
                    )
                }
            }
            return if (out.size >= 2) out else ToneCurveSettings.DEFAULT_POINTS
        }

        private fun encodeWheel(w: GradingWheel): JSONObject = JSONObject().apply {
            put("h", w.hue.toDouble())
            put("s", w.saturation.toDouble())
            put("l", w.luminance.toDouble())
        }

        private fun decodeWheel(obj: JSONObject?): GradingWheel {
            if (obj == null) return GradingWheel()
            return GradingWheel(
                hue = obj.optDouble("h", 0.0).toFloat().coerceIn(0f, 360f),
                saturation = obj.optDouble("s", 0.0).toFloat().coerceIn(0f, 100f),
                luminance = obj.optDouble("l", 0.0).toFloat().coerceIn(-100f, 100f)
            )
        }

        fun fromJsonString(raw: String): EmreDevelopSettings? = runCatching {
            val root = JSONObject(raw)
            val treatment = runCatching {
                DevelopTreatment.valueOf(root.optString("treatment", DevelopTreatment.COLOR.name))
            }.getOrDefault(DevelopTreatment.COLOR)
            val wbObj = root.optJSONObject("wb")
            val wb = if (wbObj != null) {
                WhiteBalanceSettings(
                    preset = runCatching {
                        WhiteBalancePreset.valueOf(wbObj.optString("preset", WhiteBalancePreset.AS_SHOT.name))
                    }.getOrDefault(WhiteBalancePreset.AS_SHOT),
                    tempK = wbObj.optDouble("tempK", 6500.0).toFloat().coerceIn(2000f, 15000f),
                    tint = wbObj.optDouble("tint", 0.0).toFloat().coerceIn(-100f, 100f)
                )
            } else WhiteBalanceSettings()

            val lObj = root.optJSONObject("light")
            val light = if (lObj != null) {
                LightSettings(
                    exposure = lObj.optDouble("exposure", 0.0).toFloat().coerceIn(-5f, 5f),
                    contrast = lObj.optDouble("contrast", 0.0).toFloat().coerceIn(-100f, 100f),
                    highlights = lObj.optDouble("highlights", 0.0).toFloat().coerceIn(-100f, 100f),
                    shadows = lObj.optDouble("shadows", 0.0).toFloat().coerceIn(-100f, 100f),
                    whites = lObj.optDouble("whites", 0.0).toFloat().coerceIn(-100f, 100f),
                    blacks = lObj.optDouble("blacks", 0.0).toFloat().coerceIn(-100f, 100f)
                )
            } else LightSettings()

            val cObj = root.optJSONObject("curve")
            val curve = if (cObj != null) {
                ToneCurveSettings(
                    parametricHighlights = cObj.optDouble("pHighlights", 0.0).toFloat().coerceIn(-100f, 100f),
                    parametricLights = cObj.optDouble("pLights", 0.0).toFloat().coerceIn(-100f, 100f),
                    parametricDarks = cObj.optDouble("pDarks", 0.0).toFloat().coerceIn(-100f, 100f),
                    parametricShadows = cObj.optDouble("pShadows", 0.0).toFloat().coerceIn(-100f, 100f),
                    rgbPoints = decodeCurvePoints(cObj.optJSONArray("rgb")),
                    redPoints = decodeCurvePoints(cObj.optJSONArray("red")),
                    greenPoints = decodeCurvePoints(cObj.optJSONArray("green")),
                    bluePoints = decodeCurvePoints(cObj.optJSONArray("blue"))
                )
            } else ToneCurveSettings()

            val colObj = root.optJSONObject("color")
            val color = if (colObj != null) {
                ColorSettings(
                    vibrance = colObj.optDouble("vibrance", 0.0).toFloat().coerceIn(-100f, 100f),
                    saturation = colObj.optDouble("saturation", 0.0).toFloat().coerceIn(-100f, 100f)
                )
            } else ColorSettings()

            val mObj = root.optJSONObject("mixer")
            val mixer = if (mObj != null) {
                val bArr = mObj.optJSONArray("bands")
                val bands = List(8) { i ->
                    val b = bArr?.optJSONObject(i)
                    if (b != null) {
                        BandAdjustment(
                            hue = b.optDouble("h", 0.0).toFloat().coerceIn(-100f, 100f),
                            saturation = b.optDouble("s", 0.0).toFloat().coerceIn(-100f, 100f),
                            luminance = b.optDouble("l", 0.0).toFloat().coerceIn(-100f, 100f)
                        )
                    } else BandAdjustment()
                }
                val bwArr = mObj.optJSONArray("bwMix")
                val bwMix = List(8) { i ->
                    bwArr?.optDouble(i, 0.0)?.toFloat()?.coerceIn(-100f, 100f) ?: 0f
                }
                ColorMixerSettings(bands = bands, bwMix = bwMix)
            } else ColorMixerSettings()

            val gObj = root.optJSONObject("grading")
            val grading = if (gObj != null) {
                ColorGradingSettings(
                    shadows = decodeWheel(gObj.optJSONObject("shadows")),
                    midtones = decodeWheel(gObj.optJSONObject("midtones")),
                    highlights = decodeWheel(gObj.optJSONObject("highlights")),
                    global = decodeWheel(gObj.optJSONObject("global")),
                    blending = gObj.optDouble("blending", 50.0).toFloat().coerceIn(0f, 100f),
                    balance = gObj.optDouble("balance", 0.0).toFloat().coerceIn(-100f, 100f)
                )
            } else ColorGradingSettings()

            val eObj = root.optJSONObject("effects")
            val effects = if (eObj != null) {
                EffectsSettings(
                    texture = eObj.optDouble("texture", 0.0).toFloat().coerceIn(-100f, 100f),
                    clarity = eObj.optDouble("clarity", 0.0).toFloat().coerceIn(-100f, 100f),
                    dehaze = eObj.optDouble("dehaze", 0.0).toFloat().coerceIn(-100f, 100f)
                )
            } else EffectsSettings()

            val vObj = root.optJSONObject("vignette")
            val vignette = if (vObj != null) {
                VignetteSettings(
                    amount = vObj.optDouble("amount", 0.0).toFloat().coerceIn(-100f, 100f),
                    midpoint = vObj.optDouble("midpoint", 50.0).toFloat().coerceIn(0f, 100f),
                    roundness = vObj.optDouble("roundness", 0.0).toFloat().coerceIn(-100f, 100f),
                    feather = vObj.optDouble("feather", 50.0).toFloat().coerceIn(0f, 100f),
                    highlights = vObj.optDouble("highlights", 0.0).toFloat().coerceIn(0f, 100f),
                    style = runCatching {
                        VignetteStyle.valueOf(vObj.optString("style", VignetteStyle.HIGHLIGHT_PRIORITY.name))
                    }.getOrDefault(VignetteStyle.HIGHLIGHT_PRIORITY)
                )
            } else VignetteSettings()

            val grObj = root.optJSONObject("grain")
            val grain = if (grObj != null) {
                GrainSettings(
                    amount = grObj.optDouble("amount", 0.0).toFloat().coerceIn(0f, 100f),
                    size = grObj.optDouble("size", 25.0).toFloat().coerceIn(0f, 100f),
                    roughness = grObj.optDouble("roughness", 50.0).toFloat().coerceIn(0f, 100f)
                )
            } else GrainSettings()

            val dObj = root.optJSONObject("detail")
            val detail = if (dObj != null) {
                DetailSettings(
                    sharpenAmount = dObj.optDouble("sharpenAmount", 0.0).toFloat().coerceIn(0f, 150f),
                    sharpenRadius = dObj.optDouble("sharpenRadius", 1.0).toFloat().coerceIn(0.5f, 3.0f),
                    sharpenDetail = dObj.optDouble("sharpenDetail", 25.0).toFloat().coerceIn(0f, 100f),
                    sharpenMasking = dObj.optDouble("sharpenMasking", 0.0).toFloat().coerceIn(0f, 100f),
                    luminanceNr = dObj.optDouble("luminanceNr", 0.0).toFloat().coerceIn(0f, 100f),
                    colorNr = dObj.optDouble("colorNr", 0.0).toFloat().coerceIn(0f, 100f)
                )
            } else DetailSettings()

            val oObj = root.optJSONObject("optics")
            val optics = if (oObj != null) OpticsSettings(
                distortion = oObj.optDouble("distortion", 0.0).toFloat().coerceIn(-100f, 100f),
                vignetting = oObj.optDouble("vignetting", 0.0).toFloat().coerceIn(-100f, 100f),
                vignetteMidpoint = oObj.optDouble("vignetteMidpoint", 50.0).toFloat().coerceIn(0f, 100f),
                caRed = oObj.optDouble("caRed", 0.0).toFloat().coerceIn(-100f, 100f),
                caBlue = oObj.optDouble("caBlue", 0.0).toFloat().coerceIn(-100f, 100f),
                defringePurple = oObj.optDouble("defringePurple", 0.0).toFloat().coerceIn(0f, 100f),
                defringeGreen = oObj.optDouble("defringeGreen", 0.0).toFloat().coerceIn(0f, 100f)
            ) else OpticsSettings()

            val geoObj = root.optJSONObject("geometry")
            val geometry = if (geoObj != null) GeometrySettings(
                vertical = geoObj.optDouble("vertical", 0.0).toFloat().coerceIn(-100f, 100f),
                horizontal = geoObj.optDouble("horizontal", 0.0).toFloat().coerceIn(-100f, 100f),
                rotate = geoObj.optDouble("rotate", 0.0).toFloat().coerceIn(-45f, 45f),
                aspect = geoObj.optDouble("aspect", 0.0).toFloat().coerceIn(-100f, 100f),
                scale = geoObj.optDouble("scale", 100.0).toFloat().coerceIn(50f, 150f),
                offsetX = geoObj.optDouble("offsetX", 0.0).toFloat().coerceIn(-100f, 100f),
                offsetY = geoObj.optDouble("offsetY", 0.0).toFloat().coerceIn(-100f, 100f),
                constrainCrop = geoObj.optBoolean("constrainCrop", true)
            ) else GeometrySettings()

            val calObj = root.optJSONObject("calibration")
            val calibration = if (calObj != null) CameraCalibrationSettings(
                shadowTint = calObj.optDouble("shadowTint", 0.0).toFloat().coerceIn(-100f, 100f),
                redHue = calObj.optDouble("redHue", 0.0).toFloat().coerceIn(-100f, 100f),
                redSat = calObj.optDouble("redSat", 0.0).toFloat().coerceIn(-100f, 100f),
                greenHue = calObj.optDouble("greenHue", 0.0).toFloat().coerceIn(-100f, 100f),
                greenSat = calObj.optDouble("greenSat", 0.0).toFloat().coerceIn(-100f, 100f),
                blueHue = calObj.optDouble("blueHue", 0.0).toFloat().coerceIn(-100f, 100f),
                blueSat = calObj.optDouble("blueSat", 0.0).toFloat().coerceIn(-100f, 100f)
            ) else CameraCalibrationSettings()

            val cmObj = root.optJSONObject("channelMixer")
            val channelMixer = if (cmObj != null) ChannelMixerSettings(
                rr = cmObj.optDouble("rr", 100.0).toFloat().coerceIn(-200f, 200f),
                rg = cmObj.optDouble("rg", 0.0).toFloat().coerceIn(-200f, 200f),
                rb = cmObj.optDouble("rb", 0.0).toFloat().coerceIn(-200f, 200f),
                gr = cmObj.optDouble("gr", 0.0).toFloat().coerceIn(-200f, 200f),
                gg = cmObj.optDouble("gg", 100.0).toFloat().coerceIn(-200f, 200f),
                gb = cmObj.optDouble("gb", 0.0).toFloat().coerceIn(-200f, 200f),
                br = cmObj.optDouble("br", 0.0).toFloat().coerceIn(-200f, 200f),
                bg = cmObj.optDouble("bg", 0.0).toFloat().coerceIn(-200f, 200f),
                bb = cmObj.optDouble("bb", 100.0).toFloat().coerceIn(-200f, 200f)
            ) else ChannelMixerSettings.IDENTITY

            val lbObj = root.optJSONObject("lensBlur")
            val lensBlur = if (lbObj != null) LensBlurSettings(
                enabled = lbObj.optBoolean("enabled", false),
                amount = lbObj.optDouble("amount", 45.0).toFloat().coerceIn(0f, 100f),
                bokehBoost = lbObj.optDouble("bokehBoost", 25.0).toFloat().coerceIn(0f, 100f),
                focusMode = runCatching { LensBlurFocusMode.valueOf(lbObj.optString("focusMode", LensBlurFocusMode.RADIAL.name)) }
                    .getOrDefault(LensBlurFocusMode.RADIAL),
                focusX = lbObj.optDouble("focusX", 0.5).toFloat().coerceIn(0f, 1f),
                focusY = lbObj.optDouble("focusY", 0.5).toFloat().coerceIn(0f, 1f),
                focusRadius = lbObj.optDouble("focusRadius", 0.28).toFloat().coerceIn(0.05f, 0.65f),
                transition = lbObj.optDouble("transition", 45.0).toFloat().coerceIn(0f, 100f)
            ) else LensBlurSettings()

            val negObj = root.optJSONObject("negative")
            val negative = if (negObj != null) NegativeSettings(
                enabled = negObj.optBoolean("enabled", false),
                isMonochrome = negObj.optBoolean("isMonochrome", false),
                densityGamma = negObj.optDouble("densityGamma", 0.65).toFloat().coerceIn(0.35f, 1.4f),
                blackPoint = negObj.optDouble("blackPoint", 0.0).toFloat().coerceIn(-50f, 50f),
                whitePoint = negObj.optDouble("whitePoint", 0.0).toFloat().coerceIn(-50f, 50f),
                warmth = negObj.optDouble("warmth", 0.0).toFloat().coerceIn(-100f, 100f),
                tint = negObj.optDouble("tint", 0.0).toFloat().coerceIn(-100f, 100f)
            ) else NegativeSettings()

            val pcArr = root.optJSONArray("pointColors")
            val pointColors = buildList {
                if (pcArr != null) {
                    for (i in 0 until pcArr.length()) {
                        val o = pcArr.optJSONObject(i) ?: continue
                        add(
                            PointColorEntry(
                                id = o.optLong("id", i.toLong() + 1L),
                                targetHueDeg = o.optDouble("targetHueDeg", 210.0).toFloat().coerceIn(0f, 360f),
                                targetChroma = o.optDouble("targetChroma", 0.12).toFloat().coerceIn(0f, 0.35f),
                                targetLightness = o.optDouble("targetLightness", 0.55).toFloat().coerceIn(0f, 1f),
                                hueShift = o.optDouble("hueShift", 0.0).toFloat().coerceIn(-100f, 100f),
                                satShift = o.optDouble("satShift", 0.0).toFloat().coerceIn(-100f, 100f),
                                lumShift = o.optDouble("lumShift", 0.0).toFloat().coerceIn(-100f, 100f),
                                range = o.optDouble("range", 50.0).toFloat().coerceIn(10f, 100f)
                            )
                        )
                    }
                }
            }

            val mArr = root.optJSONArray("masks")
            val masks = buildList {
                if (mArr != null) {
                    for (i in 0 until mArr.length()) {
                        val o = mArr.optJSONObject(i) ?: continue
                        val adjObj = o.optJSONObject("adjust")
                        val adjust = if (adjObj != null) LocalMaskAdjustments(
                            exposure = adjObj.optDouble("exposure", 0.0).toFloat().coerceIn(-3f, 3f),
                            contrast = adjObj.optDouble("contrast", 0.0).toFloat().coerceIn(-100f, 100f),
                            highlights = adjObj.optDouble("highlights", 0.0).toFloat().coerceIn(-100f, 100f),
                            shadows = adjObj.optDouble("shadows", 0.0).toFloat().coerceIn(-100f, 100f),
                            tempShift = adjObj.optDouble("tempShift", 0.0).toFloat().coerceIn(-100f, 100f),
                            tintShift = adjObj.optDouble("tintShift", 0.0).toFloat().coerceIn(-100f, 100f),
                            saturation = adjObj.optDouble("saturation", 0.0).toFloat().coerceIn(-100f, 100f),
                            hueShift = adjObj.optDouble("hueShift", 0.0).toFloat().coerceIn(-180f, 180f),
                            clarity = adjObj.optDouble("clarity", 0.0).toFloat().coerceIn(-100f, 100f),
                            dehaze = adjObj.optDouble("dehaze", 0.0).toFloat().coerceIn(-100f, 100f)
                        ) else LocalMaskAdjustments()
                        val kind = runCatching {
                            MaskShapeKind.valueOf(o.optString("kind", MaskShapeKind.LINEAR_GRADIENT.name))
                        }.getOrDefault(MaskShapeKind.LINEAR_GRADIENT)
                        add(
                            DevelopMaskLayer(
                                id = o.optLong("id", i.toLong() + 1L),
                                name = o.optString("name", kind.label),
                                kind = kind,
                                enabled = o.optBoolean("enabled", true),
                                inverted = o.optBoolean("inverted", false),
                                opacity = o.optDouble("opacity", 100.0).toFloat().coerceIn(0f, 100f),
                                x0 = o.optDouble("x0", 0.5).toFloat().coerceIn(0f, 1f),
                                y0 = o.optDouble("y0", 0.0).toFloat().coerceIn(0f, 1f),
                                x1 = o.optDouble("x1", 0.5).toFloat().coerceIn(0f, 1f),
                                y1 = o.optDouble("y1", 0.55).toFloat().coerceIn(0f, 1f),
                                radiusX = o.optDouble("radiusX", 0.35).toFloat().coerceIn(0.02f, 1f),
                                radiusY = o.optDouble("radiusY", 0.35).toFloat().coerceIn(0.02f, 1f),
                                feather = o.optDouble("feather", 50.0).toFloat().coerceIn(0f, 100f),
                                rangeMin = o.optDouble("rangeMin", 0.0).toFloat().coerceIn(0f, 1f),
                                rangeMax = o.optDouble("rangeMax", 0.5).toFloat().coerceIn(0f, 1f),
                                rangeSmooth = o.optDouble("rangeSmooth", 25.0).toFloat().coerceIn(0f, 100f),
                                targetHueDeg = o.optDouble("targetHueDeg", 220.0).toFloat().coerceIn(0f, 360f),
                                adjust = adjust
                            )
                        )
                    }
                }
            }

            val spArr = root.optJSONArray("spots")
            val spots = buildList {
                if (spArr != null) {
                    for (i in 0 until spArr.length()) {
                        val o = spArr.optJSONObject(i) ?: continue
                        val kind = runCatching {
                            SpotRemovalKind.valueOf(o.optString("kind", SpotRemovalKind.HEAL.name))
                        }.getOrDefault(SpotRemovalKind.HEAL)
                        add(
                            SpotRemovalEntry(
                                id = o.optLong("id", i.toLong() + 1L),
                                kind = kind,
                                x = o.optDouble("x", 0.5).toFloat().coerceIn(0f, 1f),
                                y = o.optDouble("y", 0.5).toFloat().coerceIn(0f, 1f),
                                sourceX = o.optDouble("sourceX", 0.42).toFloat().coerceIn(0f, 1f),
                                sourceY = o.optDouble("sourceY", 0.5).toFloat().coerceIn(0f, 1f),
                                radius = o.optDouble("radius", 0.04).toFloat().coerceIn(0.005f, 0.2f),
                                feather = o.optDouble("feather", 50.0).toFloat().coerceIn(0f, 100f),
                                opacity = o.optDouble("opacity", 100.0).toFloat().coerceIn(0f, 100f)
                            )
                        )
                    }
                }
            }

            val reArr = root.optJSONArray("redEyes")
            val redEyes = buildList {
                if (reArr != null) {
                    for (i in 0 until reArr.length()) {
                        val o = reArr.optJSONObject(i) ?: continue
                        add(
                            RedEyeEntry(
                                id = o.optLong("id", i.toLong() + 1L),
                                x = o.optDouble("x", 0.5).toFloat().coerceIn(0f, 1f),
                                y = o.optDouble("y", 0.5).toFloat().coerceIn(0f, 1f),
                                radius = o.optDouble("radius", 0.035).toFloat().coerceIn(0.005f, 0.15f),
                                darken = o.optDouble("darken", 55.0).toFloat().coerceIn(0f, 100f),
                                petEye = o.optBoolean("petEye", false)
                            )
                        )
                    }
                }
            }

            val disArr = root.optJSONArray("disabledSections")
            val disabledSections = buildSet {
                if (disArr != null) {
                    for (i in 0 until disArr.length()) {
                        disArr.optString(i).takeIf { it.isNotBlank() }?.let(::add)
                    }
                }
            }

            val lutObj = root.optJSONObject("lut")
            val lut = if (lutObj != null) {
                DevelopLutSettings(
                    uri = lutObj.optString("uri").takeIf { it.isNotBlank() },
                    name = lutObj.optString("name", ""),
                    intensity = lutObj.optDouble("intensity", 100.0).toFloat().coerceIn(0f, 100f)
                )
            } else DevelopLutSettings()

            EmreDevelopSettings(
                treatment = treatment,
                wb = wb,
                light = light,
                curve = curve,
                color = color,
                mixer = mixer,
                pointColors = pointColors,
                grading = grading,
                effects = effects,
                vignette = vignette,
                grain = grain,
                detail = detail,
                optics = optics,
                geometry = geometry,
                masks = masks,
                spots = spots,
                redEyes = redEyes,
                lensBlur = lensBlur,
                calibration = calibration,
                channelMixer = channelMixer,
                negative = negative,
                lut = lut,
                disabledSections = disabledSections,
                activePresetId = root.optString("activePresetId").takeIf { it.isNotBlank() },
                presetAmount = root.optDouble("presetAmount", 100.0).toFloat().coerceIn(0f, 200f)
            )
        }.getOrNull()
    }
}

@Immutable
data class DevelopHistogram(
    val red: IntArray,
    val green: IntArray,
    val blue: IntArray,
    val luma: IntArray,
    val maxBin: Int,
    val shadowClipped: Boolean,
    val highlightClipped: Boolean
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is DevelopHistogram) return false
        return maxBin == other.maxBin &&
            shadowClipped == other.shadowClipped &&
            highlightClipped == other.highlightClipped &&
            luma.contentEquals(other.luma)
    }

    override fun hashCode(): Int {
        var result = maxBin
        result = 31 * result + luma.contentHashCode()
        return result
    }
}

/**
 * Non-destructive preset definition with 0%..200% scalable amount interpolation.
 */
@Immutable
data class EmreDevelopPreset(
    val id: String,
    val name: String,
    val category: String,
    val settings: EmreDevelopSettings
)

object EmreDevelopPresets {
    val ALL: List<EmreDevelopPreset> = listOf(
        EmreDevelopPreset(
            id = "natural_punch",
            name = "Natural Punch",
            category = "Color",
            settings = EmreDevelopSettings(
                light = LightSettings(contrast = 16f, highlights = -14f, shadows = 18f, whites = 10f, blacks = -8f),
                color = ColorSettings(vibrance = 18f, saturation = 4f),
                effects = EffectsSettings(clarity = 12f, texture = 8f)
            )
        ),
        EmreDevelopPreset(
            id = "golden_hour",
            name = "Golden Hour",
            category = "Color",
            settings = EmreDevelopSettings(
                wb = WhiteBalanceSettings(preset = WhiteBalancePreset.CUSTOM, tempK = 7400f, tint = 8f),
                light = LightSettings(exposure = 0.15f, contrast = 10f, highlights = -22f, shadows = 24f),
                color = ColorSettings(vibrance = 22f),
                grading = ColorGradingSettings(
                    shadows = GradingWheel(hue = 220f, saturation = 10f, luminance = -4f),
                    highlights = GradingWheel(hue = 42f, saturation = 24f, luminance = 4f)
                ),
                effects = EffectsSettings(dehaze = -6f),
                vignette = VignetteSettings(amount = -14f, highlights = 40f)
            )
        ),
        EmreDevelopPreset(
            id = "cine_teal_orange",
            name = "Cinema",
            category = "Film",
            settings = EmreDevelopSettings(
                light = LightSettings(contrast = 22f, highlights = -28f, shadows = 14f, blacks = -12f),
                color = ColorSettings(vibrance = 16f, saturation = -6f),
                grading = ColorGradingSettings(
                    shadows = GradingWheel(hue = 202f, saturation = 28f, luminance = -6f),
                    highlights = GradingWheel(hue = 38f, saturation = 24f, luminance = 2f),
                    blending = 60f
                ),
                effects = EffectsSettings(clarity = 14f, dehaze = 8f),
                vignette = VignetteSettings(amount = -22f, feather = 65f, highlights = 35f),
                grain = GrainSettings(amount = 14f, size = 28f, roughness = 50f)
            )
        ),
        EmreDevelopPreset(
            id = "portra_warm",
            name = "Portra",
            category = "Film",
            settings = EmreDevelopSettings(
                wb = WhiteBalanceSettings(preset = WhiteBalancePreset.CUSTOM, tempK = 6950f, tint = 6f),
                light = LightSettings(exposure = 0.15f, contrast = -8f, highlights = -18f, shadows = 22f, blacks = 8f),
                curve = ToneCurveSettings(
                    rgbPoints = listOf(CurvePoint(0f, 0.04f), CurvePoint(0.25f, 0.25f), CurvePoint(0.75f, 0.77f), CurvePoint(1f, 0.96f))
                ),
                color = ColorSettings(vibrance = 14f, saturation = -4f),
                grading = ColorGradingSettings(
                    shadows = GradingWheel(hue = 45f, saturation = 8f),
                    highlights = GradingWheel(hue = 48f, saturation = 12f)
                ),
                grain = GrainSettings(amount = 18f, size = 30f, roughness = 45f)
            )
        ),
        EmreDevelopPreset(
            id = "kodak_gold",
            name = "Warm Film",
            category = "Film",
            settings = EmreDevelopSettings(
                wb = WhiteBalanceSettings(preset = WhiteBalancePreset.CUSTOM, tempK = 7200f, tint = 4f),
                light = LightSettings(contrast = 14f, highlights = -20f, shadows = 16f),
                color = ColorSettings(vibrance = 20f, saturation = 6f),
                grading = ColorGradingSettings(
                    shadows = GradingWheel(hue = 155f, saturation = 10f),
                    highlights = GradingWheel(hue = 52f, saturation = 20f)
                ),
                grain = GrainSettings(amount = 22f, size = 32f, roughness = 55f)
            )
        ),
        EmreDevelopPreset(
            id = "fuji_chrome",
            name = "Velvia",
            category = "Film",
            settings = EmreDevelopSettings(
                light = LightSettings(contrast = 26f, highlights = -12f, shadows = -6f, whites = 12f, blacks = -14f),
                color = ColorSettings(vibrance = 34f, saturation = 12f),
                effects = EffectsSettings(clarity = 16f, dehaze = 12f),
                vignette = VignetteSettings(amount = -16f, highlights = 40f)
            )
        ),
        EmreDevelopPreset(
            id = "moody_forest",
            name = "Moody",
            category = "Creative",
            settings = EmreDevelopSettings(
                wb = WhiteBalanceSettings(preset = WhiteBalancePreset.CUSTOM, tempK = 6100f, tint = -4f),
                light = LightSettings(exposure = -0.25f, contrast = 18f, highlights = -30f, shadows = -12f, blacks = -14f),
                color = ColorSettings(vibrance = -12f, saturation = -24f),
                grading = ColorGradingSettings(
                    shadows = GradingWheel(hue = 198f, saturation = 18f, luminance = -8f),
                    highlights = GradingWheel(hue = 44f, saturation = 10f)
                ),
                effects = EffectsSettings(clarity = 18f, dehaze = 14f),
                vignette = VignetteSettings(amount = -28f, feather = 70f)
            )
        ),
        EmreDevelopPreset(
            id = "matte_fade",
            name = "Matte Fade",
            category = "Creative",
            settings = EmreDevelopSettings(
                light = LightSettings(contrast = -10f, highlights = -22f, shadows = 20f, blacks = 14f),
                curve = ToneCurveSettings(
                    rgbPoints = listOf(CurvePoint(0f, 0.08f), CurvePoint(0.28f, 0.27f), CurvePoint(0.75f, 0.75f), CurvePoint(1f, 0.94f))
                ),
                color = ColorSettings(vibrance = 6f, saturation = -14f),
                grain = GrainSettings(amount = 16f, size = 26f, roughness = 50f)
            )
        ),
        EmreDevelopPreset(
            id = "crisp_landscape",
            name = "Landscape",
            category = "Color",
            settings = EmreDevelopSettings(
                light = LightSettings(contrast = 18f, highlights = -34f, shadows = 28f, whites = 14f, blacks = -10f),
                color = ColorSettings(vibrance = 24f, saturation = 6f),
                effects = EffectsSettings(texture = 18f, clarity = 22f, dehaze = 20f),
                detail = DetailSettings(sharpenAmount = 35f, sharpenRadius = 1.1f, sharpenMasking = 35f)
            )
        ),
        EmreDevelopPreset(
            id = "soft_portrait",
            name = "Portrait",
            category = "Color",
            settings = EmreDevelopSettings(
                wb = WhiteBalanceSettings(preset = WhiteBalancePreset.CUSTOM, tempK = 6750f, tint = 4f),
                light = LightSettings(exposure = 0.12f, contrast = 6f, highlights = -20f, shadows = 24f),
                color = ColorSettings(vibrance = 14f, saturation = -4f),
                effects = EffectsSettings(texture = -14f, clarity = -8f),
                vignette = VignetteSettings(amount = -12f, feather = 75f, highlights = 50f)
            )
        ),
        EmreDevelopPreset(
            id = "nordic_cool",
            name = "Nordic Cool",
            category = "Creative",
            settings = EmreDevelopSettings(
                wb = WhiteBalanceSettings(preset = WhiteBalancePreset.CUSTOM, tempK = 5400f, tint = -6f),
                light = LightSettings(contrast = 14f, highlights = -18f, shadows = 12f),
                color = ColorSettings(vibrance = -10f, saturation = -18f),
                grading = ColorGradingSettings(
                    shadows = GradingWheel(hue = 215f, saturation = 20f),
                    highlights = GradingWheel(hue = 195f, saturation = 10f)
                ),
                effects = EffectsSettings(clarity = 12f, dehaze = 10f)
            )
        ),
        EmreDevelopPreset(
            id = "night_neon",
            name = "Night Neon",
            category = "Creative",
            settings = EmreDevelopSettings(
                wb = WhiteBalanceSettings(preset = WhiteBalancePreset.CUSTOM, tempK = 5200f, tint = 12f),
                light = LightSettings(contrast = 24f, highlights = -35f, shadows = 32f, blacks = -12f),
                color = ColorSettings(vibrance = 30f, saturation = 8f),
                grading = ColorGradingSettings(
                    shadows = GradingWheel(hue = 235f, saturation = 24f),
                    highlights = GradingWheel(hue = 325f, saturation = 18f)
                ),
                effects = EffectsSettings(clarity = 18f, dehaze = 16f),
                detail = DetailSettings(luminanceNr = 24f, colorNr = 30f)
            )
        ),
        EmreDevelopPreset(
            id = "bw_classic",
            name = "B&W Classic",
            category = "B&W",
            settings = EmreDevelopSettings(
                treatment = DevelopTreatment.BLACK_AND_WHITE,
                light = LightSettings(contrast = 22f, highlights = -16f, shadows = 16f, whites = 12f, blacks = -12f),
                effects = EffectsSettings(clarity = 16f),
                grain = GrainSettings(amount = 16f, size = 28f, roughness = 55f)
            )
        ),
        EmreDevelopPreset(
            id = "bw_tri_x",
            name = "B&W Noir",
            category = "B&W",
            settings = EmreDevelopSettings(
                treatment = DevelopTreatment.BLACK_AND_WHITE,
                light = LightSettings(contrast = 42f, highlights = -24f, shadows = -16f, whites = 24f, blacks = -28f),
                mixer = ColorMixerSettings(bwMix = listOf(18f, 10f, 6f, -12f, -24f, -34f, -14f, 6f)),
                effects = EffectsSettings(clarity = 26f, dehaze = 14f),
                vignette = VignetteSettings(amount = -26f, feather = 65f),
                grain = GrainSettings(amount = 34f, size = 36f, roughness = 65f)
            )
        ),
        EmreDevelopPreset(
            id = "bw_silver",
            name = "B&W Silver",
            category = "B&W",
            settings = EmreDevelopSettings(
                treatment = DevelopTreatment.BLACK_AND_WHITE,
                light = LightSettings(exposure = 0.1f, contrast = 12f, highlights = -14f, shadows = 26f, blacks = 6f),
                curve = ToneCurveSettings(
                    rgbPoints = listOf(CurvePoint(0f, 0.04f), CurvePoint(0.5f, 0.52f), CurvePoint(1f, 0.97f))
                ),
                grading = ColorGradingSettings(
                    shadows = GradingWheel(hue = 215f, saturation = 8f),
                    highlights = GradingWheel(hue = 45f, saturation = 6f)
                ),
                grain = GrainSettings(amount = 20f, size = 24f, roughness = 45f)
            )
        ),
        EmreDevelopPreset(
            id = "bw_selenium",
            name = "Selenium",
            category = "B&W",
            settings = EmreDevelopSettings(
                treatment = DevelopTreatment.BLACK_AND_WHITE,
                light = LightSettings(contrast = 20f, highlights = -12f, shadows = 12f, blacks = -10f),
                grading = ColorGradingSettings(
                    shadows = GradingWheel(hue = 320f, saturation = 16f, luminance = -4f),
                    highlights = GradingWheel(hue = 42f, saturation = 10f)
                ),
                grain = GrainSettings(amount = 18f, size = 26f, roughness = 50f)
            )
        )
    )

    /**
     * Scales a preset by [amountPercent] (0..200%) relative to neutral defaults,
     * matching LightCraft's preset amount interpolation.
     */
    fun applyScaled(preset: EmreDevelopPreset, amountPercent: Float): EmreDevelopSettings {
        val k = (amountPercent / 100f).coerceIn(0f, 2f)
        val p = preset.settings
        fun s(v: Float, minV: Float, maxV: Float) = (v * k).coerceIn(minV, maxV)
        val tempK = (6500f + (p.wb.tempK - 6500f) * k).coerceIn(2000f, 15000f)
        val tint = s(p.wb.tint, -100f, 100f)
        val scaledRgbCurve = p.curve.rgbPoints.map { pt ->
            CurvePoint(pt.x, (pt.x + (pt.y - pt.x) * k).coerceIn(0f, 1f))
        }
        return EmreDevelopSettings(
            treatment = if (k >= 0.5f) p.treatment else DevelopTreatment.COLOR,
            wb = p.wb.copy(tempK = tempK, tint = tint),
            light = LightSettings(
                exposure = s(p.light.exposure, -5f, 5f),
                contrast = s(p.light.contrast, -100f, 100f),
                highlights = s(p.light.highlights, -100f, 100f),
                shadows = s(p.light.shadows, -100f, 100f),
                whites = s(p.light.whites, -100f, 100f),
                blacks = s(p.light.blacks, -100f, 100f)
            ),
            curve = p.curve.copy(
                parametricHighlights = s(p.curve.parametricHighlights, -100f, 100f),
                parametricLights = s(p.curve.parametricLights, -100f, 100f),
                parametricDarks = s(p.curve.parametricDarks, -100f, 100f),
                parametricShadows = s(p.curve.parametricShadows, -100f, 100f),
                rgbPoints = scaledRgbCurve
            ),
            color = ColorSettings(
                vibrance = s(p.color.vibrance, -100f, 100f),
                saturation = s(p.color.saturation, -100f, 100f)
            ),
            mixer = ColorMixerSettings(
                bands = p.mixer.bands.map { b ->
                    BandAdjustment(
                        hue = s(b.hue, -100f, 100f),
                        saturation = s(b.saturation, -100f, 100f),
                        luminance = s(b.luminance, -100f, 100f)
                    )
                },
                bwMix = p.mixer.bwMix.map { s(it, -100f, 100f) }
            ),
            grading = ColorGradingSettings(
                shadows = p.grading.shadows.copy(
                    saturation = s(p.grading.shadows.saturation, 0f, 100f),
                    luminance = s(p.grading.shadows.luminance, -100f, 100f)
                ),
                midtones = p.grading.midtones.copy(
                    saturation = s(p.grading.midtones.saturation, 0f, 100f),
                    luminance = s(p.grading.midtones.luminance, -100f, 100f)
                ),
                highlights = p.grading.highlights.copy(
                    saturation = s(p.grading.highlights.saturation, 0f, 100f),
                    luminance = s(p.grading.highlights.luminance, -100f, 100f)
                ),
                global = p.grading.global.copy(
                    saturation = s(p.grading.global.saturation, 0f, 100f),
                    luminance = s(p.grading.global.luminance, -100f, 100f)
                ),
                blending = p.grading.blending,
                balance = p.grading.balance
            ),
            effects = EffectsSettings(
                texture = s(p.effects.texture, -100f, 100f),
                clarity = s(p.effects.clarity, -100f, 100f),
                dehaze = s(p.effects.dehaze, -100f, 100f)
            ),
            vignette = p.vignette.copy(amount = s(p.vignette.amount, -100f, 100f)),
            grain = p.grain.copy(amount = s(p.grain.amount, 0f, 100f)),
            detail = p.detail.copy(
                sharpenAmount = s(p.detail.sharpenAmount, 0f, 150f),
                luminanceNr = s(p.detail.luminanceNr, 0f, 100f),
                colorNr = s(p.detail.colorNr, 0f, 100f)
            ),
            activePresetId = preset.id,
            presetAmount = amountPercent.coerceIn(0f, 200f)
        )
    }
}

enum class DevelopCopyGroup(val id: String, val label: String) {
    LIGHT("light", "Light"),
    COLOR("color", "Color & WB"),
    CURVE("curve", "Tone Curve"),
    GRADING("grading", "Grading"),
    EFFECTS("effects", "Effects & Grain"),
    DETAIL("detail", "Detail"),
    LUT("lut", "Custom LUT"),
    OPTICS_GEOMETRY("optics", "Optics & Geo")
}

/**
 * Persistent clipboard for copying and selectively pasting non-destructive develop looks
 * across Photo Studio edits and Gallery multi-select batch grading.
 */
object EmreDevelopRecipeClipboard {
    private const val PREFS_NAME = "emre_develop_recipe_clipboard"
    private const val KEY_RECIPE_JSON = "recipe_json"
    private const val KEY_SOURCE_NAME = "source_name"
    private const val KEY_GROUPS = "groups"

    @Volatile
    var copiedRecipe: EmreDevelopSettings? = null

    @Volatile
    var copiedSourceName: String = ""

    @Volatile
    var copiedGroups: Set<DevelopCopyGroup> = DevelopCopyGroup.entries.toSet()

    val hasRecipe: Boolean
        get() = copiedRecipe != null

    fun copy(
        settings: EmreDevelopSettings,
        sourceName: String = "",
        groups: Set<DevelopCopyGroup> = settings.activeCopyGroups().ifEmpty { DevelopCopyGroup.entries.toSet() }
    ) {
        copiedRecipe = settings
        copiedSourceName = sourceName.trim()
        copiedGroups = groups.ifEmpty { DevelopCopyGroup.entries.toSet() }
    }

    fun pasteInto(
        target: EmreDevelopSettings,
        groups: Set<DevelopCopyGroup> = copiedGroups
    ): EmreDevelopSettings {
        val recipe = copiedRecipe ?: return target
        return target.mergeFrom(recipe, groups)
    }

    fun summaryLabel(): String {
        val active = copiedGroups
        if (active.isEmpty()) return "Develop Look"
        return DevelopCopyGroup.entries
            .filter { it in active }
            .joinToString(" · ") { it.label }
    }

    fun clear() {
        copiedRecipe = null
        copiedSourceName = ""
        copiedGroups = DevelopCopyGroup.entries.toSet()
    }

    fun saveToPrefs(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val recipe = copiedRecipe
        if (recipe == null) {
            prefs.edit().clear().apply()
            return
        }
        prefs.edit()
            .putString(KEY_RECIPE_JSON, recipe.toJsonString())
            .putString(KEY_SOURCE_NAME, copiedSourceName)
            .putStringSet(KEY_GROUPS, copiedGroups.map { it.id }.toSet())
            .apply()
    }

    fun loadFromPrefs(context: Context): EmreDevelopSettings? {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_RECIPE_JSON, null) ?: return copiedRecipe
        val parsed = EmreDevelopSettings.fromJsonString(raw) ?: return copiedRecipe
        val storedGroups = prefs.getStringSet(KEY_GROUPS, null)
            ?.mapNotNull { id -> DevelopCopyGroup.entries.firstOrNull { it.id == id } }
            ?.toSet()
            ?.takeIf { it.isNotEmpty() }
            ?: parsed.activeCopyGroups().ifEmpty { DevelopCopyGroup.entries.toSet() }
        copiedRecipe = parsed
        copiedSourceName = prefs.getString(KEY_SOURCE_NAME, "").orEmpty()
        copiedGroups = storedGroups
        return parsed
    }
}
