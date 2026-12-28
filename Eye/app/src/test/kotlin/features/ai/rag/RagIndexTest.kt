package com.amresalehin.emregallery.ai.rag

import com.amresalehin.emregallery.ai.embeddings.MediaKnowledgeDocumentBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import com.amresalehin.emregallery.ai.agent.*
import com.amresalehin.emregallery.notes.*

class UnifiedKnowledgeAndCompactorTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun pathContainmentAndIgnoredDirectories_preventFileBrainPitfalls() {
        assertTrue(UnifiedKnowledgeIndexer.isPathInsideRoot("/docs/sub/a.md", "/docs"))
        assertFalse(UnifiedKnowledgeIndexer.isPathInsideRoot("/docs_archive/a.md", "/docs"))
        assertTrue(UnifiedKnowledgeIndexer.isIgnoredDirectoryName(".git"))
        assertTrue(UnifiedKnowledgeIndexer.isIgnoredDirectoryName(".ts"))
        assertTrue(UnifiedKnowledgeIndexer.isIgnoredDirectoryName("node_modules"))
        assertFalse(UnifiedKnowledgeIndexer.isIgnoredDirectoryName("Notes"))

        val f = File(tempFolder.root, "study.md").apply { writeText("Hello PKM") }
        val fp = UnifiedKnowledgeIndexer.fastFingerprint(f)
        assertTrue(UnifiedKnowledgeIndexer.evaluateFileForIndexing(f, null).shouldIndex)
        assertFalse(UnifiedKnowledgeIndexer.evaluateFileForIndexing(f, fp).shouldIndex)
    }

    @Test
    fun buildForFile_enforcesMaxChunkCapAndTypedUris() {
        val hugeText = (1..2000).joinToString(" ") { "word$it" }
        val uri = KnowledgeUri.forNote("/storage/emulated/0/EmreVault/notes/huge.md")
        assertEquals(KnowledgeKind.NOTE, KnowledgeUri.kindOf(uri))

        val doc = MediaKnowledgeDocumentBuilder.buildForFile(
            canonicalUri = uri,
            fileName = "huge.md",
            extractedText = hugeText,
            tags = listOf("study"),
            chunkWordLimit = 80,
            chunkWordOverlap = 15,
            maxChunks = 5
        )
        assertEquals(5, doc.chunks.size)
        assertTrue(doc.fullText.contains("Tags: study"))
    }

    @Test
    fun rrfFusion_boostsItemsPresentInBothLexicalAndSemanticRankings() {
        val lex = listOf(
            UnifiedKnowledgeHit("note:///a.md", KnowledgeKind.NOTE, "a.md", "match a", 0f),
            UnifiedKnowledgeHit("file:///b.pdf", KnowledgeKind.FILE, "b.pdf", "match b", 0f)
        )
        val sem = listOf(
            UnifiedKnowledgeHit("file:///b.pdf", KnowledgeKind.FILE, "b.pdf", "", 0f),
            UnifiedKnowledgeHit("content://media/1", KnowledgeKind.MEDIA, "1.jpg", "ocr hit", 0f)
        )
        val fused = UnifiedKnowledgeIndexer.fuseLexicalAndSemantic(lex, sem)
        assertEquals("file:///b.pdf", fused.first().uri)
        assertEquals(2, fused.first().lexicalRank)
        assertEquals(1, fused.first().semanticRank)
    }

    @Test
    fun contextCompactor_scalesByRamAndEnforcesPromptBudget() {
        assertEquals(512, ContextCompactor.recommendContextWindowTokens(3L * 1024 * 1024 * 1024))
        assertEquals(1024, ContextCompactor.recommendContextWindowTokens(5L * 1024 * 1024 * 1024))
        assertEquals(2048, ContextCompactor.recommendContextWindowTokens(8L * 1024 * 1024 * 1024))

        val longChunk = "Sentence. ".repeat(400)
        val prompt = ContextCompactor.buildGroundedPrompt(
            userQuery = "Summarize key criteria",
            rankedChunks = listOf(
                GroundedContextChunk("note:///1.md", "Cardio", longChunk, 0.91f),
                GroundedContextChunk("note:///2.md", "Renal", longChunk, 0.85f)
            ),
            contextWindowTokens = 1024,
            requestedMaxPredictTokens = 256
        )
        assertTrue(prompt.formattedPrompt.contains("[CONTEXT_START]"))
        assertTrue(prompt.formattedPrompt.contains("[CONTEXT_END]"))
        assertTrue(prompt.includedCitations.isNotEmpty())
        assertTrue(prompt.estimatedTokens < 1024)
    }

    @Test
    fun contextCompactor_includesBoundedConversationHistory() {
        val prompt = ContextCompactor.buildGroundedPrompt(
            userQuery = "What about side effects?",
            rankedChunks = listOf(
                GroundedContextChunk("note:///1.md", "Pharmacology", "ACE inhibitors can cause dry cough and hyperkalemia.", 0.92f)
            ),
            contextWindowTokens = 1024,
            requestedMaxPredictTokens = 256,
            conversationHistory = listOf(
                "What is first-line for hypertension?" to "ACE inhibitors are first-line [1].",
                "Any contraindications?" to "Avoid in pregnancy and bilateral renal artery stenosis [1]."
            )
        )
        assertTrue(prompt.formattedPrompt.contains("[CONTEXT_START]"))
        assertTrue(prompt.formattedPrompt.contains("[CONVERSATION_HISTORY]"))
        assertTrue(prompt.formattedPrompt.contains("User: Any contraindications?"))
        assertTrue(prompt.formattedPrompt.contains("What about side effects?"))
        assertTrue(prompt.estimatedTokens < 1024)
    }

    @Test
    fun sectionLabelExtractionAndContextFormatting_supportPassageCitations() {
        assertEquals("Page 4", VaultGroundedQaEngine.extractSectionLabel("[Page 4]\nRenal physiology notes", 2))
        assertEquals("Mechanism", VaultGroundedQaEngine.extractSectionLabel("## Mechanism\nBlocks ACE enzyme", 1))
        assertEquals("Part 3", VaultGroundedQaEngine.extractSectionLabel("Plain continuation passage", 2))
        assertNull(VaultGroundedQaEngine.extractSectionLabel("Opening paragraph", 0))

        val prompt = ContextCompactor.buildGroundedPrompt(
            userQuery = "Explain page 4",
            rankedChunks = listOf(
                GroundedContextChunk(
                    sourceUri = "file:///lecture.pdf",
                    title = "lecture.pdf",
                    text = "[Page 4] Glomerular filtration rate depends on Starling forces.",
                    score = 0.94f,
                    chunkIndex = 3,
                    sectionLabel = "Page 4"
                )
            )
        )
        assertTrue(prompt.formattedPrompt.contains("Context 1 (lecture.pdf · Page 4):"))
    }

    @Test
    fun parseActionsFromAnswer_extractsDirectivesAndCleansProse() {
        val raw = "ACE inhibitors reduce efferent arteriolar tone [1].\n" +
            "[ACTION:SAVE_NOTE|ACE Inhibitors Summary]\n" +
            "[ACTION:TAG_FILES|pharmacology, cardio]\n" +
            "[ACTION:DAILY_NOTE]"
        val (clean, actions) = VaultAssistantActions.parseActionsFromAnswer(raw)
        assertEquals("ACE inhibitors reduce efferent arteriolar tone [1].", clean)
        assertEquals(3, actions.size)
        assertEquals(VaultActionType.SAVE_AS_NOTE, actions[0].type)
        assertEquals("ACE Inhibitors Summary", actions[0].payload)
        assertEquals(VaultActionType.TAG_CITED_FILES, actions[1].type)
        assertEquals("pharmacology,cardio", actions[1].payload)
        assertEquals(VaultActionType.APPEND_TO_DAILY, actions[2].type)
    }
}
