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
 * - [BraveShieldsPreferencesStore] (combined [BrowserSettingsSnapshot], Brave Shields mutators, and reset)
 * - [DownloaderPreferencesSyncReader] (synchronous SharedPreferences readers and subfolder resolution)
 */
class DownloaderPreferencesManager(private val context: Context) {

    private val appContext = context.applicationContext
    private val syncPrefs = appContext.getSharedPreferences(SYNC_PREFS_NAME, Context.MODE_PRIVATE)

    private val mediaStore = MediaDownloaderPreferencesStore(appContext, syncPrefs)
    private val browserCoreStore = BrowserCorePreferencesStore(appContext, syncPrefs)
    private val braveShieldsStore = BraveShieldsPreferencesStore(appContext, syncPrefs)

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
    val browserSettings: Flow<BrowserSettingsSnapshot> get() = braveShieldsStore.browserSettings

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

    suspend fun setBraveShieldsBlockingMode(mode: BraveShieldsBlockingMode) =
        braveShieldsStore.setBraveShieldsBlockingMode(mode = mode)

    suspend fun setBraveHttpsUpgradeMode(mode: BraveHttpsUpgradeMode) =
        braveShieldsStore.setBraveHttpsUpgradeMode(mode = mode)

    suspend fun setBraveCookieBlockingMode(mode: BraveCookieBlockingMode) =
        braveShieldsStore.setBraveCookieBlockingMode(mode = mode)

    suspend fun setBraveFingerprintingMode(mode: BraveFingerprintingMode) =
        braveShieldsStore.setBraveFingerprintingMode(mode = mode)

    suspend fun setBraveCosmeticFilteringEnabled(enabled: Boolean) =
        braveShieldsStore.setBraveCosmeticFilteringEnabled(enabled = enabled)

    suspend fun setBraveBlockCookieConsentNotices(enabled: Boolean) =
        braveShieldsStore.setBraveBlockCookieConsentNotices(enabled = enabled)

    suspend fun setBraveBlockSocialTrackers(enabled: Boolean) =
        braveShieldsStore.setBraveBlockSocialTrackers(enabled = enabled)

    suspend fun setBraveBlockTrackingParams(enabled: Boolean) =
        braveShieldsStore.setBraveBlockTrackingParams(enabled = enabled)

    suspend fun setBraveDeAmpEnabled(enabled: Boolean) =
        braveShieldsStore.setBraveDeAmpEnabled(enabled = enabled)

    suspend fun setBraveSendDoNotTrack(enabled: Boolean) =
        braveShieldsStore.setBraveSendDoNotTrack(enabled = enabled)

    suspend fun setBraveForgetSiteDataOnClose(enabled: Boolean) =
        braveShieldsStore.setBraveForgetSiteDataOnClose(enabled = enabled)

    suspend fun setBraveShieldsEnabledForHost(host: String, shieldsUp: Boolean) =
        braveShieldsStore.setBraveShieldsEnabledForHost(host = host, shieldsUp = shieldsUp)

    suspend fun clearBraveDisabledShieldsHosts() =
        braveShieldsStore.clearBraveDisabledShieldsHosts()

    suspend fun setBraveEnabledFilterLists(lists: Set<String>) =
        braveShieldsStore.setBraveEnabledFilterLists(lists = lists)

    suspend fun setBraveCustomFilterRules(rules: String) =
        braveShieldsStore.setBraveCustomFilterRules(rules = rules)

    suspend fun setBraveSearchSuggestionsEnabled(enabled: Boolean) =
        braveShieldsStore.setBraveSearchSuggestionsEnabled(enabled = enabled)

    suspend fun setBraveCloseTabsOnExit(enabled: Boolean) =
        braveShieldsStore.setBraveCloseTabsOnExit(enabled = enabled)

    suspend fun setBraveEnableTabGroups(enabled: Boolean) =
        braveShieldsStore.setBraveEnableTabGroups(enabled = enabled)

    suspend fun setBraveBackgroundPlayEnabled(enabled: Boolean) =
        braveShieldsStore.setBraveBackgroundPlayEnabled(enabled = enabled)

    suspend fun setBraveBlockYouTubeDistractions(enabled: Boolean) =
        braveShieldsStore.setBraveBlockYouTubeDistractions(enabled = enabled)

    suspend fun setBraveBottomToolbarEnabled(enabled: Boolean) =
        braveShieldsStore.setBraveBottomToolbarEnabled(enabled = enabled)

    suspend fun setBraveShowShieldsIconInToolbar(enabled: Boolean) =
        braveShieldsStore.setBraveShowShieldsIconInToolbar(enabled = enabled)

    suspend fun setBraveSwipeToRefreshEnabled(enabled: Boolean) =
        braveShieldsStore.setBraveSwipeToRefreshEnabled(enabled = enabled)

    suspend fun setBraveForceEnableZoom(enabled: Boolean) =
        braveShieldsStore.setBraveForceEnableZoom(enabled = enabled)

    suspend fun setBraveReaderModeAvailable(enabled: Boolean) =
        braveShieldsStore.setBraveReaderModeAvailable(enabled = enabled)

    suspend fun setBraveBlockExternalApps(enabled: Boolean) =
        braveShieldsStore.setBraveBlockExternalApps(enabled = enabled)

    suspend fun setBraveGeolocationEnabled(enabled: Boolean) =
        braveShieldsStore.setBraveGeolocationEnabled(enabled = enabled)

    suspend fun setBraveCameraMicEnabled(enabled: Boolean) =
        braveShieldsStore.setBraveCameraMicEnabled(enabled = enabled)

    suspend fun setBraveDomStorageEnabled(enabled: Boolean) =
        braveShieldsStore.setBraveDomStorageEnabled(enabled = enabled)

    suspend fun setBravePrivateSearchEngine(engine: BrowserSearchEngine) =
        braveShieldsStore.setBravePrivateSearchEngine(engine = engine)

    suspend fun setBravePrivateBrowsingOnly(enabled: Boolean) =
        braveShieldsStore.setBravePrivateBrowsingOnly(enabled = enabled)

    suspend fun setBraveBlockSwitchToAppNotices(enabled: Boolean) =
        braveShieldsStore.setBraveBlockSwitchToAppNotices(enabled = enabled)

    suspend fun setBraveBlockWebRtcLeaks(enabled: Boolean) =
        braveShieldsStore.setBraveBlockWebRtcLeaks(enabled = enabled)

    suspend fun setBraveClearDataOnExit(enabled: Boolean) =
        braveShieldsStore.setBraveClearDataOnExit(enabled = enabled)

    suspend fun setBraveShowHomeButton(enabled: Boolean) =
        braveShieldsStore.setBraveShowHomeButton(enabled = enabled)

    suspend fun setBraveAlwaysShowFullUrls(enabled: Boolean) =
        braveShieldsStore.setBraveAlwaysShowFullUrls(enabled = enabled)

    suspend fun setBraveShowStatsOnNtp(enabled: Boolean) =
        braveShieldsStore.setBraveShowStatsOnNtp(enabled = enabled)

    suspend fun setBraveProtectedMediaDrmEnabled(enabled: Boolean) =
        braveShieldsStore.setBraveProtectedMediaDrmEnabled(enabled = enabled)

    suspend fun setBraveMuteSitesByDefault(enabled: Boolean) =
        braveShieldsStore.setBraveMuteSitesByDefault(enabled = enabled)

    suspend fun setBravePreferredLanguage(langTag: String) =
        braveShieldsStore.setBravePreferredLanguage(langTag = langTag)

    suspend fun resetBrowserSettingsToDefaults() =
        braveShieldsStore.resetBrowserSettingsToDefaults()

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
