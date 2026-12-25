package com.amresalehin.emregallery.pkm.vault

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChatAttachmentParserTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `resolveExtension prefers filename extension and maps Office MIME types`() {
        assertEquals("pdf", ChatAttachmentParser.resolveExtension("report.PDF", "application/octet-stream"))
        assertEquals(
            "docx",
            ChatAttachmentParser.resolveExtension(
                "document",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            )
        )
        assertEquals(
            "xlsx",
            ChatAttachmentParser.resolveExtension(
                "sheet",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            )
        )
        assertEquals("epub", ChatAttachmentParser.resolveExtension("book", "application/epub+zip"))
        assertEquals("txt", ChatAttachmentParser.resolveExtension("unknown", ""))
    }

    @Test
    fun `copyBounded enforces maxBytes cap and rejects oversized streams`() {
        val dest = tempFolder.newFile("bounded.txt")
        val payload = ByteArray(1024) { 'a'.code.toByte() }
        val ok = ChatAttachmentParser.copyBounded(ByteArrayInputStream(payload), dest, maxBytes = 2048)
        assertEquals(1024L, ok)

        val oversized = ByteArray(4096) { 'b'.code.toByte() }
        val rejected = ChatAttachmentParser.copyBounded(ByteArrayInputStream(oversized), dest, maxBytes = 1024)
        assertEquals(-1L, rejected)
        assertTrue(dest.length() <= 1024L)
    }
}
