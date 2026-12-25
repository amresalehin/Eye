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
    fun enrichesExistingOcrTextUsingTextOnlyGbnfGrammar() {
        val model = DeepReadModel.LFM2_5_VL_450M
        val dir = DeepReadModelManager.getModelDir(context, model)
        dir.mkdirs()
        writeDummyFile(DeepReadModelManager.ggufFile(context, model), "GGUF", 1_100_000L)

        var capturedGrammar: String? = null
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
                return """{"has_meaningful_text":true,"document_type":"receipt","summary":"Coffee shop bill for 240 INR.","clean_text":"Blue Tokai Coffee\nTotal: ₹240","tags":["Receipt","Coffee"]}"""
            }
        }

        val enrichment = AiOcrEnricher.enrichText(
            context = context,
            rawOcrText = "BIue Tokai C0ffee\nTotai: ₹240",
            model = model,
            backend = fakeBackend
        )

        assertNotNull(capturedGrammar)
        assertTrue(capturedGrammar!!.contains("has_meaningful_text"))
        assertTrue(capturedPrompt.contains("BIue Tokai"))
        assertTrue(enrichment.hasMeaningfulText)
        assertEquals("receipt", enrichment.documentType)
        assertEquals("Blue Tokai Coffee\nTotal: ₹240", enrichment.cleanText)
        assertEquals(listOf("Receipt", "Coffee"), enrichment.tags)

        val ocrResult = AiOcrEnricher.toOcrLanguageResult(enrichment)
        assertEquals(OcrResultStatus.SUCCESS, ocrResult.status)
        assertEquals(AiOcrEnricher.ENGINE_ID, ocrResult.engine)
        assertTrue(ocrResult.text.contains("Blue Tokai Coffee"))
        assertTrue(ocrResult.text.contains("Type: receipt"))
    }

    @Test
    fun mapsNoMeaningfulTextToEmptyStatus() {
        val parsed = AiOcrEnricher.parseEnrichmentJson(
            rawOutput = """{"has_meaningful_text":false,"document_type":"none","summary":"","clean_text":"","tags":[]}""",
            fallbackText = ";;; ###",
            modelId = DeepReadModel.LFM2_5_VL_450M.id
        )
        assertFalse(parsed.hasMeaningfulText)
        assertEquals("", parsed.cleanText)
        assertEquals(OcrResultStatus.EMPTY, AiOcrEnricher.toOcrLanguageResult(parsed).status)
    }

    @Test
    fun recoversTruncatedJsonOutputGracefully() {
        val truncated = """{"has_meaningful_text":true,"document_type":"note","summary":"Meeting notes","clean_text":"Action item: ship release","tags":["Notes","Relea"""
        val parsed = AiOcrEnricher.parseEnrichmentJson(
            rawOutput = truncated,
            fallbackText = "raw fallback",
            modelId = DeepReadModel.QWEN3_VL_2B.id
        )
        assertTrue(parsed.hasMeaningfulText)
        assertEquals("note", parsed.documentType)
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
    fun usesCustomEnrichmentPromptWhilePreservingSchemaAndRawText() {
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
                return """{"has_meaningful_text":true,"document_type":"note","summary":"Rx note.","clean_text":"Tab Paracetamol 500mg","tags":["Prescription"]}"""
            }
        }

        AiOcrEnricher.enrichText(
            context = context,
            rawOcrText = "Tab Paracetam0l 500mg",
            model = model,
            backend = fakeBackend
        )

        assertTrue(capturedPrompt.contains(customPrompt))
        assertTrue(capturedPrompt.contains("has_meaningful_text"))
        assertTrue(capturedPrompt.contains("Tab Paracetam0l 500mg"))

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
