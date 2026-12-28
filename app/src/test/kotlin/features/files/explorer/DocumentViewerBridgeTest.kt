package com.amresalehin.emre.files.explorer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentViewerBridgeTest {

    private fun entry(name: String, mime: String = "", isDir: Boolean = false): FileEntry {
        val ext = if (name.contains('.')) name.substringAfterLast('.') else ""
        return FileEntry(
            name = name,
            path = "/storage/emulated/0/Documents/$name",
            isDirectory = isDir,
            sizeBytes = 2048L,
            lastModifiedMillis = 1_700_000_000_000L,
            extension = ext,
            mimeType = mime
        )
    }

    @Test
    fun detectsAllBundledDocumentFormats() {
        val supportedDocs = listOf(
            "proposal.docx", "template.dotx", "macro.docm",
            "legacy.doc", "notes.odt", "memo.rtf",
            "sheet.xlsx", "old.xls", "binary.xlsb", "calc.ods",
            "deck.pptx", "show.ppsx",
            "novel.epub",
            "README.md", "guide.markdown", "page.html", "index.htm",
            "bracket.stl", "floorplan.dxf"
        )
        for (fileName in supportedDocs) {
            val ext = fileName.substringAfterLast('.')
            assertTrue("Expected $fileName to be document viewer format", DocumentViewerBridge.isDocumentFormat(ext, ""))
            assertTrue("Expected $fileName to be openable in document viewer", DocumentViewerBridge.canOpenInDocumentViewer(entry(fileName)))
        }
    }

    @Test
    fun allowsDocumentPreviewForPdfMarkdownHtmlAndZipWhileExcludingDirsAndEncrypted() {
        assertTrue(DocumentViewerBridge.canOpenInDocumentViewer(entry("manual.pdf", "application/pdf")))
        assertTrue(DocumentViewerBridge.canOpenInDocumentViewer(entry("README.md", "text/markdown")))
        assertTrue(DocumentViewerBridge.canOpenInDocumentViewer(entry("page.html", "text/html")))
        assertTrue(DocumentViewerBridge.canOpenInDocumentViewer(entry("archive.zip", "application/zip")))

        assertFalse(DocumentViewerBridge.canOpenInDocumentViewer(entry("Folder", isDir = true)))
        assertFalse(DocumentViewerBridge.canOpenInDocumentViewer(entry("secret.pdf.emreenc")))
    }
}
