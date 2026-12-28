package com.amresalehin.emre.video.cinema

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CinemaExportAndLoudnessTest {

    @Test
    fun bakeGradeToLut3D_roundTripsThroughToCubeString() {
        val grade = FilmColorGradeSpec(
            exposure = 0.5f,
            contrast = 15f,
            saturation = 115f,
        )
        val lut = EmreFilmColorPipeline.bakeGradeToLut3D(
            grade = grade,
            customLut = null,
            title = "Warm Grade",
            size = 9,
        )
        assertEquals(9, lut.size)
        assertEquals(9 * 9 * 9 * 3, lut.data.size)

        val cubeText = lut.toCubeString()
        assertTrue(cubeText.contains("TITLE \"Warm Grade\""))
        assertTrue(cubeText.contains("LUT_3D_SIZE 9"))

        val reparsed = EmreFilmColorPipeline.parseCube(cubeText)
        assertNotNull(reparsed?.cube)
        assertEquals(9, reparsed!!.cube!!.size)
    }

    @Test
    fun formatLufsReadout_andPeakDbfs_handleFiniteAndSilentValues() {
        assertEquals("-14.2 LUFS", EmreFilmAudioDsp.formatLufsReadout(-14.23))
        assertEquals("Silent", EmreFilmAudioDsp.formatLufsReadout(Double.NEGATIVE_INFINITY))
        assertEquals("Silent", EmreFilmAudioDsp.formatLufsReadout(-80.0))

        assertEquals("-1.5 dBFS", EmreFilmAudioDsp.formatPeakDbfs(-1.51))
        assertEquals("-∞ dBFS", EmreFilmAudioDsp.formatPeakDbfs(Double.NEGATIVE_INFINITY))
    }
}
