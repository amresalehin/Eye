package com.amresalehin.emregallery.ocr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.amresalehin.emregallery.ai.AiMetadataStore
import com.amresalehin.emregallery.ai.CloudVisionAnalyzer
import com.amresalehin.emregallery.ai.CustomAiClient
import com.amresalehin.emregallery.ai.HybridVisionRouter
import com.amresalehin.emregallery.ai.LocalGgufVisionAnalyzer
import com.amresalehin.emregallery.ai.VisionExecutionSource
import com.amresalehin.emregallery.data.preferences.AiConfig
import com.amresalehin.emregallery.ocr.vlm.DeepReadBackend
import com.amresalehin.emregallery.ocr.vlm.DeepReadModel
import com.amresalehin.emregallery.ocr.vlm.DeepReadModelManager
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OcrConfidenceEscalationTest {

    private lateinit var context: Context
    private lateinit var aiStore: AiMetadataStore

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        TesseractOcr.clearCachedResults(context)
        aiStore = AiMetadataStore(context)
        aiStore.clearAll()
        DeepReadModel.entries.forEach { DeepReadModelManager.deleteModel(context, it) }
    }

    @After
    fun tearDown() {
        DeepReadModel.entries.forEach { DeepReadModelManager.deleteModel(context, it) }
        aiStore.clearAll()
        aiStore.close()
        TesseractOcr.clearCachedResults(context)
    }

    private fun boxRect(top: Float, bottom: Float, right: Float = 1f): List<OcrPoint> = listOf(
        OcrPoint(0f, top),
        OcrPoint(right, top),
        OcrPoint(right, bottom),
        OcrPoint(0f, bottom)
    )

    @Test
    fun persistsAndReadsAverageConfidenceInOcrResultStore() {
        val uri = Uri.parse("content://media/external/images/media/conf-persist")
        val boxes = listOf(
            OcrTextBox(text = "Line 1", points = boxRect(0f, 0.1f), confidence = 0.60f),
            OcrTextBox(text = "Line 2", points = boxRect(0.2f, 0.3f), confidence = 0.70f)
        )
        val result = OcrLanguageResult(
            languageCode = "latin",
            languageName = "Latin",
            engine = PpOcrV5Engine.ENGINE_ID,
            modelId = PpOcrV5Engine.MODEL_ID,
            status = OcrResultStatus.SUCCESS,
            text = "Line 1\nLine 2",
            boxes = boxes
        )
        assertEquals(0.65f, result.averageConfidence ?: 0f, 0.001f)

        TesseractOcr.saveCachedResults(context, uri, listOf(result))
        val loaded = TesseractOcr.readCachedResults(context, uri)
        assertEquals(1, loaded.size)
        assertEquals(0.65f, loaded.first().averageConfidence ?: 0f, 0.001f)
    }

    @Test
    fun shouldEscalateTriggersOnlyBelow072WithDetectedBoxes() {
        val lowConfidence = OcrLanguageResult(
            languageCode = "latin",
            languageName = "Latin",
            engine = PpOcrV5Engine.ENGINE_ID,
            modelId = PpOcrV5Engine.MODEL_ID,
            status = OcrResultStatus.SUCCESS,
            text = "Messy cursive note",
            boxes = listOf(
                OcrTextBox("Messy", boxRect(0f, 0.1f, 0.5f), confidence = 0.58f),
                OcrTextBox("cursive", boxRect(0.2f, 0.3f, 0.5f), confidence = 0.66f)
            )
        )
        assertTrue(OcrConfidenceEscalator.shouldEscalate(listOf(lowConfidence)))

        val highConfidence = lowConfidence.copy(
            boxes = listOf(
                OcrTextBox("Clean", boxRect(0f, 0.1f, 0.5f), confidence = 0.88f)
            ),
            averageConfidence = 0.88f
        )
        assertFalse(OcrConfidenceEscalator.shouldEscalate(listOf(highConfidence)))

        val noBoxes = lowConfidence.copy(boxes = emptyList(), averageConfidence = null)
        assertFalse(OcrConfidenceEscalator.shouldEscalate(listOf(noBoxes)))
    }

    @Test
    fun maybeEscalateRoutesLowConfidencePhotoToLocalVlmAndPersistsAnalysis() = runBlocking {
        val model = DeepReadModel.QWEN3_VL_2B
        val dir = DeepReadModelManager.getModelDir(context, model)
        dir.mkdirs()
        writeDummyGguf(DeepReadModelManager.ggufFile(context, model))
        writeDummyGguf(DeepReadModelManager.mmprojFile(context, model))

        val imageFile = createTempJpeg(File(context.cacheDir, "handwritten_note.jpg"))
        val uriStr = Uri.fromFile(imageFile).toString()

        val fakeBackend = object : DeepReadBackend {
            override fun isAvailable(): Boolean = true
            override fun extractDocument(
                modelPath: String,
                mmprojPath: String,
                imagePath: String,
                prompt: String,
                maxTokens: Int,
                threads: Int
            ): String = """
                {
                  "description": "Handwritten chemistry study note.",
                  "tags": ["handwriting", "notes", "chemistry"],
                  "category": "note",
                  "detected_languages": ["en"],
                  "extracted_text_markdown": "## Reaction Notes\nH2 + O2 -> H2O"
                }
            """.trimIndent()
        }

        val client = CustomAiClient(OkHttpClient())
        val router = HybridVisionRouter(
            cloudAnalyzer = CloudVisionAnalyzer(client),
            localAnalyzer = LocalGgufVisionAnalyzer(backend = fakeBackend, parserClient = client),
            isOnlineProvider = { false }
        )

        val lowConfidenceOcr = listOf(
            OcrLanguageResult(
                languageCode = "latin",
                languageName = "Latin",
                engine = PpOcrV5Engine.ENGINE_ID,
                modelId = PpOcrV5Engine.MODEL_ID,
                status = OcrResultStatus.SUCCESS,
                text = "React1on N0tes",
                boxes = listOf(
                    OcrTextBox("React1on", boxRect(0f, 0.1f, 0.5f), confidence = 0.54f)
                )
            )
        )

        try {
            val outcomeResult = OcrConfidenceEscalator.maybeEscalate(
                context = context,
                mediaUri = uriStr,
                results = lowConfidenceOcr,
                aiConfig = AiConfig(enabled = true),
                router = router,
                aiStore = aiStore
            )
            assertNotNull(outcomeResult)
            val outcome = outcomeResult!!.getOrThrow()
            assertEquals(VisionExecutionSource.LOCAL_GGUF, outcome.source)
            assertEquals("note", outcome.analysis.category)
            assertNotNull(aiStore.getAnalysis(uriStr))
            assertTrue(aiStore.getAnalysis(uriStr)?.extractedTextMarkdown.orEmpty().contains("Reaction Notes"))

            // Second call should skip because analysis is already completed.
            val skipped = OcrConfidenceEscalator.maybeEscalate(
                context = context,
                mediaUri = uriStr,
                results = lowConfidenceOcr,
                aiConfig = AiConfig(enabled = true),
                router = router,
                aiStore = aiStore
            )
            assertNull(skipped)
        } finally {
            imageFile.delete()
        }
    }

    private fun writeDummyGguf(file: File) {
        RandomAccessFile(file, "rw").use { raf ->
            raf.setLength(1_100_000L)
            raf.seek(0L)
            raf.write("GGUF".toByteArray(Charsets.US_ASCII))
        }
    }

    private fun createTempJpeg(file: File): File {
        val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.WHITE)
        FileOutputStream(file).use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out)
        }
        bitmap.recycle()
        return file
    }
}
