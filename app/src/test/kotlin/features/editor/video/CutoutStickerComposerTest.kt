package com.amresalehin.emre.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CutoutStickerComposerTest {

    @Test
    fun computeAlphaBounds_findsTightSubjectBoxAndHandlesEmpty() {
        // 5x4 grid with opaque subject at x in 1..3, y in 1..2
        val alphas = IntArray(5 * 4) { 0 }
        alphas[1 * 5 + 1] = 255
        alphas[2 * 5 + 3] = 200
        alphas[0 * 5 + 0] = 10 // below default threshold 24

        val bounds = CutoutStickerComposer.computeAlphaBounds(alphas, width = 5, height = 4)
        assertEquals(StickerBounds(left = 1, top = 1, right = 3, bottom = 2), bounds)
        assertEquals(3, bounds?.width)
        assertEquals(2, bounds?.height)

        assertNull(CutoutStickerComposer.computeAlphaBounds(IntArray(20) { 0 }, width = 5, height = 4))
    }

    @Test
    fun computeSquareStickerLayout_centersTallAndWideSubjectsIn512Canvas() {
        val wide = CutoutStickerComposer.computeSquareStickerLayout(
            contentWidth = 400,
            contentHeight = 200,
            canvasSizePx = 512,
            paddingFraction = 0.10f
        )
        // pad = 51 -> avail = 410 -> scale = 410/400 = 1.025 -> drawW=410, drawH=205
        assertEquals(410, wide.width)
        assertEquals(205, wide.height)
        assertEquals((512 - 410) / 2, wide.left)
        assertEquals((512 - 205) / 2, wide.top)

        val tall = CutoutStickerComposer.computeSquareStickerLayout(
            contentWidth = 200,
            contentHeight = 400,
            canvasSizePx = 512,
            paddingFraction = 0.10f
        )
        assertEquals(205, tall.width)
        assertEquals(410, tall.height)
    }

    @Test
    fun suggestedStickerFileName_sanitizesBaseAndAppendsExtension() {
        assertEquals(
            "IMG_2026_sticker_123.png",
            CutoutStickerComposer.suggestedStickerFileName("IMG 2026.jpg", StickerExportFormat.PNG, "123")
        )
        assertEquals(
            "clip_01_sticker_123.webp",
            CutoutStickerComposer.suggestedStickerFileName("clip_01.mp4", StickerExportFormat.WEBP, "123")
        )
        assertEquals(
            "EmreSticker_sticker_123.webp",
            CutoutStickerComposer.suggestedStickerFileName("   ", StickerExportFormat.WEBP, "123")
        )
    }
}
