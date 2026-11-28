package com.amresalehin.emregallery.ocr

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OcrSearchIndexTest {

    private lateinit var context: Context
    private lateinit var index: OcrSearchIndex

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase("ocr_search.db")
        index = OcrSearchIndex(context)
    }

    @Test
    fun savedOcrTextCanBeSearchedWithoutOpeningEveryCacheFile() {
        index.save("content://media/item/1", "Everest Base Camp permit number 12345")
        index.save("content://media/item/2", "A beach sunset with palm trees")

        assertEquals(setOf("content://media/item/1"), index.searchUris("Everest permit"))
        assertTrue(index.searchUris("palm").contains("content://media/item/2"))
        assertTrue(index.searchUris("unmatched").isEmpty())
    }

    @Test
    fun updatingOcrTextRemovesOldSearchTerms() {
        val uri = "content://media/item/3"
        index.save(uri, "old recognized text")
        index.save(uri, "new recognized receipt")

        assertTrue(index.searchUris("old").isEmpty())
        assertEquals(setOf(uri), index.searchUris("receipt"))
    }
}
