package com.amresalehin.emregallery.browser.adblock

import android.content.Context
import android.net.Uri
import android.util.Log
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import com.amresalehin.emregallery.core.preferences.BraveFingerprintingMode
import com.amresalehin.emregallery.core.preferences.BraveHttpsUpgradeMode
import com.amresalehin.emregallery.core.preferences.BraveShieldsBlockingMode
import com.amresalehin.emregallery.core.preferences.BrowserSettingsSnapshot
import com.amresalehin.emregallery.core.preferences.DownloaderPreferencesManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.BufferedReader
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStreamReader
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.GZIPInputStream

data class BraveShieldsStats(
    val totalBlocked: Int = 0,
    val blockedByHost: Map<String, Int> = emptyMap(),
    val recentBlockedByHost: Map<String, List<String>> = emptyMap(),
    val ruleCount: Int = 0,
    val nativeEngineActive: Boolean = false
)

data class BraveFilterListDescriptor(
    val id: String,
    val title: String,
    val description: String
)

/**
 * High-performance Ad, Tracker & Shields Engine powered by Brave's native
 * adblock-rust engine (EasyList, EasyPrivacy, Brave Shields & uBlock Origin lists)
 * with instant FlatBuffer cache reload, per-site Shields Up/Down, Aggressive mode,
 * De-AMP, Query Filter tracking parameter stripping, HTTPS upgrades, anti-fingerprinting,
 * cookie-notice & social-tracker blocking, and live custom ABP/uBO rule compilation.
 */
object AdBlockEngine {
    private const val TAG = "AdBlockEngine"
    private const val BUNDLED_LISTS_ASSET = "adblock/brave_default_lists.txt.gz"
    private const val CACHE_FILE_PREFIX = "brave_adblock_engine_"
    private const val CACHE_FILE_SUFFIX = ".dat"
    private const val MAX_RECENT_URLS_PER_HOST = 500

    val AVAILABLE_FILTER_LISTS = listOf(
        BraveFilterListDescriptor(
            id = "easylist",
            title = "EasyList",
            description = "Primary filter list blocking display ads, banners, and pop-ups"
        ),
        BraveFilterListDescriptor(
            id = "easyprivacy",
            title = "EasyPrivacy",
            description = "Blocks web analytics, telemetry beacons, and cross-site trackers"
        ),
        BraveFilterListDescriptor(
            id = "brave_specific",
            title = "Emre Shields & Unbreak",
            description = "Emre mobile rules and anti-breakage exceptions"
        ),
        BraveFilterListDescriptor(
            id = "ublock_filters",
            title = "uBlock Origin Filters",
            description = "uBlock ads, privacy, badware, and quick-fix rules"
        ),
        BraveFilterListDescriptor(
            id = "cookie_notices",
            title = "EasyList Cookie Notices",
            description = "Blocks CMP scripts and hides intrusive GDPR/cookie consent banners"
        ),
        BraveFilterListDescriptor(
            id = "social_trackers",
            title = "Fanboy's Social & Login Widgets",
            description = "Blocks embedded social trackers, pixels, and third-party login pop-ups"
        ),
        BraveFilterListDescriptor(
            id = "annoyances",
            title = "Fanboy's Mobile Notifications",
            description = "Hides newsletter overlays, app-install banners, and chat widgets"
        )
    )

    @Volatile
    private var initAttempted = false

    @Volatile
    private var braveReady = false

    @Volatile
    private var braveRuleCount = 0

    @Volatile
    private var activeConfig: BrowserSettingsSnapshot = BrowserSettingsSnapshot()

    private val PRIMARY_LIST_ASSETS = linkedMapOf(
        "easylist" to "adblock/easylist.txt.gz",
        "easyprivacy" to "adblock/easyprivacy.txt.gz",
        "brave_specific" to "adblock/brave_specific.txt.gz",
        "ublock_filters" to "adblock/ublock_filters.txt.gz"
    )
    private const val STATS_PUBLISH_MIN_INTERVAL_MS = 250L

    private val initLock = Any()
    private val totalBlockedCounter = AtomicInteger(0)
    private val blockedCountMap = ConcurrentHashMap<String, Int>()
    private val recentBlockedMap = ConcurrentHashMap<String, List<String>>()
    private val httpsFallbackHosts = ConcurrentHashMap.newKeySet<String>()
    private val lastStatsPublishMs = AtomicLong(0L)
    private val statsPublishScheduled = AtomicBoolean(false)
    private val statsScheduler = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "AdBlockStatsPublisher").apply { isDaemon = true }
    }

    private val _stats = MutableStateFlow(BraveShieldsStats())
    val stats: StateFlow<BraveShieldsStats> = _stats.asStateFlow()

    fun recordHttpsUpgradeFallback(urlOrHost: String) {
        val host = normalizeHost(urlOrHost)
        if (host.isNotBlank()) httpsFallbackHosts.add(host)
    }

    fun isHttpsFallbackHost(urlOrHost: String): Boolean {
        val host = normalizeHost(urlOrHost)
        return host.isNotBlank() && httpsFallbackHosts.contains(host)
    }

    fun clearHttpsFallbackHosts() {
        httpsFallbackHosts.clear()
    }

    fun updateConfig(settings: BrowserSettingsSnapshot) {
        activeConfig = settings
    }

    fun normalizeHost(urlOrHost: String?): String {
        if (urlOrHost.isNullOrBlank()) return ""
        val trimmed = urlOrHost.trim()
        val host = if (trimmed.contains("://")) {
            extractHostFast(trimmed.lowercase(Locale.ROOT)).orEmpty()
        } else {
            trimmed.lowercase(Locale.ROOT)
                .substringBefore('/')
                .substringBefore('?')
                .substringBefore('#')
                .substringBefore(':')
        }
        return host.removePrefix("www.").trim('.')
    }

    fun isShieldsEnabledForUrl(pageUrl: String?): Boolean {
        val cfg = activeConfig
        if (cfg.shieldsBlockingMode == BraveShieldsBlockingMode.DISABLED || !cfg.adBlockingEnabled) {
            return false
        }
        val host = normalizeHost(pageUrl)
        if (host.isBlank()) return true
        return !cfg.disabledShieldsHosts.contains(host)
    }

    fun getBlockedCountForUrl(pageUrl: String?): Int {
        val host = normalizeHost(pageUrl)
        if (host.isBlank()) return 0
        return blockedCountMap[host] ?: 0
    }

    fun getRecentBlockedForUrl(pageUrl: String?): List<String> {
        val host = normalizeHost(pageUrl)
        if (host.isBlank()) return emptyList()
        return recentBlockedMap[host].orEmpty()
    }

    fun clearSessionStatsForHost(pageUrl: String?) {
        val host = normalizeHost(pageUrl)
        if (host.isBlank()) return
        blockedCountMap.remove(host)
        recentBlockedMap.remove(host)
        publishStats()
    }

    fun clearAllSessionStats() {
        totalBlockedCounter.set(0)
        blockedCountMap.clear()
        recentBlockedMap.clear()
        publishStats()
    }

    private fun recordBlocked(pageUrl: String, blockedUrl: String) {
        totalBlockedCounter.incrementAndGet()
        val host = normalizeHost(pageUrl).ifBlank { normalizeHost(blockedUrl) }
        if (host.isNotBlank()) {
            blockedCountMap.compute(host) { _, prev -> (prev ?: 0) + 1 }
            recentBlockedMap.compute(host) { _, prev ->
                val list = prev.orEmpty()
                if (list.firstOrNull() == blockedUrl) list
                else (listOf(blockedUrl) + list).take(MAX_RECENT_URLS_PER_HOST)
            }
        }
        scheduleStatsPublish()
    }

    private fun scheduleStatsPublish() {
        val now = (System.nanoTime() / 1_000_000L)
        val prev = lastStatsPublishMs.get()
        if (now - prev >= STATS_PUBLISH_MIN_INTERVAL_MS && lastStatsPublishMs.compareAndSet(prev, now)) {
            publishStats()
        } else if (statsPublishScheduled.compareAndSet(false, true)) {
            statsScheduler.schedule({
                statsPublishScheduled.set(false)
                lastStatsPublishMs.set((System.nanoTime() / 1_000_000L))
                publishStats()
            }, STATS_PUBLISH_MIN_INTERVAL_MS, TimeUnit.MILLISECONDS)
        }
    }

    private fun publishStats() {
        _stats.value = BraveShieldsStats(
            totalBlocked = totalBlockedCounter.get(),
            blockedByHost = blockedCountMap.toMap(),
            recentBlockedByHost = recentBlockedMap.toMap(),
            ruleCount = braveRuleCount,
            nativeEngineActive = isBraveEngineActive()
        )
    }

    // Curated high-impact ad and tracking hostnames (fast fallback while native engine warms up
    // or in JVM unit tests without libemre_adblock.so)
    private val AD_HOST_EXACT = setOf(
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

    private val AD_PATH_PATTERNS = listOf(
        "/pagead/",
        "/adserver/",
        "/ad_banner",
        "/banner-ad",
        "/popunder",
        "/popup-ad",
        "/track/pixel",
        "/telemetry/pixel",
        "/beacon/event"
    )

    // CMP cookie consent notice providers blocked when blockCookieConsentNotices is enabled
    private val COOKIE_CONSENT_HOSTS = listOf(
        "cdn.cookielaw.org",
        "geolocation.onetrust.com",
        "consent.cookiebot.com",
        "consentcdn.cookiebot.com",
        "quantcast.mgr.consensu.org",
        "cmp.quantcast.com",
        "consent.trustarc.com",
        "sdk.privacy-center.org",
        "cdn.privacy-mgmt.com",
        "cmp.osano.com",
        "cdn.iubenda.com",
        "app.usercentrics.eu",
        "cdn-cookieyes.com"
    )

    // Embedded social trackers & third-party login popups blocked when blockSocialTrackers is enabled
    private val SOCIAL_TRACKER_PATTERNS = listOf(
        "facebook.com/tr",
        "connect.facebook.net/en_us/fbevents.js",
        "connect.facebook.net/signals/",
        "platform.twitter.com/widgets.js",
        "analytics.twitter.com",
        "ads-twitter.com",
        "snap.licdn.com/li.lms-analytics/",
        "px.ads.linkedin.com",
        "analytics.tiktok.com",
        "ads.tiktok.com",
        "tr.snapchat.com",
        "sc-static.net/scevent.min.js",
        "accounts.google.com/gsi/client",
        "accounts.google.com/gsi/iframe"
    )

    // Aggressive mode first-party tracker subdomain prefixes
    private val AGGRESSIVE_TRACKER_PREFIXES = listOf(
        "ads.", "ad.", "adserver.", "adservice.", "track.", "tracker.",
        "tracking.", "metrics.", "telemetry.", "pixel.", "beacon.",
        "analytics.", "collect.", "events."
    )

    // Brave Query Filter: tracking query parameters stripped on navigation
    private val TRACKING_QUERY_PARAMS = setOf(
        "utm_source", "utm_medium", "utm_campaign", "utm_term", "utm_content",
        "utm_id", "utm_cid", "utm_reader", "utm_name", "utm_pubreferrer",
        "fbclid", "gclid", "dclid", "gbraid", "wbraid", "yclid", "msclkid",
        "twclid", "ttclid", "li_fat_id", "igshid", "igsh", "si",
        "mc_cid", "mc_eid", "mkt_tok", "_hsenc", "_hsmi", "hsctatracking",
        "vero_id", "vero_conv", "oly_enc_id", "oly_anon_id", "s_cid",
        "ref_src", "ref_url", "spm", "wickedid", "rb_clickid", "ef_id"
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
            val appContext = context.applicationContext
            val syncPrefs = appContext.getSharedPreferences(
                DownloaderPreferencesManager.SYNC_PREFS_NAME,
                Context.MODE_PRIVATE
            )
            val savedCustomRules = syncPrefs.getString("brave_custom_filters", "").orEmpty()
            val savedLists = syncPrefs.getStringSet(
                "brave_filter_lists",
                DownloaderPreferencesManager.DEFAULT_BRAVE_FILTER_LISTS
            ) ?: DownloaderPreferencesManager.DEFAULT_BRAVE_FILTER_LISTS
            loadOrCompileLocked(
                appContext = appContext,
                enabledLists = savedLists,
                customRules = savedCustomRules,
                forceRebuild = false
            )
        }
    }

    /**
     * Recompiles Brave's native adblock-rust engine with updated filter list toggles and
     * user-defined custom ABP/uBO rules, persisting the new FlatBuffer snapshot.
     * Call from a background IO dispatcher.
     */
    fun rebuildEngine(
        context: Context,
        enabledLists: Set<String>,
        customRules: String
    ): Int {
        synchronized(initLock) {
            initAttempted = true
            return loadOrCompileLocked(
                appContext = context.applicationContext,
                enabledLists = enabledLists,
                customRules = customRules,
                forceRebuild = true
            )
        }
    }

    private fun loadOrCompileLocked(
        appContext: Context,
        enabledLists: Set<String>,
        customRules: String,
        forceRebuild: Boolean
    ): Int {
        if (!BraveAdBlockNative.ensureLoaded()) {
            publishStats()
            return 0
        }

        val nativeVer = runCatching { BraveAdBlockNative.nativeVersion() }
            .getOrDefault("brave-adblock")
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
        val configHash = (enabledLists.sorted().joinToString(",") + "|" + customRules.trim())
            .hashCode().toUInt().toString(16)
        val cacheFile = File(appContext.cacheDir, "${CACHE_FILE_PREFIX}${nativeVer}_${configHash}$CACHE_FILE_SUFFIX")
        val metaFile = File(appContext.cacheDir, "${cacheFile.name}.meta")

        // 1. Fast path: deserialize previously compiled FlatBuffer snapshot (~10 ms)
        if (!forceRebuild && cacheFile.isFile && cacheFile.length() > 64L) {
            val loaded = runCatching {
                val bytes = cacheFile.readBytes()
                BraveAdBlockNative.nativeInitFromSerialized(bytes)
            }.getOrDefault(false)
            if (loaded) {
                val restoredCount = runCatching {
                    metaFile.takeIf { it.isFile }?.readText()?.trim()?.toIntOrNull()
                }.getOrNull() ?: 0
                if (restoredCount > 0) braveRuleCount = restoredCount
                braveReady = true
                publishStats()
                Log.i(TAG, "Loaded Brave adblock-rust engine from cache (${cacheFile.length()} bytes, $braveRuleCount rules)")
                return braveRuleCount
            } else {
                runCatching { cacheFile.delete() }
                runCatching { metaFile.delete() }
            }
        }

        // 2. Cold / rebuild path: decompress only the enabled per-list filter assets (with fallback to combined bundle)
        val requestedPrimary = PRIMARY_LIST_ASSETS.filterKeys { it in enabledLists }
        val baseListsText = if (requestedPrimary.isNotEmpty()) {
            val perListBuilder = StringBuilder()
            var loadedAnyPerList = false
            for ((_, assetPath) in requestedPrimary) {
                val text = runCatching {
                    appContext.assets.open(assetPath).use { raw ->
                        GZIPInputStream(raw).use { gz ->
                            BufferedReader(InputStreamReader(gz, Charsets.UTF_8)).readText()
                        }
                    }
                }.getOrNull()
                if (!text.isNullOrBlank()) {
                    perListBuilder.append(text).append('\n')
                    loadedAnyPerList = true
                }
            }
            if (loadedAnyPerList) {
                perListBuilder.toString()
            } else {
                runCatching {
                    appContext.assets.open(BUNDLED_LISTS_ASSET).use { raw ->
                        GZIPInputStream(raw).use { gz ->
                            BufferedReader(InputStreamReader(gz, Charsets.UTF_8)).readText()
                        }
                    }
                }.getOrNull().orEmpty()
            }
        } else {
            ""
        }

        val combinedBuilder = StringBuilder(baseListsText.length + customRules.length + 2048)
        if (baseListsText.isNotBlank()) {
            combinedBuilder.append(baseListsText).append('\n')
        }
        if ("cookie_notices" in enabledLists) {
            combinedBuilder.append(BUILTIN_COOKIE_NOTICE_RULES).append('\n')
        }
        if ("social_trackers" in enabledLists) {
            combinedBuilder.append(BUILTIN_SOCIAL_TRACKER_RULES).append('\n')
        }
        if ("annoyances" in enabledLists) {
            combinedBuilder.append(BUILTIN_ANNOYANCE_RULES).append('\n')
        }
        if (customRules.isNotBlank()) {
            combinedBuilder.append("! User custom filters\n")
            combinedBuilder.append(customRules.trim()).append('\n')
        }

        val finalRulesText = combinedBuilder.toString()
        if (finalRulesText.isBlank()) {
            braveRuleCount = 0
            braveReady = false
            publishStats()
            return 0
        }

        val parsedRules = runCatching {
            BraveAdBlockNative.nativeInitFromFilterLists(finalRulesText)
        }.getOrDefault(-1)

        if (parsedRules > 0) {
            braveRuleCount = parsedRules
            braveReady = true
            publishStats()
            Log.i(TAG, "Initialized Brave adblock-rust engine with $parsedRules filter rules")

            // Clean old cache snapshots and persist new FlatBuffer snapshot
            runCatching {
                appContext.cacheDir.listFiles()?.forEach { f ->
                    if (f.name.startsWith(CACHE_FILE_PREFIX) && f.name != cacheFile.name) {
                        f.delete()
                    }
                }
                val serialized = BraveAdBlockNative.nativeSerialize()
                if (serialized != null && serialized.isNotEmpty()) {
                    val tmp = File(appContext.cacheDir, "${cacheFile.name}.tmp")
                    tmp.writeBytes(serialized)
                    if (!tmp.renameTo(cacheFile)) {
                        cacheFile.writeBytes(serialized)
                        tmp.delete()
                    }
                    runCatching { metaFile.writeText(parsedRules.toString()) }
                }
            }
            return parsedRules
        } else {
            Log.w(TAG, "Failed to initialize Brave adblock-rust engine (code=$parsedRules)")
            publishStats()
            return 0
        }
    }

    fun isBraveEngineActive(): Boolean = braveReady && BraveAdBlockNative.isAvailable

    fun getCompiledRuleCount(): Int = braveRuleCount

    fun engineSummary(): String {
        return if (isBraveEngineActive()) {
            if (braveRuleCount > 0) "Emre adblock engine ($braveRuleCount rules)" else "Emre adblock engine"
        } else {
            "Emre built-in blocklist"
        }
    }

    /**
     * Applies Brave's navigation protections to a URL before loading:
     * 1. De-AMP (unwraps Google AMP / ampproject URLs to canonical publisher URLs)
     * 2. Query Filter (strips known tracking query parameters like utm_*, fbclid, gclid)
     * 3. HTTPS Upgrade (upgrades http:// to https:// unless localhost/LAN or disabled)
     */
    fun cleanNavigationUrl(rawUrl: String, settings: BrowserSettingsSnapshot = activeConfig): String {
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
        if (settings.httpsUpgradeMode == BraveHttpsUpgradeMode.STRICT ||
            (settings.httpsUpgradeMode == BraveHttpsUpgradeMode.STANDARD && !isHttpsFallbackHost(url))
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
            k in TRACKING_QUERY_PARAMS || k.startsWith("utm_")
        }
        if (!hasTracker) return url

        val builder = parsed.buildUpon().clearQuery()
        for (name in paramNames) {
            val lower = name.lowercase(Locale.ROOT)
            if (lower in TRACKING_QUERY_PARAMS || lower.startsWith("utm_")) continue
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
        if (!isShieldsEnabledForUrl(effectivePageUrl)) {
            return false
        }

        // Never block top-level user document navigation except known aggressive popup/ad hosts
        if (request.isForMainFrame) {
            val blocked = isAdHost(uri.host.orEmpty())
            if (blocked) recordBlocked(effectivePageUrl, reqUrl)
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
            recordBlocked(effectivePageUrl, reqUrl)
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
        val cfg = activeConfig
        if (cfg.shieldsBlockingMode == BraveShieldsBlockingMode.DISABLED || !cfg.adBlockingEnabled) {
            return false
        }
        if (sourceUrl.isNotBlank() && !isShieldsEnabledForUrl(sourceUrl)) {
            return false
        }

        val lowerUrl = url.lowercase(Locale.ROOT)
        val host = preParsedHost?.takeIf { it.isNotBlank() }?.lowercase(Locale.ROOT)
            ?: extractHostFast(lowerUrl).orEmpty()

        // 1. Cookie consent notice CMP blocking
        if (cfg.blockCookieConsentNotices && host.isNotBlank()) {
            for (cmpHost in COOKIE_CONSENT_HOSTS) {
                if (host == cmpHost || host.endsWith(".$cmpHost")) return true
            }
        }

        // 2. Social media trackers & third-party login pop-ups
        if (cfg.blockSocialTrackers) {
            for (pattern in SOCIAL_TRACKER_PATTERNS) {
                if (lowerUrl.contains(pattern)) return true
            }
        }

        // 3. Aggressive mode: block first-party & third-party tracker/ad subdomains
        if (cfg.shieldsBlockingMode == BraveShieldsBlockingMode.AGGRESSIVE && host.isNotBlank()) {
            for (prefix in AGGRESSIVE_TRACKER_PREFIXES) {
                if (host.startsWith(prefix)) return true
            }
        }

        // 4. Primary engine: Brave's native adblock-rust (EasyList + EasyPrivacy + Brave + uBO + custom rules)
        if (braveReady) {
            val effectiveSource = sourceUrl.ifBlank { "https://example.invalid/" }
            val matched = runCatching {
                BraveAdBlockNative.nativeCheckNetworkRequest(url, effectiveSource, requestType, method)
            }.getOrDefault(false)
            if (matched) return true
        }

        // 5. Fast fallback path pattern check
        for (pattern in AD_PATH_PATTERNS) {
            if (lowerUrl.contains(pattern)) return true
        }

        // 6. Fast fallback hostname check
        if (host.isNotBlank() && isAdHost(host)) {
            return true
        }

        return false
    }

    /**
     * Generates a safe JavaScript snippet that injects Brave's cosmetic ad-hiding CSS rules
     * (plus cookie consent banner hiding when enabled) for the given page URL.
     */
    fun getCosmeticHideScript(pageUrl: String): String? {
        val cfg = activeConfig
        if (!isShieldsEnabledForUrl(pageUrl) || !cfg.cosmeticFilteringEnabled || pageUrl.isBlank()) {
            return null
        }

        val cssParts = mutableListOf<String>()
        if (braveReady) {
            val nativeCss = runCatching {
                BraveAdBlockNative.nativeGetCosmeticHideCss(pageUrl)
            }.getOrNull()?.takeIf { it.isNotBlank() }
            if (nativeCss != null) cssParts.add(nativeCss)
        }
        if (cfg.blockCookieConsentNotices) {
            cssParts.add(COOKIE_CONSENT_COSMETIC_CSS)
        }
        if (cfg.blockSwitchToAppNotices) {
            cssParts.add(SWITCH_TO_APP_COSMETIC_CSS)
        }
        if (cssParts.isEmpty()) return null

        val combinedCss = cssParts.joinToString("\n")
        val escapedCss = combinedCss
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

    fun getCosmeticScriptlet(pageUrl: String): String? {
        val cfg = activeConfig
        if (!braveReady || !isShieldsEnabledForUrl(pageUrl) || !cfg.cosmeticFilteringEnabled || pageUrl.isBlank()) {
            return null
        }
        return runCatching {
            BraveAdBlockNative.nativeGetCosmeticScriptlet(pageUrl)
        }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    /**
     * Brave Shields anti-fingerprinting + Do Not Track / Global Privacy Control script.
     */
    fun getFingerprintingProtectionScript(
        mode: BraveFingerprintingMode,
        sendDoNotTrack: Boolean,
        blockWebRtcLeaks: Boolean = false
    ): String? {
        if (mode == BraveFingerprintingMode.DISABLED && !sendDoNotTrack && !blockWebRtcLeaks) return null
        val sb = StringBuilder("(function(){try{")
        if (blockWebRtcLeaks) {
            sb.append(
                "try{Object.defineProperty(window,'RTCPeerConnection',{get:function(){return undefined;},configurable:true});" +
                "Object.defineProperty(window,'webkitRTCPeerConnection',{get:function(){return undefined;},configurable:true});}catch(e){}"
            )
        }
        if (sendDoNotTrack) {
            sb.append(
                "Object.defineProperty(navigator,'doNotTrack',{get:function(){return '1';},configurable:true});" +
                "Object.defineProperty(navigator,'globalPrivacyControl',{get:function(){return true;},configurable:true});"
            )
        }
        if (mode != BraveFingerprintingMode.DISABLED) {
            val strict = mode == BraveFingerprintingMode.STRICT
            sb.append(
                "if(window.__emreBraveFpApplied)return;window.__emreBraveFpApplied=true;" +
                "var seed=(Math.floor(Math.random()*97)+3);" +
                "try{Object.defineProperty(navigator,'hardwareConcurrency',{get:function(){return " + (if (strict) "2" else "4") + ";},configurable:true});}catch(e){}" +
                "try{Object.defineProperty(navigator,'deviceMemory',{get:function(){return " + (if (strict) "2" else "4") + ";},configurable:true});}catch(e){}" +
                "try{if(navigator.getBattery){navigator.getBattery=function(){return Promise.reject(new Error('Blocked by Emre Shields'));};}}catch(e){}" +
                "try{var origToDataURL=HTMLCanvasElement.prototype.toDataURL;" +
                "HTMLCanvasElement.prototype.toDataURL=function(){try{var ctx=this.getContext('2d');if(ctx&&this.width>0&&this.height>0){var d=ctx.getImageData(0,0,1,1);d.data[0]=(d.data[0]+(seed%3))&255;ctx.putImageData(d,0,0);}}catch(e){}return origToDataURL.apply(this,arguments);};}catch(e){}" +
                "try{var origGetParam=WebGLRenderingContext.prototype.getParameter;" +
                "WebGLRenderingContext.prototype.getParameter=function(p){if(p===37445)return 'Generic Renderer';if(p===37446)return 'Generic GPU';return origGetParam.apply(this,arguments);};}catch(e){}"
            )
            if (strict) {
                sb.append(
                    "try{Object.defineProperty(navigator,'plugins',{get:function(){return [];},configurable:true});}catch(e){}" +
                    "try{Object.defineProperty(navigator,'languages',{get:function(){return ['en-US','en'];},configurable:true});}catch(e){}"
                )
            }
        }
        sb.append("}catch(e){}})();")
        return sb.toString()
    }

    /**
     * Brave Media "Hide YouTube distractions" cosmetic script.
     */
    fun getYouTubeDistractionsScript(pageUrl: String): String? {
        val host = normalizeHost(pageUrl)
        if (!host.endsWith("youtube.com") && host != "youtu.be") return null
        val css = "ytm-reel-shelf-renderer,ytd-reel-shelf-renderer,ytm-pivot-bar-item-renderer:has(.pivot-shorts)," +
            "#related,#comments,ytm-comment-section-renderer,.ytp-ce-element,.ytp-endscreen-content," +
            "ytm-promoted-sparkles-web-renderer,ytd-merch-shelf-renderer{display:none!important;}"
        val escaped = css.replace("'", "\\'")
        return "(function(){try{var id='emre-brave-yt-clean';var s=document.getElementById(id);" +
            "if(!s){s=document.createElement('style');s.id=id;(document.head||document.documentElement).appendChild(s);}" +
            "s.textContent='$escaped';}catch(e){}})();"
    }

    /**
     * Brave Accessibility "Force enable zoom" viewport override script.
     */
    /**
     * Brave Site Settings "Mute sites by default" script.
     */
    fun getMuteMediaScript(): String =
        "(function(){try{" +
            "var muteAll=function(){document.querySelectorAll('video,audio').forEach(function(el){el.muted=true;});};" +
            "muteAll();" +
            "if(!window.__emreBraveMuteObs){window.__emreBraveMuteObs=new MutationObserver(muteAll);" +
            "window.__emreBraveMuteObs.observe(document.documentElement,{childList:true,subtree:true});}" +
            "}catch(e){}})();"

    fun getForceZoomScript(): String =
        "(function(){try{var ms=document.querySelectorAll('meta[name=viewport],meta[name=VIEWPORT]');" +
            "var m=ms.length?ms[ms.length-1]:null;" +
            "for(var i=0;i<ms.length-1;i++){if(ms[i].parentNode)ms[i].parentNode.removeChild(ms[i]);}" +
            "if(!m){m=document.createElement('meta');m.name='viewport';(document.head||document.documentElement).appendChild(m);}" +
            "m.content='width=device-width,initial-scale=1.0,maximum-scale=5.0,user-scalable=yes';" +
            "if(document.documentElement)document.documentElement.style.touchAction='auto';" +
            "if(document.body)document.body.style.touchAction='auto';" +
            "}catch(e){}})();"

    /**
     * Brave Accessibility "Simplified view / Reader mode" toggle script.
     */
    fun getReaderModeScript(): String =
        "(function(){try{" +
            "var existing=document.getElementById('emre-brave-reader');" +
            "if(existing){existing.remove();document.body.style.overflow='';return;}" +
            "var title=document.title||'Article';" +
            "var root=document.querySelector('article,main,[role=main],.post-content,.article-content')||document.body;" +
            "var paras=Array.from(root.querySelectorAll('h1,h2,h3,p,li,blockquote')).map(function(el){" +
            "var t=(el.innerText||'').trim();if(t.length<18&&el.tagName==='P')return '';" +
            "var tag=el.tagName.toLowerCase();return '<'+tag+'>'+t.replace(/</g,'&lt;').replace(/>/g,'&gt;')+'</'+tag+'>';" +
            "}).filter(Boolean).join('');" +
            "if(!paras){paras='<p>'+(document.body.innerText||'').slice(0,12000).replace(/</g,'&lt;')+'</p>';}" +
            "var dark=window.matchMedia&&window.matchMedia('(prefers-color-scheme: dark)').matches;" +
            "var bg=dark?'#101010':'#FFFFFF';var fg=dark?'#F0F0F0':'#101010';" +
            "var ov=document.createElement('div');ov.id='emre-brave-reader';" +
            "ov.style.cssText='position:fixed;inset:0;z-index:2147483647;overflow-y:auto;background:'+bg+';color:'+fg+';padding:24px 20px 64px;font-family:Georgia,serif;line-height:1.7;font-size:18px;';" +
            "ov.innerHTML='<div style=\"max-width:680px;margin:0 auto;\">'+" +
            "'<div style=\"display:flex;justify-content:space-between;align-items:center;margin-bottom:20px;font-family:sans-serif;\">'+" +
            "'<span style=\"font-size:12px;opacity:0.7;letter-spacing:0.08em;text-transform:uppercase;\">Simplified View</span>'+" +
            "'<button id=\"emre-reader-close\" style=\"border:1px solid currentColor;background:transparent;color:inherit;padding:6px 14px;border-radius:999px;font-size:13px;\">Exit</button></div>'+" +
            "'<h1 style=\"font-size:26px;line-height:1.3;margin-bottom:18px;\">'+title.replace(/</g,'&lt;')+'</h1>'+paras+'</div>';" +
            "document.body.appendChild(ov);document.body.style.overflow='hidden';" +
            "document.getElementById('emre-reader-close').onclick=function(){ov.remove();document.body.style.overflow='';};" +
            "}catch(e){}})();"

    /**
     * Creates an empty HTTP 200 WebResourceResponse to cleanly neutralize blocked ad/tracker requests.
     */
    fun createEmptyResponse(): WebResourceResponse {
        return WebResourceResponse("text/plain", "UTF-8", ByteArrayInputStream(EMPTY_BYTES))
    }

    private const val SWITCH_TO_APP_COSMETIC_CSS =
        ".smartbanner,.smart-app-banner,[id*='app-banner'],[class*='app-banner']," +
        "[data-testid='open-in-app-banner'],shreddit-experience-tree,xpromo-app-selector," +
        ".OpenInAppButton,[class*='openInApp'],[class*='open-in-app']{display:none!important;}"

    private const val COOKIE_CONSENT_COSMETIC_CSS =
        "#onetrust-banner-sdk,#onetrust-consent-sdk,#CybotCookiebotDialog,.qc-cmp2-container," +
        "#truste-consent-track,.didomi-popup-container,[id*='cookie-banner'],[class*='cookie-banner']," +
        "[id*='cookie-consent'],[class*='cookie-consent'],[aria-label*='cookie' i][role='dialog']{display:none!important;}"

    private const val BUILTIN_COOKIE_NOTICE_RULES =
        "! Brave EasyList Cookie Notices\n" +
        "||cdn.cookielaw.org^\n" +
        "||consent.cookiebot.com^\n" +
        "||quantcast.mgr.consensu.org^\n" +
        "||consent.trustarc.com^\n" +
        "||sdk.privacy-center.org^\n" +
        "||cdn.privacy-mgmt.com^\n" +
        "||cmp.osano.com^\n" +
        "##.qc-cmp2-container\n" +
        "###onetrust-banner-sdk\n" +
        "###CybotCookiebotDialog\n"

    private const val BUILTIN_SOCIAL_TRACKER_RULES =
        "! Brave Fanboy Social & Login Widgets\n" +
        "||connect.facebook.net/en_US/fbevents.js^\n" +
        "||platform.twitter.com/widgets.js^\n" +
        "||snap.licdn.com/li.lms-analytics/^\n" +
        "||analytics.tiktok.com^\n" +
        "||accounts.google.com/gsi/client^\n"

    private const val BUILTIN_ANNOYANCE_RULES =
        "! Brave Fanboy Mobile Annoyances\n" +
        "##.smartbanner\n" +
        "##[id*='newsletter-popup']\n" +
        "##[class*='newsletter-modal']\n"
}
