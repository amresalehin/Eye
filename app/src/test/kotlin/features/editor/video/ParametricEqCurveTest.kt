package com.amresalehin.emre.video.cinema

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class ParametricEqCurveTest {

    @Test
    fun freqToNormalizedLogX_mapsLogDecadesAccurately() {
        assertEquals(0f, EmreFilmAudioDsp.freqToNormalizedLogX(20.0), 1e-4f)
        assertEquals(1f, EmreFilmAudioDsp.freqToNormalizedLogX(20_000.0), 1e-4f)
        assertEquals(1f / 3f, EmreFilmAudioDsp.freqToNormalizedLogX(200.0), 1e-3f)
        assertEquals(2f / 3f, EmreFilmAudioDsp.freqToNormalizedLogX(2_000.0), 1e-3f)
    }

    @Test
    fun flatSpec_producesZeroDbResponseAcrossSpectrum() {
        val points = EmreFilmAudioDsp.computeEqFrequencyResponse(FilmAudioDspSpec(), sampleCount = 64)
        assertEquals(64, points.size)
        assertTrue(points.all { abs(it.magnitudeDb) < 1e-3f })
    }

    @Test
    fun lowMidHighBands_shapeExpectedFrequencyRegions() {
        val spec = FilmAudioDspSpec(eqLowDb = 6f, eqMidDb = -6f, eqHighDb = 6f)
        val points = EmreFilmAudioDsp.computeEqFrequencyResponse(spec, sampleCount = 128)

        val nearLow = points.minBy { abs(it.freqHz - 40.0) }
        val nearMid = points.minBy { abs(it.freqHz - 1_000.0) }
        val nearHigh = points.minBy { abs(it.freqHz - 14_000.0) }

        assertTrue("Expected low shelf boost near 40Hz, got ${nearLow.magnitudeDb}", nearLow.magnitudeDb > 4.5f)
        assertTrue("Expected mid cut near 1kHz, got ${nearMid.magnitudeDb}", nearMid.magnitudeDb < -4.5f)
        assertTrue("Expected high shelf boost near 14kHz, got ${nearHigh.magnitudeDb}", nearHigh.magnitudeDb > 4.5f)
    }

    @Test
    fun highPassAndVoiceClarity_attenuateSubBassAndBoostPresence() {
        val hpfOnly = EmreFilmAudioDsp.computeEqFrequencyResponse(
            FilmAudioDspSpec(highPassHz = 120),
            sampleCount = 128,
        )
        val subBass = hpfOnly.minBy { abs(it.freqHz - 30.0) }
        val midRef = hpfOnly.minBy { abs(it.freqHz - 1_000.0) }
        assertTrue("Expected strong HPF roll-off at 30Hz, got ${subBass.magnitudeDb}", subBass.magnitudeDb < -12f)
        assertTrue("Expected ~0dB at 1kHz, got ${midRef.magnitudeDb}", abs(midRef.magnitudeDb) < 0.5f)

        val voice = EmreFilmAudioDsp.computeEqFrequencyResponse(
            FilmAudioDspSpec(voiceClarity = 100f),
            sampleCount = 128,
        )
        val presence = voice.minBy { abs(it.freqHz - 3_200.0) }
        val rumble = voice.minBy { abs(it.freqHz - 25.0) }
        assertTrue("Expected ~+5.5dB voice boost at 3.2kHz, got ${presence.magnitudeDb}", presence.magnitudeDb > 4.5f)
        assertTrue("Expected auto 80Hz rumble roll-off at 25Hz, got ${rumble.magnitudeDb}", rumble.magnitudeDb < -12f)
    }
}
