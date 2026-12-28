package com.amresalehin.emregallery.core.preferences

import android.content.Context
import com.amresalehin.emregallery.core.media.BrowserSearchEngine

/**
 * Non-blocking synchronous SharedPreferences readers and subfolder resolution
 * for WorkManager workers, download engines, and WebView initialization.
 */
internal object DownloaderPreferencesSyncReader {

    fun isWifiOnlySync(context: Context): Boolean {
        return context.applicationContext
            .getSharedPreferences(DownloaderPreferencesKeys.SYNC_PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(DownloaderPreferencesKeys.PREF_WIFI_ONLY, false)
    }

    fun getVideoQualityCapSync(context: Context): DownloaderVideoQuality {
        val raw = context.applicationContext
            .getSharedPreferences(DownloaderPreferencesKeys.SYNC_PREFS_NAME, Context.MODE_PRIVATE)
            .getString(DownloaderPreferencesKeys.PREF_VIDEO_QUALITY, "BEST")
        return DownloaderVideoQuality.fromId(raw)
    }

    fun isAudioOnlySync(context: Context): Boolean {
        return context.applicationContext
            .getSharedPreferences(DownloaderPreferencesKeys.SYNC_PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(DownloaderPreferencesKeys.PREF_AUDIO_ONLY, false)
    }

    fun getSubfolderModeSync(context: Context): DownloaderSubfolderMode {
        val raw = context.applicationContext
            .getSharedPreferences(DownloaderPreferencesKeys.SYNC_PREFS_NAME, Context.MODE_PRIVATE)
            .getString(DownloaderPreferencesKeys.PREF_SUBFOLDER_MODE, "FLAT")
        return DownloaderSubfolderMode.fromId(raw)
    }

    fun getSearchEngineSync(context: Context): BrowserSearchEngine {
        val raw = context.applicationContext
            .getSharedPreferences(DownloaderPreferencesKeys.SYNC_PREFS_NAME, Context.MODE_PRIVATE)
            .getString(DownloaderPreferencesKeys.PREF_SEARCH_ENGINE, BrowserSearchEngine.DUCKDUCKGO.name)
        return BrowserSearchEngine.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }
            ?: BrowserSearchEngine.DUCKDUCKGO
    }

    fun getBrowserDesktopSiteByDefaultSync(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(DownloaderPreferencesKeys.SYNC_PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(DownloaderPreferencesKeys.PREF_BROWSER_DESKTOP_BY_DEFAULT, false)

    fun getBrowserHomepageUrlSync(context: Context): String =
        context.applicationContext.getSharedPreferences(DownloaderPreferencesKeys.SYNC_PREFS_NAME, Context.MODE_PRIVATE)
            .getString(DownloaderPreferencesKeys.PREF_BROWSER_HOMEPAGE_URL, "").orEmpty()

    fun resolveSubfolderName(
        context: Context,
        sourceDomain: String? = null,
        stackTitle: String? = null,
        explicitMode: DownloaderSubfolderMode? = null
    ): String? {
        return when (explicitMode ?: getSubfolderModeSync(context)) {
            DownloaderSubfolderMode.FLAT -> null
            DownloaderSubfolderMode.BY_DOMAIN -> {
                val clean = (sourceDomain ?: "")
                    .trim()
                    .removePrefix("www.")
                    .replace(Regex("[^a-zA-Z0-9._-]"), "_")
                    .trim('_', '.')
                    .take(48)
                clean.takeIf { it.isNotBlank() && it != "." && it != ".." }
            }
            DownloaderSubfolderMode.BY_STACK -> {
                val clean = (stackTitle ?: sourceDomain ?: "")
                    .trim()
                    .replace(Regex("[^a-zA-Z0-9 _-]"), "_")
                    .replace(Regex("\\s+"), " ")
                    .trim('_', ' ')
                    .take(48)
                clean.ifBlank { null }
            }
        }
    }
}
