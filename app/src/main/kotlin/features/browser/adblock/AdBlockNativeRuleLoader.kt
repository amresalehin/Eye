package com.amresalehin.emregallery.browser.adblock

import android.content.Context
import android.util.Log
import com.amresalehin.emregallery.core.preferences.DownloaderPreferencesManager
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.util.zip.GZIPInputStream

/** Native adblock-rust engine initialization, serialized cache loading, and filter-list compilation. */
internal object AdBlockNativeRuleLoader {

    private const val TAG = "AdBlockEngine"

    private const val BUNDLED_LISTS_ASSET = "adblock/brave_default_lists.txt.gz"

    private const val CACHE_FILE_PREFIX = "brave_adblock_engine_"

    private const val CACHE_FILE_SUFFIX = ".dat"

    @Volatile
    private var initAttempted = false

    private val initLock = Any()

    /**
     * Initializes Brave's native adblock-rust engine from the cached FlatBuffer snapshot
     * or compiles it from the bundled gzipped filter lists in APK assets.
     * Safe to call multiple times from background IO threads.
     */
    fun initialize(context: Context) {
        if (AdBlockStatsTracker.adBlockReady) return
        synchronized(initLock) {
            if (AdBlockStatsTracker.adBlockReady || initAttempted) return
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
        if (!AdBlockNative.ensureLoaded()) {
            AdBlockStatsTracker.publishStats()
            return 0
        }

        val nativeVer = runCatching { AdBlockNative.nativeVersion() }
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
                AdBlockNative.nativeInitFromSerialized(bytes)
            }.getOrDefault(false)
            if (loaded) {
                val restoredCount = runCatching {
                    metaFile.takeIf { it.isFile }?.readText()?.trim()?.toIntOrNull()
                }.getOrNull() ?: 0
                if (restoredCount > 0) AdBlockStatsTracker.adBlockRuleCount = restoredCount
                AdBlockStatsTracker.adBlockReady = true
                AdBlockStatsTracker.publishStats()
                Log.i(TAG, "Loaded Brave adblock-rust engine from cache (${cacheFile.length()} bytes, ${AdBlockStatsTracker.adBlockRuleCount} rules)")
                return AdBlockStatsTracker.adBlockRuleCount
            } else {
                runCatching { cacheFile.delete() }
                runCatching { metaFile.delete() }
            }
        }

        // 2. Cold / rebuild path: decompress only the enabled per-list filter assets (with fallback to combined bundle)
        val requestedPrimary = AdBlockRuleCatalog.PRIMARY_LIST_ASSETS.filterKeys { it in enabledLists }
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
            combinedBuilder.append(AdBlockRuleCatalog.BUILTIN_COOKIE_NOTICE_RULES).append('\n')
        }
        if ("social_trackers" in enabledLists) {
            combinedBuilder.append(AdBlockRuleCatalog.BUILTIN_SOCIAL_TRACKER_RULES).append('\n')
        }
        if ("annoyances" in enabledLists) {
            combinedBuilder.append(AdBlockRuleCatalog.BUILTIN_ANNOYANCE_RULES).append('\n')
        }
        if (customRules.isNotBlank()) {
            combinedBuilder.append("! User custom filters\n")
            combinedBuilder.append(customRules.trim()).append('\n')
        }

        val finalRulesText = combinedBuilder.toString()
        if (finalRulesText.isBlank()) {
            AdBlockStatsTracker.adBlockRuleCount = 0
            AdBlockStatsTracker.adBlockReady = false
            AdBlockStatsTracker.publishStats()
            return 0
        }

        val parsedRules = runCatching {
            AdBlockNative.nativeInitFromFilterLists(finalRulesText)
        }.getOrDefault(-1)

        if (parsedRules > 0) {
            AdBlockStatsTracker.adBlockRuleCount = parsedRules
            AdBlockStatsTracker.adBlockReady = true
            AdBlockStatsTracker.publishStats()
            Log.i(TAG, "Initialized Brave adblock-rust engine with $parsedRules filter rules")

            // Clean old cache snapshots and persist new FlatBuffer snapshot
            runCatching {
                appContext.cacheDir.listFiles()?.forEach { f ->
                    if (f.name.startsWith(CACHE_FILE_PREFIX) && f.name != cacheFile.name) {
                        f.delete()
                    }
                }
                val serialized = AdBlockNative.nativeSerialize()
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
            AdBlockStatsTracker.publishStats()
            return 0
        }
    }

    fun isAdBlockEngineActive(): Boolean = AdBlockStatsTracker.adBlockReady && AdBlockNative.isAvailable

    fun getCompiledRuleCount(): Int = AdBlockStatsTracker.adBlockRuleCount

    fun engineSummary(): String {
        return if (isAdBlockEngineActive()) {
            if (AdBlockStatsTracker.adBlockRuleCount > 0) "Emre adblock engine (${AdBlockStatsTracker.adBlockRuleCount} rules)" else "Emre adblock engine"
        } else {
            "Emre built-in blocklist"
        }
    }
}
