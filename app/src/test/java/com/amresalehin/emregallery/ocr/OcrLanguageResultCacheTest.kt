package com.amresalehin.emregallery.ocr

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OcrLanguageResultCacheTest {
    private lateinit var context: Context
    private val uri = Uri.parse("content://media/external/images/media/ocr-language-test")

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        TesseractOcr.clearCachedResults(context)
        context.deleteDatabase("ocr_search.db")
    }

    @Test
    fun storesLanguageResultsSeparatelyAndTracksSelectionCoverage() {
        TesseractOcr.saveCachedResults(context, uri, listOf(
            OcrLanguageResult("ben", "Bengali", "tesseract", OcrResultStatus.SUCCESS, "বাংলা লেখা", modelId = "fast"),
            OcrLanguageResult("eng", "English", "tesseract", OcrResultStatus.EMPTY, modelId = "fast")
        ))
        val loaded = TesseractOcr.readCachedResults(context, uri)
        assertEquals(2, loaded.size)
        assertEquals("বাংলা লেখা", loaded.first { it.languageCode == "ben" }.text)
        assertEquals(OcrResultStatus.EMPTY, loaded.first { it.languageCode == "eng" }.status)
        assertTrue(TesseractOcr.hasCachedResultsForSelection(context, uri, "tesseract", listOf("ben", "eng"), "fast"))
        assertFalse(TesseractOcr.hasCachedResultsForSelection(context, uri, "tesseract", listOf("ben", "hin"), "fast"))
    }

    @Test
    fun searchIndexesSuccessfulTextAcrossSeparateLanguages() {
        TesseractOcr.saveCachedResults(context, uri, listOf(
            OcrLanguageResult("ben", "Bengali", "tesseract", OcrResultStatus.SUCCESS, "বাংলা নথি", modelId = "fast"),
            OcrLanguageResult("eng", "English", "tesseract", OcrResultStatus.SUCCESS, "Receipt total 500", modelId = "fast")
        ))
        assertTrue(TesseractOcr.searchCachedResults(context, "Receipt").contains(uri.toString()))
        assertTrue(TesseractOcr.searchCachedResults(context, "নথি").contains(uri.toString()))
    }
}
