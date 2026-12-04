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


    @Test
    fun rerunningOneOcrPartitionPreservesOtherEnginesModelsAndLanguages() {
        TesseractOcr.saveCachedResults(context, uri, listOf(
            OcrLanguageResult("ben", "Bengali", "tesseract", OcrResultStatus.SUCCESS, "প্রথম বাংলা ফলাফল", modelId = "fast"),
            OcrLanguageResult("eng", "English", "tesseract", OcrResultStatus.SUCCESS, "Fast English receipt", modelId = "fast"),
            OcrLanguageResult("ben", "Bengali", "tesseract", OcrResultStatus.SUCCESS, "Best Bengali result", modelId = "best"),
            OcrLanguageResult("latin", "Latin", "google_mlkit", OcrResultStatus.SUCCESS, "ML Kit Latin result", modelId = "default")
        ))

        // A later run for the same engine/model/language replaces only that exact record.
        TesseractOcr.saveCachedResults(context, uri, listOf(
            OcrLanguageResult("ben", "Bengali", "tesseract", OcrResultStatus.SUCCESS, "দ্বিতীয় বাংলা ফলাফল", modelId = "fast")
        ))

        val afterRerun = TesseractOcr.readCachedResults(context, uri)
        assertEquals(4, afterRerun.size)
        assertEquals(
            "দ্বিতীয় বাংলা ফলাফল",
            afterRerun.single { it.engine == "tesseract" && it.modelId == "fast" && it.languageCode == "ben" }.text
        )
        assertEquals(
            "Best Bengali result",
            afterRerun.single { it.engine == "tesseract" && it.modelId == "best" && it.languageCode == "ben" }.text
        )
        assertEquals(
            "ML Kit Latin result",
            afterRerun.single { it.engine == "google_mlkit" && it.languageCode == "latin" }.text
        )

        // Reindexing one selected partition must not clear the other model or engine.
        val deleted = TesseractOcr.clearCachedResultsForSelection(
            context = context,
            mediaUris = listOf(uri.toString()),
            engine = "tesseract",
            modelId = "fast",
            languageCodes = listOf("ben", "eng")
        )
        assertEquals(2, deleted)

        val afterSelectionClear = TesseractOcr.readCachedResults(context, uri)
        assertEquals(2, afterSelectionClear.size)
        assertTrue(afterSelectionClear.any {
            it.engine == "tesseract" && it.modelId == "best" && it.languageCode == "ben"
        })
        assertTrue(afterSelectionClear.any {
            it.engine == "google_mlkit" && it.languageCode == "latin"
        })
        assertTrue(TesseractOcr.searchCachedResults(context, "Fast English receipt").isEmpty())
        assertTrue(TesseractOcr.searchCachedResults(context, "Best Bengali").contains(uri.toString()))
    }

}
