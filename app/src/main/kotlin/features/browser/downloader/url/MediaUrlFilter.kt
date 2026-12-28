package com.amresalehin.emregallery.browser.downloader

import com.amresalehin.emregallery.browser.adblock.AdBlockEngine
import java.net.URI
import java.util.Locale

/**
 * Filters out ad/tracker URLs, streaming media segments, and non-media web pages.
 */
internal object MediaUrlFilter {

    // Common tracking and analytics domains or path segments to exclude
    private val TRACKING_PATTERNS = listOf(
        "google-analytics", "analytics", "doubleclick", "pixel", "1x1", "tracking",
        "beacon", "telemetry", "hotjar", "clarity.ms", "stats.wp.com", "facebook.com/tr"
    )

    /**
     * True when a URL represents a playlist/stream manifest rather than an image preview.
     */
    fun isStreamManifestUrl(url: String): Boolean {
        val path = url.substringBefore('?').substringBefore('#').lowercase(Locale.ROOT)
        return path.endsWith(".m3u8") || path.endsWith(".mpd") ||
            path.endsWith(".m3u") || path.endsWith(".ism/manifest")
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
            return !MediaUrlSanitizer.isSubstantialDataUri(url)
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
            return MediaUrlSanitizer.isSubstantialDataUri(url)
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
}
