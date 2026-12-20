package com.amresalehin.emregallery

import com.amresalehin.emregallery.ocr.MlKitLanguage
import com.amresalehin.emregallery.ocr.OcrEngine
import com.amresalehin.emregallery.ocr.OcrLanguageResult
import com.amresalehin.emregallery.ocr.OcrPoint
import com.amresalehin.emregallery.ocr.OcrResultStatus
import com.amresalehin.emregallery.ocr.OcrTextBox
import com.amresalehin.emregallery.ocr.OcrTextBoxCodec
import com.amresalehin.emregallery.ocr.TesseractOcr
import com.amresalehin.emregallery.ui.OcrState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OcrEngineTest {

    @Test
    fun testOcrEngineDefaultsAndFromId() {
        assertEquals(OcrEngine.TESSERACT, OcrEngine.fromId("tesseract"))
        assertEquals(OcrEngine.TESSERACT, OcrEngine.fromId("TESSERACT"))
        assertEquals(OcrEngine.GOOGLE_ML_KIT, OcrEngine.fromId("google_mlkit"))
        assertEquals(OcrEngine.GOOGLE_ML_KIT, OcrEngine.fromId("GOOGLE_MLKIT"))
        // Unknown defaults to Tesseract
        assertEquals(OcrEngine.TESSERACT, OcrEngine.fromId("unknown_engine"))
        assertEquals(OcrEngine.TESSERACT, OcrEngine.fromId(null))
    }

    @Test
    fun testOcrStateEngineField() {
        val defaultState = OcrState()
        assertEquals("tesseract", defaultState.engine)
        assertEquals(setOf("latin"), defaultState.mlKitLanguages)

        val mlKitState = defaultState.copy(
            engine = "google_mlkit",
            mlKitLanguages = setOf("latin", "japanese", "chinese")
        )
        assertEquals("google_mlkit", mlKitState.engine)
        assertTrue(mlKitState.engine.equals("google_mlkit", ignoreCase = true))
        assertEquals(3, mlKitState.mlKitLanguages.size)
        assertTrue(mlKitState.mlKitLanguages.contains("japanese"))
    }

    @Test
    fun testEngineProperties() {
        assertEquals("Google ML Kit", OcrEngine.GOOGLE_ML_KIT.title)
        assertEquals("ML Kit", OcrEngine.GOOGLE_ML_KIT.shortName)
        assertTrue(OcrEngine.GOOGLE_ML_KIT.description.contains("on-device", ignoreCase = true))
        assertTrue(OcrEngine.GOOGLE_ML_KIT.description.contains("multi-language", ignoreCase = true))

        assertEquals("Tesseract", OcrEngine.TESSERACT.title)
        assertEquals("Tesseract", OcrEngine.TESSERACT.shortName)
    }

    @Test
    fun testMlKitLanguageScripts() {
        assertEquals(5, MlKitLanguage.entries.size)
        assertTrue(MlKitLanguage.ALL_CODES.containsAll(listOf("latin", "chinese", "devanagari", "japanese", "korean")))

        assertEquals(MlKitLanguage.LATIN, MlKitLanguage.fromCode("latin"))
        assertEquals(MlKitLanguage.CHINESE, MlKitLanguage.fromCode("CHINESE"))
        assertEquals(MlKitLanguage.DEVANAGARI, MlKitLanguage.fromCode("devanagari"))
        assertEquals(MlKitLanguage.JAPANESE, MlKitLanguage.fromCode("Japanese"))
        assertEquals(MlKitLanguage.KOREAN, MlKitLanguage.fromCode("korean"))
        assertEquals(MlKitLanguage.LATIN, MlKitLanguage.fromCode("invalid_code"))
    }

    @Test
    fun testMlKitLanguageSelectionAndLabels() {
        val defaultResolved = MlKitLanguage.resolveSelection(null)
        assertEquals(1, defaultResolved.size)
        assertEquals(MlKitLanguage.LATIN, defaultResolved.first())

        val multiResolved = MlKitLanguage.resolveSelection(listOf("japanese", "chinese"))
        assertEquals(2, multiResolved.size)
        assertTrue(multiResolved.contains(MlKitLanguage.JAPANESE))
        assertTrue(multiResolved.contains(MlKitLanguage.CHINESE))

        assertEquals("Latin", MlKitLanguage.getDisplayLabel(listOf("latin")))
        assertEquals("Japanese (+1)", MlKitLanguage.getDisplayLabel(listOf("japanese", "korean")))
        assertEquals("All Scripts (5)", MlKitLanguage.getDisplayLabel(MlKitLanguage.ALL_CODES))
    }

    @Test
    fun testOcrResultsKeepLanguageAndEngineIdentitySeparate() {
        val latin = OcrLanguageResult(
            languageCode = "latin",
            languageName = "Latin",
            engine = "google_mlkit",
            status = OcrResultStatus.SUCCESS,
            text = "Coffee Shop"
        )
        val english = OcrLanguageResult(
            languageCode = "eng",
            languageName = "English",
            engine = "tesseract",
            status = OcrResultStatus.SUCCESS,
            text = "Coffee Shop",
            modelId = "fast"
        )
        val bengali = OcrLanguageResult(
            languageCode = "ben",
            languageName = "Bengali",
            engine = "tesseract",
            status = OcrResultStatus.EMPTY,
            modelId = "fast"
        )

        assertTrue(latin.id != english.id)
        assertTrue(english.id != bengali.id)
        assertTrue(latin.hasText)
        assertFalse(latin.hasBoxes)
        assertFalse(bengali.hasText)
        assertEquals(OcrResultStatus.EMPTY, bengali.status)
    }

    @Test
    fun testOcrTextBoxValidityAndEmptyCodecBehavior() {
        val validBox = OcrTextBox(
            text = "Invoice #42",
            points = listOf(
                OcrPoint(0.05f, 0.10f),
                OcrPoint(0.45f, 0.10f),
                OcrPoint(0.45f, 0.16f),
                OcrPoint(0.05f, 0.16f)
            ),
            confidence = 0.92f
        )
        val invalidBox = OcrTextBox(
            text = "Too few points",
            points = listOf(OcrPoint(0f, 0f), OcrPoint(1f, 1f))
        )
        assertTrue(validBox.isValid)
        assertFalse(invalidBox.isValid)
        assertNull(OcrTextBoxCodec.encode(emptyList()))
        assertNull(OcrTextBoxCodec.encode(listOf(invalidBox)))
        assertTrue(OcrTextBoxCodec.decode(null).isEmpty())
        assertTrue(OcrTextBoxCodec.decode("").isEmpty())
        assertTrue(OcrTextBoxCodec.decode("not-valid-json").isEmpty())

        val resultWithBoxes = OcrLanguageResult(
            languageCode = "latin",
            languageName = "Latin",
            engine = "google_mlkit",
            status = OcrResultStatus.SUCCESS,
            text = "Invoice #42",
            boxes = listOf(validBox)
        )
        assertTrue(resultWithBoxes.hasBoxes)
    }

    @Test
    fun testTesseractSupportedLanguages() {
        val supported = TesseractOcr.supportedLanguages
        assertEquals(35, supported.size)
        assertTrue(supported.containsKey("English"))
        assertTrue(supported.containsKey("Spanish"))
        assertTrue(supported.containsKey("French"))
        assertTrue(supported.containsKey("German"))
        assertTrue(supported.containsKey("Hindi"))
        assertTrue(supported.containsKey("Bengali"))
        assertTrue(supported.containsKey("Arabic"))
        assertTrue(supported.containsKey("Urdu"))
        assertTrue(supported.containsKey("Portuguese"))
        assertTrue(supported.containsKey("Russian"))
        assertTrue(supported.containsKey("Chinese (Simplified)"))
        assertTrue(supported.containsKey("Japanese"))
        assertTrue(supported.containsKey("Assamese"))
        assertTrue(supported.containsKey("Gujarati"))
        assertTrue(supported.containsKey("Punjabi (Gurmukhi)"))
        assertTrue(supported.containsKey("Odia"))
        assertTrue(supported.containsKey("Tamil"))
        assertTrue(supported.containsKey("Telugu"))
        assertTrue(supported.containsKey("Kannada"))
        assertTrue(supported.containsKey("Malayalam"))
        assertTrue(supported.containsKey("Marathi"))
        assertTrue(supported.containsKey("Nepali"))
        assertTrue(supported.containsKey("Sanskrit"))
        assertTrue(supported.containsKey("Sinhala"))
        assertTrue(supported.containsKey("Italian"))
        assertTrue(supported.containsKey("Dutch"))
        assertTrue(supported.containsKey("Turkish"))
        assertTrue(supported.containsKey("Polish"))
        assertTrue(supported.containsKey("Indonesian"))
        assertTrue(supported.containsKey("Malay"))
        assertTrue(supported.containsKey("Vietnamese"))
        assertTrue(supported.containsKey("Greek"))
        assertTrue(supported.containsKey("Hebrew"))
        assertTrue(supported.containsKey("Thai"))
        assertTrue(supported.containsKey("Khmer"))

        // Ensure language codes map properly
        assertEquals("eng", supported["English"])
        assertEquals("spa", supported["Spanish"])
        assertEquals("fra", supported["French"])
        assertEquals("deu", supported["German"])
    }

    @Test
    fun testOcrTextBoxRejectsDegeneratePolygonsAndNullJsonText() {
        val collinear = OcrTextBox(
            text = "Zero area",
            points = listOf(OcrPoint(0.1f, 0.1f), OcrPoint(0.5f, 0.1f), OcrPoint(0.9f, 0.1f))
        )
        assertFalse(collinear.isValid)
        assertNull(OcrTextBoxCodec.encode(listOf(collinear)))

        val nanBox = OcrTextBox(
            text = "Valid",
            points = listOf(OcrPoint(0f, 0f), OcrPoint(0.5f, 0f), OcrPoint(0.5f, 0.5f), OcrPoint(0f, 0.5f)),
            confidence = Float.NaN
        )
        val encoded = OcrTextBoxCodec.encode(listOf(nanBox))
        val decoded = OcrTextBoxCodec.decode(encoded)
        assertEquals(1, decoded.size)
        assertEquals(0f, decoded.first().confidence, 0.001f)

        val nullTextJson = """[{"t":null,"c":0.9,"p":[[0.1,0.1],[0.5,0.1],[0.5,0.5],[0.1,0.5]]}]"""
        assertTrue(OcrTextBoxCodec.decode(nullTextJson).isEmpty())

        // Verify escaped quotes, backslashes, newlines, and Unicode round-trip cleanly on JVM
        val specialBox = OcrTextBox(
            text = "Line 1 \"quoted\"\nPath\\dir\t— বাংলা",
            points = listOf(OcrPoint(0.1f, 0.2f), OcrPoint(0.8f, 0.2f), OcrPoint(0.8f, 0.6f), OcrPoint(0.1f, 0.6f)),
            confidence = 0.875f
        )
        val roundTripped = OcrTextBoxCodec.decode(OcrTextBoxCodec.encode(listOf(specialBox)))
        assertEquals(1, roundTripped.size)
        assertEquals(specialBox.text, roundTripped.first().text)
        assertEquals(0.875f, roundTripped.first().confidence, 0.001f)
        assertEquals(4, roundTripped.first().points.size)

        // Malformed JSON must fail gracefully without throwing
        assertTrue(OcrTextBoxCodec.decode("{not valid json").isEmpty())
    }
}
