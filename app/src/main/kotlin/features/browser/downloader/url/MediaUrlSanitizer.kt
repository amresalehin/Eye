package com.amresalehin.emregallery.browser.downloader

import java.net.URI
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.abs
import com.amresalehin.emregallery.core.media.*

/**
 * Sanitizes, resolves, and validates web URLs, inline data URIs, srcset descriptors, and search queries.
 */
internal object MediaUrlSanitizer {

    // Query parameters that should be stripped to produce canonical deduplication keys
    internal val TRACKING_QUERY_PARAMS = setOf(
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

    fun parseDataUriInfo(dataUri: String): MediaClassifier.DataUriInfo? {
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
        return MediaClassifier.DataUriInfo(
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

    private val WHITESPACE_SPLIT_REGEX = Regex("\\s+")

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
                if (resolved != null && MediaUrlFilter.isValidMedia(resolved)) {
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
}
