package com.amresalehin.emregallery.core.preferences

import android.content.Context
import android.content.SharedPreferences
import androidx.datastore.preferences.core.edit
import com.amresalehin.emregallery.core.media.BrowserSearchEngine
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.util.Locale

/**
 * Combined [BrowserSettingsSnapshot] collector, Brave Shields/Privacy/General/Media/Site
 * dual-write mutators, and full browser-settings reset.
 */
internal class ShieldsPreferencesStore(
    private val appContext: Context,
    private val syncPrefs: SharedPreferences
) {

    /** Single-collector combined snapshot for all Brave browser & Shields settings. */
    val browserSettings: Flow<BrowserSettingsSnapshot> = appContext.galleryDataStore.data.map { prefs ->
        val rawEngine = prefs[DownloaderPreferencesKeys.KEY_SEARCH_ENGINE] ?: syncPrefs.getString(DownloaderPreferencesKeys.PREF_SEARCH_ENGINE, BrowserSearchEngine.BRAVE.name)
        val engine = BrowserSearchEngine.entries.firstOrNull { it.name.equals(rawEngine, ignoreCase = true) }
            ?: BrowserSearchEngine.BRAVE
        val adBlocking = prefs[DownloaderPreferencesKeys.KEY_BROWSER_AD_BLOCKING] ?: syncPrefs.getBoolean(DownloaderPreferencesKeys.PREF_BROWSER_AD_BLOCKING, true)
        val rawShieldsMode = prefs[DownloaderPreferencesKeys.KEY_BRAVE_SHIELDS_MODE] ?: syncPrefs.getString(
            DownloaderPreferencesKeys.PREF_BRAVE_SHIELDS_MODE,
            if (adBlocking) ShieldsBlockingMode.STANDARD.id else ShieldsBlockingMode.DISABLED.id
        )
        val shieldsMode = ShieldsBlockingMode.fromId(rawShieldsMode)
        val thirdParty = prefs[DownloaderPreferencesKeys.KEY_BROWSER_THIRD_PARTY_COOKIES] ?: syncPrefs.getBoolean(DownloaderPreferencesKeys.PREF_BROWSER_THIRD_PARTY_COOKIES, false)
        val rawCookieMode = prefs[DownloaderPreferencesKeys.KEY_BRAVE_COOKIE_MODE] ?: syncPrefs.getString(
            DownloaderPreferencesKeys.PREF_BRAVE_COOKIE_MODE,
            if (thirdParty) ShieldsCookieBlockingMode.DISABLED.id else ShieldsCookieBlockingMode.CROSS_SITE.id
        )
        val cookieMode = ShieldsCookieBlockingMode.fromId(rawCookieMode)

        BrowserSettingsSnapshot(
            searchEngine = engine,
            javaScriptEnabled = resolveBrowserJavaScriptEnabled(
                migrationComplete = prefs[DownloaderPreferencesKeys.KEY_BROWSER_JAVASCRIPT_DEFAULT_MIGRATED] == true,
                dataStoreValue = prefs[DownloaderPreferencesKeys.KEY_BROWSER_JAVASCRIPT],
                legacyPreferenceValue = syncPrefs.getBoolean(DownloaderPreferencesKeys.PREF_BROWSER_JAVASCRIPT, true)
            ),
            adBlockingEnabled = shieldsMode != ShieldsBlockingMode.DISABLED,
            loadImages = prefs[DownloaderPreferencesKeys.KEY_BROWSER_LOAD_IMAGES] ?: syncPrefs.getBoolean(DownloaderPreferencesKeys.PREF_BROWSER_LOAD_IMAGES, true),
            thirdPartyCookies = cookieMode == ShieldsCookieBlockingMode.DISABLED,
            saveHistory = prefs[DownloaderPreferencesKeys.KEY_BROWSER_SAVE_HISTORY] ?: syncPrefs.getBoolean(DownloaderPreferencesKeys.PREF_BROWSER_SAVE_HISTORY, true),
            desktopSiteByDefault = prefs[DownloaderPreferencesKeys.KEY_BROWSER_DESKTOP_BY_DEFAULT] ?: syncPrefs.getBoolean(DownloaderPreferencesKeys.PREF_BROWSER_DESKTOP_BY_DEFAULT, false),
            textZoom = (prefs[DownloaderPreferencesKeys.KEY_BROWSER_TEXT_ZOOM] ?: syncPrefs.getInt(DownloaderPreferencesKeys.PREF_BROWSER_TEXT_ZOOM, 100)).coerceIn(50, 200),
            safeBrowsingEnabled = prefs[DownloaderPreferencesKeys.KEY_BROWSER_SAFE_BROWSING] ?: syncPrefs.getBoolean(DownloaderPreferencesKeys.PREF_BROWSER_SAFE_BROWSING, true),
            blockPopups = prefs[DownloaderPreferencesKeys.KEY_BROWSER_BLOCK_POPUPS] ?: syncPrefs.getBoolean(DownloaderPreferencesKeys.PREF_BROWSER_BLOCK_POPUPS, true),
            blockMixedContent = prefs[DownloaderPreferencesKeys.KEY_BROWSER_BLOCK_MIXED_CONTENT] ?: syncPrefs.getBoolean(DownloaderPreferencesKeys.PREF_BROWSER_BLOCK_MIXED_CONTENT, true),
            allowAutoplay = prefs[DownloaderPreferencesKeys.KEY_BROWSER_ALLOW_AUTOPLAY] ?: syncPrefs.getBoolean(DownloaderPreferencesKeys.PREF_BROWSER_ALLOW_AUTOPLAY, true),
            pinchZoomEnabled = prefs[DownloaderPreferencesKeys.KEY_BROWSER_PINCH_ZOOM] ?: syncPrefs.getBoolean(DownloaderPreferencesKeys.PREF_BROWSER_PINCH_ZOOM, true),
            homepageUrl = prefs[DownloaderPreferencesKeys.KEY_BROWSER_HOMEPAGE_URL] ?: syncPrefs.getString(DownloaderPreferencesKeys.PREF_BROWSER_HOMEPAGE_URL, "").orEmpty(),
            showShortcuts = prefs[DownloaderPreferencesKeys.KEY_BROWSER_SHOW_SHORTCUTS] ?: syncPrefs.getBoolean(DownloaderPreferencesKeys.PREF_BROWSER_SHOW_SHORTCUTS, true),
            showRecentlyVisited = prefs[DownloaderPreferencesKeys.KEY_BROWSER_SHOW_RECENTLY_VISITED] ?: syncPrefs.getBoolean(DownloaderPreferencesKeys.PREF_BROWSER_SHOW_RECENTLY_VISITED, true),
            darkenWebsites = prefs[DownloaderPreferencesKeys.KEY_BROWSER_DARKEN_WEBSITES] ?: syncPrefs.getBoolean(DownloaderPreferencesKeys.PREF_BROWSER_DARKEN_WEBSITES, false),
            shieldsBlockingMode = shieldsMode,
            httpsUpgradeMode = ShieldsHttpsUpgradeMode.fromId(
                prefs[DownloaderPreferencesKeys.KEY_BRAVE_HTTPS_UPGRADE] ?: syncPrefs.getString(DownloaderPreferencesKeys.PREF_BRAVE_HTTPS_UPGRADE, ShieldsHttpsUpgradeMode.STANDARD.id)
            ),
            cookieBlockingMode = cookieMode,
            fingerprintingMode = ShieldsFingerprintingMode.fromId(
                prefs[DownloaderPreferencesKeys.KEY_BRAVE_FINGERPRINTING] ?: syncPrefs.getString(DownloaderPreferencesKeys.PREF_BRAVE_FINGERPRINTING, ShieldsFingerprintingMode.STANDARD.id)
            ),
            cosmeticFilteringEnabled = prefs[DownloaderPreferencesKeys.KEY_BRAVE_COSMETIC_FILTERING] ?: syncPrefs.getBoolean(DownloaderPreferencesKeys.PREF_BRAVE_COSMETIC_FILTERING, true),
            blockCookieConsentNotices = prefs[DownloaderPreferencesKeys.KEY_BRAVE_BLOCK_COOKIE_NOTICES] ?: syncPrefs.getBoolean(DownloaderPreferencesKeys.PREF_BRAVE_BLOCK_COOKIE_NOTICES, true),
            blockSocialTrackers = prefs[DownloaderPreferencesKeys.KEY_BRAVE_BLOCK_SOCIAL_TRACKERS] ?: syncPrefs.getBoolean(DownloaderPreferencesKeys.PREF_BRAVE_BLOCK_SOCIAL_TRACKERS, true),
            blockTrackingParams = prefs[DownloaderPreferencesKeys.KEY_BRAVE_BLOCK_TRACKING_PARAMS] ?: syncPrefs.getBoolean(DownloaderPreferencesKeys.PREF_BRAVE_BLOCK_TRACKING_PARAMS, true),
            deAmpEnabled = prefs[DownloaderPreferencesKeys.KEY_BRAVE_DE_AMP] ?: syncPrefs.getBoolean(DownloaderPreferencesKeys.PREF_BRAVE_DE_AMP, true),
            sendDoNotTrack = prefs[DownloaderPreferencesKeys.KEY_BRAVE_DO_NOT_TRACK] ?: syncPrefs.getBoolean(DownloaderPreferencesKeys.PREF_BRAVE_DO_NOT_TRACK, true),
            forgetSiteDataOnClose = prefs[DownloaderPreferencesKeys.KEY_BRAVE_FORGET_ON_CLOSE] ?: syncPrefs.getBoolean(DownloaderPreferencesKeys.PREF_BRAVE_FORGET_ON_CLOSE, false),
            disabledShieldsHosts = prefs[DownloaderPreferencesKeys.KEY_BRAVE_DISABLED_HOSTS] ?: (syncPrefs.getStringSet(DownloaderPreferencesKeys.PREF_BRAVE_DISABLED_HOSTS, emptySet()) ?: emptySet()),
            enabledFilterLists = prefs[DownloaderPreferencesKeys.KEY_BRAVE_FILTER_LISTS] ?: (syncPrefs.getStringSet(DownloaderPreferencesKeys.PREF_BRAVE_FILTER_LISTS, DownloaderPreferencesKeys.DEFAULT_BRAVE_FILTER_LISTS) ?: DownloaderPreferencesKeys.DEFAULT_BRAVE_FILTER_LISTS),
            customFilterRules = prefs[DownloaderPreferencesKeys.KEY_BRAVE_CUSTOM_FILTERS] ?: syncPrefs.getString(DownloaderPreferencesKeys.PREF_BRAVE_CUSTOM_FILTERS, "").orEmpty(),
            searchSuggestionsEnabled = prefs[DownloaderPreferencesKeys.KEY_BRAVE_SEARCH_SUGGESTIONS] ?: syncPrefs.getBoolean(DownloaderPreferencesKeys.PREF_BRAVE_SEARCH_SUGGESTIONS, true),
            closeTabsOnExit = prefs[DownloaderPreferencesKeys.KEY_BRAVE_CLOSE_TABS_ON_EXIT] ?: syncPrefs.getBoolean(DownloaderPreferencesKeys.PREF_BRAVE_CLOSE_TABS_ON_EXIT, false),
            enableTabGroups = prefs[DownloaderPreferencesKeys.KEY_BRAVE_ENABLE_TAB_GROUPS] ?: syncPrefs.getBoolean(DownloaderPreferencesKeys.PREF_BRAVE_ENABLE_TAB_GROUPS, true),
            backgroundPlayEnabled = prefs[DownloaderPreferencesKeys.KEY_BRAVE_BACKGROUND_PLAY] ?: syncPrefs.getBoolean(DownloaderPreferencesKeys.PREF_BRAVE_BACKGROUND_PLAY, false),
            blockYouTubeDistractions = prefs[DownloaderPreferencesKeys.KEY_BRAVE_BLOCK_YT_DISTRACTIONS] ?: syncPrefs.getBoolean(DownloaderPreferencesKeys.PREF_BRAVE_BLOCK_YT_DISTRACTIONS, false),
            bottomToolbarEnabled = prefs[DownloaderPreferencesKeys.KEY_BRAVE_BOTTOM_TOOLBAR] ?: syncPrefs.getBoolean(DownloaderPreferencesKeys.PREF_BRAVE_BOTTOM_TOOLBAR, false),
            showShieldsIconInToolbar = prefs[DownloaderPreferencesKeys.KEY_BRAVE_SHOW_SHIELDS_ICON] ?: syncPrefs.getBoolean(DownloaderPreferencesKeys.PREF_BRAVE_SHOW_SHIELDS_ICON, true),
            swipeToRefreshEnabled = prefs[DownloaderPreferencesKeys.KEY_BRAVE_SWIPE_TO_REFRESH] ?: syncPrefs.getBoolean(DownloaderPreferencesKeys.PREF_BRAVE_SWIPE_TO_REFRESH, true),
            forceEnableZoom = prefs[DownloaderPreferencesKeys.KEY_BRAVE_FORCE_ZOOM] ?: syncPrefs.getBoolean(DownloaderPreferencesKeys.PREF_BRAVE_FORCE_ZOOM, false),
            readerModeAvailable = prefs[DownloaderPreferencesKeys.KEY_BRAVE_READER_MODE] ?: syncPrefs.getBoolean(DownloaderPreferencesKeys.PREF_BRAVE_READER_MODE, true),
            blockExternalApps = prefs[DownloaderPreferencesKeys.KEY_BRAVE_BLOCK_EXTERNAL_APPS] ?: syncPrefs.getBoolean(DownloaderPreferencesKeys.PREF_BRAVE_BLOCK_EXTERNAL_APPS, false),
            geolocationEnabled = prefs[DownloaderPreferencesKeys.KEY_BRAVE_GEOLOCATION] ?: syncPrefs.getBoolean(DownloaderPreferencesKeys.PREF_BRAVE_GEOLOCATION, false),
            cameraMicEnabled = prefs[DownloaderPreferencesKeys.KEY_BRAVE_CAMERA_MIC] ?: syncPrefs.getBoolean(DownloaderPreferencesKeys.PREF_BRAVE_CAMERA_MIC, false),
            domStorageEnabled = prefs[DownloaderPreferencesKeys.KEY_BRAVE_DOM_STORAGE] ?: syncPrefs.getBoolean(DownloaderPreferencesKeys.PREF_BRAVE_DOM_STORAGE, true),
            privateSearchEngine = BrowserSearchEngine.entries.firstOrNull {
                it.name.equals(
                    prefs[DownloaderPreferencesKeys.KEY_BRAVE_PRIVATE_SEARCH_ENGINE] ?: syncPrefs.getString(DownloaderPreferencesKeys.PREF_BRAVE_PRIVATE_SEARCH_ENGINE, BrowserSearchEngine.BRAVE.name),
                    ignoreCase = true
                )
            } ?: BrowserSearchEngine.BRAVE,
            privateBrowsingOnly = prefs[DownloaderPreferencesKeys.KEY_BRAVE_PRIVATE_ONLY] ?: syncPrefs.getBoolean(DownloaderPreferencesKeys.PREF_BRAVE_PRIVATE_ONLY, false),
            blockSwitchToAppNotices = prefs[DownloaderPreferencesKeys.KEY_BRAVE_BLOCK_SWITCH_APP] ?: syncPrefs.getBoolean(DownloaderPreferencesKeys.PREF_BRAVE_BLOCK_SWITCH_APP, true),
            blockWebRtcLeaks = prefs[DownloaderPreferencesKeys.KEY_BRAVE_BLOCK_WEBRTC] ?: syncPrefs.getBoolean(DownloaderPreferencesKeys.PREF_BRAVE_BLOCK_WEBRTC, false),
            clearDataOnExit = prefs[DownloaderPreferencesKeys.KEY_BRAVE_CLEAR_ON_EXIT] ?: syncPrefs.getBoolean(DownloaderPreferencesKeys.PREF_BRAVE_CLEAR_ON_EXIT, false),
            showHomeButton = prefs[DownloaderPreferencesKeys.KEY_BRAVE_SHOW_HOME_BTN] ?: syncPrefs.getBoolean(DownloaderPreferencesKeys.PREF_BRAVE_SHOW_HOME_BTN, true),
            alwaysShowFullUrls = prefs[DownloaderPreferencesKeys.KEY_BRAVE_FULL_URLS] ?: syncPrefs.getBoolean(DownloaderPreferencesKeys.PREF_BRAVE_FULL_URLS, false),
            showShieldsStatsOnNtp = prefs[DownloaderPreferencesKeys.KEY_BRAVE_SHOW_NTP_STATS] ?: syncPrefs.getBoolean(DownloaderPreferencesKeys.PREF_BRAVE_SHOW_NTP_STATS, false),
            protectedMediaDrmEnabled = prefs[DownloaderPreferencesKeys.KEY_BRAVE_PROTECTED_DRM] ?: syncPrefs.getBoolean(DownloaderPreferencesKeys.PREF_BRAVE_PROTECTED_DRM, true),
            muteSitesByDefault = prefs[DownloaderPreferencesKeys.KEY_BRAVE_MUTE_BY_DEFAULT] ?: syncPrefs.getBoolean(DownloaderPreferencesKeys.PREF_BRAVE_MUTE_BY_DEFAULT, false),
            preferredLanguage = prefs[DownloaderPreferencesKeys.KEY_BRAVE_PREFERRED_LANG] ?: syncPrefs.getString(DownloaderPreferencesKeys.PREF_BRAVE_PREFERRED_LANG, "system").orEmpty().ifBlank { "system" }
        )
    }.distinctUntilChanged()

    suspend fun setShieldsBlockingMode(mode: ShieldsBlockingMode) {
        val enabled = mode != ShieldsBlockingMode.DISABLED
        syncPrefs.edit()
            .putString(DownloaderPreferencesKeys.PREF_BRAVE_SHIELDS_MODE, mode.id)
            .putBoolean(DownloaderPreferencesKeys.PREF_BROWSER_AD_BLOCKING, enabled)
            .apply()
        appContext.galleryDataStore.edit {
            it[DownloaderPreferencesKeys.KEY_BRAVE_SHIELDS_MODE] = mode.id
            it[DownloaderPreferencesKeys.KEY_BROWSER_AD_BLOCKING] = enabled
        }
    }

    suspend fun setShieldsHttpsUpgradeMode(mode: ShieldsHttpsUpgradeMode) {
        syncPrefs.edit().putString(DownloaderPreferencesKeys.PREF_BRAVE_HTTPS_UPGRADE, mode.id).apply()
        appContext.galleryDataStore.edit { it[DownloaderPreferencesKeys.KEY_BRAVE_HTTPS_UPGRADE] = mode.id }
    }

    suspend fun setShieldsCookieBlockingMode(mode: ShieldsCookieBlockingMode) {
        val allowThirdParty = mode == ShieldsCookieBlockingMode.DISABLED
        syncPrefs.edit()
            .putString(DownloaderPreferencesKeys.PREF_BRAVE_COOKIE_MODE, mode.id)
            .putBoolean(DownloaderPreferencesKeys.PREF_BROWSER_THIRD_PARTY_COOKIES, allowThirdParty)
            .apply()
        appContext.galleryDataStore.edit {
            it[DownloaderPreferencesKeys.KEY_BRAVE_COOKIE_MODE] = mode.id
            it[DownloaderPreferencesKeys.KEY_BROWSER_THIRD_PARTY_COOKIES] = allowThirdParty
        }
    }

    suspend fun setShieldsFingerprintingMode(mode: ShieldsFingerprintingMode) {
        syncPrefs.edit().putString(DownloaderPreferencesKeys.PREF_BRAVE_FINGERPRINTING, mode.id).apply()
        appContext.galleryDataStore.edit { it[DownloaderPreferencesKeys.KEY_BRAVE_FINGERPRINTING] = mode.id }
    }

    suspend fun setShieldsCosmeticFilteringEnabled(enabled: Boolean) {
        syncPrefs.edit().putBoolean(DownloaderPreferencesKeys.PREF_BRAVE_COSMETIC_FILTERING, enabled).apply()
        appContext.galleryDataStore.edit { it[DownloaderPreferencesKeys.KEY_BRAVE_COSMETIC_FILTERING] = enabled }
    }

    suspend fun setShieldsBlockCookieConsentNotices(enabled: Boolean) {
        syncPrefs.edit().putBoolean(DownloaderPreferencesKeys.PREF_BRAVE_BLOCK_COOKIE_NOTICES, enabled).apply()
        appContext.galleryDataStore.edit { it[DownloaderPreferencesKeys.KEY_BRAVE_BLOCK_COOKIE_NOTICES] = enabled }
    }

    suspend fun setShieldsBlockSocialTrackers(enabled: Boolean) {
        syncPrefs.edit().putBoolean(DownloaderPreferencesKeys.PREF_BRAVE_BLOCK_SOCIAL_TRACKERS, enabled).apply()
        appContext.galleryDataStore.edit { it[DownloaderPreferencesKeys.KEY_BRAVE_BLOCK_SOCIAL_TRACKERS] = enabled }
    }

    suspend fun setShieldsBlockTrackingParams(enabled: Boolean) {
        syncPrefs.edit().putBoolean(DownloaderPreferencesKeys.PREF_BRAVE_BLOCK_TRACKING_PARAMS, enabled).apply()
        appContext.galleryDataStore.edit { it[DownloaderPreferencesKeys.KEY_BRAVE_BLOCK_TRACKING_PARAMS] = enabled }
    }

    suspend fun setShieldsDeAmpEnabled(enabled: Boolean) {
        syncPrefs.edit().putBoolean(DownloaderPreferencesKeys.PREF_BRAVE_DE_AMP, enabled).apply()
        appContext.galleryDataStore.edit { it[DownloaderPreferencesKeys.KEY_BRAVE_DE_AMP] = enabled }
    }

    suspend fun setShieldsSendDoNotTrack(enabled: Boolean) {
        syncPrefs.edit().putBoolean(DownloaderPreferencesKeys.PREF_BRAVE_DO_NOT_TRACK, enabled).apply()
        appContext.galleryDataStore.edit { it[DownloaderPreferencesKeys.KEY_BRAVE_DO_NOT_TRACK] = enabled }
    }

    suspend fun setShieldsForgetSiteDataOnClose(enabled: Boolean) {
        syncPrefs.edit().putBoolean(DownloaderPreferencesKeys.PREF_BRAVE_FORGET_ON_CLOSE, enabled).apply()
        appContext.galleryDataStore.edit { it[DownloaderPreferencesKeys.KEY_BRAVE_FORGET_ON_CLOSE] = enabled }
    }

    suspend fun setShieldsEnabledForHost(host: String, shieldsUp: Boolean) {
        val clean = host.trim().lowercase(Locale.ROOT).removePrefix("www.")
        if (clean.isBlank()) return
        appContext.galleryDataStore.edit { prefs ->
            val current = (prefs[DownloaderPreferencesKeys.KEY_BRAVE_DISABLED_HOSTS] ?: emptySet()).toMutableSet()
            if (shieldsUp) current.remove(clean) else current.add(clean)
            prefs[DownloaderPreferencesKeys.KEY_BRAVE_DISABLED_HOSTS] = current
            syncPrefs.edit().putStringSet(DownloaderPreferencesKeys.PREF_BRAVE_DISABLED_HOSTS, current.toSet()).apply()
        }
    }

    suspend fun clearDisabledShieldsHosts() {
        syncPrefs.edit().putStringSet(DownloaderPreferencesKeys.PREF_BRAVE_DISABLED_HOSTS, emptySet()).apply()
        appContext.galleryDataStore.edit { it[DownloaderPreferencesKeys.KEY_BRAVE_DISABLED_HOSTS] = emptySet() }
    }

    suspend fun setShieldsEnabledFilterLists(lists: Set<String>) {
        syncPrefs.edit().putStringSet(DownloaderPreferencesKeys.PREF_BRAVE_FILTER_LISTS, lists).apply()
        appContext.galleryDataStore.edit { it[DownloaderPreferencesKeys.KEY_BRAVE_FILTER_LISTS] = lists }
    }

    suspend fun setShieldsCustomFilterRules(rules: String) {
        val clean = rules.take(65_536)
        syncPrefs.edit().putString(DownloaderPreferencesKeys.PREF_BRAVE_CUSTOM_FILTERS, clean).apply()
        appContext.galleryDataStore.edit { it[DownloaderPreferencesKeys.KEY_BRAVE_CUSTOM_FILTERS] = clean }
    }

    suspend fun setShieldsSearchSuggestionsEnabled(enabled: Boolean) {
        syncPrefs.edit().putBoolean(DownloaderPreferencesKeys.PREF_BRAVE_SEARCH_SUGGESTIONS, enabled).apply()
        appContext.galleryDataStore.edit { it[DownloaderPreferencesKeys.KEY_BRAVE_SEARCH_SUGGESTIONS] = enabled }
    }

    suspend fun setShieldsCloseTabsOnExit(enabled: Boolean) {
        syncPrefs.edit().putBoolean(DownloaderPreferencesKeys.PREF_BRAVE_CLOSE_TABS_ON_EXIT, enabled).apply()
        appContext.galleryDataStore.edit { it[DownloaderPreferencesKeys.KEY_BRAVE_CLOSE_TABS_ON_EXIT] = enabled }
    }

    suspend fun setShieldsEnableTabGroups(enabled: Boolean) {
        syncPrefs.edit().putBoolean(DownloaderPreferencesKeys.PREF_BRAVE_ENABLE_TAB_GROUPS, enabled).apply()
        appContext.galleryDataStore.edit { it[DownloaderPreferencesKeys.KEY_BRAVE_ENABLE_TAB_GROUPS] = enabled }
    }

    suspend fun setShieldsBackgroundPlayEnabled(enabled: Boolean) {
        syncPrefs.edit().putBoolean(DownloaderPreferencesKeys.PREF_BRAVE_BACKGROUND_PLAY, enabled).apply()
        appContext.galleryDataStore.edit { it[DownloaderPreferencesKeys.KEY_BRAVE_BACKGROUND_PLAY] = enabled }
    }

    suspend fun setShieldsBlockYouTubeDistractions(enabled: Boolean) {
        syncPrefs.edit().putBoolean(DownloaderPreferencesKeys.PREF_BRAVE_BLOCK_YT_DISTRACTIONS, enabled).apply()
        appContext.galleryDataStore.edit { it[DownloaderPreferencesKeys.KEY_BRAVE_BLOCK_YT_DISTRACTIONS] = enabled }
    }

    suspend fun setShieldsBottomToolbarEnabled(enabled: Boolean) {
        syncPrefs.edit().putBoolean(DownloaderPreferencesKeys.PREF_BRAVE_BOTTOM_TOOLBAR, enabled).apply()
        appContext.galleryDataStore.edit { it[DownloaderPreferencesKeys.KEY_BRAVE_BOTTOM_TOOLBAR] = enabled }
    }

    suspend fun setShieldsShowIconInToolbar(enabled: Boolean) {
        syncPrefs.edit().putBoolean(DownloaderPreferencesKeys.PREF_BRAVE_SHOW_SHIELDS_ICON, enabled).apply()
        appContext.galleryDataStore.edit { it[DownloaderPreferencesKeys.KEY_BRAVE_SHOW_SHIELDS_ICON] = enabled }
    }

    suspend fun setShieldsSwipeToRefreshEnabled(enabled: Boolean) {
        syncPrefs.edit().putBoolean(DownloaderPreferencesKeys.PREF_BRAVE_SWIPE_TO_REFRESH, enabled).apply()
        appContext.galleryDataStore.edit { it[DownloaderPreferencesKeys.KEY_BRAVE_SWIPE_TO_REFRESH] = enabled }
    }

    suspend fun setShieldsForceEnableZoom(enabled: Boolean) {
        syncPrefs.edit().putBoolean(DownloaderPreferencesKeys.PREF_BRAVE_FORCE_ZOOM, enabled).apply()
        appContext.galleryDataStore.edit { it[DownloaderPreferencesKeys.KEY_BRAVE_FORCE_ZOOM] = enabled }
    }

    suspend fun setShieldsReaderModeAvailable(enabled: Boolean) {
        syncPrefs.edit().putBoolean(DownloaderPreferencesKeys.PREF_BRAVE_READER_MODE, enabled).apply()
        appContext.galleryDataStore.edit { it[DownloaderPreferencesKeys.KEY_BRAVE_READER_MODE] = enabled }
    }

    suspend fun setShieldsBlockExternalApps(enabled: Boolean) {
        syncPrefs.edit().putBoolean(DownloaderPreferencesKeys.PREF_BRAVE_BLOCK_EXTERNAL_APPS, enabled).apply()
        appContext.galleryDataStore.edit { it[DownloaderPreferencesKeys.KEY_BRAVE_BLOCK_EXTERNAL_APPS] = enabled }
    }

    suspend fun setShieldsGeolocationEnabled(enabled: Boolean) {
        syncPrefs.edit().putBoolean(DownloaderPreferencesKeys.PREF_BRAVE_GEOLOCATION, enabled).apply()
        appContext.galleryDataStore.edit { it[DownloaderPreferencesKeys.KEY_BRAVE_GEOLOCATION] = enabled }
    }

    suspend fun setShieldsCameraMicEnabled(enabled: Boolean) {
        syncPrefs.edit().putBoolean(DownloaderPreferencesKeys.PREF_BRAVE_CAMERA_MIC, enabled).apply()
        appContext.galleryDataStore.edit { it[DownloaderPreferencesKeys.KEY_BRAVE_CAMERA_MIC] = enabled }
    }

    suspend fun setShieldsDomStorageEnabled(enabled: Boolean) {
        syncPrefs.edit().putBoolean(DownloaderPreferencesKeys.PREF_BRAVE_DOM_STORAGE, enabled).apply()
        appContext.galleryDataStore.edit { it[DownloaderPreferencesKeys.KEY_BRAVE_DOM_STORAGE] = enabled }
    }

    suspend fun setShieldsPrivateSearchEngine(engine: BrowserSearchEngine) {
        syncPrefs.edit().putString(DownloaderPreferencesKeys.PREF_BRAVE_PRIVATE_SEARCH_ENGINE, engine.name).apply()
        appContext.galleryDataStore.edit { it[DownloaderPreferencesKeys.KEY_BRAVE_PRIVATE_SEARCH_ENGINE] = engine.name }
    }

    suspend fun setShieldsPrivateBrowsingOnly(enabled: Boolean) {
        syncPrefs.edit().putBoolean(DownloaderPreferencesKeys.PREF_BRAVE_PRIVATE_ONLY, enabled).apply()
        appContext.galleryDataStore.edit { it[DownloaderPreferencesKeys.KEY_BRAVE_PRIVATE_ONLY] = enabled }
    }

    suspend fun setShieldsBlockSwitchToAppNotices(enabled: Boolean) {
        syncPrefs.edit().putBoolean(DownloaderPreferencesKeys.PREF_BRAVE_BLOCK_SWITCH_APP, enabled).apply()
        appContext.galleryDataStore.edit { it[DownloaderPreferencesKeys.KEY_BRAVE_BLOCK_SWITCH_APP] = enabled }
    }

    suspend fun setShieldsBlockWebRtcLeaks(enabled: Boolean) {
        syncPrefs.edit().putBoolean(DownloaderPreferencesKeys.PREF_BRAVE_BLOCK_WEBRTC, enabled).apply()
        appContext.galleryDataStore.edit { it[DownloaderPreferencesKeys.KEY_BRAVE_BLOCK_WEBRTC] = enabled }
    }

    suspend fun setShieldsClearDataOnExit(enabled: Boolean) {
        syncPrefs.edit().putBoolean(DownloaderPreferencesKeys.PREF_BRAVE_CLEAR_ON_EXIT, enabled).apply()
        appContext.galleryDataStore.edit { it[DownloaderPreferencesKeys.KEY_BRAVE_CLEAR_ON_EXIT] = enabled }
    }

    suspend fun setShieldsShowHomeButton(enabled: Boolean) {
        syncPrefs.edit().putBoolean(DownloaderPreferencesKeys.PREF_BRAVE_SHOW_HOME_BTN, enabled).apply()
        appContext.galleryDataStore.edit { it[DownloaderPreferencesKeys.KEY_BRAVE_SHOW_HOME_BTN] = enabled }
    }

    suspend fun setShieldsAlwaysShowFullUrls(enabled: Boolean) {
        syncPrefs.edit().putBoolean(DownloaderPreferencesKeys.PREF_BRAVE_FULL_URLS, enabled).apply()
        appContext.galleryDataStore.edit { it[DownloaderPreferencesKeys.KEY_BRAVE_FULL_URLS] = enabled }
    }

    suspend fun setShieldsShowStatsOnNtp(enabled: Boolean) {
        syncPrefs.edit().putBoolean(DownloaderPreferencesKeys.PREF_BRAVE_SHOW_NTP_STATS, enabled).apply()
        appContext.galleryDataStore.edit { it[DownloaderPreferencesKeys.KEY_BRAVE_SHOW_NTP_STATS] = enabled }
    }

    suspend fun setShieldsProtectedMediaDrmEnabled(enabled: Boolean) {
        syncPrefs.edit().putBoolean(DownloaderPreferencesKeys.PREF_BRAVE_PROTECTED_DRM, enabled).apply()
        appContext.galleryDataStore.edit { it[DownloaderPreferencesKeys.KEY_BRAVE_PROTECTED_DRM] = enabled }
    }

    suspend fun setShieldsMuteSitesByDefault(enabled: Boolean) {
        syncPrefs.edit().putBoolean(DownloaderPreferencesKeys.PREF_BRAVE_MUTE_BY_DEFAULT, enabled).apply()
        appContext.galleryDataStore.edit { it[DownloaderPreferencesKeys.KEY_BRAVE_MUTE_BY_DEFAULT] = enabled }
    }

    suspend fun setShieldsPreferredLanguage(langTag: String) {
        val clean = langTag.trim().ifBlank { "system" }
        syncPrefs.edit().putString(DownloaderPreferencesKeys.PREF_BRAVE_PREFERRED_LANG, clean).apply()
        appContext.galleryDataStore.edit { it[DownloaderPreferencesKeys.KEY_BRAVE_PREFERRED_LANG] = clean }
    }

    suspend fun resetBrowserSettingsToDefaults() {
        syncPrefs.edit()
            .putString(DownloaderPreferencesKeys.PREF_SEARCH_ENGINE, BrowserSearchEngine.BRAVE.name)
            .putBoolean(DownloaderPreferencesKeys.PREF_BROWSER_JAVASCRIPT, true)
            .putBoolean(DownloaderPreferencesKeys.PREF_BROWSER_AD_BLOCKING, true)
            .putBoolean(DownloaderPreferencesKeys.PREF_BROWSER_LOAD_IMAGES, true)
            .putBoolean(DownloaderPreferencesKeys.PREF_BROWSER_THIRD_PARTY_COOKIES, false)
            .putBoolean(DownloaderPreferencesKeys.PREF_BROWSER_SAVE_HISTORY, true)
            .putBoolean(DownloaderPreferencesKeys.PREF_BROWSER_DESKTOP_BY_DEFAULT, false)
            .putInt(DownloaderPreferencesKeys.PREF_BROWSER_TEXT_ZOOM, 100)
            .putBoolean(DownloaderPreferencesKeys.PREF_BROWSER_SAFE_BROWSING, true)
            .putBoolean(DownloaderPreferencesKeys.PREF_BROWSER_BLOCK_POPUPS, true)
            .putBoolean(DownloaderPreferencesKeys.PREF_BROWSER_BLOCK_MIXED_CONTENT, true)
            .putBoolean(DownloaderPreferencesKeys.PREF_BROWSER_ALLOW_AUTOPLAY, true)
            .putBoolean(DownloaderPreferencesKeys.PREF_BROWSER_PINCH_ZOOM, true)
            .putString(DownloaderPreferencesKeys.PREF_BROWSER_HOMEPAGE_URL, "")
            .putBoolean(DownloaderPreferencesKeys.PREF_BROWSER_SHOW_SHORTCUTS, true)
            .putBoolean(DownloaderPreferencesKeys.PREF_BROWSER_SHOW_RECENTLY_VISITED, true)
            .putBoolean(DownloaderPreferencesKeys.PREF_BROWSER_DARKEN_WEBSITES, false)
            .putString(DownloaderPreferencesKeys.PREF_BRAVE_SHIELDS_MODE, ShieldsBlockingMode.STANDARD.id)
            .putString(DownloaderPreferencesKeys.PREF_BRAVE_HTTPS_UPGRADE, ShieldsHttpsUpgradeMode.STANDARD.id)
            .putString(DownloaderPreferencesKeys.PREF_BRAVE_COOKIE_MODE, ShieldsCookieBlockingMode.CROSS_SITE.id)
            .putString(DownloaderPreferencesKeys.PREF_BRAVE_FINGERPRINTING, ShieldsFingerprintingMode.STANDARD.id)
            .putBoolean(DownloaderPreferencesKeys.PREF_BRAVE_COSMETIC_FILTERING, true)
            .putBoolean(DownloaderPreferencesKeys.PREF_BRAVE_BLOCK_COOKIE_NOTICES, true)
            .putBoolean(DownloaderPreferencesKeys.PREF_BRAVE_BLOCK_SOCIAL_TRACKERS, true)
            .putBoolean(DownloaderPreferencesKeys.PREF_BRAVE_BLOCK_TRACKING_PARAMS, true)
            .putBoolean(DownloaderPreferencesKeys.PREF_BRAVE_DE_AMP, true)
            .putBoolean(DownloaderPreferencesKeys.PREF_BRAVE_DO_NOT_TRACK, true)
            .putBoolean(DownloaderPreferencesKeys.PREF_BRAVE_FORGET_ON_CLOSE, false)
            .putStringSet(DownloaderPreferencesKeys.PREF_BRAVE_DISABLED_HOSTS, emptySet())
            .putStringSet(DownloaderPreferencesKeys.PREF_BRAVE_FILTER_LISTS, DownloaderPreferencesKeys.DEFAULT_BRAVE_FILTER_LISTS)
            .putString(DownloaderPreferencesKeys.PREF_BRAVE_CUSTOM_FILTERS, "")
            .putBoolean(DownloaderPreferencesKeys.PREF_BRAVE_SEARCH_SUGGESTIONS, true)
            .putBoolean(DownloaderPreferencesKeys.PREF_BRAVE_CLOSE_TABS_ON_EXIT, false)
            .putBoolean(DownloaderPreferencesKeys.PREF_BRAVE_ENABLE_TAB_GROUPS, true)
            .putBoolean(DownloaderPreferencesKeys.PREF_BRAVE_BACKGROUND_PLAY, false)
            .putBoolean(DownloaderPreferencesKeys.PREF_BRAVE_BLOCK_YT_DISTRACTIONS, false)
            .putBoolean(DownloaderPreferencesKeys.PREF_BRAVE_BOTTOM_TOOLBAR, false)
            .putBoolean(DownloaderPreferencesKeys.PREF_BRAVE_SHOW_SHIELDS_ICON, true)
            .putBoolean(DownloaderPreferencesKeys.PREF_BRAVE_SWIPE_TO_REFRESH, true)
            .putBoolean(DownloaderPreferencesKeys.PREF_BRAVE_FORCE_ZOOM, false)
            .putBoolean(DownloaderPreferencesKeys.PREF_BRAVE_READER_MODE, true)
            .putBoolean(DownloaderPreferencesKeys.PREF_BRAVE_BLOCK_EXTERNAL_APPS, false)
            .putBoolean(DownloaderPreferencesKeys.PREF_BRAVE_GEOLOCATION, false)
            .putBoolean(DownloaderPreferencesKeys.PREF_BRAVE_CAMERA_MIC, false)
            .putBoolean(DownloaderPreferencesKeys.PREF_BRAVE_DOM_STORAGE, true)
            .putString(DownloaderPreferencesKeys.PREF_BRAVE_PRIVATE_SEARCH_ENGINE, BrowserSearchEngine.BRAVE.name)
            .putBoolean(DownloaderPreferencesKeys.PREF_BRAVE_PRIVATE_ONLY, false)
            .putBoolean(DownloaderPreferencesKeys.PREF_BRAVE_BLOCK_SWITCH_APP, true)
            .putBoolean(DownloaderPreferencesKeys.PREF_BRAVE_BLOCK_WEBRTC, false)
            .putBoolean(DownloaderPreferencesKeys.PREF_BRAVE_CLEAR_ON_EXIT, false)
            .putBoolean(DownloaderPreferencesKeys.PREF_BRAVE_SHOW_HOME_BTN, true)
            .putBoolean(DownloaderPreferencesKeys.PREF_BRAVE_FULL_URLS, false)
            .putBoolean(DownloaderPreferencesKeys.PREF_BRAVE_SHOW_NTP_STATS, false)
            .putBoolean(DownloaderPreferencesKeys.PREF_BRAVE_PROTECTED_DRM, true)
            .putBoolean(DownloaderPreferencesKeys.PREF_BRAVE_MUTE_BY_DEFAULT, false)
            .putString(DownloaderPreferencesKeys.PREF_BRAVE_PREFERRED_LANG, "system")
            .apply()
        appContext.galleryDataStore.edit {
            it[DownloaderPreferencesKeys.KEY_SEARCH_ENGINE] = BrowserSearchEngine.BRAVE.name
            it[DownloaderPreferencesKeys.KEY_BROWSER_JAVASCRIPT] = true
            it[DownloaderPreferencesKeys.KEY_BROWSER_AD_BLOCKING] = true
            it[DownloaderPreferencesKeys.KEY_BROWSER_LOAD_IMAGES] = true
            it[DownloaderPreferencesKeys.KEY_BROWSER_THIRD_PARTY_COOKIES] = false
            it[DownloaderPreferencesKeys.KEY_BROWSER_SAVE_HISTORY] = true
            it[DownloaderPreferencesKeys.KEY_BROWSER_DESKTOP_BY_DEFAULT] = false
            it[DownloaderPreferencesKeys.KEY_BROWSER_TEXT_ZOOM] = 100
            it[DownloaderPreferencesKeys.KEY_BROWSER_SAFE_BROWSING] = true
            it[DownloaderPreferencesKeys.KEY_BROWSER_BLOCK_POPUPS] = true
            it[DownloaderPreferencesKeys.KEY_BROWSER_BLOCK_MIXED_CONTENT] = true
            it[DownloaderPreferencesKeys.KEY_BROWSER_ALLOW_AUTOPLAY] = true
            it[DownloaderPreferencesKeys.KEY_BROWSER_PINCH_ZOOM] = true
            it[DownloaderPreferencesKeys.KEY_BROWSER_HOMEPAGE_URL] = ""
            it[DownloaderPreferencesKeys.KEY_BROWSER_SHOW_SHORTCUTS] = true
            it[DownloaderPreferencesKeys.KEY_BROWSER_SHOW_RECENTLY_VISITED] = true
            it[DownloaderPreferencesKeys.KEY_BROWSER_DARKEN_WEBSITES] = false
            it[DownloaderPreferencesKeys.KEY_BRAVE_SHIELDS_MODE] = ShieldsBlockingMode.STANDARD.id
            it[DownloaderPreferencesKeys.KEY_BRAVE_HTTPS_UPGRADE] = ShieldsHttpsUpgradeMode.STANDARD.id
            it[DownloaderPreferencesKeys.KEY_BRAVE_COOKIE_MODE] = ShieldsCookieBlockingMode.CROSS_SITE.id
            it[DownloaderPreferencesKeys.KEY_BRAVE_FINGERPRINTING] = ShieldsFingerprintingMode.STANDARD.id
            it[DownloaderPreferencesKeys.KEY_BRAVE_COSMETIC_FILTERING] = true
            it[DownloaderPreferencesKeys.KEY_BRAVE_BLOCK_COOKIE_NOTICES] = true
            it[DownloaderPreferencesKeys.KEY_BRAVE_BLOCK_SOCIAL_TRACKERS] = true
            it[DownloaderPreferencesKeys.KEY_BRAVE_BLOCK_TRACKING_PARAMS] = true
            it[DownloaderPreferencesKeys.KEY_BRAVE_DE_AMP] = true
            it[DownloaderPreferencesKeys.KEY_BRAVE_DO_NOT_TRACK] = true
            it[DownloaderPreferencesKeys.KEY_BRAVE_FORGET_ON_CLOSE] = false
            it[DownloaderPreferencesKeys.KEY_BRAVE_DISABLED_HOSTS] = emptySet()
            it[DownloaderPreferencesKeys.KEY_BRAVE_FILTER_LISTS] = DownloaderPreferencesKeys.DEFAULT_BRAVE_FILTER_LISTS
            it[DownloaderPreferencesKeys.KEY_BRAVE_CUSTOM_FILTERS] = ""
            it[DownloaderPreferencesKeys.KEY_BRAVE_SEARCH_SUGGESTIONS] = true
            it[DownloaderPreferencesKeys.KEY_BRAVE_CLOSE_TABS_ON_EXIT] = false
            it[DownloaderPreferencesKeys.KEY_BRAVE_ENABLE_TAB_GROUPS] = true
            it[DownloaderPreferencesKeys.KEY_BRAVE_BACKGROUND_PLAY] = false
            it[DownloaderPreferencesKeys.KEY_BRAVE_BLOCK_YT_DISTRACTIONS] = false
            it[DownloaderPreferencesKeys.KEY_BRAVE_BOTTOM_TOOLBAR] = false
            it[DownloaderPreferencesKeys.KEY_BRAVE_SHOW_SHIELDS_ICON] = true
            it[DownloaderPreferencesKeys.KEY_BRAVE_SWIPE_TO_REFRESH] = true
            it[DownloaderPreferencesKeys.KEY_BRAVE_FORCE_ZOOM] = false
            it[DownloaderPreferencesKeys.KEY_BRAVE_READER_MODE] = true
            it[DownloaderPreferencesKeys.KEY_BRAVE_BLOCK_EXTERNAL_APPS] = false
            it[DownloaderPreferencesKeys.KEY_BRAVE_GEOLOCATION] = false
            it[DownloaderPreferencesKeys.KEY_BRAVE_CAMERA_MIC] = false
            it[DownloaderPreferencesKeys.KEY_BRAVE_DOM_STORAGE] = true
            it[DownloaderPreferencesKeys.KEY_BRAVE_PRIVATE_SEARCH_ENGINE] = BrowserSearchEngine.BRAVE.name
            it[DownloaderPreferencesKeys.KEY_BRAVE_PRIVATE_ONLY] = false
            it[DownloaderPreferencesKeys.KEY_BRAVE_BLOCK_SWITCH_APP] = true
            it[DownloaderPreferencesKeys.KEY_BRAVE_BLOCK_WEBRTC] = false
            it[DownloaderPreferencesKeys.KEY_BRAVE_CLEAR_ON_EXIT] = false
            it[DownloaderPreferencesKeys.KEY_BRAVE_SHOW_HOME_BTN] = true
            it[DownloaderPreferencesKeys.KEY_BRAVE_FULL_URLS] = false
            it[DownloaderPreferencesKeys.KEY_BRAVE_SHOW_NTP_STATS] = false
            it[DownloaderPreferencesKeys.KEY_BRAVE_PROTECTED_DRM] = true
            it[DownloaderPreferencesKeys.KEY_BRAVE_MUTE_BY_DEFAULT] = false
            it[DownloaderPreferencesKeys.KEY_BRAVE_PREFERRED_LANG] = "system"
        }
    }
}
