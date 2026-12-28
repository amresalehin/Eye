package com.amresalehin.emregallery.browser.web

import android.content.Context
import android.os.Build
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebView
import com.amresalehin.emregallery.core.media.ExtractionSource
import com.amresalehin.emregallery.core.network.OkHttpDownloader
import com.amresalehin.emregallery.core.preferences.ShieldsCookieBlockingMode
import com.amresalehin.emregallery.core.preferences.BrowserSettingsSnapshot
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.net.URI
import java.util.Locale

internal data class PendingBrowserMediaCandidate(
    val rawUrl: String,
    val baseUrl: String,
    val source: ExtractionSource,
    val mimeHint: String? = null
)

internal data class BrowserRendererRecoverySnapshot(
    val url: String,
    val webViewState: Bundle?,
    val scrollX: Int,
    val scrollY: Int
)

internal data class BrowserTabSession(
    val id: Int,
    val url: String,
    val title: String,
    val savedWebViewState: Bundle? = null,
    val scrollX: Int = 0,
    val scrollY: Int = 0
)

internal data class BrowserPageError(
    val url: String,
    val title: String,
    val detail: String,
    val isSslError: Boolean = false
)

internal const val MAX_LIVE_TAB_WEBVIEWS = 4

internal const val DESKTOP_USER_AGENT =
    "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"

internal const val BROWSER_MIN_ZOOM_PERCENT = 50
internal const val BROWSER_MAX_ZOOM_PERCENT = 300
internal const val BROWSER_ZOOM_STEP_PERCENT = 10

internal const val BROWSER_PAGE_METADATA_JS =
    """(function(){try{var q=function(s){var e=document.querySelector(s);return e&&e.content?e.content.trim():'';};var sn=q('meta[property="og:site_name"]')||q('meta[name="application-name"]')||q('meta[name="apple-mobile-web-app-title"]')||'';var t=(document.title||'').trim();return JSON.stringify({siteName:sn,title:t});}catch(e){return '';}})();"""

internal fun encodePersistedBrowserTabs(tabs: List<BrowserTabSession>): String {
    val array = JSONArray()
    tabs.forEach { tab ->
        array.put(
            JSONObject().apply {
                put("id", tab.id)
                put("url", tab.url)
                put("title", tab.title)
            }
        )
    }
    return array.toString()
}

internal fun decodePersistedBrowserTabs(raw: String): List<BrowserTabSession> {
    if (raw.isBlank()) return emptyList()
    return runCatching {
        val array = JSONArray(raw)
        buildList {
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val id = obj.optInt("id", -1)
                if (id > 0) {
                    add(
                        BrowserTabSession(
                            id = id,
                            url = obj.optString("url", ""),
                            title = obj.optString("title", "")
                        )
                    )
                }
            }
        }
    }.getOrDefault(emptyList())
}

internal fun buildDesktopUserAgent(context: Context): String {
    val defaultUa = runCatching { WebSettings.getDefaultUserAgent(context) }.getOrNull().orEmpty()
    val chromeVersion = Regex("Chrome/([0-9.]+)").find(defaultUa)?.groupValues?.getOrNull(1)
    return if (!chromeVersion.isNullOrBlank()) {
        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$chromeVersion Safari/537.36"
    } else {
        DESKTOP_USER_AGENT
    }
}

internal fun stepBrowserZoomPercent(currentPercent: Int, delta: Int): Int =
    (currentPercent + delta).coerceIn(BROWSER_MIN_ZOOM_PERCENT, BROWSER_MAX_ZOOM_PERCENT)

internal fun buildPageZoomScript(zoomPercent: Int): String {
    val clamped = zoomPercent.coerceIn(BROWSER_MIN_ZOOM_PERCENT, BROWSER_MAX_ZOOM_PERCENT)
    return """
        (function() {
            var root = document.documentElement;
            if (!root) return;
            var pct = $clamped;
            root.style.zoom = (pct === 100) ? '' : (pct + '%');
        })();
    """.trimIndent()
}

internal fun buildDesktopViewportScript(desktopMode: Boolean): String {
    if (!desktopMode) return ""
    return """
        (function() {
            try {
                var head = document.head || document.getElementsByTagName('head')[0] || document.documentElement;
                if (!head) return;
                var metas = document.querySelectorAll('meta[name="viewport"], meta[name="VIEWPORT"]');
                for (var i = 0; i < metas.length; i++) {
                    if (metas[i].parentNode) metas[i].parentNode.removeChild(metas[i]);
                }
                var meta = document.createElement('meta');
                meta.setAttribute('name', 'viewport');
                meta.setAttribute('content', 'width=1280, minimum-scale=0.1, maximum-scale=5.0, user-scalable=yes');
                head.appendChild(meta);
                if (document.documentElement) {
                    document.documentElement.style.touchAction = 'auto';
                }
                if (document.body) {
                    document.body.style.touchAction = 'auto';
                }
            } catch (e) {}
        })();
    """.trimIndent()
}

internal fun buildMobilePinchZoomViewportScript(enabled: Boolean): String {
    if (!enabled) return ""
    return """
        (function() {
            try {
                var unlockViewport = function() {
                    var head = document.head || document.getElementsByTagName('head')[0] || document.documentElement;
                    if (!head) return;
                    var metas = document.querySelectorAll('meta[name="viewport"], meta[name="VIEWPORT"]');
                    var preserved = [];
                    var hasWidth = false;
                    var hasInitialScale = false;
                    if (metas.length > 0) {
                        var raw = metas[metas.length - 1].getAttribute('content') || '';
                        var parts = raw.split(/[,;]+/);
                        for (var i = 0; i < parts.length; i++) {
                            var part = parts[i].trim();
                            if (!part) continue;
                            var eq = part.indexOf('=');
                            var key = (eq >= 0 ? part.slice(0, eq) : part).trim().toLowerCase();
                            if (key === 'user-scalable' || key === 'maximum-scale' || key === 'minimum-scale') {
                                continue;
                            }
                            if (key === 'width') hasWidth = true;
                            if (key === 'initial-scale') hasInitialScale = true;
                            preserved.push(part);
                        }
                        for (var j = 0; j < metas.length - 1; j++) {
                            if (metas[j].parentNode) metas[j].parentNode.removeChild(metas[j]);
                        }
                    }
                    if (!hasWidth) preserved.unshift('width=device-width');
                    if (!hasInitialScale) preserved.push('initial-scale=1.0');
                    preserved.push('maximum-scale=5.0');
                    preserved.push('user-scalable=yes');
                    var nextContent = preserved.join(', ');
                    var targetMeta = metas.length > 0 ? metas[metas.length - 1] : null;
                    if (!targetMeta) {
                        targetMeta = document.createElement('meta');
                        targetMeta.setAttribute('name', 'viewport');
                        targetMeta.setAttribute('content', nextContent);
                        head.appendChild(targetMeta);
                    } else if ((targetMeta.getAttribute('content') || '') !== nextContent) {
                        targetMeta.setAttribute('content', nextContent);
                    }
                    if (document.documentElement) {
                        var htmlTa = window.getComputedStyle ? getComputedStyle(document.documentElement).touchAction : '';
                        if (!htmlTa || (htmlTa !== 'auto' && htmlTa.indexOf('pinch-zoom') === -1)) {
                            document.documentElement.style.touchAction = 'auto';
                        }
                    }
                    if (document.body) {
                        var bodyTa = window.getComputedStyle ? getComputedStyle(document.body).touchAction : '';
                        if (!bodyTa || (bodyTa !== 'auto' && bodyTa.indexOf('pinch-zoom') === -1)) {
                            document.body.style.touchAction = 'auto';
                        }
                    }
                };
                unlockViewport();
                if (!window.__emreMobilePinchZoomObs) {
                    var target = document.head || document.documentElement;
                    if (target && typeof MutationObserver !== 'undefined') {
                        window.__emreMobilePinchZoomObs = new MutationObserver(function() {
                            unlockViewport();
                        });
                        window.__emreMobilePinchZoomObs.observe(target, {
                            childList: true,
                            subtree: true,
                            attributes: true,
                            attributeFilter: ['content']
                        });
                    }
                }
            } catch (e) {}
        })();
    """.trimIndent()
}

internal fun rewriteUrlForDesktopMode(rawUrl: String, desktopMode: Boolean): String {
    if (!desktopMode || rawUrl.isBlank()) return rawUrl
    return runCatching {
        val parsed = URI(rawUrl)
        val scheme = parsed.scheme?.lowercase(Locale.ROOT) ?: return@runCatching rawUrl
        if (scheme != "http" && scheme != "https") return@runCatching rawUrl
        val host = parsed.host ?: return@runCatching rawUrl
        val lowerHost = host.lowercase(Locale.ROOT)
        val wwwSites = setOf("youtube.com", "facebook.com", "reddit.com", "imdb.com", "twitch.tv")
        val newHost = when {
            lowerHost == "mobile.twitter.com" || lowerHost == "mobile.x.com" -> "x.com"
            lowerHost.startsWith("m.") && lowerHost.count { it == '.' } >= 2 -> {
                val base = lowerHost.removePrefix("m.")
                if (base in wwwSites) "www.$base" else base
            }
            lowerHost.startsWith("mobile.") && lowerHost.count { it == '.' } >= 2 -> {
                val base = lowerHost.removePrefix("mobile.")
                if (base in wwwSites) "www.$base" else base
            }
            lowerHost.contains(".m.") && lowerHost.count { it == '.' } >= 3 -> {
                lowerHost.replaceFirst(".m.", ".")
            }
            else -> host
        }
        val query = parsed.rawQuery
        val newQuery = if (!query.isNullOrBlank()) {
            query.split("&")
                .filterNot { it.equals("m=1", ignoreCase = true) }
                .joinToString("&")
                .ifBlank { null }
        } else {
            null
        }
        if (newHost == host && newQuery == query) {
            rawUrl
        } else {
            URI(
                parsed.scheme,
                parsed.rawUserInfo,
                newHost,
                parsed.port,
                parsed.rawPath,
                newQuery,
                parsed.rawFragment
            ).toASCIIString()
        }
    }.getOrDefault(rawUrl)
}

internal fun buildShieldsHeaders(settings: BrowserSettingsSnapshot): Map<String, String> {
    val headers = LinkedHashMap<String, String>()
    if (settings.sendDoNotTrack) {
        headers["DNT"] = "1"
        headers["Sec-GPC"] = "1"
    }
    if (settings.preferredLanguage.isNotBlank() &&
        !settings.preferredLanguage.equals("system", ignoreCase = true)
    ) {
        headers["Accept-Language"] = settings.preferredLanguage
    }
    return headers
}

internal fun buildReloadRequiringSettingsKey(
    settings: BrowserSettingsSnapshot,
    isDesktopMode: Boolean
): String = listOf(
    settings.javaScriptEnabled,
    settings.adBlockingEnabled,
    settings.loadImages,
    settings.safeBrowsingEnabled,
    settings.blockPopups,
    settings.blockMixedContent,
    isDesktopMode,
    settings.shieldsBlockingMode.id,
    settings.httpsUpgradeMode.id,
    settings.cookieBlockingMode.id,
    settings.fingerprintingMode.id,
    settings.blockCookieConsentNotices,
    settings.blockSocialTrackers,
    settings.domStorageEnabled,
    settings.blockWebRtcLeaks,
    settings.preferredLanguage,
    settings.disabledShieldsHosts.sorted().joinToString(",")
).joinToString("|")

internal fun buildLiveApplicableSettingsKey(
    browserSurfaceColor: Int,
    settings: BrowserSettingsSnapshot
): String = listOf(
    browserSurfaceColor,
    settings.textZoom,
    settings.allowAutoplay,
    settings.pinchZoomEnabled || settings.forceEnableZoom,
    settings.darkenWebsites,
    settings.cosmeticFilteringEnabled,
    settings.blockYouTubeDistractions,
    settings.blockSwitchToAppNotices,
    settings.forceEnableZoom,
    settings.muteSitesByDefault
).joinToString("|")

internal fun applyWebViewSettings(
    webView: WebView,
    settings: BrowserSettingsSnapshot,
    desktop: Boolean,
    browserSurfaceColor: Int,
    resolvedDesktopUserAgent: String
) {
    val pinchEnabled = settings.pinchZoomEnabled || settings.forceEnableZoom
    webView.setBackgroundColor(browserSurfaceColor)
    webView.settings.apply {
        javaScriptEnabled = settings.javaScriptEnabled
        blockNetworkImage = !settings.loadImages
        textZoom = settings.textZoom.coerceIn(50, 200)
        safeBrowsingEnabled = settings.safeBrowsingEnabled
        javaScriptCanOpenWindowsAutomatically = !settings.blockPopups
        setSupportMultipleWindows(true)
        mixedContentMode = if (settings.blockMixedContent) {
            WebSettings.MIXED_CONTENT_NEVER_ALLOW
        } else {
            WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        }
        mediaPlaybackRequiresUserGesture = !settings.allowAutoplay
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            setAlgorithmicDarkeningAllowed(settings.darkenWebsites)
        }
        setSupportZoom(pinchEnabled)
        builtInZoomControls = pinchEnabled
        displayZoomControls = false
        useWideViewPort = true
        loadWithOverviewMode = true
        userAgentString = if (desktop) {
            resolvedDesktopUserAgent
        } else {
            OkHttpDownloader.DEFAULT_USER_AGENT
        }
        domStorageEnabled = settings.domStorageEnabled
        databaseEnabled = settings.domStorageEnabled
    }
    CookieManager.getInstance().setAcceptCookie(settings.cookieBlockingMode != ShieldsCookieBlockingMode.ALL)
    CookieManager.getInstance().setAcceptThirdPartyCookies(
        webView,
        settings.cookieBlockingMode == ShieldsCookieBlockingMode.DISABLED
    )
}

internal fun applyWebViewPageZoom(
    view: WebView?,
    targetPercent: Int,
    javaScriptEnabled: Boolean
): Int {
    val clamped = targetPercent.coerceIn(BROWSER_MIN_ZOOM_PERCENT, BROWSER_MAX_ZOOM_PERCENT)
    val activeView = view ?: return clamped
    if (javaScriptEnabled) {
        activeView.evaluateJavascript(buildPageZoomScript(clamped), null)
        if (clamped == 100) {
            val density = activeView.resources.displayMetrics.density.takeIf { it > 0f } ?: 1f
            val currentScale = activeView.scale
            if (currentScale > 0f && kotlin.math.abs(currentScale - density) > 0.05f) {
                activeView.zoomBy(density / currentScale)
            }
        }
    } else {
        val density = activeView.resources.displayMetrics.density.takeIf { it > 0f } ?: 1f
        val currentRelative = (activeView.scale / density).takeIf { it > 0f } ?: 1f
        val targetRelative = clamped / 100f
        val factor = (targetRelative / currentRelative).coerceIn(0.01f, 100f)
        if (kotlin.math.abs(factor - 1f) > 0.005f) {
            activeView.zoomBy(factor)
        }
    }
    return clamped
}

/**
 * Builds the same host-based favicon URL used by the downloader's recent-site list.
 * Invalid or empty hosts return an empty URL so the UI can render its text fallback.
 */
fun browserFaviconUrl(domain: String): String {
    val host = domain.trim().lowercase().removePrefix("www.")
    if (host.isBlank() || host.any { it.isWhitespace() || it in "/?#@" }) return ""
    return "https://$host/favicon.ico"
}

/**
 * Parses the JSON string returned by WebView.evaluateJavascript for page title and og:site_name.
 * Returns Pair(pageTitle, siteName) or null if empty/invalid.
 */
internal fun parseBrowserPageMetadataJson(rawJsResult: String?): Pair<String, String>? {
    if (rawJsResult.isNullOrBlank() || rawJsResult == "null") return null
    return runCatching {
        val unquoted = if (rawJsResult.startsWith("\"") && rawJsResult.endsWith("\"")) {
            JSONTokener(rawJsResult).nextValue() as? String ?: return null
        } else {
            rawJsResult
        }
        if (unquoted.isBlank()) return null
        val obj = JSONObject(unquoted)
        val title = obj.optString("title", "").trim()
        val siteName = obj.optString("siteName", "").trim()
        title to siteName
    }.getOrNull()
}

internal fun formatRelativeVisitTime(
    lastVisitedMillis: Long,
    nowMillis: Long = System.currentTimeMillis()
): String {
    if (lastVisitedMillis <= 0L) return ""
    val diffMs = (nowMillis - lastVisitedMillis).coerceAtLeast(0L)
    val minutes = diffMs / 60_000L
    val hours = diffMs / 3_600_000L
    val days = diffMs / 86_400_000L
    return when {
        minutes < 1L -> "Just now"
        minutes < 60L -> "${minutes}m ago"
        hours < 24L -> "${hours}h ago"
        days == 1L -> "Yesterday"
        days < 7L -> "${days}d ago"
        else -> "${days / 7L}w ago"
    }
}

internal fun String?.isHttpOrHttpsUrl(): Boolean =
    !this.isNullOrBlank() &&
        (startsWith("http://", ignoreCase = true) || startsWith("https://", ignoreCase = true))
