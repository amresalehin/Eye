package com.amresalehin.emregallery.browser.downloader

import java.util.Locale
import com.amresalehin.emregallery.core.media.*

/**
 * Resolves CDN thumbnails and transcoded URLs to their full-resolution original master media URLs.
 */
internal object OriginalMediaUrlResolver {

    private val WIKIMEDIA_THUMB_REGEX = Regex(
        """^https?://(?:upload|thumb)\.wikimedia\.org/wikipedia/([^/]+)/thumb/([0-9a-fA-F]/[0-9a-fA-F]{2}/([^/]+))/.+"""
    )
    private val MEDIAWIKI_GENERIC_THUMB_REGEX = Regex(
        """^(https?://[^/]+(?:/[^/]+)*?)/thumb/([0-9a-fA-F]/[0-9a-fA-F]{2}/([^/]+))/.+"""
    )
    private val WIKIMEDIA_TRANSCODE_REGEX = Regex(
        """^https?://(?:upload|thumb)\.wikimedia\.org/wikipedia/([^/]+)/transcoded/([0-9a-fA-F]/[0-9a-fA-F]{2}/([^/]+))/.+"""
    )
    private val MEDIAWIKI_GENERIC_TRANSCODE_REGEX = Regex(
        """^(https?://[^/]+(?:/[^/]+)*?)/transcoded/([0-9a-fA-F]/[0-9a-fA-F]{2}/([^/]+))/.+"""
    )
    private val PINTEREST_HEX_EXT_REGEX = Regex("""([0-9a-fA-F]{32})(?:\.([a-zA-Z0-9]+))?""")
    private val YT_THUMB_FULL_REGEX = Regex("""^https?://(?:i[0-4]?|img)\.ytimg\.com/(?:vi|vi_webp)/([a-zA-Z0-9_-]{11})/([a-zA-Z0-9_-]+)""")
    private val YT_THUMB_EXTRACT_REGEX = Regex("""(?:ytimg\.com|youtube\.com)/(?:vi|vi_webp)/([a-zA-Z0-9_-]{11})""")
    private val YT_VIDEO_ID_REGEX = Regex("""(?:youtu\.be/|youtube\.com/(?:embed/|v/|shorts/|watch\?v=|watch\?.+&v=))([a-zA-Z0-9_-]{11})""")
    internal val IMGUR_THUMB_SUFFIX_REGEX = Regex("""^([a-zA-Z0-9]{5,8})(?:[smlhbt]|_d)$""")
    internal val WP_PHOTON_CDN_REGEX = Regex("""https?://i[0-3]\.wp\.com/""")
    private val WP_RESIZE_UPLOAD_REGEX = Regex("""-(?:\d{2,5}x\d{2,5}|scaled)\.([a-zA-Z0-9]+)$""", RegexOption.IGNORE_CASE)
    private val SHOPIFY_RESIZE_REGEX = Regex("""_(?:\d{2,5}x\d{2,5}|\d{2,5}x|x\d{2,5}|pico|icon|thumb|small|compact|medium|large|grande|original|master|1024x1024|2048x2048)\.([a-zA-Z0-9]+)$""", RegexOption.IGNORE_CASE)

    /**
     * Resolves a media URL to its original full-resolution master file URL across major CDNs
     * (Wikimedia, Reddit, Imgur, Twitter/X, WordPress/Jetpack, Base64 Data URIs)
     * while preserving the sharp thumbnail URL for immediate preview.
     */
    fun resolveOriginalMedia(rawUrl: String): MediaClassifier.ResolvedMediaInfo {
        val trimmed = rawUrl.trim()
        val normalized = if (trimmed.startsWith("//")) "https:$trimmed" else trimmed

        // 0. Base64 Data URI handling (embedded artwork)
        if (normalized.startsWith("data:image/", ignoreCase = true)) {
            val dataInfo = MediaUrlSanitizer.parseDataUriInfo(normalized)
            if (dataInfo != null) {
                return MediaClassifier.ResolvedMediaInfo(
                    mediaUrl = normalized,
                    thumbnailUrl = normalized,
                    cleanTitle = dataInfo.cleanTitle
                )
            }
        }

        // 0b. Pinterest image CDN (i.pinimg.com / *.pinimg.com -> originals full resolution master)
        if (normalized.contains("pinimg.com")) {
            val cleanUrl = normalized.substringBefore("?").substringBefore("#").trimEnd('/')
            val match = PINTEREST_HEX_EXT_REGEX.find(cleanUrl)
            if (match != null) {
                val hash = match.groupValues[1]
                val rawExt = match.groupValues.getOrNull(2)?.lowercase(Locale.ROOT)
                val ext = if (rawExt.isNullOrBlank() || rawExt == "jpeg" || rawExt == "webp") "jpg" else rawExt
                val p1 = hash.substring(0, 2)
                val p2 = hash.substring(2, 4)
                val p3 = hash.substring(4, 6)
                val originalUrl = "https://i.pinimg.com/originals/$p1/$p2/$p3/$hash.$ext"
                return MediaClassifier.ResolvedMediaInfo(
                    mediaUrl = originalUrl,
                    thumbnailUrl = normalized,
                    cleanTitle = "$hash.$ext"
                )
            }
        }

        // 0c. YouTube video thumbnails (i.ytimg.com/vi/<id>/... -> clean master resolution)
        val ytMatch = YT_THUMB_FULL_REGEX.find(normalized)
        if (ytMatch != null) {
            val videoId = ytMatch.groupValues[1]
            val variant = ytMatch.groupValues[2]
            val masterVariant = if (variant == "oar2") "oar2" else if (variant == "frame0") "maxresdefault" else variant
            val originalUrl = "https://i.ytimg.com/vi/$videoId/$masterVariant.jpg"
            return MediaClassifier.ResolvedMediaInfo(
                mediaUrl = originalUrl,
                thumbnailUrl = normalized,
                cleanTitle = "youtube_${videoId}_$variant.jpg"
            )
        }

        // 1. Reddit Preview CDN (preview.redd.it / external-preview.redd.it -> i.redd.it)
        if (normalized.contains("preview.redd.it") || normalized.contains("external-preview.redd.it")) {
            val cleanPath = normalized.substringBefore("?")
            val fileName = cleanPath.substringAfterLast('/')
            val originalUrl = "https://i.redd.it/$fileName"
            val cleanTitle = runCatching { java.net.URLDecoder.decode(fileName, "UTF-8") }.getOrDefault(fileName)
            return MediaClassifier.ResolvedMediaInfo(
                mediaUrl = originalUrl,
                thumbnailUrl = normalized,
                cleanTitle = cleanTitle
            )
        }

        // 2. Imgur thumbnail suffix stripping (i.imgur.com/{id}{s|m|l|h|b|_d}.{ext} -> full resolution)
        if (normalized.contains("i.imgur.com/")) {
            val cleanUrl = normalized.substringBefore("?")
            val fileName = cleanUrl.substringAfterLast('/')
            val baseId = fileName.substringBeforeLast('.')
            val ext = fileName.substringAfterLast('.', "")
            val match = IMGUR_THUMB_SUFFIX_REGEX.find(baseId)
            if (match != null) {
                val masterId = match.groupValues[1]
                val originalExt = if (ext.equals("webp", ignoreCase = true) || ext.isEmpty()) "jpg" else ext
                val originalUrl = "https://i.imgur.com/$masterId.$originalExt"
                return MediaClassifier.ResolvedMediaInfo(
                    mediaUrl = originalUrl,
                    thumbnailUrl = normalized,
                    cleanTitle = "$masterId.$originalExt"
                )
            }
        }

        // 3. Twitter / X Media CDN (pbs.twimg.com/media/{id}?name=small -> name=orig)
        if (normalized.contains("pbs.twimg.com/media/")) {
            val noHash = normalized.substringBefore("#")
            val qIdx = noHash.indexOf('?')
            val base = if (qIdx == -1) noHash else noHash.substring(0, qIdx)
            val query = if (qIdx == -1) "" else noHash.substring(qIdx + 1)
            val formatParam = query.split("&").firstOrNull { it.startsWith("format=", ignoreCase = true) } ?: "format=jpg"
            val originalUrl = "$base?$formatParam&name=orig"
            val fileName = base.substringAfterLast('/')
            val ext = formatParam.substringAfter("format=").ifBlank { "jpg" }
            return MediaClassifier.ResolvedMediaInfo(
                mediaUrl = originalUrl,
                thumbnailUrl = normalized,
                cleanTitle = "$fileName.$ext"
            )
        }

        // 4. WordPress / Jetpack Photon CDN (i0.wp.com, i1.wp.com -> original unscaled image)
        if (WP_PHOTON_CDN_REGEX.containsMatchIn(normalized)) {
            val unwrapped = normalized.replace(WP_PHOTON_CDN_REGEX, "https://")
            val cleanOriginal = unwrapped.substringBefore("?")
            val fileName = cleanOriginal.substringAfterLast('/')
            return MediaClassifier.ResolvedMediaInfo(
                mediaUrl = cleanOriginal,
                thumbnailUrl = normalized,
                cleanTitle = fileName
            )
        }

        // 4b. WordPress resized uploads (-WxH or -scaled before extension -> master file)
        if (normalized.contains("/wp-content/uploads/")) {
            val cleanUrl = normalized.substringBefore("?")
            if (WP_RESIZE_UPLOAD_REGEX.containsMatchIn(cleanUrl)) {
                val masterUrl = WP_RESIZE_UPLOAD_REGEX.replace(cleanUrl, ".$1")
                val fileName = masterUrl.substringAfterLast('/')
                return MediaClassifier.ResolvedMediaInfo(
                    mediaUrl = masterUrl,
                    thumbnailUrl = normalized,
                    cleanTitle = fileName
                )
            }
        }

        // 4c. Shopify CDN resized images (_WxH or _large etc. before extension)
        if (normalized.contains("cdn.shopify.com")) {
            val cleanUrl = normalized.substringBefore("?")
            if (SHOPIFY_RESIZE_REGEX.containsMatchIn(cleanUrl)) {
                val masterUrl = SHOPIFY_RESIZE_REGEX.replace(cleanUrl, ".$1")
                val fileName = masterUrl.substringAfterLast('/')
                return MediaClassifier.ResolvedMediaInfo(
                    mediaUrl = masterUrl,
                    thumbnailUrl = normalized,
                    cleanTitle = fileName
                )
            }
        }

        // 4d. Google User Content (lh3.googleusercontent.com etc. =w... / =s...)
        if (normalized.contains("googleusercontent.com")) {
            val base = normalized.substringBefore("=")
            val originalUrl = "$base=s0"
            return MediaClassifier.ResolvedMediaInfo(
                mediaUrl = originalUrl,
                thumbnailUrl = normalized,
                cleanTitle = base.substringAfterLast('/')
            )
        }

        // 5. Wikimedia Commons / Wikipedia thumbnails
        val wmMatch = WIKIMEDIA_THUMB_REGEX.find(normalized)
        if (wmMatch != null) {
            val project = wmMatch.groupValues[1]
            val subpath = wmMatch.groupValues[2]
            val rawFileName = wmMatch.groupValues[3]
            val originalUrl = "https://upload.wikimedia.org/wikipedia/$project/$subpath"
            val cleanTitle = runCatching { java.net.URLDecoder.decode(rawFileName, "UTF-8") }.getOrDefault(rawFileName)
            return MediaClassifier.ResolvedMediaInfo(
                mediaUrl = originalUrl,
                thumbnailUrl = normalized,
                cleanTitle = cleanTitle
            )
        }

        // 6. Wikimedia Commons / Wikipedia transcoded videos (.../transcoded/hash/hash2/filename.webm/filename.webm.480p.vp9.webm)
        val wmTranscodeMatch = WIKIMEDIA_TRANSCODE_REGEX.find(normalized)
        if (wmTranscodeMatch != null) {
            val project = wmTranscodeMatch.groupValues[1]
            val subpath = wmTranscodeMatch.groupValues[2]
            val rawFileName = wmTranscodeMatch.groupValues[3]
            val originalUrl = "https://upload.wikimedia.org/wikipedia/$project/$subpath"
            val cleanTitle = runCatching { java.net.URLDecoder.decode(rawFileName, "UTF-8") }.getOrDefault(rawFileName)
            return MediaClassifier.ResolvedMediaInfo(
                mediaUrl = originalUrl,
                thumbnailUrl = normalized,
                cleanTitle = cleanTitle
            )
        }

        // 7. Generic MediaWiki installations (.../thumb/hash/hash2/filename/...)
        if (normalized.contains("/thumb/")) {
            val mwMatch = MEDIAWIKI_GENERIC_THUMB_REGEX.find(normalized)
            if (mwMatch != null) {
                val uploadBase = mwMatch.groupValues[1]
                val subpath = mwMatch.groupValues[2]
                val rawFileName = mwMatch.groupValues[3]
                val originalUrl = "$uploadBase/$subpath"
                val cleanTitle = runCatching { java.net.URLDecoder.decode(rawFileName, "UTF-8") }.getOrDefault(rawFileName)
                return MediaClassifier.ResolvedMediaInfo(
                    mediaUrl = originalUrl,
                    thumbnailUrl = normalized,
                    cleanTitle = cleanTitle
                )
            }
        }

        // 8. Generic MediaWiki installations transcoded videos
        if (normalized.contains("/transcoded/")) {
            val mwTranscodeMatch = MEDIAWIKI_GENERIC_TRANSCODE_REGEX.find(normalized)
            if (mwTranscodeMatch != null) {
                val uploadBase = mwTranscodeMatch.groupValues[1]
                val subpath = mwTranscodeMatch.groupValues[2]
                val rawFileName = mwTranscodeMatch.groupValues[3]
                val originalUrl = "$uploadBase/$subpath"
                val cleanTitle = runCatching { java.net.URLDecoder.decode(rawFileName, "UTF-8") }.getOrDefault(rawFileName)
                return MediaClassifier.ResolvedMediaInfo(
                    mediaUrl = originalUrl,
                    thumbnailUrl = normalized,
                    cleanTitle = cleanTitle
                )
            }
        }

        return MediaClassifier.ResolvedMediaInfo(
            mediaUrl = normalized,
            thumbnailUrl = null,
            cleanTitle = null
        )
    }

    /**
     * Extracts an 11-character YouTube video ID from a watch/shorts/embed URL or thumbnail CDN URL.
     */
    fun extractYouTubeVideoId(url: String?): String? {
        if (url.isNullOrBlank()) return null
        val m = YT_VIDEO_ID_REGEX.find(url)
        if (m != null) return m.groupValues[1]
        return YT_THUMB_EXTRACT_REGEX.find(url)?.groupValues?.get(1)
    }
}
