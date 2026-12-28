package com.amresalehin.emregallery.pkm.webclipper

import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.net.URI
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.min

/**
 * Structured user highlight stored inside a clip's `## Highlights` section.
 */
data class ClipHighlight(
    val text: String,
    val note: String? = null,
    val color: String = "yellow",
    val clipFile: File? = null,
    val clipTitle: String = "",
    val clipDomain: String = "",
    val clipUrl: String? = null
)

/**
 * Preserved user-authored sections (`## Personal Notes` and `## Highlights`) that must survive
 * re-scraping/refreshing a bookmark.
 */
data class PreservedUserAnnotations(
    val personalNotesSection: String? = null,
    val highlightsSection: String? = null
)

/**
 * Shared HTTP, URL, srcset, timestamp, and hashing utilities for ReadItLater parsers.
 */
internal object ReadItLaterParserUtils {

    const val MAX_CLIP_MARKDOWN_CHARS = Int.MAX_VALUE

    fun fetchJsonObject(
        httpClient: OkHttpClient,
        url: String,
        accept: String = "application/json"
    ): JSONObject? {
        val text = fetchTextBounded(httpClient, url, accept = accept, maxBytes = 512 * 1024) ?: return null
        return runCatching { JSONObject(text) }.getOrNull()
    }

    fun fetchTextBounded(
        httpClient: OkHttpClient,
        url: String,
        accept: String = "application/json,text/plain,*/*",
        maxBytes: Int = 512 * 1024
    ): String? {
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "EmreGallery-ReadItLater/2.0 (Android)")
                .header("Accept", accept)
                .get()
                .build()
            (WebClipperEngine.executeSafeRequest(req, client = httpClient) ?: return null).use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body ?: return null
                val stream = body.byteStream()
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(8192)
                var total = 0
                while (total < maxBytes) {
                    val r = stream.read(buf, 0, min(buf.size, maxBytes - total))
                    if (r <= 0) break
                    out.write(buf, 0, r)
                    total += r
                }
                out.toString(Charsets.UTF_8.name())
            }
        }.getOrNull()
    }

    internal fun parseFirstSrcsetUrl(srcset: String): String? {
        if (srcset.isBlank()) return null
        // Parse srcset candidates without splitting on commas embedded inside CDN transform
        // paths (e.g. Cloudinary/Substack/Medium `w_800,f_auto,q_auto/photo.jpg 800w`).
        val candidates = ArrayList<String>()
        val trimmed = srcset.trim()
        var i = 0
        while (i < trimmed.length) {
            while (i < trimmed.length && (trimmed[i].isWhitespace() || trimmed[i] == ',')) i++
            if (i >= trimmed.length) break
            val urlStart = i
            while (i < trimmed.length && !trimmed[i].isWhitespace()) i++
            var rawUrl = trimmed.substring(urlStart, i)
            // Skip optional width/density descriptor (e.g., "800w", "2x") up to the next comma.
            while (i < trimmed.length && trimmed[i].isWhitespace()) i++
            if (i < trimmed.length && trimmed[i] != ',') {
                while (i < trimmed.length && trimmed[i] != ',') i++
            }
            if (i < trimmed.length && trimmed[i] == ',') i++
            rawUrl = rawUrl.trimEnd(',')
            if (rawUrl.isNotBlank() && !rawUrl.startsWith("data:", ignoreCase = true)) {
                candidates.add(rawUrl)
            }
        }
        return candidates.lastOrNull()
    }

    fun resolveUrl(baseUrl: String?, candidate: String?): String? {
        val c = candidate?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (c.startsWith("http://", true) || c.startsWith("https://", true)) return c
        if (c.startsWith("//")) return "https:$c"
        if (baseUrl.isNullOrBlank()) return null
        return runCatching { URI(baseUrl).resolve(c).toString() }.getOrNull()
    }

    fun firstNonBlank(vararg values: String?): String? =
        values.firstOrNull { !it.isNullOrBlank() }?.trim()

    fun formatEpochSecondsIso(epochSeconds: Long): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        sdf.timeZone = TimeZone.getTimeZone("UTC")
        return sdf.format(Date(epochSeconds * 1000L))
    }

    fun sha1Hex(input: String): String {
        val bytes = MessageDigest.getInstance("SHA-1").digest(input.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }
}
