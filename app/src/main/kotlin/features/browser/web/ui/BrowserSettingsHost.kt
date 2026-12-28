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
import com.amresalehin.emregallery.browser.adblock.BraveBrowserSettingsScreen
import com.amresalehin.emregallery.browser.adblock.BraveDownloadsSettingsSnapshot
import com.amresalehin.emregallery.browser.adblock.BraveSettingsRoute
import com.amresalehin.emregallery.browser.adblock.BraveShieldsPanelDialog

@Composable
internal fun BrowserSettingsAndShieldsHost(
    state: DirectBrowserState,
    browserSettings: BrowserSettingsSnapshot,
    isActive: Boolean
) {
    val prefs = state.downloaderPreferences
    val scope = state.coroutineScope
    val context = state.context

    if (state.showBraveShieldsPanel) {
        val shieldsStats by AdBlockEngine.stats.collectAsState()
        BraveShieldsPanelDialog(
            currentUrl = state.currentUrl,
            settings = browserSettings,
            stats = shieldsStats,
            onToggleSiteShields = { host, shieldsUp ->
                scope.launch { prefs.setBraveShieldsEnabledForHost(host, shieldsUp) }
            },
            onBlockingModeChange = { mode ->
                scope.launch { prefs.setBraveShieldsBlockingMode(mode) }
            },
            onJavaScriptChange = { enabled ->
                scope.launch { prefs.setBrowserJavaScriptEnabled(enabled) }
            },
            onFingerprintingModeChange = { mode ->
                scope.launch { prefs.setBraveFingerprintingMode(mode) }
            },
            onCookieModeChange = { mode ->
                scope.launch { prefs.setBraveCookieBlockingMode(mode) }
            },
            onOpenGlobalShieldsSettings = {
                state.browserSettingsInitialRoute = BraveSettingsRoute.SHIELDS_AND_PRIVACY
                state.showBrowserSettings = true
            },
            onDismiss = { state.showBraveShieldsPanel = false }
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
            BraveDownloadsSettingsSnapshot(
                videoQualityCap = dlVideoQuality,
                audioOnlyMode = dlAudioOnly,
                subfolderMode = dlSubfolderMode,
                wifiOnlyDownloads = dlWifiOnly,
                maxConcurrentDownloads = dlMaxConcurrent
            )
        }
        val shieldsStats by AdBlockEngine.stats.collectAsState()

        BraveBrowserSettingsScreen(
            isVisible = isActive,
            settings = browserSettings,
            downloadsSettings = downloadsSettingsSnapshot,
            stats = shieldsStats,
            initialRoute = state.browserSettingsInitialRoute,
            onSearchEngineChange = { engine -> scope.launch { prefs.setSearchEngine(engine) } },
            onPrivateSearchEngineChange = { engine -> scope.launch { prefs.setBravePrivateSearchEngine(engine) } },
            onSearchSuggestionsChange = { enabled -> scope.launch { prefs.setBraveSearchSuggestionsEnabled(enabled) } },
            onShieldsBlockingModeChange = { mode -> scope.launch { prefs.setBraveShieldsBlockingMode(mode) } },
            onHttpsUpgradeModeChange = { mode -> scope.launch { prefs.setBraveHttpsUpgradeMode(mode) } },
            onCookieBlockingModeChange = { mode -> scope.launch { prefs.setBraveCookieBlockingMode(mode) } },
            onFingerprintingModeChange = { mode -> scope.launch { prefs.setBraveFingerprintingMode(mode) } },
            onCosmeticFilteringChange = { enabled -> scope.launch { prefs.setBraveCosmeticFilteringEnabled(enabled) } },
            onBlockCookieConsentNoticesChange = { enabled -> scope.launch { prefs.setBraveBlockCookieConsentNotices(enabled) } },
            onBlockSocialTrackersChange = { enabled -> scope.launch { prefs.setBraveBlockSocialTrackers(enabled) } },
            onBlockSwitchToAppNoticesChange = { enabled -> scope.launch { prefs.setBraveBlockSwitchToAppNotices(enabled) } },
            onBlockTrackingParamsChange = { enabled -> scope.launch { prefs.setBraveBlockTrackingParams(enabled) } },
            onDeAmpChange = { enabled -> scope.launch { prefs.setBraveDeAmpEnabled(enabled) } },
            onBlockWebRtcLeaksChange = { enabled -> scope.launch { prefs.setBraveBlockWebRtcLeaks(enabled) } },
            onPrivateBrowsingOnlyChange = { enabled -> scope.launch { prefs.setBravePrivateBrowsingOnly(enabled) } },
            onSendDoNotTrackChange = { enabled -> scope.launch { prefs.setBraveSendDoNotTrack(enabled) } },
            onForgetSiteDataOnCloseChange = { enabled -> scope.launch { prefs.setBraveForgetSiteDataOnClose(enabled) } },
            onClearDataOnExitChange = { enabled -> scope.launch { prefs.setBraveClearDataOnExit(enabled) } },
            onSaveHistoryChange = { enabled -> scope.launch { prefs.setBrowserSaveHistory(enabled) } },
            onSafeBrowsingChange = { enabled -> scope.launch { prefs.setBrowserSafeBrowsingEnabled(enabled) } },
            onRemoveDisabledHost = { host -> scope.launch { prefs.setBraveShieldsEnabledForHost(host, true) } },
            onClearDisabledHosts = { scope.launch { prefs.clearBraveDisabledShieldsHosts() } },
            onEnabledFilterListsChange = { lists ->
                scope.launch {
                    prefs.setBraveEnabledFilterLists(lists)
                    withContext(Dispatchers.IO) {
                        AdBlockEngine.rebuildEngine(context, lists, state.browserSettings.customFilterRules)
                    }
                }
            },
            onSaveAndRebuildCustomFilters = { lists, customRules ->
                scope.launch {
                    prefs.setBraveEnabledFilterLists(lists)
                    prefs.setBraveCustomFilterRules(customRules)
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
            onShowBraveStatsOnNtpChange = { enabled -> scope.launch { prefs.setBraveShowStatsOnNtp(enabled) } },
            onShowShortcutsChange = { enabled -> scope.launch { prefs.setBrowserShowShortcuts(enabled) } },
            onShowRecentlyVisitedChange = { enabled -> scope.launch { prefs.setBrowserShowRecentlyVisited(enabled) } },
            onCloseTabsOnExitChange = { enabled -> scope.launch { prefs.setBraveCloseTabsOnExit(enabled) } },
            onEnableTabGroupsChange = { enabled -> scope.launch { prefs.setBraveEnableTabGroups(enabled) } },
            onAllowAutoplayChange = { enabled -> scope.launch { prefs.setBrowserAllowAutoplay(enabled) } },
            onBackgroundPlayChange = { enabled -> scope.launch { prefs.setBraveBackgroundPlayEnabled(enabled) } },
            onBlockYouTubeDistractionsChange = { enabled -> scope.launch { prefs.setBraveBlockYouTubeDistractions(enabled) } },
            onProtectedMediaDrmChange = { enabled -> scope.launch { prefs.setBraveProtectedMediaDrmEnabled(enabled) } },
            onBottomToolbarChange = { enabled -> scope.launch { prefs.setBraveBottomToolbarEnabled(enabled) } },
            onShowHomeButtonChange = { enabled -> scope.launch { prefs.setBraveShowHomeButton(enabled) } },
            onAlwaysShowFullUrlsChange = { enabled -> scope.launch { prefs.setBraveAlwaysShowFullUrls(enabled) } },
            onDesktopSiteByDefaultChange = { enabled ->
                state.isDesktopMode = enabled
                scope.launch { prefs.setBrowserDesktopSiteByDefault(enabled) }
            },
            onShowShieldsIconChange = { enabled -> scope.launch { prefs.setBraveShowShieldsIconInToolbar(enabled) } },
            onSwipeToRefreshChange = { enabled -> scope.launch { prefs.setBraveSwipeToRefreshEnabled(enabled) } },
            onDarkenWebsitesChange = { enabled -> scope.launch { prefs.setBrowserDarkenWebsites(enabled) } },
            onTextZoomChange = { zoom -> scope.launch { prefs.setBrowserTextZoom(zoom) } },
            onPinchZoomChange = { enabled -> scope.launch { prefs.setBrowserPinchZoomEnabled(enabled) } },
            onForceEnableZoomChange = { enabled -> scope.launch { prefs.setBraveForceEnableZoom(enabled) } },
            onReaderModeAvailableChange = { enabled -> scope.launch { prefs.setBraveReaderModeAvailable(enabled) } },
            onVideoQualityCapChange = { quality -> scope.launch { prefs.setVideoQualityCap(quality) } },
            onAudioOnlyModeChange = { enabled -> scope.launch { prefs.setAudioOnlyMode(enabled) } },
            onSubfolderModeChange = { mode -> scope.launch { prefs.setSubfolderMode(mode) } },
            onWifiOnlyDownloadsChange = { enabled -> scope.launch { prefs.setWifiOnlyDownloads(enabled) } },
            onMaxConcurrentDownloadsChange = { count -> scope.launch { prefs.setMaxConcurrentDownloads(count) } },
            onJavaScriptChange = { enabled -> scope.launch { prefs.setBrowserJavaScriptEnabled(enabled) } },
            onLoadImagesChange = { enabled -> scope.launch { prefs.setBrowserLoadImages(enabled) } },
            onBlockPopupsChange = { enabled -> scope.launch { prefs.setBrowserBlockPopups(enabled) } },
            onBlockMixedContentChange = { enabled -> scope.launch { prefs.setBrowserBlockMixedContent(enabled) } },
            onMuteSitesByDefaultChange = { enabled -> scope.launch { prefs.setBraveMuteSitesByDefault(enabled) } },
            onBlockExternalAppsChange = { enabled -> scope.launch { prefs.setBraveBlockExternalApps(enabled) } },
            onGeolocationChange = { enabled -> scope.launch { prefs.setBraveGeolocationEnabled(enabled) } },
            onCameraMicChange = { enabled -> scope.launch { prefs.setBraveCameraMicEnabled(enabled) } },
            onDomStorageChange = { enabled -> scope.launch { prefs.setBraveDomStorageEnabled(enabled) } },
            onPreferredLanguageChange = { lang -> scope.launch { prefs.setBravePreferredLanguage(lang) } },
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
