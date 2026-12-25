package com.amresalehin.emregallery.core.media

import java.net.URI
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.abs
import com.amresalehin.emregallery.browser.adblock.AdBlockEngine
import com.amresalehin.emregallery.browser.downloader.ScrapedMediaItem
import com.amresalehin.emregallery.core.catalog.MediaItem

/**
 * Content kind is independent from the protocol used to deliver it.
 */
enum class MediaKind(val label: String, val singularLabel: String) {
    IMAGE("Images", "Image"), VIDEO("Videos", "Video"), AUDIO("Audio", "Audio"),
    DOCUMENT("Documents", "Document"), ARCHIVE("Archives", "Archive"),
    SUBTITLE("Subtitles", "Subtitle"), PLAYLIST("Playlists", "Playlist"),
    FONT("Fonts", "Font"), MODEL_3D("3D Models", "3D model"), OTHER("Other", "File");

    fun toLegacyCategory(): MediaCategory = when (this) {
        IMAGE -> MediaCategory.IMAGES; VIDEO -> MediaCategory.VIDEOS; AUDIO -> MediaCategory.AUDIO
        DOCUMENT -> MediaCategory.DOCUMENTS; ARCHIVE -> MediaCategory.ARCHIVES
        SUBTITLE -> MediaCategory.SUBTITLES; PLAYLIST -> MediaCategory.PLAYLISTS
        FONT -> MediaCategory.FONTS; MODEL_3D -> MediaCategory.MODELS_3D; OTHER -> MediaCategory.OTHER
    }

    companion object {
        fun fromStorage(value: String?, fallback: MediaKind = OTHER): MediaKind {
            val key = value?.trim()?.uppercase(Locale.ROOT).orEmpty().replace('-', '_').replace(' ', '_')
            return when (key) {
                "IMAGE", "IMAGES", "PHOTO", "PHOTOS" -> IMAGE
                "VIDEO", "VIDEOS", "STREAM", "STREAMS" -> VIDEO
                "AUDIO", "MUSIC" -> AUDIO
                "DOCUMENT", "DOCUMENTS", "DOC" -> DOCUMENT
                "ARCHIVE", "ARCHIVES", "COMPRESSED" -> ARCHIVE
                "SUBTITLE", "SUBTITLES", "CAPTIONS" -> SUBTITLE
                "PLAYLIST", "PLAYLISTS" -> PLAYLIST
                "FONT", "FONTS" -> FONT
                "MODEL_3D", "3D_MODEL", "3D_MODELS", "MODEL3D" -> MODEL_3D
                "OTHER", "FILE", "FILES" -> OTHER
                else -> fallback
            }
        }
        fun infer(url: String, mimeType: String? = null, isVideo: Boolean = false,
                  isAudio: Boolean = false, isStream: Boolean = false, legacyCategory: String? = null): MediaKind {
            // Explicit extractor semantics can be more reliable than a misleading preview MIME
            // (e.g. a video payload accompanied by image/gif poster metadata).
            if (isAudio) return AUDIO
            if (isVideo || isStream) return VIDEO
            val c = MediaClassifier.classify(url, mimeType)
            if (c.mediaKind != OTHER) return c.mediaKind
            return fromStorage(legacyCategory, c.mediaKind)
        }
    }
}

enum class DeliveryProtocol(val label: String) {
    DIRECT("Direct"), PROGRESSIVE_HTTP("Progressive HTTP"), HLS("HLS"), DASH("DASH"), OTHER("Other");
    companion object {
        fun fromStorage(value: String?, fallback: DeliveryProtocol = DIRECT): DeliveryProtocol =
            when (value?.trim()?.uppercase(Locale.ROOT).orEmpty()) {
                "HLS", "M3U8", "HLS (M3U8)" -> HLS
                "DASH", "MPD", "DASH (MPD)" -> DASH
                "PROGRESSIVE_HTTP", "PROGRESSIVE", "HTTP" -> PROGRESSIVE_HTTP
                "DIRECT", "FILE" -> DIRECT
                "OTHER" -> OTHER
                else -> fallback
            }
        fun infer(url: String, mimeType: String? = null, legacyStream: Boolean = false): DeliveryProtocol {
            val path = url.lowercase(Locale.ROOT).substringBefore('?').substringBefore('#')
            val mime = mimeType?.lowercase(Locale.ROOT).orEmpty()
            return when {
                path.endsWith(".m3u8") || mime.contains("mpegurl") -> HLS
                path.endsWith(".mpd") || mime.contains("dash+xml") -> DASH
                legacyStream -> OTHER
                path.startsWith("http://") || path.startsWith("https://") -> PROGRESSIVE_HTTP
                else -> DIRECT
            }
        }
    }
}

/** Live state must be inferred from manifest/player evidence, never from HLS/DASH alone. */
enum class LiveStatus(val label: String) {
    LIVE("Live"), VOD("VOD"), EVENT("Event"), UNKNOWN("Unknown");
    companion object {
        fun fromStorage(value: String?, fallback: LiveStatus = UNKNOWN): LiveStatus =
            value?.trim()?.uppercase(Locale.ROOT)?.let { key -> values().firstOrNull { it.name == key } } ?: fallback
    }
}

/** Legacy category retained for backwards-compatible persisted records and extractor payloads. */
enum class MediaCategory(val label: String) {
    ALL("All"), IMAGES("Images"), VIDEOS("Videos"), AUDIO("Audio"), STREAMS("Streams"),
    DOCUMENTS("Documents"), ARCHIVES("Archives"), SUBTITLES("Subtitles"), PLAYLISTS("Playlists"),
    FONTS("Fonts"), MODELS_3D("3D Models"), OTHER("Other")
}

/**
 * Extraction source indicator for transparency.
 */
enum class ExtractionSource(val label: String) {
    GALLERY_DL("gallery-dl"),
    STATIC_HTML("HTML"),
    DOM_SCRAPE("DOM"),
    CSS_BACKGROUND("CSS"),
    SRCSET("Srcset"),
    NETWORK_INTERCEPT("Network"),
    IFRAME("iFrame")
}

/**
 * Normalizes, classifies, and deduplicates media URLs discovered via static HTML scraping
 * or live browser network interception.
 */
object MediaClassifier {

    /**
     * Identifies GIF images consistently across gallery, search, and viewer flows.
     * Explicit video metadata wins over a misleading GIF filename; an explicit non-GIF
     * image MIME also wins over a stale or incorrect extension.
     */
    fun isGif(item: MediaItem): Boolean = isGif(item.name, item.mimeType, item.isVideo)

    fun isGif(name: String, mimeType: String? = null, isVideo: Boolean = false): Boolean {
        val mime = mimeType
            ?.substringBefore(';')
            ?.trim()
            ?.lowercase(Locale.ROOT)
            .orEmpty()
        if (isVideo || mime.startsWith("video/")) return false
        if (mime == "image/gif" || mime == "image/x-gif") return true
        if (mime.startsWith("image/")) return false

        val cleanName = name.trim().substringBefore('?').substringBefore('#')
        return cleanName.endsWith(".gif", ignoreCase = true)
    }

    // Common tracking and analytics domains or path segments to exclude
    private val TRACKING_PATTERNS = listOf(
        "google-analytics", "analytics", "doubleclick", "pixel", "1x1", "tracking",
        "beacon", "telemetry", "hotjar", "clarity.ms", "stats.wp.com", "facebook.com/tr"
    )

    // Query parameters that should be stripped to produce canonical deduplication keys
    private val TRACKING_QUERY_PARAMS = setOf(
        "utm_source", "utm_medium", "utm_campaign", "utm_term", "utm_content",
        "fbclid", "gclid", "msclkid", "ref", "source", "_ga", "_gl", "_t", "cachebust",
        "range", "bytestart", "byteend", "bytes", "rn", "sq", "sver", "live", "cpn",
        "chunk", "seg", "segment", "frag", "part", "subpart"
    )

    private val STREAMING_SLICE_PARAMS = setOf(
        "range", "bytestart", "byteend", "bytes", "rn", "sq", "live", "cpn", "sver", "chunk", "seg", "part"
    )

    /**
     * Checks if a string is a substantial, legitimate Base64 inline data URI (e.g. artwork, canvas exports),
     * while rejecting tiny spacer GIFs, 1x1 transparent tracking pixels, and empty vectors.
     */
    fun isSubstantialDataUri(url: String): Boolean {
        val trimmed = url.trim()
        if (!trimmed.startsWith("data:image/", ignoreCase = true)) return false
        // Exclude SVG/XML data URIs which are placeholders/spacers
        if (trimmed.contains("svg+xml", ignoreCase = true) || trimmed.contains("<svg", ignoreCase = true) || trimmed.contains("PHN2Zy", ignoreCase = true)) return false
        // Exclude tiny spacers, 1x1 pixel tracking GIFs (< 2048 characters base64)
        if (trimmed.length < 2048) return false
        // Known 1x1 transparent GIF signature
        if (trimmed.contains("R0lGODlhAQABA", ignoreCase = true)) return false
        return trimmed.contains(";base64,", ignoreCase = true)
    }

    data class DataUriInfo(
        val mimeType: String,
        val format: String,
        val estimatedSizeBytes: Long,
        val cleanTitle: String
    )

    fun parseDataUriInfo(dataUri: String): DataUriInfo? {
        if (!isSubstantialDataUri(dataUri)) return null
        val header = dataUri.substringBefore(";base64,").removePrefix("data:").trim().lowercase(Locale.ROOT)
        val mimeType = if (header.isBlank()) "image/png" else header
        val format = when {
            mimeType.contains("png") -> "PNG"
            mimeType.contains("webp") -> "WEBP"
            mimeType.contains("gif") -> "GIF"
            mimeType.contains("svg") -> "SVG"
            else -> "JPEG"
        }
        val ext = format.lowercase(Locale.ROOT)
        val base64Payload = dataUri.substringAfter(";base64,", "")
        val estimatedBytes = (base64Payload.length * 3L) / 4L
        val cleanTitle = "embedded_artwork_${abs(dataUri.hashCode()) % 100000}.$ext"
        return DataUriInfo(
            mimeType = mimeType,
            format = format,
            estimatedSizeBytes = estimatedBytes,
            cleanTitle = cleanTitle
        )
    }

    /**
     * Estimates the size in bytes of a data URI without loading full bitmap into memory.
     */
    fun estimateDataUriSizeBytes(url: String): Long? {
        if (!url.startsWith("data:", ignoreCase = true)) return null
        val base64Payload = url.substringAfter(";base64,", "")
        if (base64Payload.isNotEmpty()) {
            return (base64Payload.length * 3L) / 4L
        }
        val commaIdx = url.indexOf(',')
        if (commaIdx != -1) {
            return (url.length - commaIdx - 1).toLong()
        }
        return null
    }

    /**
     * True when a URL represents a playlist/stream manifest rather than an image preview.
     */
    fun isStreamManifestUrl(url: String): Boolean {
        val path = url.substringBefore('?').substringBefore('#').lowercase(Locale.ROOT)
        return path.endsWith(".m3u8") || path.endsWith(".mpd") ||
            path.endsWith(".m3u") || path.endsWith(".ism/manifest")
    }

    /**
     * Cleans streaming slice and sequence query parameters from a media URL.
     * Prevents downloading only a 1MB partial fragment or single byte-range slice of a video.
     */
    fun cleanMediaUrl(url: String): String {
        return try {
            val noHash = url.substringBefore("#")
            val qIdx = noHash.indexOf('?')
            if (qIdx == -1) return noHash
            val base = noHash.substring(0, qIdx)
            val query = noHash.substring(qIdx + 1)
            val remainingParams = query.split("&").filter { param ->
                val key = param.substringBefore("=").lowercase(Locale.ROOT)
                !STREAMING_SLICE_PARAMS.contains(key)
            }
            if (remainingParams.isEmpty()) base else "$base?${remainingParams.joinToString("&")}"
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            runCatching { android.util.Log.w("MediaClassifier", "Suppressed exception: ${e.message}", e) }
            url
        }
    }

    private val TS_SEGMENT_REGEX = Regex("""(?i)(?:seg|segment|chunk|frag|fragment|track|stream|hls)?[_\-.]?\d+\.ts""")
    private val TS_NUMBER_REGEX = Regex("""(?i)\d+\.ts""")
    private val SEGMENT_PATH_REGEX = Regex("""[/_.-](?:seg|segment|frag|fragment|chunk|part)[-_.]?\d+""", RegexOption.IGNORE_CASE)
    private val NUMBERED_FRAGMENT_REGEX = Regex("""\d+-(?:frag|seg|segment|chunk)\.(?:mp4|ts|m4s|m4v)""", RegexOption.IGNORE_CASE)
    private val CHUNK_STREAM_REGEX = Regex("""chunk-stream\d+-\d+\.m4s""", RegexOption.IGNORE_CASE)

    /**
     * Detects if a URL is an unmerged streaming chunk, segment, or initialization fragment.
     * Standalone downloading of individual video chunks causes broken, partial, and multiplied downloads.
     */
    fun isMediaFragment(url: String): Boolean {
        val lower = url.lowercase(Locale.ROOT)
        if (lower.startsWith("blob:")) return true
        if (lower.startsWith("data:")) {
            return !isSubstantialDataUri(url)
        }

        val clean = lower.substringBefore("?").substringBefore("#")

        // 1. Fragment-only streaming container extensions
        if (clean.endsWith(".m4s") || clean.endsWith(".m4f") || clean.endsWith(".f4f") || clean.endsWith(".f4m") ||
            clean.endsWith(".dash") || clean.endsWith(".cmfv") || clean.endsWith(".cmfa")
        ) {
            return true
        }

        // 2. Transport stream chunks (.ts)
        // Standalone videos on websites are MP4/WebM/MKV/MOV/M3U8. A .ts with numeric/segment numbering is an HLS chunk
        if (clean.endsWith(".ts")) {
            val fileName = clean.substringAfterLast('/')
            val isSegmentTs = TS_SEGMENT_REGEX.matches(fileName) ||
                    TS_NUMBER_REGEX.matches(fileName) ||
                    fileName.contains("slice") || fileName.contains("stream") ||
                    clean.contains("/hls/") || clean.contains("/dash/") || clean.contains("/segments/") || clean.contains("/chunks/") ||
                    clean.contains("/live/")
            if (isSegmentTs) return true
        }

        // 3. Initialization segments (contain metadata only, no playable frames)
        if (clean.contains("/init.") || clean.contains("/init-") || clean.contains("_init.") ||
            clean.endsWith("init.mp4") || clean.endsWith("init.m4s") || clean.contains("init-stream") ||
            clean.contains("/header.mp4") || clean.contains("/init_") || clean.contains("init_video") ||
            clean.contains("init_audio")
        ) {
            return true
        }

        // 4. Fragment / segment naming in URL path
        if (SEGMENT_PATH_REGEX.containsMatchIn(clean)) {
            return true
        }
        if (NUMBERED_FRAGMENT_REGEX.containsMatchIn(clean)) {
            return true
        }
        if (CHUNK_STREAM_REGEX.containsMatchIn(clean)) {
            return true
        }

        // 5. Query parameters indicating chunk indexing
        val query = lower.substringAfter("?", "")
        if (query.isNotBlank()) {
            val params = query.split("&")
            for (p in params) {
                val key = p.substringBefore("=").lowercase(Locale.ROOT)
                val value = p.substringAfter("=", "")
                if ((key == "sq" || key == "seg" || key == "segment" || key == "frag" || key == "chunk" || key == "part") &&
                    value.toIntOrNull() != null
                ) {
                    return true
                }
                if (key == "bytestart" || key == "byteend") {
                    return true
                }
            }
        }

        return false
    }

    /**
     * Resolves a potentially relative URL against the base URL and standardizes protocol.
     */
    fun resolveUrl(rawUrl: String, baseUrl: String): String? {
        val trimmed = rawUrl.trim()
        if (trimmed.isBlank() || trimmed.startsWith("javascript:") || trimmed.startsWith("mailto:")) {
            return null
        }
        if (trimmed.startsWith("data:", ignoreCase = true)) {
            return if (isSubstantialDataUri(trimmed)) trimmed else null
        }

        return try {
            val base = URI(if (!baseUrl.startsWith("http://") && !baseUrl.startsWith("https://")) "https://$baseUrl" else baseUrl)
            val resolved = if (trimmed.startsWith("//")) {
                (base.scheme ?: "https") + ":" + trimmed
            } else {
                base.resolve(trimmed).toString()
            }
            if (resolved.startsWith("http://") || resolved.startsWith("https://")) {
                resolved
            } else {
                null
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            runCatching { android.util.Log.w("MediaClassifier", "Suppressed exception: ${e.message}", e) }
            // Fallback with java.net.URL
            try {
                val base = URL(if (!baseUrl.startsWith("http://") && !baseUrl.startsWith("https://")) "https://$baseUrl" else baseUrl)
                val resolved = URL(base, trimmed).toString()
                if (resolved.startsWith("http://") || resolved.startsWith("https://")) resolved else null
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                runCatching { android.util.Log.w("MediaClassifier", "Suppressed exception: ${e.message}", e) }
                null
            }
        }
    }

    /**
     * Strictly validates whether an input string is a valid web URL (e.g. https://example.com, example.com/page).
     * Rejects arbitrary text, invalid hosts, spaces, local file/javascript URIs, or non-domain inputs.
     */
    fun isValidWebUrl(raw: String): Boolean {
        val trimmed = raw.trim()
        if (trimmed.isBlank() || trimmed.contains(" ") || trimmed.length < 4) {
            return false
        }
        val lower = trimmed.lowercase(Locale.ROOT)
        if (lower.startsWith("javascript:") || lower.startsWith("data:") ||
            lower.startsWith("mailto:") || lower.startsWith("file:") || lower.startsWith("content:")) {
            return false
        }
        val candidate = if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            "https://$trimmed"
        } else {
            trimmed
        }
        return try {
            val uri = URI(candidate)
            val host = uri.host ?: return false
            if (host.equals("localhost", ignoreCase = true)) return true
            if (!host.contains(".") || host.startsWith(".") || host.endsWith(".")) return false
            val parts = host.split(".")
            if (parts.any { it.isBlank() }) return false
            val tld = parts.last()
            val isAlphabeticTld = tld.length >= 2 && tld.all { it.isLetter() }
            val isIp = parts.size == 4 && parts.all { it.toIntOrNull()?.let { n -> n in 0..255 } == true }
            isAlphabeticTld || isIp
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            runCatching { android.util.Log.w("MediaClassifier", "Suppressed exception: ${e.message}", e) }
            false
        }
    }

    private val HTTP_URL_REGEX = "(https?://[^\\s<>\"'\\[\\]{}|\\\\^`]+)".toRegex(RegexOption.IGNORE_CASE)

    private val TRACKING_PARAMS_TO_REMOVE = setOf(
        "utm_source", "utm_medium", "utm_campaign", "utm_term", "utm_content", "utm_id", "utm_reader", "utm_name",
        "fbclid", "gclid", "gbraid", "wbraid", "msclkid", "twclid", "dclid",
        "igshid", "si", "feature", "ref", "ref_src", "ref_url", "source", "share_id",
        "_ga", "_gl", "_hsenc", "_hsmi", "mc_cid", "mc_eid",
        "is_from_webapp", "sender_device", "sender_web_id",
        "ved", "usg", "context"
    )

    /**
     * Extracts a clean display domain from a web URL.
     */
    fun cleanDomainFromUrl(url: String?): String {
        if (url.isNullOrBlank()) return ""
        return try {
            val normalized = if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) {
                "https://$url"
            } else {
                url
            }
            val uri = URI(normalized)
            uri.host?.removePrefix("www.") ?: ""
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            runCatching { android.util.Log.w("MediaClassifier", "Suppressed exception: ${e.message}", e) }
            ""
        }
    }

    /**
     * Thoroughly sanitizes a web URL before fetching:
     * 1. Strips wrapping quotes, whitespace, and punctuation.
     * 2. Unwraps known redirect wrappers (Google / Facebook / Reddit outbound links).
     * 3. Strips tracking, analytics, and social share parameters (utm_*, igshid, si, fbclid, etc.).
     * 4. Ensures a valid https:// scheme.
     */
    fun sanitizeUrl(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        var cleaned = raw.trim().trim('"', '\'', '<', '>', '(', ')', '[', ']', ';')
        if (cleaned.isBlank()) return ""

        if (!cleaned.startsWith("http://", ignoreCase = true) && !cleaned.startsWith("https://", ignoreCase = true)) {
            cleaned = "https://$cleaned"
        }

        return try {
            val uri = URI(cleaned)
            val host = uri.host?.lowercase(Locale.ROOT) ?: return cleaned

            // 1. Unwrap Google / Facebook redirect links if present
            if ((host.contains("google.") && uri.path == "/url") ||
                (host.contains("facebook.com") && uri.path?.endsWith("/l.php") == true)
            ) {
                val queryParams = uri.rawQuery?.split("&")?.associate {
                    val key = it.substringBefore("=").lowercase(Locale.ROOT)
                    val value = it.substringAfter("=", "")
                    key to java.net.URLDecoder.decode(value, "UTF-8")
                } ?: emptyMap()

                val target = queryParams["q"] ?: queryParams["url"] ?: queryParams["u"]
                if (!target.isNullOrBlank() && isValidWebUrl(target)) {
                    return sanitizeUrl(target)
                }
            }

            // 2. Clean query parameters (strip tracking parameters, retain functional ones like v=, id=, p=, etc.)
            val rawQuery = uri.rawQuery
            val filteredQuery = if (!rawQuery.isNullOrBlank()) {
                val remainingParams = rawQuery.split("&").filter { param ->
                    val key = param.substringBefore("=").lowercase(Locale.ROOT)
                    !TRACKING_PARAMS_TO_REMOVE.contains(key) && !key.startsWith("utm_")
                }
                if (remainingParams.isNotEmpty()) remainingParams.joinToString("&") else null
            } else null

            // 3. Reconstruct clean URI without tracking parameters or tracking fragments
            val cleanUri = URI(
                uri.scheme ?: "https",
                uri.authority,
                uri.path,
                filteredQuery,
                null
            )
            cleanUri.toString()
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            runCatching { android.util.Log.w("MediaClassifier", "Suppressed exception: ${e.message}", e) }
            cleaned
        }
    }

    /**
     * Extracts the first valid web URL from arbitrary shared text, captions, or messages,
     * and sanitizes it by removing tracking parameters.
     */
    fun extractFirstUrl(text: String?): String? {
        if (text.isNullOrBlank()) return null
        val match = HTTP_URL_REGEX.find(text)
        if (match != null) {
            val candidate = match.value.trimEnd('.', ',', ')', ']', ';', '>', '"', '\'', ':', '!')
            val sanitized = sanitizeUrl(candidate)
            if (isValidWebUrl(sanitized)) {
                return sanitized
            }
        }
        val trimmed = text.trim()
        val sanitizedTrimmed = sanitizeUrl(trimmed)
        if (isValidWebUrl(sanitizedTrimmed)) {
            return sanitizedTrimmed
        }
        return null
    }

    val KNOWN_MEDIA_EXTENSIONS = setOf(
        "jpg", "jpeg", "png", "webp", "gif", "svg", "avif", "bmp", "heic", "heif", "ico", "tif", "tiff",
        "mp4", "webm", "mov", "mkv", "avi", "flv", "3gp", "m4v", "ts", "m3u8", "mpd", "mpeg", "mpg", "ogv",
        "mp3", "m4a", "aac", "wav", "ogg", "oga", "opus", "flac", "wma", "aiff", "aif", "alac", "amr", "mid", "midi",
        "pdf", "doc", "docx", "odt", "rtf", "txt", "md", "csv", "xls", "xlsx", "ods", "ppt", "pptx", "odp",
        "epub", "mobi", "azw", "azw3", "json", "xml", "yaml", "yml", "zip", "rar", "7z", "tar", "gz",
        "bz2", "xz", "zst", "tgz", "iso", "srt", "vtt", "ass", "ssa", "ttml", "dfxp", "sub",
        "ttf", "otf", "woff", "woff2", "obj", "fbx", "stl", "gltf", "glb", "usdz", "dae", "3ds", "blend", "ply"
    )

    /**
     * Checks whether the URL is valid media and not tracking/pixel/non-media page.
     */
    fun isValidMedia(url: String): Boolean {
        val lower = url.lowercase(Locale.ROOT)

        // 1. Check AdBlockEngine for ad networks and tracking scripts
        if (AdBlockEngine.isAdOrTracker(url)) {
            return false
        }

        // 2. Data URI validation: allow substantial artwork, reject tiny tracking pixels
        if (lower.startsWith("data:")) {
            return isSubstantialDataUri(url)
        }

        for (pattern in TRACKING_PATTERNS) {
            if (lower.contains(pattern)) return false
        }
        if (lower.contains("favicon.ico") || lower.contains("/avatar_default") ||
            lower.contains("/blank.gif") || lower.contains("transparent.gif") ||
            lower.contains("spacer.gif") || lower.contains("spinner.gif")
        ) {
            return false
        }
        val cleanPath = lower.substringBefore("?").substringBefore("#")
        // Exclude browser pages and executable assets. Supported TXT/JSON/XML files remain downloadable documents.
        if (cleanPath.endsWith(".html") || cleanPath.endsWith(".htm") || cleanPath.endsWith(".php") ||
            cleanPath.endsWith(".jsp") || cleanPath.endsWith(".asp") || cleanPath.endsWith(".aspx") ||
            cleanPath.endsWith(".js") || cleanPath.endsWith(".css") || cleanPath.endsWith(".do")
        ) {
            return false
        }

        // Reject non-media API, stats, logging, telemetry, and embed document endpoints
        if (cleanPath.contains("/api/") || cleanPath.contains("/apis/") || cleanPath.contains("/youtubei/") ||
            cleanPath.contains("/stats/") || cleanPath.contains("/log") || cleanPath.contains("/logging") ||
            cleanPath.contains("/ptracking") || cleanPath.contains("/beacon") || cleanPath.contains("/telemetry") ||
            cleanPath.contains("/track") || cleanPath.contains("/metrics") || cleanPath.contains("/collect") ||
            cleanPath.contains("generate_204") || cleanPath.contains("/recaptcha") ||
            cleanPath.contains("play.google.com/log") ||
            ((cleanPath.contains("/embed/") || cleanPath.contains("/iframe")) && !KNOWN_MEDIA_EXTENSIONS.any { cleanPath.endsWith(".$it") })
        ) {
            return false
        }

        val candidate = when {
            lower.startsWith("http://") || lower.startsWith("https://") -> url
            lower.startsWith("//") -> "https:$url"
            lower.startsWith("/") -> "https://placeholder.invalid$url"
            else -> "https://placeholder.invalid/$url"
        }
        val uri = runCatching { URI(candidate) }.getOrNull()
        val host = uri?.host?.lowercase(Locale.ROOT)?.takeIf { it != "placeholder.invalid" } ?: ""
        val path = uri?.path?.lowercase(Locale.ROOT)?.takeIf { it.isNotBlank() } ?: cleanPath

        if (host == "accounts.google.com" || host == "play.google.com" || host == "myactivity.google.com" ||
            host == "consent.youtube.com" || host == "consent.google.com"
        ) {
            return false
        }

        // YouTube HTML pages (shorts, watch, channel, embed, feed) are web documents, not direct media items
        if ((host.contains("youtube.com") || host.contains("youtu.be")) &&
            (path.contains("/watch") || path.contains("/shorts/") || path.contains("/channel/") ||
             path.contains("/feed/") || path.contains("/embed/") || path.contains("/results")) &&
            !KNOWN_MEDIA_EXTENSIONS.any { cleanPath.endsWith(".$it") }
        ) {
            return false
        }

        // Host/path-aware non-media webpage rejections:
        val isWikiHost = host.contains("wikipedia.org") || host.contains("wikimedia.org") ||
                host.contains("wiktionary.org") || host.contains("wikidata.org") ||
                host.contains("wikibooks.org") || host.contains("wikiquote.org") ||
                host.contains("wikisource.org") || host.contains("wikinews.org") ||
                host.contains("wikivoyage.org") || host.contains("mediawiki.org")

        if (isWikiHost && (path.contains("/geohack") || path.contains("centralautologin") || path.contains("/api.php"))) {
            return false
        }
        // Reddit thread / comments pages (not direct media CDNs)
        if ((host.contains("reddit.com") || host.contains("redd.it")) &&
            !host.startsWith("i.") && !host.startsWith("v.") && !host.startsWith("preview.") &&
            path.contains("/comments/")
        ) {
            return false
        }
        // Pinterest pin discussion pages (not direct image CDN)
        if ((host.contains("pinterest.com") || host.contains("pin.it")) &&
            !host.startsWith("i.") &&
            path.contains("/pin/")
        ) {
            return false
        }
        // Imgur gallery web albums (not direct CDN images)
        if (host.contains("imgur.com") && !host.startsWith("i.") &&
            (path.contains("/gallery/") || path.startsWith("/gallery") || path.startsWith("/a/"))
        ) {
            return false
        }
        // Twitter/X status pages (not direct media CDNs)
        if ((host.contains("twitter.com") || host.contains("x.com")) &&
            !host.startsWith("pbs.") && !host.startsWith("video.") &&
            path.contains("/status/")
        ) {
            return false
        }
        // MediaWiki / Wikipedia article and discussion pages (HTML pages)
        if (path.contains("/wiki/file:") || path.contains("/wiki/image:") || path.contains("/wiki/special:")) {
            return false
        }
        if (isWikiHost && !host.contains("upload.wikimedia.org") && !host.contains("thumb.wikimedia.org")) {
            if (path.contains("/wiki/") || path.contains("/w/index.php") || path.contains("/w/api.php") ||
                path.contains("/file:") || path.contains("/image:") ||
                cleanPath.contains("file:") || cleanPath.contains("image:")
            ) {
                return false
            }
        }
        if (path.startsWith("/w/index.php") || path.contains("/w/index.php")) {
            return false
        }
        if (isMediaFragment(url)) {
            return false
        }
        return true
    }

    data class ResolvedMediaInfo(
        val mediaUrl: String,
        val thumbnailUrl: String?,
        val cleanTitle: String? = null
    )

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
    private val PINTEREST_HEX_ONLY_REGEX = Regex("""([0-9a-fA-F]{32})""")
    private val YT_THUMB_FULL_REGEX = Regex("""^https?://(?:i[0-4]?|img)\.ytimg\.com/(?:vi|vi_webp)/([a-zA-Z0-9_-]{11})/([a-zA-Z0-9_-]+)""")
    private val YT_THUMB_DEDUP_REGEX = Regex("""(?:ytimg\.com|youtube\.com)/(?:vi|vi_webp)/([a-zA-Z0-9_-]{11})/""")
    private val YT_THUMB_EXTRACT_REGEX = Regex("""(?:ytimg\.com|youtube\.com)/(?:vi|vi_webp)/([a-zA-Z0-9_-]{11})""")
    private val YT_VIDEO_ID_REGEX = Regex("""(?:youtu\.be/|youtube\.com/(?:embed/|v/|shorts/|watch\?v=|watch\?.+&v=))([a-zA-Z0-9_-]{11})""")
    private val IMGUR_THUMB_SUFFIX_REGEX = Regex("""^([a-zA-Z0-9]{5,8})(?:[smlhbt]|_d)$""")
    private val WP_PHOTON_CDN_REGEX = Regex("""https?://i[0-3]\.wp\.com/""")
    private val WP_RESIZE_UPLOAD_REGEX = Regex("""-(?:\d{2,5}x\d{2,5}|scaled)\.([a-zA-Z0-9]+)$""", RegexOption.IGNORE_CASE)
    private val WP_DEDUP_RESIZE_REGEX = Regex("""-(?:\d{2,5}x\d{2,5}|scaled|thumb|medium|large|small)\.([a-zA-Z0-9]+)$""")
    private val SHOPIFY_RESIZE_REGEX = Regex("""_(?:\d{2,5}x\d{2,5}|\d{2,5}x|x\d{2,5}|pico|icon|thumb|small|compact|medium|large|grande|original|master|1024x1024|2048x2048)\.([a-zA-Z0-9]+)$""", RegexOption.IGNORE_CASE)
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
    private val UNSAFE_FILENAME_CHARS_REGEX = Regex("[^a-zA-Z0-9._-]")
    private val WHITESPACE_SPLIT_REGEX = Regex("\\s+")
    private val SIZING_QUERY_PARAMS = setOf(
        "w", "width", "h", "height", "size", "s", "quality", "q",
        "fit", "crop", "auto", "format", "fmt", "fm", "f", "dpr", "lossless", "strip",
        "scale", "resize", "maxwidth", "maxheight",
        "sqp", "rs", "sigh", "sig", "sparams",
        "range", "ratebypass", "rn", "rbuf", "gir", "clen", "dur", "lmt"
    )

    /**
     * Resolves a media URL to its original full-resolution master file URL across major CDNs
     * (Wikimedia, Reddit, Imgur, Twitter/X, WordPress/Jetpack, Base64 Data URIs)
     * while preserving the sharp thumbnail URL for immediate preview.
     */
    fun resolveOriginalMedia(rawUrl: String): ResolvedMediaInfo {
        val trimmed = rawUrl.trim()
        val normalized = if (trimmed.startsWith("//")) "https:$trimmed" else trimmed

        // 0. Base64 Data URI handling (embedded artwork)
        if (normalized.startsWith("data:image/", ignoreCase = true)) {
            val dataInfo = parseDataUriInfo(normalized)
            if (dataInfo != null) {
                return ResolvedMediaInfo(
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
                return ResolvedMediaInfo(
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
            return ResolvedMediaInfo(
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
            return ResolvedMediaInfo(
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
                return ResolvedMediaInfo(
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
            return ResolvedMediaInfo(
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
            return ResolvedMediaInfo(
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
                return ResolvedMediaInfo(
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
                return ResolvedMediaInfo(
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
            return ResolvedMediaInfo(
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
            return ResolvedMediaInfo(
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
            return ResolvedMediaInfo(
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
                return ResolvedMediaInfo(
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
                return ResolvedMediaInfo(
                    mediaUrl = originalUrl,
                    thumbnailUrl = normalized,
                    cleanTitle = cleanTitle
                )
            }
        }

        return ResolvedMediaInfo(
            mediaUrl = normalized,
            thumbnailUrl = null,
            cleanTitle = null
        )
    }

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
            val resolved = resolveOriginalMedia(url).mediaUrl

            // If it's a data URI, hash its base64 content
            if (resolved.startsWith("data:", ignoreCase = true)) {
                return "data_uri_${abs(resolved.hashCode())}"
            }

            val clean = cleanMediaUrl(resolved)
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
                .replace(WP_PHOTON_CDN_REGEX, "https://i.wp.com/")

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
                val m = IMGUR_THUMB_SUFFIX_REGEX.find(id)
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
                    !TRACKING_QUERY_PARAMS.contains(key) && !SIZING_QUERY_PARAMS.contains(key)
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

                val resolvedOriginalUrl = resolveOriginalMedia(best.url).mediaUrl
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
                val ytId = extractYouTubeVideoId(item.url) ?:
                           item.thumbnailUrl?.let { extractYouTubeVideoId(it) } ?:
                           extractYouTubeVideoId(item.provenance.pageUrl)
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
                        val vUrlYt = extractYouTubeVideoId(v.url)?.lowercase(Locale.ROOT)
                        val vThumbYt = v.thumbnailUrl?.let { extractYouTubeVideoId(it)?.lowercase(Locale.ROOT) }
                        val vPageYt = extractYouTubeVideoId(v.provenance.pageUrl)?.lowercase(Locale.ROOT)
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

    /**
     * Extracts an 11-character YouTube video ID from a watch/shorts/embed URL or thumbnail CDN URL.
     */
    fun extractYouTubeVideoId(url: String?): String? {
        if (url.isNullOrBlank()) return null
        val m = YT_VIDEO_ID_REGEX.find(url)
        if (m != null) return m.groupValues[1]
        return YT_THUMB_EXTRACT_REGEX.find(url)?.groupValues?.get(1)
    }

    /**
     * Checks if a media item is an SVG vector asset based on format, MIME type, or URL extension.
     */
    fun isSvg(url: String, mimeHint: String? = null, format: String? = null): Boolean {
        if (format?.equals("SVG", ignoreCase = true) == true) return true
        if (mimeHint?.contains("svg", ignoreCase = true) == true) return true
        val clean = url.substringBefore('?').substringBefore('#').lowercase(Locale.ROOT)
        return clean.endsWith(".svg")
    }

    /**
     * Classifies a media URL into category (IMAGE, VIDEO, AUDIO, STREAM) and specific format string.
     */
    fun classify(url: String, mimeHint: String? = null): ClassificationResult {
        val lower = url.lowercase(Locale.ROOT)
        val mime = mimeHint?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val path = lower.substringBefore('?').substringBefore('#')
        val ext = path.substringAfterLast('.', "")
        val hls = path.endsWith(".m3u8") || mime.contains("mpegurl") || mime.contains("vnd.apple.mpegurl")
        val dash = path.endsWith(".mpd") || mime.contains("dash+xml") || mime.contains("video/vnd.mpeg.dash.mpd")

        fun result(kind: MediaKind, format: String, type: String,
                   protocol: DeliveryProtocol = DeliveryProtocol.PROGRESSIVE_HTTP) =
            ClassificationResult(
                category = kind.toLegacyCategory(), format = format, mimeType = type,
                isVideo = kind == MediaKind.VIDEO, isAudio = kind == MediaKind.AUDIO,
                isStream = protocol == DeliveryProtocol.HLS || protocol == DeliveryProtocol.DASH,
                mediaKind = kind, deliveryProtocol = protocol, liveStatus = LiveStatus.UNKNOWN
            )

        if (hls) {
            val audioOnly = mime.startsWith("audio/")
            return result(if (audioOnly) MediaKind.AUDIO else MediaKind.VIDEO,
                "HLS (m3u8)", if (audioOnly) mime else "application/x-mpegURL", DeliveryProtocol.HLS)
        }
        if (dash) {
            val audioOnly = mime.startsWith("audio/")
            return result(if (audioOnly) MediaKind.AUDIO else MediaKind.VIDEO,
                "DASH (mpd)", "application/dash+xml", DeliveryProtocol.DASH)
        }
        val specificMime = mime.takeIf { it.isNotBlank() && !it.contains('*') && !it.contains(',') }.orEmpty()

        val image = mapOf("jpg" to "JPEG", "jpeg" to "JPEG", "png" to "PNG", "webp" to "WEBP",
            "gif" to "GIF", "svg" to "SVG", "avif" to "AVIF", "bmp" to "BMP", "heic" to "HEIC",
            "heif" to "HEIF", "ico" to "ICO", "tif" to "TIFF", "tiff" to "TIFF")
        image[ext]?.let {
            if (ext == "gif" && specificMime.startsWith("video/")) {
                return result(MediaKind.VIDEO, specificMime.substringAfter('/').uppercase(Locale.ROOT), specificMime)
            }
            return result(MediaKind.IMAGE, it, when(it) {
                "JPEG" -> "image/jpeg"; "PNG" -> "image/png"; "WEBP" -> "image/webp"; "GIF" -> "image/gif"
                "SVG" -> "image/svg+xml"; "AVIF" -> "image/avif"; "BMP" -> "image/bmp"
                "HEIC", "HEIF" -> "image/heif"; "ICO" -> "image/x-icon"; else -> "image/tiff"
            })
        }

        val video = mapOf("mp4" to ("MP4" to "video/mp4"), "m4v" to ("M4V" to "video/x-m4v"),
            "webm" to ("WEBM" to "video/webm"), "mov" to ("MOV" to "video/quicktime"),
            "mkv" to ("MKV" to "video/x-matroska"), "avi" to ("AVI" to "video/x-msvideo"),
            "flv" to ("FLV" to "video/x-flv"), "3gp" to ("3GP" to "video/3gpp"),
            "ts" to ("TS" to "video/mp2t"), "mpeg" to ("MPEG" to "video/mpeg"),
            "mpg" to ("MPG" to "video/mpeg"), "ogv" to ("OGV" to "video/ogg"))
        video[ext]?.let {
            val isAudioContainerMime = (ext == "mp4" && specificMime in setOf("audio/mp4", "audio/m4a", "audio/aac")) ||
                (ext == "webm" && specificMime in setOf("audio/webm", "audio/opus", "audio/vorbis"))
            if (isAudioContainerMime) {
                return result(MediaKind.AUDIO, specificMime.substringAfter('/').uppercase(Locale.ROOT), specificMime)
            }
            return result(MediaKind.VIDEO, it.first, it.second)
        }

        val audio = mapOf("mp3" to ("MP3" to "audio/mpeg"), "m4a" to ("M4A" to "audio/mp4"),
            "aac" to ("AAC" to "audio/aac"), "wav" to ("WAV" to "audio/wav"),
            "ogg" to ("OGG" to "audio/ogg"), "oga" to ("OGA" to "audio/ogg"),
            "opus" to ("OPUS" to "audio/opus"), "flac" to ("FLAC" to "audio/flac"),
            "wma" to ("WMA" to "audio/x-ms-wma"), "aiff" to ("AIFF" to "audio/aiff"),
            "aif" to ("AIF" to "audio/aiff"), "alac" to ("ALAC" to "audio/alac"),
            "amr" to ("AMR" to "audio/amr"), "mid" to ("MIDI" to "audio/midi"), "midi" to ("MIDI" to "audio/midi"))
        audio[ext]?.let { return result(MediaKind.AUDIO, it.first, it.second) }
        if (ext == "m3u" || ext == "pls") return result(MediaKind.PLAYLIST, ext.uppercase(Locale.ROOT), "application/x-playlist", DeliveryProtocol.OTHER)

        val documents = mapOf("pdf" to ("PDF" to "application/pdf"), "doc" to ("DOC" to "application/msword"),
            "docx" to ("DOCX" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
            "odt" to ("ODT" to "application/vnd.oasis.opendocument.text"), "rtf" to ("RTF" to "application/rtf"),
            "txt" to ("TXT" to "text/plain"), "md" to ("MD" to "text/markdown"), "csv" to ("CSV" to "text/csv"),
            "xls" to ("XLS" to "application/vnd.ms-excel"),
            "xlsx" to ("XLSX" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
            "ods" to ("ODS" to "application/vnd.oasis.opendocument.spreadsheet"),
            "ppt" to ("PPT" to "application/vnd.ms-powerpoint"),
            "pptx" to ("PPTX" to "application/vnd.openxmlformats-officedocument.presentationml.presentation"),
            "odp" to ("ODP" to "application/vnd.oasis.opendocument.presentation"),
            "epub" to ("EPUB" to "application/epub+zip"), "mobi" to ("MOBI" to "application/x-mobipocket-ebook"),
            "azw" to ("AZW" to "application/vnd.amazon.ebook"), "azw3" to ("AZW3" to "application/vnd.amazon.ebook"),
            "json" to ("JSON" to "application/json"), "xml" to ("XML" to "application/xml"),
            "yaml" to ("YAML" to "application/yaml"), "yml" to ("YML" to "application/yaml"))
        documents[ext]?.let { return result(MediaKind.DOCUMENT, it.first, it.second) }

        val archives = mapOf("zip" to ("ZIP" to "application/zip"), "rar" to ("RAR" to "application/vnd.rar"),
            "7z" to ("7Z" to "application/x-7z-compressed"), "tar" to ("TAR" to "application/x-tar"),
            "gz" to ("GZ" to "application/gzip"), "bz2" to ("BZ2" to "application/x-bzip2"),
            "xz" to ("XZ" to "application/x-xz"), "zst" to ("ZST" to "application/zstd"),
            "tgz" to ("TGZ" to "application/gzip"), "iso" to ("ISO" to "application/x-iso9660-image"))
        archives[ext]?.let { return result(MediaKind.ARCHIVE, it.first, it.second) }

        val subtitles = mapOf("srt" to ("SRT" to "application/x-subrip"), "vtt" to ("VTT" to "text/vtt"),
            "ass" to ("ASS" to "text/x-ssa"), "ssa" to ("SSA" to "text/x-ssa"),
            "ttml" to ("TTML" to "application/ttml+xml"), "dfxp" to ("DFXP" to "application/ttml+xml"),
            "sub" to ("SUB" to "text/x-subtitle"))
        subtitles[ext]?.let { return result(MediaKind.SUBTITLE, it.first, it.second) }

        val fonts = mapOf("ttf" to ("TTF" to "font/ttf"), "otf" to ("OTF" to "font/otf"),
            "woff" to ("WOFF" to "font/woff"), "woff2" to ("WOFF2" to "font/woff2"))
        fonts[ext]?.let { return result(MediaKind.FONT, it.first, it.second) }

        val models = mapOf("obj" to ("OBJ" to "model/obj"), "fbx" to ("FBX" to "application/octet-stream"),
            "stl" to ("STL" to "model/stl"), "gltf" to ("GLTF" to "model/gltf+json"),
            "glb" to ("GLB" to "model/gltf-binary"), "usdz" to ("USDZ" to "model/vnd.usdz+zip"),
            "dae" to ("DAE" to "model/vnd.collada+xml"), "3ds" to ("3DS" to "application/octet-stream"),
            "blend" to ("BLEND" to "application/octet-stream"), "ply" to ("PLY" to "model/ply"))
        models[ext]?.let { return result(MediaKind.MODEL_3D, it.first, it.second) }

        val nonMediaWebExtensions = setOf("html", "htm", "xhtml", "php", "asp", "aspx", "jsp", "js", "mjs", "cjs", "css", "map")
        if (ext in nonMediaWebExtensions) {
            return result(MediaKind.OTHER, ext.uppercase(Locale.ROOT), specificMime.ifBlank { "application/octet-stream" }, DeliveryProtocol.OTHER)
        }

        if (specificMime.startsWith("image/")) return result(MediaKind.IMAGE, specificMime.substringAfter('/').uppercase(Locale.ROOT), specificMime)
        if (specificMime.startsWith("video/")) return result(MediaKind.VIDEO, specificMime.substringAfter('/').uppercase(Locale.ROOT), specificMime)
        if (specificMime.startsWith("audio/")) return result(MediaKind.AUDIO, specificMime.substringAfter('/').uppercase(Locale.ROOT), specificMime)

        if (mime == "application/pdf") return result(MediaKind.DOCUMENT, "PDF", mime)
        if (mime.contains("zip") || mime.contains("compressed") || mime.contains("gzip")) return result(MediaKind.ARCHIVE, mime.substringAfter('/').uppercase(Locale.ROOT), mime)
        if (mime.contains("subrip") || mime == "text/vtt" || mime.contains("ttml")) return result(MediaKind.SUBTITLE, mime.substringAfter('/').uppercase(Locale.ROOT), mime)
        if (mime.startsWith("font/") || mime.contains("font-woff") || mime.contains("font-sfnt")) return result(MediaKind.FONT, mime.substringAfter('/').uppercase(Locale.ROOT), mime)
        if (mime.startsWith("model/") || mime.contains("gltf") || mime.contains("collada")) return result(MediaKind.MODEL_3D, mime.substringAfter('/').uppercase(Locale.ROOT), mime)
        if (mime.startsWith("text/") || mime.contains("officedocument") || mime.contains("opendocument") ||
            mime.contains("msword") || mime.contains("spreadsheet") || mime.contains("presentation") ||
            mime.contains("epub") || mime.contains("mobipocket")) return result(MediaKind.DOCUMENT, mime.substringAfter('/').uppercase(Locale.ROOT), mime)
        if (mime.contains("mpegurl")) return result(MediaKind.PLAYLIST, "M3U8", mime, DeliveryProtocol.OTHER)

        return result(MediaKind.OTHER, ext.uppercase(Locale.ROOT).ifBlank { "FILE" },
            mime.ifBlank { "application/octet-stream" }, DeliveryProtocol.OTHER)
    }

    /**
     * Derives a clean filename from URL and format.
     */
    fun deriveFileName(url: String, format: String, fallbackIndex: Int): String {
        return runCatching {
            val cleanUrl = url.substringBefore("?").substringBefore("#")
            val lastSlash = cleanUrl.lastIndexOf('/')
            val segment = if (lastSlash != -1 && lastSlash < cleanUrl.length - 1) cleanUrl.substring(lastSlash + 1) else ""
            val extInSegment = segment.substringAfterLast('.', "").lowercase(Locale.ROOT)
            if (segment.length > 2 && extInSegment in KNOWN_MEDIA_EXTENSIONS) {
                segment
            } else {
                val ext = when (format.uppercase(Locale.ROOT)) {
                    "HLS (M3U8)", "HLS", "M3U8" -> "m3u8"
                    "DASH (MPD)", "DASH", "MPD" -> "mpd"
                    "JPEG", "JPG" -> "jpg"
                    "PNG" -> "png"
                    "WEBP" -> "webp"
                    "GIF" -> "gif"
                    "SVG" -> "svg"
                    "AVIF" -> "avif"
                    "BMP" -> "bmp"
                    "HEIC" -> "heic"
                    "HEIF" -> "heif"
                    "ICO" -> "ico"
                    "TIFF", "TIF" -> "tiff"
                    "MP4" -> "mp4"
                    "M4V" -> "m4v"
                    "WEBM" -> "webm"
                    "MOV" -> "mov"
                    "MKV" -> "mkv"
                    "AVI" -> "avi"
                    "FLV" -> "flv"
                    "3GP" -> "3gp"
                    "TS" -> "ts"
                    "MPEG" -> "mpeg"
                    "MPG" -> "mpg"
                    "OGV" -> "ogv"
                    "MP3", "MPEG_AUDIO" -> "mp3"
                    "M4A" -> "m4a"
                    "AAC" -> "aac"
                    "WAV" -> "wav"
                    "OGG" -> "ogg"
                    "OGA" -> "oga"
                    "OPUS" -> "opus"
                    "FLAC" -> "flac"
                    "WMA" -> "wma"
                    "AIFF" -> "aiff"
                    "AIF" -> "aif"
                    "ALAC" -> "alac"
                    "AMR" -> "amr"
                    "MIDI", "MID" -> "mid"
                    "M3U" -> "m3u"
                    "PLS" -> "pls"
                    "PDF" -> "pdf"
                    "DOC" -> "doc"
                    "DOCX" -> "docx"
                    "ODT" -> "odt"
                    "RTF" -> "rtf"
                    "TXT" -> "txt"
                    "MD" -> "md"
                    "CSV" -> "csv"
                    "XLS" -> "xls"
                    "XLSX" -> "xlsx"
                    "ODS" -> "ods"
                    "PPT" -> "ppt"
                    "PPTX" -> "pptx"
                    "ODP" -> "odp"
                    "EPUB" -> "epub"
                    "MOBI" -> "mobi"
                    "AZW" -> "azw"
                    "AZW3" -> "azw3"
                    "JSON" -> "json"
                    "XML" -> "xml"
                    "YAML" -> "yaml"
                    "YML" -> "yml"
                    "ZIP" -> "zip"
                    "RAR" -> "rar"
                    "7Z" -> "7z"
                    "TAR" -> "tar"
                    "GZ" -> "gz"
                    "BZ2" -> "bz2"
                    "XZ" -> "xz"
                    "ZST" -> "zst"
                    "TGZ" -> "tgz"
                    "ISO" -> "iso"
                    "SRT" -> "srt"
                    "VTT" -> "vtt"
                    "ASS" -> "ass"
                    "SSA" -> "ssa"
                    "TTML" -> "ttml"
                    "DFXP" -> "dfxp"
                    "SUB" -> "sub"
                    "TTF" -> "ttf"
                    "OTF" -> "otf"
                    "WOFF" -> "woff"
                    "WOFF2" -> "woff2"
                    "OBJ" -> "obj"
                    "FBX" -> "fbx"
                    "STL" -> "stl"
                    "GLTF" -> "gltf"
                    "GLB" -> "glb"
                    "USDZ" -> "usdz"
                    "DAE" -> "dae"
                    "3DS" -> "3ds"
                    "BLEND" -> "blend"
                    "PLY" -> "ply"
                    else -> "bin"
                }

                val parsedUrl = runCatching { URL(url) }.getOrNull()
                fun decodeName(value: String): String = runCatching {
                    java.net.URLDecoder.decode(value.replace("+", "%2B"), "UTF-8")
                }.getOrDefault(value).trim()

                val queryName = parsedUrl?.query
                    ?.split("&")
                    ?.mapNotNull { part ->
                        val key = decodeName(part.substringBefore("=")).lowercase(Locale.ROOT)
                        val value = part.substringAfter("=", "").takeIf { it.isNotBlank() } ?: return@mapNotNull null
                        val priority = when (key) {
                            "filename", "file", "name", "title", "slug" -> 0
                            "video_id", "videoid", "media_id", "mediaid", "id", "v" -> 1
                            else -> return@mapNotNull null
                        }
                        Triple(priority, key, decodeName(value))
                    }
                    ?.sortedBy { it.first }
                    ?.firstOrNull { it.third.isNotBlank() && it.third.length <= 160 }
                    ?.third

                val ignoredPathNames = setOf(
                    "api", "cdn", "download", "embed", "file", "index", "manifest",
                    "master", "media", "play", "playback", "player", "stream",
                    "video", "videos", "videoplayback", "watch"
                )
                val pathName = parsedUrl?.path
                    ?.split("/")
                    ?.asReversed()
                    ?.firstOrNull { part ->
                        val decoded = decodeName(part)
                        decoded.length > 2 && decoded.lowercase(Locale.ROOT) !in ignoredPathNames
                    }
                    ?.let(::decodeName)

                val nameCandidate = (queryName ?: pathName)
                    ?.substringAfterLast("/")
                    ?.substringAfterLast("\\")
                    ?.substringBefore("?")
                    ?.trim()
                    ?.takeIf { it.isNotBlank() && it != "." && it != ".." }

                if (nameCandidate != null) {
                    val candidateExt = nameCandidate.substringAfterLast(".", "").lowercase(Locale.ROOT)
                    if (candidateExt in KNOWN_MEDIA_EXTENSIONS) {
                        nameCandidate
                    } else {
                        val safeBase = nameCandidate
                            .substringBeforeLast(".")
                            .replace(UNSAFE_FILENAME_CHARS_REGEX, "_")
                            .trim('_', '.')
                            .take(96)
                        if (safeBase.isNotBlank()) "$safeBase.$ext" else "media_${fallbackIndex + 1}.$ext"
                    }
                } else {
                    "media_${fallbackIndex + 1}.$ext"
                }
            }
        }.getOrDefault("media_${fallbackIndex + 1}.bin")
    }

    /**
     * Parses srcset attribute (e.g., "img1.jpg 300w, img2.jpg 600w, img3.jpg 1200w").
     * Returns a list of Pair(url, resolutionDescriptor).
     */
    fun parseSrcset(srcset: String, baseUrl: String): List<Pair<String, String>> {
        val results = mutableListOf<Pair<String, String>>()
        val entries = srcset.split(",")
        for (entry in entries) {
            val parts = entry.trim().split(WHITESPACE_SPLIT_REGEX)
            if (parts.isNotEmpty() && parts[0].isNotBlank()) {
                val resolved = resolveUrl(parts[0], baseUrl)
                if (resolved != null && isValidMedia(resolved)) {
                    val descriptor = if (parts.size > 1) parts[1] else ""
                    results.add(Pair(resolved, descriptor))
                }
            }
        }
        return results
    }

    fun formatQueryOrUrl(input: String, searchEngine: BrowserSearchEngine = BrowserSearchEngine.DUCKDUCKGO): String {
        val trimmed = input.trim()
        if (trimmed.isBlank()) return ""
        return if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
            trimmed
        } else if (trimmed.contains(".") && !trimmed.contains(" ") && trimmed.length > 3) {
            "https://$trimmed"
        } else {
            "${searchEngine.searchUrl}${URLEncoder.encode(trimmed, "UTF-8")}"
        }
    }

    /**
     * Resolves a local file path, URI, or filename into an accurate ClassificationResult
     * with specific audio, video, or image MIME types for ViewerScreen and Share intents.
     */
    fun resolveLocalMediaMimeType(uriOrName: String): ClassificationResult = classify(uriOrName)

    /**
     * Checks whether a media item's MIME type or URI/filename corresponds to an audio file.
     */
    fun isAudioMimeOrUri(mimeType: String?, uriOrName: String): Boolean {
        if (mimeType?.startsWith("audio/", ignoreCase = true) == true) return true
        return resolveLocalMediaMimeType(uriOrName).isAudio
    }
}

enum class BrowserSearchEngine(val label: String, val shortLabel: String, val searchUrl: String) {
    BRAVE("Brave Search", "Brave", "https://search.brave.com/search?q="),
    DUCKDUCKGO("DuckDuckGo", "DDG", "https://duckduckgo.com/?q="),
    GOOGLE("Google", "Google", "https://www.google.com/search?q="),
    BING("Bing", "Bing", "https://www.bing.com/search?q="),
    STARTPAGE("Startpage", "SP", "https://www.startpage.com/do/search?q="),
    QWANT("Qwant", "Qwant", "https://www.qwant.com/?q="),
    ECOSIA("Ecosia", "Ecosia", "https://www.ecosia.org/search?q="),
    WIKIPEDIA("Wikipedia", "Wiki", "https://en.wikipedia.org/wiki/Special:Search?search=")
}

data class ClassificationResult(
    val category: MediaCategory,
    val format: String,
    val mimeType: String,
    val isVideo: Boolean,
    val isAudio: Boolean,
    val isStream: Boolean,
    val mediaKind: MediaKind = when {
        isAudio -> MediaKind.AUDIO
        isVideo || isStream -> MediaKind.VIDEO
        else -> MediaKind.fromStorage(category.name)
    },
    val deliveryProtocol: DeliveryProtocol = DeliveryProtocol.infer(format, mimeType, isStream),
    val liveStatus: LiveStatus = LiveStatus.UNKNOWN
)
