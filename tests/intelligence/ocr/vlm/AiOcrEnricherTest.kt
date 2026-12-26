package com.amresalehin.emregallery.intelligence.ocr.vlm

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.amresalehin.emregallery.intelligence.ocr.OcrResultStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
class AiOcrEnricherTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        LlamaCppBridge.customBackend = null
        DeepReadModel.entries.forEach { DeepReadModelManager.deleteModel(context, it) }
        AiOcrEnricher.setCustomEnrichmentPrompt(context, "")
    }

    @Test
    fun enrichesExistingOcrTextUsingCleanTextOnlyGbnfGrammarAndNoCharCap() {
        val model = DeepReadModel.LFM2_5_VL_450M
        val dir = DeepReadModelManager.getModelDir(context, model)
        dir.mkdirs()
        writeDummyFile(DeepReadModelManager.ggufFile(context, model), "GGUF", 1_100_000L)

        var capturedGrammar: String? = null
        var capturedPrompt = ""
        val longInput = "BIue Tokai C0ffee\nTotai: ₹240\n" + "Line of OCR text ".repeat(500) + "END_MARKER"
        assertTrue(longInput.length > 8000)

        val fakeBackend = object : DeepReadBackend {
            override fun isAvailable(): Boolean = true
            override fun extractDocument(
                modelPath: String,
                mmprojPath: String,
                imagePath: String,
                prompt: String,
                maxTokens: Int,
                threads: Int
            ): String = error("Vision extractDocument should not be called for text-only AI OCR")

            override fun generateText(
                modelPath: String,
                prompt: String,
                grammar: String?,
                maxTokens: Int,
                threads: Int
            ): String {
                capturedGrammar = grammar
                capturedPrompt = prompt
                return """{"clean_text":"Blue Tokai Coffee\nTotal: ₹240"}"""
            }
        }

        val enrichment = AiOcrEnricher.enrichText(
            context = context,
            rawOcrText = longInput,
            model = model,
            backend = fakeBackend
        )

        assertNotNull(capturedGrammar)
        assertTrue(capturedGrammar!!.contains("clean_text"))
        assertFalse(capturedGrammar!!.contains("tags"))
        assertFalse(capturedGrammar!!.contains("document_type"))
        assertTrue(capturedPrompt.contains("Fix the raw OCR text."))
        assertTrue(capturedPrompt.contains("END_MARKER"))
        assertFalse(capturedPrompt.contains("has_meaningful_text"))
        assertTrue(enrichment.hasMeaningfulText)
        assertEquals("", enrichment.documentType)
        assertEquals("", enrichment.summary)
        assertTrue(enrichment.tags.isEmpty())
        assertEquals("Blue Tokai Coffee\nTotal: ₹240", enrichment.cleanText)

        val ocrResult = AiOcrEnricher.toOcrLanguageResult(enrichment)
        assertEquals(OcrResultStatus.SUCCESS, ocrResult.status)
        assertEquals(AiOcrEnricher.ENGINE_ID, ocrResult.engine)
        assertEquals("Blue Tokai Coffee\nTotal: ₹240", ocrResult.text)
    }

    @Test
    fun mapsEmptyCleanTextToEmptyStatus() {
        val parsed = AiOcrEnricher.parseEnrichmentJson(
            rawOutput = """{"clean_text":""}""",
            fallbackText = ";;; ###",
            modelId = DeepReadModel.LFM2_5_VL_450M.id
        )
        assertFalse(parsed.hasMeaningfulText)
        assertEquals("", parsed.cleanText)
        assertEquals(OcrResultStatus.EMPTY, AiOcrEnricher.toOcrLanguageResult(parsed).status)
    }

    @Test
    fun parsesMultiParagraphRawNewlinesAndMarkdownFences() {
        val raw = """
            ```json
            {
            "clean_text":"First paragraph fixed.

            Second paragraph fixed."
            }
            ```
        """.trimIndent()
        val parsed = AiOcrEnricher.parseEnrichmentJson(
            rawOutput = raw,
            fallbackText = "raw fallback",
            modelId = DeepReadModel.QWEN3_VL_2B.id
        )
        assertTrue(parsed.hasMeaningfulText)
        assertEquals("First paragraph fixed.\n\nSecond paragraph fixed.", parsed.cleanText)
    }

    @Test
    fun recoversTruncatedJsonOutputGracefully() {
        val truncated = """{"clean_text":"Action item: ship release"""
        val parsed = AiOcrEnricher.parseEnrichmentJson(
            rawOutput = truncated,
            fallbackText = "raw fallback",
            modelId = DeepReadModel.QWEN3_VL_2B.id
        )
        assertTrue(parsed.hasMeaningfulText)
        assertEquals("Action item: ship release", parsed.cleanText)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsOcrOnlyModelsForAiOcrEnrichment() {
        AiOcrEnricher.enrichText(
            context = context,
            rawOcrText = "Sample text",
            model = DeepReadModel.GLM_OCR_0_9B
        )
    }

    @Test
    fun usesCustomEnrichmentPromptAndAppendsRawText() {
        val model = DeepReadModel.LFM2_5_VL_450M
        val dir = DeepReadModelManager.getModelDir(context, model)
        dir.mkdirs()
        writeDummyFile(DeepReadModelManager.ggufFile(context, model), "GGUF", 1_100_000L)

        val customPrompt = "Clean OCR text and normalize Indian medical prescriptions accurately."
        AiOcrEnricher.setCustomEnrichmentPrompt(context, customPrompt)
        assertEquals(customPrompt, AiOcrEnricher.resolveEnrichmentInstructions(context))

        var capturedPrompt = ""
        val fakeBackend = object : DeepReadBackend {
            override fun isAvailable(): Boolean = true
            override fun extractDocument(
                modelPath: String, mmprojPath: String, imagePath: String,
                prompt: String, maxTokens: Int, threads: Int
            ): String = error("unused")

            override fun generateText(
                modelPath: String, prompt: String, grammar: String?,
                maxTokens: Int, threads: Int
            ): String {
                capturedPrompt = prompt
                return """{"clean_text":"Tab Paracetamol 500mg"}"""
            }
        }

        AiOcrEnricher.enrichText(
            context = context,
            rawOcrText = "Tab Paracetam0l 500mg",
            model = model,
            backend = fakeBackend
        )

        assertTrue(capturedPrompt.contains(customPrompt))
        assertTrue(capturedPrompt.contains("Tab Paracetam0l 500mg"))
        assertFalse(capturedPrompt.contains("has_meaningful_text"))

        AiOcrEnricher.setCustomEnrichmentPrompt(context, "")
        assertEquals(
            AiOcrEnricher.DEFAULT_ENRICHMENT_INSTRUCTIONS,
            AiOcrEnricher.resolveEnrichmentInstructions(context)
        )
    }

    private fun writeDummyFile(file: File, magic: String, sizeBytes: Long) {
        RandomAccessFile(file, "rw").use { raf ->
            raf.setLength(sizeBytes)
            raf.seek(0L)
            raf.write(magic.toByteArray(Charsets.US_ASCII))
        }
    }
}
