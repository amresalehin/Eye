package com.amresalehin.emregallery.browser.adblock

import android.content.Context
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import com.amresalehin.emregallery.core.preferences.ShieldsFingerprintingMode
import com.amresalehin.emregallery.core.preferences.BrowserSettingsSnapshot
import kotlinx.coroutines.flow.StateFlow

/**
 * High-performance Ad, Tracker & Shields Engine powered by Brave's native
 * adblock-rust engine (EasyList, EasyPrivacy, Brave Shields & uBlock Origin lists)
 * with instant FlatBuffer cache reload, per-site Shields Up/Down, Aggressive mode,
 * De-AMP, Query Filter tracking parameter stripping, HTTPS upgrades, anti-fingerprinting,
 * cookie-notice & social-tracker blocking, and live custom ABP/uBO rule compilation.
 */
object AdBlockEngine {
    val AVAILABLE_FILTER_LISTS: List<ShieldsFilterListDescriptor> = AdBlockRuleCatalog.AVAILABLE_FILTER_LISTS
    val stats: StateFlow<ShieldsStats> = AdBlockStatsTracker.stats

    // Configuration, host normalization & session stats

    fun recordHttpsUpgradeFallback(urlOrHost: String) = AdBlockStatsTracker.recordHttpsUpgradeFallback(urlOrHost = urlOrHost)

    fun isHttpsFallbackHost(urlOrHost: String): Boolean = AdBlockStatsTracker.isHttpsFallbackHost(urlOrHost = urlOrHost)

    fun clearHttpsFallbackHosts() = AdBlockStatsTracker.clearHttpsFallbackHosts()

    fun updateConfig(settings: BrowserSettingsSnapshot) = AdBlockStatsTracker.updateConfig(settings = settings)

    fun normalizeHost(urlOrHost: String?): String = AdBlockStatsTracker.normalizeHost(urlOrHost = urlOrHost)

    fun isShieldsEnabledForUrl(pageUrl: String?): Boolean = AdBlockStatsTracker.isShieldsEnabledForUrl(pageUrl = pageUrl)

    fun getBlockedCountForUrl(pageUrl: String?): Int = AdBlockStatsTracker.getBlockedCountForUrl(pageUrl = pageUrl)

    fun getRecentBlockedForUrl(pageUrl: String?): List<String> = AdBlockStatsTracker.getRecentBlockedForUrl(pageUrl = pageUrl)

    fun clearSessionStatsForHost(pageUrl: String?) = AdBlockStatsTracker.clearSessionStatsForHost(pageUrl = pageUrl)

    fun clearAllSessionStats() = AdBlockStatsTracker.clearAllSessionStats()


    // Native adblock-rust engine lifecycle

    fun initialize(context: Context) = AdBlockNativeRuleLoader.initialize(context = context)

    fun rebuildEngine(
        context: Context,
        enabledLists: Set<String>,
        customRules: String
    ): Int = AdBlockNativeRuleLoader.rebuildEngine(context = context, enabledLists = enabledLists, customRules = customRules)

    fun isAdBlockEngineActive(): Boolean = AdBlockNativeRuleLoader.isAdBlockEngineActive()

    fun getCompiledRuleCount(): Int = AdBlockNativeRuleLoader.getCompiledRuleCount()

    fun engineSummary(): String = AdBlockNativeRuleLoader.engineSummary()


    // Navigation URL sanitization

    fun cleanNavigationUrl(rawUrl: String, settings: BrowserSettingsSnapshot = AdBlockStatsTracker.activeConfig): String = AdBlockUrlSanitizer.cleanNavigationUrl(rawUrl = rawUrl, settings = settings)

    fun unwrapAmpUrl(url: String): String = AdBlockUrlSanitizer.unwrapAmpUrl(url = url)

    fun stripTrackingParameters(url: String): String = AdBlockUrlSanitizer.stripTrackingParameters(url = url)

    fun upgradeUrlToHttps(url: String): String = AdBlockUrlSanitizer.upgradeUrlToHttps(url = url)


    // Network request blocking

    fun isAdHost(host: String): Boolean = AdBlockRequestFilter.isAdHost(host = host)

    fun inferRequestType(request: WebResourceRequest): String = AdBlockRequestFilter.inferRequestType(request = request)

    fun shouldBlockRequest(request: WebResourceRequest, pageUrl: String = ""): Boolean = AdBlockRequestFilter.shouldBlockRequest(request = request, pageUrl = pageUrl)

    fun isAdOrTracker(
        url: String,
        preParsedHost: String? = null,
        sourceUrl: String = "",
        requestType: String = "other",
        method: String = "GET"
    ): Boolean = AdBlockRequestFilter.isAdOrTracker(url = url, preParsedHost = preParsedHost, sourceUrl = sourceUrl, requestType = requestType, method = method)

    fun createEmptyResponse(): WebResourceResponse = AdBlockRequestFilter.createEmptyResponse()


    // Cosmetic, privacy & reader-mode scripts

    fun getCosmeticHideScript(pageUrl: String): String? = AdBlockCosmeticScripts.getCosmeticHideScript(pageUrl = pageUrl)

    fun getCosmeticScriptlet(pageUrl: String): String? = AdBlockCosmeticScripts.getCosmeticScriptlet(pageUrl = pageUrl)

    fun getFingerprintingProtectionScript(
        mode: ShieldsFingerprintingMode,
        sendDoNotTrack: Boolean,
        blockWebRtcLeaks: Boolean = false
    ): String? = AdBlockCosmeticScripts.getFingerprintingProtectionScript(mode = mode, sendDoNotTrack = sendDoNotTrack, blockWebRtcLeaks = blockWebRtcLeaks)

    fun getYouTubeDistractionsScript(pageUrl: String): String? = AdBlockCosmeticScripts.getYouTubeDistractionsScript(pageUrl = pageUrl)

    fun getMuteMediaScript(): String = AdBlockCosmeticScripts.getMuteMediaScript()

    fun getForceZoomScript(): String = AdBlockCosmeticScripts.getForceZoomScript()

    fun getReaderModeScript(): String = AdBlockCosmeticScripts.getReaderModeScript()
}
