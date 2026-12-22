package com.amresalehin.emregallery.data.preferences

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.amresalehin.emregallery.data.BrowserSearchEngine
import com.amresalehin.emregallery.data.galleryDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.util.Locale

enum class DownloaderVideoQuality(val id: String, val label: String, val maxHeight: Int) {
    BEST("BEST", "Best Available (Up to 8K)", 0),
    Q8K("8K", "8K Ultra HD (4320p)", 4320),
    Q4K("4K", "4K UHD (2160p)", 2160),
    Q2K("2K", "2K QHD (1440p)", 1440),
    Q1080P("1080P", "1080p Full HD", 1080),
    Q720P("720P", "720p HD", 720),
    Q480P("480P", "480p SD", 480),
    Q360P("360P", "360p Data Saver", 360);

    companion object {
        fun fromId(id: String?): DownloaderVideoQuality =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: BEST
    }
}

enum class DownloaderSubfolderMode(val id: String, val label: String, val description: String) {
    FLAT("FLAT", "Single Folder", "Save all files directly in Downloads/Emre Gallery"),
    BY_DOMAIN("BY_DOMAIN", "By Website Domain", "Group files into subfolders like reddit.com, youtube.com"),
    BY_STACK("BY_STACK", "By Page / Post Title", "Group files into subfolders named after each collection");

    companion object {
        fun fromId(id: String?): DownloaderSubfolderMode =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: FLAT
    }
}

/**
 * Manages persistent customization settings for the Media Downloader subsystem.
 * Synchronizes values to both Jetpack DataStore (for reactive Compose UI Flows)
 * and SharedPreferences (for non-blocking reads in WorkManager and downloader engines).
 */
enum class BraveShieldsBlockingMode(val id: String, val label: String, val description: String) {
    AGGRESSIVE("aggressive", "Aggressive", "Block first-party & third-party trackers, ads, and strict cosmetic elements"),
    STANDARD("standard", "Standard", "Block third-party trackers and ads while preserving site compatibility"),
    DISABLED("disabled", "Disabled", "Allow trackers and ads on all sites");

    companion object {
        fun fromId(id: String?): BraveShieldsBlockingMode =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: STANDARD
    }
}

enum class BraveHttpsUpgradeMode(val id: String, val label: String, val description: String) {
    STRICT("strict", "Strict", "Always upgrade HTTP connections and block insecure fallback"),
    STANDARD("standard", "Standard", "Upgrade HTTP connections to HTTPS whenever possible"),
    DISABLED("disabled", "Disabled", "Do not automatically upgrade HTTP connections");

    companion object {
        fun fromId(id: String?): BraveHttpsUpgradeMode =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: STANDARD
    }
}

enum class BraveCookieBlockingMode(val id: String, val label: String, val description: String) {
    CROSS_SITE("cross_site", "Block cross-site cookies", "Prevent third-party sites from setting tracking cookies"),
    ALL("all", "Block all cookies", "Block all cookies (may break logins on some sites)"),
    DISABLED("disabled", "Allow all cookies", "Allow first-party and third-party cookies");

    companion object {
        fun fromId(id: String?): BraveCookieBlockingMode =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: CROSS_SITE
    }
}

enum class BraveFingerprintingMode(val id: String, val label: String, val description: String) {
    STRICT("strict", "Strict", "Maximum canvas, WebGL, audio, and hardware fingerprinting protection"),
    STANDARD("standard", "Standard", "Randomize fingerprinting signals while keeping sites functional"),
    DISABLED("disabled", "Disabled", "Do not alter browser fingerprinting APIs");

    companion object {
        fun fromId(id: String?): BraveFingerprintingMode =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: STANDARD
    }
}

internal fun resolveBrowserJavaScriptEnabled(
    migrationComplete: Boolean,
    dataStoreValue: Boolean?,
    legacyPreferenceValue: Boolean?
): Boolean = if (migrationComplete) {
    dataStoreValue ?: legacyPreferenceValue ?: true
} else {
    true
}

data class BrowserSettingsSnapshot(
    val searchEngine: BrowserSearchEngine = BrowserSearchEngine.BRAVE,
    val javaScriptEnabled: Boolean = true,
    val adBlockingEnabled: Boolean = true,
    val loadImages: Boolean = true,
    val thirdPartyCookies: Boolean = false,
    val saveHistory: Boolean = true,
    val desktopSiteByDefault: Boolean = false,
    val textZoom: Int = 100,
    val safeBrowsingEnabled: Boolean = true,
    val blockPopups: Boolean = true,
    val blockMixedContent: Boolean = true,
    val allowAutoplay: Boolean = true,
    val pinchZoomEnabled: Boolean = true,
    val homepageUrl: String = "",
    val showShortcuts: Boolean = true,
    val showRecentlyVisited: Boolean = true,
    val darkenWebsites: Boolean = false,
    // Brave Shields & Privacy
    val shieldsBlockingMode: BraveShieldsBlockingMode = BraveShieldsBlockingMode.STANDARD,
    val httpsUpgradeMode: BraveHttpsUpgradeMode = BraveHttpsUpgradeMode.STANDARD,
    val cookieBlockingMode: BraveCookieBlockingMode = BraveCookieBlockingMode.CROSS_SITE,
    val fingerprintingMode: BraveFingerprintingMode = BraveFingerprintingMode.STANDARD,
    val cosmeticFilteringEnabled: Boolean = true,
    val blockCookieConsentNotices: Boolean = true,
    val blockSocialTrackers: Boolean = true,
    val blockTrackingParams: Boolean = true,
    val deAmpEnabled: Boolean = true,
    val sendDoNotTrack: Boolean = true,
    val forgetSiteDataOnClose: Boolean = false,
    val disabledShieldsHosts: Set<String> = emptySet(),
    val enabledFilterLists: Set<String> = DownloaderPreferencesManager.DEFAULT_BRAVE_FILTER_LISTS,
    val customFilterRules: String = "",
    // Brave General, Tabs, Media, Appearance, Accessibility & Site Settings
    val searchSuggestionsEnabled: Boolean = true,
    val closeTabsOnExit: Boolean = false,
    val enableTabGroups: Boolean = true,
    val backgroundPlayEnabled: Boolean = false,
    val blockYouTubeDistractions: Boolean = false,
    val bottomToolbarEnabled: Boolean = false,
    val showShieldsIconInToolbar: Boolean = true,
    val swipeToRefreshEnabled: Boolean = true,
    val forceEnableZoom: Boolean = false,
    val readerModeAvailable: Boolean = true,
    val blockExternalApps: Boolean = false,
    val geolocationEnabled: Boolean = false,
    val cameraMicEnabled: Boolean = false,
    val domStorageEnabled: Boolean = true,
    val privateSearchEngine: BrowserSearchEngine = BrowserSearchEngine.BRAVE,
    val privateBrowsingOnly: Boolean = false,
    val blockSwitchToAppNotices: Boolean = true,
    val blockWebRtcLeaks: Boolean = false,
    val clearDataOnExit: Boolean = false,
    val showHomeButton: Boolean = true,
    val alwaysShowFullUrls: Boolean = false,
    val showBraveStatsOnNtp: Boolean = false,
    val protectedMediaDrmEnabled: Boolean = true,
    val muteSitesByDefault: Boolean = false,
    val preferredLanguage: String = "system"
)

data class DownloaderResultsSettingsSnapshot(
    val minKbFilter: Int = 1,
    val minWidthFilter: Int = 0,
    val minHeightFilter: Int = 0,
    val showSvg: Boolean = false,
    val videoQualityCap: DownloaderVideoQuality = DownloaderVideoQuality.BEST,
    val audioOnlyMode: Boolean = false,
    val searchEngine: BrowserSearchEngine = BrowserSearchEngine.DUCKDUCKGO
)

class DownloaderPreferencesManager(private val context: Context) {

    private val appContext = context.applicationContext
    private val syncPrefs = appContext.getSharedPreferences(SYNC_PREFS_NAME, Context.MODE_PRIVATE)

    val videoQualityCap: Flow<DownloaderVideoQuality> = appContext.galleryDataStore.data.map { prefs ->
        DownloaderVideoQuality.fromId(prefs[KEY_VIDEO_QUALITY] ?: syncPrefs.getString(PREF_VIDEO_QUALITY, "BEST"))
    }.distinctUntilChanged()

    val audioOnlyMode: Flow<Boolean> = appContext.galleryDataStore.data.map { prefs ->
        prefs[KEY_AUDIO_ONLY] ?: syncPrefs.getBoolean(PREF_AUDIO_ONLY, false)
    }.distinctUntilChanged()

    val preferredAudioFormat: Flow<String> = appContext.galleryDataStore.data.map { prefs ->
        prefs[KEY_AUDIO_FORMAT] ?: syncPrefs.getString(PREF_AUDIO_FORMAT, "M4A") ?: "M4A"
    }.distinctUntilChanged()

    val minKbFilter: Flow<Int> = appContext.galleryDataStore.data.map { prefs ->
        (prefs[KEY_MIN_KB] ?: syncPrefs.getInt(PREF_MIN_KB, 1)).coerceAtLeast(0)
    }.distinctUntilChanged()

    val minWidthFilter: Flow<Int> = appContext.galleryDataStore.data.map { prefs ->
        (prefs[KEY_MIN_WIDTH] ?: syncPrefs.getInt(PREF_MIN_WIDTH, 0)).coerceAtLeast(0)
    }.distinctUntilChanged()

    val minHeightFilter: Flow<Int> = appContext.galleryDataStore.data.map { prefs ->
        (prefs[KEY_MIN_HEIGHT] ?: syncPrefs.getInt(PREF_MIN_HEIGHT, 0)).coerceAtLeast(0)
    }.distinctUntilChanged()

    val showSvg: Flow<Boolean> = appContext.galleryDataStore.data.map { prefs ->
        prefs[KEY_SHOW_SVG] ?: syncPrefs.getBoolean(PREF_SHOW_SVG, false)
    }.distinctUntilChanged()

    val subfolderMode: Flow<DownloaderSubfolderMode> = appContext.galleryDataStore.data.map { prefs ->
        DownloaderSubfolderMode.fromId(prefs[KEY_SUBFOLDER_MODE] ?: syncPrefs.getString(PREF_SUBFOLDER_MODE, "FLAT"))
    }.distinctUntilChanged()

    val filenameTemplate: Flow<String> = appContext.galleryDataStore.data.map { prefs ->
        prefs[KEY_FILENAME_TEMPLATE] ?: syncPrefs.getString(PREF_FILENAME_TEMPLATE, DEFAULT_FILENAME_TEMPLATE) ?: DEFAULT_FILENAME_TEMPLATE
    }.distinctUntilChanged()

    val wifiOnlyDownloads: Flow<Boolean> = appContext.galleryDataStore.data.map { prefs ->
        prefs[KEY_WIFI_ONLY] ?: syncPrefs.getBoolean(PREF_WIFI_ONLY, false)
    }.distinctUntilChanged()

    val maxConcurrentDownloads: Flow<Int> = appContext.galleryDataStore.data.map { prefs ->
        (prefs[KEY_MAX_CONCURRENT] ?: syncPrefs.getInt(PREF_MAX_CONCURRENT, 3)).coerceIn(1, 6)
    }.distinctUntilChanged()

    val enabledProviders: Flow<Set<String>> = appContext.galleryDataStore.data.map { prefs ->
        prefs[KEY_ENABLED_PROVIDERS] ?: DEFAULT_PROVIDERS
    }.distinctUntilChanged()

    val searchEngine: Flow<BrowserSearchEngine> = appContext.galleryDataStore.data.map { prefs ->
        val raw = prefs[KEY_SEARCH_ENGINE] ?: syncPrefs.getString(PREF_SEARCH_ENGINE, BrowserSearchEngine.DUCKDUCKGO.name)
        BrowserSearchEngine.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: BrowserSearchEngine.DUCKDUCKGO
    }.distinctUntilChanged()

    // Persistent full-browser preferences. Defaults preserve the current browser behavior.
    val browserJavaScriptEnabled: Flow<Boolean> = appContext.galleryDataStore.data.map { prefs ->
        resolveBrowserJavaScriptEnabled(
            migrationComplete = prefs[KEY_BROWSER_JAVASCRIPT_DEFAULT_MIGRATED] == true,
            dataStoreValue = prefs[KEY_BROWSER_JAVASCRIPT],
            legacyPreferenceValue = syncPrefs.getBoolean(PREF_BROWSER_JAVASCRIPT, true)
        )
    }.distinctUntilChanged()

    val browserAdBlockingEnabled: Flow<Boolean> = appContext.galleryDataStore.data.map { prefs ->
        prefs[KEY_BROWSER_AD_BLOCKING] ?: syncPrefs.getBoolean(PREF_BROWSER_AD_BLOCKING, true)
    }.distinctUntilChanged()

    val browserLoadImages: Flow<Boolean> = appContext.galleryDataStore.data.map { prefs ->
        prefs[KEY_BROWSER_LOAD_IMAGES] ?: syncPrefs.getBoolean(PREF_BROWSER_LOAD_IMAGES, true)
    }.distinctUntilChanged()

    val browserThirdPartyCookies: Flow<Boolean> = appContext.galleryDataStore.data.map { prefs ->
        prefs[KEY_BROWSER_THIRD_PARTY_COOKIES] ?: syncPrefs.getBoolean(PREF_BROWSER_THIRD_PARTY_COOKIES, false)
    }.distinctUntilChanged()

    val browserSaveHistory: Flow<Boolean> = appContext.galleryDataStore.data.map { prefs ->
        prefs[KEY_BROWSER_SAVE_HISTORY] ?: syncPrefs.getBoolean(PREF_BROWSER_SAVE_HISTORY, true)
    }.distinctUntilChanged()

    val browserDesktopSiteByDefault: Flow<Boolean> = appContext.galleryDataStore.data.map { prefs ->
        prefs[KEY_BROWSER_DESKTOP_BY_DEFAULT] ?: syncPrefs.getBoolean(PREF_BROWSER_DESKTOP_BY_DEFAULT, false)
    }.distinctUntilChanged()

    val browserTextZoom: Flow<Int> = appContext.galleryDataStore.data.map { prefs ->
        (prefs[KEY_BROWSER_TEXT_ZOOM] ?: syncPrefs.getInt(PREF_BROWSER_TEXT_ZOOM, 100)).coerceIn(50, 200)
    }.distinctUntilChanged()

    val browserSafeBrowsingEnabled: Flow<Boolean> = appContext.galleryDataStore.data.map { prefs ->
        prefs[KEY_BROWSER_SAFE_BROWSING] ?: syncPrefs.getBoolean(PREF_BROWSER_SAFE_BROWSING, true)
    }.distinctUntilChanged()

    val browserBlockPopups: Flow<Boolean> = appContext.galleryDataStore.data.map { prefs ->
        prefs[KEY_BROWSER_BLOCK_POPUPS] ?: syncPrefs.getBoolean(PREF_BROWSER_BLOCK_POPUPS, true)
    }.distinctUntilChanged()

    val browserBlockMixedContent: Flow<Boolean> = appContext.galleryDataStore.data.map { prefs ->
        prefs[KEY_BROWSER_BLOCK_MIXED_CONTENT] ?: syncPrefs.getBoolean(PREF_BROWSER_BLOCK_MIXED_CONTENT, true)
    }.distinctUntilChanged()

    val browserAllowAutoplay: Flow<Boolean> = appContext.galleryDataStore.data.map { prefs ->
        prefs[KEY_BROWSER_ALLOW_AUTOPLAY] ?: syncPrefs.getBoolean(PREF_BROWSER_ALLOW_AUTOPLAY, true)
    }.distinctUntilChanged()

    val browserPinchZoomEnabled: Flow<Boolean> = appContext.galleryDataStore.data.map { prefs ->
        prefs[KEY_BROWSER_PINCH_ZOOM] ?: syncPrefs.getBoolean(PREF_BROWSER_PINCH_ZOOM, true)
    }.distinctUntilChanged()

    val browserHomepageUrl: Flow<String> = appContext.galleryDataStore.data.map { prefs ->
        prefs[KEY_BROWSER_HOMEPAGE_URL] ?: syncPrefs.getString(PREF_BROWSER_HOMEPAGE_URL, "").orEmpty()
    }.distinctUntilChanged()

    val browserShowShortcuts: Flow<Boolean> = appContext.galleryDataStore.data.map { prefs ->
        prefs[KEY_BROWSER_SHOW_SHORTCUTS] ?: syncPrefs.getBoolean(PREF_BROWSER_SHOW_SHORTCUTS, true)
    }.distinctUntilChanged()

    val browserShowRecentlyVisited: Flow<Boolean> = appContext.galleryDataStore.data.map { prefs ->
        prefs[KEY_BROWSER_SHOW_RECENTLY_VISITED] ?: syncPrefs.getBoolean(PREF_BROWSER_SHOW_RECENTLY_VISITED, true)
    }.distinctUntilChanged()

    val browserDarkenWebsites: Flow<Boolean> = appContext.galleryDataStore.data.map { prefs ->
        prefs[KEY_BROWSER_DARKEN_WEBSITES] ?: syncPrefs.getBoolean(PREF_BROWSER_DARKEN_WEBSITES, false)
    }.distinctUntilChanged()

    /** Single-collector combined snapshot for all Brave browser & Shields settings. */
    val browserSettings: Flow<BrowserSettingsSnapshot> = appContext.galleryDataStore.data.map { prefs ->
        val rawEngine = prefs[KEY_SEARCH_ENGINE] ?: syncPrefs.getString(PREF_SEARCH_ENGINE, BrowserSearchEngine.BRAVE.name)
        val engine = BrowserSearchEngine.entries.firstOrNull { it.name.equals(rawEngine, ignoreCase = true) }
            ?: BrowserSearchEngine.BRAVE
        val adBlocking = prefs[KEY_BROWSER_AD_BLOCKING] ?: syncPrefs.getBoolean(PREF_BROWSER_AD_BLOCKING, true)
        val rawShieldsMode = prefs[KEY_BRAVE_SHIELDS_MODE] ?: syncPrefs.getString(
            PREF_BRAVE_SHIELDS_MODE,
            if (adBlocking) BraveShieldsBlockingMode.STANDARD.id else BraveShieldsBlockingMode.DISABLED.id
        )
        val shieldsMode = BraveShieldsBlockingMode.fromId(rawShieldsMode)
        val thirdParty = prefs[KEY_BROWSER_THIRD_PARTY_COOKIES] ?: syncPrefs.getBoolean(PREF_BROWSER_THIRD_PARTY_COOKIES, false)
        val rawCookieMode = prefs[KEY_BRAVE_COOKIE_MODE] ?: syncPrefs.getString(
            PREF_BRAVE_COOKIE_MODE,
            if (thirdParty) BraveCookieBlockingMode.DISABLED.id else BraveCookieBlockingMode.CROSS_SITE.id
        )
        val cookieMode = BraveCookieBlockingMode.fromId(rawCookieMode)

        BrowserSettingsSnapshot(
            searchEngine = engine,
            javaScriptEnabled = resolveBrowserJavaScriptEnabled(
                migrationComplete = prefs[KEY_BROWSER_JAVASCRIPT_DEFAULT_MIGRATED] == true,
                dataStoreValue = prefs[KEY_BROWSER_JAVASCRIPT],
                legacyPreferenceValue = syncPrefs.getBoolean(PREF_BROWSER_JAVASCRIPT, true)
            ),
            adBlockingEnabled = shieldsMode != BraveShieldsBlockingMode.DISABLED,
            loadImages = prefs[KEY_BROWSER_LOAD_IMAGES] ?: syncPrefs.getBoolean(PREF_BROWSER_LOAD_IMAGES, true),
            thirdPartyCookies = cookieMode == BraveCookieBlockingMode.DISABLED,
            saveHistory = prefs[KEY_BROWSER_SAVE_HISTORY] ?: syncPrefs.getBoolean(PREF_BROWSER_SAVE_HISTORY, true),
            desktopSiteByDefault = prefs[KEY_BROWSER_DESKTOP_BY_DEFAULT] ?: syncPrefs.getBoolean(PREF_BROWSER_DESKTOP_BY_DEFAULT, false),
            textZoom = (prefs[KEY_BROWSER_TEXT_ZOOM] ?: syncPrefs.getInt(PREF_BROWSER_TEXT_ZOOM, 100)).coerceIn(50, 200),
            safeBrowsingEnabled = prefs[KEY_BROWSER_SAFE_BROWSING] ?: syncPrefs.getBoolean(PREF_BROWSER_SAFE_BROWSING, true),
            blockPopups = prefs[KEY_BROWSER_BLOCK_POPUPS] ?: syncPrefs.getBoolean(PREF_BROWSER_BLOCK_POPUPS, true),
            blockMixedContent = prefs[KEY_BROWSER_BLOCK_MIXED_CONTENT] ?: syncPrefs.getBoolean(PREF_BROWSER_BLOCK_MIXED_CONTENT, true),
            allowAutoplay = prefs[KEY_BROWSER_ALLOW_AUTOPLAY] ?: syncPrefs.getBoolean(PREF_BROWSER_ALLOW_AUTOPLAY, true),
            pinchZoomEnabled = prefs[KEY_BROWSER_PINCH_ZOOM] ?: syncPrefs.getBoolean(PREF_BROWSER_PINCH_ZOOM, true),
            homepageUrl = prefs[KEY_BROWSER_HOMEPAGE_URL] ?: syncPrefs.getString(PREF_BROWSER_HOMEPAGE_URL, "").orEmpty(),
            showShortcuts = prefs[KEY_BROWSER_SHOW_SHORTCUTS] ?: syncPrefs.getBoolean(PREF_BROWSER_SHOW_SHORTCUTS, true),
            showRecentlyVisited = prefs[KEY_BROWSER_SHOW_RECENTLY_VISITED] ?: syncPrefs.getBoolean(PREF_BROWSER_SHOW_RECENTLY_VISITED, true),
            darkenWebsites = prefs[KEY_BROWSER_DARKEN_WEBSITES] ?: syncPrefs.getBoolean(PREF_BROWSER_DARKEN_WEBSITES, false),
            shieldsBlockingMode = shieldsMode,
            httpsUpgradeMode = BraveHttpsUpgradeMode.fromId(
                prefs[KEY_BRAVE_HTTPS_UPGRADE] ?: syncPrefs.getString(PREF_BRAVE_HTTPS_UPGRADE, BraveHttpsUpgradeMode.STANDARD.id)
            ),
            cookieBlockingMode = cookieMode,
            fingerprintingMode = BraveFingerprintingMode.fromId(
                prefs[KEY_BRAVE_FINGERPRINTING] ?: syncPrefs.getString(PREF_BRAVE_FINGERPRINTING, BraveFingerprintingMode.STANDARD.id)
            ),
            cosmeticFilteringEnabled = prefs[KEY_BRAVE_COSMETIC_FILTERING] ?: syncPrefs.getBoolean(PREF_BRAVE_COSMETIC_FILTERING, true),
            blockCookieConsentNotices = prefs[KEY_BRAVE_BLOCK_COOKIE_NOTICES] ?: syncPrefs.getBoolean(PREF_BRAVE_BLOCK_COOKIE_NOTICES, true),
            blockSocialTrackers = prefs[KEY_BRAVE_BLOCK_SOCIAL_TRACKERS] ?: syncPrefs.getBoolean(PREF_BRAVE_BLOCK_SOCIAL_TRACKERS, true),
            blockTrackingParams = prefs[KEY_BRAVE_BLOCK_TRACKING_PARAMS] ?: syncPrefs.getBoolean(PREF_BRAVE_BLOCK_TRACKING_PARAMS, true),
            deAmpEnabled = prefs[KEY_BRAVE_DE_AMP] ?: syncPrefs.getBoolean(PREF_BRAVE_DE_AMP, true),
            sendDoNotTrack = prefs[KEY_BRAVE_DO_NOT_TRACK] ?: syncPrefs.getBoolean(PREF_BRAVE_DO_NOT_TRACK, true),
            forgetSiteDataOnClose = prefs[KEY_BRAVE_FORGET_ON_CLOSE] ?: syncPrefs.getBoolean(PREF_BRAVE_FORGET_ON_CLOSE, false),
            disabledShieldsHosts = prefs[KEY_BRAVE_DISABLED_HOSTS] ?: (syncPrefs.getStringSet(PREF_BRAVE_DISABLED_HOSTS, emptySet()) ?: emptySet()),
            enabledFilterLists = prefs[KEY_BRAVE_FILTER_LISTS] ?: (syncPrefs.getStringSet(PREF_BRAVE_FILTER_LISTS, DEFAULT_BRAVE_FILTER_LISTS) ?: DEFAULT_BRAVE_FILTER_LISTS),
            customFilterRules = prefs[KEY_BRAVE_CUSTOM_FILTERS] ?: syncPrefs.getString(PREF_BRAVE_CUSTOM_FILTERS, "").orEmpty(),
            searchSuggestionsEnabled = prefs[KEY_BRAVE_SEARCH_SUGGESTIONS] ?: syncPrefs.getBoolean(PREF_BRAVE_SEARCH_SUGGESTIONS, true),
            closeTabsOnExit = prefs[KEY_BRAVE_CLOSE_TABS_ON_EXIT] ?: syncPrefs.getBoolean(PREF_BRAVE_CLOSE_TABS_ON_EXIT, false),
            enableTabGroups = prefs[KEY_BRAVE_ENABLE_TAB_GROUPS] ?: syncPrefs.getBoolean(PREF_BRAVE_ENABLE_TAB_GROUPS, true),
            backgroundPlayEnabled = prefs[KEY_BRAVE_BACKGROUND_PLAY] ?: syncPrefs.getBoolean(PREF_BRAVE_BACKGROUND_PLAY, false),
            blockYouTubeDistractions = prefs[KEY_BRAVE_BLOCK_YT_DISTRACTIONS] ?: syncPrefs.getBoolean(PREF_BRAVE_BLOCK_YT_DISTRACTIONS, false),
            bottomToolbarEnabled = prefs[KEY_BRAVE_BOTTOM_TOOLBAR] ?: syncPrefs.getBoolean(PREF_BRAVE_BOTTOM_TOOLBAR, false),
            showShieldsIconInToolbar = prefs[KEY_BRAVE_SHOW_SHIELDS_ICON] ?: syncPrefs.getBoolean(PREF_BRAVE_SHOW_SHIELDS_ICON, true),
            swipeToRefreshEnabled = prefs[KEY_BRAVE_SWIPE_TO_REFRESH] ?: syncPrefs.getBoolean(PREF_BRAVE_SWIPE_TO_REFRESH, true),
            forceEnableZoom = prefs[KEY_BRAVE_FORCE_ZOOM] ?: syncPrefs.getBoolean(PREF_BRAVE_FORCE_ZOOM, false),
            readerModeAvailable = prefs[KEY_BRAVE_READER_MODE] ?: syncPrefs.getBoolean(PREF_BRAVE_READER_MODE, true),
            blockExternalApps = prefs[KEY_BRAVE_BLOCK_EXTERNAL_APPS] ?: syncPrefs.getBoolean(PREF_BRAVE_BLOCK_EXTERNAL_APPS, false),
            geolocationEnabled = prefs[KEY_BRAVE_GEOLOCATION] ?: syncPrefs.getBoolean(PREF_BRAVE_GEOLOCATION, false),
            cameraMicEnabled = prefs[KEY_BRAVE_CAMERA_MIC] ?: syncPrefs.getBoolean(PREF_BRAVE_CAMERA_MIC, false),
            domStorageEnabled = prefs[KEY_BRAVE_DOM_STORAGE] ?: syncPrefs.getBoolean(PREF_BRAVE_DOM_STORAGE, true),
            privateSearchEngine = BrowserSearchEngine.entries.firstOrNull {
                it.name.equals(
                    prefs[KEY_BRAVE_PRIVATE_SEARCH_ENGINE] ?: syncPrefs.getString(PREF_BRAVE_PRIVATE_SEARCH_ENGINE, BrowserSearchEngine.BRAVE.name),
                    ignoreCase = true
                )
            } ?: BrowserSearchEngine.BRAVE,
            privateBrowsingOnly = prefs[KEY_BRAVE_PRIVATE_ONLY] ?: syncPrefs.getBoolean(PREF_BRAVE_PRIVATE_ONLY, false),
            blockSwitchToAppNotices = prefs[KEY_BRAVE_BLOCK_SWITCH_APP] ?: syncPrefs.getBoolean(PREF_BRAVE_BLOCK_SWITCH_APP, true),
            blockWebRtcLeaks = prefs[KEY_BRAVE_BLOCK_WEBRTC] ?: syncPrefs.getBoolean(PREF_BRAVE_BLOCK_WEBRTC, false),
            clearDataOnExit = prefs[KEY_BRAVE_CLEAR_ON_EXIT] ?: syncPrefs.getBoolean(PREF_BRAVE_CLEAR_ON_EXIT, false),
            showHomeButton = prefs[KEY_BRAVE_SHOW_HOME_BTN] ?: syncPrefs.getBoolean(PREF_BRAVE_SHOW_HOME_BTN, true),
            alwaysShowFullUrls = prefs[KEY_BRAVE_FULL_URLS] ?: syncPrefs.getBoolean(PREF_BRAVE_FULL_URLS, false),
            showBraveStatsOnNtp = prefs[KEY_BRAVE_SHOW_NTP_STATS] ?: syncPrefs.getBoolean(PREF_BRAVE_SHOW_NTP_STATS, false),
            protectedMediaDrmEnabled = prefs[KEY_BRAVE_PROTECTED_DRM] ?: syncPrefs.getBoolean(PREF_BRAVE_PROTECTED_DRM, true),
            muteSitesByDefault = prefs[KEY_BRAVE_MUTE_BY_DEFAULT] ?: syncPrefs.getBoolean(PREF_BRAVE_MUTE_BY_DEFAULT, false),
            preferredLanguage = prefs[KEY_BRAVE_PREFERRED_LANG] ?: syncPrefs.getString(PREF_BRAVE_PREFERRED_LANG, "system").orEmpty().ifBlank { "system" }
        )
    }.distinctUntilChanged()

    /** Single-collector combined snapshot replacing 7 independent DataStore flows in DownloaderResultsPage. */
    val resultsSettings: Flow<DownloaderResultsSettingsSnapshot> = appContext.galleryDataStore.data.map { prefs ->
        val rawEngine = prefs[KEY_SEARCH_ENGINE] ?: syncPrefs.getString(PREF_SEARCH_ENGINE, BrowserSearchEngine.DUCKDUCKGO.name)
        val engine = BrowserSearchEngine.entries.firstOrNull { it.name.equals(rawEngine, ignoreCase = true) }
            ?: BrowserSearchEngine.DUCKDUCKGO
        DownloaderResultsSettingsSnapshot(
            minKbFilter = (prefs[KEY_MIN_KB] ?: syncPrefs.getInt(PREF_MIN_KB, 1)).coerceAtLeast(0),
            minWidthFilter = (prefs[KEY_MIN_WIDTH] ?: syncPrefs.getInt(PREF_MIN_WIDTH, 0)).coerceAtLeast(0),
            minHeightFilter = (prefs[KEY_MIN_HEIGHT] ?: syncPrefs.getInt(PREF_MIN_HEIGHT, 0)).coerceAtLeast(0),
            showSvg = prefs[KEY_SHOW_SVG] ?: syncPrefs.getBoolean(PREF_SHOW_SVG, false),
            videoQualityCap = DownloaderVideoQuality.fromId(prefs[KEY_VIDEO_QUALITY] ?: syncPrefs.getString(PREF_VIDEO_QUALITY, "BEST")),
            audioOnlyMode = prefs[KEY_AUDIO_ONLY] ?: syncPrefs.getBoolean(PREF_AUDIO_ONLY, false),
            searchEngine = engine
        )
    }.distinctUntilChanged()

    suspend fun setVideoQualityCap(quality: DownloaderVideoQuality) {
        syncPrefs.edit().putString(PREF_VIDEO_QUALITY, quality.id).apply()
        appContext.galleryDataStore.edit { it[KEY_VIDEO_QUALITY] = quality.id }
    }

    suspend fun setAudioOnlyMode(enabled: Boolean) {
        syncPrefs.edit().putBoolean(PREF_AUDIO_ONLY, enabled).apply()
        appContext.galleryDataStore.edit { it[KEY_AUDIO_ONLY] = enabled }
    }

    suspend fun setPreferredAudioFormat(format: String) {
        val clean = format.trim().uppercase(Locale.ROOT).takeIf { it in setOf("M4A", "MP3", "OPUS") } ?: "M4A"
        syncPrefs.edit().putString(PREF_AUDIO_FORMAT, clean).apply()
        appContext.galleryDataStore.edit { it[KEY_AUDIO_FORMAT] = clean }
    }

    suspend fun setMinKbFilter(minKb: Int) {
        val clamped = minKb.coerceIn(0, 50_000)
        syncPrefs.edit().putInt(PREF_MIN_KB, clamped).apply()
        appContext.galleryDataStore.edit { it[KEY_MIN_KB] = clamped }
    }

    suspend fun setMinWidthFilter(minWidth: Int) {
        val clamped = minWidth.coerceIn(0, 3840)
        syncPrefs.edit().putInt(PREF_MIN_WIDTH, clamped).apply()
        appContext.galleryDataStore.edit { it[KEY_MIN_WIDTH] = clamped }
    }

    suspend fun setMinHeightFilter(minHeight: Int) {
        val clamped = minHeight.coerceIn(0, 2160)
        syncPrefs.edit().putInt(PREF_MIN_HEIGHT, clamped).apply()
        appContext.galleryDataStore.edit { it[KEY_MIN_HEIGHT] = clamped }
    }

    suspend fun setShowSvg(show: Boolean) {
        syncPrefs.edit().putBoolean(PREF_SHOW_SVG, show).apply()
        appContext.galleryDataStore.edit { it[KEY_SHOW_SVG] = show }
    }

    suspend fun setSubfolderMode(mode: DownloaderSubfolderMode) {
        syncPrefs.edit().putString(PREF_SUBFOLDER_MODE, mode.id).apply()
        appContext.galleryDataStore.edit { it[KEY_SUBFOLDER_MODE] = mode.id }
    }

    suspend fun setFilenameTemplate(template: String) {
        val clean = template.trim().ifBlank { DEFAULT_FILENAME_TEMPLATE }
        syncPrefs.edit().putString(PREF_FILENAME_TEMPLATE, clean).apply()
        appContext.galleryDataStore.edit { it[KEY_FILENAME_TEMPLATE] = clean }
    }

    suspend fun setWifiOnlyDownloads(wifiOnly: Boolean) {
        syncPrefs.edit().putBoolean(PREF_WIFI_ONLY, wifiOnly).apply()
        appContext.galleryDataStore.edit { it[KEY_WIFI_ONLY] = wifiOnly }
    }

    suspend fun setMaxConcurrentDownloads(maxConcurrent: Int) {
        val clamped = maxConcurrent.coerceIn(1, 6)
        syncPrefs.edit().putInt(PREF_MAX_CONCURRENT, clamped).apply()
        appContext.galleryDataStore.edit { it[KEY_MAX_CONCURRENT] = clamped }
    }

    suspend fun setEnabledProviders(providers: Set<String>) {
        val safe = providers.ifEmpty { setOf("static") }
        appContext.galleryDataStore.edit { it[KEY_ENABLED_PROVIDERS] = safe }
    }

    suspend fun setSearchEngine(engine: BrowserSearchEngine) {
        syncPrefs.edit().putString(PREF_SEARCH_ENGINE, engine.name).apply()
        appContext.galleryDataStore.edit { it[KEY_SEARCH_ENGINE] = engine.name }
    }

    suspend fun setBrowserJavaScriptEnabled(enabled: Boolean) {
        syncPrefs.edit().putBoolean(PREF_BROWSER_JAVASCRIPT, enabled).apply()
        appContext.galleryDataStore.edit { it[KEY_BROWSER_JAVASCRIPT] = enabled }
    }

    /**
     * Old builds could persist JavaScript as disabled. Restore the functional browser default
     * once on upgrade; after this migration the user's explicit JavaScript setting is honored.
     */
    suspend fun migrateBrowserJavaScriptDefaultOnce() {
        var migratedNow = false
        appContext.galleryDataStore.edit { prefs ->
            if (prefs[KEY_BROWSER_JAVASCRIPT_DEFAULT_MIGRATED] != true) {
                prefs[KEY_BROWSER_JAVASCRIPT] = true
                prefs[KEY_BROWSER_JAVASCRIPT_DEFAULT_MIGRATED] = true
                migratedNow = true
            }
        }
        if (migratedNow) {
            syncPrefs.edit().putBoolean(PREF_BROWSER_JAVASCRIPT, true).apply()
        }
    }

    suspend fun setBrowserAdBlockingEnabled(enabled: Boolean) {
        val mode = if (enabled) BraveShieldsBlockingMode.STANDARD else BraveShieldsBlockingMode.DISABLED
        syncPrefs.edit()
            .putBoolean(PREF_BROWSER_AD_BLOCKING, enabled)
            .putString(PREF_BRAVE_SHIELDS_MODE, mode.id)
            .apply()
        appContext.galleryDataStore.edit {
            it[KEY_BROWSER_AD_BLOCKING] = enabled
            it[KEY_BRAVE_SHIELDS_MODE] = mode.id
        }
    }

    suspend fun setBrowserLoadImages(enabled: Boolean) {
        syncPrefs.edit().putBoolean(PREF_BROWSER_LOAD_IMAGES, enabled).apply()
        appContext.galleryDataStore.edit { it[KEY_BROWSER_LOAD_IMAGES] = enabled }
    }

    suspend fun setBrowserThirdPartyCookies(enabled: Boolean) {
        val mode = if (enabled) BraveCookieBlockingMode.DISABLED else BraveCookieBlockingMode.CROSS_SITE
        syncPrefs.edit()
            .putBoolean(PREF_BROWSER_THIRD_PARTY_COOKIES, enabled)
            .putString(PREF_BRAVE_COOKIE_MODE, mode.id)
            .apply()
        appContext.galleryDataStore.edit {
            it[KEY_BROWSER_THIRD_PARTY_COOKIES] = enabled
            it[KEY_BRAVE_COOKIE_MODE] = mode.id
        }
    }

    suspend fun setBrowserSaveHistory(enabled: Boolean) {
        syncPrefs.edit().putBoolean(PREF_BROWSER_SAVE_HISTORY, enabled).apply()
        appContext.galleryDataStore.edit { it[KEY_BROWSER_SAVE_HISTORY] = enabled }
    }

    suspend fun setBrowserDesktopSiteByDefault(enabled: Boolean) {
        syncPrefs.edit().putBoolean(PREF_BROWSER_DESKTOP_BY_DEFAULT, enabled).apply()
        appContext.galleryDataStore.edit { it[KEY_BROWSER_DESKTOP_BY_DEFAULT] = enabled }
    }

    suspend fun setBrowserTextZoom(zoom: Int) {
        val clamped = zoom.coerceIn(50, 200)
        syncPrefs.edit().putInt(PREF_BROWSER_TEXT_ZOOM, clamped).apply()
        appContext.galleryDataStore.edit { it[KEY_BROWSER_TEXT_ZOOM] = clamped }
    }

    suspend fun setBrowserSafeBrowsingEnabled(enabled: Boolean) {
        syncPrefs.edit().putBoolean(PREF_BROWSER_SAFE_BROWSING, enabled).apply()
        appContext.galleryDataStore.edit { it[KEY_BROWSER_SAFE_BROWSING] = enabled }
    }

    suspend fun setBrowserBlockPopups(enabled: Boolean) {
        syncPrefs.edit().putBoolean(PREF_BROWSER_BLOCK_POPUPS, enabled).apply()
        appContext.galleryDataStore.edit { it[KEY_BROWSER_BLOCK_POPUPS] = enabled }
    }

    suspend fun setBrowserBlockMixedContent(enabled: Boolean) {
        syncPrefs.edit().putBoolean(PREF_BROWSER_BLOCK_MIXED_CONTENT, enabled).apply()
        appContext.galleryDataStore.edit { it[KEY_BROWSER_BLOCK_MIXED_CONTENT] = enabled }
    }

    suspend fun setBrowserAllowAutoplay(enabled: Boolean) {
        syncPrefs.edit().putBoolean(PREF_BROWSER_ALLOW_AUTOPLAY, enabled).apply()
        appContext.galleryDataStore.edit { it[KEY_BROWSER_ALLOW_AUTOPLAY] = enabled }
    }

    suspend fun setBrowserPinchZoomEnabled(enabled: Boolean) {
        syncPrefs.edit().putBoolean(PREF_BROWSER_PINCH_ZOOM, enabled).apply()
        appContext.galleryDataStore.edit { it[KEY_BROWSER_PINCH_ZOOM] = enabled }
    }

    suspend fun setBrowserHomepageUrl(url: String) {
        val clean = url.trim().take(2048)
        syncPrefs.edit().putString(PREF_BROWSER_HOMEPAGE_URL, clean).apply()
        appContext.galleryDataStore.edit { it[KEY_BROWSER_HOMEPAGE_URL] = clean }
    }

    suspend fun setBrowserShowShortcuts(enabled: Boolean) {
        syncPrefs.edit().putBoolean(PREF_BROWSER_SHOW_SHORTCUTS, enabled).apply()
        appContext.galleryDataStore.edit { it[KEY_BROWSER_SHOW_SHORTCUTS] = enabled }
    }

    suspend fun setBrowserShowRecentlyVisited(enabled: Boolean) {
        syncPrefs.edit().putBoolean(PREF_BROWSER_SHOW_RECENTLY_VISITED, enabled).apply()
        appContext.galleryDataStore.edit { it[KEY_BROWSER_SHOW_RECENTLY_VISITED] = enabled }
    }

    suspend fun setBrowserDarkenWebsites(enabled: Boolean) {
        syncPrefs.edit().putBoolean(PREF_BROWSER_DARKEN_WEBSITES, enabled).apply()
        appContext.galleryDataStore.edit { it[KEY_BROWSER_DARKEN_WEBSITES] = enabled }
    }

    suspend fun setBraveShieldsBlockingMode(mode: BraveShieldsBlockingMode) {
        val enabled = mode != BraveShieldsBlockingMode.DISABLED
        syncPrefs.edit()
            .putString(PREF_BRAVE_SHIELDS_MODE, mode.id)
            .putBoolean(PREF_BROWSER_AD_BLOCKING, enabled)
            .apply()
        appContext.galleryDataStore.edit {
            it[KEY_BRAVE_SHIELDS_MODE] = mode.id
            it[KEY_BROWSER_AD_BLOCKING] = enabled
        }
    }

    suspend fun setBraveHttpsUpgradeMode(mode: BraveHttpsUpgradeMode) {
        syncPrefs.edit().putString(PREF_BRAVE_HTTPS_UPGRADE, mode.id).apply()
        appContext.galleryDataStore.edit { it[KEY_BRAVE_HTTPS_UPGRADE] = mode.id }
    }

    suspend fun setBraveCookieBlockingMode(mode: BraveCookieBlockingMode) {
        val allowThirdParty = mode == BraveCookieBlockingMode.DISABLED
        syncPrefs.edit()
            .putString(PREF_BRAVE_COOKIE_MODE, mode.id)
            .putBoolean(PREF_BROWSER_THIRD_PARTY_COOKIES, allowThirdParty)
            .apply()
        appContext.galleryDataStore.edit {
            it[KEY_BRAVE_COOKIE_MODE] = mode.id
            it[KEY_BROWSER_THIRD_PARTY_COOKIES] = allowThirdParty
        }
    }

    suspend fun setBraveFingerprintingMode(mode: BraveFingerprintingMode) {
        syncPrefs.edit().putString(PREF_BRAVE_FINGERPRINTING, mode.id).apply()
        appContext.galleryDataStore.edit { it[KEY_BRAVE_FINGERPRINTING] = mode.id }
    }

    suspend fun setBraveCosmeticFilteringEnabled(enabled: Boolean) {
        syncPrefs.edit().putBoolean(PREF_BRAVE_COSMETIC_FILTERING, enabled).apply()
        appContext.galleryDataStore.edit { it[KEY_BRAVE_COSMETIC_FILTERING] = enabled }
    }

    suspend fun setBraveBlockCookieConsentNotices(enabled: Boolean) {
        syncPrefs.edit().putBoolean(PREF_BRAVE_BLOCK_COOKIE_NOTICES, enabled).apply()
        appContext.galleryDataStore.edit { it[KEY_BRAVE_BLOCK_COOKIE_NOTICES] = enabled }
    }

    suspend fun setBraveBlockSocialTrackers(enabled: Boolean) {
        syncPrefs.edit().putBoolean(PREF_BRAVE_BLOCK_SOCIAL_TRACKERS, enabled).apply()
        appContext.galleryDataStore.edit { it[KEY_BRAVE_BLOCK_SOCIAL_TRACKERS] = enabled }
    }

    suspend fun setBraveBlockTrackingParams(enabled: Boolean) {
        syncPrefs.edit().putBoolean(PREF_BRAVE_BLOCK_TRACKING_PARAMS, enabled).apply()
        appContext.galleryDataStore.edit { it[KEY_BRAVE_BLOCK_TRACKING_PARAMS] = enabled }
    }

    suspend fun setBraveDeAmpEnabled(enabled: Boolean) {
        syncPrefs.edit().putBoolean(PREF_BRAVE_DE_AMP, enabled).apply()
        appContext.galleryDataStore.edit { it[KEY_BRAVE_DE_AMP] = enabled }
    }

    suspend fun setBraveSendDoNotTrack(enabled: Boolean) {
        syncPrefs.edit().putBoolean(PREF_BRAVE_DO_NOT_TRACK, enabled).apply()
        appContext.galleryDataStore.edit { it[KEY_BRAVE_DO_NOT_TRACK] = enabled }
    }

    suspend fun setBraveForgetSiteDataOnClose(enabled: Boolean) {
        syncPrefs.edit().putBoolean(PREF_BRAVE_FORGET_ON_CLOSE, enabled).apply()
        appContext.galleryDataStore.edit { it[KEY_BRAVE_FORGET_ON_CLOSE] = enabled }
    }

    suspend fun setBraveShieldsEnabledForHost(host: String, shieldsUp: Boolean) {
        val clean = host.trim().lowercase(Locale.ROOT).removePrefix("www.")
        if (clean.isBlank()) return
        appContext.galleryDataStore.edit { prefs ->
            val current = (prefs[KEY_BRAVE_DISABLED_HOSTS] ?: emptySet()).toMutableSet()
            if (shieldsUp) current.remove(clean) else current.add(clean)
            prefs[KEY_BRAVE_DISABLED_HOSTS] = current
            syncPrefs.edit().putStringSet(PREF_BRAVE_DISABLED_HOSTS, current.toSet()).apply()
        }
    }

    suspend fun clearBraveDisabledShieldsHosts() {
        syncPrefs.edit().putStringSet(PREF_BRAVE_DISABLED_HOSTS, emptySet()).apply()
        appContext.galleryDataStore.edit { it[KEY_BRAVE_DISABLED_HOSTS] = emptySet() }
    }

    suspend fun setBraveEnabledFilterLists(lists: Set<String>) {
        syncPrefs.edit().putStringSet(PREF_BRAVE_FILTER_LISTS, lists).apply()
        appContext.galleryDataStore.edit { it[KEY_BRAVE_FILTER_LISTS] = lists }
    }

    suspend fun setBraveCustomFilterRules(rules: String) {
        val clean = rules.take(65_536)
        syncPrefs.edit().putString(PREF_BRAVE_CUSTOM_FILTERS, clean).apply()
        appContext.galleryDataStore.edit { it[KEY_BRAVE_CUSTOM_FILTERS] = clean }
    }

    suspend fun setBraveSearchSuggestionsEnabled(enabled: Boolean) {
        syncPrefs.edit().putBoolean(PREF_BRAVE_SEARCH_SUGGESTIONS, enabled).apply()
        appContext.galleryDataStore.edit { it[KEY_BRAVE_SEARCH_SUGGESTIONS] = enabled }
    }

    suspend fun setBraveCloseTabsOnExit(enabled: Boolean) {
        syncPrefs.edit().putBoolean(PREF_BRAVE_CLOSE_TABS_ON_EXIT, enabled).apply()
        appContext.galleryDataStore.edit { it[KEY_BRAVE_CLOSE_TABS_ON_EXIT] = enabled }
    }

    suspend fun setBraveEnableTabGroups(enabled: Boolean) {
        syncPrefs.edit().putBoolean(PREF_BRAVE_ENABLE_TAB_GROUPS, enabled).apply()
        appContext.galleryDataStore.edit { it[KEY_BRAVE_ENABLE_TAB_GROUPS] = enabled }
    }

    suspend fun setBraveBackgroundPlayEnabled(enabled: Boolean) {
        syncPrefs.edit().putBoolean(PREF_BRAVE_BACKGROUND_PLAY, enabled).apply()
        appContext.galleryDataStore.edit { it[KEY_BRAVE_BACKGROUND_PLAY] = enabled }
    }

    suspend fun setBraveBlockYouTubeDistractions(enabled: Boolean) {
        syncPrefs.edit().putBoolean(PREF_BRAVE_BLOCK_YT_DISTRACTIONS, enabled).apply()
        appContext.galleryDataStore.edit { it[KEY_BRAVE_BLOCK_YT_DISTRACTIONS] = enabled }
    }

    suspend fun setBraveBottomToolbarEnabled(enabled: Boolean) {
        syncPrefs.edit().putBoolean(PREF_BRAVE_BOTTOM_TOOLBAR, enabled).apply()
        appContext.galleryDataStore.edit { it[KEY_BRAVE_BOTTOM_TOOLBAR] = enabled }
    }

    suspend fun setBraveShowShieldsIconInToolbar(enabled: Boolean) {
        syncPrefs.edit().putBoolean(PREF_BRAVE_SHOW_SHIELDS_ICON, enabled).apply()
        appContext.galleryDataStore.edit { it[KEY_BRAVE_SHOW_SHIELDS_ICON] = enabled }
    }

    suspend fun setBraveSwipeToRefreshEnabled(enabled: Boolean) {
        syncPrefs.edit().putBoolean(PREF_BRAVE_SWIPE_TO_REFRESH, enabled).apply()
        appContext.galleryDataStore.edit { it[KEY_BRAVE_SWIPE_TO_REFRESH] = enabled }
    }

    suspend fun setBraveForceEnableZoom(enabled: Boolean) {
        syncPrefs.edit().putBoolean(PREF_BRAVE_FORCE_ZOOM, enabled).apply()
        appContext.galleryDataStore.edit { it[KEY_BRAVE_FORCE_ZOOM] = enabled }
    }

    suspend fun setBraveReaderModeAvailable(enabled: Boolean) {
        syncPrefs.edit().putBoolean(PREF_BRAVE_READER_MODE, enabled).apply()
        appContext.galleryDataStore.edit { it[KEY_BRAVE_READER_MODE] = enabled }
    }

    suspend fun setBraveBlockExternalApps(enabled: Boolean) {
        syncPrefs.edit().putBoolean(PREF_BRAVE_BLOCK_EXTERNAL_APPS, enabled).apply()
        appContext.galleryDataStore.edit { it[KEY_BRAVE_BLOCK_EXTERNAL_APPS] = enabled }
    }

    suspend fun setBraveGeolocationEnabled(enabled: Boolean) {
        syncPrefs.edit().putBoolean(PREF_BRAVE_GEOLOCATION, enabled).apply()
        appContext.galleryDataStore.edit { it[KEY_BRAVE_GEOLOCATION] = enabled }
    }

    suspend fun setBraveCameraMicEnabled(enabled: Boolean) {
        syncPrefs.edit().putBoolean(PREF_BRAVE_CAMERA_MIC, enabled).apply()
        appContext.galleryDataStore.edit { it[KEY_BRAVE_CAMERA_MIC] = enabled }
    }

    suspend fun setBraveDomStorageEnabled(enabled: Boolean) {
        syncPrefs.edit().putBoolean(PREF_BRAVE_DOM_STORAGE, enabled).apply()
        appContext.galleryDataStore.edit { it[KEY_BRAVE_DOM_STORAGE] = enabled }
    }

    suspend fun setBravePrivateSearchEngine(engine: BrowserSearchEngine) {
        syncPrefs.edit().putString(PREF_BRAVE_PRIVATE_SEARCH_ENGINE, engine.name).apply()
        appContext.galleryDataStore.edit { it[KEY_BRAVE_PRIVATE_SEARCH_ENGINE] = engine.name }
    }

    suspend fun setBravePrivateBrowsingOnly(enabled: Boolean) {
        syncPrefs.edit().putBoolean(PREF_BRAVE_PRIVATE_ONLY, enabled).apply()
        appContext.galleryDataStore.edit { it[KEY_BRAVE_PRIVATE_ONLY] = enabled }
    }

    suspend fun setBraveBlockSwitchToAppNotices(enabled: Boolean) {
        syncPrefs.edit().putBoolean(PREF_BRAVE_BLOCK_SWITCH_APP, enabled).apply()
        appContext.galleryDataStore.edit { it[KEY_BRAVE_BLOCK_SWITCH_APP] = enabled }
    }

    suspend fun setBraveBlockWebRtcLeaks(enabled: Boolean) {
        syncPrefs.edit().putBoolean(PREF_BRAVE_BLOCK_WEBRTC, enabled).apply()
        appContext.galleryDataStore.edit { it[KEY_BRAVE_BLOCK_WEBRTC] = enabled }
    }

    suspend fun setBraveClearDataOnExit(enabled: Boolean) {
        syncPrefs.edit().putBoolean(PREF_BRAVE_CLEAR_ON_EXIT, enabled).apply()
        appContext.galleryDataStore.edit { it[KEY_BRAVE_CLEAR_ON_EXIT] = enabled }
    }

    suspend fun setBraveShowHomeButton(enabled: Boolean) {
        syncPrefs.edit().putBoolean(PREF_BRAVE_SHOW_HOME_BTN, enabled).apply()
        appContext.galleryDataStore.edit { it[KEY_BRAVE_SHOW_HOME_BTN] = enabled }
    }

    suspend fun setBraveAlwaysShowFullUrls(enabled: Boolean) {
        syncPrefs.edit().putBoolean(PREF_BRAVE_FULL_URLS, enabled).apply()
        appContext.galleryDataStore.edit { it[KEY_BRAVE_FULL_URLS] = enabled }
    }

    suspend fun setBraveShowStatsOnNtp(enabled: Boolean) {
        syncPrefs.edit().putBoolean(PREF_BRAVE_SHOW_NTP_STATS, enabled).apply()
        appContext.galleryDataStore.edit { it[KEY_BRAVE_SHOW_NTP_STATS] = enabled }
    }

    suspend fun setBraveProtectedMediaDrmEnabled(enabled: Boolean) {
        syncPrefs.edit().putBoolean(PREF_BRAVE_PROTECTED_DRM, enabled).apply()
        appContext.galleryDataStore.edit { it[KEY_BRAVE_PROTECTED_DRM] = enabled }
    }

    suspend fun setBraveMuteSitesByDefault(enabled: Boolean) {
        syncPrefs.edit().putBoolean(PREF_BRAVE_MUTE_BY_DEFAULT, enabled).apply()
        appContext.galleryDataStore.edit { it[KEY_BRAVE_MUTE_BY_DEFAULT] = enabled }
    }

    suspend fun setBravePreferredLanguage(langTag: String) {
        val clean = langTag.trim().ifBlank { "system" }
        syncPrefs.edit().putString(PREF_BRAVE_PREFERRED_LANG, clean).apply()
        appContext.galleryDataStore.edit { it[KEY_BRAVE_PREFERRED_LANG] = clean }
    }

    suspend fun resetBrowserSettingsToDefaults() {
        syncPrefs.edit()
            .putString(PREF_SEARCH_ENGINE, BrowserSearchEngine.BRAVE.name)
            .putBoolean(PREF_BROWSER_JAVASCRIPT, true)
            .putBoolean(PREF_BROWSER_AD_BLOCKING, true)
            .putBoolean(PREF_BROWSER_LOAD_IMAGES, true)
            .putBoolean(PREF_BROWSER_THIRD_PARTY_COOKIES, false)
            .putBoolean(PREF_BROWSER_SAVE_HISTORY, true)
            .putBoolean(PREF_BROWSER_DESKTOP_BY_DEFAULT, false)
            .putInt(PREF_BROWSER_TEXT_ZOOM, 100)
            .putBoolean(PREF_BROWSER_SAFE_BROWSING, true)
            .putBoolean(PREF_BROWSER_BLOCK_POPUPS, true)
            .putBoolean(PREF_BROWSER_BLOCK_MIXED_CONTENT, true)
            .putBoolean(PREF_BROWSER_ALLOW_AUTOPLAY, true)
            .putBoolean(PREF_BROWSER_PINCH_ZOOM, true)
            .putString(PREF_BROWSER_HOMEPAGE_URL, "")
            .putBoolean(PREF_BROWSER_SHOW_SHORTCUTS, true)
            .putBoolean(PREF_BROWSER_SHOW_RECENTLY_VISITED, true)
            .putBoolean(PREF_BROWSER_DARKEN_WEBSITES, false)
            .putString(PREF_BRAVE_SHIELDS_MODE, BraveShieldsBlockingMode.STANDARD.id)
            .putString(PREF_BRAVE_HTTPS_UPGRADE, BraveHttpsUpgradeMode.STANDARD.id)
            .putString(PREF_BRAVE_COOKIE_MODE, BraveCookieBlockingMode.CROSS_SITE.id)
            .putString(PREF_BRAVE_FINGERPRINTING, BraveFingerprintingMode.STANDARD.id)
            .putBoolean(PREF_BRAVE_COSMETIC_FILTERING, true)
            .putBoolean(PREF_BRAVE_BLOCK_COOKIE_NOTICES, true)
            .putBoolean(PREF_BRAVE_BLOCK_SOCIAL_TRACKERS, true)
            .putBoolean(PREF_BRAVE_BLOCK_TRACKING_PARAMS, true)
            .putBoolean(PREF_BRAVE_DE_AMP, true)
            .putBoolean(PREF_BRAVE_DO_NOT_TRACK, true)
            .putBoolean(PREF_BRAVE_FORGET_ON_CLOSE, false)
            .putStringSet(PREF_BRAVE_DISABLED_HOSTS, emptySet())
            .putStringSet(PREF_BRAVE_FILTER_LISTS, DEFAULT_BRAVE_FILTER_LISTS)
            .putString(PREF_BRAVE_CUSTOM_FILTERS, "")
            .putBoolean(PREF_BRAVE_SEARCH_SUGGESTIONS, true)
            .putBoolean(PREF_BRAVE_CLOSE_TABS_ON_EXIT, false)
            .putBoolean(PREF_BRAVE_ENABLE_TAB_GROUPS, true)
            .putBoolean(PREF_BRAVE_BACKGROUND_PLAY, false)
            .putBoolean(PREF_BRAVE_BLOCK_YT_DISTRACTIONS, false)
            .putBoolean(PREF_BRAVE_BOTTOM_TOOLBAR, false)
            .putBoolean(PREF_BRAVE_SHOW_SHIELDS_ICON, true)
            .putBoolean(PREF_BRAVE_SWIPE_TO_REFRESH, true)
            .putBoolean(PREF_BRAVE_FORCE_ZOOM, false)
            .putBoolean(PREF_BRAVE_READER_MODE, true)
            .putBoolean(PREF_BRAVE_BLOCK_EXTERNAL_APPS, false)
            .putBoolean(PREF_BRAVE_GEOLOCATION, false)
            .putBoolean(PREF_BRAVE_CAMERA_MIC, false)
            .putBoolean(PREF_BRAVE_DOM_STORAGE, true)
            .putString(PREF_BRAVE_PRIVATE_SEARCH_ENGINE, BrowserSearchEngine.BRAVE.name)
            .putBoolean(PREF_BRAVE_PRIVATE_ONLY, false)
            .putBoolean(PREF_BRAVE_BLOCK_SWITCH_APP, true)
            .putBoolean(PREF_BRAVE_BLOCK_WEBRTC, false)
            .putBoolean(PREF_BRAVE_CLEAR_ON_EXIT, false)
            .putBoolean(PREF_BRAVE_SHOW_HOME_BTN, true)
            .putBoolean(PREF_BRAVE_FULL_URLS, false)
            .putBoolean(PREF_BRAVE_SHOW_NTP_STATS, false)
            .putBoolean(PREF_BRAVE_PROTECTED_DRM, true)
            .putBoolean(PREF_BRAVE_MUTE_BY_DEFAULT, false)
            .putString(PREF_BRAVE_PREFERRED_LANG, "system")
            .apply()
        appContext.galleryDataStore.edit {
            it[KEY_SEARCH_ENGINE] = BrowserSearchEngine.BRAVE.name
            it[KEY_BROWSER_JAVASCRIPT] = true
            it[KEY_BROWSER_AD_BLOCKING] = true
            it[KEY_BROWSER_LOAD_IMAGES] = true
            it[KEY_BROWSER_THIRD_PARTY_COOKIES] = false
            it[KEY_BROWSER_SAVE_HISTORY] = true
            it[KEY_BROWSER_DESKTOP_BY_DEFAULT] = false
            it[KEY_BROWSER_TEXT_ZOOM] = 100
            it[KEY_BROWSER_SAFE_BROWSING] = true
            it[KEY_BROWSER_BLOCK_POPUPS] = true
            it[KEY_BROWSER_BLOCK_MIXED_CONTENT] = true
            it[KEY_BROWSER_ALLOW_AUTOPLAY] = true
            it[KEY_BROWSER_PINCH_ZOOM] = true
            it[KEY_BROWSER_HOMEPAGE_URL] = ""
            it[KEY_BROWSER_SHOW_SHORTCUTS] = true
            it[KEY_BROWSER_SHOW_RECENTLY_VISITED] = true
            it[KEY_BROWSER_DARKEN_WEBSITES] = false
            it[KEY_BRAVE_SHIELDS_MODE] = BraveShieldsBlockingMode.STANDARD.id
            it[KEY_BRAVE_HTTPS_UPGRADE] = BraveHttpsUpgradeMode.STANDARD.id
            it[KEY_BRAVE_COOKIE_MODE] = BraveCookieBlockingMode.CROSS_SITE.id
            it[KEY_BRAVE_FINGERPRINTING] = BraveFingerprintingMode.STANDARD.id
            it[KEY_BRAVE_COSMETIC_FILTERING] = true
            it[KEY_BRAVE_BLOCK_COOKIE_NOTICES] = true
            it[KEY_BRAVE_BLOCK_SOCIAL_TRACKERS] = true
            it[KEY_BRAVE_BLOCK_TRACKING_PARAMS] = true
            it[KEY_BRAVE_DE_AMP] = true
            it[KEY_BRAVE_DO_NOT_TRACK] = true
            it[KEY_BRAVE_FORGET_ON_CLOSE] = false
            it[KEY_BRAVE_DISABLED_HOSTS] = emptySet()
            it[KEY_BRAVE_FILTER_LISTS] = DEFAULT_BRAVE_FILTER_LISTS
            it[KEY_BRAVE_CUSTOM_FILTERS] = ""
            it[KEY_BRAVE_SEARCH_SUGGESTIONS] = true
            it[KEY_BRAVE_CLOSE_TABS_ON_EXIT] = false
            it[KEY_BRAVE_ENABLE_TAB_GROUPS] = true
            it[KEY_BRAVE_BACKGROUND_PLAY] = false
            it[KEY_BRAVE_BLOCK_YT_DISTRACTIONS] = false
            it[KEY_BRAVE_BOTTOM_TOOLBAR] = false
            it[KEY_BRAVE_SHOW_SHIELDS_ICON] = true
            it[KEY_BRAVE_SWIPE_TO_REFRESH] = true
            it[KEY_BRAVE_FORCE_ZOOM] = false
            it[KEY_BRAVE_READER_MODE] = true
            it[KEY_BRAVE_BLOCK_EXTERNAL_APPS] = false
            it[KEY_BRAVE_GEOLOCATION] = false
            it[KEY_BRAVE_CAMERA_MIC] = false
            it[KEY_BRAVE_DOM_STORAGE] = true
            it[KEY_BRAVE_PRIVATE_SEARCH_ENGINE] = BrowserSearchEngine.BRAVE.name
            it[KEY_BRAVE_PRIVATE_ONLY] = false
            it[KEY_BRAVE_BLOCK_SWITCH_APP] = true
            it[KEY_BRAVE_BLOCK_WEBRTC] = false
            it[KEY_BRAVE_CLEAR_ON_EXIT] = false
            it[KEY_BRAVE_SHOW_HOME_BTN] = true
            it[KEY_BRAVE_FULL_URLS] = false
            it[KEY_BRAVE_SHOW_NTP_STATS] = false
            it[KEY_BRAVE_PROTECTED_DRM] = true
            it[KEY_BRAVE_MUTE_BY_DEFAULT] = false
            it[KEY_BRAVE_PREFERRED_LANG] = "system"
        }
    }

    companion object {
        const val SYNC_PREFS_NAME = "emre_downloader_prefs"
        const val DEFAULT_FILENAME_TEMPLATE = "{title}_{hash}"
        val DEFAULT_PROVIDERS = setOf("gallery-dl", "yt-dlp", "static", "browser")
        val DEFAULT_BRAVE_FILTER_LISTS = setOf(
            "easylist",
            "easyprivacy",
            "brave_specific",
            "ublock_filters",
            "cookie_notices",
            "social_trackers",
            "annoyances"
        )

        private const val PREF_VIDEO_QUALITY = "video_quality_cap"
        private const val PREF_AUDIO_ONLY = "audio_only_mode"
        private const val PREF_AUDIO_FORMAT = "preferred_audio_format"
        private const val PREF_MIN_KB = "min_kb_filter"
        private const val PREF_MIN_WIDTH = "min_width_filter"
        private const val PREF_MIN_HEIGHT = "min_height_filter"
        private const val PREF_SHOW_SVG = "show_svg"
        private const val PREF_SUBFOLDER_MODE = "subfolder_mode"
        private const val PREF_FILENAME_TEMPLATE = "filename_template"
        private const val PREF_WIFI_ONLY = "wifi_only_downloads"
        private const val PREF_MAX_CONCURRENT = "max_concurrent_downloads"
        private const val PREF_SEARCH_ENGINE = "browser_search_engine"
        private const val PREF_BROWSER_JAVASCRIPT = "browser_javascript_enabled"
        private const val PREF_BROWSER_AD_BLOCKING = "browser_ad_blocking_enabled"
        private const val PREF_BROWSER_LOAD_IMAGES = "browser_load_images"
        private const val PREF_BROWSER_THIRD_PARTY_COOKIES = "browser_third_party_cookies"
        private const val PREF_BROWSER_SAVE_HISTORY = "browser_save_history"
        private const val PREF_BROWSER_DESKTOP_BY_DEFAULT = "browser_desktop_site_by_default"
        private const val PREF_BROWSER_TEXT_ZOOM = "browser_text_zoom"
        private const val PREF_BROWSER_SAFE_BROWSING = "browser_safe_browsing"
        private const val PREF_BROWSER_BLOCK_POPUPS = "browser_block_popups"
        private const val PREF_BROWSER_BLOCK_MIXED_CONTENT = "browser_block_mixed_content"
        private const val PREF_BROWSER_ALLOW_AUTOPLAY = "browser_allow_autoplay"
        private const val PREF_BROWSER_PINCH_ZOOM = "browser_pinch_zoom"
        private const val PREF_BROWSER_HOMEPAGE_URL = "browser_homepage_url"
        private const val PREF_BROWSER_SHOW_SHORTCUTS = "browser_show_shortcuts"
        private const val PREF_BROWSER_SHOW_RECENTLY_VISITED = "browser_show_recently_visited"
        private const val PREF_BROWSER_DARKEN_WEBSITES = "browser_darken_websites"
        private const val PREF_BRAVE_SHIELDS_MODE = "brave_shields_mode"
        private const val PREF_BRAVE_HTTPS_UPGRADE = "brave_https_upgrade"
        private const val PREF_BRAVE_COOKIE_MODE = "brave_cookie_mode"
        private const val PREF_BRAVE_FINGERPRINTING = "brave_fingerprinting"
        private const val PREF_BRAVE_COSMETIC_FILTERING = "brave_cosmetic_filtering"
        private const val PREF_BRAVE_BLOCK_COOKIE_NOTICES = "brave_block_cookie_notices"
        private const val PREF_BRAVE_BLOCK_SOCIAL_TRACKERS = "brave_block_social_trackers"
        private const val PREF_BRAVE_BLOCK_TRACKING_PARAMS = "brave_block_tracking_params"
        private const val PREF_BRAVE_DE_AMP = "brave_de_amp"
        private const val PREF_BRAVE_DO_NOT_TRACK = "brave_do_not_track"
        private const val PREF_BRAVE_FORGET_ON_CLOSE = "brave_forget_on_close"
        private const val PREF_BRAVE_DISABLED_HOSTS = "brave_disabled_hosts"
        private const val PREF_BRAVE_FILTER_LISTS = "brave_filter_lists"
        private const val PREF_BRAVE_CUSTOM_FILTERS = "brave_custom_filters"
        private const val PREF_BRAVE_SEARCH_SUGGESTIONS = "brave_search_suggestions"
        private const val PREF_BRAVE_CLOSE_TABS_ON_EXIT = "brave_close_tabs_on_exit"
        private const val PREF_BRAVE_ENABLE_TAB_GROUPS = "brave_enable_tab_groups"
        private const val PREF_BRAVE_BACKGROUND_PLAY = "brave_background_play"
        private const val PREF_BRAVE_BLOCK_YT_DISTRACTIONS = "brave_block_yt_distractions"
        private const val PREF_BRAVE_BOTTOM_TOOLBAR = "brave_bottom_toolbar"
        private const val PREF_BRAVE_SHOW_SHIELDS_ICON = "brave_show_shields_icon"
        private const val PREF_BRAVE_SWIPE_TO_REFRESH = "brave_swipe_to_refresh"
        private const val PREF_BRAVE_FORCE_ZOOM = "brave_force_zoom"
        private const val PREF_BRAVE_READER_MODE = "brave_reader_mode"
        private const val PREF_BRAVE_BLOCK_EXTERNAL_APPS = "brave_block_external_apps"
        private const val PREF_BRAVE_GEOLOCATION = "brave_geolocation"
        private const val PREF_BRAVE_CAMERA_MIC = "brave_camera_mic"
        private const val PREF_BRAVE_DOM_STORAGE = "brave_dom_storage"
        private const val PREF_BRAVE_PRIVATE_SEARCH_ENGINE = "brave_private_search_engine"
        private const val PREF_BRAVE_PRIVATE_ONLY = "brave_private_only"
        private const val PREF_BRAVE_BLOCK_SWITCH_APP = "brave_block_switch_app"
        private const val PREF_BRAVE_BLOCK_WEBRTC = "brave_block_webrtc"
        private const val PREF_BRAVE_CLEAR_ON_EXIT = "brave_clear_on_exit"
        private const val PREF_BRAVE_SHOW_HOME_BTN = "brave_show_home_btn"
        private const val PREF_BRAVE_FULL_URLS = "brave_full_urls"
        private const val PREF_BRAVE_SHOW_NTP_STATS = "brave_show_ntp_stats"
        private const val PREF_BRAVE_PROTECTED_DRM = "brave_protected_drm"
        private const val PREF_BRAVE_MUTE_BY_DEFAULT = "brave_mute_by_default"
        private const val PREF_BRAVE_PREFERRED_LANG = "brave_preferred_lang"

        private val KEY_VIDEO_QUALITY = stringPreferencesKey(PREF_VIDEO_QUALITY)
        private val KEY_AUDIO_ONLY = booleanPreferencesKey(PREF_AUDIO_ONLY)
        private val KEY_AUDIO_FORMAT = stringPreferencesKey(PREF_AUDIO_FORMAT)
        private val KEY_MIN_KB = intPreferencesKey(PREF_MIN_KB)
        private val KEY_MIN_WIDTH = intPreferencesKey(PREF_MIN_WIDTH)
        private val KEY_MIN_HEIGHT = intPreferencesKey(PREF_MIN_HEIGHT)
        private val KEY_SHOW_SVG = booleanPreferencesKey(PREF_SHOW_SVG)
        private val KEY_SUBFOLDER_MODE = stringPreferencesKey(PREF_SUBFOLDER_MODE)
        private val KEY_FILENAME_TEMPLATE = stringPreferencesKey(PREF_FILENAME_TEMPLATE)
        private val KEY_WIFI_ONLY = booleanPreferencesKey(PREF_WIFI_ONLY)
        private val KEY_MAX_CONCURRENT = intPreferencesKey(PREF_MAX_CONCURRENT)
        private val KEY_ENABLED_PROVIDERS = stringSetPreferencesKey("enabled_providers")
        private val KEY_SEARCH_ENGINE = stringPreferencesKey(PREF_SEARCH_ENGINE)
        private val KEY_BROWSER_JAVASCRIPT = booleanPreferencesKey(PREF_BROWSER_JAVASCRIPT)
        private val KEY_BROWSER_JAVASCRIPT_DEFAULT_MIGRATED =
            booleanPreferencesKey("browser_javascript_default_migrated_v1")
        private val KEY_BROWSER_AD_BLOCKING = booleanPreferencesKey(PREF_BROWSER_AD_BLOCKING)
        private val KEY_BROWSER_LOAD_IMAGES = booleanPreferencesKey(PREF_BROWSER_LOAD_IMAGES)
        private val KEY_BROWSER_THIRD_PARTY_COOKIES = booleanPreferencesKey(PREF_BROWSER_THIRD_PARTY_COOKIES)
        private val KEY_BROWSER_SAVE_HISTORY = booleanPreferencesKey(PREF_BROWSER_SAVE_HISTORY)
        private val KEY_BROWSER_DESKTOP_BY_DEFAULT = booleanPreferencesKey(PREF_BROWSER_DESKTOP_BY_DEFAULT)
        private val KEY_BROWSER_TEXT_ZOOM = intPreferencesKey(PREF_BROWSER_TEXT_ZOOM)
        private val KEY_BROWSER_SAFE_BROWSING = booleanPreferencesKey(PREF_BROWSER_SAFE_BROWSING)
        private val KEY_BROWSER_BLOCK_POPUPS = booleanPreferencesKey(PREF_BROWSER_BLOCK_POPUPS)
        private val KEY_BROWSER_BLOCK_MIXED_CONTENT = booleanPreferencesKey(PREF_BROWSER_BLOCK_MIXED_CONTENT)
        private val KEY_BROWSER_ALLOW_AUTOPLAY = booleanPreferencesKey(PREF_BROWSER_ALLOW_AUTOPLAY)
        private val KEY_BROWSER_PINCH_ZOOM = booleanPreferencesKey(PREF_BROWSER_PINCH_ZOOM)
        private val KEY_BROWSER_HOMEPAGE_URL = stringPreferencesKey(PREF_BROWSER_HOMEPAGE_URL)
        private val KEY_BROWSER_SHOW_SHORTCUTS = booleanPreferencesKey(PREF_BROWSER_SHOW_SHORTCUTS)
        private val KEY_BROWSER_SHOW_RECENTLY_VISITED = booleanPreferencesKey(PREF_BROWSER_SHOW_RECENTLY_VISITED)
        private val KEY_BROWSER_DARKEN_WEBSITES = booleanPreferencesKey(PREF_BROWSER_DARKEN_WEBSITES)
        private val KEY_BRAVE_SHIELDS_MODE = stringPreferencesKey(PREF_BRAVE_SHIELDS_MODE)
        private val KEY_BRAVE_HTTPS_UPGRADE = stringPreferencesKey(PREF_BRAVE_HTTPS_UPGRADE)
        private val KEY_BRAVE_COOKIE_MODE = stringPreferencesKey(PREF_BRAVE_COOKIE_MODE)
        private val KEY_BRAVE_FINGERPRINTING = stringPreferencesKey(PREF_BRAVE_FINGERPRINTING)
        private val KEY_BRAVE_COSMETIC_FILTERING = booleanPreferencesKey(PREF_BRAVE_COSMETIC_FILTERING)
        private val KEY_BRAVE_BLOCK_COOKIE_NOTICES = booleanPreferencesKey(PREF_BRAVE_BLOCK_COOKIE_NOTICES)
        private val KEY_BRAVE_BLOCK_SOCIAL_TRACKERS = booleanPreferencesKey(PREF_BRAVE_BLOCK_SOCIAL_TRACKERS)
        private val KEY_BRAVE_BLOCK_TRACKING_PARAMS = booleanPreferencesKey(PREF_BRAVE_BLOCK_TRACKING_PARAMS)
        private val KEY_BRAVE_DE_AMP = booleanPreferencesKey(PREF_BRAVE_DE_AMP)
        private val KEY_BRAVE_DO_NOT_TRACK = booleanPreferencesKey(PREF_BRAVE_DO_NOT_TRACK)
        private val KEY_BRAVE_FORGET_ON_CLOSE = booleanPreferencesKey(PREF_BRAVE_FORGET_ON_CLOSE)
        private val KEY_BRAVE_DISABLED_HOSTS = stringSetPreferencesKey(PREF_BRAVE_DISABLED_HOSTS)
        private val KEY_BRAVE_FILTER_LISTS = stringSetPreferencesKey(PREF_BRAVE_FILTER_LISTS)
        private val KEY_BRAVE_CUSTOM_FILTERS = stringPreferencesKey(PREF_BRAVE_CUSTOM_FILTERS)
        private val KEY_BRAVE_SEARCH_SUGGESTIONS = booleanPreferencesKey(PREF_BRAVE_SEARCH_SUGGESTIONS)
        private val KEY_BRAVE_CLOSE_TABS_ON_EXIT = booleanPreferencesKey(PREF_BRAVE_CLOSE_TABS_ON_EXIT)
        private val KEY_BRAVE_ENABLE_TAB_GROUPS = booleanPreferencesKey(PREF_BRAVE_ENABLE_TAB_GROUPS)
        private val KEY_BRAVE_BACKGROUND_PLAY = booleanPreferencesKey(PREF_BRAVE_BACKGROUND_PLAY)
        private val KEY_BRAVE_BLOCK_YT_DISTRACTIONS = booleanPreferencesKey(PREF_BRAVE_BLOCK_YT_DISTRACTIONS)
        private val KEY_BRAVE_BOTTOM_TOOLBAR = booleanPreferencesKey(PREF_BRAVE_BOTTOM_TOOLBAR)
        private val KEY_BRAVE_SHOW_SHIELDS_ICON = booleanPreferencesKey(PREF_BRAVE_SHOW_SHIELDS_ICON)
        private val KEY_BRAVE_SWIPE_TO_REFRESH = booleanPreferencesKey(PREF_BRAVE_SWIPE_TO_REFRESH)
        private val KEY_BRAVE_FORCE_ZOOM = booleanPreferencesKey(PREF_BRAVE_FORCE_ZOOM)
        private val KEY_BRAVE_READER_MODE = booleanPreferencesKey(PREF_BRAVE_READER_MODE)
        private val KEY_BRAVE_BLOCK_EXTERNAL_APPS = booleanPreferencesKey(PREF_BRAVE_BLOCK_EXTERNAL_APPS)
        private val KEY_BRAVE_GEOLOCATION = booleanPreferencesKey(PREF_BRAVE_GEOLOCATION)
        private val KEY_BRAVE_CAMERA_MIC = booleanPreferencesKey(PREF_BRAVE_CAMERA_MIC)
        private val KEY_BRAVE_DOM_STORAGE = booleanPreferencesKey(PREF_BRAVE_DOM_STORAGE)
        private val KEY_BRAVE_PRIVATE_SEARCH_ENGINE = stringPreferencesKey(PREF_BRAVE_PRIVATE_SEARCH_ENGINE)
        private val KEY_BRAVE_PRIVATE_ONLY = booleanPreferencesKey(PREF_BRAVE_PRIVATE_ONLY)
        private val KEY_BRAVE_BLOCK_SWITCH_APP = booleanPreferencesKey(PREF_BRAVE_BLOCK_SWITCH_APP)
        private val KEY_BRAVE_BLOCK_WEBRTC = booleanPreferencesKey(PREF_BRAVE_BLOCK_WEBRTC)
        private val KEY_BRAVE_CLEAR_ON_EXIT = booleanPreferencesKey(PREF_BRAVE_CLEAR_ON_EXIT)
        private val KEY_BRAVE_SHOW_HOME_BTN = booleanPreferencesKey(PREF_BRAVE_SHOW_HOME_BTN)
        private val KEY_BRAVE_FULL_URLS = booleanPreferencesKey(PREF_BRAVE_FULL_URLS)
        private val KEY_BRAVE_SHOW_NTP_STATS = booleanPreferencesKey(PREF_BRAVE_SHOW_NTP_STATS)
        private val KEY_BRAVE_PROTECTED_DRM = booleanPreferencesKey(PREF_BRAVE_PROTECTED_DRM)
        private val KEY_BRAVE_MUTE_BY_DEFAULT = booleanPreferencesKey(PREF_BRAVE_MUTE_BY_DEFAULT)
        private val KEY_BRAVE_PREFERRED_LANG = stringPreferencesKey(PREF_BRAVE_PREFERRED_LANG)

        fun isWifiOnlySync(context: Context): Boolean {
            return context.applicationContext
                .getSharedPreferences(SYNC_PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(PREF_WIFI_ONLY, false)
        }

        fun getVideoQualityCapSync(context: Context): DownloaderVideoQuality {
            val raw = context.applicationContext
                .getSharedPreferences(SYNC_PREFS_NAME, Context.MODE_PRIVATE)
                .getString(PREF_VIDEO_QUALITY, "BEST")
            return DownloaderVideoQuality.fromId(raw)
        }

        fun isAudioOnlySync(context: Context): Boolean {
            return context.applicationContext
                .getSharedPreferences(SYNC_PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(PREF_AUDIO_ONLY, false)
        }

        fun getSubfolderModeSync(context: Context): DownloaderSubfolderMode {
            val raw = context.applicationContext
                .getSharedPreferences(SYNC_PREFS_NAME, Context.MODE_PRIVATE)
                .getString(PREF_SUBFOLDER_MODE, "FLAT")
            return DownloaderSubfolderMode.fromId(raw)
        }

        fun getSearchEngineSync(context: Context): BrowserSearchEngine {
            val raw = context.applicationContext
                .getSharedPreferences(SYNC_PREFS_NAME, Context.MODE_PRIVATE)
                .getString(PREF_SEARCH_ENGINE, BrowserSearchEngine.DUCKDUCKGO.name)
            return BrowserSearchEngine.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }
                ?: BrowserSearchEngine.DUCKDUCKGO
        }

        fun getBrowserDesktopSiteByDefaultSync(context: Context): Boolean =
            context.applicationContext.getSharedPreferences(SYNC_PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(PREF_BROWSER_DESKTOP_BY_DEFAULT, false)

        fun getBrowserHomepageUrlSync(context: Context): String =
            context.applicationContext.getSharedPreferences(SYNC_PREFS_NAME, Context.MODE_PRIVATE)
                .getString(PREF_BROWSER_HOMEPAGE_URL, "").orEmpty()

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
}
