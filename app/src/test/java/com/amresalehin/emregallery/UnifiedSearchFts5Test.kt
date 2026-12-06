package com.amresalehin.emregallery

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.amresalehin.emregallery.ai.AiMediaAnalysis
import com.amresalehin.emregallery.ai.AiMetadataStore
import com.amresalehin.emregallery.ai.embedding.VisionEmbeddingModel
import com.amresalehin.emregallery.ai.embedding.VisionEmbeddingStore
import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.data.SearchEngine
import com.amresalehin.emregallery.data.SearchFilterState
import com.amresalehin.emregallery.data.SearchSortMode
import com.amresalehin.emregallery.data.UnifiedMediaSearchIndex
import com.amresalehin.emregallery.ocr.OcrLanguageResult
import com.amresalehin.emregallery.ocr.OcrResultStatus
import com.amresalehin.emregallery.ocr.PpOcrV5Engine
import com.amresalehin.emregallery.ocr.TesseractOcr
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UnifiedSearchFts5Test {

    private lateinit var context: Context
    private lateinit var aiStore: AiMetadataStore
    private lateinit var unifiedIndex: UnifiedMediaSearchIndex
    private lateinit var embeddingStore: VisionEmbeddingStore

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        aiStore = AiMetadataStore.getInstance(context)
        unifiedIndex = UnifiedMediaSearchIndex.getInstance(context)
        embeddingStore = VisionEmbeddingStore.getInstance(context)
        aiStore.clearAll()
        unifiedIndex.clearAll()
        embeddingStore.clearAll()
        TesseractOcr.clearCachedResults(context)
    }

    @After
    fun tearDown() {
        aiStore.clearAll()
        unifiedIndex.clearAll()
        embeddingStore.clearAll()
        TesseractOcr.clearCachedResults(context)
    }

    @Test
    fun aiMetadataStoreAndUnifiedIndexUseFts5AndSupportCrossSourceQueries() = runBlocking {
        // Robolectric's host SQLite binary may be compiled without SQLITE_ENABLE_FTS5,
        // in which case both stores cleanly fall back to FTS4; on Android devices both use FTS5.
        assertEquals(aiStore.isUsingFts5(), unifiedIndex.isUsingFts5())

        val receiptUri = "content://media/external/images/media/cross-source-receipt"
        val photoUri = "content://media/external/images/media/plain-photo"

        // 1. OCR writes "Darjeeling"
        TesseractOcr.saveCachedResults(
            context,
            Uri.parse(receiptUri),
            listOf(
                OcrLanguageResult(
                    languageCode = "latin",
                    languageName = "Latin",
                    engine = PpOcrV5Engine.ENGINE_ID,
                    modelId = PpOcrV5Engine.MODEL_ID,
                    status = OcrResultStatus.SUCCESS,
                    text = "Darjeeling First Flush Tea 450 INR"
                )
            )
        )

        // 2. VLM writes description + category + extracted markdown ("Kolkata")
        aiStore.saveAnalysis(
            AiMediaAnalysis(
                mediaUri = receiptUri,
                title = "Tea Shop Bill",
                description = "Paper receipt photographed on a wooden table in Kolkata.",
                tags = listOf("Receipt", "Tea"),
                suggestedCollection = "Receipts",
                category = "receipt",
                detectedLanguages = listOf("en"),
                extractedTextMarkdown = "| Item | Price |\n| Darjeeling Tea | 450 |"
            )
        )

        // 3. Zero-shot embedding writes "Document"
        embeddingStore.saveMediaEmbedding(
            mediaUri = receiptUri,
            modelId = VisionEmbeddingModel.SIGLIP2_BASE_224.id,
            embedding = floatArrayOf(1f, 0f, 0f, 0f),
            zeroShotTags = listOf("Document", "Receipt")
        )

        // Cross-source query combining OCR word ("Darjeeling") + VLM description word ("Kolkata")
        val unifiedHits = unifiedIndex.search("Darjeeling Kolkata")
        assertTrue("Unified FTS5 must match cross-source OCR + VLM terms", unifiedHits.containsKey(receiptUri))

        // Verify SearchEngine surfaces the cross-source match cleanly.
        val media = listOf(
            MediaItem(
                id = 10L,
                uri = receiptUri,
                name = "IMG_9001.JPG",
                mimeType = "image/jpeg",
                dateAddedSeconds = 200L,
                dateTakenMillis = 200_000L,
                sizeBytes = 2048L,
                width = 100,
                height = 100,
                relativePath = "DCIM/Camera",
                isVideo = false
            ),
            MediaItem(
                id = 11L,
                uri = photoUri,
                name = "IMG_9002.JPG",
                mimeType = "image/jpeg",
                dateAddedSeconds = 201L,
                dateTakenMillis = 201_000L,
                sizeBytes = 2048L,
                width = 100,
                height = 100,
                relativePath = "DCIM/Camera",
                isVideo = false
            )
        )
        val result = SearchEngine(context).searchMedia(
            query = "Darjeeling Kolkata",
            media = media,
            filter = SearchFilterState(),
            sortMode = SearchSortMode.RELEVANCE,
            customAlbums = emptyList(),
            customTagsMap = emptyMap(),
            customPeopleMap = emptyMap(),
            favourites = emptySet()
        )
        assertEquals(listOf(receiptUri), result.items.map { it.uri })
    }
}
