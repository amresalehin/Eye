package com.amresalehin.emregallery.intelligence.ocr

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OcrLanguageResultCacheTest {
    private lateinit var context: Context
    private val uri = Uri.parse("content://media/external/images/media/ocr-language-test")

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        // Close process-wide SQLite helpers before deleting their databases. Otherwise
        // later tests can keep querying an unlinked file through a stale helper instance.
        OcrResultStore.resetInstanceForRestore()
        OcrSearchIndex.resetInstanceForRestore()
        context.deleteDatabase("ocr_results.db")
        context.deleteDatabase("ocr_search.db")
        TesseractOcr.clearCachedResults(context)
    }

    @Test
    fun storesLanguageResultsSeparatelyAndTracksSelectionCoverage() {
        TesseractOcr.saveCachedResults(context, uri, listOf(
            OcrLanguageResult("ben", "Bengali", "tesseract", OcrResultStatus.SUCCESS, "বাংলা লেখা", modelId = "fast"),
            OcrLanguageResult("eng", "English", "tesseract", OcrResultStatus.EMPTY, modelId = "fast")
        ))
        val loaded = TesseractOcr.readCachedResults(context, uri)
        assertEquals(2, loaded.size)
        assertEquals("বাংলা লেখা", loaded.first { it.languageCode == "ben" }.text)
        assertEquals(OcrResultStatus.EMPTY, loaded.first { it.languageCode == "eng" }.status)
        assertTrue(TesseractOcr.hasCachedResultsForSelection(context, uri, "tesseract", listOf("ben", "eng"), "fast"))
        assertFalse(TesseractOcr.hasCachedResultsForSelection(context, uri, "tesseract", listOf("ben", "hin"), "fast"))
    }


    @Test
    fun viewerSelectionShowsOnlyTheSelectedEngineModelAndLanguage() {
        val cached = listOf(
            OcrLanguageResult("ben", "Bengali", "tesseract", OcrResultStatus.SUCCESS, "Bengali fast", modelId = "fast"),
            OcrLanguageResult("eng", "English", "tesseract", OcrResultStatus.SUCCESS, "English fast", modelId = "fast"),
            OcrLanguageResult("ben", "Bengali", "tesseract", OcrResultStatus.SUCCESS, "Bengali best", modelId = "best"),
            OcrLanguageResult("latin", "Latin", "google_mlkit", OcrResultStatus.SUCCESS, "ML Kit Latin", modelId = ""),
            OcrLanguageResult("en", "English", "pp_ocrv5", OcrResultStatus.SUCCESS, "PP OCR English", modelId = "official_v5")
        )

        val selected = filterOcrLanguageResults(
            results = cached,
            engineId = "tesseract",
            modelId = "fast",
            languageCodes = setOf("eng")
        )

        assertEquals(1, selected.size)
        assertEquals("English fast", selected.single().text)
        assertEquals("eng", selected.single().languageCode)
    }

    @Test
    fun viewerSelectionDoesNotFallBackWhenNoLanguageIsSelected() {
        val cached = listOf(
            OcrLanguageResult("ben", "Bengali", "tesseract", OcrResultStatus.SUCCESS, "Bengali", modelId = "fast")
        )

        assertTrue(
            filterOcrLanguageResults(
                results = cached,
                engineId = "tesseract",
                modelId = "fast",
                languageCodes = emptySet()
            ).isEmpty()
        )
    }

    @Test
    fun deepReadSelectionShowsOnlyTheSelectedModel() {
        val cached = listOf(
            OcrLanguageResult("markdown", "Deep Read GLM", "deep_read_vlm", OcrResultStatus.SUCCESS, "GLM output", modelId = "glm_ocr_0_9b_q4_k_m"),
            OcrLanguageResult("markdown", "Deep Read Paddle", "deep_read_vlm", OcrResultStatus.SUCCESS, "Paddle output", modelId = "paddleocr_vl_1_6_q4_k_m")
        )

        val selected = filterOcrLanguageResults(
            results = cached,
            engineId = "deep_read_vlm",
            modelId = "paddleocr_vl_1_6_q4_k_m",
            languageCodes = setOf("markdown")
        )

        assertEquals(1, selected.size)
        assertEquals("Paddle output", selected.single().text)
    }

    @Test
    fun searchIndexesSuccessfulTextAcrossSeparateLanguages() {
        TesseractOcr.saveCachedResults(context, uri, listOf(
            OcrLanguageResult("ben", "Bengali", "tesseract", OcrResultStatus.SUCCESS, "বাংলা নথি", modelId = "fast"),
            OcrLanguageResult("eng", "English", "tesseract", OcrResultStatus.SUCCESS, "Receipt total 500", modelId = "fast")
        ))
        assertTrue(TesseractOcr.searchCachedResults(context, "Receipt").contains(uri.toString()))
        assertTrue(TesseractOcr.searchCachedResults(context, "নথি").contains(uri.toString()))
    }


    @Test
    fun rerunningOneOcrPartitionPreservesOtherEnginesModelsAndLanguages() {
        TesseractOcr.saveCachedResults(context, uri, listOf(
            OcrLanguageResult("ben", "Bengali", "tesseract", OcrResultStatus.SUCCESS, "প্রথম বাংলা ফলাফল", modelId = "fast"),
            OcrLanguageResult("eng", "English", "tesseract", OcrResultStatus.SUCCESS, "Fast English receipt", modelId = "fast"),
            OcrLanguageResult("ben", "Bengali", "tesseract", OcrResultStatus.SUCCESS, "Best Bengali result", modelId = "best"),
            OcrLanguageResult("latin", "Latin", "google_mlkit", OcrResultStatus.SUCCESS, "ML Kit Latin result", modelId = "default")
        ))

        // A later run for the same engine/model/language replaces only that exact record.
        TesseractOcr.saveCachedResults(context, uri, listOf(
            OcrLanguageResult("ben", "Bengali", "tesseract", OcrResultStatus.SUCCESS, "দ্বিতীয় বাংলা ফলাফল", modelId = "fast")
        ))

        val afterRerun = TesseractOcr.readCachedResults(context, uri)
        assertEquals(4, afterRerun.size)
        assertEquals(
            "দ্বিতীয় বাংলা ফলাফল",
            afterRerun.single { it.engine == "tesseract" && it.modelId == "fast" && it.languageCode == "ben" }.text
        )
        assertEquals(
            "Best Bengali result",
            afterRerun.single { it.engine == "tesseract" && it.modelId == "best" && it.languageCode == "ben" }.text
        )
        assertEquals(
            "ML Kit Latin result",
            afterRerun.single { it.engine == "google_mlkit" && it.languageCode == "latin" }.text
        )

        // Reindexing one selected partition must not clear the other model or engine.
        val deleted = TesseractOcr.clearCachedResultsForSelection(
            context = context,
            mediaUris = listOf(uri.toString()),
            engine = "tesseract",
            modelId = "fast",
            languageCodes = listOf("ben", "eng")
        )
        assertEquals(2, deleted)

        val afterSelectionClear = TesseractOcr.readCachedResults(context, uri)
        assertEquals(2, afterSelectionClear.size)
        assertTrue(afterSelectionClear.any {
            it.engine == "tesseract" && it.modelId == "best" && it.languageCode == "ben"
        })
        assertTrue(afterSelectionClear.any {
            it.engine == "google_mlkit" && it.languageCode == "latin"
        })
        assertTrue(TesseractOcr.searchCachedResults(context, "Fast English receipt").isEmpty())
        assertTrue(TesseractOcr.searchCachedResults(context, "Best Bengali").contains(uri.toString()))
    }

    @Test
    fun persistsAndReadsBoundingBoxesAlongsideRecognizedText() {
        val boxes = listOf(
            OcrTextBox(
                text = "Total ₹450",
                points = listOf(
                    OcrPoint(0.10f, 0.20f),
                    OcrPoint(0.50f, 0.20f),
                    OcrPoint(0.50f, 0.28f),
                    OcrPoint(0.10f, 0.28f)
                ),
                confidence = 0.94f
            )
        )
        TesseractOcr.saveCachedResults(context, uri, listOf(
            OcrLanguageResult(
                languageCode = "latin",
                languageName = "Latin",
                engine = "google_mlkit",
                status = OcrResultStatus.SUCCESS,
                text = "Total ₹450",
                boxes = boxes
            )
        ))

        val loaded = TesseractOcr.readCachedResults(context, uri).single()
        assertTrue(loaded.hasBoxes)
        assertEquals(1, loaded.boxes.size)
        assertEquals("Total ₹450", loaded.boxes[0].text)
        assertEquals(4, loaded.boxes[0].points.size)
        assertEquals(0.10f, loaded.boxes[0].points[0].x, 0.0001f)
        assertEquals(0.28f, loaded.boxes[0].points[2].y, 0.0001f)
        assertEquals(0.94f, loaded.boxes[0].confidence, 0.0001f)
    }

    @Test
    fun upgradesV1OcrResultsDatabaseToV2WithoutLosingExistingRows() {
        val dbName = "ocr_results_v1_upgrade_test.db"
        context.deleteDatabase(dbName)
        val dbFile = context.getDatabasePath(dbName)
        dbFile.parentFile?.mkdirs()

        SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { v1Db ->
            v1Db.execSQL(
                """
                CREATE TABLE ocr_results (
                    media_uri TEXT NOT NULL,
                    engine_id TEXT NOT NULL,
                    model_id TEXT NOT NULL DEFAULT '',
                    language_code TEXT NOT NULL,
                    language_name TEXT NOT NULL,
                    status TEXT NOT NULL,
                    recognized_text TEXT NOT NULL DEFAULT '',
                    error_message TEXT,
                    updated_at INTEGER NOT NULL,
                    PRIMARY KEY(media_uri, engine_id, model_id, language_code)
                )
                """.trimIndent()
            )
            v1Db.execSQL(
                """
                INSERT INTO ocr_results(
                    media_uri, engine_id, model_id, language_code, language_name,
                    status, recognized_text, error_message, updated_at
                ) VALUES (
                    'content://media/v1/1', 'tesseract', 'fast', 'eng', 'English',
                    'SUCCESS', 'Legacy v1 invoice', NULL, 1000
                )
                """.trimIndent()
            )
            v1Db.version = 1
        }

        val upgradedStore = OcrResultStore(context, dbName)
        try {
            val legacyRows = upgradedStore.readForMedia("content://media/v1/1")
            assertEquals(1, legacyRows.size)
            assertEquals("Legacy v1 invoice", legacyRows[0].text)
            assertFalse(legacyRows[0].hasBoxes)

            val newBox = OcrTextBox(
                text = "Upgraded box",
                points = listOf(
                    OcrPoint(0f, 0f),
                    OcrPoint(0.4f, 0f),
                    OcrPoint(0.4f, 0.1f),
                    OcrPoint(0f, 0.1f)
                ),
                confidence = 0.99f
            )
            upgradedStore.upsert(
                "content://media/v1/1",
                listOf(
                    OcrLanguageResult(
                        languageCode = "latin",
                        languageName = "Latin",
                        engine = "google_mlkit",
                        status = OcrResultStatus.SUCCESS,
                        text = "Upgraded box",
                        boxes = listOf(newBox)
                    )
                )
            )
            val allRows = upgradedStore.readForMedia("content://media/v1/1")
            assertEquals(2, allRows.size)
            assertEquals(1, allRows.single { it.engine == "google_mlkit" }.boxes.size)
        } finally {
            upgradedStore.close()
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun clearCachedResultsForSelectionOnlyDeletesSuppliedMediaUris() {
        val folderAUri = Uri.parse("content://media/external/images/media/folder-a-1")
        val folderBUri = Uri.parse("content://media/external/images/media/folder-b-1")
        val resultA = OcrLanguageResult(
            languageCode = "eng",
            languageName = "English",
            engine = "tesseract",
            modelId = "fast",
            status = OcrResultStatus.SUCCESS,
            text = "Folder A receipt"
        )
        val resultB = OcrLanguageResult(
            languageCode = "eng",
            languageName = "English",
            engine = "tesseract",
            modelId = "fast",
            status = OcrResultStatus.SUCCESS,
            text = "Folder B invoice"
        )
        TesseractOcr.saveCachedResults(context, folderAUri, listOf(resultA))
        TesseractOcr.saveCachedResults(context, folderBUri, listOf(resultB))

        val deleted = TesseractOcr.clearCachedResultsForSelection(
            context = context,
            mediaUris = listOf(folderAUri.toString()),
            engine = "tesseract",
            modelId = "fast",
            languageCodes = listOf("eng")
        )
        assertEquals(1, deleted)
        assertTrue(TesseractOcr.readCachedResults(context, folderAUri).isEmpty())
        val remainingB = TesseractOcr.readCachedResults(context, folderBUri)
        assertEquals(1, remainingB.size)
        assertEquals("Folder B invoice", remainingB.single().text)
    }

    @Test
    fun mediaUrisWithTextAndSyncEventsStayConsistentAcrossMutations() {
        val textUri = Uri.parse("content://media/external/images/media/sync-text-1")
        val emptyUri = Uri.parse("content://media/external/images/media/sync-empty-1")
        val versionBefore = OcrSyncEvents.dataVersion.value

        TesseractOcr.saveCachedResults(
            context,
            textUri,
            listOf(
                OcrLanguageResult(
                    languageCode = "latin",
                    languageName = "Latin",
                    engine = "google_mlkit",
                    status = OcrResultStatus.SUCCESS,
                    text = "Boarding pass 12A"
                )
            )
        )
        TesseractOcr.saveCachedResults(
            context,
            emptyUri,
            listOf(
                OcrLanguageResult(
                    languageCode = "latin",
                    languageName = "Latin",
                    engine = "google_mlkit",
                    status = OcrResultStatus.EMPTY,
                    text = ""
                )
            )
        )

        assertTrue(OcrSyncEvents.dataVersion.value > versionBefore)
        val withText = OcrResultStore.get(context).mediaUrisWithText()
        assertTrue(textUri.toString() in withText)
        assertFalse(emptyUri.toString() in withText)

        // Verify LRU cache invalidates immediately on update
        TesseractOcr.saveCachedResults(
            context,
            textUri,
            listOf(
                OcrLanguageResult(
                    languageCode = "latin",
                    languageName = "Latin",
                    engine = "google_mlkit",
                    status = OcrResultStatus.SUCCESS,
                    text = "Boarding pass 14F"
                )
            )
        )
        assertEquals("Boarding pass 14F", TesseractOcr.readCachedResults(context, textUri).single().text)
    }
}
