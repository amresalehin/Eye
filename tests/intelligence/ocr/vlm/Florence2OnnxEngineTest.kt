package com.amresalehin.emregallery.intelligence.ocr.vlm

import android.content.Context
import androidx.test.core.app.ApplicationProvider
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
class Florence2OnnxEngineTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        DeepReadModel.entries.forEach { DeepReadModelManager.deleteModel(context, it) }
    }

    @Test
    fun extractsOdLabelsAndBuildsGalleryAnalysis() {
        val caption = "The image shows a golden retriever dog running along a sandy beach at sunset."
        val odRaw = "dog<loc_120><loc_210><loc_540><loc_780>beach<loc_0><loc_400><loc_999><loc_999>dog<loc_10><loc_20><loc_30><loc_40>"

        val labels = Florence2OnnxEngine.extractOdLabels(odRaw)
        assertEquals(listOf("dog", "beach"), labels)

        val analysis = Florence2OnnxEngine.parseFlorence2Analysis(
            mediaUri = "content://media/external/images/media/42",
            detailedCaption = caption,
            odRawOutput = odRaw,
            modelUsed = DeepReadModel.FLORENCE2_BASE_FT.id
        )

        assertTrue(analysis.title.contains("golden retriever", ignoreCase = true))
        assertEquals(caption, analysis.description)
        assertTrue(analysis.tags.contains("Dog"))
        assertTrue(analysis.tags.contains("Beach"))
        assertTrue(analysis.suggestedCollections.contains("Pets & Animals"))
        assertTrue(analysis.suggestedCollections.contains("Nature & Landscapes"))
        assertEquals(DeepReadModel.FLORENCE2_BASE_FT.id, analysis.modelUsed)
    }

    @Test
    fun validatesFlorence2OnnxMultiFileInstallationAndRejectsHtmlErrors() {
        val model = DeepReadModel.FLORENCE2_BASE_FT
        val dir = DeepReadModelManager.getModelDir(context, model).apply { mkdirs() }

        // Write invalid HTML content for ONNX files first
        for (req in Florence2OnnxEngine.REQUIRED_FILES) {
            val f = File(dir, req.localFileName)
            writeDummyFile(f, "<!DOCTYPE html><html>Error</html>", 600_000L)
        }
        assertFalse(DeepReadModelManager.isModelInstalled(context, model))

        // Write valid binary/JSON headers
        for (req in Florence2OnnxEngine.REQUIRED_FILES) {
            val f = File(dir, req.localFileName)
            val prefix = if (req.isJson) "{\"version\":\"1.0\"}" else "\u0008\u0007\u0012\u0007pytorch"
            val size = if (req.isJson) 4_096L else 600_000L
            writeDummyFile(f, prefix, size)
        }
        assertTrue(DeepReadModelManager.isModelInstalled(context, model))
        assertEquals(4L * 600_000L + 4_096L, DeepReadModelManager.getModelStorageBytes(context, model))

        // Florence-2 ONNX models must be excluded from text-only GBNF AI OCR enrichment
        assertFalse(model in AiOcrEnricher.installedModels(context))
    }

    @Test
    fun byteLevelBpeTokenizerEncodesAndDecodesWithLocStripping() {
        val tokenizerFile = File(context.cacheDir, "test_florence2_tokenizer.json")
        tokenizerFile.writeText(
            """
            {
              "version": "1.0",
              "added_tokens": [
                {"id": 0, "content": "<s>", "special": true},
                {"id": 1, "content": "<pad>", "special": true},
                {"id": 2, "content": "</s>", "special": true},
                {"id": 3, "content": "<unk>", "special": true},
                {"id": 500, "content": "<loc_123>", "special": false}
              ],
              "model": {
                "type": "BPE",
                "vocab": {
                  "<s>": 0,
                  "<pad>": 1,
                  "</s>": 2,
                  "<unk>": 3,
                  "c": 10,
                  "a": 11,
                  "t": 12,
                  "ca": 13,
                  "cat": 14,
                  "Ġ": 15,
                  "d": 16,
                  "o": 17,
                  "g": 18,
                  "Ġd": 19,
                  "Ġdo": 20,
                  "Ġdog": 21
                },
                "merges": [
                  "c a",
                  "ca t",
                  "Ġ d",
                  "Ġd o",
                  "Ġdo g"
                ]
              }
            }
            """.trimIndent()
        )
        try {
            val tokenizer = Florence2Tokenizer.loadFromFile(tokenizerFile)
            val encoded = tokenizer.encode("cat dog", addSpecialTokens = true)
            assertEquals(listOf(0L, 14L, 21L, 2L), encoded.toList())

            val decodedStripped = tokenizer.decode(intArrayOf(0, 14, 500, 21, 2), skipSpecialTokens = true, stripLocTokens = true)
            assertEquals("cat dog", decodedStripped)

            val decodedWithLoc = tokenizer.decode(intArrayOf(0, 14, 500, 21, 2), skipSpecialTokens = true, stripLocTokens = false)
            assertEquals("cat<loc_123> dog", decodedWithLoc)
        } finally {
            tokenizerFile.delete()
        }
    }

    private fun writeDummyFile(file: File, prefix: String, sizeBytes: Long) {
        RandomAccessFile(file, "rw").use { raf ->
            raf.setLength(sizeBytes)
            raf.seek(0L)
            raf.write(prefix.toByteArray(Charsets.UTF_8))
        }
    }
}
