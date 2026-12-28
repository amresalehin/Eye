package com.amresalehin.emregallery.browser.adblock

import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import com.amresalehin.emregallery.core.preferences.BraveShieldsBlockingMode
import java.io.ByteArrayInputStream
import java.util.Locale

/** Network request classification, ad/tracker matching, and empty-response synthesis. */
internal object AdBlockRequestFilter {

    fun isAdHost(host: String): Boolean {
        if (host.isBlank()) return false
        val lowerHost = host.lowercase(Locale.ROOT)
        if (AdBlockRuleCatalog.AD_HOST_EXACT.contains(lowerHost)) return true
        for (suffix in AdBlockRuleCatalog.AD_DOMAIN_SUFFIXES) {
            if (lowerHost == suffix || lowerHost.endsWith(".$suffix")) {
                return true
            }
        }
        return false
    }

    fun inferRequestType(request: WebResourceRequest): String {
        if (request.isForMainFrame) return "document"
        val headers = request.requestHeaders
        val secFetchDest = headers?.entries?.firstOrNull {
            it.key.equals("Sec-Fetch-Dest", ignoreCase = true)
        }?.value?.lowercase(Locale.ROOT).orEmpty()
        when (secFetchDest) {
            "script" -> return "script"
            "style" -> return "stylesheet"
            "image" -> return "image"
            "font" -> return "font"
            "audio", "video" -> return "media"
            "iframe", "frame", "embed", "object" -> return "subdocument"
            "document" -> return "document"
        }

        val accept = headers?.entries?.firstOrNull {
            it.key.equals("Accept", ignoreCase = true)
        }?.value?.lowercase(Locale.ROOT).orEmpty()
        val path = request.url?.path?.lowercase(Locale.ROOT).orEmpty()

        return when {
            path.endsWith(".js") || path.endsWith(".mjs") -> "script"
            path.endsWith(".css") || accept.contains("text/css") -> "stylesheet"
            path.endsWith(".png") || path.endsWith(".jpg") || path.endsWith(".jpeg") ||
                path.endsWith(".gif") || path.endsWith(".webp") || path.endsWith(".svg") ||
                path.endsWith(".ico") || accept.startsWith("image/") -> "image"
            path.endsWith(".woff") || path.endsWith(".woff2") || path.endsWith(".ttf") ||
                path.endsWith(".otf") -> "font"
            path.endsWith(".mp4") || path.endsWith(".webm") || path.endsWith(".m3u8") ||
                path.endsWith(".mpd") || path.endsWith(".mp3") -> "media"
            accept.contains("application/json") -> "xmlhttprequest"
            else -> "other"
        }
    }

    /**
     * Evaluates a WebView WebResourceRequest against Brave's native adblock-rust engine
     * and active Brave Shields rules (per-site allowlist, Aggressive mode, cookie consent,
     * social trackers), recording blocked items for live Shields panel stats.
     */
    fun shouldBlockRequest(request: WebResourceRequest, pageUrl: String = ""): Boolean {
        val uri = request.url ?: return false
        val reqUrl = uri.toString()
        if (reqUrl.isBlank()) return false

        val effectivePageUrl = pageUrl.ifBlank {
            request.requestHeaders?.entries?.firstOrNull {
                it.key.equals("Referer", ignoreCase = true)
            }?.value.orEmpty()
        }

        // Respect per-site Shields Down allowlist and global Disabled mode
        if (!AdBlockStatsTracker.isShieldsEnabledForUrl(effectivePageUrl)) {
            return false
        }

        // Never block top-level user document navigation except known aggressive popup/ad hosts
        if (request.isForMainFrame) {
            val blocked = isAdHost(uri.host.orEmpty())
            if (blocked) AdBlockStatsTracker.recordBlocked(effectivePageUrl, reqUrl)
            return blocked
        }

        val requestType = inferRequestType(request)
        val blocked = isAdOrTracker(
            url = reqUrl,
            preParsedHost = uri.host,
            sourceUrl = effectivePageUrl,
            requestType = requestType,
            method = request.method ?: "GET"
        )
        if (blocked) {
            AdBlockStatsTracker.recordBlocked(effectivePageUrl, reqUrl)
        }
        return blocked
    }

    /**
     * Evaluates whether a complete URL or network request is an ad, tracker, or telemetry endpoint.
     */
    fun isAdOrTracker(
        url: String,
        preParsedHost: String? = null,
        sourceUrl: String = "",
        requestType: String = "other",
        method: String = "GET"
    ): Boolean {
        if (url.isBlank()) return false
        val cfg = AdBlockStatsTracker.activeConfig
        if (cfg.shieldsBlockingMode == BraveShieldsBlockingMode.DISABLED || !cfg.adBlockingEnabled) {
            return false
        }
        if (sourceUrl.isNotBlank() && !AdBlockStatsTracker.isShieldsEnabledForUrl(sourceUrl)) {
            return false
        }

        val lowerUrl = url.lowercase(Locale.ROOT)
        val host = preParsedHost?.takeIf { it.isNotBlank() }?.lowercase(Locale.ROOT)
            ?: AdBlockUrlSanitizer.extractHostFast(lowerUrl).orEmpty()

        // 1. Cookie consent notice CMP blocking
        if (cfg.blockCookieConsentNotices && host.isNotBlank()) {
            for (cmpHost in AdBlockRuleCatalog.COOKIE_CONSENT_HOSTS) {
                if (host == cmpHost || host.endsWith(".$cmpHost")) return true
            }
        }

        // 2. Social media trackers & third-party login pop-ups
        if (cfg.blockSocialTrackers) {
            for (pattern in AdBlockRuleCatalog.SOCIAL_TRACKER_PATTERNS) {
                if (lowerUrl.contains(pattern)) return true
            }
        }

        // 3. Aggressive mode: block first-party & third-party tracker/ad subdomains
        if (cfg.shieldsBlockingMode == BraveShieldsBlockingMode.AGGRESSIVE && host.isNotBlank()) {
            for (prefix in AdBlockRuleCatalog.AGGRESSIVE_TRACKER_PREFIXES) {
                if (host.startsWith(prefix)) return true
            }
        }

        // 4. Primary engine: Brave's native adblock-rust (EasyList + EasyPrivacy + Brave + uBO + custom rules)
        if (AdBlockStatsTracker.braveReady) {
            val effectiveSource = sourceUrl.ifBlank { "https://example.invalid/" }
            val matched = runCatching {
                BraveAdBlockNative.nativeCheckNetworkRequest(url, effectiveSource, requestType, method)
            }.getOrDefault(false)
            if (matched) return true
        }

        // 5. Fast fallback path pattern check
        for (pattern in AdBlockRuleCatalog.AD_PATH_PATTERNS) {
            if (lowerUrl.contains(pattern)) return true
        }

        // 6. Fast fallback hostname check
        if (host.isNotBlank() && isAdHost(host)) {
            return true
        }

        return false
    }

    /**
     * Creates an empty HTTP 200 WebResourceResponse to cleanly neutralize blocked ad/tracker requests.
     */
    fun createEmptyResponse(): WebResourceResponse {
        return WebResourceResponse("text/plain", "UTF-8", ByteArrayInputStream(AdBlockRuleCatalog.EMPTY_BYTES))
    }
}
