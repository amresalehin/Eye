package com.amresalehin.emregallery.pkm.webclipper

import androidx.test.core.app.ApplicationProvider
import androidx.work.Data
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import com.amresalehin.emregallery.pkm.vault.KnowledgeVaultManager
import com.amresalehin.emregallery.pkm.vault.VaultNoteMetadata
import org.junit.Test
import java.io.File
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.InetAddress

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WebClipperSecurityAndCoreTest {

    @Test
    fun isSafePublicHttpUrl_blocksLoopbackPrivateMetadataIpv6UlaAndMappedIpv6() {
        val blockedUrls = listOf(
            "http://127.0.0.1/admin",
            "http://localhost:8080/secret",
            "http://service.local/api",
            "http://metadata.internal/",
            "http://10.0.0.1/",
            "http://172.16.5.4/",
            "http://192.168.1.1/",
            "http://100.64.0.1/",
            "http://169.254.169.254/latest/meta-data/",
            "http://0.0.0.0/",
            "http://[::1]/",
            "http://[fc00::1]/",
            "http://[fd12:3456:789a::1]/",
            "http://[fe80::1]/",
            "http://[::ffff:127.0.0.1]/",
            "http://[::ffff:169.254.169.254]/",
            "http://[64:ff9b::10.0.0.1]/",
            "file:///etc/passwd",
            "javascript:alert(1)"
        )
        for (u in blockedUrls) {
            assertFalse("Expected blocked URL: $u", WebClipperEngine.isSafePublicHttpUrl(u))
            assertFalse("Expected blocked URL syntax: $u", WebClipperEngine.isSafePublicHttpUrlSyntax(u))
        }

        // Valid public IP literals
        assertTrue(WebClipperEngine.isSafePublicHttpUrl("https://93.184.216.34/article"))
        assertTrue(WebClipperEngine.isSafePublicHttpUrl("https://[2606:2800:220:1:248:1893:25c8:1946]/"))
        assertTrue(WebClipperEngine.isPublicInetAddress(InetAddress.getByName("93.184.216.34")))
        assertFalse(WebClipperEngine.isPublicInetAddress(InetAddress.getByName("fd00::1")))
        assertFalse(WebClipperEngine.isPublicInetAddress(InetAddress.getByName("::ffff:127.0.0.1")))
    }

    @Test
    fun clipUrl_rejectsNonPublicHostImmediatelyWithoutWebViewFallback() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val result = WebClipperEngine.clipUrl(ctx, "http://169.254.169.254/latest/meta-data/")
        assertTrue(result is WebClipResult.Failed)
        assertTrue((result as WebClipResult.Failed).message.contains("Blocked", ignoreCase = true))
    }

    @Test
    fun highlights_insertInsideSectionAndNeverCollideWithArticleHighlightsHeading() {
        val articleWithHighlightsHeading = """
            # Release Notes

            ## Highlights

            - Faster startup
            - Lower memory usage

            ## Details

            Full technical breakdown.
        """.trimIndent()

        // First user highlight must create a keyed user section, leaving the article's own "## Highlights" intact
        val afterFirst = ReadItLaterParsers.insertHighlightIntoBody(
            body = articleWithHighlightsHeading,
            highlightText = "Faster startup",
            note = "Verify on Pixel",
            color = "green"
        )
        // Simulate another H2 appended after user highlights
        val withTrailingH2 = "$afterFirst\n## Appendix\n\nExtra text.\n"
        // Second highlight must be inserted INSIDE the user's Highlights section (before ## Appendix), not at EOF
        val afterSecond = ReadItLaterParsers.insertHighlightIntoBody(
            body = withTrailingH2,
            highlightText = "Lower memory usage",
            color = "pink"
        )

        val parsed = ReadItLaterParsers.parseHighlightsFromBody(afterSecond)
        assertEquals(2, parsed.size)
        assertEquals("Faster startup", parsed[0].text)
        assertEquals("Verify on Pixel", parsed[0].note)
        assertEquals("green", parsed[0].color)
        assertEquals("Lower memory usage", parsed[1].text)
        assertEquals("pink", parsed[1].color)

        // Refreshing the article (which still has its own "## Highlights") must preserve user highlights
        val preserved = ReadItLaterParsers.extractUserAnnotations(afterSecond)
        val merged = ReadItLaterParsers.mergeUserAnnotations(articleWithHighlightsHeading, preserved)
        val parsedAfterRefresh = ReadItLaterParsers.parseHighlightsFromBody(merged)
        assertEquals(2, parsedAfterRefresh.size)
        assertEquals("Faster startup", parsedAfterRefresh[0].text)
        assertEquals("Lower memory usage", parsedAfterRefresh[1].text)
    }

    @Test
    fun parseNetscapeBookmarksHtml_preservesNestedPathsAndSurvivesMalformedTags() {
        val html = """
            <!DOCTYPE NETSCAPE-Bookmark-file-1>
            <DL><p>
                <DT><H3>Engineering</H3>
                <DL><p>
                    <DT><H3>Android</H3>
                    <DL><p>
                        <DT><A HREF="https://developer.android.com/work" ADD_DATE="1700000000" TAGS="jetpack,worker">WorkManager</A>
                    </DL><p>
                    <DT><H3>Unpaired Folder Heading Without DL</H3>
                    <DT><A HREF="https://kotlinlang.org" ADD_DATE="1700000100">Kotlin</A>
                </DL><p>
                </DL>
                <DT><A HREF="https://example.com/root" ADD_DATE="1700000200">Root Item</A>
            </DL><p>
        """.trimIndent()

        val parsed = WebClipperEngine.parseNetscapeBookmarksHtml(html)
        assertEquals(3, parsed.size)

        assertEquals(listOf("Engineering", "Android"), parsed[0].folderPath)
        assertEquals(listOf("jetpack", "worker"), parsed[0].tags)

        // Unpaired <H3> must NOT leak into the sibling bookmark's folder path
        assertEquals(listOf("Engineering"), parsed[1].folderPath)
        assertEquals("Kotlin", parsed[1].title)

        // Extra </DL> must not crash or corrupt subsequent root bookmarks
        assertEquals(emptyList<String>(), parsed[2].folderPath)
        assertEquals("Root Item", parsed[2].title)
    }

    @Test
    fun chunkUrlsForWorkData_staysBelowWorkManager10KBDataLimitForLongUrls() {
        val longUrls = (1..30).map { i ->
            "https://www.amazon.com/dp/B0EXAMPLE$i/ref=sr_1_1?" + "param$i=" + "a".repeat(550)
        }
        val chunks = WebClipWorker.chunkUrlsForWorkData(longUrls)
        assertTrue("Expected multiple chunks for 30 long URLs", chunks.size > 2)
        assertEquals(30, chunks.sumOf { it.size })

        // Verify every chunk actually builds a valid WorkManager Data blob without exceeding 10,240 bytes
        for (chunk in chunks) {
            val data = Data.Builder()
                .putStringArray("clip_batch_urls", chunk.toTypedArray())
                .build()
            assertEquals(chunk.size, data.getStringArray("clip_batch_urls")?.size)
        }
    }

    @Test
    fun jsShellDetection_flagsJsDisabledPagesAndAllowsRealArticles() {
        assertTrue(HeadlessWebViewClipper.containsJsShellMarker("JavaScript is disabled in this browser."))
        assertTrue(HeadlessWebViewClipper.containsJsShellMarker("JavaScript is not available. Please enable JavaScript to continue."))
        assertTrue(HeadlessWebViewClipper.containsJsShellMarker("Please enable JavaScript or switch to a supported browser."))

        val blockedPage = ExtractedWebPage(
            title = "JavaScript is not available.",
            description = "We've detected that JavaScript is disabled in this browser.",
            imageUrl = null,
            author = null,
            siteName = "x.com",
            markdown = "JavaScript is disabled in this browser. Please enable JavaScript or switch to a supported browser."
        )
        assertTrue(HeadlessWebViewClipper.isJsShellOrBlockedPage(blockedPage))

        val realArticleBody = "JavaScript is disabled by default in some hardened profiles, " +
            "so progressive enhancement remains a core principle of resilient web engineering. ".repeat(18)
        val realArticle = ExtractedWebPage(
            title = "Resilient Web Engineering",
            description = "Why progressive enhancement matters for modern web apps.",
            imageUrl = "https://example.com/hero.jpg",
            author = "Ada",
            siteName = "example.com",
            markdown = realArticleBody
        )
        assertFalse(HeadlessWebViewClipper.isJsShellOrBlockedPage(realArticle))
        assertFalse(HeadlessWebViewClipper.containsJsShellMarker(realArticle.title))
        assertFalse(HeadlessWebViewClipper.containsJsShellMarker(realArticle.description))
    }

    @Test
    fun bookmarkAiEnrichmentFlagDistinguishesScrapedMetaDescriptionAndRoundTripsFrontmatter() {
        val scrapedMeta = VaultNoteMetadata(
            id = "clip_meta_only",
            title = "Scraped Article",
            summary = "HTML meta description from webpage",
            clipStatus = "ready",
            aiTags = emptyList(),
            aiEnriched = false
        )
        val renderedScraped = KnowledgeVaultManager.renderMarkdownWithFrontmatter(scrapedMeta, "Body text")
        val parsedScraped = KnowledgeVaultManager.parseMarkdownWithFrontmatter(renderedScraped)
        assertFalse(parsedScraped.metadata.aiEnriched)

        val dummyFile = File("/tmp/dummy_clip.md")
        val scrapedRecord = WebClipRecord(
            file = dummyFile,
            id = "clip_meta_only",
            title = "Scraped Article",
            url = "https://example.com/a",
            canonicalUrl = "https://example.com/a",
            domain = "example.com",
            summary = "HTML meta description from webpage",
            author = null,
            siteName = "example.com",
            thumbnailUrl = null,
            archivePath = null,
            isPinned = false,
            isArchived = false,
            isVideo = false,
            readingMinutes = 3,
            tags = listOf("manual"),
            createdMillis = 1L,
            sizeBytes = 100L,
            clipStatus = "ready",
            aiTags = emptyList(),
            aiEnriched = false
        )
        assertFalse(
            "Scraped HTML meta description must NOT count as AI-enriched",
            WebClipperEngine.isClipAiEnriched(scrapedRecord)
        )
        assertTrue(WebClipperEngine.isClipEligibleForAiEnrichment(scrapedRecord))
        assertFalse(
            "Pending clips must not be eligible for AI enrichment",
            WebClipperEngine.isClipEligibleForAiEnrichment(scrapedRecord.copy(clipStatus = "pending"))
        )

        val enrichedMeta = scrapedMeta.copy(aiEnriched = true, aiTags = listOf("engineering"))
        val renderedEnriched = KnowledgeVaultManager.renderMarkdownWithFrontmatter(enrichedMeta, "Body text")
        val parsedEnriched = KnowledgeVaultManager.parseMarkdownWithFrontmatter(renderedEnriched)
        assertTrue(parsedEnriched.metadata.aiEnriched)
        assertEquals(listOf("engineering"), parsedEnriched.metadata.aiTags)
        assertTrue(WebClipperEngine.isClipAiEnriched(scrapedRecord.copy(aiEnriched = true)))
        assertTrue(WebClipperEngine.isClipAiEnriched(scrapedRecord.copy(aiTags = listOf("legacy-ai-tag"))))
    }
}
