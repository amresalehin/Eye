package com.amresalehin.emregallery.files.explorer

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class FileContentSearchEngineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Before
    fun setUp() {
        FileContentSearchEngine.clearCache()
    }

    private fun File.toTestEntry(): FileEntry {
        val ext = name.substringAfterLast('.', "").lowercase()
        return FileEntry(
            path = absolutePath,
            name = name,
            isDirectory = false,
            sizeBytes = length(),
            lastModifiedMillis = lastModified(),
            extension = ext,
            mimeType = "application/octet-stream",
            category = if (ext in setOf("txt", "md", "pdf", "docx", "xlsx", "pptx", "rtf")) {
                FileCategory.DOCUMENTS
            } else {
                FileCategory.ALL
            }
        )
    }

    private fun writeZip(name: String, entries: Map<String, String>): File {
        val file = tempFolder.newFile(name)
        ZipOutputStream(FileOutputStream(file)).use { zos ->
            for ((entryName, content) in entries) {
                zos.putNextEntry(ZipEntry(entryName))
                zos.write(content.toByteArray(StandardCharsets.UTF_8))
                zos.closeEntry()
            }
        }
        return file
    }

    private fun deflateBytes(data: ByteArray): ByteArray {
        val deflater = Deflater()
        deflater.setInput(data)
        deflater.finish()
        val out = ByteArrayOutputStream()
        val buf = ByteArray(1024)
        while (!deflater.finished()) {
            val n = deflater.deflate(buf)
            if (n > 0) out.write(buf, 0, n)
        }
        deflater.end()
        return out.toByteArray()
    }

    @Test
    fun `matches plain text, markdown, and skips binary files with NUL bytes`() = runBlocking {
        val notes = tempFolder.newFile("random_notes.txt").apply {
            writeText("Meeting agenda: review quarterly tax return and vendor contract before Friday.")
        }
        val fakeText = tempFolder.newFile("binary_blob.txt").apply {
            writeBytes(byteArrayOf(0x00, 0x01, 0x02, 0x00) + "quarterly tax return".toByteArray())
        }
        val compiled = FileExplorerSearchEngine.compile("\"tax return\"", FileSearchFilter())
        val matches = FileContentSearchEngine.searchCandidates(
            candidates = listOf(notes.toTestEntry(), fakeText.toTestEntry()),
            compiled = compiled
        )

        assertEquals(1, matches.size)
        assertEquals("random_notes.txt", matches.first().entry.name)
        assertTrue(matches.first().snippet.contains("tax return", ignoreCase = true))
    }

    @Test
    fun `matches inside docx, xlsx, and pptx archives`() = runBlocking {
        val docx = writeZip(
            "memo.docx",
            mapOf("word/document.xml" to "<w:document><w:body><w:p><w:r><w:t>Project Apollo launch schedule</w:t></w:r></w:p></w:body></w:document>")
        )
        val xlsx = writeZip(
            "numbers.xlsx",
            mapOf("xl/sharedStrings.xml" to "<sst><si><t>Apollo budget Q4</t></si></sst>")
        )
        val pptx = writeZip(
            "deck.pptx",
            mapOf("ppt/slides/slide1.xml" to "<p:sld><a:t>Apollo milestone review</a:t></p:sld>")
        )

        val compiled = FileExplorerSearchEngine.compile("apollo", FileSearchFilter())
        val matches = FileContentSearchEngine.searchCandidates(
            candidates = listOf(docx.toTestEntry(), xlsx.toTestEntry(), pptx.toTestEntry()),
            compiled = compiled
        )

        assertEquals(setOf("memo.docx", "numbers.xlsx", "deck.pptx"), matches.map { it.entry.name }.toSet())
    }

    @Test
    fun `extracts text from uncompressed and FlateDecode PDF streams`() = runBlocking {
        val flatePayload = deflateBytes("BT /F1 12 Tf [(Hello) -200 (Emre) -200 (Gallery)] TJ ET".toByteArray(StandardCharsets.ISO_8859_1))
        val pdfFile = tempFolder.newFile("sample.pdf")
        FileOutputStream(pdfFile).use { fos ->
            fos.write("%PDF-1.4\n1 0 obj\n<< /Length 40 >>\nstream\nBT (Invoice #98421) Tj ET\nendstream\nendobj\n".toByteArray(StandardCharsets.ISO_8859_1))
            fos.write("2 0 obj\n<< /Filter /FlateDecode /Length ${flatePayload.size} >>\nstream\n".toByteArray(StandardCharsets.ISO_8859_1))
            fos.write(flatePayload)
            fos.write("\nendstream\nendobj\n%%EOF".toByteArray(StandardCharsets.ISO_8859_1))
        }

        val extracted = FileContentSearchEngine.extractPdfText(pdfFile)
        assertTrue(extracted.contains("Invoice #98421"))
        assertTrue(extracted.contains("Emre Gallery"))

        val compiled = FileExplorerSearchEngine.compile("content:98421", FileSearchFilter())
        assertTrue(compiled.effectiveFilter.searchContent)
        val matches = FileContentSearchEngine.searchCandidates(listOf(pdfFile.toTestEntry()), compiled)
        assertEquals(1, matches.size)
        assertEquals("sample.pdf", matches.first().entry.name)
    }

    @Test
    fun `supports negation and regex inside file contents`() = runBlocking {
        val draft = tempFolder.newFile("a.md").apply { writeText("Release notes draft version 2.1") }
        val finalDoc = tempFolder.newFile("b.md").apply { writeText("Release notes final version 2.1") }

        val negCompiled = FileExplorerSearchEngine.compile("release -draft", FileSearchFilter())
        val negMatches = FileContentSearchEngine.searchCandidates(
            listOf(draft.toTestEntry(), finalDoc.toTestEntry()),
            negCompiled
        )
        assertEquals(listOf("b.md"), negMatches.map { it.entry.name })

        val rxCompiled = FileExplorerSearchEngine.compile("version\\s+\\d+\\.\\d+", FileSearchFilter(useRegex = true))
        val rxMatches = FileContentSearchEngine.searchCandidates(
            listOf(draft.toTestEntry(), finalDoc.toTestEntry()),
            rxCompiled
        )
        assertEquals(2, rxMatches.size)
        assertFalse(rxMatches.first().snippet.isBlank())
    }

    @Test
    fun `builds SQLite FTS4 content expressions for keywords, phrases, OR, and negation`() {
        val simple = FileExplorerSearchEngine.compile("invoice 2026", FileSearchFilter())
        assertEquals("invoice* 2026*", FileExplorerSearchEngine.buildContentFtsExpression(simple))

        val phrase = FileExplorerSearchEngine.compile("\"tax return\" -draft", FileSearchFilter())
        assertEquals("\"tax return\" NOT draft*", FileExplorerSearchEngine.buildContentFtsExpression(phrase))

        val orQuery = FileExplorerSearchEngine.compile("apollo | gemini", FileSearchFilter())
        assertEquals("apollo* OR gemini*", FileExplorerSearchEngine.buildContentFtsExpression(orQuery))

        val regexQuery = FileExplorerSearchEngine.compile("inv\\d+", FileSearchFilter(useRegex = true))
        assertEquals(null, FileExplorerSearchEngine.buildContentFtsExpression(regexQuery))
    }
}
