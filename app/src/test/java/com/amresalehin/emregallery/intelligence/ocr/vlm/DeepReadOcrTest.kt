package com.amresalehin.emregallery.intelligence.ocr.vlm

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.amresalehin.emregallery.intelligence.ocr.OcrEngine
import com.amresalehin.emregallery.intelligence.ocr.OcrLanguageResult
import com.amresalehin.emregallery.intelligence.ocr.OcrResultStore
import com.amresalehin.emregallery.intelligence.ocr.OcrSearchIndex
import com.amresalehin.emregallery.intelligence.ocr.OcrResultStatus
import com.amresalehin.emregallery.intelligence.ocr.TesseractOcr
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
class DeepReadOcrTest {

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
        DeepReadModel.entries.forEach { DeepReadModelManager.deleteModel(context, it) }
    }

    @Test
    fun resolvesModelsAndPersistsSelection() {
        assertEquals(OcrEngine.DEEP_READ_VLM, OcrEngine.fromId("deep_read_vlm"))
        assertEquals(OcrEngine.DEEP_READ_VLM, OcrEngine.fromId("deep_read"))
        assertEquals(DeepReadModel.GLM_OCR_0_9B, DeepReadModel.fromId(null))
        assertEquals(DeepReadModel.LFM2_5_VL_450M, DeepReadModel.fromId("lfm2_5_vl_450m_q4_0"))
        assertEquals("LFM2.5-VL-450M-Q4_0.gguf", DeepReadModel.LFM2_5_VL_450M.ggufFileName)
        assertEquals("mmproj-LFM2.5-VL-450m-Q8_0.gguf", DeepReadModel.LFM2_5_VL_450M.mmprojFileName)
        assertEquals(DeepReadModel.PADDLE_OCR_VL_1_6, DeepReadModel.fromId("paddleocr_vl_1_6_q4_k_m"))

        assertEquals("GLM-OCR-Q8_0.gguf", DeepReadModel.GLM_OCR_0_9B.ggufFileName)
        assertEquals("mmproj-GLM-OCR-Q8_0.gguf", DeepReadModel.GLM_OCR_0_9B.mmprojFileName)
        assertEquals("Text Recognition:", DeepReadModel.GLM_OCR_0_9B.defaultPrompt)

        assertEquals("PaddleOCR-VL-1.6-GGUF.gguf", DeepReadModel.PADDLE_OCR_VL_1_6.ggufFileName)
        assertEquals("PaddleOCR-VL-1.6-GGUF-mmproj.gguf", DeepReadModel.PADDLE_OCR_VL_1_6.mmprojFileName)
        assertEquals("https://huggingface.co/PaddlePaddle/PaddleOCR-VL-1.6-GGUF/resolve/main", DeepReadModel.PADDLE_OCR_VL_1_6.defaultBaseUrl)
        assertEquals("OCR:", DeepReadModel.PADDLE_OCR_VL_1_6.defaultPrompt)

        DeepReadModelManager.setSelectedModel(context, DeepReadModel.PADDLE_OCR_VL_1_6)
        assertEquals(DeepReadModel.PADDLE_OCR_VL_1_6, DeepReadModelManager.getSelectedModel(context))

        // General VLMs are excluded from Deep Read OCR and fall back to GLM-OCR.
        assertEquals(listOf(DeepReadModel.GLM_OCR_0_9B, DeepReadModel.PADDLE_OCR_VL_1_6), DeepReadModel.OCR_ONLY_MODELS)
        DeepReadModelManager.setSelectedModel(context, DeepReadModel.LFM2_5_VL_450M)
        assertEquals(DeepReadModel.GLM_OCR_0_9B, DeepReadModelManager.getSelectedModel(context))
    }

    @Test
    fun rejectsGeneralVisionLlmsInDeepReadOcrEngine() {
        val uri = Uri.parse("content://media/external/images/media/deep-read-general-llm")
        val result = DeepReadOcrEngine.recognizeDocument(context, uri, DeepReadModel.LFM2_5_VL_450M)
        assertEquals(OcrResultStatus.FAILED, result.status)
        assertTrue(result.errorMessage.orEmpty().contains("AI OCR", ignoreCase = true))
    }

    @Test
    fun validatesGgufMagicHeaderBeforeMarkingInstalled() {
        val model = DeepReadModel.GLM_OCR_0_9B
        val dir = DeepReadModelManager.getModelDir(context, model)
        dir.mkdirs()

        val gguf = DeepReadModelManager.ggufFile(context, model)
        val mmproj = DeepReadModelManager.mmprojFile(context, model)

        // Write invalid (non-GGUF) 1.1 MB files first.
        writeDummyFile(gguf, "HTML", 1_100_000L)
        writeDummyFile(mmproj, "HTML", 1_100_000L)
        assertFalse(DeepReadModelManager.isModelInstalled(context, model))

        // Write valid GGUF magic headers.
        writeDummyFile(gguf, "GGUF", 1_100_000L)
        writeDummyFile(mmproj, "GGUF", 1_100_000L)
        assertTrue(DeepReadModelManager.isModelInstalled(context, model))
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
    fun recognizesDocumentUsingModelNativePromptWhenBackendIsAvailable() {
        val model = DeepReadModel.PADDLE_OCR_VL_1_6
        val dir = DeepReadModelManager.getModelDir(context, model)
        dir.mkdirs()
        writeDummyFile(DeepReadModelManager.ggufFile(context, model), "GGUF", 1_100_000L)
        writeDummyFile(DeepReadModelManager.mmprojFile(context, model), "GGUF", 1_100_000L)

        val imageFile = File(context.cacheDir, "deep_read_unit_test.png")
        val bmp = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        imageFile.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()

        var capturedPrompt = ""
        val fakeBackend = object : DeepReadBackend {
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

        val result = DeepReadOcrEngine.recognizeDocument(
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

    @Test
    fun recognizeDocumentUsesCustomOcrPromptWhenConfigured() {
        val model = DeepReadModel.PADDLE_OCR_VL_1_6
        val dir = DeepReadModelManager.getModelDir(context, model).apply { mkdirs() }
        writeDummyFile(File(dir, model.ggufFileName), "GGUF", 12 * 1024 * 1024L)
        writeDummyFile(File(dir, model.mmprojFileName), "GGUF", 12 * 1024 * 1024L)

        val imageFile = File(context.cacheDir, "deep_read_custom_prompt_test.png")
        val bmp = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        imageFile.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()

        var capturedPrompt = ""
        val fakeBackend = object : DeepReadBackend {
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
            DeepReadModelManager.setCustomOcrPrompt(context, "Extract table as Markdown:")
            val result = DeepReadOcrEngine.recognizeDocument(
                context = context,
                uri = Uri.fromFile(imageFile),
                model = model,
                backend = fakeBackend
            )
            assertEquals(OcrResultStatus.SUCCESS, result.status)
            assertEquals("Extract table as Markdown:", capturedPrompt)
        } finally {
            DeepReadModelManager.setCustomOcrPrompt(context, "")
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
