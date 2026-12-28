package com.amresalehin.emregallery.core.media

import com.amresalehin.emregallery.browser.downloader.ScrapedMediaItem
import java.util.Locale
import kotlin.math.abs
import com.amresalehin.emregallery.browser.downloader.*

/**
 * Generates canonical deduplication keys, compares media quality, and merges duplicate scraped items.
 */
internal object MediaDeduplicationEngine {

    private val PINTEREST_HEX_ONLY_REGEX = Regex("""([0-9a-fA-F]{32})""")
    private val YT_THUMB_DEDUP_REGEX = Regex("""(?:ytimg\.com|youtube\.com)/(?:vi|vi_webp)/([a-zA-Z0-9_-]{11})/""")
    private val WP_DEDUP_RESIZE_REGEX = Regex("""-(?:\d{2,5}x\d{2,5}|scaled|thumb|medium|large|small)\.([a-zA-Z0-9]+)$""")
    private val SHOPIFY_DEDUP_RESIZE_REGEX = Regex("""_(?:\d{2,5}x\d{2,5}|\d{2,5}x|x\d{2,5}|pico|icon|thumb|small|compact|medium|large|grande|original|master|1024x1024|2048x2048)\.([a-zA-Z0-9]+)$""")
    private val REDDIT_PREVIEW_REGEX = Regex("""https?://preview\.redd\.it/""")
    private val REDDIT_EXTERNAL_PREVIEW_REGEX = Regex("""https?://external-preview\.redd\.it/""")
    private val RETINA_SUFFIX_REGEX = Regex("""@(?:\d+x|\d+\.\d+x)\.([a-zA-Z0-9]+)$""")
    private val FOLDER_DIMENSION_DESCRIPTOR_REGEX = Regex("""/(?:\d{2,5}x\d{0,5}|\d{0,5}x\d{2,5}|w\d{2,5}|h\d{2,5}|s\d{2,5}|width[_-]\d+|height[_-]\d+)/""")
    private val CLOUDFLARE_IMAGE_RESIZE_REGEX = Regex("""/cdn-cgi/image/[^/]+/""")
    private val CLOUDINARY_TRANSFORM_REGEX = Regex("""/(?:[a-z]_[a-zA-Z0-9_-]+,?)+/""")
    private val VIDEO_QUALITY_SUFFIX_REGEX = Regex("""(?:\.(?:144|240|360|480|720|1080|1440|2160)p(?:\.vp9|\.av1)?|[._-](?:144|240|360|480|720|1080|1440|2160)p)\.(webm|mp4|mkv)$""", RegexOption.IGNORE_CASE)
    private val RASTER_IMAGE_EXT_REGEX = Regex("""\.(?:jpe?g|webp|png|avif)$""", RegexOption.IGNORE_CASE)
    private val RESOLUTION_WH_REGEX = Regex("""(\d{2,5})\s*[xX*×]\s*(\d{2,5})""")
    private val RESOLUTION_P_REGEX = Regex("""(\d{3,4})p""", RegexOption.IGNORE_CASE)
    private val RESOLUTION_W_REGEX = Regex("""(\d{2,5})[wW]""")
    private val RESOLUTION_PX_REGEX = Regex("""(\d{2,5})px""", RegexOption.IGNORE_CASE)
    private val URL_RESOLUTION_WH_REGEX = Regex("""[/_-](\d{2,5})x(\d{2,5})[._/-]""")
    private val URL_FOLDER_DIM_REGEX = Regex("""/(\d{2,5})x/""")
    private val URL_PX_DIM_REGEX = Regex("""[/_-](\d{2,5})px[._/-]""")
    private val URL_QUERY_WIDTH_REGEX = Regex("""[?&](?:w|width)=(\d{2,5})""")
    private val PLACEHOLDER_TITLE_REGEX = Regex("""(?i)^(?:media|video|file|item)_\d+(?:\.[a-z0-9]+)?$""")
    private val SIZING_QUERY_PARAMS = setOf(
        "w", "width", "h", "height", "size", "s", "quality", "q",
        "fit", "crop", "auto", "format", "fmt", "fm", "f", "dpr", "lossless", "strip",
        "scale", "resize", "maxwidth", "maxheight",
        "sqp", "rs", "sigh", "sig", "sparams",
        "range", "ratebypass", "rn", "rbuf", "gir", "clen", "dur", "lmt"
    )

    /**
     * Creates a canonical deduplication key by removing non-functional tracking query parameters.
     */
    fun canonicalKey(url: String): String = deduplicationKey(url)

    /**
     * Creates a high-fidelity deduplication key that identifies identical media discovered
     * across different extraction engines (Static HTML, Live Browser, gallery-dl, yt-dlp).
     * Retains `itag` and `mime` query parameters so `/videoplayback` video-only and audio-only streams
     * do not collide on the same deduplication key.
     */
    fun deduplicationKey(url: String): String {
        return try {
            val resolved = OriginalMediaUrlResolver.resolveOriginalMedia(url).mediaUrl

            // If it's a data URI, hash its base64 content
            if (resolved.startsWith("data:", ignoreCase = true)) {
                return "data_uri_${abs(resolved.hashCode())}"
            }

            val clean = MediaUrlSanitizer.cleanMediaUrl(resolved)
            val noHash = clean.substringBefore("#")

            val withHttps = when {
                noHash.startsWith("http://", ignoreCase = true) -> "https://" + noHash.substring(7)
                noHash.startsWith("//") -> "https:$noHash"
                else -> noHash
            }

            val qIdx = withHttps.indexOf('?')
            val basePart = if (qIdx == -1) withHttps else withHttps.substring(0, qIdx)
            val queryPart = if (qIdx == -1) "" else withHttps.substring(qIdx + 1)

            val normalizedPath = try {
                java.net.URLDecoder.decode(basePart, "UTF-8").lowercase(Locale.ROOT)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                runCatching { android.util.Log.w("MediaClassifier", "Suppressed exception: ${e.message}", e) }
                basePart.lowercase(Locale.ROOT)
            }

            var normalizedHostAndPath = normalizedPath
                .replace("thumb.wikimedia.org", "upload.wikimedia.org")
                .replace(REDDIT_PREVIEW_REGEX, "https://i.redd.it/")
                .replace(REDDIT_EXTERNAL_PREVIEW_REGEX, "https://i.redd.it/")
                .replace(OriginalMediaUrlResolver.WP_PHOTON_CDN_REGEX, "https://i.wp.com/")

            // 1. Pinterest Deduplication Key: Content-addressable 32-hex hash
            if (normalizedHostAndPath.contains("pinimg.com")) {
                val pinHash = PINTEREST_HEX_ONLY_REGEX.find(normalizedHostAndPath)?.groupValues?.get(1)
                if (pinHash != null) {
                    return "pinimg:$pinHash"
                }
            }

            // 1b. YouTube Video Thumbnails: All resolution, crop, and format variants of the same video's thumbnail
            val ytThumbMatch = YT_THUMB_DEDUP_REGEX.find(normalizedHostAndPath)
            if (ytThumbMatch != null) {
                val videoId = ytThumbMatch.groupValues[1]
                return "ytthumb:$videoId"
            }

            // 2. Google User Content: Strip dynamic sizing modifiers (=w... / =s...)
            if (normalizedHostAndPath.contains("googleusercontent.com")) {
                normalizedHostAndPath = normalizedHostAndPath.substringBefore("=")
            }

            // 3. Imgur suffix stripping in deduplication key
            if (normalizedHostAndPath.contains("i.imgur.com/")) {
                val fn = normalizedHostAndPath.substringAfterLast('/')
                val id = fn.substringBeforeLast('.')
                val ext = fn.substringAfterLast('.', "")
                val m = OriginalMediaUrlResolver.IMGUR_THUMB_SUFFIX_REGEX.find(id)
                if (m != null) {
                    val root = normalizedHostAndPath.substringBeforeLast('/')
                    normalizedHostAndPath = "$root/${m.groupValues[1]}.$ext"
                }
            }

            // 4. WordPress / CMS resized image files (-300x200, -scaled, -thumb before extension)
            normalizedHostAndPath = normalizedHostAndPath.replace(
                WP_DEDUP_RESIZE_REGEX,
                ".$1"
            )

            // 5. Shopify CDN image size suffix (_1024x1024, _grande, _medium etc. before extension)
            normalizedHostAndPath = normalizedHostAndPath.replace(
                SHOPIFY_DEDUP_RESIZE_REGEX,
                ".$1"
            )

            // 6. Retina display image suffixes (@2x, @3x)
            normalizedHostAndPath = normalizedHostAndPath.replace(
                RETINA_SUFFIX_REGEX,
                ".$1"
            )

            // 7. Generic path folder dimension descriptors (e.g. /736x/, /236x/, /474x/, /1200x/, /300x200/, /w1200/, /h800/)
            normalizedHostAndPath = normalizedHostAndPath.replace(
                FOLDER_DIMENSION_DESCRIPTOR_REGEX,
                "/"
            )

            // 8. Cloudflare Image Resizing / Cloudinary / Imgix dynamic resize transform stripping (e.g. /cdn-cgi/image/.../ -> /, /c_scale,w_500/ -> /)
            normalizedHostAndPath = normalizedHostAndPath
                .replace(CLOUDFLARE_IMAGE_RESIZE_REGEX, "/")
                .replace(CLOUDINARY_TRANSFORM_REGEX, "/")

            // 9. Strip video quality / transcode suffixes to deduplicate multiple transcode qualities of same video
            val normalizedVideoPath = VIDEO_QUALITY_SUFFIX_REGEX.replace(normalizedHostAndPath) { match ->
                "." + match.groupValues[1]
            }

            // 10. Format variants normalization (raster image formats .jpg, .jpeg, .webp, .avif, .png of the same asset)
            // Deduplicate format variants by normalizing raster image extensions to .img
            val normalizedFormatPath = if (RASTER_IMAGE_EXT_REGEX.containsMatchIn(normalizedVideoPath)) {
                normalizedVideoPath.replace(RASTER_IMAGE_EXT_REGEX, ".img")
            } else {
                normalizedVideoPath
            }

            // Note: 'itag' and 'mime' are intentionally preserved so /videoplayback video-only and audio-only streams remain distinct
            val filteredQuery = if (queryPart.isNotBlank()) {
                queryPart.split("&").filter { param ->
                    val key = param.substringBefore("=").lowercase(Locale.ROOT)
                    !MediaUrlSanitizer.TRACKING_QUERY_PARAMS.contains(key) && !SIZING_QUERY_PARAMS.contains(key)
                }.sorted().joinToString("&")
            } else ""

            if (filteredQuery.isEmpty()) normalizedFormatPath else "$normalizedFormatPath?$filteredQuery"
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            runCatching { android.util.Log.w("MediaClassifier", "Suppressed exception: ${e.message}", e) }
            url.lowercase(Locale.ROOT)
        }
    }

    /**
     * Parses an approximate pixel area (width * height) from a media item's resolution hint or URL,
     * used for deterministic quality comparisons when deduplicating variants.
     */
    fun parsePixelArea(item: ScrapedMediaItem): Long? {
        return parsePixelArea(item.resolutionHint, item.url)
    }

    /**
     * Parses pixel area from resolution hint string or URL path.
     */
    fun parsePixelArea(resolutionHint: String?, url: String?): Long? {
        if (!resolutionHint.isNullOrBlank()) {
            val resMatch = RESOLUTION_WH_REGEX.find(resolutionHint)
            if (resMatch != null) {
                val w = resMatch.groupValues[1].toLongOrNull()
                val h = resMatch.groupValues[2].toLongOrNull()
                if (w != null && h != null && w > 0 && h > 0) {
                    return w * h
                }
            }
            val pMatch = RESOLUTION_P_REGEX.find(resolutionHint)
            if (pMatch != null) {
                val h = pMatch.groupValues[1].toLongOrNull()
                if (h != null && h > 0) return ((h * 16L) / 9L) * h
            }
            val wMatch = RESOLUTION_W_REGEX.find(resolutionHint)
            if (wMatch != null) {
                val w = wMatch.groupValues[1].toLongOrNull()
                if (w != null && w > 0) return w * w
            }
            val pxMatch = RESOLUTION_PX_REGEX.find(resolutionHint)
            if (pxMatch != null) {
                val px = pxMatch.groupValues[1].toLongOrNull()
                if (px != null && px > 0) return px * px
            }
        }

        if (!url.isNullOrBlank()) {
            if (url.contains("/originals/", ignoreCase = true)) {
                return 25_000_000L // Original master file ranks highest
            }
            val urlResMatch = URL_RESOLUTION_WH_REGEX.find(url)
            if (urlResMatch != null) {
                val w = urlResMatch.groupValues[1].toLongOrNull()
                val h = urlResMatch.groupValues[2].toLongOrNull()
                if (w != null && h != null && w > 0 && h > 0) {
                    return w * h
                }
            }
            val folderDimMatch = URL_FOLDER_DIM_REGEX.find(url)
            if (folderDimMatch != null) {
                val w = folderDimMatch.groupValues[1].toLongOrNull()
                if (w != null && w > 0) return w * w
            }
            val pxUrlMatch = URL_PX_DIM_REGEX.find(url)
            if (pxUrlMatch != null) {
                val px = pxUrlMatch.groupValues[1].toLongOrNull()
                if (px != null && px > 0) return px * px
            }
            val queryWidthMatch = URL_QUERY_WIDTH_REGEX.find(url)
            if (queryWidthMatch != null) {
                val w = queryWidthMatch.groupValues[1].toLongOrNull()
                if (w != null && w > 0) return w * w
            }
        }
        return null
    }

    /**
     * Compares two duplicate scraped media items to determine which offers superior quality
     * (e.g. master original over thumbnail, higher pixel resolution, larger file size, preferred format).
     * Returns > 0 if [a] is higher quality, < 0 if [b] is higher quality, 0 if equivalent.
     */
    fun compareMediaQuality(a: ScrapedMediaItem, b: ScrapedMediaItem): Int {
        // 1. Originals master URL preference
        val aIsOriginals = a.url.contains("/originals/", ignoreCase = true)
        val bIsOriginals = b.url.contains("/originals/", ignoreCase = true)
        if (aIsOriginals && !bIsOriginals) return 1
        if (!aIsOriginals && bIsOriginals) return -1

        // 2. Direct upload vs thumbnail/transcoded path
        val aIsThumb = a.url.contains("/thumb/") || a.url.contains("/transcoded/")
        val bIsThumb = b.url.contains("/thumb/") || b.url.contains("/transcoded/")
        if (!aIsThumb && bIsThumb) return 1
        if (aIsThumb && !bIsThumb) return -1

        // 3. Pixel area from resolutionHint or URL
        val aArea = parsePixelArea(a)
        val bArea = parsePixelArea(b)
        if (aArea != null && bArea != null && aArea != bArea) {
            return aArea.compareTo(bArea)
        }
        if (aArea != null && bArea == null) return 1
        if (aArea == null && bArea != null) return -1

        // 4. File size in bytes
        val aSize = a.sizeBytes ?: 0L
        val bSize = b.sizeBytes ?: 0L
        if (aSize != bSize) {
            return aSize.compareTo(bSize)
        }

        // 5. Format preference for master downloads (JPEG / JPG / PNG over lossy WEBP / AVIF)
        val formatPriority = mapOf("PNG" to 4, "JPEG" to 3, "JPG" to 3, "WEBP" to 2, "AVIF" to 1)
        val aFmt = formatPriority[a.format.uppercase(Locale.ROOT)] ?: 0
        val bFmt = formatPriority[b.format.uppercase(Locale.ROOT)] ?: 0
        if (aFmt != bFmt) {
            return aFmt.compareTo(bFmt)
        }

        // 6. Prefer candidate with existing thumbnail preview
        if (a.thumbnailUrl != null && b.thumbnailUrl == null) return 1
        if (a.thumbnailUrl == null && b.thumbnailUrl != null) return -1

        // 7. Prefer candidate with known positive duration
        val aDur = a.durationMillis?.takeIf { it > 0L }
        val bDur = b.durationMillis?.takeIf { it > 0L }
        if (aDur != null && bDur == null) return 1
        if (aDur == null && bDur != null) return -1

        return 0
    }

    /**
     * Merges two discoveries of the same media URL without losing useful preview or request data.
     * Quality selects the primary item, while the secondary item can still contribute a poster,
     * duration, authentication headers, metadata, and page provenance.
     */
    fun mergeScrapedMediaItems(
        existing: ScrapedMediaItem,
        incoming: ScrapedMediaItem
    ): ScrapedMediaItem {
        val incomingIsPreferred = compareMediaQuality(incoming, existing) > 0
        val preferred = if (incomingIsPreferred) incoming else existing
        val secondary = if (incomingIsPreferred) existing else incoming

        val mergedHeaders = linkedMapOf<String, String>()
        fun mergeHeaders(source: Map<String, String>) {
            source.forEach { (name, value) ->
                val previousName = mergedHeaders.keys.firstOrNull { it.equals(name, ignoreCase = true) }
                if (previousName != null) mergedHeaders.remove(previousName)
                mergedHeaders[name] = value
            }
        }
        mergeHeaders(secondary.downloadHeaders)
        mergeHeaders(preferred.downloadHeaders)

        val engines = listOf(
            existing.provenance.extractorEngine,
            incoming.provenance.extractorEngine
        ).filter { it.isNotBlank() }.distinct()
        fun isPlaceholderTitle(value: String): Boolean {
            val normalized = value.trim()
            return normalized.isBlank() ||
                PLACEHOLDER_TITLE_REGEX.matches(normalized)
        }
        val mergedTitle = if (
            isPlaceholderTitle(preferred.title) && !isPlaceholderTitle(secondary.title)
        ) secondary.title else preferred.title

        return preferred.copy(
            id = existing.id,
            title = mergedTitle,
            thumbnailUrl = preferred.thumbnailUrl ?: secondary.thumbnailUrl,
            durationMillis = preferred.durationMillis ?: secondary.durationMillis,
            provenance = preferred.provenance.copy(
                extractorEngine = engines.joinToString(" + "),
                pageUrl = preferred.provenance.pageUrl.ifBlank { secondary.provenance.pageUrl },
                domSelector = preferred.provenance.domSelector ?: secondary.provenance.domSelector
            ),
            downloadHeaders = mergedHeaders,
            metadata = secondary.metadata + preferred.metadata
        )
    }

    /**
     * Deduplicates a list of scraped media items discovered by one or more extraction engines.
     * When duplicates are identified:
     * - Retains the item with the highest resolution / quality / full original URL
     * - Retains valid thumbnails from either source
     * - Combines provenance info (indicating multiple scrapers identified the item)
     * - Preserves required download headers
     */
    fun deduplicateScrapedItems(items: List<ScrapedMediaItem>): List<ScrapedMediaItem> {
        if (items.isEmpty()) return emptyList()

        val grouped = LinkedHashMap<String, MutableList<ScrapedMediaItem>>()
        for (item in items) {
            val key = deduplicationKey(item.url)
            val list = grouped.getOrPut(key) { mutableListOf() }
            list.add(item)
        }

        val result = mutableListOf<ScrapedMediaItem>()
        for ((_, group) in grouped) {
            if (group.size == 1) {
                result.add(group[0])
            } else {
                var best = group[0]
                for (i in 1 until group.size) {
                    if (compareMediaQuality(group[i], best) > 0) {
                        best = group[i]
                    }
                }

                val engines = group.map { it.provenance.extractorEngine }.distinct()
                val mergedProvenance = if (engines.size > 1) {
                    best.provenance.copy(
                        extractorEngine = engines.joinToString(" + ")
                    )
                } else {
                    best.provenance
                }

                val bestThumb = best.thumbnailUrl ?: group.firstNotNullOfOrNull { it.thumbnailUrl }
                val mergedResolution = group.firstOrNull {
                    !it.resolutionHint.isNullOrBlank() && it.resolutionHint != "Network"
                }?.resolutionHint ?: best.resolutionHint
                val mergedDuration = best.durationMillis?.takeIf { it > 0L }
                    ?: group.firstNotNullOfOrNull { it.durationMillis?.takeIf { d -> d > 0L } }

                val mergedHeaders = mutableMapOf<String, String>()
                for (cand in group) {
                    mergedHeaders.putAll(cand.downloadHeaders)
                }

                val resolvedOriginalUrl = OriginalMediaUrlResolver.resolveOriginalMedia(best.url).mediaUrl
                val mergedMetadata = group.fold(emptyMap<String, String>()) { accumulated, candidate ->
                    accumulated + candidate.metadata
                } + best.metadata
                val merged = best.copy(
                    url = resolvedOriginalUrl,
                    thumbnailUrl = bestThumb,
                    resolutionHint = mergedResolution,
                    durationMillis = mergedDuration,
                    provenance = mergedProvenance,
                    downloadHeaders = mergedHeaders,
                    metadata = mergedMetadata
                )
                result.add(merged)
            }
        }

        // Video poster folding: If a video is present, fold standalone images matching its poster/thumbnail into the video
        val videoThumbKeys = mutableSetOf<String>()
        for (item in result) {
            if (item.isVideo) {
                item.thumbnailUrl?.let { videoThumbKeys.add(deduplicationKey(it)) }
                val ytId = OriginalMediaUrlResolver.extractYouTubeVideoId(item.url) ?:
                           item.thumbnailUrl?.let { OriginalMediaUrlResolver.extractYouTubeVideoId(it) } ?:
                           OriginalMediaUrlResolver.extractYouTubeVideoId(item.provenance.pageUrl)
                if (ytId != null) {
                    videoThumbKeys.add("ytthumb:${ytId.lowercase(Locale.ROOT)}")
                }
            }
        }

        if (videoThumbKeys.isEmpty()) {
            return result
        }

        val finalResult = mutableListOf<ScrapedMediaItem>()
        for (item in result) {
            if (!item.isVideo) {
                val itemKey = deduplicationKey(item.url)
                if (itemKey in videoThumbKeys) {
                    val matchingVideoIdx = finalResult.indexOfFirst { v ->
                        val vUrlYt = OriginalMediaUrlResolver.extractYouTubeVideoId(v.url)?.lowercase(Locale.ROOT)
                        val vThumbYt = v.thumbnailUrl?.let { OriginalMediaUrlResolver.extractYouTubeVideoId(it)?.lowercase(Locale.ROOT) }
                        val vPageYt = OriginalMediaUrlResolver.extractYouTubeVideoId(v.provenance.pageUrl)?.lowercase(Locale.ROOT)
                        v.isVideo && (
                            (v.thumbnailUrl != null && deduplicationKey(v.thumbnailUrl) == itemKey) ||
                            (vUrlYt != null && "ytthumb:$vUrlYt" == itemKey) ||
                            (vThumbYt != null && "ytthumb:$vThumbYt" == itemKey) ||
                            (vPageYt != null && "ytthumb:$vPageYt" == itemKey)
                        )
                    }
                    if (matchingVideoIdx != -1) {
                        val matchingVideo = finalResult[matchingVideoIdx]
                        if (matchingVideo.thumbnailUrl == null || compareMediaQuality(item, matchingVideo.copy(url = matchingVideo.thumbnailUrl)) > 0) {
                            finalResult[matchingVideoIdx] = matchingVideo.copy(thumbnailUrl = item.thumbnailUrl ?: item.url)
                        }
                    }
                    continue
                }
            }
            finalResult.add(item)
        }
        return finalResult
    }
}
