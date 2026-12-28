package com.amresalehin.emregallery.pkm.webclipper

import com.amresalehin.emregallery.core.media.MediaClassifier
import com.amresalehin.emregallery.browser.downloader.GalleryDlEngine
import com.amresalehin.emregallery.browser.downloader.GalleryDlOptions
import com.amresalehin.emregallery.core.storage.OkHttpDownloader
import org.json.JSONObject
import java.util.Locale

internal object WebClipperDomExtractor : WebClipperDomExtractionContract {

    internal const val MAX_CLIP_MARKDOWN_CHARS = Int.MAX_VALUE

    override fun parseExtractedJson(rawJson: String?): ExtractedWebPage {
        val json = runCatching { JSONObject(rawJson.orEmpty()) }.getOrNull()
            ?: return ExtractedWebPage(null, null, null, null, null, "")
        return ExtractedWebPage(
            title = json.optString("title").trim().ifEmpty { null },
            description = json.optString("description").trim().ifEmpty { null },
            imageUrl = json.optString("image").trim().ifEmpty { null },
            author = json.optString("author").trim().ifEmpty { null },
            siteName = json.optString("siteName").trim().ifEmpty { null },
            markdown = json.optString("markdown").trim().take(MAX_CLIP_MARKDOWN_CHARS),
            publishedIso = json.optString("publishedIso").trim().ifEmpty { null }
        )
    }

    /**
     * Produces a useful URL-only bookmark when the source is private, temporarily unavailable,
     * or blocks the app's unauthenticated fetch. The record remains refreshable.
     */
    override fun createUnavailablePreview(url: String, fallbackTitle: String?): ExtractedWebPage {
        val domain = WebClipperNetworkGuard.extractDomain(url)
        return ExtractedWebPage(
            title = fallbackTitle?.trim()?.takeIf { it.isNotBlank() } ?: domain,
            description = "Preview unavailable. The page may require a signed-in session or may be temporarily unreachable. Open the link and refresh to retry extraction.",
            imageUrl = null,
            author = null,
            siteName = domain,
            markdown = url
        )
    }

    /**
     * Keeps a successful visual capture usable even when both the HTTP and WebView DOM
     * extractors fail. The original URL remains as minimal readable bookmark content.
     */
    override fun attachScreenshotFallback(
        extracted: ExtractedWebPage?,
        screenshotPath: String?,
        url: String,
        fallbackTitle: String?,
        force: Boolean): ExtractedWebPage? {
        val screenshot = screenshotPath?.takeIf { it.isNotBlank() } ?: return extracted
        if (!force && !extracted?.imageUrl.isNullOrBlank()) return extracted

        val domain = WebClipperNetworkGuard.extractDomain(url)
        val base = extracted ?: ExtractedWebPage(
            title = fallbackTitle?.trim()?.takeIf { it.isNotEmpty() } ?: domain,
            description = "A page screenshot was saved; text extraction was unavailable.",
            imageUrl = null,
            author = null,
            siteName = domain,
            markdown = url
        )
        return base.copy(
            imageUrl = screenshot,
            markdown = base.markdown.trim().ifBlank { url }
        )
    }

    override fun resolveBookmarkThumbnailAfterCache(
        candidateThumbnail: String?,
        screenshotFallbackPath: String?,
        thumbnailCachedLocally: Boolean,
        downloadImagesOffline: Boolean
    ): String? {
        val candidate = candidateThumbnail?.trim()?.takeIf { it.isNotEmpty() }
        val screenshot = screenshotFallbackPath?.trim()?.takeIf { it.isNotEmpty() }
            ?: return candidate
        if (candidate == null) return screenshot
        if (thumbnailCachedLocally) return candidate

        val normalizedPath = candidate.substringBefore('?').substringBefore('#').lowercase(Locale.ROOT)
        val isSvg = normalizedPath.endsWith(".svg")
        val isRemote = candidate.startsWith("http://", ignoreCase = true) ||
            candidate.startsWith("https://", ignoreCase = true)
        val isLocalPath = candidate.startsWith("/") || candidate.startsWith("file:", ignoreCase = true)

        return when {
            isSvg -> screenshot
            isLocalPath -> screenshot
            downloadImagesOffline && isRemote -> screenshot
            else -> candidate
        }
    }

    internal fun resolveVideoFallbackThumbnail(url: String?): String? {
        if (url.isNullOrBlank()) return null
        val ytId = MediaClassifier.extractYouTubeVideoId(url) ?: return null
        return "https://i.ytimg.com/vi/$ytId/mqdefault.jpg"
    }

    internal suspend fun tryExtractPreviewViaDownloader(
        url: String,
        useBrowserCookies: Boolean
    ): ExtractedWebPage? {
        if (!GalleryDlEngine.isAvailable()) return null
        val support = GalleryDlEngine.checkSupport(url)
        if (!support.isSupported) return null
        val cookies = if (useBrowserCookies) {
            OkHttpDownloader.sharedCookieJar.getCookieString(url).takeIf { it.isNotBlank() }
        } else {
            null
        }
        val result = GalleryDlEngine.extractMedia(
            url,
            GalleryDlOptions(cookies = cookies, timeoutSeconds = 20)
        )
        if (!result.success || result.items.isEmpty()) return null
        val first = result.items.first()
        val thumb = result.items.firstNotNullOfOrNull { item ->
            item.thumbnailUrl?.takeIf { it.startsWith("http", ignoreCase = true) }
        } ?: first.url.takeIf { it.startsWith("http", ignoreCase = true) && !first.isVideo && !first.isAudio && !first.isStream }
        val title = result.pageTitle.takeIf { it.isNotBlank() } ?: first.title.takeIf { it.isNotBlank() }
        if (thumb.isNullOrBlank() && title.isNullOrBlank()) return null
        val domain = WebClipperNetworkGuard.extractDomain(url)
        val siteName = result.extractorName.takeIf { it.isNotBlank() } ?: domain
        val md = buildString {
            if (!thumb.isNullOrBlank()) {
                appendLine("![${title ?: siteName}]($thumb)")
                appendLine()
            }
            if (!title.isNullOrBlank()) {
                appendLine("**$title**")
                appendLine()
            }
            appendLine("**Source:** [$domain]($url)")
        }.trim()
        return ExtractedWebPage(
            title = title,
            description = first.source.takeIf { it.isNotBlank() }?.let { "Saved from $it" },
            imageUrl = thumb,
            author = first.metadata["uploader"]?.takeIf { it.isNotBlank() },
            siteName = siteName,
            markdown = md
        )
    }

    /**
     * Delegates to [ReadItLaterParsers.extractArticleWithJsoup] for full DOM Readability
     * scoring, JSON-LD metadata, tables, images, and indentation-preserving Markdown.
     */
    override fun extractFromHtml(html: String, baseUrl: String?): ExtractedWebPage {
        return ReadItLaterParsers.extractArticleWithJsoup(html, baseUrl)
    }

}
