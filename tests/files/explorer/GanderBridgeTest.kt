package com.amresalehin.emregallery.files.explorer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GanderBridgeTest {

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
    fun detectsAllBundledGanderDocumentFormats() {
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
            assertTrue("Expected $fileName to be Gander document format", GanderBridge.isGanderDocumentFormat(ext, ""))
            assertTrue("Expected $fileName to be openable in Gander", GanderBridge.canOpenWithGander(entry(fileName)))
        }
    }

    @Test
    fun allowsGanderPreviewForPdfMarkdownHtmlAndZipWhileExcludingDirsAndEncrypted() {
        assertTrue(GanderBridge.canOpenWithGander(entry("manual.pdf", "application/pdf")))
        assertTrue(GanderBridge.canOpenWithGander(entry("README.md", "text/markdown")))
        assertTrue(GanderBridge.canOpenWithGander(entry("page.html", "text/html")))
        assertTrue(GanderBridge.canOpenWithGander(entry("archive.zip", "application/zip")))

        assertFalse(GanderBridge.canOpenWithGander(entry("Folder", isDir = true)))
        assertFalse(GanderBridge.canOpenWithGander(entry("secret.pdf.emreenc")))
    }
}
