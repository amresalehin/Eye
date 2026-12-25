package com.amresalehin.emregallery.intelligence.ocr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    fun catalogueMatchesOfficialPpOcrV5LanguageCodesWithoutCombiningLanguages() {
        val expected = setOf(
            "ch", "en", "fr", "de", "japan", "korean", "chinese_cht", "af", "it", "es",
            "bs", "pt", "cs", "cy", "da", "et", "ga", "hr", "uz", "ru", "uk", "el", "ku",
            "mt", "ro", "fi", "gl", "rm", "qu", "rs_cyrillic", "mn", "ab", "ady", "kbd",
            "av", "dar", "inh", "ce", "lki", "lez", "tab", "kk", "ky", "tg", "mk", "tt",
            "cv", "ba", "mhr", "mo", "udm", "kv", "os", "bua", "xal", "tyv", "sah", "kaa",
            "ar", "fa", "ug", "ur", "ps", "sd", "bal", "hi", "mr", "ne", "bh", "mai",
            "ang", "bho", "mah", "sck", "new", "gom", "sa", "bgc", "ta", "te", "hu",
            "rs_latin", "id", "oc", "is", "lt", "mi", "ms", "nl", "no", "pl", "sk", "sl",
            "sq", "sv", "sw", "tl", "tr", "la", "az", "lv", "pi", "vi", "eu", "lb", "ca",
            "be", "bg", "th"
        )
        assertEquals(109, PpOcrV5ScriptPack.entries.size)
        assertEquals(expected, PpOcrV5ScriptPack.ALL_CODES)
        assertEquals(expected.size, PpOcrV5ScriptPack.entries.map { it.code }.distinct().size)
        assertEquals(PpOcrV5ScriptPack.DEFAULT_SELECTION, setOf("en"))
    }

    @Test
    fun eachOfficialLanguageMapsToTheModelFamilyDocumentedByPaddleOcr() {
        fun family(code: String) = PpOcrV5ScriptPack.fromCode(code).modelFamily

        assertEquals(PpOcrV5ModelFamily.CHINESE, family("ch"))
        assertEquals(PpOcrV5ModelFamily.CHINESE, family("chinese_cht"))
        assertEquals(PpOcrV5ModelFamily.CHINESE, family("japan"))
        assertEquals(PpOcrV5ModelFamily.ENGLISH, family("en"))
        assertEquals(PpOcrV5ModelFamily.LATIN, family("fr"))
        assertEquals(PpOcrV5ModelFamily.LATIN, family("ku"))
        assertEquals(PpOcrV5ModelFamily.EAST_SLAVIC, family("ru"))
        assertEquals(PpOcrV5ModelFamily.EAST_SLAVIC, family("be"))
        assertEquals(PpOcrV5ModelFamily.EAST_SLAVIC, family("uk"))
        assertEquals(PpOcrV5ModelFamily.CYRILLIC, family("bg"))
        assertEquals(PpOcrV5ModelFamily.ARABIC, family("ar"))
        assertEquals(PpOcrV5ModelFamily.DEVANAGARI, family("hi"))
        assertEquals(PpOcrV5ModelFamily.TAMIL, family("ta"))
        assertEquals(PpOcrV5ModelFamily.TELUGU, family("te"))
        assertEquals(PpOcrV5ModelFamily.THAI, family("th"))
        assertEquals(PpOcrV5ModelFamily.GREEK, family("el"))
        assertEquals(PpOcrV5ModelFamily.KOREAN, family("korean"))
    }

    @Test
    fun selectedLanguageResolutionIsIndependentOrderedAndDeduplicated() {
        val resolved = PpOcrV5ScriptPack.resolveSelection(listOf("te", "hi", "ar", "te"))
        assertEquals(listOf("ar", "hi", "te"), resolved.map { it.code })
        assertEquals("3 languages", PpOcrV5ScriptPack.getDisplayLabel(listOf("te", "hi", "ar")))
        assertEquals("English", PpOcrV5ScriptPack.getDisplayLabel(listOf("en")))
        assertFalse(resolved.any { it.code == "devanagari" || it.code == "arabic" })
    }

    @Test
    fun legacyScriptPackPreferencesExpandToOfficialLanguageSelections() {
        assertEquals(
            setOf("ch", "chinese_cht", "japan", "en"),
            PpOcrV5ScriptPack.normalizeSelection(setOf("latin"))
        )
        assertEquals(
            setOf("hi", "mr", "ne", "bh", "mai", "ang", "bho", "mah", "sck", "new", "gom", "sa", "bgc"),
            PpOcrV5ScriptPack.normalizeSelection(setOf("devanagari"))
        )
        assertEquals(
            setOf("ar", "fa", "ug", "ur", "ps", "sd", "bal"),
            PpOcrV5ScriptPack.normalizeSelection(setOf("arabic"))
        )
        assertEquals(setOf("ta"), PpOcrV5ScriptPack.normalizeSelection(setOf("tamil")))
        assertEquals(setOf("te"), PpOcrV5ScriptPack.normalizeSelection(setOf("telugu")))
        assertEquals(setOf("ru", "be", "uk", "rs_cyrillic", "bg"), PpOcrV5ScriptPack.normalizeSelection(setOf("cyrillic")))
        assertEquals(setOf("korean"), PpOcrV5ScriptPack.normalizeSelection(setOf("korean")))
        assertEquals(setOf("en"), PpOcrV5ScriptPack.normalizeSelection(setOf("unknown")))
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
        for (y in 40..48) for (x in 8..32) probMap[y * w + x] = 0.9f
        for (y in 8..16) for (x in 10..40) probMap[y * w + x] = 0.85f

        val boxes = PpOcrV5Engine.extractBoxesFromProbMap(probMap, mapHeight = h, mapWidth = w)
        assertEquals(2, boxes.size)
        assertTrue(boxes[0].minOf { it.y } < boxes[1].minOf { it.y })
        assertTrue(boxes.flatten().all { it.x in 0f..1f && it.y in 0f..1f })
    }

    @Test
    fun detectorInputSizeAlignsToMultiplesOf32WithinMaxSide() {
        val (w1, h1) = PpOcrV5Engine.computeDetInputSize(2000, 1000)
        assertEquals(0, w1 % 32)
        assertEquals(0, h1 % 32)
        assertTrue(w1 <= 960 && h1 <= 960)
    }

    @Test
    fun sortPolygonsReadingOrderHandlesDenseStaggeredPageWithoutTimSortCrash() {
        // 48 slightly staggered boxes trigger TimSort merge runs (>=32 elements)
        // that previously threw IllegalArgumentException with a non-transitive comparator.
        val polygons = (0 until 48).map { i ->
            val top = 0.02f + (i * 0.018f)
            val left = if (i % 2 == 0) 0.55f else 0.05f
            listOf(
                OcrPoint(left, top),
                OcrPoint(left + 0.35f, top),
                OcrPoint(left + 0.35f, top + 0.045f),
                OcrPoint(left, top + 0.045f)
            )
        }.reversed()

        val sorted = PpOcrV5Engine.sortPolygonsReadingOrder(polygons)
        assertEquals(48, sorted.size)
    }

    @Test
    fun ctcGreedyDecodeAppliesSoftmaxToRawLogitsEvenInsideUnitRange() {
        val dict = listOf("A", "B")
        // Raw logits where max is in [0, 1] (0.5f) and other classes are near 0.4f -> softmax prob ~ 0.355, NOT 0.50!
        val logits = arrayOf(
            floatArrayOf(0.4f, 0.5f, 0.4f),
            floatArrayOf(0.4f, 0.4f, 0.5f)
        )
        val (text, confidence) = PpOcrV5Engine.ctcGreedyDecode(logits, dict)
        assertEquals("AB", text)
        assertTrue("Expected softmax probability (~0.355), got $confidence", confidence in 0.30f..0.42f)
    }
}
