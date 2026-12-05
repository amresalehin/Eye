package com.amresalehin.emregallery.ocr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PpOcrV5EngineTest {

    @Test
    fun ocrEngineResolvesPpOcrV5AliasesWithoutBreakingDefaults() {
        assertEquals(OcrEngine.PP_OCRV5, OcrEngine.fromId("pp_ocrv5"))
        assertEquals(OcrEngine.PP_OCRV5, OcrEngine.fromId("PPOCRV5"))
        assertEquals(OcrEngine.GOOGLE_ML_KIT, OcrEngine.fromId("google_mlkit"))
        assertEquals(OcrEngine.TESSERACT, OcrEngine.fromId("tesseract"))
        assertEquals(OcrEngine.TESSERACT, OcrEngine.fromId(null))
    }

    @Test
    fun scriptPackResolutionCoversIndicAndGlobalScripts() {
        assertEquals(listOf(PpOcrV5ScriptPack.LATIN_CJK), PpOcrV5ScriptPack.resolveSelection(null))
        assertEquals(listOf(PpOcrV5ScriptPack.LATIN_CJK), PpOcrV5ScriptPack.resolveSelection(listOf("bengali")))
        val resolved = PpOcrV5ScriptPack.resolveSelection(listOf("tamil", "devanagari", "arabic", "tamil"))
        assertEquals(
            listOf(PpOcrV5ScriptPack.TAMIL, PpOcrV5ScriptPack.DEVANAGARI, PpOcrV5ScriptPack.ARABIC),
            resolved
        )
        assertEquals("Tamil (+2)", PpOcrV5ScriptPack.getDisplayLabel(listOf("tamil", "devanagari", "arabic")))
        assertEquals("All Packs (${PpOcrV5ScriptPack.entries.size})", PpOcrV5ScriptPack.getDisplayLabel(PpOcrV5ScriptPack.ALL_CODES))
    }

    @Test
    fun ctcGreedyDecodeSkipsBlanksAndCollapsesDuplicates() {
        val dict = listOf("ক", "ল", "ক", "া", "ত", "A", "B")
        // Sequence: blank(0), A(6), A(6), blank(0), B(7), B(7), blank(0), A(6) -> "ABA"
        fun step(hotIdx: Int, prob: Float = 0.95f): FloatArray =
            FloatArray(dict.size + 1) { idx -> if (idx == hotIdx) prob else 0.01f }

        val timeSteps = arrayOf(
            step(0),
            step(6, 0.90f),
            step(6, 0.92f),
            step(0),
            step(7, 0.80f),
            step(7, 0.85f),
            step(0),
            step(6, 1.00f)
        )
        val (text, confidence) = PpOcrV5Engine.ctcGreedyDecode(timeSteps, dict)
        assertEquals("ABA", text)
        assertEquals(0.90f, confidence, 0.001f)
    }

    @Test
    fun ctcGreedyDecodeSupportsTrailingUseSpaceCharSlot() {
        val dict = listOf("H", "i")
        fun step(hotIdx: Int): FloatArray =
            FloatArray(dict.size + 2) { idx -> if (idx == hotIdx) 0.95f else 0.01f }

        val timeSteps = arrayOf(step(1), step(3), step(2))
        val (text, _) = PpOcrV5Engine.ctcGreedyDecode(timeSteps, dict)
        assertEquals("H i", text)
    }

    @Test
    fun dbNetPostProcessorExtractsNormalizedPolygonsInReadingOrder() {
        val w = 64
        val h = 64
        val probMap = FloatArray(w * h)
        // Bottom line (y = 40..48, x = 8..32)
        for (y in 40..48) {
            for (x in 8..32) {
                probMap[y * w + x] = 0.9f
            }
        }
        // Top line (y = 8..16, x = 10..40)
        for (y in 8..16) {
            for (x in 10..40) {
                probMap[y * w + x] = 0.85f
            }
        }

        val boxes = PpOcrV5Engine.extractBoxesFromProbMap(probMap, mapHeight = h, mapWidth = w)
        assertEquals(2, boxes.size)
        // Top line must come before bottom line
        val firstTopY = boxes[0].minOf { it.y }
        val secondTopY = boxes[1].minOf { it.y }
        assertTrue(firstTopY < secondTopY)
        // All coordinates normalized to [0f, 1f]
        assertTrue(boxes.flatten().all { it.x in 0f..1f && it.y in 0f..1f })
    }

    @Test
    fun detectorInputSizeAlignsToMultiplesOf32WithinMaxSide() {
        val (w1, h1) = PpOcrV5Engine.computeDetInputSize(2000, 1000)
        assertEquals(0, w1 % 32)
        assertEquals(0, h1 % 32)
        assertTrue(w1 <= 960 && h1 <= 960)
    }
}
