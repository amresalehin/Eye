package com.amresalehin.emregallery.data

import android.content.Context
import android.util.Log
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import java.io.BufferedReader
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStreamReader
import java.util.Locale
import java.util.zip.GZIPInputStream

/**
 * High-performance Ad & Tracker Blocking Engine powered by Brave's native
 * adblock-rust engine (EasyList, EasyPrivacy, Brave Shields & uBlock Origin lists)
 * with instant FlatBuffer cache reload and a fast built-in host/path fallback.
 */
object AdBlockEngine {
    private const val TAG = "AdBlockEngine"
    private const val BUNDLED_LISTS_ASSET = "adblock/brave_default_lists.txt.gz"
    private const val CACHE_FILE_PREFIX = "brave_adblock_engine_"
    private const val CACHE_FILE_SUFFIX = ".dat"

    @Volatile
    private var initAttempted = false

    @Volatile
    private var braveReady = false

    @Volatile
    private var braveRuleCount = 0

    private val initLock = Any()

    // Curated high-impact ad and tracking hostnames (fast fallback while native engine warms up
    // or in JVM unit tests without libemre_adblock.so)
    private val AD_HOST_EXACT = setOf(
        // Google Ads & Analytics
        "googleadservices.com",
        "googlesyndication.com",
        "adservice.google.com",
        "pagead2.googlesyndication.com",
        "partner.googleadservices.com",
        "doubleclick.net",
        "ad.doubleclick.net",
        "stats.g.doubleclick.net",
        "google-analytics.com",
        "analytics.google.com",
        "www.google-analytics.com",
        "ssl.google-analytics.com",

        // Major Ad Exchanges & Networks
        "criteo.com",
        "static.criteo.net",
        "bidder.criteo.com",
        "taboola.com",
        "cdn.taboola.com",
        "outbrain.com",
        "widgets.outbrain.com",
        "adnxs.com",
        "ib.adnxs.com",
        "appnexus.com",
        "rubiconproject.com",
        "optimized-by.rubiconproject.com",
        "fastlane.rubiconproject.com",
        "pubmatic.com",
        "ads.pubmatic.com",
        "openx.net",
        "casalemedia.com",
        "smartadserver.com",
        "amazon-adsystem.com",
        "aax.amazon-adsystem.com",
        "media.net",
        "contextual.media.net",
        "moatads.com",
        "adroll.com",
        "d.adroll.com",
        "sovrn.com",
        "revcontent.com",
        "mgid.com",
        "bidswitch.net",

        // Popups, Popunders, Aggressive mobile ad networks
        "popads.net",
        "popcash.net",
        "propellerads.com",
        "exoclick.com",
        "main.exoclick.com",
        "trafficjunky.net",
        "juicyads.com",
        "zergnet.com",
        "infolinks.com",
        "chitika.com",
        "adcolony.com",
        "unityads.unity3d.com",
        "vungle.com",
        "chartboost.com",
        "ironsrc.com",
        "inmobi.com",

        // Telemetry, User tracking, Beacons
        "hotjar.com",
        "static.hotjar.com",
        "script.hotjar.com",
        "clarity.ms",
        "www.clarity.ms",
        "b.clarity.ms",
        "scorecardresearch.com",
        "b.scorecardresearch.com",
        "sb.scorecardresearch.com",
        "statcounter.com",
        "quantserve.com",
        "pixel.quantserve.com",
        "mixpanel.com",
        "api.mixpanel.com",
        "segment.io",
        "api.segment.io",
        "amplitude.com",
        "api.amplitude.com",
        "branch.io",
        "app.link",
        "appsflyer.com",
        "adjust.com",
        "stats.wp.com",
        "pixel.wp.com"
    )

    // Domain suffix patterns for recursive host matching
    private val AD_DOMAIN_SUFFIXES = listOf(
        "doubleclick.net",
        "googleadservices.com",
        "googlesyndication.com",
        "google-analytics.com",
        "criteo.com",
        "taboola.com",
        "outbrain.com",
        "adnxs.com",
        "rubiconproject.com",
        "pubmatic.com",
        "popads.net",
        "popcash.net",
        "propellerads.com",
        "exoclick.com",
        "trafficjunky.net",
        "moatads.com",
        "clarity.ms",
        "hotjar.com",
        "scorecardresearch.com"
    )

    // Ad path and query patterns that identify tracking and ad banner endpoints
    private val AD_PATH_PATTERNS = listOf(
        "/pagead/",
        "/adserver/",
        "/ad_banner",
        "/banner-ad",
        "/popunder",
        "/popup-ad",
        "/track/pixel",
        "/telemetry/pixel",
        "/beacon/event",
        "facebook.com/tr",
        "connect.facebook.net/en_us/fbevents.js",
        "analytics.twitter.com",
        "ads-twitter.com",
        "ads.tiktok.com",
        "tr.snapchat.com"
    )

    private val EMPTY_BYTES = ByteArray(0)

    /**
     * Initializes Brave's native adblock-rust engine from the cached FlatBuffer snapshot
     * or compiles it from the bundled gzipped filter lists in APK assets.
     * Safe to call multiple times from background IO threads.
     */
    fun initialize(context: Context) {
        if (braveReady) return
        synchronized(initLock) {
            if (braveReady || initAttempted) return
            initAttempted = true
            if (!BraveAdBlockNative.ensureLoaded()) return

            val appContext = context.applicationContext
            val nativeVer = runCatching { BraveAdBlockNative.nativeVersion() }
                .getOrDefault("brave-adblock")
                .replace(Regex("[^A-Za-z0-9._-]"), "_")
            val cacheFile = File(appContext.cacheDir, "$CACHE_FILE_PREFIX$nativeVer$CACHE_FILE_SUFFIX")

            // 1. Fast path: deserialize previously compiled FlatBuffer snapshot (~10 ms)
            if (cacheFile.isFile && cacheFile.length() > 64L) {
                val loaded = runCatching {
                    val bytes = cacheFile.readBytes()
                    BraveAdBlockNative.nativeInitFromSerialized(bytes)
                }.getOrDefault(false)
                if (loaded) {
                    braveReady = true
                    Log.i(TAG, "Loaded Brave adblock-rust engine from cache (${cacheFile.length()} bytes)")
                    return
                } else {
                    runCatching { cacheFile.delete() }
                }
            }

            // 2. Cold path: decompress bundled Brave/EasyList/EasyPrivacy/uBO filter lists
            val listsText = runCatching {
                appContext.assets.open(BUNDLED_LISTS_ASSET).use { raw ->
                    GZIPInputStream(raw).use { gz ->
                        BufferedReader(InputStreamReader(gz, Charsets.UTF_8)).readText()
                    }
                }
            }.getOrNull()

            if (listsText.isNullOrBlank()) {
                Log.w(TAG, "Bundled Brave filter asset $BUNDLED_LISTS_ASSET not found; fallback active")
                return
            }

            val parsedRules = runCatching {
                BraveAdBlockNative.nativeInitFromFilterLists(listsText)
            }.getOrDefault(-1)

            if (parsedRules > 0) {
                braveRuleCount = parsedRules
                braveReady = true
                Log.i(TAG, "Initialized Brave adblock-rust engine with $parsedRules filter rules")

                // Persist FlatBuffer snapshot for instant subsequent launches
                runCatching {
                    val serialized = BraveAdBlockNative.nativeSerialize()
                    if (serialized != null && serialized.isNotEmpty()) {
                        val tmp = File(appContext.cacheDir, "${cacheFile.name}.tmp")
                        tmp.writeBytes(serialized)
                        if (!tmp.renameTo(cacheFile)) {
                            cacheFile.writeBytes(serialized)
                            tmp.delete()
                        }
                    }
                }
            } else {
                Log.w(TAG, "Failed to initialize Brave adblock-rust engine (code=$parsedRules)")
            }
        }
    }

    fun isBraveEngineActive(): Boolean = braveReady && BraveAdBlockNative.isAvailable

    fun engineSummary(): String {
        return if (isBraveEngineActive()) {
            val ver = runCatching { BraveAdBlockNative.nativeVersion() }.getOrDefault("brave-adblock-rust")
            if (braveRuleCount > 0) "$ver ($braveRuleCount rules)" else ver
        } else {
            "Built-in host/path blocklist"
        }
    }

    private fun extractHostFast(lowerUrl: String): String? {
        val schemeEnd = lowerUrl.indexOf("://")
        val hostStart = if (schemeEnd >= 0) schemeEnd + 3 else 0
        if (hostStart >= lowerUrl.length) return null
        val end = lowerUrl.indexOfAny(charArrayOf('/', '?', '#', ':'), startIndex = hostStart)
        val rawHost = if (end == -1) lowerUrl.substring(hostStart) else lowerUrl.substring(hostStart, end)
        val atIdx = rawHost.lastIndexOf('@')
        val cleanHost = if (atIdx >= 0) rawHost.substring(atIdx + 1) else rawHost
        return cleanHost.takeIf { it.isNotEmpty() }
    }

    /**
     * Checks if a target hostname belongs to an ad network or tracker.
     */
    fun isAdHost(host: String): Boolean {
        if (host.isBlank()) return false
        val lowerHost = host.lowercase(Locale.ROOT)
        if (AD_HOST_EXACT.contains(lowerHost)) return true
        for (suffix in AD_DOMAIN_SUFFIXES) {
            if (lowerHost == suffix || lowerHost.endsWith(".$suffix")) {
                return true
            }
        }
        return false
    }

    /**
     * Infers the ABP / uBlock / Brave resource type string from an Android WebResourceRequest.
     */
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
     * (using full URL, Referer/page source URL, and inferred resource type) with fallback.
     */
    fun shouldBlockRequest(request: WebResourceRequest, pageUrl: String = ""): Boolean {
        val uri = request.url ?: return false
        val reqUrl = uri.toString()
        if (reqUrl.isBlank()) return false
        // Never block top-level user document navigation except known aggressive popup/ad hosts
        if (request.isForMainFrame) {
            return isAdHost(uri.host.orEmpty())
        }
        val referer = request.requestHeaders?.entries?.firstOrNull {
            it.key.equals("Referer", ignoreCase = true)
        }?.value?.takeIf { it.isNotBlank() } ?: pageUrl
        val requestType = inferRequestType(request)
        return isAdOrTracker(
            url = reqUrl,
            preParsedHost = uri.host,
            sourceUrl = referer,
            requestType = requestType
        )
    }

    /**
     * Evaluates whether a complete URL or network request is an ad, tracker, or telemetry endpoint.
     */
    fun isAdOrTracker(
        url: String,
        preParsedHost: String? = null,
        sourceUrl: String = "",
        requestType: String = "other"
    ): Boolean {
        if (url.isBlank()) return false

        // 1. Primary engine: Brave's native adblock-rust (EasyList + EasyPrivacy + Brave + uBO)
        if (braveReady) {
            val effectiveSource = sourceUrl.ifBlank { "https://example.invalid/" }
            val matched = runCatching {
                BraveAdBlockNative.nativeCheckNetworkRequest(url, effectiveSource, requestType)
            }.getOrDefault(false)
            if (matched) return true
        }

        val lowerUrl = url.lowercase(Locale.ROOT)

        // 2. Fast fallback path pattern check
        for (pattern in AD_PATH_PATTERNS) {
            if (lowerUrl.contains(pattern)) return true
        }

        // 3. Fast fallback hostname check without URI allocation overhead
        val host = preParsedHost?.takeIf { it.isNotBlank() } ?: extractHostFast(lowerUrl)
        if (!host.isNullOrBlank() && isAdHost(host)) {
            return true
        }

        return false
    }

    /**
     * Generates a safe JavaScript snippet that injects Brave's cosmetic ad-hiding CSS rules
     * for the given page URL into the active WebView document.
     * Returns null when Brave's engine is not active or no cosmetic selectors apply.
     */
    fun getCosmeticHideScript(pageUrl: String): String? {
        if (!braveReady || pageUrl.isBlank()) return null
        val css = runCatching {
            BraveAdBlockNative.nativeGetCosmeticHideCss(pageUrl)
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: return null

        val escapedCss = css
            .replace("\\", "\\\\")
            .replace("'", "\\'")
            .replace("</style", "<\\/style", ignoreCase = true)
        return "(function(){try{" +
            "var id='emre-brave-cosmetic';" +
            "var s=document.getElementById(id);" +
            "if(!s){s=document.createElement('style');s.id=id;(document.head||document.documentElement).appendChild(s);}" +
            "s.textContent='$escapedCss';" +
            "}catch(e){}})();"
    }

    /**
     * Returns a zero-length empty WebResourceResponse to cleanly short-circuit
     * ad and tracker requests in WebViews without raising network error dialogs.
     */
    fun createEmptyResponse(): WebResourceResponse {
        return WebResourceResponse(
            "text/plain",
            "UTF-8",
            ByteArrayInputStream(EMPTY_BYTES)
        )
    }
}
