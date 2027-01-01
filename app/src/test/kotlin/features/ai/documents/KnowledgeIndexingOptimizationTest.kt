package com.amresalehin.emre.ai.documents

import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.amresalehin.emre.ai.embeddings.MediaKnowledgeDocumentBuilder
import com.amresalehin.emre.ai.embeddings.MediaKnowledgeStore
import com.amresalehin.emre.ai.research.ResearchContentChunker
import com.amresalehin.emre.files.explorer.FileContentSearchEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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

    @Test
    fun largeDocumentPreSplitting_chunks2MbDocumentQuicklyWithoutDataLoss() {
        val sb = StringBuilder(2_200_000)
        repeat(4_000) { idx ->
            sb.append("Paragraph ").append(idx)
                .append(": Detailed clinical and architectural knowledge record covering indexing pipelines, ")
                .append("incremental storage synchronization, and vector retrieval accuracy.\n\n")
        }
        sb.append("FINAL_2MB_TAIL_TOKEN_VERIFIED")
        val hugeText = sb.toString()
        assertTrue("Expected > 500KB input", hugeText.length > 500_000)

        val startMs = System.currentTimeMillis()
        val doc = MediaKnowledgeDocumentBuilder.buildForFile(
            canonicalUri = "file:///storage/emulated/0/Docs/manual.txt",
            fileName = "manual.txt",
            extractedText = hugeText,
            chunkWordLimit = 256
        )
        val elapsedMs = System.currentTimeMillis() - startMs

        assertTrue("Expected many chunks from large document", doc.chunks.size > 150)
        assertTrue("Last chunk should retain tail token", doc.chunks.last().contains("FINAL_2MB_TAIL_TOKEN_VERIFIED"))
        assertFalse("Should not be artificially truncated", doc.isTruncated)
        assertTrue("Pre-split chunking should complete rapidly (was ${elapsedMs}ms)", elapsedMs < 5_000L)
    }

    @Test
    fun plainTextPagePreSplitting_preservesPdfPageSectionsAndNormalizesSinglePass() {
        val runaway = "x".repeat(600)
        val rawPdfText = "--- Page 1 ---\r\nFirst page intro   with   spaces $runaway end.\r\n\r\n\r\n" +
            "--- Page 2 ---\r\nSecond page clinical findings.\u000CThird page via form feed."

        val doc = MediaKnowledgeDocumentBuilder.buildForFile(
            canonicalUri = "file:///storage/emulated/0/Docs/report.pdf",
            fileName = "report.pdf",
            extractedText = rawPdfText,
            chunkWordLimit = 128
        )

        assertEquals(3, doc.chunks.size)
        assertTrue(doc.chunks[0].contains("section: Page 1"))
        assertFalse(doc.chunks[0].contains(runaway))
        assertTrue(doc.chunks[1].contains("section: Page 2"))
        assertTrue(doc.chunks[2].contains("section: Page 3"))
        assertTrue(doc.chunks[2].contains("Third page via form feed."))
    }

    @Test
    fun preSplitLargeText_splitsAlongParagraphBoundariesWithinWindow() {
        val text = (1..200).joinToString("\n\n") { "Paragraph number $it with enough words to exceed segment size." }
        val segments = ResearchContentChunker.preSplitLargeText(text, targetSegmentChars = 1_024)
        assertTrue("Expected multiple pre-split segments", segments.size > 5)
        assertTrue("First segment should start with paragraph 1", segments.first().startsWith("Paragraph number 1"))
        assertTrue("Last segment should end with paragraph 200", segments.last().contains("Paragraph number 200"))
    }

    private fun writeZipFile(dir: File, name: String, entries: Map<String, String>): File {
        val file = File(dir, name)
        ZipOutputStream(FileOutputStream(file)).use { zos ->
            for ((entryName, content) in entries) {
                zos.putNextEntry(ZipEntry(entryName))
                zos.write(content.toByteArray(StandardCharsets.UTF_8))
                zos.closeEntry()
            }
        }
        return file
    }

    @Test
    fun structuralExtraction_splitsPdfPagesAndOcrPageMarkers() {
        val dir = kotlin.io.path.createTempDirectory("emre_struct_pdf").toFile()
        try {
            val pdfFile = File(dir, "clinical_guide.pdf")
            val pdfContent = """
                %PDF-1.4
                1 0 obj << /Type /Page /Contents 3 0 R >> endobj
                2 0 obj << /Type /Page /Contents 4 0 R >> endobj
                3 0 obj << /Length 42 >>
                stream
                BT (Cardiology first page summary) Tj ET
                endstream
                endobj
                4 0 obj << /Length 44 >>
                stream
                BT (Nephrology second page summary) Tj ET
                endstream
                endobj
                %%EOF
            """.trimIndent()
            pdfFile.writeBytes(pdfContent.toByteArray(StandardCharsets.ISO_8859_1))

            val extracted = FileContentSearchEngine.extractTextForKnowledgeIndexing(pdfFile, "pdf")
            assertTrue("Expected Page 1 marker", extracted.contains("--- Page 1 ---"))
            assertTrue("Expected Page 2 marker", extracted.contains("--- Page 2 ---"))

            val pdfChunks = ResearchContentChunker.chunkPlainText(extracted, "clinical_guide.pdf", maxTokens = 256)
            assertEquals(listOf("Page 1", "Page 2"), pdfChunks.map { it.heading })
            assertTrue(pdfChunks[0].raw.contains("Cardiology"))
            assertTrue(pdfChunks[1].raw.contains("Nephrology"))

            // Also verify legacy/OCR [Page N] markers split cleanly
            val ocrText = "[Page 1]\nScanned front page.\n\n[Page 2]\nScanned second page."
            val ocrChunks = ResearchContentChunker.chunkPlainText(ocrText, "scan.pdf", maxTokens = 256)
            assertEquals(listOf("Page 1", "Page 2"), ocrChunks.map { it.heading })
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun structuralExtraction_splitsPptxSlidesXlsxSheetsDocxSectionsAndEpubChapters() {
        val dir = kotlin.io.path.createTempDirectory("emre_struct_office").toFile()
        try {
            // 1. PowerPoint: numeric slide ordering (slide2 before slide10) + speaker notes
            val pptx = writeZipFile(
                dir,
                "roadmap.pptx",
                mapOf(
                    "ppt/slides/slide10.xml" to "<p:sld><a:t>Final Q4 outlook</a:t></p:sld>",
                    "ppt/slides/slide2.xml" to "<p:sld><a:t>Architecture overview</a:t></p:sld>",
                    "ppt/notesSlides/notesSlide2.xml" to "<p:notes><a:t>Mention latency gains</a:t></p:notes>"
                )
            )
            val pptxText = FileContentSearchEngine.extractTextForKnowledgeIndexing(pptx, "pptx")
            val pptxChunks = ResearchContentChunker.chunkPlainText(pptxText, "roadmap.pptx", maxTokens = 256)
            assertEquals(listOf("Slide 2", "Slide 10"), pptxChunks.map { it.heading })
            assertTrue(pptxChunks[0].raw.contains("Architecture overview"))
            assertTrue(pptxChunks[0].raw.contains("Mention latency gains"))
            assertTrue(pptxChunks[1].raw.contains("Final Q4 outlook"))

            // 2. Excel: real sheet names from workbook.xml + sharedStrings resolution
            val xlsx = writeZipFile(
                dir,
                "finance.xlsx",
                mapOf(
                    "xl/workbook.xml" to """<workbook><sheets><sheet name="Q1 Budget" sheetId="1"/><sheet name="Summary" sheetId="2"/></sheets></workbook>""",
                    "xl/sharedStrings.xml" to "<sst><si><t>Server Hosting</t></si><si><t>Total Spend</t></si></sst>",
                    "xl/worksheets/sheet1.xml" to """<worksheet><sheetData><row><c t="s"><v>0</v></c><c><v>1200</v></c></row></sheetData></worksheet>""",
                    "xl/worksheets/sheet2.xml" to """<worksheet><sheetData><row><c t="s"><v>1</v></c><c><v>4800</v></c></row></sheetData></worksheet>"""
                )
            )
            val xlsxText = FileContentSearchEngine.extractTextForKnowledgeIndexing(xlsx, "xlsx")
            val xlsxChunks = ResearchContentChunker.chunkPlainText(xlsxText, "finance.xlsx", maxTokens = 256)
            assertEquals(listOf("Sheet: Q1 Budget", "Sheet: Summary"), xlsxChunks.map { it.heading })
            assertTrue(xlsxChunks[0].raw.contains("Server Hosting"))
            assertTrue(xlsxChunks[1].raw.contains("Total Spend"))

            // 3. Word: Heading styles + manual page break
            val docx = writeZipFile(
                dir,
                "spec.docx",
                mapOf(
                    "word/document.xml" to """
                        <w:document><w:body>
                            <w:p><w:pPr><w:pStyle w:val="Heading1"/></w:pPr><w:r><w:t>Executive Summary</w:t></w:r></w:p>
                            <w:p><w:r><w:t>Core system goals and constraints.</w:t></w:r></w:p>
                            <w:p><w:r><w:br w:type="page"/></w:r></w:p>
                            <w:p><w:pPr><w:pStyle w:val="Heading1"/></w:pPr><w:r><w:t>Implementation Plan</w:t></w:r></w:p>
                            <w:p><w:r><w:t>Rollout steps for Android devices.</w:t></w:r></w:p>
                        </w:body></w:document>
                    """.trimIndent()
                )
            )
            val docxText = FileContentSearchEngine.extractTextForKnowledgeIndexing(docx, "docx")
            val docxChunks = ResearchContentChunker.chunkPlainText(docxText, "spec.docx", maxTokens = 256)
            assertEquals(listOf("Executive Summary", "Implementation Plan"), docxChunks.map { it.heading })

            // 4. EPUB: OPF spine reading order + chapter titles
            val epub = writeZipFile(
                dir,
                "handbook.epub",
                mapOf(
                    "OEBPS/content.opf" to """
                        <package>
                            <manifest>
                                <item id="c2" href="ch2.xhtml" media-type="application/xhtml+xml"/>
                                <item id="c1" href="ch1.xhtml" media-type="application/xhtml+xml"/>
                            </manifest>
                            <spine><itemref idref="c1"/><itemref idref="c2"/></spine>
                        </package>
                    """.trimIndent(),
                    "OEBPS/ch1.xhtml" to "<html><head><title>Introduction</title></head><body><h1>Introduction</h1><p>Welcome to the handbook.</p></body></html>",
                    "OEBPS/ch2.xhtml" to "<html><head><title>Advanced Topics</title></head><body><h1>Advanced Topics</h1><p>Deep dive into indexing.</p></body></html>"
                )
            )
            val epubText = FileContentSearchEngine.extractTextForKnowledgeIndexing(epub, "epub")
            val epubChunks = ResearchContentChunker.chunkPlainText(epubText, "handbook.epub", maxTokens = 256)
            assertEquals(
                listOf("Chapter 1: Introduction", "Chapter 2: Advanced Topics"),
                epubChunks.map { it.heading }
            )
        } finally {
            dir.deleteRecursively()
        }
    }


    @Test
    fun embedderFlatFloatBufferPooling_matches3dMeanPoolWithout3dArrayAllocation() {
        // Batch of 2 sequences, seqLen=3, dim=2
        val data = floatArrayOf(
            // seq 0: token0=(2,4), token1=(6,8), token2=(100,100) masked out
            2f, 4f, 6f, 8f, 100f, 100f,
            // seq 1: token0=(1,3), token1=(5,7), token2=(9,11) all active
            1f, 3f, 5f, 7f, 9f, 11f
        )
        val fb = java.nio.FloatBuffer.wrap(data)
        val masks = listOf(
            longArrayOf(1L, 1L, 0L),
            longArrayOf(1L, 1L, 1L)
        )
        val pooled = com.amresalehin.emre.ai.embeddings.MediaKnowledgeEmbedder.meanPoolFromFlatFloats(
            fb = fb,
            shape = longArrayOf(2L, 3L, 2L),
            attentionMasks = masks,
            fallbackDim = 2
        )
        assertNotNull(pooled)
        assertEquals(2, pooled!!.size)
        assertEquals(4f, pooled[0][0], 1e-4f)
        assertEquals(6f, pooled[0][1], 1e-4f)
        assertEquals(5f, pooled[1][0], 1e-4f)
        assertEquals(7f, pooled[1][1], 1e-4f)
    }

}
