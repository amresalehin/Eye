package com.amresalehin.emregallery.browser.adblock

import com.amresalehin.emregallery.core.preferences.BraveShieldsBlockingMode
import com.amresalehin.emregallery.core.preferences.BrowserSettingsSnapshot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/** Shared Shields runtime configuration, HTTPS fallback hosts, and throttled session stats. */
internal object AdBlockStatsTracker {

    private const val MAX_RECENT_URLS_PER_HOST = 500

    private const val STATS_PUBLISH_MIN_INTERVAL_MS = 250L

    @Volatile
    var braveReady = false

    @Volatile
    var braveRuleCount = 0

    @Volatile
    var activeConfig: BrowserSettingsSnapshot = BrowserSettingsSnapshot()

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
            AdBlockUrlSanitizer.extractHostFast(trimmed.lowercase(Locale.ROOT)).orEmpty()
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

    fun recordBlocked(pageUrl: String, blockedUrl: String) {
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

    fun publishStats() {
        _stats.value = BraveShieldsStats(
            totalBlocked = totalBlockedCounter.get(),
            blockedByHost = blockedCountMap.toMap(),
            recentBlockedByHost = recentBlockedMap.toMap(),
            ruleCount = braveRuleCount,
            nativeEngineActive = AdBlockNativeRuleLoader.isBraveEngineActive()
        )
    }
}
