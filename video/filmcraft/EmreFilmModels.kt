package com.amresalehin.emregallery.studio.video.filmcraft

import android.net.Uri
import androidx.compose.runtime.Immutable
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

/**
 * Pure-Kotlin video editing models ported & optimized from FilmCraft (storytold/filmcraft)
 * and branded as Emre Cinema for Emre Gallery.
 */

enum class FilmLogProfile(val label: String) {
    NONE("Rec.709"),
    SLOG3("S-Log3"),
    VLOG("V-Log"),
    CLOG2("C-Log 2"),
    CLOG3("C-Log 3"),
    LOGC3("LogC3"),
    LOGC4("LogC4"),
    APPLE_LOG("Apple Log"),
    DLOG("D-Log"),
    FLOG("F-Log"),
    FLOG2("F-Log2"),
}

@Immutable
data class FilmColorWheel(
    val hueDeg: Float = 0f,     // 0..360 deg
    val strength: Float = 0f,   // 0..100
    val luma: Float = 0f,       // -100..+100
) {
    val isIdentity: Boolean
        get() = strength < 0.2f && abs(luma) < 0.2f
}

@Immutable
data class FilmCurvePoint(
    val x: Float,
    val y: Float,
)

enum class FilmCurveChannel(val label: String) {
    MASTER("RGB"),
    RED("R"),
    GREEN("G"),
    BLUE("B"),
}

@Immutable
data class FilmColorGradeSpec(
    val activePresetId: String? = null,
    val presetIntensity: Float = 100f,     // 0..100
    // Camera Log de-log input transform
    val logProfile: FilmLogProfile = FilmLogProfile.NONE,
    val logStrength: Float = 100f,         // 0..100
    // External 3D .cube / .3dl LUT
    val customLutUri: Uri? = null,
    val customLutName: String? = null,
    val lutIntensity: Float = 100f,        // 0..100
    // Basic Correction (FilmCraft Lumetri / Color Grading)
    val temperature: Float = 0f,           // -100..+100
    val tint: Float = 0f,                  // -100..+100
    val exposure: Float = 0f,              // -3..+3 EV
    val contrast: Float = 0f,              // -100..+100
    val highlights: Float = 0f,            // -100..+100
    val shadows: Float = 0f,               // -100..+100
    val whites: Float = 0f,                // -100..+100
    val blacks: Float = 0f,                // -100..+100
    val vibrance: Float = 0f,              // -100..+100
    val saturation: Float = 100f,          // 0..200 (100 = neutral)
    // Creative & Film Emulation
    val fadedFilm: Float = 0f,             // 0..100 (lifted matte black floor)
    val shadowTintHue: Float = 200f,       // 0..360
    val shadowTintAmount: Float = 0f,      // 0..100
    val highlightTintHue: Float = 38f,     // 0..360
    val highlightTintAmount: Float = 0f,   // 0..100
    val bleachBypass: Float = 0f,          // 0..100 (Silver Retention)
    // 3-Way Color Wheels (Lift / Gamma / Gain)
    val lift: FilmColorWheel = FilmColorWheel(),
    val gamma: FilmColorWheel = FilmColorWheel(),
    val gain: FilmColorWheel = FilmColorWheel(),
    // RGB Curves
    val masterCurve: List<FilmCurvePoint> = DEFAULT_CURVE,
    val redCurve: List<FilmCurvePoint> = DEFAULT_CURVE,
    val greenCurve: List<FilmCurvePoint> = DEFAULT_CURVE,
    val blueCurve: List<FilmCurvePoint> = DEFAULT_CURVE,
) {
    val isIdentity: Boolean
        get() = logProfile == FilmLogProfile.NONE &&
            customLutUri == null &&
            abs(temperature) < 0.2f &&
            abs(tint) < 0.2f &&
            abs(exposure) < 0.01f &&
            abs(contrast) < 0.2f &&
            abs(highlights) < 0.2f &&
            abs(shadows) < 0.2f &&
            abs(whites) < 0.2f &&
            abs(blacks) < 0.2f &&
            abs(vibrance) < 0.2f &&
            abs(saturation - 100f) < 0.2f &&
            fadedFilm < 0.2f &&
            shadowTintAmount < 0.2f &&
            highlightTintAmount < 0.2f &&
            bleachBypass < 0.2f &&
            lift.isIdentity &&
            gamma.isIdentity &&
            gain.isIdentity &&
            isIdentityCurve(masterCurve) &&
            isIdentityCurve(redCurve) &&
            isIdentityCurve(greenCurve) &&
            isIdentityCurve(blueCurve)

    fun pointsFor(channel: FilmCurveChannel): List<FilmCurvePoint> = when (channel) {
        FilmCurveChannel.MASTER -> masterCurve
        FilmCurveChannel.RED -> redCurve
        FilmCurveChannel.GREEN -> greenCurve
        FilmCurveChannel.BLUE -> blueCurve
    }

    fun withPoints(channel: FilmCurveChannel, points: List<FilmCurvePoint>): FilmColorGradeSpec = when (channel) {
        FilmCurveChannel.MASTER -> copy(masterCurve = points)
        FilmCurveChannel.RED -> copy(redCurve = points)
        FilmCurveChannel.GREEN -> copy(greenCurve = points)
        FilmCurveChannel.BLUE -> copy(blueCurve = points)
    }

    companion object {
        val DEFAULT_CURVE: List<FilmCurvePoint> = listOf(
            FilmCurvePoint(0f, 0f),
            FilmCurvePoint(1f, 1f),
        )

        fun isIdentityCurve(pts: List<FilmCurvePoint>): Boolean {
            if (pts.size < 2) return true
            return pts.all { abs(it.x - it.y) < 0.003f }
        }
    }
}

enum class FilmPresetCategory(val label: String) {
    CINEMATIC("Cinematic"),
    FILM("Film"),
    MONOCHROME("Mono"),
    TECHNICAL("Technical"),
}

@Immutable
data class EmreFilmPreset(
    val id: String,
    val name: String,
    val category: FilmPresetCategory,
    val grade: FilmColorGradeSpec,
)

/**
 * Built-in Emre Cinema color grading looks faithfully ported from FilmCraft's lumetri_presets.rs.
 */
object EmreFilmPresets {
    val ALL: List<EmreFilmPreset> = listOf(
        // Cinematic
        EmreFilmPreset(
            id = "fc_teal_warm",
            name = "Teal & Warm",
            category = FilmPresetCategory.CINEMATIC,
            grade = FilmColorGradeSpec(
                contrast = 20f,
                saturation = 110f,
                shadowTintHue = 198f,
                shadowTintAmount = 32f,
                highlightTintHue = 34f,
                highlightTintAmount = 26f,
            ),
        ),
        EmreFilmPreset(
            id = "fc_night_ext",
            name = "Night Exterior",
            category = FilmPresetCategory.CINEMATIC,
            grade = FilmColorGradeSpec(
                temperature = -45f,
                exposure = -0.9f,
                contrast = 15f,
                saturation = 70f,
                shadowTintHue = 225f,
                shadowTintAmount = 36f,
            ),
        ),
        EmreFilmPreset(
            id = "fc_golden_dusk",
            name = "Golden Dusk",
            category = FilmPresetCategory.CINEMATIC,
            grade = FilmColorGradeSpec(
                temperature = 35f,
                tint = 8f,
                highlights = -15f,
                vibrance = 20f,
                highlightTintHue = 38f,
                highlightTintAmount = 34f,
            ),
        ),
        EmreFilmPreset(
            id = "fc_steel_blue",
            name = "Steel Blue",
            category = FilmPresetCategory.CINEMATIC,
            grade = FilmColorGradeSpec(
                temperature = -25f,
                saturation = 80f,
                contrast = 25f,
            ),
        ),
        EmreFilmPreset(
            id = "fc_hard_sun",
            name = "Hard Sun",
            category = FilmPresetCategory.CINEMATIC,
            grade = FilmColorGradeSpec(
                contrast = 45f,
                shadows = -20f,
                highlights = -25f,
                vibrance = 15f,
            ),
        ),
        // Film Emulation
        EmreFilmPreset(
            id = "fc_faded_print",
            name = "Faded Print",
            category = FilmPresetCategory.FILM,
            grade = FilmColorGradeSpec(
                fadedFilm = 45f,
                contrast = -10f,
                saturation = 85f,
            ),
        ),
        EmreFilmPreset(
            id = "fc_silver_retention",
            name = "Silver Retention",
            category = FilmPresetCategory.FILM,
            grade = FilmColorGradeSpec(
                bleachBypass = 75f,
                contrast = 28f,
                saturation = 62f,
            ),
        ),
        EmreFilmPreset(
            id = "fc_cross_processed",
            name = "Cross Processed",
            category = FilmPresetCategory.FILM,
            grade = FilmColorGradeSpec(
                redCurve = listOf(FilmCurvePoint(0f, 0f), FilmCurvePoint(0.5f, 0.56f), FilmCurvePoint(1f, 1f)),
                greenCurve = listOf(FilmCurvePoint(0f, 0.02f), FilmCurvePoint(0.5f, 0.54f), FilmCurvePoint(1f, 0.98f)),
                blueCurve = listOf(FilmCurvePoint(0f, 0.12f), FilmCurvePoint(1f, 0.82f)),
            ),
        ),
        EmreFilmPreset(
            id = "fc_warm_negative",
            name = "Warm Negative",
            category = FilmPresetCategory.FILM,
            grade = FilmColorGradeSpec(
                temperature = 14f,
                fadedFilm = 18f,
                highlights = -12f,
                shadows = 12f,
                vibrance = 12f,
            ),
        ),
        // Monochrome
        EmreFilmPreset(
            id = "fc_neutral_mono",
            name = "Neutral Mono",
            category = FilmPresetCategory.MONOCHROME,
            grade = FilmColorGradeSpec(saturation = 0f),
        ),
        EmreFilmPreset(
            id = "fc_hard_mono",
            name = "Hard Mono",
            category = FilmPresetCategory.MONOCHROME,
            grade = FilmColorGradeSpec(saturation = 0f, contrast = 60f, blacks = -25f),
        ),
        EmreFilmPreset(
            id = "fc_sepia_tone",
            name = "Sepia Tone",
            category = FilmPresetCategory.MONOCHROME,
            grade = FilmColorGradeSpec(
                saturation = 0f,
                gamma = FilmColorWheel(hueDeg = 32f, strength = 35f),
                gain = FilmColorWheel(hueDeg = 45f, strength = 20f),
            ),
        ),
        EmreFilmPreset(
            id = "fc_cold_mono",
            name = "Cold Mono",
            category = FilmPresetCategory.MONOCHROME,
            grade = FilmColorGradeSpec(
                saturation = 0f,
                gamma = FilmColorWheel(hueDeg = 210f, strength = 30f),
            ),
        ),
        // Technical
        EmreFilmPreset(
            id = "fc_broadcast_safe",
            name = "Rec.709 Clean",
            category = FilmPresetCategory.TECHNICAL,
            grade = FilmColorGradeSpec(
                contrast = 10f,
                highlights = -10f,
                shadows = 10f,
                vibrance = 8f,
            ),
        ),
    )

    fun applyScaled(preset: EmreFilmPreset, intensityPercent: Float, keepLogAndLutFrom: FilmColorGradeSpec? = null): FilmColorGradeSpec {
        val t = (intensityPercent / 100f).coerceIn(0f, 1f)
        val g = preset.grade
        val baseLog = keepLogAndLutFrom?.logProfile ?: FilmLogProfile.NONE
        val baseLogStr = keepLogAndLutFrom?.logStrength ?: 100f
        val baseLutUri = keepLogAndLutFrom?.customLutUri
        val baseLutName = keepLogAndLutFrom?.customLutName
        val baseLutInt = keepLogAndLutFrom?.lutIntensity ?: 100f
        if (t < 0.005f) {
            return FilmColorGradeSpec(
                logProfile = baseLog,
                logStrength = baseLogStr,
                customLutUri = baseLutUri,
                customLutName = baseLutName,
                lutIntensity = baseLutInt,
            )
        }
        fun lerp(a: Float, b: Float) = a + (b - a) * t
        fun scaleCurve(pts: List<FilmCurvePoint>): List<FilmCurvePoint> =
            pts.map { FilmCurvePoint(it.x, it.x + (it.y - it.x) * t) }
        fun scaleWheel(w: FilmColorWheel) = FilmColorWheel(
            hueDeg = w.hueDeg,
            strength = w.strength * t,
            luma = w.luma * t,
        )
        return FilmColorGradeSpec(
            activePresetId = preset.id,
            presetIntensity = intensityPercent,
            logProfile = baseLog,
            logStrength = baseLogStr,
            customLutUri = baseLutUri,
            customLutName = baseLutName,
            lutIntensity = baseLutInt,
            temperature = g.temperature * t,
            tint = g.tint * t,
            exposure = g.exposure * t,
            contrast = g.contrast * t,
            highlights = g.highlights * t,
            shadows = g.shadows * t,
            whites = g.whites * t,
            blacks = g.blacks * t,
            vibrance = g.vibrance * t,
            saturation = lerp(100f, g.saturation),
            fadedFilm = g.fadedFilm * t,
            shadowTintHue = g.shadowTintHue,
            shadowTintAmount = g.shadowTintAmount * t,
            highlightTintHue = g.highlightTintHue,
            highlightTintAmount = g.highlightTintAmount * t,
            bleachBypass = g.bleachBypass * t,
            lift = scaleWheel(g.lift),
            gamma = scaleWheel(g.gamma),
            gain = scaleWheel(g.gain),
            masterCurve = scaleCurve(g.masterCurve),
            redCurve = scaleCurve(g.redCurve),
            greenCurve = scaleCurve(g.greenCurve),
            blueCurve = scaleCurve(g.blueCurve),
        )
    }
}

// -----------------------------------------------------------------------------
// Audio DSP (FilmCraft crates/audio-dsp: RBJ Biquad EQ, Dynamics, BS.1770 LUFS)
// -----------------------------------------------------------------------------

enum class FilmLoudnessTarget(val label: String, val targetLufs: Float?) {
    OFF("Off", null),
    WEB_14("-14 LUFS", -14f),
    MOBILE_16("-16 LUFS", -16f),
    BROADCAST_23("-23 LUFS", -23f),
}

@Immutable
data class FilmAudioDspSpec(
    val gainDb: Float = 0f,                // -24..+18 dB
    val fadeInMs: Long = 0L,               // 0..5000 ms
    val fadeOutMs: Long = 0L,              // 0..5000 ms
    val highPassHz: Int = 0,               // 0 (Off), 60, 80, 100, 120 Hz
    val eqLowDb: Float = 0f,               // -12..+12 dB (100 Hz Low Shelf)
    val eqMidDb: Float = 0f,               // -12..+12 dB (1000 Hz Peaking)
    val eqHighDb: Float = 0f,              // -12..+12 dB (8000 Hz High Shelf)
    val voiceClarity: Float = 0f,          // 0..100 (presence + rumble cleanup)
    val compressorThresholdDb: Float = 0f, // -36..0 dB (0 = Off)
    val compressorRatio: Float = 3f,       // 1..12
    val limiterCeilingDb: Float = 0f,      // -6..0 dB (0 = Off)
    val loudnessTarget: FilmLoudnessTarget = FilmLoudnessTarget.OFF,
    val bgmVolume: Float = 0.7f,           // 0..1.5
    val autoDuckBgm: Boolean = false,
) {
    val isIdentity: Boolean
        get() = abs(gainDb) < 0.1f &&
            fadeInMs <= 0L &&
            fadeOutMs <= 0L &&
            highPassHz <= 0 &&
            abs(eqLowDb) < 0.1f &&
            abs(eqMidDb) < 0.1f &&
            abs(eqHighDb) < 0.1f &&
            voiceClarity < 0.5f &&
            compressorThresholdDb > -0.5f &&
            limiterCeilingDb > -0.1f &&
            loudnessTarget == FilmLoudnessTarget.OFF
}

// -----------------------------------------------------------------------------
// Cinema VFX, Letterbox, Fades, Captions, Timecode & Scopes
// -----------------------------------------------------------------------------

enum class FilmLetterboxAspect(val label: String, val ratio: Float?) {
    OFF("Off", null),
    SCOPE_239("2.39:1", 2.39f),
    UNIVISIUM_200("2.00:1", 2.00f),
    FLAT_185("1.85:1", 1.85f),
}

@Immutable
data class FilmVfxSpec(
    val vignetteAmount: Float = 0f,        // 0..100
    val letterbox: FilmLetterboxAspect = FilmLetterboxAspect.OFF,
    val fadeInVideoMs: Long = 0L,          // 0..3000 ms
    val fadeOutVideoMs: Long = 0L,         // 0..3000 ms
    val fadeToWhite: Boolean = false,
) {
    val isIdentity: Boolean
        get() = vignetteAmount < 0.5f &&
            letterbox == FilmLetterboxAspect.OFF &&
            fadeInVideoMs <= 0L &&
            fadeOutVideoMs <= 0L
}

enum class FilmCaptionStyle(val label: String) {
    MINIMAL_PILL("Minimal Pill"),
    CINEMA_SUB("Cinema Sub"),
    BROADCAST_BOX("Broadcast"),
}

@Immutable
data class FilmCaptionCue(
    val id: Long,
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val speaker: String? = null,
)

@Immutable
data class FilmTimelineMarker(
    val id: Long,
    val timeMs: Long,
    val label: String,
)

enum class FilmFrameRate(val label: String, val fps: Double, val dropFrame: Boolean = false) {
    FPS_23_976("23.976", 24000.0 / 1001.0, false),
    FPS_24("24", 24.0, false),
    FPS_25("25", 25.0, false),
    FPS_29_97_DF("29.97 DF", 30000.0 / 1001.0, true),
    FPS_30("30", 30.0, false),
    FPS_60("60", 60.0, false),
}

enum class FilmScopeKind(val label: String) {
    WAVEFORM_LUMA("Luma"),
    WAVEFORM_RGB("Waveform"),
    PARADE_RGB("Parade"),
    VECTORSCOPE("Vectorscope"),
    HISTOGRAM("Histogram"),
}

/** Unified FilmCraft cinema specification embedded inside [VideoEditSpec]. */
@Immutable
data class EmreFilmEditSpec(
    val grade: FilmColorGradeSpec = FilmColorGradeSpec(),
    val audioDsp: FilmAudioDspSpec = FilmAudioDspSpec(),
    val vfx: FilmVfxSpec = FilmVfxSpec(),
    val captions: List<FilmCaptionCue> = emptyList(),
    val captionStyle: FilmCaptionStyle = FilmCaptionStyle.MINIMAL_PILL,
    val burnInCaptions: Boolean = true,
    val markers: List<FilmTimelineMarker> = emptyList(),
    val frameRate: FilmFrameRate = FilmFrameRate.FPS_30,
    val showTimecode: Boolean = true,
) {
    val hasEdits: Boolean
        get() = !grade.isIdentity ||
            !audioDsp.isIdentity ||
            !vfx.isIdentity ||
            (burnInCaptions && captions.isNotEmpty())

    fun toJsonString(): String {
        val root = JSONObject()
        val g = JSONObject().apply {
            put("activePresetId", grade.activePresetId ?: JSONObject.NULL)
            put("presetIntensity", grade.presetIntensity.toDouble())
            put("logProfile", grade.logProfile.name)
            put("logStrength", grade.logStrength.toDouble())
            put("lutIntensity", grade.lutIntensity.toDouble())
            put("temperature", grade.temperature.toDouble())
            put("tint", grade.tint.toDouble())
            put("exposure", grade.exposure.toDouble())
            put("contrast", grade.contrast.toDouble())
            put("highlights", grade.highlights.toDouble())
            put("shadows", grade.shadows.toDouble())
            put("whites", grade.whites.toDouble())
            put("blacks", grade.blacks.toDouble())
            put("vibrance", grade.vibrance.toDouble())
            put("saturation", grade.saturation.toDouble())
            put("fadedFilm", grade.fadedFilm.toDouble())
            put("shadowTintHue", grade.shadowTintHue.toDouble())
            put("shadowTintAmount", grade.shadowTintAmount.toDouble())
            put("highlightTintHue", grade.highlightTintHue.toDouble())
            put("highlightTintAmount", grade.highlightTintAmount.toDouble())
            put("bleachBypass", grade.bleachBypass.toDouble())
            put("lift", wheelToJson(grade.lift))
            put("gamma", wheelToJson(grade.gamma))
            put("gain", wheelToJson(grade.gain))
            put("masterCurve", curveToJson(grade.masterCurve))
            put("redCurve", curveToJson(grade.redCurve))
            put("greenCurve", curveToJson(grade.greenCurve))
            put("blueCurve", curveToJson(grade.blueCurve))
        }
        val a = JSONObject().apply {
            put("gainDb", audioDsp.gainDb.toDouble())
            put("fadeInMs", audioDsp.fadeInMs)
            put("fadeOutMs", audioDsp.fadeOutMs)
            put("highPassHz", audioDsp.highPassHz)
            put("eqLowDb", audioDsp.eqLowDb.toDouble())
            put("eqMidDb", audioDsp.eqMidDb.toDouble())
            put("eqHighDb", audioDsp.eqHighDb.toDouble())
            put("voiceClarity", audioDsp.voiceClarity.toDouble())
            put("compressorThresholdDb", audioDsp.compressorThresholdDb.toDouble())
            put("compressorRatio", audioDsp.compressorRatio.toDouble())
            put("limiterCeilingDb", audioDsp.limiterCeilingDb.toDouble())
            put("loudnessTarget", audioDsp.loudnessTarget.name)
            put("bgmVolume", audioDsp.bgmVolume.toDouble())
            put("autoDuckBgm", audioDsp.autoDuckBgm)
        }
        val v = JSONObject().apply {
            put("vignetteAmount", vfx.vignetteAmount.toDouble())
            put("letterbox", vfx.letterbox.name)
            put("fadeInVideoMs", vfx.fadeInVideoMs)
            put("fadeOutVideoMs", vfx.fadeOutVideoMs)
            put("fadeToWhite", vfx.fadeToWhite)
        }
        root.put("grade", g)
        root.put("audioDsp", a)
        root.put("vfx", v)
        root.put("captionStyle", captionStyle.name)
        root.put("burnInCaptions", burnInCaptions)
        root.put("frameRate", frameRate.name)
        return root.toString()
    }

    companion object {
        private fun wheelToJson(w: FilmColorWheel) = JSONObject().apply {
            put("hueDeg", w.hueDeg.toDouble())
            put("strength", w.strength.toDouble())
            put("luma", w.luma.toDouble())
        }

        private fun wheelFromJson(o: JSONObject?) = if (o == null) FilmColorWheel() else FilmColorWheel(
            hueDeg = o.optDouble("hueDeg", 0.0).toFloat(),
            strength = o.optDouble("strength", 0.0).toFloat(),
            luma = o.optDouble("luma", 0.0).toFloat(),
        )

        private fun curveToJson(pts: List<FilmCurvePoint>) = JSONArray().apply {
            pts.forEach { p ->
                put(JSONObject().apply {
                    put("x", p.x.toDouble())
                    put("y", p.y.toDouble())
                })
            }
        }

        private fun curveFromJson(arr: JSONArray?): List<FilmCurvePoint> {
            if (arr == null || arr.length() < 2) return FilmColorGradeSpec.DEFAULT_CURVE
            val list = ArrayList<FilmCurvePoint>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                list.add(FilmCurvePoint(o.optDouble("x", 0.0).toFloat(), o.optDouble("y", 0.0).toFloat()))
            }
            return if (list.size >= 2) list else FilmColorGradeSpec.DEFAULT_CURVE
        }

        fun fromJsonString(json: String): EmreFilmEditSpec? = runCatching {
            val root = JSONObject(json)
            val g = root.optJSONObject("grade")
            val a = root.optJSONObject("audioDsp")
            val v = root.optJSONObject("vfx")
            val grade = if (g == null) FilmColorGradeSpec() else FilmColorGradeSpec(
                activePresetId = g.optString("activePresetId").takeIf { it.isNotBlank() && it != "null" },
                presetIntensity = g.optDouble("presetIntensity", 100.0).toFloat(),
                logProfile = runCatching { FilmLogProfile.valueOf(g.optString("logProfile", "NONE")) }.getOrDefault(FilmLogProfile.NONE),
                logStrength = g.optDouble("logStrength", 100.0).toFloat(),
                lutIntensity = g.optDouble("lutIntensity", 100.0).toFloat(),
                temperature = g.optDouble("temperature", 0.0).toFloat(),
                tint = g.optDouble("tint", 0.0).toFloat(),
                exposure = g.optDouble("exposure", 0.0).toFloat(),
                contrast = g.optDouble("contrast", 0.0).toFloat(),
                highlights = g.optDouble("highlights", 0.0).toFloat(),
                shadows = g.optDouble("shadows", 0.0).toFloat(),
                whites = g.optDouble("whites", 0.0).toFloat(),
                blacks = g.optDouble("blacks", 0.0).toFloat(),
                vibrance = g.optDouble("vibrance", 0.0).toFloat(),
                saturation = g.optDouble("saturation", 100.0).toFloat(),
                fadedFilm = g.optDouble("fadedFilm", 0.0).toFloat(),
                shadowTintHue = g.optDouble("shadowTintHue", 200.0).toFloat(),
                shadowTintAmount = g.optDouble("shadowTintAmount", 0.0).toFloat(),
                highlightTintHue = g.optDouble("highlightTintHue", 38.0).toFloat(),
                highlightTintAmount = g.optDouble("highlightTintAmount", 0.0).toFloat(),
                bleachBypass = g.optDouble("bleachBypass", 0.0).toFloat(),
                lift = wheelFromJson(g.optJSONObject("lift")),
                gamma = wheelFromJson(g.optJSONObject("gamma")),
                gain = wheelFromJson(g.optJSONObject("gain")),
                masterCurve = curveFromJson(g.optJSONArray("masterCurve")),
                redCurve = curveFromJson(g.optJSONArray("redCurve")),
                greenCurve = curveFromJson(g.optJSONArray("greenCurve")),
                blueCurve = curveFromJson(g.optJSONArray("blueCurve")),
            )
            val audioDsp = if (a == null) FilmAudioDspSpec() else FilmAudioDspSpec(
                gainDb = a.optDouble("gainDb", 0.0).toFloat(),
                fadeInMs = a.optLong("fadeInMs", 0L),
                fadeOutMs = a.optLong("fadeOutMs", 0L),
                highPassHz = a.optInt("highPassHz", 0),
                eqLowDb = a.optDouble("eqLowDb", 0.0).toFloat(),
                eqMidDb = a.optDouble("eqMidDb", 0.0).toFloat(),
                eqHighDb = a.optDouble("eqHighDb", 0.0).toFloat(),
                voiceClarity = a.optDouble("voiceClarity", 0.0).toFloat(),
                compressorThresholdDb = a.optDouble("compressorThresholdDb", 0.0).toFloat(),
                compressorRatio = a.optDouble("compressorRatio", 3.0).toFloat(),
                limiterCeilingDb = a.optDouble("limiterCeilingDb", 0.0).toFloat(),
                loudnessTarget = runCatching { FilmLoudnessTarget.valueOf(a.optString("loudnessTarget", "OFF")) }.getOrDefault(FilmLoudnessTarget.OFF),
                bgmVolume = a.optDouble("bgmVolume", 0.7).toFloat(),
                autoDuckBgm = a.optBoolean("autoDuckBgm", false),
            )
            val vfx = if (v == null) FilmVfxSpec() else FilmVfxSpec(
                vignetteAmount = v.optDouble("vignetteAmount", 0.0).toFloat(),
                letterbox = runCatching { FilmLetterboxAspect.valueOf(v.optString("letterbox", "OFF")) }.getOrDefault(FilmLetterboxAspect.OFF),
                fadeInVideoMs = v.optLong("fadeInVideoMs", 0L),
                fadeOutVideoMs = v.optLong("fadeOutVideoMs", 0L),
                fadeToWhite = v.optBoolean("fadeToWhite", false),
            )
            EmreFilmEditSpec(
                grade = grade,
                audioDsp = audioDsp,
                vfx = vfx,
                captionStyle = runCatching { FilmCaptionStyle.valueOf(root.optString("captionStyle", "MINIMAL_PILL")) }.getOrDefault(FilmCaptionStyle.MINIMAL_PILL),
                burnInCaptions = root.optBoolean("burnInCaptions", true),
                frameRate = runCatching { FilmFrameRate.valueOf(root.optString("frameRate", "FPS_30")) }.getOrDefault(FilmFrameRate.FPS_30),
            )
        }.getOrNull()
    }
}
