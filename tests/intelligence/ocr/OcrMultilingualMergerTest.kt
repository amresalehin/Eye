package com.amresalehin.emregallery.intelligence.ocr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OcrMultilingualMergerTest {

    private fun rectBox(
        text: String,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        confidence: Float = 0.9f
    ): OcrTextBox = OcrTextBox(
        text = text,
        points = listOf(
            OcrPoint(left, top),
            OcrPoint(right, top),
            OcrPoint(right, bottom),
            OcrPoint(left, bottom)
        ),
        confidence = confidence
    )

    @Test
    fun nativeScriptRecognizersBeatLatinGibberishOnNonLatinLines() {
        val devanagariScore = OcrMultilingualMerger.scriptQualityScore(
            text = "भारत सरकार",
            languageCode = "hi",
            confidence = 0.85f
        )
        val latinGibberishScore = OcrMultilingualMerger.scriptQualityScore(
            text = "m~n || rrk",
            languageCode = "en",
            confidence = 0.88f
        )
        assertTrue(
            "Expected Devanagari ($devanagariScore) > Latin gibberish ($latinGibberishScore)",
            devanagariScore > latinGibberishScore
        )
    }

    @Test
    fun latinSpecialistBeatsNonLatinEmbeddedLatinOnEnglishLine() {
        val englishScore = OcrMultilingualMerger.scriptQualityScore(
            text = "Government of India",
            languageCode = "en",
            confidence = 0.92f
        )
        val devanagariEmbeddedScore = OcrMultilingualMerger.scriptQualityScore(
            text = "Government of India",
            languageCode = "hi",
            confidence = 0.92f
        )
        assertTrue(
            "Expected English ($englishScore) > Devanagari embedded Latin ($devanagariEmbeddedScore)",
            englishScore > devanagariEmbeddedScore
        )
    }

    @Test
    fun japaneseBeatsChineseWhenKanaIsPresent() {
        val jpScore = OcrMultilingualMerger.scriptQualityScore(
            text = "東京の天気は晴れです",
            languageCode = "japan",
            confidence = 0.90f
        )
        val chScore = OcrMultilingualMerger.scriptQualityScore(
            text = "東京の天気は晴れです",
            languageCode = "ch",
            confidence = 0.90f
        )
        assertTrue("Expected Japanese ($jpScore) > Chinese ($chScore)", jpScore > chScore)
    }

    @Test
    fun deduplicateCompetingResultsEliminatesCrossScriptGibberishAndPreservesAllCodes() {
        val latinResult = OcrLanguageResult(
            languageCode = "latin",
            languageName = "Latin",
            engine = "google_mlkit",
            status = OcrResultStatus.SUCCESS,
            text = "Invoice #104\n||~mrrk",
            boxes = listOf(
                rectBox("Invoice #104", 0.10f, 0.10f, 0.60f, 0.18f, 0.95f),
                rectBox("||~mrrk", 0.10f, 0.25f, 0.65f, 0.34f, 0.80f)
            )
        )
        val devanagariResult = OcrLanguageResult(
            languageCode = "devanagari",
            languageName = "Devanagari",
            engine = "google_mlkit",
            status = OcrResultStatus.SUCCESS,
            text = "Invoice #104\nकुल राशि ५००",
            boxes = listOf(
                rectBox("Invoice #104", 0.10f, 0.10f, 0.60f, 0.18f, 0.93f),
                rectBox("कुल राशि ५००", 0.10f, 0.25f, 0.65f, 0.34f, 0.91f)
            )
        )

        val cleaned = OcrMultilingualMerger.deduplicateCompetingResults(listOf(latinResult, devanagariResult))
        assertEquals(2, cleaned.size)
        assertEquals("latin", cleaned[0].languageCode)
        assertEquals("Invoice #104", cleaned[0].text)
        assertEquals(1, cleaned[0].boxes.size)

        assertEquals("devanagari", cleaned[1].languageCode)
        assertEquals("कुल राशि ५००", cleaned[1].text)
        assertEquals(1, cleaned[1].boxes.size)
    }

    @Test
    fun mergeMultilingualResultsFusesBilingualBoxesInReadingOrder() {
        val english = OcrLanguageResult(
            languageCode = "en",
            languageName = "English",
            engine = "pp_ocrv5",
            modelId = "mobile_v5",
            status = OcrResultStatus.SUCCESS,
            text = "Welcome\nTotal: 500",
            boxes = listOf(
                rectBox("Welcome", 0.10f, 0.05f, 0.50f, 0.12f, 0.96f),
                rectBox("Total: 500", 0.10f, 0.40f, 0.50f, 0.48f, 0.95f)
            )
        )
        val hindi = OcrLanguageResult(
            languageCode = "hi",
            languageName = "Hindi",
            engine = "pp_ocrv5",
            modelId = "mobile_v5",
            status = OcrResultStatus.SUCCESS,
            text = "स्वागत है",
            boxes = listOf(
                rectBox("स्वागत है", 0.10f, 0.20f, 0.55f, 0.28f, 0.92f)
            )
        )

        val merged = OcrMultilingualMerger.mergeMultilingualResults(listOf(english, hindi))
        assertNotNull(merged)
        assertEquals("en+hi", merged!!.languageCode)
        assertEquals("English + Hindi", merged.languageName)
        assertEquals("Welcome\nस्वागत है\nTotal: 500", merged.text)
        assertEquals(3, merged.boxes.size)
    }

    @Test
    fun mergeMultilingualBoxesSuppressesFragmentedSubBoxesInsideWinningLine() {
        val arabic = OcrLanguageResult(
            languageCode = "ar",
            languageName = "Arabic",
            engine = "pp_ocrv5",
            status = OcrResultStatus.SUCCESS,
            text = "مرحبا بالعالم",
            boxes = listOf(
                rectBox("مرحبا بالعالم", 0.10f, 0.20f, 0.80f, 0.30f, 0.91f)
            )
        )
        val englishNoise = OcrLanguageResult(
            languageCode = "en",
            languageName = "English",
            engine = "pp_ocrv5",
            status = OcrResultStatus.SUCCESS,
            text = "u~l\n--.",
            boxes = listOf(
                rectBox("u~l", 0.12f, 0.21f, 0.35f, 0.29f, 0.72f),
                rectBox("--.", 0.45f, 0.21f, 0.75f, 0.29f, 0.70f)
            )
        )

        val fused = OcrMultilingualMerger.mergeMultilingualBoxes(listOf(englishNoise, arabic))
        assertEquals(1, fused.size)
        assertEquals("مرحبا بالعالم", fused.single().text)
    }

    @Test
    fun partitionJointBoxesAssignsBengaliAndEnglishLinesWithoutDuplication() {
        val boxes = listOf(
            rectBox("KOLKATA METRO", 0.10f, 0.05f, 0.70f, 0.12f, 0.94f),
            rectBox("কলকাতা মেট্রো", 0.10f, 0.18f, 0.70f, 0.26f, 0.92f),
            rectBox("Total: ৫০০ টাকা", 0.10f, 0.32f, 0.70f, 0.40f, 0.90f)
        )
        val partitioned = OcrMultilingualMerger.partitionJointBoxesByLanguage(
            boxes = boxes,
            languageCodes = listOf("eng", "ben"),
            fullTextFallback = ""
        )
        assertEquals("KOLKATA METRO", partitioned.getValue("eng").first)
        assertEquals(1, partitioned.getValue("eng").second.size)
        assertEquals("কলকাতা মেট্রো\nTotal: ৫০০ টাকা", partitioned.getValue("ben").first)
        assertEquals(2, partitioned.getValue("ben").second.size)
    }

    @Test
    fun mergeMultilingualResultsHandlesEmptyAndSingleInputsGracefully() {
        assertNull(OcrMultilingualMerger.mergeMultilingualResults(emptyList()))

        val single = OcrLanguageResult(
            languageCode = "eng",
            languageName = "English",
            engine = "tesseract",
            status = OcrResultStatus.SUCCESS,
            text = "Only English"
        )
        assertEquals(single, OcrMultilingualMerger.mergeMultilingualResults(listOf(single)))
    }

    @Test
    fun sortBoxesReadingOrderHandlesDenseStaggeredLinesWithoutTimSortFailure() {
        val staggered = (0 until 48).map { i ->
            val top = 0.02f + (i * 0.018f)
            val left = if (i % 2 == 0) 0.55f else 0.05f
            rectBox("Line $i", left, top, left + 0.35f, top + 0.045f, 0.9f)
        }.reversed()

        val sorted = OcrMultilingualMerger.sortBoxesReadingOrder(staggered)
        assertEquals(48, sorted.size)
    }
}
