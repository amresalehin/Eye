package com.amresalehin.emregallery.intelligence.ocr

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PpOcrV5ModelManagerTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        PpOcrV5ModelManager.setModelBaseUrl(context, "")
        PpOcrV5ModelManager.deleteAllModels(context)
    }

    @After
    fun tearDown() {
        PpOcrV5ModelManager.setModelBaseUrl(context, "")
        PpOcrV5ModelManager.deleteAllModels(context)
    }

    @Test
    fun officialCandidateUrlsCoverEveryPaddleOcrMobileRecognitionFamily() {
        val detUrls = PpOcrV5ModelManager.resolveDetCandidateUrls(context)
        assertTrue(detUrls.any { "PaddlePaddle/PP-OCRv5_mobile_det_onnx" in it })
        assertTrue(detUrls.none { "/models/ppocrv5/" in it })

        val clsUrls = PpOcrV5ModelManager.resolveClsCandidateUrls(context)
        assertTrue(clsUrls.isNotEmpty())
        assertTrue(clsUrls.none { "/models/ppocrv5/" in it })

        assertEquals(12, PpOcrV5ModelFamily.entries.size)
        for (family in PpOcrV5ModelFamily.entries) {
            val language = PpOcrV5ScriptPack.languagesForFamily(family).first()
            val sources = PpOcrV5ModelManager.resolvePackCandidateSources(context, language)
            assertEquals("Exactly one official source is expected for ${family.modelName}", 1, sources.size)
            val source = sources.single()
            assertTrue(source.recUrl.contains("huggingface.co/PaddlePaddle/${family.repository}/resolve/main/inference.onnx"))
            assertTrue(source.dictUrl.contains("huggingface.co/PaddlePaddle/${family.repository}/resolve/main/inference.yml"))
            assertTrue(source.dictIsInferenceYml)
            assertEquals(family.recModelFile, language.recModelFile)
            assertEquals(family.dictFile, language.dictFile)
        }
    }

    @Test
    fun languagesSharingARecognizerShareItsModelFiles() {
        val hindi = PpOcrV5ScriptPack.fromCode("hi")
        val marathi = PpOcrV5ScriptPack.fromCode("mr")
        assertEquals(hindi.modelFamily, marathi.modelFamily)
        assertEquals(
            PpOcrV5ModelManager.recModelFile(context, hindi),
            PpOcrV5ModelManager.recModelFile(context, marathi)
        )
        assertEquals(
            PpOcrV5ModelManager.dictFile(context, hindi),
            PpOcrV5ModelManager.dictFile(context, marathi)
        )
        assertEquals(
            PpOcrV5ModelFamily.EAST_SLAVIC,
            PpOcrV5ScriptPack.fromCode("ru").modelFamily
        )
        assertEquals(
            PpOcrV5ModelFamily.CYRILLIC,
            PpOcrV5ScriptPack.fromCode("bg").modelFamily
        )
    }

    @Test
    fun legacyBrokenStoredUrlIsIgnoredAutomatically() {
        PpOcrV5ModelManager.setModelBaseUrl(
            context,
            "https://huggingface.co/monkt/paddleocr-onnx/resolve/main/models/ppocrv5"
        )
        val detUrls = PpOcrV5ModelManager.resolveDetCandidateUrls(context)
        assertTrue(detUrls.none { "/models/ppocrv5/" in it })
        assertTrue(detUrls.any { "PaddlePaddle/PP-OCRv5_mobile_det_onnx" in it })
    }

    @Test
    fun extractDictionaryFromInferenceYamlParsesEscapesSpacesAndStopsAtNextSection() {
        val yaml = """
            Global:
              model_name: PP-OCRv5_mobile_rec
              use_space_char: true
            PostProcess:
              name: CTCLabelDecode
              character_dict:
              - '0'
              - '1'
              - ''''
              - ":"
              - "\u0915"
              - " "
              duplicate_count: 1
            Metric:
              main_indicator: acc
        """.trimIndent()

        val chars = PpOcrV5ModelManager.extractDictionaryFromInferenceYaml(yaml)
        assertEquals(listOf("0", "1", "'", ":", "क", " "), chars)
    }

    @Test
    fun extractDictionaryFromInferenceYamlAppendsSpaceWhenUseSpaceCharEnabled() {
        val yaml = """
            PostProcess:
              name: CTCLabelDecode
              use_space_char: true
              character_dict:
                - 'A'
                - 'B'
        """.trimIndent()

        val chars = PpOcrV5ModelManager.extractDictionaryFromInferenceYaml(yaml)
        assertEquals(listOf("A", "B", " "), chars)
    }

    @Test
    fun prepareCoreAndLanguageDownloadsWithRedirectsAgainstCustomMirror() {
        val language = PpOcrV5ScriptPack.ENGLISH
        val fakeOnnx = ByteArray(2048) { index -> (index % 251).toByte() }
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when (request.path) {
                    "/${PpOcrV5ModelManager.DET_MODEL_FILE}" -> MockResponse()
                        .setResponseCode(302)
                        .addHeader("Location", "/cdn/${PpOcrV5ModelManager.DET_MODEL_FILE}")
                    "/cdn/${PpOcrV5ModelManager.DET_MODEL_FILE}",
                    "/${PpOcrV5ModelManager.CLS_MODEL_FILE}",
                    "/${language.modelFamily.recModelFile}" -> MockResponse()
                        .setResponseCode(200)
                        .setBody(Buffer().write(fakeOnnx))
                    "/${language.modelFamily.dictFile}" -> MockResponse()
                        .setResponseCode(200)
                        .setBody("0\n1\nA\nB\nC\nD\nE\nF\nG\nH\n")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        try {
            PpOcrV5ModelManager.setModelBaseUrl(context, server.url("/").toString())
            PpOcrV5ModelManager.prepareCoreAndPacks(context, listOf(language))

            assertTrue(PpOcrV5ModelManager.isCoreInstalled(context))
            assertTrue(PpOcrV5ModelManager.isClsInstalled(context))
            assertTrue(PpOcrV5ModelManager.isPackInstalled(context, language))
            assertTrue(PpOcrV5ModelManager.isPackInstalled(context, PpOcrV5ScriptPack.fromCode("en")))
            assertFalse(PpOcrV5ModelManager.isPackInstalled(context, PpOcrV5ScriptPack.fromCode("korean")))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun prepareCoreAndPacksThrowsClearErrorOn404() {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(404))
        server.start()
        try {
            PpOcrV5ModelManager.setModelBaseUrl(context, server.url("/").toString())
            val error = assertThrows(IllegalStateException::class.java) {
                PpOcrV5ModelManager.prepareCoreAndPacks(context, listOf(PpOcrV5ScriptPack.ENGLISH))
            }
            assertTrue(error.message.orEmpty().contains("HTTP 404"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun extractDictionaryFromInferenceYamlIgnoresGlobalUseSpaceCharWhenPostProcessDisablesIt() {
        val yaml = """
            Global:
              use_space_char: true
            PostProcess:
              name: CTCLabelDecode
              use_space_char: false
              character_dict:
                - 'X'
                - 'Y'
        """.trimIndent()

        val chars = PpOcrV5ModelManager.extractDictionaryFromInferenceYaml(yaml)
        assertEquals(listOf("X", "Y"), chars)
    }
}
