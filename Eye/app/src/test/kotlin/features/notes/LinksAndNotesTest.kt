package com.amresalehin.emregallery.notes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.amresalehin.emregallery.ai.agent.*
import com.amresalehin.emregallery.ai.rag.*

class KnowledgeLinkAndVaultTest {

    @Test
    fun wikilinkParser_extractsWikilinksAliasesTypedUrisAndInlineTags() {
        val text = """
            See [[Sarkaria Commission|Centre-State Relations]] and [[Indian Constitution#Article 356]].
            Source photo: media://content://media/external/images/media/42
            Attachment: file:///storage/emulated/0/Documents/notes.pdf
            Tagged #polity and #gs2/constitution.
        """.trimIndent()

        val links = WikilinkParser.parseLinks(text)
        assertTrue(links.any { it.linkType == KnowledgeLinkType.WIKILINK && it.targetLabel == "Centre-State Relations" })
        assertTrue(links.any { it.linkType == KnowledgeLinkType.WIKILINK && it.targetUri == "wikilink://indian constitution" })
        assertTrue(links.any { it.linkType == KnowledgeLinkType.MEDIA_EMBED && it.targetUri == "content://media/external/images/media/42" })
        assertTrue(links.any { it.linkType == KnowledgeLinkType.FILE_LINK && it.targetUri == "file:///storage/emulated/0/Documents/notes.pdf" })
        assertTrue(links.any { it.linkType == KnowledgeLinkType.TAG && it.targetLabel == "#polity" })
        assertTrue(links.any { it.linkType == KnowledgeLinkType.TAG && it.targetLabel == "#gs2/constitution" })
    }

    @Test
    fun yamlFrontmatter_roundTripsWithCrlfAndEscapedQuotes() {
        val meta = VaultNoteMetadata(
            id = "abc123",
            title = "Notes on \"Federalism\"",
            createdIso = "2026-12-20T12:00:00Z",
            updatedIso = "2026-12-20T12:00:00Z",
            sourceUrl = "https://example.org/article",
            linkedMediaUri = "content://media/external/images/media/99",
            tags = listOf("polity", "web-clip")
        )
        val rendered = KnowledgeVaultManager.renderMarkdownWithFrontmatter(meta, "# Body\nLine 2")
        // Simulate Windows CRLF round-trip
        val parsed = KnowledgeVaultManager.parseMarkdownWithFrontmatter(rendered.replace("\n", "\r\n"))

        assertEquals("abc123", parsed.metadata.id)
        assertEquals("Notes on \"Federalism\"", parsed.metadata.title)
        assertEquals("https://example.org/article", parsed.metadata.sourceUrl)
        assertEquals("content://media/external/images/media/99", parsed.metadata.linkedMediaUri)
        assertEquals(listOf("polity", "web-clip"), parsed.metadata.tags)
        assertEquals("# Body\nLine 2", parsed.body)
    }

    @Test
    fun htmlToReadableText_stripsScriptsStylesAndPreservesBlockBreaks() {
        val html = """
            <html><head><title>Ignored</title><style>body{color:red}</style></head>
            <body>
              <!-- secret comment -->
              <script>alert('xss')</script>
              <h1>Clinical Summary</h1>
              <p>First &amp; second findings.</p>
              <p>Next paragraph.</p>
            </body></html>
        """.trimIndent()
        val readable = KnowledgeVaultManager.htmlToReadableText(html)
        assertFalse(readable.contains("alert"))
        assertFalse(readable.contains("color:red"))
        assertFalse(readable.contains("secret comment"))
        assertTrue(readable.contains("Clinical Summary"))
        assertTrue(readable.contains("First & second findings."))
        assertTrue(readable.contains("Next paragraph."))
    }
}
