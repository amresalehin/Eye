package com.amresalehin.emregallery.pkm.webclipper

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import com.amresalehin.emregallery.pkm.vault.KnowledgeVaultManager
import com.amresalehin.emregallery.pkm.vault.VaultNoteMetadata

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReadItLaterParsersTest {

    @Test
    fun jsoupReadability_preservesParagraphsCodeIndentationImagesTablesAndJsonLd() {
        val html = """
            <!doctype html>
            <html>
            <head>
                <title>Fallback Title</title>
                <meta property="og:title" content="Deep Dive into Kotlin Coroutines" />
                <script type="application/ld+json">
                {
                  "@context": "https://schema.org",
                  "@type": "Article",
                  "headline": "Deep Dive into Kotlin Coroutines",
                  "author": {"@type": "Person", "name": "Jane Doe"},
                  "datePublished": "2026-08-14T10:30:00Z",
                  "publisher": {"@type": "Organization", "name": "Kotlin Weekly"}
                }
                </script>
            </head>
            <body>
                <nav><a href="/home">Home</a> <a href="/about">About</a></nav>
                <article>
                    <h1>Deep Dive into Kotlin Coroutines</h1>
                    <p>First paragraph with <strong>bold</strong>, <em>italic</em>, and <code>suspend</code> plus a <a href="/docs">relative link</a>.</p>
                    <p>Second paragraph remains cleanly separated from the first paragraph.</p>
                    <figure>
                        <img data-src="/img/diagram.png" alt="Coroutine State Machine" />
                        <figcaption>Figure 1: State machine</figcaption>
                    </figure>
                    <pre><code class="language-kotlin">fun main() {
    val x = 42
    println(x)
}</code></pre>
                    <table>
                        <tr><th>Dispatcher</th><th>Use Case</th></tr>
                        <tr><td>IO</td><td>Disk &amp; Network</td></tr>
                    </table>
                </article>
                <div class="cookie-banner">Accept cookies</div>
                <footer>Copyright 2026</footer>
            </body>
            </html>
        """.trimIndent()

        val extracted = ReadItLaterParsers.extractArticleWithJsoup(html, "https://example.com/posts/coroutines")

        assertEquals("Deep Dive into Kotlin Coroutines", extracted.title)
        assertEquals("Jane Doe", extracted.author)
        assertEquals("Kotlin Weekly", extracted.siteName)
        assertEquals("2026-08-14T10:30:00Z", extracted.publishedIso)
        assertTrue(extracted.markdown.contains("**bold**"))
        assertTrue(extracted.markdown.contains("*italic*"))
        assertTrue(extracted.markdown.contains("`suspend`"))
        assertTrue(extracted.markdown.contains("[relative link](https://example.com/docs)"))
        assertTrue(extracted.markdown.contains("![Coroutine State Machine](https://example.com/img/diagram.png)"))
        assertTrue(extracted.markdown.contains("```kotlin\nfun main() {\n    val x = 42\n    println(x)\n}\n```"))
        assertTrue(extracted.markdown.contains("| Dispatcher | Use Case |"))
        assertTrue(extracted.markdown.contains("| IO | Disk & Network |"))
        assertTrue(!extracted.markdown.contains("Accept cookies"))
        assertTrue(!extracted.markdown.contains("Copyright 2026"))
    }

    @Test
    fun parseRedditJson_extractsPostMetadataSelftextAndTopComments() {
        val sampleJson = """
            [
              {
                "data": {
                  "children": [
                    {
                      "data": {
                        "title": "Best local-first PKM architecture?",
                        "subreddit_name_prefixed": "r/PKMS",
                        "author": "emre_dev",
                        "score": 142,
                        "num_comments": 24,
                        "selftext": "Looking for plain Markdown + SQLite vector search.",
                        "created_utc": 1700000000
                      }
                    }
                  ]
                }
              },
              {
                "data": {
                  "children": [
                    {
                      "data": {
                        "author": "mod_bot",
                        "body": "Stickied rules",
                        "score": 1,
                        "stickied": true
                      }
                    },
                    {
                      "data": {
                        "author": "alice",
                        "body": "Use YAML frontmatter plus an FTS5 index!",
                        "score": 55,
                        "stickied": false
                      }
                    }
                  ]
                }
              }
            ]
        """.trimIndent()

        val extracted = ReadItLaterParsers.parseRedditJson(sampleJson, "https://www.reddit.com/r/PKMS/comments/abc123/test")
        assertNotNull(extracted)
        assertEquals("Best local-first PKM architecture?", extracted!!.title)
        assertEquals("u/emre_dev", extracted.author)
        assertEquals("r/PKMS", extracted.siteName)
        assertTrue(extracted.markdown.contains("Looking for plain Markdown + SQLite vector search."))
        assertTrue(extracted.markdown.contains("## Top Comments"))
        assertTrue(extracted.markdown.contains("Use YAML frontmatter plus an FTS5 index!"))
        assertTrue(!extracted.markdown.contains("Stickied rules"))
    }

    @Test
    fun userAnnotations_surviveRefreshMergeAndParseColorHighlights() {
        val oldBody = """
            # Old Article
            
            Old paragraph text.
            
            ## Personal Notes
            
            Key architecture takeaway for Emre Vault.
            
            ## Highlights
            
            > [!green] ==Structured concurrency prevents leaked coroutines.==
            > Note: Apply this in WebClipWorker
            
            > [!pink] ==Plain Markdown ensures zero lock-in.==
        """.trimIndent()

        val preserved = ReadItLaterParsers.extractUserAnnotations(oldBody)
        val merged = ReadItLaterParsers.mergeUserAnnotations("# Refreshed Article\n\nUpdated body.", preserved)

        assertTrue(merged.contains("Updated body."))
        assertTrue(merged.contains("## Personal Notes"))
        assertTrue(merged.contains("Key architecture takeaway for Emre Vault."))
        assertTrue(merged.contains("## Highlights"))

        val parsed = ReadItLaterParsers.parseHighlightsFromBody(merged)
        assertEquals(2, parsed.size)
        assertEquals("green", parsed[0].color)
        assertEquals("Structured concurrency prevents leaked coroutines.", parsed[0].text)
        assertEquals("Apply this in WebClipWorker", parsed[0].note)
        assertEquals("pink", parsed[1].color)
        assertEquals("Plain Markdown ensures zero lock-in.", parsed[1].text)
    }

    @Test
    fun frontmatter_roundTripsReadProgressPublishedAndClipStatus() {
        val meta = VaultNoteMetadata(
            id = "clip123",
            title = "Test Clip",
            sourceUrl = "https://example.com/a",
            isRead = true,
            readingProgress = 0.675f,
            publishedIso = "2026-08-14T10:30:00Z",
            clipStatus = "ready",
            tags = listOf("web-clip", "kotlin")
        )
        val rendered = KnowledgeVaultManager.renderMarkdownWithFrontmatter(meta, "Hello world")
        val parsed = KnowledgeVaultManager.parseMarkdownWithFrontmatter(rendered)

        assertEquals(true, parsed.metadata.isRead)
        assertEquals(0.675f, parsed.metadata.readingProgress, 0.002f)
        assertEquals("2026-08-14T10:30:00Z", parsed.metadata.publishedIso)
        assertEquals("ready", parsed.metadata.clipStatus)
    }

    @Test
    fun spaHeuristic_detectsJsShellAndSkipsFullArticles() {
        val jsShell = ExtractedWebPage(
            title = "App",
            description = null,
            imageUrl = null,
            author = null,
            siteName = null,
            markdown = "Please turn on JavaScript to view this page."
        )
        assertTrue(HeadlessWebViewClipper.isLikelyJsShellOrThinExtraction(jsShell, "<div id=\"root\"></div>"))

        val fullArticle = ExtractedWebPage(
            title = "Full Article",
            description = "Summary",
            imageUrl = null,
            author = "Author",
            siteName = "Blog",
            markdown = "A".repeat(450)
        )
        assertTrue(!HeadlessWebViewClipper.isLikelyJsShellOrThinExtraction(fullArticle, "<article><p>Body</p></article>"))
    }

    @Test
    fun contentDisposition_extractsPdfFilename() {
        assertEquals(
            "paper_2401.pdf",
            ReadItLaterParsers.parseContentDispositionFileName("attachment; filename=\"paper_2401.pdf\"")
        )
        assertEquals(
            "report.pdf",
            ReadItLaterParsers.parseContentDispositionFileName("inline; filename*=UTF-8''report.pdf")
        )
    }

    @Test
    fun parseAiEnrichmentJson_handlesThinkBlocksFencesCaseAndStringTags() {
        val raw = """
            <think>Let me analyze {draft: true} carefully.</think>
            ```json
            {"summary":"Concise summary of the post.","tags":"#Kotlin, Read It Later, pkm","category":"ignored legacy field"}
            ```
            Done!
        """.trimIndent()
        val parsed = WebClipperEngine.parseAiEnrichmentJson(raw)
        assertNotNull(parsed)
        assertEquals("Concise summary of the post.", parsed!!.summary)
        assertEquals(listOf("kotlin", "read-it-later", "pkm"), parsed.tags)
    }

    @Test
    fun prepareAiExcerpt_stripsImageNoiseAndSamplesHeadAndTail() {
        val md = "![cover](https://cdn.example.com/huge.png)\n\n" +
            "Intro paragraph. " + "A".repeat(2800) + "\n\nConclusion takeaway."
        val excerpt = WebClipperEngine.prepareAiExcerpt(md, maxChars = 1200)
        assertTrue(!excerpt.contains("huge.png"))
        assertTrue(excerpt.contains("Intro paragraph."))
        assertTrue(excerpt.contains("Conclusion takeaway."))
        assertTrue(excerpt.length <= 1205)
    }
    @Test
    fun authenticationWallTextIsClassifiedAsThinExtraction() {
        val authWall = ExtractedWebPage(
            title = "Sign in",
            description = null,
            imageUrl = "https://cdn.example.com/login.jpg",
            author = null,
            siteName = "Example",
            markdown = "Sign in to continue. " + "Please authenticate to continue. ".repeat(20)
        )
        assertTrue(HeadlessWebViewClipper.isLikelyJsShellOrThinExtraction(authWall, "<html><body>Sign in</body></html>"))
    }

    @Test
    fun unavailablePageStillProducesAUsefulBookmarkPayload() {
        val url = "https://members.example.com/articles/private"
        val fallback = WebClipperEngine.createUnavailablePreview(url, "Private article")

        assertEquals("Private article", fallback.title)
        assertEquals("members.example.com", fallback.siteName)
        assertTrue(fallback.description?.contains("signed-in session") == true)
        assertEquals(url, fallback.markdown)
        assertEquals(null, fallback.imageUrl)
    }

    @Test
    fun screenshotFallbackCreatesBookmarkWhenDomExtractionIsMissing() {
        val url = "https://example.com/articles/preview"
        val screenshot = "/vault/clips/assets/thumb_preview.jpg"

        val result = WebClipperEngine.attachScreenshotFallback(
            extracted = null,
            screenshotPath = screenshot,
            url = url,
            fallbackTitle = "Shared article"
        )

        assertNotNull(result)
        assertEquals("Shared article", result?.title)
        assertEquals(screenshot, result?.imageUrl)
        assertEquals(url, result?.markdown)
        assertTrue(result?.description?.contains("text extraction was unavailable") == true)
    }

    @Test
    fun screenshotFallbackPreservesExtractedContentAndExistingImage() {
        val existing = ExtractedWebPage(
            title = "Article title",
            description = "Article description",
            imageUrl = "https://cdn.example.com/cover.jpg",
            author = "Author",
            siteName = "Example",
            markdown = "Article body"
        )

        val result = WebClipperEngine.attachScreenshotFallback(
            extracted = existing,
            screenshotPath = "/vault/thumb.jpg",
            url = "https://example.com/article",
            fallbackTitle = null
        )

        assertEquals(existing, result)
    }

    @Test
    fun screenshotFallbackCanReplaceRemoteImageForThinExtraction() {
        val partial = ExtractedWebPage(
            title = "Sign in",
            description = null,
            imageUrl = "https://cdn.example.com/unavailable-og-image.jpg",
            author = null,
            siteName = "Example",
            markdown = "Sign in to continue"
        )
        val screenshot = "/vault/thumb_login.jpg"

        val result = WebClipperEngine.attachScreenshotFallback(
            extracted = partial,
            screenshotPath = screenshot,
            url = "https://example.com/private",
            fallbackTitle = null,
            force = true
        )

        assertEquals(screenshot, result?.imageUrl)
        assertEquals("Sign in to continue", result?.markdown)
    }

    @Test
    fun screenshotFallbackSurvivesFailedRemoteThumbnailCache() {
        val screenshot = "/vault/clips/assets/clip123/thumb_screenshot.jpg"
        val unresolvedRemoteImage = "https://cdn.example.com/image-that-rejected-download.png"

        val resolved = WebClipperEngine.resolveBookmarkThumbnailAfterCache(
            candidateThumbnail = unresolvedRemoteImage,
            screenshotFallbackPath = screenshot,
            thumbnailCachedLocally = false,
            downloadImagesOffline = true
        )

        assertEquals(screenshot, resolved)
    }

    @Test
    fun cachedLocalThumbnailWinsOverScreenshotFallback() {
        val cachedThumbnail = "/vault/clips/assets/clip123/img_abc123.jpg"
        val screenshot = "/vault/clips/assets/clip123/thumb_screenshot.jpg"

        val resolved = WebClipperEngine.resolveBookmarkThumbnailAfterCache(
            candidateThumbnail = cachedThumbnail,
            screenshotFallbackPath = screenshot,
            thumbnailCachedLocally = true,
            downloadImagesOffline = true
        )

        assertEquals(cachedThumbnail, resolved)
    }

    @Test
    fun screenshotFallbackReplacesUnsupportedSvgEvenWhenOfflineCachingIsDisabled() {
        val screenshot = "/vault/clips/assets/clip123/thumb_screenshot.jpg"

        val resolved = WebClipperEngine.resolveBookmarkThumbnailAfterCache(
            candidateThumbnail = "https://cdn.example.com/cover.svg?width=800",
            screenshotFallbackPath = screenshot,
            thumbnailCachedLocally = false,
            downloadImagesOffline = false
        )

        assertEquals(screenshot, resolved)
    }

    @Test
    fun screenshotFallbackDoesNotReplaceRemoteImageWhenOfflineCachingIsDisabled() {
        val remoteImage = "https://cdn.example.com/cover.jpg"
        val screenshot = "/vault/clips/assets/clip123/thumb_screenshot.jpg"

        val resolved = WebClipperEngine.resolveBookmarkThumbnailAfterCache(
            candidateThumbnail = remoteImage,
            screenshotFallbackPath = screenshot,
            thumbnailCachedLocally = false,
            downloadImagesOffline = false
        )

        assertEquals(remoteImage, resolved)
    }

    @Test
    fun screenshotFallbackAttachesScreenshotToPartialExtraction() {
        val partial = ExtractedWebPage(
            title = "Partial title",
            description = null,
            imageUrl = null,
            author = null,
            siteName = null,
            markdown = ""
        )

        val result = WebClipperEngine.attachScreenshotFallback(
            extracted = partial,
            screenshotPath = "/vault/thumb.jpg",
            url = "https://example.com/article",
            fallbackTitle = null
        )

        assertEquals("Partial title", result?.title)
        assertEquals("/vault/thumb.jpg", result?.imageUrl)
        assertEquals("https://example.com/article", result?.markdown)
    }

}
