package com.amresalehin.emregallery.ai.rag

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.amresalehin.emregallery.ai.embeddings.MediaKnowledgeDocumentBuilder
import com.amresalehin.emregallery.ai.embeddings.MediaKnowledgeStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import com.amresalehin.emregallery.ai.agent.*
import com.amresalehin.emregallery.notes.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AnythingLlmKnowledgeIndexingTest {

    @Test
    fun structuredChunkerPreservesHeadingsAndPdfPages() {
        val sample = """
            # Cardiovascular Physiology
            ## Cardiac Output
            Cardiac output equals heart rate multiplied by stroke volume. Preload, afterload, and contractility govern stroke volume.

            --- Page 2 ---
            ## Frank-Starling Mechanism
            Increased venous return stretches ventricular myocytes and increases sarcomere overlap, augmenting systolic ejection force.
        """.trimIndent()

        val doc = MediaKnowledgeDocumentBuilder.buildForFile(
            canonicalUri = "note:///vault/cardio.md",
            fileName = "cardio.md",
            extractedText = sample,
            chunkWordLimit = 80,
            chunkWordOverlap = 15,
            maxChunks = 32
        )

        assertEquals("cardio.md", doc.title)
        assertTrue(doc.chunks.size >= 2)
        assertTrue(doc.chunks.any { it.contains("<document_metadata>") && it.contains("section: Cardiovascular Physiology > Cardiac Output") })
        assertTrue(doc.chunks.any { it.contains("section: Page 2 · Cardiovascular Physiology > Frank-Starling Mechanism") })

        val pageLabel = VaultGroundedQaEngine.extractSectionLabel(
            doc.chunks.first { it.contains("Frank-Starling") },
            chunkIndex = 1
        )
        assertNotNull(pageLabel)
        assertTrue(pageLabel!!.contains("Page 2"))
    }

    @Test
    fun fts4LexicalSearchFingerprintsAndDocumentInventoryWorkEndToEnd() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = MediaKnowledgeStore.getInstance(context)
        store.clearAll()

        val doc1 = MediaKnowledgeDocumentBuilder.buildForFile(
            canonicalUri = "file:///vault/sarkaria.pdf",
            fileName = "sarkaria.pdf",
            extractedText = "--- Page 1 ---\nThe Sarkaria Commission examined centre-state relations and Governor discretionary powers under Article 356.",
            chunkWordLimit = 120,
            chunkWordOverlap = 20
        )
        val doc2 = MediaKnowledgeDocumentBuilder.buildForFile(
            canonicalUri = "note:///vault/espresso.md",
            fileName = "espresso.md",
            extractedText = "# Espresso Extraction\nDialing in a 1:2 ratio at 9 bars with medium roast beans.",
            chunkWordLimit = 120,
            chunkWordOverlap = 20
        )

        val unitVec = floatArrayOf(1f, 0f, 0f, 0f)
        store.saveDocumentWithEmbeddings(
            doc = doc1,
            chunkEmbeddings = List(doc1.chunks.size) { unitVec },
            modelId = "test-model",
            fileFingerprint = "4096:1700000000",
            docTitle = "sarkaria.pdf"
        )
        store.saveDocumentWithEmbeddings(
            doc = doc2,
            chunkEmbeddings = List(doc2.chunks.size) { unitVec },
            modelId = "test-model",
            fileFingerprint = "1024:1700000100",
            docTitle = "espresso.md"
        )

        val fingerprints = store.getIndexedFingerprints("test-model")
        assertEquals("4096:1700000000", fingerprints["file:///vault/sarkaria.pdf"])

        val lexicalHits = store.searchLexicalChunks(
            query = "Sarkaria Article 356",
            modelId = "test-model",
            limit = 5
        )
        assertTrue(lexicalHits.isNotEmpty())
        assertEquals("file:///vault/sarkaria.pdf", lexicalHits.first().mediaUri)

        val fullText = store.getDocumentFullText("file:///vault/sarkaria.pdf", "test-model")
        assertNotNull(fullText)
        assertTrue(fullText!!.contains("Article 356"))

        val listed = store.listIndexedDocuments("test-model", onlyFilesAndNotes = true)
        assertEquals(2, listed.size)

        store.deleteDocument("file:///vault/sarkaria.pdf")
        assertEquals(1, store.listIndexedDocuments("test-model", onlyFilesAndNotes = true).size)
        assertTrue(store.searchLexicalChunks("Sarkaria", modelId = "test-model").isEmpty())

        store.clearAll()
    }

    @Test
    fun mmrDiversityFilterDropsNearDuplicateOverlappingChunks() {
        val c1 = GroundedContextChunk(
            sourceUri = "file:///a.pdf",
            title = "a.pdf",
            text = "Renin converts angiotensinogen to angiotensin I in the bloodstream during hypotension.",
            score = 0.90f,
            chunkIndex = 0
        )
        val c2Duplicate = GroundedContextChunk(
            sourceUri = "file:///a.pdf",
            title = "a.pdf",
            text = "Renin converts angiotensinogen to angiotensin I in the bloodstream during hypotension episodes.",
            score = 0.88f,
            chunkIndex = 1
        )
        val c3Distinct = GroundedContextChunk(
            sourceUri = "file:///b.pdf",
            title = "b.pdf",
            text = "Aldosterone acts on principal cells of the collecting duct to increase sodium reabsorption.",
            score = 0.75f,
            chunkIndex = 0
        )

        val selected = VaultGroundedQaEngine.selectDiverseChunks(
            ranked = listOf(c1, c2Duplicate, c3Distinct),
            limit = 2
        )
        assertEquals(2, selected.size)
        assertEquals("file:///a.pdf", selected[0].sourceUri)
        assertEquals("file:///b.pdf", selected[1].sourceUri)
    }

    @Test
    fun workspaceDocumentContainerizationPinningAndRerankerSettingsPersist() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val wsStore = VaultWorkspaceStore.getInstance(context)
        val ws = wsStore.saveWorkspace(
            name = "Cardiology Notes",
            similarityThreshold = 0f,
            chatMode = VaultWorkspace.MODE_QUERY,
            topN = 6,
            vectorSearchMode = VaultWorkspace.SEARCH_MODE_RERANK,
            queryRefusalResponse = "Not found in Cardiology workspace."
        )
        assertEquals(6, ws.topN)
        assertEquals(0f, ws.similarityThreshold, 0.001f)
        assertTrue(ws.usesReranker)
        assertEquals("Not found in Cardiology workspace.", ws.effectiveQueryRefusalResponse)

        wsStore.attachDocumentsToWorkspace(
            ws.id,
            listOf("file:///vault/cardio.pdf" to "cardio.pdf", "note:///vault/ecg.md" to "ecg.md")
        )
        assertEquals(2, wsStore.listWorkspaceDocuments(ws.id).size)

        wsStore.setDocumentPinned(ws.id, "file:///vault/cardio.pdf", true)
        assertEquals(setOf("file:///vault/cardio.pdf"), wsStore.getPinnedDocumentUris(ws.id))

        wsStore.detachDocumentFromWorkspace(ws.id, "note:///vault/ecg.md")
        assertEquals(1, wsStore.listWorkspaceDocuments(ws.id).size)

        wsStore.deleteWorkspace(ws.id)
    }

    @Test
    fun rerankerFallbackRanksExactAndProximalMatchesHighest() {
        val high = com.amresalehin.emregallery.ai.embeddings.OnDeviceReranker.fallbackScore(
            query = "Frank-Starling mechanism",
            passage = "The Frank-Starling mechanism states that stroke volume increases with preload."
        )
        val low = com.amresalehin.emregallery.ai.embeddings.OnDeviceReranker.fallbackScore(
            query = "Frank-Starling mechanism",
            passage = "Espresso extraction depends on grind size and brew temperature."
        )
        assertTrue(high > low && high > 0.5f)
    }
}
