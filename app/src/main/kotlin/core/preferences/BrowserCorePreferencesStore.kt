package com.amresalehin.emregallery.core.preferences

import android.content.Context
import android.content.SharedPreferences
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * Reactive DataStore flows, one-time JavaScript default migration, and dual-write mutators
 * for core full-browser preferences (JS, images, cookies, history, zoom, homepage, appearance).
 */
internal class BrowserCorePreferencesStore(
    private val appContext: Context,
    private val syncPrefs: SharedPreferences
) {

    // Persistent full-browser preferences. Defaults preserve the current browser behavior.
    val browserJavaScriptEnabled: Flow<Boolean> = appContext.galleryDataStore.data.map { prefs ->
        resolveBrowserJavaScriptEnabled(
            migrationComplete = prefs[DownloaderPreferencesKeys.KEY_BROWSER_JAVASCRIPT_DEFAULT_MIGRATED] == true,
            dataStoreValue = prefs[DownloaderPreferencesKeys.KEY_BROWSER_JAVASCRIPT],
            legacyPreferenceValue = syncPrefs.getBoolean(DownloaderPreferencesKeys.PREF_BROWSER_JAVASCRIPT, true)
        )
    }.distinctUntilChanged()

    val browserAdBlockingEnabled: Flow<Boolean> = appContext.galleryDataStore.data.map { prefs ->
        prefs[DownloaderPreferencesKeys.KEY_BROWSER_AD_BLOCKING] ?: syncPrefs.getBoolean(DownloaderPreferencesKeys.PREF_BROWSER_AD_BLOCKING, true)
    }.distinctUntilChanged()

    val browserLoadImages: Flow<Boolean> = appContext.galleryDataStore.data.map { prefs ->
        prefs[DownloaderPreferencesKeys.KEY_BROWSER_LOAD_IMAGES] ?: syncPrefs.getBoolean(DownloaderPreferencesKeys.PREF_BROWSER_LOAD_IMAGES, true)
    }.distinctUntilChanged()

    val browserThirdPartyCookies: Flow<Boolean> = appContext.galleryDataStore.data.map { prefs ->
        prefs[DownloaderPreferencesKeys.KEY_BROWSER_THIRD_PARTY_COOKIES] ?: syncPrefs.getBoolean(DownloaderPreferencesKeys.PREF_BROWSER_THIRD_PARTY_COOKIES, false)
    }.distinctUntilChanged()

    val browserSaveHistory: Flow<Boolean> = appContext.galleryDataStore.data.map { prefs ->
        prefs[DownloaderPreferencesKeys.KEY_BROWSER_SAVE_HISTORY] ?: syncPrefs.getBoolean(DownloaderPreferencesKeys.PREF_BROWSER_SAVE_HISTORY, true)
    }.distinctUntilChanged()

    val browserDesktopSiteByDefault: Flow<Boolean> = appContext.galleryDataStore.data.map { prefs ->
        prefs[DownloaderPreferencesKeys.KEY_BROWSER_DESKTOP_BY_DEFAULT] ?: syncPrefs.getBoolean(DownloaderPreferencesKeys.PREF_BROWSER_DESKTOP_BY_DEFAULT, false)
    }.distinctUntilChanged()

    val browserTextZoom: Flow<Int> = appContext.galleryDataStore.data.map { prefs ->
        (prefs[DownloaderPreferencesKeys.KEY_BROWSER_TEXT_ZOOM] ?: syncPrefs.getInt(DownloaderPreferencesKeys.PREF_BROWSER_TEXT_ZOOM, 100)).coerceIn(50, 200)
    }.distinctUntilChanged()

    val browserSafeBrowsingEnabled: Flow<Boolean> = appContext.galleryDataStore.data.map { prefs ->
        prefs[DownloaderPreferencesKeys.KEY_BROWSER_SAFE_BROWSING] ?: syncPrefs.getBoolean(DownloaderPreferencesKeys.PREF_BROWSER_SAFE_BROWSING, true)
    }.distinctUntilChanged()

    val browserBlockPopups: Flow<Boolean> = appContext.galleryDataStore.data.map { prefs ->
        prefs[DownloaderPreferencesKeys.KEY_BROWSER_BLOCK_POPUPS] ?: syncPrefs.getBoolean(DownloaderPreferencesKeys.PREF_BROWSER_BLOCK_POPUPS, true)
    }.distinctUntilChanged()

    val browserBlockMixedContent: Flow<Boolean> = appContext.galleryDataStore.data.map { prefs ->
        prefs[DownloaderPreferencesKeys.KEY_BROWSER_BLOCK_MIXED_CONTENT] ?: syncPrefs.getBoolean(DownloaderPreferencesKeys.PREF_BROWSER_BLOCK_MIXED_CONTENT, true)
    }.distinctUntilChanged()

    val browserAllowAutoplay: Flow<Boolean> = appContext.galleryDataStore.data.map { prefs ->
        prefs[DownloaderPreferencesKeys.KEY_BROWSER_ALLOW_AUTOPLAY] ?: syncPrefs.getBoolean(DownloaderPreferencesKeys.PREF_BROWSER_ALLOW_AUTOPLAY, true)
    }.distinctUntilChanged()

    val browserPinchZoomEnabled: Flow<Boolean> = appContext.galleryDataStore.data.map { prefs ->
        prefs[DownloaderPreferencesKeys.KEY_BROWSER_PINCH_ZOOM] ?: syncPrefs.getBoolean(DownloaderPreferencesKeys.PREF_BROWSER_PINCH_ZOOM, true)
    }.distinctUntilChanged()

    val browserHomepageUrl: Flow<String> = appContext.galleryDataStore.data.map { prefs ->
        prefs[DownloaderPreferencesKeys.KEY_BROWSER_HOMEPAGE_URL] ?: syncPrefs.getString(DownloaderPreferencesKeys.PREF_BROWSER_HOMEPAGE_URL, "").orEmpty()
    }.distinctUntilChanged()

    val browserShowShortcuts: Flow<Boolean> = appContext.galleryDataStore.data.map { prefs ->
        prefs[DownloaderPreferencesKeys.KEY_BROWSER_SHOW_SHORTCUTS] ?: syncPrefs.getBoolean(DownloaderPreferencesKeys.PREF_BROWSER_SHOW_SHORTCUTS, true)
    }.distinctUntilChanged()

    val browserShowRecentlyVisited: Flow<Boolean> = appContext.galleryDataStore.data.map { prefs ->
        prefs[DownloaderPreferencesKeys.KEY_BROWSER_SHOW_RECENTLY_VISITED] ?: syncPrefs.getBoolean(DownloaderPreferencesKeys.PREF_BROWSER_SHOW_RECENTLY_VISITED, true)
    }.distinctUntilChanged()

    val browserDarkenWebsites: Flow<Boolean> = appContext.galleryDataStore.data.map { prefs ->
        prefs[DownloaderPreferencesKeys.KEY_BROWSER_DARKEN_WEBSITES] ?: syncPrefs.getBoolean(DownloaderPreferencesKeys.PREF_BROWSER_DARKEN_WEBSITES, false)
    }.distinctUntilChanged()

    suspend fun setBrowserJavaScriptEnabled(enabled: Boolean) {
        syncPrefs.edit().putBoolean(DownloaderPreferencesKeys.PREF_BROWSER_JAVASCRIPT, enabled).apply()
        appContext.galleryDataStore.edit { it[DownloaderPreferencesKeys.KEY_BROWSER_JAVASCRIPT] = enabled }
    }

    /**
     * Old builds could persist JavaScript as disabled. Restore the functional browser default
     * once on upgrade; after this migration the user's explicit JavaScript setting is honored.
     */
    suspend fun migrateBrowserJavaScriptDefaultOnce() {
        var migratedNow = false
        appContext.galleryDataStore.edit { prefs ->
            if (prefs[DownloaderPreferencesKeys.KEY_BROWSER_JAVASCRIPT_DEFAULT_MIGRATED] != true) {
                prefs[DownloaderPreferencesKeys.KEY_BROWSER_JAVASCRIPT] = true
                prefs[DownloaderPreferencesKeys.KEY_BROWSER_JAVASCRIPT_DEFAULT_MIGRATED] = true
                migratedNow = true
            }
        }
        if (migratedNow) {
            syncPrefs.edit().putBoolean(DownloaderPreferencesKeys.PREF_BROWSER_JAVASCRIPT, true).apply()
        }
    }

    suspend fun setBrowserAdBlockingEnabled(enabled: Boolean) {
        val mode = if (enabled) BraveShieldsBlockingMode.STANDARD else BraveShieldsBlockingMode.DISABLED
        syncPrefs.edit()
            .putBoolean(DownloaderPreferencesKeys.PREF_BROWSER_AD_BLOCKING, enabled)
            .putString(DownloaderPreferencesKeys.PREF_BRAVE_SHIELDS_MODE, mode.id)
            .apply()
        appContext.galleryDataStore.edit {
            it[DownloaderPreferencesKeys.KEY_BROWSER_AD_BLOCKING] = enabled
            it[DownloaderPreferencesKeys.KEY_BRAVE_SHIELDS_MODE] = mode.id
        }
    }

    suspend fun setBrowserLoadImages(enabled: Boolean) {
        syncPrefs.edit().putBoolean(DownloaderPreferencesKeys.PREF_BROWSER_LOAD_IMAGES, enabled).apply()
        appContext.galleryDataStore.edit { it[DownloaderPreferencesKeys.KEY_BROWSER_LOAD_IMAGES] = enabled }
    }

    suspend fun setBrowserThirdPartyCookies(enabled: Boolean) {
        val mode = if (enabled) BraveCookieBlockingMode.DISABLED else BraveCookieBlockingMode.CROSS_SITE
        syncPrefs.edit()
            .putBoolean(DownloaderPreferencesKeys.PREF_BROWSER_THIRD_PARTY_COOKIES, enabled)
            .putString(DownloaderPreferencesKeys.PREF_BRAVE_COOKIE_MODE, mode.id)
            .apply()
        appContext.galleryDataStore.edit {
            it[DownloaderPreferencesKeys.KEY_BROWSER_THIRD_PARTY_COOKIES] = enabled
            it[DownloaderPreferencesKeys.KEY_BRAVE_COOKIE_MODE] = mode.id
        }
    }

    suspend fun setBrowserSaveHistory(enabled: Boolean) {
        syncPrefs.edit().putBoolean(DownloaderPreferencesKeys.PREF_BROWSER_SAVE_HISTORY, enabled).apply()
        appContext.galleryDataStore.edit { it[DownloaderPreferencesKeys.KEY_BROWSER_SAVE_HISTORY] = enabled }
    }

    suspend fun setBrowserDesktopSiteByDefault(enabled: Boolean) {
        syncPrefs.edit().putBoolean(DownloaderPreferencesKeys.PREF_BROWSER_DESKTOP_BY_DEFAULT, enabled).apply()
        appContext.galleryDataStore.edit { it[DownloaderPreferencesKeys.KEY_BROWSER_DESKTOP_BY_DEFAULT] = enabled }
    }

    suspend fun setBrowserTextZoom(zoom: Int) {
        val clamped = zoom.coerceIn(50, 200)
        syncPrefs.edit().putInt(DownloaderPreferencesKeys.PREF_BROWSER_TEXT_ZOOM, clamped).apply()
        appContext.galleryDataStore.edit { it[DownloaderPreferencesKeys.KEY_BROWSER_TEXT_ZOOM] = clamped }
    }

    suspend fun setBrowserSafeBrowsingEnabled(enabled: Boolean) {
        syncPrefs.edit().putBoolean(DownloaderPreferencesKeys.PREF_BROWSER_SAFE_BROWSING, enabled).apply()
        appContext.galleryDataStore.edit { it[DownloaderPreferencesKeys.KEY_BROWSER_SAFE_BROWSING] = enabled }
    }

    suspend fun setBrowserBlockPopups(enabled: Boolean) {
        syncPrefs.edit().putBoolean(DownloaderPreferencesKeys.PREF_BROWSER_BLOCK_POPUPS, enabled).apply()
        appContext.galleryDataStore.edit { it[DownloaderPreferencesKeys.KEY_BROWSER_BLOCK_POPUPS] = enabled }
    }

    suspend fun setBrowserBlockMixedContent(enabled: Boolean) {
        syncPrefs.edit().putBoolean(DownloaderPreferencesKeys.PREF_BROWSER_BLOCK_MIXED_CONTENT, enabled).apply()
        appContext.galleryDataStore.edit { it[DownloaderPreferencesKeys.KEY_BROWSER_BLOCK_MIXED_CONTENT] = enabled }
    }

    suspend fun setBrowserAllowAutoplay(enabled: Boolean) {
        syncPrefs.edit().putBoolean(DownloaderPreferencesKeys.PREF_BROWSER_ALLOW_AUTOPLAY, enabled).apply()
        appContext.galleryDataStore.edit { it[DownloaderPreferencesKeys.KEY_BROWSER_ALLOW_AUTOPLAY] = enabled }
    }

    suspend fun setBrowserPinchZoomEnabled(enabled: Boolean) {
        syncPrefs.edit().putBoolean(DownloaderPreferencesKeys.PREF_BROWSER_PINCH_ZOOM, enabled).apply()
        appContext.galleryDataStore.edit { it[DownloaderPreferencesKeys.KEY_BROWSER_PINCH_ZOOM] = enabled }
    }

    suspend fun setBrowserHomepageUrl(url: String) {
        val clean = url.trim().take(2048)
        syncPrefs.edit().putString(DownloaderPreferencesKeys.PREF_BROWSER_HOMEPAGE_URL, clean).apply()
        appContext.galleryDataStore.edit { it[DownloaderPreferencesKeys.KEY_BROWSER_HOMEPAGE_URL] = clean }
    }

    suspend fun setBrowserShowShortcuts(enabled: Boolean) {
        syncPrefs.edit().putBoolean(DownloaderPreferencesKeys.PREF_BROWSER_SHOW_SHORTCUTS, enabled).apply()
        appContext.galleryDataStore.edit { it[DownloaderPreferencesKeys.KEY_BROWSER_SHOW_SHORTCUTS] = enabled }
    }

    suspend fun setBrowserShowRecentlyVisited(enabled: Boolean) {
        syncPrefs.edit().putBoolean(DownloaderPreferencesKeys.PREF_BROWSER_SHOW_RECENTLY_VISITED, enabled).apply()
        appContext.galleryDataStore.edit { it[DownloaderPreferencesKeys.KEY_BROWSER_SHOW_RECENTLY_VISITED] = enabled }
    }

    suspend fun setBrowserDarkenWebsites(enabled: Boolean) {
        syncPrefs.edit().putBoolean(DownloaderPreferencesKeys.PREF_BROWSER_DARKEN_WEBSITES, enabled).apply()
        appContext.galleryDataStore.edit { it[DownloaderPreferencesKeys.KEY_BROWSER_DARKEN_WEBSITES] = enabled }
    }
}
