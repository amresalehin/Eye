package com.amresalehin.emregallery.core.media

import com.amresalehin.emregallery.browser.downloader.ScrapedMediaItem
import com.amresalehin.emregallery.core.catalog.MediaItem
import com.amresalehin.emregallery.browser.downloader.*

/**
 * Normalizes, classifies, and deduplicates media URLs discovered via static HTML scraping
 * or live browser network interception.
 */
object MediaClassifier {

    data class DataUriInfo(
        val mimeType: String,
        val format: String,
        val estimatedSizeBytes: Long,
        val cleanTitle: String
    )

    data class ResolvedMediaInfo(
        val mediaUrl: String,
        val thumbnailUrl: String?,
        val cleanTitle: String? = null
    )

    val KNOWN_MEDIA_EXTENSIONS: Set<String>
        get() = MediaUrlFilter.KNOWN_MEDIA_EXTENSIONS

    fun isGif(item: MediaItem): Boolean = MediaTypeClassifier.isGif(item)

    fun isGif(name: String, mimeType: String? = null, isVideo: Boolean = false): Boolean =
        MediaTypeClassifier.isGif(name, mimeType, isVideo)

    fun isSubstantialDataUri(url: String): Boolean = MediaUrlSanitizer.isSubstantialDataUri(url)

    fun parseDataUriInfo(dataUri: String): DataUriInfo? = MediaUrlSanitizer.parseDataUriInfo(dataUri)

    fun estimateDataUriSizeBytes(url: String): Long? = MediaUrlSanitizer.estimateDataUriSizeBytes(url)

    fun isStreamManifestUrl(url: String): Boolean = MediaUrlFilter.isStreamManifestUrl(url)

    fun cleanMediaUrl(url: String): String = MediaUrlSanitizer.cleanMediaUrl(url)

    fun isMediaFragment(url: String): Boolean = MediaUrlFilter.isMediaFragment(url)

    fun resolveUrl(rawUrl: String, baseUrl: String): String? = MediaUrlSanitizer.resolveUrl(rawUrl, baseUrl)

    fun isValidWebUrl(raw: String): Boolean = MediaUrlSanitizer.isValidWebUrl(raw)

    fun cleanDomainFromUrl(url: String?): String = MediaUrlSanitizer.cleanDomainFromUrl(url)

    fun sanitizeUrl(raw: String?): String = MediaUrlSanitizer.sanitizeUrl(raw)

    fun extractFirstUrl(text: String?): String? = MediaUrlSanitizer.extractFirstUrl(text)

    fun isValidMedia(url: String): Boolean = MediaUrlFilter.isValidMedia(url)

    fun resolveOriginalMedia(rawUrl: String): ResolvedMediaInfo =
        OriginalMediaUrlResolver.resolveOriginalMedia(rawUrl)

    fun canonicalKey(url: String): String = MediaDeduplicationEngine.canonicalKey(url)

    fun deduplicationKey(url: String): String = MediaDeduplicationEngine.deduplicationKey(url)

    fun parsePixelArea(item: ScrapedMediaItem): Long? = MediaDeduplicationEngine.parsePixelArea(item)

    fun parsePixelArea(resolutionHint: String?, url: String?): Long? =
        MediaDeduplicationEngine.parsePixelArea(resolutionHint, url)

    fun compareMediaQuality(a: ScrapedMediaItem, b: ScrapedMediaItem): Int =
        MediaDeduplicationEngine.compareMediaQuality(a, b)

    fun mergeScrapedMediaItems(
        existing: ScrapedMediaItem,
        incoming: ScrapedMediaItem
    ): ScrapedMediaItem = MediaDeduplicationEngine.mergeScrapedMediaItems(existing, incoming)

    fun deduplicateScrapedItems(items: List<ScrapedMediaItem>): List<ScrapedMediaItem> =
        MediaDeduplicationEngine.deduplicateScrapedItems(items)

    fun extractYouTubeVideoId(url: String?): String? =
        OriginalMediaUrlResolver.extractYouTubeVideoId(url)

    fun isSvg(url: String, mimeHint: String? = null, format: String? = null): Boolean =
        MediaTypeClassifier.isSvg(url, mimeHint, format)

    fun classify(url: String, mimeHint: String? = null): ClassificationResult =
        MediaTypeClassifier.classify(url, mimeHint)

    fun deriveFileName(url: String, format: String, fallbackIndex: Int): String =
        MediaTypeClassifier.deriveFileName(url, format, fallbackIndex)

    fun parseSrcset(srcset: String, baseUrl: String): List<Pair<String, String>> =
        MediaUrlSanitizer.parseSrcset(srcset, baseUrl)

    fun formatQueryOrUrl(
        input: String,
        searchEngine: BrowserSearchEngine = BrowserSearchEngine.DUCKDUCKGO
    ): String = MediaUrlSanitizer.formatQueryOrUrl(input, searchEngine)

    fun resolveLocalMediaMimeType(uriOrName: String): ClassificationResult =
        MediaTypeClassifier.resolveLocalMediaMimeType(uriOrName)

    fun isAudioMimeOrUri(mimeType: String?, uriOrName: String): Boolean =
        MediaTypeClassifier.isAudioMimeOrUri(mimeType, uriOrName)
}
