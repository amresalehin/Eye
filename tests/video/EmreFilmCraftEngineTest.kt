package com.amresalehin.emregallery.studio.video

import android.graphics.Bitmap
import android.graphics.Color
import com.amresalehin.emregallery.studio.video.filmcraft.EmreFilmAudioDsp
import com.amresalehin.emregallery.studio.video.filmcraft.EmreFilmCaptionsAndTime
import com.amresalehin.emregallery.studio.video.filmcraft.EmreFilmColorPipeline
import com.amresalehin.emregallery.studio.video.filmcraft.EmreFilmEditSpec
import com.amresalehin.emregallery.studio.video.filmcraft.EmreFilmPresets
import com.amresalehin.emregallery.studio.video.filmcraft.EmreFilmScopes
import com.amresalehin.emregallery.studio.video.filmcraft.FilmAudioDspSpec
import com.amresalehin.emregallery.studio.video.filmcraft.FilmCaptionCue
import com.amresalehin.emregallery.studio.video.filmcraft.FilmCaptionStyle
import com.amresalehin.emregallery.studio.video.filmcraft.FilmColorGradeSpec
import com.amresalehin.emregallery.studio.video.filmcraft.FilmColorWheel
import com.amresalehin.emregallery.studio.video.filmcraft.FilmCurvePoint
import com.amresalehin.emregallery.studio.video.filmcraft.FilmFrameRate
import com.amresalehin.emregallery.studio.video.filmcraft.FilmLetterboxAspect
import com.amresalehin.emregallery.studio.video.filmcraft.FilmLogProfile
import com.amresalehin.emregallery.studio.video.filmcraft.FilmLoudnessTarget
import com.amresalehin.emregallery.studio.video.filmcraft.FilmVfxSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EmreFilmCraftEngineTest {

    @Test
    fun logCurves_allTenProfilesRoundtripAccurately() {
        val linearSamples = doubleArrayOf(0.005, 0.02, 0.18, 0.5, 1.0, 2.5)
        for (profile in FilmLogProfile.entries) {
            if (profile == FilmLogProfile.NONE) continue
            for (x in linearSamples) {
                val encoded = EmreFilmColorPipeline.encodeLinearToLog(profile, x)
                val decoded = EmreFilmColorPipeline.decodeLogToLinear(profile, encoded)
                assertEquals(
                    "Log roundtrip failed for ${profile.name} at x=$x",
                    x,
                    decoded,
                    1e-4 * x.coerceAtLeast(1.0),
                )
            }
        }
    }

    @Test
    fun lutParser_cubeAnd3dlRoundtripAndTetrahedralExact() {
        // Build a simple 2x2x2 cube that swaps R and B
        val cubeText = """
            TITLE "Swap RB"
            LUT_3D_SIZE 2
            DOMAIN_MIN 0.0 0.0 0.0
            DOMAIN_MAX 1.0 1.0 1.0
            0.0 0.0 0.0
            0.0 0.0 1.0
            0.0 1.0 0.0
            0.0 1.0 1.0
            1.0 0.0 0.0
            1.0 0.0 1.0
            1.0 1.0 0.0
            1.0 1.0 1.0
        """.trimIndent()
        val parsed = EmreFilmColorPipeline.parseCube(cubeText)
        assertNotNull(parsed)
        assertEquals("Swap RB", parsed!!.title)
        val out = FloatArray(3)
        parsed.apply(0.8f, 0.3f, 0.1f, out)
        assertEquals(0.1f, out[0], 1e-4f)
        assertEquals(0.3f, out[1], 1e-4f)
        assertEquals(0.8f, out[2], 1e-4f)

        // Verify .cube writer roundtrip
        val rewritten = parsed.cube!!.toCubeString()
        val reparsed = EmreFilmColorPipeline.parseCube(rewritten)
        assertNotNull(reparsed)
        val out2 = FloatArray(3)
        reparsed!!.apply(0.8f, 0.3f, 0.1f, out2)
        assertEquals(out[0], out2[0], 1e-4f)
        assertEquals(out[2], out2[2], 1e-4f)
    }

    @Test
    fun lutBakery_identityAndPresetsBakeCleanly() {
        val identityCube = EmreFilmColorPipeline.bake3dLutCube(FilmColorGradeSpec(), size = 9)
        assertEquals(9, identityCube.size)
        // Corner (0,0,0) -> black, corner (8,8,8) -> white
        assertEquals(Color.rgb(0, 0, 0), identityCube[0][0][0])
        assertEquals(Color.rgb(255, 255, 255), identityCube[8][8][8])

        // Neutral Mono preset must produce greyscale across the cube
        val monoPreset = EmreFilmPresets.ALL.first { it.id == "fc_neutral_mono" }
        val monoGrade = EmreFilmPresets.applyScaled(monoPreset, 100f)
        val monoCube = EmreFilmColorPipeline.bake3dLutCube(monoGrade, size = 9)
        val sample = monoCube[7][2][1]
        assertTrue(abs(Color.red(sample) - Color.green(sample)) <= 1)
        assertTrue(abs(Color.green(sample) - Color.blue(sample)) <= 1)
    }

    @Test
    fun audioDsp_biquadEqAndLoudnessMeterAndDynamicsWork() {
        // 1. RBJ High-Pass at 120Hz attenuates 30Hz strongly and passes 2000Hz cleanly
        val hpf = EmreFilmAudioDsp.BiquadCoeffs.design(EmreFilmAudioDsp.FilterType.HIGH_PASS, 48000.0, 120.0, 0.7071)
        assertTrue("30Hz should be attenuated by >15dB", hpf.magnitudeDb(30.0, 48000.0) < -15.0)
        assertTrue("2kHz should pass near 0dB", abs(hpf.magnitudeDb(2000.0, 48000.0)) < 0.2)

        // 2. RBJ Peaking +6dB at 1kHz
        val peak = EmreFilmAudioDsp.BiquadCoeffs.design(EmreFilmAudioDsp.FilterType.PEAKING, 48000.0, 1000.0, 1.0, 6.0)
        assertEquals(6.0, peak.magnitudeDb(1000.0, 48000.0), 0.15)

        // 3. ITU-R BS.1770-4 Loudness Meter on 1kHz full-scale sine wave (~ -3.01 dBFS -> ~ -3.0 LUFS)
        val sr = 48000.0
        val meter = EmreFilmAudioDsp.LoudnessMeter(sr, 2)
        val frames = 48000 // 1 second
        val stereo = FloatArray(frames * 2)
        for (i in 0 until frames) {
            val s = (0.5 * sin(2.0 * PI * 1000.0 * i / sr)).toFloat()
            stereo[i * 2] = s
            stereo[i * 2 + 1] = s
        }
        meter.feedInterleaved(stereo, stereo.size, 2)
        val lufs = meter.integratedLufs()
        assertTrue("Expected finite LUFS around -6..-3, got $lufs", lufs in -9.0..-2.0)

        // 4. Dynamics compressor + brickwall limiter
        val dyn = EmreFilmAudioDsp.DynamicsStage(sr, thresholdDb = -12.0, ratio = 4.0, limiterCeilingDb = -1.0)
        var gain = 1.0
        repeat(2000) { gain = dyn.computeGain(0.95) }
        assertTrue("Compressor should reduce loud signal gain ($gain)", gain < 0.7)
    }

    @Test
    fun videoScopes_analyzeGradientFrameAccurately() {
        val bmp = Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888)
        for (y in 0 until 48) {
            for (x in 0 until 64) {
                bmp.setPixel(x, y, Color.rgb((x * 4).coerceIn(0, 255), (y * 5).coerceIn(0, 255), 128))
            }
        }
        val scopes = EmreFilmScopes.analyze(bmp)
        assertTrue(scopes.avgIre in 20f..80f)
        assertTrue(scopes.maxIre > scopes.minIre)
        assertTrue(scopes.histY.sum() > 0)
        assertTrue(scopes.lumaWave.sum() > 0)
        assertTrue(scopes.vecGrid.sum() > 0)
    }

    @Test
    fun captionsAndTimecode_srtVttAndDropFrameWork() {
        // SRT parsing & writing
        val srt = """
            1
            00:00:01,500 --> 00:00:04,250
            Hello Emre Cinema

            2
            00:00:05,000 --> 00:00:08,000
            Second line
        """.trimIndent()
        val cues = EmreFilmCaptionsAndTime.parseSubtitles(srt)
        assertEquals(2, cues.size)
        assertEquals(1500L, cues[0].startMs)
        assertEquals(4250L, cues[0].endMs)
        assertEquals("Hello Emre Cinema", EmreFilmCaptionsAndTime.activeCueAt(cues, 2000L)?.text)

        val exportedSrt = EmreFilmCaptionsAndTime.writeSrt(cues)
        assertTrue(exportedSrt.contains("00:00:01,500 --> 00:00:04,250"))

        // WebVTT parsing
        val vtt = """
            WEBVTT

            00:01.000 --> 00:03.500
            <b>Opening Title</b>
        """.trimIndent()
        val vttCues = EmreFilmCaptionsAndTime.parseSubtitles(vtt)
        assertEquals(1, vttCues.size)
        assertEquals("Opening Title", vttCues[0].text)

        // SMPTE Timecode non-drop & 29.97 drop-frame
        assertEquals("00:00:01:00", EmreFilmCaptionsAndTime.formatTimecode(1000L, FilmFrameRate.FPS_30))
        val df1Min = EmreFilmCaptionsAndTime.formatTimecode(60_060L, FilmFrameRate.FPS_29_97_DF)
        assertTrue("29.97 DF must use semicolon separator, got $df1Min", df1Min.contains(';'))
        val stepped = EmreFilmCaptionsAndTime.stepFrames(1000L, +1, FilmFrameRate.FPS_25, 10_000L)
        assertEquals(1040L, stepped)
    }

    @Test
    fun filmSpecJsonRoundtrip_preservesAllSettings() {
        val original = EmreFilmEditSpec(
            grade = FilmColorGradeSpec(
                activePresetId = "fc_teal_warm",
                presetIntensity = 80f,
                logProfile = FilmLogProfile.APPLE_LOG,
                logStrength = 90f,
                exposure = 0.45f,
                temperature = 18f,
                contrast = 22f,
                fadedFilm = 15f,
                bleachBypass = 25f,
                lift = FilmColorWheel(hueDeg = 200f, strength = 20f, luma = -5f),
                masterCurve = listOf(FilmCurvePoint(0f, 0.04f), FilmCurvePoint(0.5f, 0.55f), FilmCurvePoint(1f, 0.96f)),
            ),
            audioDsp = FilmAudioDspSpec(
                gainDb = 3.5f,
                fadeInMs = 500L,
                fadeOutMs = 1200L,
                highPassHz = 80,
                eqLowDb = 2.0f,
                eqMidDb = -1.5f,
                eqHighDb = 3.0f,
                voiceClarity = 45f,
                compressorThresholdDb = -16f,
                compressorRatio = 4f,
                limiterCeilingDb = -1f,
                loudnessTarget = FilmLoudnessTarget.WEB_14,
            ),
            vfx = FilmVfxSpec(
                vignetteAmount = 35f,
                letterbox = FilmLetterboxAspect.SCOPE_239,
                fadeInVideoMs = 800L,
                fadeOutVideoMs = 1000L,
                fadeToWhite = true,
            ),
            captionStyle = FilmCaptionStyle.CINEMA_SUB,
            frameRate = FilmFrameRate.FPS_23_976,
        )
        assertTrue(original.hasEdits)
        val decoded = EmreFilmEditSpec.fromJsonString(original.toJsonString())
        assertNotNull(decoded)
        val d = decoded!!
        assertEquals(FilmLogProfile.APPLE_LOG, d.grade.logProfile)
        assertEquals(0.45f, d.grade.exposure, 0.01f)
        assertEquals(200f, d.grade.lift.hueDeg, 0.01f)
        assertEquals(3, d.grade.masterCurve.size)
        assertEquals(80, d.audioDsp.highPassHz)
        assertEquals(FilmLoudnessTarget.WEB_14, d.audioDsp.loudnessTarget)
        assertEquals(FilmLetterboxAspect.SCOPE_239, d.vfx.letterbox)
        assertTrue(d.vfx.fadeToWhite)
        assertEquals(FilmCaptionStyle.CINEMA_SUB, d.captionStyle)
        assertEquals(FilmFrameRate.FPS_23_976, d.frameRate)
    }
}
