package com.amresalehin.emregallery.ai.ocr.vlm

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.amresalehin.emregallery.ai.ocr.OcrEngine
import com.amresalehin.emregallery.ai.ocr.OcrLanguageResult
import com.amresalehin.emregallery.ai.ocr.OcrResultStore
import com.amresalehin.emregallery.ai.ocr.OcrSearchIndex
import com.amresalehin.emregallery.ai.ocr.OcrResultStatus
import com.amresalehin.emregallery.ai.ocr.TesseractOcr
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.RandomAccessFile

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VlmOcrTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        // Reset the shared OCR stores so this class cannot inherit a stale search DB
        // connection from another Robolectric test class.
        OcrResultStore.resetInstanceForRestore()
        OcrSearchIndex.resetInstanceForRestore()
        context.deleteDatabase("ocr_results.db")
        context.deleteDatabase("ocr_search.db")
        TesseractOcr.clearCachedResults(context)
        LlamaCppBridge.customBackend = null
        VlmOcrModel.entries.forEach { VlmModelManager.deleteModel(context, it) }
    }

    @Test
    fun resolvesModelsAndPersistsSelection() {
        assertEquals(OcrEngine.DEEP_READ_VLM, OcrEngine.fromId("deep_read_vlm"))
        assertEquals(OcrEngine.DEEP_READ_VLM, OcrEngine.fromId("deep_read"))
        assertEquals(VlmOcrModel.GLM_OCR_0_9B, VlmOcrModel.fromId(null))
        assertEquals(VlmOcrModel.LFM2_5_VL_450M, VlmOcrModel.fromId("lfm2_5_vl_450m_q4_0"))
        assertEquals("LFM2.5-VL-450M-Q4_0.gguf", VlmOcrModel.LFM2_5_VL_450M.ggufFileName)
        assertEquals("mmproj-LFM2.5-VL-450m-Q8_0.gguf", VlmOcrModel.LFM2_5_VL_450M.mmprojFileName)
        assertEquals(VlmOcrModel.PADDLE_OCR_VL_1_6, VlmOcrModel.fromId("paddleocr_vl_1_6_q4_k_m"))

        assertEquals("GLM-OCR-Q8_0.gguf", VlmOcrModel.GLM_OCR_0_9B.ggufFileName)
        assertEquals("mmproj-GLM-OCR-Q8_0.gguf", VlmOcrModel.GLM_OCR_0_9B.mmprojFileName)
        assertEquals("Text Recognition:", VlmOcrModel.GLM_OCR_0_9B.defaultPrompt)

        assertEquals("PaddleOCR-VL-1.6-GGUF.gguf", VlmOcrModel.PADDLE_OCR_VL_1_6.ggufFileName)
        assertEquals("PaddleOCR-VL-1.6-GGUF-mmproj.gguf", VlmOcrModel.PADDLE_OCR_VL_1_6.mmprojFileName)
        assertEquals("https://huggingface.co/PaddlePaddle/PaddleOCR-VL-1.6-GGUF/resolve/main", VlmOcrModel.PADDLE_OCR_VL_1_6.defaultBaseUrl)
        assertEquals("OCR:", VlmOcrModel.PADDLE_OCR_VL_1_6.defaultPrompt)

        VlmModelManager.setSelectedModel(context, VlmOcrModel.PADDLE_OCR_VL_1_6)
        assertEquals(VlmOcrModel.PADDLE_OCR_VL_1_6, VlmModelManager.getSelectedModel(context))

        // General VLMs are excluded from Deep Read OCR and fall back to GLM-OCR.
        assertEquals(listOf(VlmOcrModel.GLM_OCR_0_9B, VlmOcrModel.PADDLE_OCR_VL_1_6), VlmOcrModel.OCR_ONLY_MODELS)
        VlmModelManager.setSelectedModel(context, VlmOcrModel.LFM2_5_VL_450M)
        assertEquals(VlmOcrModel.GLM_OCR_0_9B, VlmModelManager.getSelectedModel(context))
    }

    @Test
    fun rejectsGeneralVisionLlmsInDeepReadOcrEngine() {
        val uri = Uri.parse("content://media/external/images/media/deep-read-general-llm")
        val result = VlmOcrEngine.recognizeDocument(context, uri, VlmOcrModel.LFM2_5_VL_450M)
        assertEquals(OcrResultStatus.FAILED, result.status)
        assertTrue(result.errorMessage.orEmpty().contains("AI OCR", ignoreCase = true))
    }

    @Test
    fun validatesGgufMagicHeaderBeforeMarkingInstalled() {
        val model = VlmOcrModel.GLM_OCR_0_9B
        val dir = VlmModelManager.getModelDir(context, model)
        dir.mkdirs()

        val gguf = VlmModelManager.ggufFile(context, model)
        val mmproj = VlmModelManager.mmprojFile(context, model)

        // Write invalid (non-GGUF) 1.1 MB files first.
        writeDummyFile(gguf, "HTML", 1_100_000L)
        writeDummyFile(mmproj, "HTML", 1_100_000L)
        assertFalse(VlmModelManager.isModelInstalled(context, model))

        // Write valid GGUF magic headers.
        writeDummyFile(gguf, "GGUF", 1_100_000L)
        writeDummyFile(mmproj, "GGUF", 1_100_000L)
        assertTrue(VlmModelManager.isModelInstalled(context, model))
    }

    @Test
    fun failsGracefullyWhenModelNotDownloaded() {
        val uri = Uri.parse("content://media/external/images/media/deep-read-missing")
        assertFalse(VlmModelManager.isModelInstalled(context, VlmOcrModel.GLM_OCR_0_9B))

        val result = VlmOcrEngine.recognizeDocument(context, uri, VlmOcrModel.GLM_OCR_0_9B)
        assertEquals(OcrResultStatus.FAILED, result.status)
        assertEquals(VlmOcrEngine.ENGINE_ID, result.engine)
        assertTrue(result.errorMessage.orEmpty().contains("not downloaded", ignoreCase = true))
    }

    @Test
    fun recognizesDocumentUsingModelNativePromptWhenBackendIsAvailable() {
        val model = VlmOcrModel.PADDLE_OCR_VL_1_6
        val dir = VlmModelManager.getModelDir(context, model)
        dir.mkdirs()
        writeDummyFile(VlmModelManager.ggufFile(context, model), "GGUF", 1_100_000L)
        writeDummyFile(VlmModelManager.mmprojFile(context, model), "GGUF", 1_100_000L)

        val imageFile = File(context.cacheDir, "deep_read_unit_test.png")
        val bmp = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        imageFile.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()

        var capturedPrompt = ""
        val fakeBackend = object : VlmOcrBackend {
            override fun isAvailable(): Boolean = true
            override fun extractDocument(
                modelPath: String,
                mmprojPath: String,
                imagePath: String,
                prompt: String,
                maxTokens: Int,
                threads: Int
            ): String {
                capturedPrompt = prompt
                return "# Verified Markdown"
            }
        }

        val result = VlmOcrEngine.recognizeDocument(
            context = context,
            uri = Uri.fromFile(imageFile),
            model = model,
            backend = fakeBackend
        )
        imageFile.delete()

        assertEquals(OcrResultStatus.SUCCESS, result.status)
        assertEquals("# Verified Markdown", result.text)
        assertEquals("OCR:", capturedPrompt)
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
            languageCode = VlmOcrEngine.LANGUAGE_CODE,
            languageName = "Deep Read (GLM-OCR 0.9B)",
            engine = VlmOcrEngine.ENGINE_ID,
            modelId = VlmOcrModel.GLM_OCR_0_9B.id,
            status = OcrResultStatus.SUCCESS,
            text = "| Item | Price |\n| --- | --- |\n| Darjeeling Tea | ₹120 |"
        )

        TesseractOcr.saveCachedResults(context, uri, listOf(tier1, tier2))

        val stored = TesseractOcr.readCachedResults(context, uri)
        assertEquals(2, stored.size)
        assertTrue(stored.any { it.engine == "pp_ocrv5" })
        assertTrue(stored.any { it.engine == VlmOcrEngine.ENGINE_ID })
        assertTrue(TesseractOcr.searchCachedResults(context, "Darjeeling").contains(uri.toString()))
    }

    @Test
    fun recognizeDocumentUsesCustomOcrPromptWhenConfigured() {
        val model = VlmOcrModel.PADDLE_OCR_VL_1_6
        val dir = VlmModelManager.getModelDir(context, model).apply { mkdirs() }
        writeDummyFile(File(dir, model.ggufFileName), "GGUF", 12 * 1024 * 1024L)
        writeDummyFile(File(dir, model.mmprojFileName), "GGUF", 12 * 1024 * 1024L)

        val imageFile = File(context.cacheDir, "deep_read_custom_prompt_test.png")
        val bmp = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        imageFile.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()

        var capturedPrompt = ""
        val fakeBackend = object : VlmOcrBackend {
            override fun isAvailable(): Boolean = true
            override fun extractDocument(
                modelPath: String,
                mmprojPath: String,
                imagePath: String,
                prompt: String,
                maxTokens: Int,
                threads: Int
            ): String {
                capturedPrompt = prompt
                return "Custom prompt output"
            }
        }

        try {
            VlmModelManager.setCustomOcrPrompt(context, "Extract table as Markdown:")
            val result = VlmOcrEngine.recognizeDocument(
                context = context,
                uri = Uri.fromFile(imageFile),
                model = model,
                backend = fakeBackend
            )
            assertEquals(OcrResultStatus.SUCCESS, result.status)
            assertEquals("Extract table as Markdown:", capturedPrompt)
        } finally {
            VlmModelManager.setCustomOcrPrompt(context, "")
            imageFile.delete()
        }
    }

    private fun writeDummyFile(file: File, magic: String, sizeBytes: Long) {
        RandomAccessFile(file, "rw").use { raf ->
            raf.setLength(sizeBytes)
            raf.seek(0L)
            raf.write(magic.toByteArray(Charsets.US_ASCII))
        }
    }
}
