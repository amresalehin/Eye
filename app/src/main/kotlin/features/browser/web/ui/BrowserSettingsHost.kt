package com.amresalehin.emregallery.browser.web

import android.widget.Toast
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.amresalehin.emregallery.browser.adblock.AdBlockEngine
import com.amresalehin.emregallery.core.preferences.BrowserSettingsSnapshot
import com.amresalehin.emregallery.core.preferences.DownloaderPreferencesManager
import com.amresalehin.emregallery.core.preferences.DownloaderSubfolderMode
import com.amresalehin.emregallery.core.preferences.DownloaderVideoQuality
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.amresalehin.emregallery.browser.adblock.ShieldsSettingsScreen
import com.amresalehin.emregallery.browser.adblock.ShieldsDownloadsSettingsSnapshot
import com.amresalehin.emregallery.browser.adblock.ShieldsSettingsRoute
import com.amresalehin.emregallery.browser.adblock.ShieldsPanelDialog

@Composable
internal fun BrowserSettingsAndShieldsHost(
    state: DirectBrowserState,
    browserSettings: BrowserSettingsSnapshot,
    isActive: Boolean
) {
    val prefs = state.downloaderPreferences
    val scope = state.coroutineScope
    val context = state.context

    if (state.showShieldsPanel) {
        val shieldsStats by AdBlockEngine.stats.collectAsState()
        ShieldsPanelDialog(
            currentUrl = state.currentUrl,
            settings = browserSettings,
            stats = shieldsStats,
            onToggleSiteShields = { host, shieldsUp ->
                scope.launch { prefs.setShieldsEnabledForHost(host, shieldsUp) }
            },
            onBlockingModeChange = { mode ->
                scope.launch { prefs.setShieldsBlockingMode(mode) }
            },
            onJavaScriptChange = { enabled ->
                scope.launch { prefs.setBrowserJavaScriptEnabled(enabled) }
            },
            onFingerprintingModeChange = { mode ->
                scope.launch { prefs.setShieldsFingerprintingMode(mode) }
            },
            onCookieModeChange = { mode ->
                scope.launch { prefs.setShieldsCookieBlockingMode(mode) }
            },
            onOpenGlobalShieldsSettings = {
                state.browserSettingsInitialRoute = ShieldsSettingsRoute.SHIELDS_AND_PRIVACY
                state.showBrowserSettings = true
            },
            onDismiss = { state.showShieldsPanel = false }
        )
    }

    if (state.showBrowserSettings) {
        val dlVideoQuality by prefs.videoQualityCap.collectAsState(initial = DownloaderVideoQuality.BEST)
        val dlAudioOnly by prefs.audioOnlyMode.collectAsState(initial = false)
        val dlSubfolderMode by prefs.subfolderMode.collectAsState(initial = DownloaderSubfolderMode.FLAT)
        val dlWifiOnly by prefs.wifiOnlyDownloads.collectAsState(initial = false)
        val dlMaxConcurrent by prefs.maxConcurrentDownloads.collectAsState(initial = 3)
        val downloadsSettingsSnapshot = remember(
            dlVideoQuality,
            dlAudioOnly,
            dlSubfolderMode,
            dlWifiOnly,
            dlMaxConcurrent
        ) {
            ShieldsDownloadsSettingsSnapshot(
                videoQualityCap = dlVideoQuality,
                audioOnlyMode = dlAudioOnly,
                subfolderMode = dlSubfolderMode,
                wifiOnlyDownloads = dlWifiOnly,
                maxConcurrentDownloads = dlMaxConcurrent
            )
        }
        val shieldsStats by AdBlockEngine.stats.collectAsState()

        ShieldsSettingsScreen(
            isVisible = isActive,
            settings = browserSettings,
            downloadsSettings = downloadsSettingsSnapshot,
            stats = shieldsStats,
            initialRoute = state.browserSettingsInitialRoute,
            onSearchEngineChange = { engine -> scope.launch { prefs.setSearchEngine(engine) } },
            onPrivateSearchEngineChange = { engine -> scope.launch { prefs.setShieldsPrivateSearchEngine(engine) } },
            onSearchSuggestionsChange = { enabled -> scope.launch { prefs.setShieldsSearchSuggestionsEnabled(enabled) } },
            onShieldsBlockingModeChange = { mode -> scope.launch { prefs.setShieldsBlockingMode(mode) } },
            onHttpsUpgradeModeChange = { mode -> scope.launch { prefs.setShieldsHttpsUpgradeMode(mode) } },
            onCookieBlockingModeChange = { mode -> scope.launch { prefs.setShieldsCookieBlockingMode(mode) } },
            onFingerprintingModeChange = { mode -> scope.launch { prefs.setShieldsFingerprintingMode(mode) } },
            onCosmeticFilteringChange = { enabled -> scope.launch { prefs.setShieldsCosmeticFilteringEnabled(enabled) } },
            onBlockCookieConsentNoticesChange = { enabled -> scope.launch { prefs.setShieldsBlockCookieConsentNotices(enabled) } },
            onBlockSocialTrackersChange = { enabled -> scope.launch { prefs.setShieldsBlockSocialTrackers(enabled) } },
            onBlockSwitchToAppNoticesChange = { enabled -> scope.launch { prefs.setShieldsBlockSwitchToAppNotices(enabled) } },
            onBlockTrackingParamsChange = { enabled -> scope.launch { prefs.setShieldsBlockTrackingParams(enabled) } },
            onDeAmpChange = { enabled -> scope.launch { prefs.setShieldsDeAmpEnabled(enabled) } },
            onBlockWebRtcLeaksChange = { enabled -> scope.launch { prefs.setShieldsBlockWebRtcLeaks(enabled) } },
            onPrivateBrowsingOnlyChange = { enabled -> scope.launch { prefs.setShieldsPrivateBrowsingOnly(enabled) } },
            onSendDoNotTrackChange = { enabled -> scope.launch { prefs.setShieldsSendDoNotTrack(enabled) } },
            onForgetSiteDataOnCloseChange = { enabled -> scope.launch { prefs.setShieldsForgetSiteDataOnClose(enabled) } },
            onClearDataOnExitChange = { enabled -> scope.launch { prefs.setShieldsClearDataOnExit(enabled) } },
            onSaveHistoryChange = { enabled -> scope.launch { prefs.setBrowserSaveHistory(enabled) } },
            onSafeBrowsingChange = { enabled -> scope.launch { prefs.setBrowserSafeBrowsingEnabled(enabled) } },
            onRemoveDisabledHost = { host -> scope.launch { prefs.setShieldsEnabledForHost(host, true) } },
            onClearDisabledHosts = { scope.launch { prefs.clearDisabledShieldsHosts() } },
            onEnabledFilterListsChange = { lists ->
                scope.launch {
                    prefs.setShieldsEnabledFilterLists(lists)
                    withContext(Dispatchers.IO) {
                        AdBlockEngine.rebuildEngine(context, lists, state.browserSettings.customFilterRules)
                    }
                }
            },
            onSaveAndRebuildCustomFilters = { lists, customRules ->
                scope.launch {
                    prefs.setShieldsEnabledFilterLists(lists)
                    prefs.setShieldsCustomFilterRules(customRules)
                    val count = withContext(Dispatchers.IO) {
                        AdBlockEngine.rebuildEngine(context, lists, customRules)
                    }
                    Toast.makeText(
                        context,
                        if (count > 0) "Compiled $count Emre filter rules" else "Filter settings saved",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            },
            onHomepageSave = { url -> scope.launch { prefs.setBrowserHomepageUrl(url) } },
            onShowShieldsStatsOnNtpChange = { enabled -> scope.launch { prefs.setShieldsShowStatsOnNtp(enabled) } },
            onShowShortcutsChange = { enabled -> scope.launch { prefs.setBrowserShowShortcuts(enabled) } },
            onShowRecentlyVisitedChange = { enabled -> scope.launch { prefs.setBrowserShowRecentlyVisited(enabled) } },
            onCloseTabsOnExitChange = { enabled -> scope.launch { prefs.setShieldsCloseTabsOnExit(enabled) } },
            onEnableTabGroupsChange = { enabled -> scope.launch { prefs.setShieldsEnableTabGroups(enabled) } },
            onAllowAutoplayChange = { enabled -> scope.launch { prefs.setBrowserAllowAutoplay(enabled) } },
            onBackgroundPlayChange = { enabled -> scope.launch { prefs.setShieldsBackgroundPlayEnabled(enabled) } },
            onBlockYouTubeDistractionsChange = { enabled -> scope.launch { prefs.setShieldsBlockYouTubeDistractions(enabled) } },
            onProtectedMediaDrmChange = { enabled -> scope.launch { prefs.setShieldsProtectedMediaDrmEnabled(enabled) } },
            onBottomToolbarChange = { enabled -> scope.launch { prefs.setShieldsBottomToolbarEnabled(enabled) } },
            onShowHomeButtonChange = { enabled -> scope.launch { prefs.setShieldsShowHomeButton(enabled) } },
            onAlwaysShowFullUrlsChange = { enabled -> scope.launch { prefs.setShieldsAlwaysShowFullUrls(enabled) } },
            onDesktopSiteByDefaultChange = { enabled ->
                state.isDesktopMode = enabled
                scope.launch { prefs.setBrowserDesktopSiteByDefault(enabled) }
            },
            onShowShieldsIconChange = { enabled -> scope.launch { prefs.setShieldsShowIconInToolbar(enabled) } },
            onSwipeToRefreshChange = { enabled -> scope.launch { prefs.setShieldsSwipeToRefreshEnabled(enabled) } },
            onDarkenWebsitesChange = { enabled -> scope.launch { prefs.setBrowserDarkenWebsites(enabled) } },
            onTextZoomChange = { zoom -> scope.launch { prefs.setBrowserTextZoom(zoom) } },
            onPinchZoomChange = { enabled -> scope.launch { prefs.setBrowserPinchZoomEnabled(enabled) } },
            onForceEnableZoomChange = { enabled -> scope.launch { prefs.setShieldsForceEnableZoom(enabled) } },
            onReaderModeAvailableChange = { enabled -> scope.launch { prefs.setShieldsReaderModeAvailable(enabled) } },
            onVideoQualityCapChange = { quality -> scope.launch { prefs.setVideoQualityCap(quality) } },
            onAudioOnlyModeChange = { enabled -> scope.launch { prefs.setAudioOnlyMode(enabled) } },
            onSubfolderModeChange = { mode -> scope.launch { prefs.setSubfolderMode(mode) } },
            onWifiOnlyDownloadsChange = { enabled -> scope.launch { prefs.setWifiOnlyDownloads(enabled) } },
            onMaxConcurrentDownloadsChange = { count -> scope.launch { prefs.setMaxConcurrentDownloads(count) } },
            onJavaScriptChange = { enabled -> scope.launch { prefs.setBrowserJavaScriptEnabled(enabled) } },
            onLoadImagesChange = { enabled -> scope.launch { prefs.setBrowserLoadImages(enabled) } },
            onBlockPopupsChange = { enabled -> scope.launch { prefs.setBrowserBlockPopups(enabled) } },
            onBlockMixedContentChange = { enabled -> scope.launch { prefs.setBrowserBlockMixedContent(enabled) } },
            onMuteSitesByDefaultChange = { enabled -> scope.launch { prefs.setShieldsMuteSitesByDefault(enabled) } },
            onBlockExternalAppsChange = { enabled -> scope.launch { prefs.setShieldsBlockExternalApps(enabled) } },
            onGeolocationChange = { enabled -> scope.launch { prefs.setShieldsGeolocationEnabled(enabled) } },
            onCameraMicChange = { enabled -> scope.launch { prefs.setShieldsCameraMicEnabled(enabled) } },
            onDomStorageChange = { enabled -> scope.launch { prefs.setShieldsDomStorageEnabled(enabled) } },
            onPreferredLanguageChange = { lang -> scope.launch { prefs.setShieldsPreferredLanguage(lang) } },
            onClearBrowsingData = { selection -> state.clearBrowsingData(selection) },
            onRebuildFilterEngine = {
                scope.launch {
                    val count = withContext(Dispatchers.IO) {
                        AdBlockEngine.rebuildEngine(
                            context,
                            state.browserSettings.enabledFilterLists,
                            state.browserSettings.customFilterRules
                        )
                    }
                    Toast.makeText(
                        context,
                        if (count > 0) "Rebuilt Emre engine ($count rules)" else "Filter engine refreshed",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            },
            onResetAllSettings = {
                scope.launch {
                    prefs.resetBrowserSettingsToDefaults()
                    state.isDesktopMode = false
                    withContext(Dispatchers.IO) {
                        AdBlockEngine.rebuildEngine(
                            context,
                            DownloaderPreferencesManager.DEFAULT_BRAVE_FILTER_LISTS,
                            ""
                        )
                    }
                    Toast.makeText(context, "Browser settings reset to defaults", Toast.LENGTH_SHORT).show()
                }
            },
            onBack = { state.showBrowserSettings = false },
            modifier = Modifier.fillMaxSize()
        )
    }
}
