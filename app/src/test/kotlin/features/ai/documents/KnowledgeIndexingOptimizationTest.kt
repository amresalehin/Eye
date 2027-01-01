package com.amresalehin.emre.ai.documents

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.amresalehin.emre.ai.embeddings.MediaKnowledgeStore
import com.amresalehin.emre.files.explorer.FileContentSearchEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KnowledgeIndexingOptimizationTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("emre_pkm_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun pdfVisualCaptioning_defaultsToFalseAndPersists() {
        val defaults = KnowledgeIndexingSettings.load(context)
        assertFalse(defaults.pdfVisualCaptioningEnabled)

        KnowledgeIndexingSettings.savePdfVisualCaptioningEnabled(context, true)
        assertTrue(KnowledgeIndexingSettings.load(context).pdfVisualCaptioningEnabled)

        KnowledgeIndexingSettings.savePdfVisualCaptioningEnabled(context, false)
        assertFalse(KnowledgeIndexingSettings.load(context).pdfVisualCaptioningEnabled)
    }

    @Test
    fun skippedFingerprints_persistAndClearPerModel() {
        val store = MediaKnowledgeStore.getInstance(context)
        val modelA = "test-model-a"
        val modelB = "test-model-b"
        store.clearSkippedForModel(modelA)
        store.clearSkippedForModel(modelB)

        store.recordSkippedFingerprint("file:///tmp/empty.pdf", modelA, "1024:1700000000")
        store.recordSkippedFingerprint("file:///tmp/blank.txt", modelA, "512:1700000001")
        store.recordSkippedFingerprint("file:///tmp/other.pdf", modelB, "2048:1700000002")

        val skippedA = store.getSkippedFingerprints(modelA)
        assertEquals(2, skippedA.size)
        assertEquals("1024:1700000000", skippedA["file:///tmp/empty.pdf"])
        assertEquals("512:1700000001", skippedA["file:///tmp/blank.txt"])

        // Updating fingerprint for same URI replaces cleanly
        store.recordSkippedFingerprint("file:///tmp/empty.pdf", modelA, "4096:1700000099")
        assertEquals("4096:1700000099", store.getSkippedFingerprints(modelA)["file:///tmp/empty.pdf"])

        // Clearing modelA leaves modelB untouched
        store.clearSkippedForModel(modelA)
        assertTrue(store.getSkippedFingerprints(modelA).isEmpty())
        assertEquals(1, store.getSkippedFingerprints(modelB).size)

        store.clearSkippedForModel(modelB)
    }

    @Test
    fun extractTextForKnowledgeIndexing_readsPlainTextBeyond4MbWithoutArtificialCap() {
        val largeFile = tempFolder.newFile("large_notes.md")
        val line = "Knowledge indexing uncapped streaming verification line 0123456789.\n"
        val repeats = (5 * 1024 * 1024) / line.length + 10
        largeFile.bufferedWriter().use { writer ->
            repeat(repeats) {
                writer.write(line)
            }
            writer.write("TAIL_MARKER_END_OF_5MB_FILE")
        }
        assertTrue("Expected test file > 5MB", largeFile.length() > 5L * 1024L * 1024L)

        val extracted = FileContentSearchEngine.extractTextForKnowledgeIndexing(largeFile, "md")
        assertTrue("Extracted text should contain tail marker beyond 4MB", extracted.contains("TAIL_MARKER_END_OF_5MB_FILE"))
        assertTrue("Extracted text length should exceed 5MB", extracted.length > 5 * 1024 * 1024)
    }
}
