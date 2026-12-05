package com.amresalehin.emregallery.ocr.vlm

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.amresalehin.emregallery.ocr.OcrLanguageResult
import com.amresalehin.emregallery.ocr.OcrResultStatus
import com.amresalehin.emregallery.ocr.TesseractOcr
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
class DeepReadOcrTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        TesseractOcr.clearCachedResults(context)
        DeepReadModel.entries.forEach { DeepReadModelManager.deleteModel(context, it) }
    }

    @Test
    fun resolvesModelsAndPersistsSelection() {
        assertEquals(DeepReadModel.GLM_OCR_0_9B, DeepReadModel.fromId(null))
        assertEquals(DeepReadModel.PADDLE_OCR_VL_1_6, DeepReadModel.fromId("paddleocr_vl_1_6_q4_k_m"))

        DeepReadModelManager.setSelectedModel(context, DeepReadModel.PADDLE_OCR_VL_1_6)
        assertEquals(DeepReadModel.PADDLE_OCR_VL_1_6, DeepReadModelManager.getSelectedModel(context))
    }

    @Test
    fun failsGracefullyWhenModelNotDownloaded() {
        val uri = Uri.parse("content://media/external/images/media/deep-read-missing")
        assertFalse(DeepReadModelManager.isModelInstalled(context, DeepReadModel.GLM_OCR_0_9B))

        val result = DeepReadOcrEngine.recognizeDocument(context, uri, DeepReadModel.GLM_OCR_0_9B)
        assertEquals(OcrResultStatus.FAILED, result.status)
        assertEquals(DeepReadOcrEngine.ENGINE_ID, result.engine)
        assertTrue(result.errorMessage.orEmpty().contains("not downloaded", ignoreCase = true))
    }

    @Test
    fun tier2MarkdownResultCoexistsWithTier1ResultsAndIsSearchable() {
        val uri = Uri.parse("content://media/external/images/media/deep-read-coexist")
        val tier1 = OcrLanguageResult(
            languageCode = "latin",
            languageName = "Latin",
            engine = "pp_ocrv5",
            modelId = "mobile_v5",
            status = OcrResultStatus.SUCCESS,
            text = "Receipt subtotal 120"
        )
        val tier2 = OcrLanguageResult(
            languageCode = DeepReadOcrEngine.LANGUAGE_CODE,
            languageName = "Deep Read (GLM-OCR 0.9B)",
            engine = DeepReadOcrEngine.ENGINE_ID,
            modelId = DeepReadModel.GLM_OCR_0_9B.id,
            status = OcrResultStatus.SUCCESS,
            text = "| Item | Price |\n| --- | --- |\n| Darjeeling Tea | ₹120 |"
        )

        TesseractOcr.saveCachedResults(context, uri, listOf(tier1, tier2))

        val stored = TesseractOcr.readCachedResults(context, uri)
        assertEquals(2, stored.size)
        assertTrue(stored.any { it.engine == "pp_ocrv5" })
        assertTrue(stored.any { it.engine == DeepReadOcrEngine.ENGINE_ID })
        assertTrue(TesseractOcr.searchCachedResults(context, "Darjeeling").contains(uri.toString()))
    }
}
