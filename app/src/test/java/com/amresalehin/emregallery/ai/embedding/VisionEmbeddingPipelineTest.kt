package com.amresalehin.emregallery.ai.embedding

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.data.SearchEngine
import com.amresalehin.emregallery.data.SearchFilterState
import com.amresalehin.emregallery.data.SearchSortMode
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VisionEmbeddingPipelineTest {

    private lateinit var context: Context
    private lateinit var store: VisionEmbeddingStore

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        store = VisionEmbeddingStore.getInstance(context)
        store.clearAll()
        VisionEmbeddingEngine.customBackend = null
    }

    @After
    fun tearDown() {
        VisionEmbeddingEngine.customBackend = null
        store.clearAll()
    }

    @Test
    fun indexesPhotosAssignsZeroShotTagsAndSearchesOfflinePast120Items() = runBlocking {
        // 4D unit-axis semantic space: [0]=sunset/beach, [1]=receipt/document, [2]=food, [3]=other
        val fakeBackend = object : VisionEmbeddingBackend {
            override fun isAvailable(context: Context, model: VisionEmbeddingModel): Boolean = true

            override fun encodeImage(context: Context, bitmap: Bitmap, model: VisionEmbeddingModel): FloatArray {
                val px = bitmap.getPixel(0, 0)
                val r = Color.red(px)
                val g = Color.green(px)
                val b = Color.blue(px)
                return when {
                    r > 200 && g < 100 -> floatArrayOf(0.95f, 0.05f, 0.05f, 0.0f) // Sunset/Beach
                    g > 200 && r < 100 -> floatArrayOf(0.05f, 0.95f, 0.05f, 0.0f) // Receipt/Document
                    else -> floatArrayOf(0.0f, 0.0f, 0.1f, 0.99f)                 // Other
                }
            }

            override fun encodeText(context: Context, text: String, model: VisionEmbeddingModel): FloatArray {
                val lower = text.lowercase()
                return when {
                    "sunset" in lower || "beach" in lower -> floatArrayOf(1f, 0f, 0f, 0f)
                    "receipt" in lower || "document" in lower -> floatArrayOf(0f, 1f, 0f, 0f)
                    "food" in lower -> floatArrayOf(0f, 0f, 1f, 0f)
                    else -> floatArrayOf(0f, 0f, 0f, 1f)
                }
            }
        }
        VisionEmbeddingEngine.customBackend = fakeBackend

        val sunsetFile = createSolidPng(File(context.cacheDir, "img_001.png"), Color.rgb(240, 40, 20))
        val receiptFile = createSolidPng(File(context.cacheDir, "img_002.png"), Color.rgb(20, 240, 40))
        val sunsetUri = Uri.fromFile(sunsetFile).toString()
        val receiptUri = Uri.fromFile(receiptFile).toString()

        try {
            val sunsetTags = VisionEmbeddingEngine.indexImage(
                context = context,
                uri = Uri.fromFile(sunsetFile),
                model = VisionEmbeddingModel.SIGLIP2_BASE_224,
                store = store,
                tagBank = listOf("Sunset", "Beach", "Receipt", "Food")
            )
            assertTrue(sunsetTags.orEmpty().contains("Sunset"))
            assertTrue(sunsetTags.orEmpty().contains("Beach"))
            assertFalse(sunsetTags.orEmpty().contains("Receipt"))

            val receiptTags = VisionEmbeddingEngine.indexImage(
                context = context,
                uri = Uri.fromFile(receiptFile),
                model = VisionEmbeddingModel.SIGLIP2_BASE_224,
                store = store,
                tagBank = listOf("Sunset", "Beach", "Receipt", "Food")
            )
            assertTrue(receiptTags.orEmpty().contains("Receipt"))

            // Insert 140 background vectors to verify offline vector search scales beyond 120 items.
            for (i in 1..140) {
                store.saveMediaEmbedding(
                    mediaUri = "content://media/external/images/media/bg_$i",
                    modelId = VisionEmbeddingModel.SIGLIP2_BASE_224.id,
                    embedding = floatArrayOf(0f, 0f, 0f, 1f)
                )
            }

            val hits = VisionEmbeddingEngine.semanticSearch(
                context = context,
                query = "sunset at the beach",
                model = VisionEmbeddingModel.SIGLIP2_BASE_224,
                store = store,
                minScore = 0.5f
            )
            assertEquals(listOf(sunsetUri), hits.keys.toList())

            // Verify SearchEngine finds unanalyzed photos purely via local vector similarity.
            val media = listOf(
                MediaItem(
                    id = 1L,
                    uri = sunsetUri,
                    name = "IMG_8831.JPG",
                    mimeType = "image/png",
                    dateAddedSeconds = 100L,
                    dateTakenMillis = 100_000L,
                    sizeBytes = 1024L,
                    width = 16,
                    height = 16,
                    relativePath = "DCIM/Camera",
                    isVideo = false
                ),
                MediaItem(
                    id = 2L,
                    uri = receiptUri,
                    name = "IMG_8832.JPG",
                    mimeType = "image/png",
                    dateAddedSeconds = 101L,
                    dateTakenMillis = 101_000L,
                    sizeBytes = 1024L,
                    width = 16,
                    height = 16,
                    relativePath = "DCIM/Camera",
                    isVideo = false
                )
            )
            val searchResult = SearchEngine(context).searchMedia(
                query = "sunset at the beach",
                media = media,
                filter = SearchFilterState(),
                sortMode = SearchSortMode.RELEVANCE,
                customAlbums = emptyList(),
                customTagsMap = emptyMap(),
                customPeopleMap = emptyMap(),
                favourites = emptySet()
            )
            assertEquals(listOf(sunsetUri), searchResult.items.map { it.uri })
        } finally {
            sunsetFile.delete()
            receiptFile.delete()
        }
    }

    private fun createSolidPng(file: File, color: Int): File {
        val bmp = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(color)
        FileOutputStream(file).use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        bmp.recycle()
        return file
    }
}
