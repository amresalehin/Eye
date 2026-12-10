package com.amresalehin.emregallery.semantic

import com.amresalehin.emregallery.ai.AiMediaAnalysis
import com.amresalehin.emregallery.ai.CustomAiClient
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.amresalehin.emregallery.data.MediaItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MediaKnowledgeBaseTest {

    @Test
    fun wordPieceTokenizerHandlesSubwordsAccentsAndSpecialTokens() {
        val vocab = mapOf(
            "[PAD]" to 0,
            "[UNK]" to 100,
            "[CLS]" to 101,
            "[SEP]" to 102,
            "cafe" to 200,
            "play" to 201,
            "##ing" to 202,
            "." to 203
        )
        val tok = WordPieceTokenizer(vocab = vocab, maxLength = 16)
        val encoded = tok.tokenize("Café playing.")

        assertEquals(6, encoded.inputIds.size)
        assertEquals(101L, encoded.inputIds[0]) // [CLS]
        assertEquals(200L, encoded.inputIds[1]) // cafe
        assertEquals(201L, encoded.inputIds[2]) // play
        assertEquals(202L, encoded.inputIds[3]) // ##ing
        assertEquals(203L, encoded.inputIds[4]) // .
        assertEquals(102L, encoded.inputIds[5]) // [SEP]
    }

    @Test
    fun documentBuilderSynthesizesFullMediaMetadataAndChunksLongOcr() {
        val item = MediaItem(
            id = 42L,
            uri = "content://media/external/images/media/42",
            name = "IMG_20260314_193000.jpg",
            dateAddedSeconds = 1773516600L,
            dateTakenMillis = 1773516600_000L,
            mimeType = "image/jpeg",
            sizeBytes = 2_400_000L,
            width = 4000,
            height = 3000,
            isVideo = false,
            relativePath = "DCIM/Camera/"
        )
        val longOcr = (1..220).joinToString(" ") { "word$it" }
        val doc = MediaKnowledgeDocumentBuilder.build(
            item = item,
            placeName = "Kolkata",
            peopleNames = listOf("Mom"),
            albumNames = listOf("Family Dinner"),
            customTags = listOf("celebration"),
            isFavorite = true,
            ocrText = longOcr,
            aiAnalysis = AiMediaAnalysis(
                mediaUri = item.uri,
                title = "Family Celebration Dinner",
                description = "Cake and dinner table at a restaurant",
                tags = listOf("Dinner", "Cake"),
                suggestedCollection = "Family"
            )
        )

        assertTrue(doc.fullText.contains("Kolkata"))
        assertTrue(doc.fullText.contains("Mom"))
        assertTrue(doc.fullText.contains("Family Celebration Dinner"))
        assertTrue(doc.fullText.contains("word1"))
        assertTrue(doc.chunks.size >= 2)
        // Verify zero OCR word gap between Chunk 0 and subsequent chunks even with rich metadata header
        val allChunkText = doc.chunks.joinToString(" ")
        for (i in 1..220) {
            assertTrue("Missing OCR token word$i across chunks", allChunkText.contains("word$i"))
        }

        val docWithoutOcr = MediaKnowledgeDocumentBuilder.build(item = item, placeName = "Kolkata")
        assertNotEquals(doc.contentHash, docWithoutOcr.contentHash)
    }

    @Test
    fun chunkDocumentPreservesAllOcrWordsWhenHeaderIsLong() {
        val longHeader = (1..90).joinToString(" ") { "meta$it" }
        val ocr = (1..100).joinToString(" ") { "ocr$it" }
        val chunks = MediaKnowledgeDocumentBuilder.chunkDocument(
            header = longHeader,
            ocrText = ocr,
            chunkWordLimit = 150,
            chunkWordOverlap = 25
        )
        assertTrue(chunks.size >= 2)
        val joined = chunks.joinToString(" ")
        for (i in 1..100) {
            assertTrue("Missing ocr$i in chunked output", joined.contains("ocr$i"))
        }
    }

    @Test
    fun parsesGroundedKnowledgeAnswerJson() {
        val client = CustomAiClient()
        val uris = listOf("content://media/1", "content://media/2", "content://media/3")
        val raw = """{"answer":"The celebration dinner with Mom was in Kolkata on March 14, 2026.","matched_indices":[2, 0]}"""
        val res = client.parseKnowledgeAnswerJson(raw, uris)

        assertEquals("The celebration dinner with Mom was in Kolkata on March 14, 2026.", res.answer)
        assertEquals(listOf("content://media/3", "content://media/1"), res.matchingUris)
    }

    @Test
    fun documentBuilderIsolatesCaptionAndOcrChannelsAndPersistsSeparately() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        MediaKnowledgeStore.resetInstanceForRestore()
        context.deleteDatabase("emre_media_knowledge.db")
        val store = MediaKnowledgeStore.getInstance(context)

        val item = MediaItem(
            id = 77L,
            uri = "content://media/external/images/media/77",
            name = "IMG_20261210_110000.jpg",
            dateAddedSeconds = 1_765_000_000L,
            dateTakenMillis = 1_765_000_000_000L,
            mimeType = "image/jpeg",
            sizeBytes = 1_200_000L,
            width = 3000,
            height = 2000,
            isVideo = false,
            relativePath = "DCIM/Camera/"
        )
        val doc = MediaKnowledgeDocumentBuilder.build(
            item = item,
            placeName = "Kolkata",
            peopleNames = listOf("Jui"),
            customTags = listOf("Cardiology"),
            ocrText = "Atrial fibrillation management and anticoagulation.",
            aiAnalysis = AiMediaAnalysis(
                mediaUri = item.uri,
                title = "Cardiology Lecture Slide",
                description = "ECG rhythm strip and clinical notes",
                tags = listOf("ECG", "Medicine"),
                suggestedCollection = "Medical Studies"
            )
        )

        assertTrue(doc.captionText.contains("Cardiology Lecture Slide"))
        assertTrue(doc.captionText.contains("ECG"))
        assertFalse("Caption channel must exclude IMG_ filename noise", doc.captionText.contains("IMG_20261210"))
        assertFalse("Caption channel must exclude generic DCIM/Camera noise", doc.captionText.contains("DCIM"))
        assertEquals(listOf("Atrial fibrillation management and anticoagulation."), doc.ocrChunks)

        val docVecs = doc.chunks.map { floatArrayOf(1f, 0f, 0f, 0f) }
        val capVec = floatArrayOf(0f, 1f, 0f, 0f)
        val ocrVecs = listOf(floatArrayOf(0f, 0f, 1f, 0f))
        store.saveDocumentWithEmbeddings(
            doc = doc,
            chunkEmbeddings = docVecs,
            modelId = "test-model",
            captionEmbedding = capVec,
            ocrEmbeddings = ocrVecs
        )

        val capMap = store.getChannelVectors("test-model", KnowledgeFieldType.CAPTION)
        val ocrMap = store.getChannelVectors("test-model", KnowledgeFieldType.OCR)
        assertEquals(1f, capMap[item.uri]!![1], 0.001f)
        assertEquals(1f, ocrMap[item.uri]!![2], 0.001f)

        val hits = store.searchSimilar(
            queryEmbedding = floatArrayOf(1f, 0f, 0f, 0f),
            minSimilarity = 0.5f,
            modelId = "test-model"
        )
        assertEquals(1, hits.size)
        assertEquals(item.uri, hits[0].mediaUri)

        MediaKnowledgeStore.resetInstanceForRestore()
        context.deleteDatabase("emre_media_knowledge.db")
    }
}
