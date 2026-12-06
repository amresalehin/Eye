package com.amresalehin.emregallery.ocr.vlm

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.amresalehin.emregallery.ocr.OcrEngine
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
import java.io.File
import java.io.RandomAccessFile

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DeepReadOcrTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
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
    fun releasesNativeRuntimeAfterOnDemandInferenceByDefaultAndOnFailure() {
        val model = DeepReadModel.GLM_OCR_0_9B
        val dir = DeepReadModelManager.getModelDir(context, model)
        dir.mkdirs()
        writeDummyFile(DeepReadModelManager.ggufFile(context, model), "GGUF", 1_100_000L)
        writeDummyFile(DeepReadModelManager.mmprojFile(context, model), "GGUF", 1_100_000L)

        val imageFile = File(context.cacheDir, "deep_read_release_test.png")
        val bmp = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        imageFile.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()

        var releaseCalls = 0
        val backend = object : DeepReadBackend {
            override fun isAvailable(): Boolean = true
            override fun extractDocument(
                modelPath: String,
                mmprojPath: String,
                imagePath: String,
                prompt: String,
                maxTokens: Int,
                threads: Int
            ): String = "Extracted text"

            override fun release() {
                releaseCalls++
            }
        }

        // Default on-demand call must release immediately after inference.
        val okResult = DeepReadOcrEngine.recognizeDocument(
            context = context,
            uri = Uri.fromFile(imageFile),
            model = model,
            backend = backend
        )
        assertEquals(OcrResultStatus.SUCCESS, okResult.status)
        assertEquals(1, releaseCalls)

        // Batch mode (releaseAfterInference = false) keeps the model resident until caller releases.
        val batchResult = DeepReadOcrEngine.recognizeDocument(
            context = context,
            uri = Uri.fromFile(imageFile),
            model = model,
            backend = backend,
            releaseAfterInference = false
        )
        assertEquals(OcrResultStatus.SUCCESS, batchResult.status)
        assertEquals(1, releaseCalls)

        // Failure path still releases when releaseAfterInference = true.
        val failingBackend = object : DeepReadBackend {
            override fun isAvailable(): Boolean = true
            override fun extractDocument(
                modelPath: String,
                mmprojPath: String,
                imagePath: String,
                prompt: String,
                maxTokens: Int,
                threads: Int
            ): String = error("Simulated native crash")

            override fun release() {
                releaseCalls++
            }
        }
        val failedResult = DeepReadOcrEngine.recognizeDocument(
            context = context,
            uri = Uri.fromFile(imageFile),
            model = model,
            backend = failingBackend
        )
        imageFile.delete()
        assertEquals(OcrResultStatus.FAILED, failedResult.status)
        assertEquals(2, releaseCalls)
    }

    private fun writeDummyFile(file: File, magic: String, sizeBytes: Long) {
        RandomAccessFile(file, "rw").use { raf ->
            raf.setLength(sizeBytes)
            raf.seek(0L)
            raf.write(magic.toByteArray(Charsets.US_ASCII))
        }
    }
}
