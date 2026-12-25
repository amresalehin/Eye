package com.amresalehin.emregallery.intelligence.ocr

import android.content.Context
import android.database.sqlite.SQLiteDatabase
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

    @Test
    fun fts5RanksMoreRelevantDocumentsFirstAndSupportsMultilingualPrefix() {
        index.save("content://media/item/10", "General note mentioning invoice once among many unrelated words")
        index.save("content://media/item/11", "Invoice total invoice summary invoice receipt")
        index.save("content://media/item/12", "বাংলা রসিদ মোট ৫০০ টাকা")

        val ranked = index.searchUris("invoice").toList()
        assertEquals(listOf("content://media/item/11", "content://media/item/10"), ranked)
        assertTrue(index.searchUris("রসিদ").contains("content://media/item/12"))
    }

    @Test
    fun upgradesV3Fts4IndexToV4Fts5AndPreservesExistingDocuments() {
        index.close()
        context.deleteDatabase("ocr_search.db")
        val dbFile = context.getDatabasePath("ocr_search.db")
        dbFile.parentFile?.mkdirs()

        SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { v3Db ->
            v3Db.execSQL(
                """
                CREATE TABLE ocr_search_documents (
                    uri TEXT PRIMARY KEY NOT NULL,
                    text TEXT NOT NULL DEFAULT ''
                )
                """.trimIndent()
            )
            v3Db.execSQL(
                """
                CREATE VIRTUAL TABLE ocr_search_fts USING fts4(
                    uri,
                    text,
                    notindexed=uri,
                    tokenize=unicode61 "remove_diacritics=2",
                    prefix='1,2,3,4,5'
                )
                """.trimIndent()
            )
            v3Db.execSQL(
                "INSERT INTO ocr_search_documents(rowid, uri, text) VALUES (1, 'content://media/legacy/1', 'Boarding pass Kolkata to Delhi')"
            )
            v3Db.execSQL(
                "INSERT INTO ocr_search_fts(rowid, uri, text) VALUES (1, 'content://media/legacy/1', 'Boarding pass Kolkata to Delhi')"
            )
            v3Db.version = 3
        }

        val upgraded = OcrSearchIndex(context)
        try {
            assertEquals(setOf("content://media/legacy/1"), upgraded.searchUris("Kolkata"))
            assertEquals(setOf("content://media/legacy/1"), upgraded.searchUris("board"))
        } finally {
            upgraded.close()
        }
    }

    @Test
    fun searchHandlesReservedFtsKeywordsAndIndicCombiningMarksSafely() {
        index.save("content://media/item/20", "Not a receipt OR invoice AND summary")
        index.save("content://media/item/21", "কলকাতা বিলের রসিদ")

        assertTrue(index.searchUris("not or and").contains("content://media/item/20"))
        assertTrue(index.searchUris("কলকাতা").contains("content://media/item/21"))
        val snippets = index.searchSnippets("invoice")
        assertTrue(snippets.containsKey("content://media/item/20"))
    }
}
