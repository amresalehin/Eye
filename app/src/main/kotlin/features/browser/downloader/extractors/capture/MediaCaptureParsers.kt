package com.amresalehin.emre.browser.downloader.capture

import com.amresalehin.emre.browser.adblock.AdBlockEngine
import com.amresalehin.emre.browser.downloader.PlayerMediaMetadata
import com.amresalehin.emre.browser.downloader.ScrapedMediaItem
import com.amresalehin.emre.core.media.ExtractionSource
import com.amresalehin.emre.core.media.MediaClassifier
import com.amresalehin.emre.core.network.OkHttpDownloader
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.util.Locale

/**
 * Result parsers, duration parsing, canonical URL normalization, header filtering, and
 * player-metadata matching for [com.amresalehin.emre.browser.downloader.MediaCaptureEngine].
 */
internal object MediaCaptureParsers {

    private val DOWNLOAD_HEADER_NAMES = setOf(
        "referer", "origin", "user-agent", "accept-language", "cookie", "authorization", "accept",
        "sec-fetch-site", "sec-fetch-mode", "sec-fetch-dest", "sec-fetch-user",
        "sec-ch-ua", "sec-ch-ua-mobile", "sec-ch-ua-platform", "priority",
        "x-requested-with", "x-csrf-token", "x-auth-token", "x-api-key"
    )

    fun parsePlayerMetadataScanResult(
        resultJson: String?,
        baseUrl: String
    ): List<PlayerMediaMetadata> {
        if (resultJson.isNullOrBlank() || resultJson == "null") return emptyList()
        return runCatching {
            val unescaped = if (resultJson.startsWith("\"") && resultJson.endsWith("\"")) {
                org.json.JSONTokener(resultJson).nextValue().toString()
            } else resultJson
            val array = JSONArray(unescaped)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val rawPoster = obj.optString("poster").takeIf { it.isNotBlank() && it != "null" }
                    val poster = rawPoster?.let { MediaClassifier.resolveUrl(it, baseUrl) }
                        ?.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }
                    val sources = obj.optJSONArray("sources")?.let { sourceArray ->
                        buildList {
                            for (j in 0 until sourceArray.length()) {
                                val value = sourceArray.optString(j).takeIf { it.isNotBlank() && it != "null" }
                                if (value != null) add(value)
                            }
                        }
                    }.orEmpty()
                    val duration = obj.optLong("durationMs", 0L).takeIf { it > 0L }
                    if (poster != null || duration != null || sources.isNotEmpty()) {
                        add(
                            PlayerMediaMetadata(
                                posterUrl = poster,
                                durationMillis = duration,
                                sourceUrls = sources,
                                title = obj.optString("title").takeIf { it.isNotBlank() && it != "null" },
                                isVisible = obj.optBoolean("visible", true)
                            )
                        )
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    fun matchPlayerMetadata(
        mediaUrl: String,
        playerMetadata: List<PlayerMediaMetadata>
    ): PlayerMediaMetadata? {
        if (playerMetadata.isEmpty()) return null
        val target = mediaUrl.substringBefore('#')
        val targetWithoutQuery = target.substringBefore('?')
        val exact = playerMetadata.firstOrNull { metadata ->
            metadata.sourceUrls.any { source ->
                source.substringBefore('#') == target ||
                    source.substringBefore('?').substringBefore('#') == targetWithoutQuery
            }
        }
        if (exact != null) return exact
        val visible = playerMetadata.filter { it.isVisible && (it.posterUrl != null || it.durationMillis != null) }
        return visible.singleOrNull()
            ?: playerMetadata.singleOrNull()
    }

    fun parseDurationToMillis(raw: Any?): Long? {
        if (raw == null || raw == JSONObject.NULL || raw is Boolean) return null
        if (raw is Number) {
            val sec = raw.toDouble()
            return if (sec.isFinite() && sec > 0.0) (sec * 1000.0).toLong().takeIf { it > 0L } else null
        }
        val text = raw.toString().trim()
        if (text.isBlank() || text.equals("null", ignoreCase = true) || text.equals("NaN", ignoreCase = true)) {
            return null
        }

        text.toDoubleOrNull()?.let { sec ->
            return if (sec.isFinite() && sec > 0.0) (sec * 1000.0).toLong().takeIf { it > 0L } else null
        }

        if (text.contains(':')) {
            val parts = text.split(':')
            if (parts.size in 2..3) {
                val nums = parts.mapNotNull { it.trim().toDoubleOrNull() }
                if (nums.size == parts.size) {
                    val totalSec = if (nums.size == 3) {
                        nums[0] * 3600.0 + nums[1] * 60.0 + nums[2]
                    } else {
                        nums[0] * 60.0 + nums[1]
                    }
                    return if (totalSec.isFinite() && totalSec > 0.0) (totalSec * 1000.0).toLong().takeIf { it > 0L } else null
                }
            }
        }

        val isoRegex = Regex("""^P(?:(\d+)D)?(?:T(?:(\d+)H)?(?:(\d+)M)?(?:(\d+(?:\.\d+)?)S)?)?$""", RegexOption.IGNORE_CASE)
        val match = isoRegex.matchEntire(text)
        if (match != null && match.groupValues.drop(1).any { it.isNotEmpty() }) {
            val days = match.groupValues[1].toDoubleOrNull() ?: 0.0
            val hours = match.groupValues[2].toDoubleOrNull() ?: 0.0
            val mins = match.groupValues[3].toDoubleOrNull() ?: 0.0
            val secs = match.groupValues[4].toDoubleOrNull() ?: 0.0
            val totalSec = days * 86400.0 + hours * 3600.0 + mins * 60.0 + secs
            return if (totalSec.isFinite() && totalSec > 0.0) (totalSec * 1000.0).toLong().takeIf { it > 0L } else null
        }

        return null
    }

    fun filterDownloadHeaders(requestHeaders: Map<String, String>): Map<String, String> {
        val normalized = linkedMapOf<String, String>()
        for ((name, value) in requestHeaders) {
            val key = name.trim().lowercase(Locale.ROOT)
            if (key !in DOWNLOAD_HEADER_NAMES || value.isBlank() || value.length > 2048) continue
            val canonicalName = when (key) {
                "referer" -> "Referer"
                "origin" -> "Origin"
                "user-agent" -> "User-Agent"
                "accept-language" -> "Accept-Language"
                "sec-fetch-site" -> "Sec-Fetch-Site"
                "sec-fetch-mode" -> "Sec-Fetch-Mode"
                "sec-fetch-dest" -> "Sec-Fetch-Dest"
                "sec-fetch-user" -> "Sec-Fetch-User"
                "sec-ch-ua" -> "Sec-CH-UA"
                "sec-ch-ua-mobile" -> "Sec-CH-UA-Mobile"
                "sec-ch-ua-platform" -> "Sec-CH-UA-Platform"
                "priority" -> "Priority"
                "cookie" -> "Cookie"
                "authorization" -> "Authorization"
                "accept" -> "Accept"
                "x-requested-with" -> "X-Requested-With"
                "x-csrf-token" -> "X-CSRF-Token"
                "x-auth-token" -> "X-Auth-Token"
                "x-api-key" -> "X-Api-Key"
                else -> continue
            }
            normalized[canonicalName] = value.trim()
        }
        return normalized
    }

    fun parseEmbeddedFrameUrls(
        resultJson: String?,
        baseUrl: String,
        maxResults: Int = 8
    ): List<String> {
        if (resultJson.isNullOrBlank() || resultJson == "null" || maxResults <= 0) return emptyList()
        return runCatching {
            val unescaped = if (resultJson.startsWith("\"") && resultJson.endsWith("\"")) {
                org.json.JSONTokener(resultJson).nextValue().toString()
            } else {
                resultJson
            }
            val frames = JSONArray(unescaped)
            val baseUri = URI(baseUrl.trim())
            val baseKey = runCatching {
                URI(baseUri.scheme, null, baseUri.host, baseUri.port, baseUri.path, baseUri.query, null)
                    .normalize().toASCIIString()
            }.getOrNull()
            val results = LinkedHashMap<String, String>()
            for (i in 0 until frames.length()) {
                if (results.size >= maxResults) break
                val raw = frames.optString(i, "").trim()
                if (raw.isBlank()) continue
                val resolved = MediaClassifier.resolveUrl(raw, baseUrl) ?: continue
                val uri = runCatching { URI(resolved) }.getOrNull() ?: continue
                val scheme = uri.scheme?.lowercase(Locale.ROOT)
                val host = uri.host?.lowercase(Locale.ROOT)
                if (scheme !in setOf("http", "https") || host.isNullOrBlank()) continue
                val canonical = runCatching {
                    URI(scheme, null, host, uri.port, uri.path, uri.query, null).normalize().toASCIIString()
                }.getOrNull() ?: continue
                if (canonical == baseKey || AdBlockEngine.isAdOrTracker(canonical, host)) continue
                val lower = canonical.lowercase(Locale.ROOT)
                if (lower.endsWith(".js") || lower.endsWith(".css") ||
                    lower.contains("/analytics/") || lower.contains("/tracking/")
                ) continue
                results.putIfAbsent(canonical, canonical)
            }
            results.values.toList()
        }.getOrDefault(emptyList())
    }

    fun canonicalWebPageKey(rawUrl: String): String? {
        val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return null
        val host = uri.host?.lowercase(Locale.ROOT) ?: return null
        if (scheme != "http" && scheme != "https") return null
        return runCatching {
            URI(scheme, null, host, uri.port, uri.path.ifEmpty { "/" }, uri.query, null)
                .normalize().toASCIIString()
        }.getOrNull()
    }

    fun parseJsDomScanResult(
        resultJson: String?,
        baseUrl: String
    ): List<ScrapedMediaItem> {
        if (resultJson.isNullOrBlank() || resultJson == "null") return emptyList()

        return try {
            val unescaped = if (resultJson.startsWith("\"") && resultJson.endsWith("\"")) {
                org.json.JSONTokener(resultJson).nextValue().toString()
            } else {
                resultJson
            }

            val jsonArray = JSONArray(unescaped)
            if (jsonArray.length() == 0) return emptyList()
            val batchCookieHeader = OkHttpDownloader.sharedCookieJar.getCookieString(baseUrl)
            val results = ArrayList<ScrapedMediaItem>(jsonArray.length())
            for (i in 0 until jsonArray.length()) {
                val obj = jsonArray.getJSONObject(i)
                val rawUrl = obj.optString("u", "")
                if (rawUrl.isNotBlank()) {
                    val sTag = obj.optString("s", "DOM")
                    val source = when (sTag) {
                        "CSS" -> ExtractionSource.CSS_BACKGROUND
                        "SRCSET" -> ExtractionSource.SRCSET
                        "IFRAME" -> ExtractionSource.IFRAME
                        else -> ExtractionSource.DOM_SCRAPE
                    }
                    val poster = obj.optString("p", "").ifBlank { null }
                    val res = obj.optString("r", "").ifBlank { null }
                    val durationMs = parseDurationToMillis(obj.opt("d"))
                    val mimeHint = obj.optString("m", "").ifBlank { null }
                    val item = MediaNetworkInterceptor.buildMediaItem(
                        rawUrl = rawUrl,
                        source = source,
                        baseUrl = baseUrl,
                        poster = poster,
                        resolutionHint = res,
                        mimeHint = mimeHint,
                        indexHint = i,
                        durationMillis = durationMs,
                        precomputedCookieHeader = batchCookieHeader
                    )
                    if (item != null) {
                        results.add(item)
                    }
                }
            }
            results
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            runCatching { android.util.Log.w("MediaCaptureEngine", "Suppressed exception: ${e.message}", e) }
            emptyList()
        }
    }
}
