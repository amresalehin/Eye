package com.amresalehin.emregallery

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
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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
class VisionAnalyzerRouterTest {

    private lateinit var context: Context
    private lateinit var server: MockWebServer
    private lateinit var client: CustomAiClient
    private lateinit var store: AiMetadataStore

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        server = MockWebServer()
        server.start()
        client = CustomAiClient(OkHttpClient())
        store = AiMetadataStore(context)
        store.clearAll()
        DeepReadModel.entries.forEach { DeepReadModelManager.deleteModel(context, it) }
    }

    @After
    fun tearDown() {
        DeepReadModel.entries.forEach { DeepReadModelManager.deleteModel(context, it) }
        store.clearAll()
        store.close()
        server.shutdown()
    }

    @Test
    fun unifiedJsonSchemaParsesPersistsAndIndexesExtractedMarkdown() {
        val uri = "content://media/external/images/media/unified-receipt"
        val rawJson = """
            {
              "description": "Printed grocery receipt from Kolkata market.",
              "tags": ["receipt", "groceries", "kolkata"],
              "category": "receipt",
              "detected_languages": ["en", "bn"],
              "extracted_text_markdown": "| Item | Price |\n| --- | --- |\n| Hilsa Fish | 850 |"
            }
        """.trimIndent()

        val parsed = client.parseAnalysisJson(uri, rawJson, "local:qwen3_vl_2b_q4_k_m")
        assertEquals("Printed grocery receipt from Kolkata market.", parsed.description)
        assertEquals("receipt", parsed.category)
        assertEquals(listOf("en", "bn"), parsed.detectedLanguages)
        assertTrue(parsed.extractedTextMarkdown.orEmpty().contains("Hilsa Fish"))
        assertEquals(listOf("Receipt"), parsed.suggestedCollections)

        store.saveAnalysis(parsed)
        val loaded = store.getAnalysis(uri)
        assertNotNull(loaded)
        assertEquals("receipt", loaded?.category)
        assertEquals(listOf("en", "bn"), loaded?.detectedLanguages)
        assertTrue(loaded?.extractedTextMarkdown.orEmpty().contains("Hilsa Fish"))
        assertTrue(store.searchCompleted("Hilsa").containsKey(uri))
    }

    @Test
    fun hybridRouterUsesCloudWhenOnlineAndFallsBackToLocalGgufWhenOffline() = runBlocking {
        installFakeModel(DeepReadModel.QWEN3_VL_2B)
        val imageFile = createTempJpeg(File(context.cacheDir, "hybrid_test.jpg"))
        var releaseCalls = 0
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
                  "description": "Offline analyzed mountain photo.",
                  "tags": ["mountain", "offline"],
                  "category": "photo",
                  "detected_languages": ["en"],
                  "extracted_text_markdown": null
                }
            """.trimIndent()

            override fun release() {
                releaseCalls++
            }
        }

        val config = AiConfig(
            enabled = true,
            baseUrl = server.url("/v1").toString().trimEnd('/'),
            apiKey = "test-key",
            modelId = "gemini-2.5-flash"
        )

        try {
            // 1. Offline -> routes directly to local Qwen3-VL 2B without touching cloud.
            val offlineRouter = HybridVisionRouter(
                cloudAnalyzer = CloudVisionAnalyzer(client),
                localAnalyzer = LocalGgufVisionAnalyzer(backend = fakeBackend, parserClient = client),
                isOnlineProvider = { false }
            )
            val offlineOutcome = offlineRouter.analyze(context, Uri.fromFile(imageFile).toString(), config).getOrThrow()
            assertEquals(VisionExecutionSource.LOCAL_GGUF, offlineOutcome.source)
            assertEquals("local:${DeepReadModel.QWEN3_VL_2B.id}", offlineOutcome.analysis.modelUsed)
            assertEquals("photo", offlineOutcome.analysis.category)
            assertEquals(0, server.requestCount)
            assertEquals(1, releaseCalls)

            // 2. Online -> routes to cloud endpoint.
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"choices":[{"message":{"content":"{\"description\":\"Cloud analyzed mountain photo.\",\"tags\":[\"mountain\"],\"category\":\"photo\",\"detected_languages\":[\"en\"],\"extracted_text_markdown\":null}"}}]}"""
                )
            )
            val onlineRouter = HybridVisionRouter(
                cloudAnalyzer = CloudVisionAnalyzer(client),
                localAnalyzer = LocalGgufVisionAnalyzer(backend = fakeBackend, parserClient = client),
                isOnlineProvider = { true }
            )
            val onlineOutcome = onlineRouter.analyze(context, Uri.fromFile(imageFile).toString(), config).getOrThrow()
            assertEquals(VisionExecutionSource.CLOUD, onlineOutcome.source)
            assertEquals("Cloud analyzed mountain photo.", onlineOutcome.analysis.description)
            assertEquals(1, server.requestCount)
        } finally {
            imageFile.delete()
        }
    }

    @Test
    fun hybridRouterRoutesLockedVaultPhotoToLocalVlmWithoutCloudRequest() = runBlocking {
        installFakeModel(DeepReadModel.SMOLVLM2_500M)
        val vaultDir = File(context.filesDir, "locked_vault").apply { mkdirs() }
        val lockedFile = createTempJpeg(File(vaultDir, "private_doc.jpg"))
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
                  "description": "Private ID document processed locally.",
                  "tags": ["document", "id"],
                  "category": "document",
                  "detected_languages": ["en"],
                  "extracted_text_markdown": "ID Card"
                }
            """.trimIndent()
        }

        val config = AiConfig(
            enabled = true,
            baseUrl = server.url("/v1").toString().trimEnd('/'),
            apiKey = "test-key",
            modelId = "gemini-2.5-flash"
        )

        try {
            val router = HybridVisionRouter(
                cloudAnalyzer = CloudVisionAnalyzer(client),
                localAnalyzer = LocalGgufVisionAnalyzer(backend = fakeBackend, parserClient = client),
                isOnlineProvider = { true }
            )
            val outcome = router.analyze(context, Uri.fromFile(lockedFile).toString(), config).getOrThrow()
            assertEquals(VisionExecutionSource.LOCAL_GGUF, outcome.source)
            assertEquals("local:${DeepReadModel.SMOLVLM2_500M.id}", outcome.analysis.modelUsed)
            assertEquals("document", outcome.analysis.category)
            assertEquals("Locked vault items must never hit cloud API", 0, server.requestCount)
        } finally {
            lockedFile.delete()
        }
    }

    private fun installFakeModel(model: DeepReadModel) {
        val dir = DeepReadModelManager.getModelDir(context, model)
        dir.mkdirs()
        writeDummyGguf(DeepReadModelManager.ggufFile(context, model))
        writeDummyGguf(DeepReadModelManager.mmprojFile(context, model))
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
        bitmap.eraseColor(Color.BLUE)
        FileOutputStream(file).use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out)
        }
        bitmap.recycle()
        return file
    }
}
