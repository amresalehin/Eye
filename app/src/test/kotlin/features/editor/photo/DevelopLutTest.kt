package com.amresalehin.emre.imagestudio.develop

import com.amresalehin.emre.video.cinema.EmreFilmColorPipeline
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DevelopLutTest {

    @After
    fun tearDown() {
        DevelopLutRegistry.clearForTests()
    }

    @Test
    fun developLutSettings_identityAndSectionBypass() {
        val base = EmreDevelopSettings()
        assertTrue(base.isIdentity)
        assertFalse(base.lut.isActive)

        val withLut = base.copy(
            lut = DevelopLutSettings(
                uri = "content://docs/lut/kodak2383.cube",
                name = "Kodak 2383.cube",
                intensity = 80f
            )
        )
        assertTrue(withLut.lut.isActive)
        assertFalse(withLut.isIdentity)

        val zeroIntensity = withLut.copy(lut = withLut.lut.copy(intensity = 0f))
        assertFalse(zeroIntensity.lut.isActive)
        assertTrue(zeroIntensity.isIdentity)

        val bypassed = withLut.withSectionToggled("lut")
        assertFalse(bypassed.sectionEnabled("lut"))
        assertTrue(bypassed.isIdentity)
    }

    @Test
    fun developSettings_jsonRoundTripPreservesLut() {
        val original = EmreDevelopSettings(
            lut = DevelopLutSettings(
                uri = "content://com.android.externalstorage.documents/document/primary%3ALUTs%2FFuji.cube",
                name = "Fuji.cube",
                intensity = 67.5f
            ),
            disabledSections = setOf("lut")
        )

        val json = original.toJsonString()
        val restored = EmreDevelopSettings.fromJsonString(json)

        assertNotNull(restored)
        assertEquals(original.lut.uri, restored!!.lut.uri)
        assertEquals(original.lut.name, restored.lut.name)
        assertEquals(original.lut.intensity, restored.lut.intensity, 0.01f)
        assertFalse(restored.sectionEnabled("lut"))
    }

    @Test
    fun registry_registerResolveAndClear() {
        val lut = EmreFilmColorPipeline.parseLut(IDENTITY_CUBE, "identity.cube")
        assertNotNull(lut)

        val key = "content://docs/lut/identity.cube"
        assertNull(DevelopLutRegistry.resolve(key))
        DevelopLutRegistry.register(key, lut!!)
        assertSame(lut, DevelopLutRegistry.resolve(key))

        DevelopLutRegistry.clearForTests()
        assertNull(DevelopLutRegistry.resolve(key))
    }

    @Test
    fun applyLutToLinearSrgb_identityCubePreservesColor() {
        val lut = EmreFilmColorPipeline.parseLut(IDENTITY_CUBE, "identity.cube")!!
        val out = FloatArray(3)
        val sr = 0.25f
        val sg = 0.50f
        val sb = 0.75f

        EmreDevelopEngine.applyLutToLinearSrgb(sr, sg, sb, lut, 1f, out)

        assertEquals(sr, out[0], 1e-4f)
        assertEquals(sg, out[1], 1e-4f)
        assertEquals(sb, out[2], 1e-4f)
    }

    @Test
    fun applyLutToLinearSrgb_channelSwapCubeRespectsIntensity() {
        val lut = EmreFilmColorPipeline.parseLut(SWAP_RB_CUBE, "swap_rb.cube")!!
        val outZero = FloatArray(3)
        val outHalf = FloatArray(3)
        val outFull = FloatArray(3)

        val sr = EmreColorScience.srgbToLinear(0.8f)
        val sg = EmreColorScience.srgbToLinear(0.4f)
        val sb = EmreColorScience.srgbToLinear(0.2f)

        EmreDevelopEngine.applyLutToLinearSrgb(sr, sg, sb, lut, 0f, outZero)
        assertEquals(sr, outZero[0], 1e-5f)
        assertEquals(sg, outZero[1], 1e-5f)
        assertEquals(sb, outZero[2], 1e-5f)

        EmreDevelopEngine.applyLutToLinearSrgb(sr, sg, sb, lut, 1f, outFull)
        assertEquals(sb, outFull[0], 1e-4f)
        assertEquals(sg, outFull[1], 1e-4f)
        assertEquals(sr, outFull[2], 1e-4f)

        EmreDevelopEngine.applyLutToLinearSrgb(sr, sg, sb, lut, 0.5f, outHalf)
        val expectedMid = EmreColorScience.srgbToLinear(0.5f)
        assertEquals(expectedMid, outHalf[0], 1e-4f)
        assertEquals(sg, outHalf[1], 1e-4f)
        assertEquals(expectedMid, outHalf[2], 1e-4f)
    }

    @Test
    fun applyLutToLinearSrgb_3dlInvertTransformsLinearSrgb() {
        val lut = EmreFilmColorPipeline.parseLut(INVERT_3DL, "invert.3dl")
        assertNotNull(lut)

        val out = FloatArray(3)
        val sr = EmreColorScience.srgbToLinear(0.25f)
        val sg = EmreColorScience.srgbToLinear(0.50f)
        val sb = EmreColorScience.srgbToLinear(0.75f)

        EmreDevelopEngine.applyLutToLinearSrgb(sr, sg, sb, lut!!, 1f, out)

        assertEquals(EmreColorScience.srgbToLinear(0.75f), out[0], 1e-3f)
        assertEquals(EmreColorScience.srgbToLinear(0.50f), out[1], 1e-3f)
        assertEquals(EmreColorScience.srgbToLinear(0.25f), out[2], 1e-3f)
    }

    companion object {
        // 2x2x2 identity .cube (red varies fastest, then green, then blue)
        private val IDENTITY_CUBE = """
            TITLE "Identity"
            LUT_3D_SIZE 2
            0.0 0.0 0.0
            1.0 0.0 0.0
            0.0 1.0 0.0
            1.0 1.0 0.0
            0.0 0.0 1.0
            1.0 0.0 1.0
            0.0 1.0 1.0
            1.0 1.0 1.0
        """.trimIndent()

        // 2x2x2 .cube that swaps Red and Blue channels
        private val SWAP_RB_CUBE = """
            TITLE "Swap RB"
            LUT_3D_SIZE 2
            0.0 0.0 0.0
            0.0 0.0 1.0
            0.0 1.0 0.0
            0.0 1.0 1.0
            1.0 0.0 0.0
            1.0 0.0 1.0
            1.0 1.0 0.0
            1.0 1.0 1.0
        """.trimIndent()

        // 2x2x2 10-bit .3dl inverting RGB (blue varies fastest, then green, then red)
        private val INVERT_3DL = """
            # 2x2x2 invert 3DL
            0 1023
            1023 1023 1023
            1023 1023 0
            1023 0 1023
            1023 0 0
            0 1023 1023
            0 1023 0
            0 0 1023
            0 0 0
        """.trimIndent()
    }
}
