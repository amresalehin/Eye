package com.amresalehin.emregallery.ui

import com.amresalehin.emregallery.pkm.GraphNodeKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VisualGraphMonochromeTest {

    private fun assertAchromatic(argb: Int, label: String) {
        val alpha = (argb ushr 24) and 0xFF
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF
        assertEquals("$label must be fully opaque", 0xFF, alpha)
        assertEquals("$label R must equal G (strictly monochrome)", r, g)
        assertEquals("$label G must equal B (strictly monochrome)", g, b)
    }

    @Test
    fun clusterPalettesAreStrictlyMonochrome() {
        VISUAL_CLUSTER_PALETTE_DARK.forEachIndexed { index, argb ->
            assertAchromatic(argb, "VISUAL_CLUSTER_PALETTE_DARK[$index]")
            val luma = argb and 0xFF
            assertTrue("Dark cluster shade $index should stay legible on #101010", luma >= 0x80)
        }
        VISUAL_CLUSTER_PALETTE_LIGHT.forEachIndexed { index, argb ->
            assertAchromatic(argb, "VISUAL_CLUSTER_PALETTE_LIGHT[$index]")
            val luma = argb and 0xFF
            assertTrue("Light cluster shade $index should stay legible on #FFFFFF", luma <= 0x80)
        }
    }

    @Test
    fun kindPaletteIsStrictlyMonochromeInDarkAndLightThemes() {
        GraphNodeKind.entries.forEach { kind ->
            val dark = visualKindColorArgb(kind, isDark = true)
            assertAchromatic(dark, "Dark kind $kind")
            assertTrue("Dark kind $kind should contrast against #101010", (dark and 0xFF) >= 0x80)

            val light = visualKindColorArgb(kind, isDark = false)
            assertAchromatic(light, "Light kind $kind")
            assertTrue("Light kind $kind should contrast against #FFFFFF", (light and 0xFF) <= 0x80)
        }
    }
}
