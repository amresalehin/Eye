package com.amresalehin.emregallery.browser.adblock

import android.net.Uri
import com.amresalehin.emregallery.core.preferences.ShieldsHttpsUpgradeMode
import com.amresalehin.emregallery.core.preferences.BrowserSettingsSnapshot
import java.util.Locale

/** Navigation URL sanitization: AMP unwrapping, tracking-parameter stripping, and HTTPS upgrade. */
internal object AdBlockUrlSanitizer {

    /**
     * Applies Brave's navigation protections to a URL before loading:
     * 1. De-AMP (unwraps Google AMP / ampproject URLs to canonical publisher URLs)
     * 2. Query Filter (strips known tracking query parameters like utm_*, fbclid, gclid)
     * 3. HTTPS Upgrade (upgrades http:// to https:// unless localhost/LAN or disabled)
     */
    fun cleanNavigationUrl(rawUrl: String, settings: BrowserSettingsSnapshot = AdBlockStatsTracker.activeConfig): String {
        var url = rawUrl.trim()
        if (url.isBlank()) return url
        val lower = url.lowercase(Locale.ROOT)
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return url

        if (settings.deAmpEnabled) {
            url = unwrapAmpUrl(url)
        }
        if (settings.blockTrackingParams) {
            url = stripTrackingParameters(url)
        }
        if (settings.httpsUpgradeMode == ShieldsHttpsUpgradeMode.STRICT ||
            (settings.httpsUpgradeMode == ShieldsHttpsUpgradeMode.STANDARD && !AdBlockStatsTracker.isHttpsFallbackHost(url))
        ) {
            url = upgradeUrlToHttps(url)
        }
        return url
    }

    fun unwrapAmpUrl(url: String): String {
        val parsed = runCatching { Uri.parse(url) }.getOrNull() ?: return url
        val host = parsed.host?.lowercase(Locale.ROOT) ?: return url
        val path = parsed.path.orEmpty()
        // Pattern 1: https://www.google.com/amp/s/example.com/article
        if ((host == "google.com" || host.endsWith(".google.com")) &&
            (path.startsWith("/amp/s/") || path.startsWith("/amp/"))
        ) {
            val stripped = when {
                path.startsWith("/amp/s/") -> "https://" + path.removePrefix("/amp/s/")
                else -> "http://" + path.removePrefix("/amp/")
            }
            val query = parsed.encodedQuery?.takeIf { it.isNotBlank() }?.let { "?$it" }.orEmpty()
            return stripped + query
        }
        // Pattern 2: https://example-com.cdn.ampproject.org/c/s/example.com/article
        if (host.endsWith(".cdn.ampproject.org") &&
            (path.startsWith("/c/s/") || path.startsWith("/v/s/"))
        ) {
            val remainder = path.substring(5)
            if (remainder.contains('.')) {
                return "https://$remainder"
            }
        }
        return url
    }

    fun stripTrackingParameters(url: String): String {
        if (!url.contains('?')) return url
        val parsed = runCatching { Uri.parse(url) }.getOrNull() ?: return url
        val paramNames = runCatching { parsed.queryParameterNames }.getOrNull()
        if (paramNames.isNullOrEmpty()) return url
        val hasTracker = paramNames.any { key ->
            val k = key.lowercase(Locale.ROOT)
            k in AdBlockRuleCatalog.TRACKING_QUERY_PARAMS || k.startsWith("utm_")
        }
        if (!hasTracker) return url

        val builder = parsed.buildUpon().clearQuery()
        for (name in paramNames) {
            val lower = name.lowercase(Locale.ROOT)
            if (lower in AdBlockRuleCatalog.TRACKING_QUERY_PARAMS || lower.startsWith("utm_")) continue
            val values = runCatching { parsed.getQueryParameters(name) }.getOrNull().orEmpty()
            for (v in values) {
                builder.appendQueryParameter(name, v)
            }
        }
        return builder.build().toString()
    }

    fun upgradeUrlToHttps(url: String): String {
        if (!url.startsWith("http://", ignoreCase = true)) return url
        val host = extractHostFast(url.lowercase(Locale.ROOT)).orEmpty()
        if (host.isBlank() || isLocalOrPrivateHost(host)) return url
        return "https://" + url.substring(7)
    }

    private fun isLocalOrPrivateHost(host: String): Boolean {
        return host == "localhost" ||
            host == "127.0.0.1" ||
            host == "0.0.0.0" ||
            host.endsWith(".local") ||
            host.startsWith("192.168.") ||
            host.startsWith("10.") ||
            Regex("^172\\.(1[6-9]|2[0-9]|3[0-1])\\..*").matches(host)
    }

    fun extractHostFast(lowerUrl: String): String? {
        val schemeEnd = lowerUrl.indexOf("://")
        val hostStart = if (schemeEnd >= 0) schemeEnd + 3 else 0
        if (hostStart >= lowerUrl.length) return null
        val end = lowerUrl.indexOfAny(charArrayOf('/', '?', '#', ':'), startIndex = hostStart)
        val rawHost = if (end == -1) lowerUrl.substring(hostStart) else lowerUrl.substring(hostStart, end)
        val atIdx = rawHost.lastIndexOf('@')
        val cleanHost = if (atIdx >= 0) rawHost.substring(atIdx + 1) else rawHost
        return cleanHost.takeIf { it.isNotEmpty() }
    }
}
