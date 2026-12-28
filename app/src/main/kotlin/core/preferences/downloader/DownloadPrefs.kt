package com.amresalehin.emregallery.core.preferences

import android.content.Context
import com.amresalehin.emregallery.core.media.BrowserSearchEngine
import kotlinx.coroutines.flow.Flow

/**
 * Backward-compatible façade for Media Downloader, full-browser, and Brave Shields preferences.
 *
 * Delegates to focused internal modules in the same package while preserving dual-write
 * synchronization between Jetpack DataStore (reactive Compose Flows) and SharedPreferences
 * (non-blocking reads in WorkManager and downloader engines):
 * - [DownloaderPreferencesKeys] (storage key schema and defaults)
 * - [MediaDownloaderPreferencesStore] (media downloader flows, results snapshot, and mutators)
 * - [BrowserCorePreferencesStore] (core browser flows, JS default migration, and mutators)
 * - [ShieldsPreferencesStore] (combined [BrowserSettingsSnapshot], Brave Shields mutators, and reset)
 * - [DownloaderPreferencesSyncReader] (synchronous SharedPreferences readers and subfolder resolution)
 */
class DownloaderPreferencesManager(private val context: Context) {

    private val appContext = context.applicationContext
    private val syncPrefs = appContext.getSharedPreferences(SYNC_PREFS_NAME, Context.MODE_PRIVATE)

    private val mediaStore = MediaDownloaderPreferencesStore(appContext, syncPrefs)
    private val browserCoreStore = BrowserCorePreferencesStore(appContext, syncPrefs)
    private val shieldsPrefsStore = ShieldsPreferencesStore(appContext, syncPrefs)

    // -------------------------------------------------------------------------
    // Reactive Flows
    // -------------------------------------------------------------------------

    val videoQualityCap: Flow<DownloaderVideoQuality> get() = mediaStore.videoQualityCap
    val audioOnlyMode: Flow<Boolean> get() = mediaStore.audioOnlyMode
    val preferredAudioFormat: Flow<String> get() = mediaStore.preferredAudioFormat
    val minKbFilter: Flow<Int> get() = mediaStore.minKbFilter
    val minWidthFilter: Flow<Int> get() = mediaStore.minWidthFilter
    val minHeightFilter: Flow<Int> get() = mediaStore.minHeightFilter
    val showSvg: Flow<Boolean> get() = mediaStore.showSvg
    val subfolderMode: Flow<DownloaderSubfolderMode> get() = mediaStore.subfolderMode
    val filenameTemplate: Flow<String> get() = mediaStore.filenameTemplate
    val wifiOnlyDownloads: Flow<Boolean> get() = mediaStore.wifiOnlyDownloads
    val maxConcurrentDownloads: Flow<Int> get() = mediaStore.maxConcurrentDownloads
    val enabledProviders: Flow<Set<String>> get() = mediaStore.enabledProviders
    val searchEngine: Flow<BrowserSearchEngine> get() = mediaStore.searchEngine
    val resultsSettings: Flow<DownloaderResultsSettingsSnapshot> get() = mediaStore.resultsSettings
    val browserJavaScriptEnabled: Flow<Boolean> get() = browserCoreStore.browserJavaScriptEnabled
    val browserAdBlockingEnabled: Flow<Boolean> get() = browserCoreStore.browserAdBlockingEnabled
    val browserLoadImages: Flow<Boolean> get() = browserCoreStore.browserLoadImages
    val browserThirdPartyCookies: Flow<Boolean> get() = browserCoreStore.browserThirdPartyCookies
    val browserSaveHistory: Flow<Boolean> get() = browserCoreStore.browserSaveHistory
    val browserDesktopSiteByDefault: Flow<Boolean> get() = browserCoreStore.browserDesktopSiteByDefault
    val browserTextZoom: Flow<Int> get() = browserCoreStore.browserTextZoom
    val browserSafeBrowsingEnabled: Flow<Boolean> get() = browserCoreStore.browserSafeBrowsingEnabled
    val browserBlockPopups: Flow<Boolean> get() = browserCoreStore.browserBlockPopups
    val browserBlockMixedContent: Flow<Boolean> get() = browserCoreStore.browserBlockMixedContent
    val browserAllowAutoplay: Flow<Boolean> get() = browserCoreStore.browserAllowAutoplay
    val browserPinchZoomEnabled: Flow<Boolean> get() = browserCoreStore.browserPinchZoomEnabled
    val browserHomepageUrl: Flow<String> get() = browserCoreStore.browserHomepageUrl
    val browserShowShortcuts: Flow<Boolean> get() = browserCoreStore.browserShowShortcuts
    val browserShowRecentlyVisited: Flow<Boolean> get() = browserCoreStore.browserShowRecentlyVisited
    val browserDarkenWebsites: Flow<Boolean> get() = browserCoreStore.browserDarkenWebsites
    val browserSettings: Flow<BrowserSettingsSnapshot> get() = shieldsPrefsStore.browserSettings

    // -------------------------------------------------------------------------
    // Mutators
    // -------------------------------------------------------------------------

    suspend fun setVideoQualityCap(quality: DownloaderVideoQuality) =
        mediaStore.setVideoQualityCap(quality = quality)

    suspend fun setAudioOnlyMode(enabled: Boolean) =
        mediaStore.setAudioOnlyMode(enabled = enabled)

    suspend fun setPreferredAudioFormat(format: String) =
        mediaStore.setPreferredAudioFormat(format = format)

    suspend fun setMinKbFilter(minKb: Int) =
        mediaStore.setMinKbFilter(minKb = minKb)

    suspend fun setMinWidthFilter(minWidth: Int) =
        mediaStore.setMinWidthFilter(minWidth = minWidth)

    suspend fun setMinHeightFilter(minHeight: Int) =
        mediaStore.setMinHeightFilter(minHeight = minHeight)

    suspend fun setShowSvg(show: Boolean) =
        mediaStore.setShowSvg(show = show)

    suspend fun setSubfolderMode(mode: DownloaderSubfolderMode) =
        mediaStore.setSubfolderMode(mode = mode)

    suspend fun setFilenameTemplate(template: String) =
        mediaStore.setFilenameTemplate(template = template)

    suspend fun setWifiOnlyDownloads(wifiOnly: Boolean) =
        mediaStore.setWifiOnlyDownloads(wifiOnly = wifiOnly)

    suspend fun setMaxConcurrentDownloads(maxConcurrent: Int) =
        mediaStore.setMaxConcurrentDownloads(maxConcurrent = maxConcurrent)

    suspend fun setEnabledProviders(providers: Set<String>) =
        mediaStore.setEnabledProviders(providers = providers)

    suspend fun setSearchEngine(engine: BrowserSearchEngine) =
        mediaStore.setSearchEngine(engine = engine)

    suspend fun setBrowserJavaScriptEnabled(enabled: Boolean) =
        browserCoreStore.setBrowserJavaScriptEnabled(enabled = enabled)

    suspend fun migrateBrowserJavaScriptDefaultOnce() =
        browserCoreStore.migrateBrowserJavaScriptDefaultOnce()

    suspend fun setBrowserAdBlockingEnabled(enabled: Boolean) =
        browserCoreStore.setBrowserAdBlockingEnabled(enabled = enabled)

    suspend fun setBrowserLoadImages(enabled: Boolean) =
        browserCoreStore.setBrowserLoadImages(enabled = enabled)

    suspend fun setBrowserThirdPartyCookies(enabled: Boolean) =
        browserCoreStore.setBrowserThirdPartyCookies(enabled = enabled)

    suspend fun setBrowserSaveHistory(enabled: Boolean) =
        browserCoreStore.setBrowserSaveHistory(enabled = enabled)

    suspend fun setBrowserDesktopSiteByDefault(enabled: Boolean) =
        browserCoreStore.setBrowserDesktopSiteByDefault(enabled = enabled)

    suspend fun setBrowserTextZoom(zoom: Int) =
        browserCoreStore.setBrowserTextZoom(zoom = zoom)

    suspend fun setBrowserSafeBrowsingEnabled(enabled: Boolean) =
        browserCoreStore.setBrowserSafeBrowsingEnabled(enabled = enabled)

    suspend fun setBrowserBlockPopups(enabled: Boolean) =
        browserCoreStore.setBrowserBlockPopups(enabled = enabled)

    suspend fun setBrowserBlockMixedContent(enabled: Boolean) =
        browserCoreStore.setBrowserBlockMixedContent(enabled = enabled)

    suspend fun setBrowserAllowAutoplay(enabled: Boolean) =
        browserCoreStore.setBrowserAllowAutoplay(enabled = enabled)

    suspend fun setBrowserPinchZoomEnabled(enabled: Boolean) =
        browserCoreStore.setBrowserPinchZoomEnabled(enabled = enabled)

    suspend fun setBrowserHomepageUrl(url: String) =
        browserCoreStore.setBrowserHomepageUrl(url = url)

    suspend fun setBrowserShowShortcuts(enabled: Boolean) =
        browserCoreStore.setBrowserShowShortcuts(enabled = enabled)

    suspend fun setBrowserShowRecentlyVisited(enabled: Boolean) =
        browserCoreStore.setBrowserShowRecentlyVisited(enabled = enabled)

    suspend fun setBrowserDarkenWebsites(enabled: Boolean) =
        browserCoreStore.setBrowserDarkenWebsites(enabled = enabled)

    suspend fun setShieldsBlockingMode(mode: ShieldsBlockingMode) =
        shieldsPrefsStore.setShieldsBlockingMode(mode = mode)

    suspend fun setShieldsHttpsUpgradeMode(mode: ShieldsHttpsUpgradeMode) =
        shieldsPrefsStore.setShieldsHttpsUpgradeMode(mode = mode)

    suspend fun setShieldsCookieBlockingMode(mode: ShieldsCookieBlockingMode) =
        shieldsPrefsStore.setShieldsCookieBlockingMode(mode = mode)

    suspend fun setShieldsFingerprintingMode(mode: ShieldsFingerprintingMode) =
        shieldsPrefsStore.setShieldsFingerprintingMode(mode = mode)

    suspend fun setShieldsCosmeticFilteringEnabled(enabled: Boolean) =
        shieldsPrefsStore.setShieldsCosmeticFilteringEnabled(enabled = enabled)

    suspend fun setShieldsBlockCookieConsentNotices(enabled: Boolean) =
        shieldsPrefsStore.setShieldsBlockCookieConsentNotices(enabled = enabled)

    suspend fun setShieldsBlockSocialTrackers(enabled: Boolean) =
        shieldsPrefsStore.setShieldsBlockSocialTrackers(enabled = enabled)

    suspend fun setShieldsBlockTrackingParams(enabled: Boolean) =
        shieldsPrefsStore.setShieldsBlockTrackingParams(enabled = enabled)

    suspend fun setShieldsDeAmpEnabled(enabled: Boolean) =
        shieldsPrefsStore.setShieldsDeAmpEnabled(enabled = enabled)

    suspend fun setShieldsSendDoNotTrack(enabled: Boolean) =
        shieldsPrefsStore.setShieldsSendDoNotTrack(enabled = enabled)

    suspend fun setShieldsForgetSiteDataOnClose(enabled: Boolean) =
        shieldsPrefsStore.setShieldsForgetSiteDataOnClose(enabled = enabled)

    suspend fun setShieldsEnabledForHost(host: String, shieldsUp: Boolean) =
        shieldsPrefsStore.setShieldsEnabledForHost(host = host, shieldsUp = shieldsUp)

    suspend fun clearDisabledShieldsHosts() =
        shieldsPrefsStore.clearDisabledShieldsHosts()

    suspend fun setShieldsEnabledFilterLists(lists: Set<String>) =
        shieldsPrefsStore.setShieldsEnabledFilterLists(lists = lists)

    suspend fun setShieldsCustomFilterRules(rules: String) =
        shieldsPrefsStore.setShieldsCustomFilterRules(rules = rules)

    suspend fun setShieldsSearchSuggestionsEnabled(enabled: Boolean) =
        shieldsPrefsStore.setShieldsSearchSuggestionsEnabled(enabled = enabled)

    suspend fun setShieldsCloseTabsOnExit(enabled: Boolean) =
        shieldsPrefsStore.setShieldsCloseTabsOnExit(enabled = enabled)

    suspend fun setShieldsEnableTabGroups(enabled: Boolean) =
        shieldsPrefsStore.setShieldsEnableTabGroups(enabled = enabled)

    suspend fun setShieldsBackgroundPlayEnabled(enabled: Boolean) =
        shieldsPrefsStore.setShieldsBackgroundPlayEnabled(enabled = enabled)

    suspend fun setShieldsBlockYouTubeDistractions(enabled: Boolean) =
        shieldsPrefsStore.setShieldsBlockYouTubeDistractions(enabled = enabled)

    suspend fun setShieldsBottomToolbarEnabled(enabled: Boolean) =
        shieldsPrefsStore.setShieldsBottomToolbarEnabled(enabled = enabled)

    suspend fun setShieldsShowIconInToolbar(enabled: Boolean) =
        shieldsPrefsStore.setShieldsShowIconInToolbar(enabled = enabled)

    suspend fun setShieldsSwipeToRefreshEnabled(enabled: Boolean) =
        shieldsPrefsStore.setShieldsSwipeToRefreshEnabled(enabled = enabled)

    suspend fun setShieldsForceEnableZoom(enabled: Boolean) =
        shieldsPrefsStore.setShieldsForceEnableZoom(enabled = enabled)

    suspend fun setShieldsReaderModeAvailable(enabled: Boolean) =
        shieldsPrefsStore.setShieldsReaderModeAvailable(enabled = enabled)

    suspend fun setShieldsBlockExternalApps(enabled: Boolean) =
        shieldsPrefsStore.setShieldsBlockExternalApps(enabled = enabled)

    suspend fun setShieldsGeolocationEnabled(enabled: Boolean) =
        shieldsPrefsStore.setShieldsGeolocationEnabled(enabled = enabled)

    suspend fun setShieldsCameraMicEnabled(enabled: Boolean) =
        shieldsPrefsStore.setShieldsCameraMicEnabled(enabled = enabled)

    suspend fun setShieldsDomStorageEnabled(enabled: Boolean) =
        shieldsPrefsStore.setShieldsDomStorageEnabled(enabled = enabled)

    suspend fun setShieldsPrivateSearchEngine(engine: BrowserSearchEngine) =
        shieldsPrefsStore.setShieldsPrivateSearchEngine(engine = engine)

    suspend fun setShieldsPrivateBrowsingOnly(enabled: Boolean) =
        shieldsPrefsStore.setShieldsPrivateBrowsingOnly(enabled = enabled)

    suspend fun setShieldsBlockSwitchToAppNotices(enabled: Boolean) =
        shieldsPrefsStore.setShieldsBlockSwitchToAppNotices(enabled = enabled)

    suspend fun setShieldsBlockWebRtcLeaks(enabled: Boolean) =
        shieldsPrefsStore.setShieldsBlockWebRtcLeaks(enabled = enabled)

    suspend fun setShieldsClearDataOnExit(enabled: Boolean) =
        shieldsPrefsStore.setShieldsClearDataOnExit(enabled = enabled)

    suspend fun setShieldsShowHomeButton(enabled: Boolean) =
        shieldsPrefsStore.setShieldsShowHomeButton(enabled = enabled)

    suspend fun setShieldsAlwaysShowFullUrls(enabled: Boolean) =
        shieldsPrefsStore.setShieldsAlwaysShowFullUrls(enabled = enabled)

    suspend fun setShieldsShowStatsOnNtp(enabled: Boolean) =
        shieldsPrefsStore.setShieldsShowStatsOnNtp(enabled = enabled)

    suspend fun setShieldsProtectedMediaDrmEnabled(enabled: Boolean) =
        shieldsPrefsStore.setShieldsProtectedMediaDrmEnabled(enabled = enabled)

    suspend fun setShieldsMuteSitesByDefault(enabled: Boolean) =
        shieldsPrefsStore.setShieldsMuteSitesByDefault(enabled = enabled)

    suspend fun setShieldsPreferredLanguage(langTag: String) =
        shieldsPrefsStore.setShieldsPreferredLanguage(langTag = langTag)

    suspend fun resetBrowserSettingsToDefaults() =
        shieldsPrefsStore.resetBrowserSettingsToDefaults()

    companion object {
        const val SYNC_PREFS_NAME = DownloaderPreferencesKeys.SYNC_PREFS_NAME
        const val DEFAULT_FILENAME_TEMPLATE = DownloaderPreferencesKeys.DEFAULT_FILENAME_TEMPLATE
        val DEFAULT_PROVIDERS = DownloaderPreferencesKeys.DEFAULT_PROVIDERS
        val DEFAULT_BRAVE_FILTER_LISTS = DownloaderPreferencesKeys.DEFAULT_BRAVE_FILTER_LISTS

        fun isWifiOnlySync(context: Context): Boolean =
            DownloaderPreferencesSyncReader.isWifiOnlySync(context = context)

        fun getVideoQualityCapSync(context: Context): DownloaderVideoQuality =
            DownloaderPreferencesSyncReader.getVideoQualityCapSync(context = context)

        fun isAudioOnlySync(context: Context): Boolean =
            DownloaderPreferencesSyncReader.isAudioOnlySync(context = context)

        fun getSubfolderModeSync(context: Context): DownloaderSubfolderMode =
            DownloaderPreferencesSyncReader.getSubfolderModeSync(context = context)

        fun getSearchEngineSync(context: Context): BrowserSearchEngine =
            DownloaderPreferencesSyncReader.getSearchEngineSync(context = context)

        fun getBrowserDesktopSiteByDefaultSync(context: Context): Boolean =
            DownloaderPreferencesSyncReader.getBrowserDesktopSiteByDefaultSync(context = context)

        fun getBrowserHomepageUrlSync(context: Context): String =
            DownloaderPreferencesSyncReader.getBrowserHomepageUrlSync(context = context)

        fun resolveSubfolderName(
            context: Context,
            sourceDomain: String? = null,
            stackTitle: String? = null,
            explicitMode: DownloaderSubfolderMode? = null
        ): String? =
            DownloaderPreferencesSyncReader.resolveSubfolderName(context = context, sourceDomain = sourceDomain, stackTitle = stackTitle, explicitMode = explicitMode)
    }
}
