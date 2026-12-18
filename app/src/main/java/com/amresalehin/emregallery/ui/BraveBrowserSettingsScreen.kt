package com.amresalehin.emregallery.ui

import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.amresalehin.emregallery.data.AdBlockEngine
import com.amresalehin.emregallery.data.BraveShieldsStats
import com.amresalehin.emregallery.data.BrowserSearchEngine
import com.amresalehin.emregallery.data.preferences.BraveCookieBlockingMode
import com.amresalehin.emregallery.data.preferences.BraveFingerprintingMode
import com.amresalehin.emregallery.data.preferences.BraveHttpsUpgradeMode
import com.amresalehin.emregallery.data.preferences.BraveShieldsBlockingMode
import com.amresalehin.emregallery.data.preferences.BrowserSettingsSnapshot
import com.amresalehin.emregallery.data.preferences.DownloaderSubfolderMode
import com.amresalehin.emregallery.data.preferences.DownloaderVideoQuality

enum class BraveSettingsRoute(val title: String) {
    MAIN("Browser settings"),
    SHIELDS_AND_PRIVACY("Emre Shields & privacy"),
    CONTENT_FILTERING("Content filtering"),
    SEARCH_ENGINES("Search engines"),
    MEDIA("Media"),
    APPEARANCE("Appearance"),
    HOMEPAGE("Homepage"),
    TABS("Tabs"),
    ACCESSIBILITY("Accessibility"),
    DOWNLOADS("Downloads"),
    SITE_SETTINGS("Site settings"),
    LANGUAGES("Languages"),
    CLEAR_BROWSING_DATA("Clear browsing data"),
    ABOUT_ENGINE("About Emre engine")
}

data class ClearBrowsingDataSelection(
    val clearHistory: Boolean = true,
    val clearCookiesAndSiteData: Boolean = true,
    val clearCache: Boolean = true,
    val clearFormData: Boolean = true,
    val clearShieldsExceptions: Boolean = false
)

data class BraveDownloadsSettingsSnapshot(
    val videoQualityCap: DownloaderVideoQuality = DownloaderVideoQuality.BEST,
    val audioOnlyMode: Boolean = false,
    val subfolderMode: DownloaderSubfolderMode = DownloaderSubfolderMode.FLAT,
    val wifiOnlyDownloads: Boolean = false,
    val maxConcurrentDownloads: Int = 3
)

private val BRAVE_LANGUAGE_OPTIONS = listOf(
    "system" to "System default",
    "en-US" to "English (US)",
    "en-GB" to "English (UK)",
    "hi-IN" to "Hindi",
    "bn-IN" to "Bengali",
    "es-ES" to "Spanish",
    "fr-FR" to "French",
    "de-DE" to "German",
    "ja-JP" to "Japanese",
    "ar" to "Arabic"
)

private fun languageDisplayLabel(code: String): String =
    BRAVE_LANGUAGE_OPTIONS.firstOrNull { it.first.equals(code, ignoreCase = true) }?.second ?: code

/**
 * Per-site Brave Shields panel opened from the browser overflow menu.
 */
@Composable
fun BraveShieldsPanelDialog(
    currentUrl: String,
    settings: BrowserSettingsSnapshot,
    stats: BraveShieldsStats,
    onToggleSiteShields: (host: String, shieldsUp: Boolean) -> Unit,
    onBlockingModeChange: (BraveShieldsBlockingMode) -> Unit,
    onJavaScriptChange: (Boolean) -> Unit,
    onFingerprintingModeChange: (BraveFingerprintingMode) -> Unit,
    onCookieModeChange: (BraveCookieBlockingMode) -> Unit,
    onOpenGlobalShieldsSettings: () -> Unit,
    onDismiss: () -> Unit
) {
    val host = remember(currentUrl) { AdBlockEngine.normalizeHost(currentUrl) }
    val isSecure = currentUrl.startsWith("https://", ignoreCase = true)
    val siteShieldsUp = host.isBlank() ||
        (settings.shieldsBlockingMode != BraveShieldsBlockingMode.DISABLED && !settings.disabledShieldsHosts.contains(host))
    val siteBlockedCount = if (host.isNotBlank()) stats.blockedByHost[host] ?: 0 else stats.totalBlocked
    val recentBlocked = if (host.isNotBlank()) stats.recentBlockedByHost[host].orEmpty() else emptyList()

    var showBlockedList by remember { mutableStateOf(false) }
    var showAdvancedControls by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("brave_shields_panel"),
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Shield,
                    contentDescription = null,
                    tint = if (siteShieldsUp) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(22.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (siteShieldsUp) "Shields UP" else "Shields DOWN",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (host.isNotBlank()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = if (isSecure) Icons.Default.Lock else Icons.Default.LockOpen,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(12.dp)
                            )
                            Text(
                                text = host,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                if (host.isNotBlank()) {
                    Switch(
                        checked = siteShieldsUp,
                        onCheckedChange = { checked ->
                            if (checked && settings.shieldsBlockingMode == BraveShieldsBlockingMode.DISABLED) {
                                onBlockingModeChange(BraveShieldsBlockingMode.STANDARD)
                            }
                            onToggleSiteShields(host, checked)
                        },
                        modifier = Modifier.testTag("brave_shields_site_toggle")
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = recentBlocked.isNotEmpty()) {
                                showBlockedList = !showBlockedList
                            }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Blocked",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = "$siteBlockedCount",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                AnimatedVisibility(visible = showBlockedList && recentBlocked.isNotEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLowest,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            recentBlocked.take(15).forEach { blockedUrl ->
                                Text(
                                    text = blockedUrl,
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }

                Surface(
                    onClick = { showAdvancedControls = !showAdvancedControls },
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Advanced controls",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = if (showAdvancedControls) "Hide" else "Show",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }

                AnimatedVisibility(visible = showAdvancedControls) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        BraveCycleOptionRow(
                            title = "Trackers & ads",
                            valueLabel = settings.shieldsBlockingMode.label,
                            onClick = {
                                val next = when (settings.shieldsBlockingMode) {
                                    BraveShieldsBlockingMode.STANDARD -> BraveShieldsBlockingMode.AGGRESSIVE
                                    BraveShieldsBlockingMode.AGGRESSIVE -> BraveShieldsBlockingMode.DISABLED
                                    BraveShieldsBlockingMode.DISABLED -> BraveShieldsBlockingMode.STANDARD
                                }
                                onBlockingModeChange(next)
                            }
                        )
                        BraveCycleOptionRow(
                            title = "Cookies",
                            valueLabel = settings.cookieBlockingMode.label,
                            onClick = {
                                val next = when (settings.cookieBlockingMode) {
                                    BraveCookieBlockingMode.CROSS_SITE -> BraveCookieBlockingMode.ALL
                                    BraveCookieBlockingMode.ALL -> BraveCookieBlockingMode.DISABLED
                                    BraveCookieBlockingMode.DISABLED -> BraveCookieBlockingMode.CROSS_SITE
                                }
                                onCookieModeChange(next)
                            }
                        )
                        BraveCycleOptionRow(
                            title = "Fingerprinting",
                            valueLabel = settings.fingerprintingMode.label,
                            onClick = {
                                val next = when (settings.fingerprintingMode) {
                                    BraveFingerprintingMode.STANDARD -> BraveFingerprintingMode.STRICT
                                    BraveFingerprintingMode.STRICT -> BraveFingerprintingMode.DISABLED
                                    BraveFingerprintingMode.DISABLED -> BraveFingerprintingMode.STANDARD
                                }
                                onFingerprintingModeChange(next)
                            }
                        )
                        BraveSettingsSwitchRow(
                            title = "Block scripts",
                            checked = !settings.javaScriptEnabled,
                            onCheckedChange = { blockScripts -> onJavaScriptChange(!blockScripts) }
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onDismiss()
                    onOpenGlobalShieldsSettings()
                },
                modifier = Modifier.testTag("brave_shields_open_global_settings")
            ) {
                Text("Global defaults")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Done")
            }
        }
    )
}

/**
 * Clean, minimal Brave Browser Settings screen with all functional sub-screens.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BraveBrowserSettingsScreen(
    settings: BrowserSettingsSnapshot,
    downloadsSettings: BraveDownloadsSettingsSnapshot,
    stats: BraveShieldsStats,
    initialRoute: BraveSettingsRoute = BraveSettingsRoute.MAIN,
    onSearchEngineChange: (BrowserSearchEngine) -> Unit,
    onPrivateSearchEngineChange: (BrowserSearchEngine) -> Unit,
    onSearchSuggestionsChange: (Boolean) -> Unit,
    onShieldsBlockingModeChange: (BraveShieldsBlockingMode) -> Unit,
    onHttpsUpgradeModeChange: (BraveHttpsUpgradeMode) -> Unit,
    onCookieBlockingModeChange: (BraveCookieBlockingMode) -> Unit,
    onFingerprintingModeChange: (BraveFingerprintingMode) -> Unit,
    onCosmeticFilteringChange: (Boolean) -> Unit,
    onBlockCookieConsentNoticesChange: (Boolean) -> Unit,
    onBlockSocialTrackersChange: (Boolean) -> Unit,
    onBlockSwitchToAppNoticesChange: (Boolean) -> Unit,
    onBlockTrackingParamsChange: (Boolean) -> Unit,
    onDeAmpChange: (Boolean) -> Unit,
    onBlockWebRtcLeaksChange: (Boolean) -> Unit,
    onPrivateBrowsingOnlyChange: (Boolean) -> Unit,
    onSendDoNotTrackChange: (Boolean) -> Unit,
    onForgetSiteDataOnCloseChange: (Boolean) -> Unit,
    onClearDataOnExitChange: (Boolean) -> Unit,
    onSaveHistoryChange: (Boolean) -> Unit,
    onSafeBrowsingChange: (Boolean) -> Unit,
    onRemoveDisabledHost: (String) -> Unit,
    onClearDisabledHosts: () -> Unit,
    onEnabledFilterListsChange: (Set<String>) -> Unit,
    onSaveAndRebuildCustomFilters: (Set<String>, String) -> Unit,
    onHomepageSave: (String) -> Unit,
    onShowBraveStatsOnNtpChange: (Boolean) -> Unit,
    onShowShortcutsChange: (Boolean) -> Unit,
    onShowRecentlyVisitedChange: (Boolean) -> Unit,
    onCloseTabsOnExitChange: (Boolean) -> Unit,
    onEnableTabGroupsChange: (Boolean) -> Unit,
    onAllowAutoplayChange: (Boolean) -> Unit,
    onBackgroundPlayChange: (Boolean) -> Unit,
    onBlockYouTubeDistractionsChange: (Boolean) -> Unit,
    onProtectedMediaDrmChange: (Boolean) -> Unit,
    onBottomToolbarChange: (Boolean) -> Unit,
    onShowHomeButtonChange: (Boolean) -> Unit,
    onAlwaysShowFullUrlsChange: (Boolean) -> Unit,
    onDesktopSiteByDefaultChange: (Boolean) -> Unit,
    onShowShieldsIconChange: (Boolean) -> Unit,
    onSwipeToRefreshChange: (Boolean) -> Unit,
    onDarkenWebsitesChange: (Boolean) -> Unit,
    onTextZoomChange: (Int) -> Unit,
    onPinchZoomChange: (Boolean) -> Unit,
    onForceEnableZoomChange: (Boolean) -> Unit,
    onReaderModeAvailableChange: (Boolean) -> Unit,
    onVideoQualityCapChange: (DownloaderVideoQuality) -> Unit,
    onAudioOnlyModeChange: (Boolean) -> Unit,
    onSubfolderModeChange: (DownloaderSubfolderMode) -> Unit,
    onWifiOnlyDownloadsChange: (Boolean) -> Unit,
    onMaxConcurrentDownloadsChange: (Int) -> Unit,
    onJavaScriptChange: (Boolean) -> Unit,
    onLoadImagesChange: (Boolean) -> Unit,
    onBlockPopupsChange: (Boolean) -> Unit,
    onBlockMixedContentChange: (Boolean) -> Unit,
    onMuteSitesByDefaultChange: (Boolean) -> Unit,
    onBlockExternalAppsChange: (Boolean) -> Unit,
    onGeolocationChange: (Boolean) -> Unit,
    onCameraMicChange: (Boolean) -> Unit,
    onDomStorageChange: (Boolean) -> Unit,
    onPreferredLanguageChange: (String) -> Unit,
    onClearBrowsingData: (ClearBrowsingDataSelection) -> Unit,
    onRebuildFilterEngine: () -> Unit,
    onResetAllSettings: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    var currentRoute by remember(initialRoute) { mutableStateOf(initialRoute) }
    var showResetConfirmation by remember { mutableStateOf(false) }

    BackHandler(enabled = true) {
        if (currentRoute != BraveSettingsRoute.MAIN) {
            currentRoute = BraveSettingsRoute.MAIN
        } else {
            onBack()
        }
    }

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .testTag("browser_settings_screen"),
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = currentRoute.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = {
                            if (currentRoute != BraveSettingsRoute.MAIN) {
                                currentRoute = BraveSettingsRoute.MAIN
                            } else {
                                onBack()
                            }
                        }
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back"
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            when (currentRoute) {
                BraveSettingsRoute.MAIN -> {
                    BraveSettingsHubContent(
                        settings = settings,
                        downloadsSettings = downloadsSettings,
                        onNavigate = { currentRoute = it }
                    )
                }

                BraveSettingsRoute.SHIELDS_AND_PRIVACY -> {
                    BraveShieldsAndPrivacyContent(
                        settings = settings,
                        onShieldsBlockingModeChange = onShieldsBlockingModeChange,
                        onHttpsUpgradeModeChange = onHttpsUpgradeModeChange,
                        onCookieBlockingModeChange = onCookieBlockingModeChange,
                        onFingerprintingModeChange = onFingerprintingModeChange,
                        onCosmeticFilteringChange = onCosmeticFilteringChange,
                        onBlockCookieConsentNoticesChange = onBlockCookieConsentNoticesChange,
                        onBlockSocialTrackersChange = onBlockSocialTrackersChange,
                        onBlockSwitchToAppNoticesChange = onBlockSwitchToAppNoticesChange,
                        onBlockTrackingParamsChange = onBlockTrackingParamsChange,
                        onDeAmpChange = onDeAmpChange,
                        onBlockWebRtcLeaksChange = onBlockWebRtcLeaksChange,
                        onPrivateBrowsingOnlyChange = onPrivateBrowsingOnlyChange,
                        onSendDoNotTrackChange = onSendDoNotTrackChange,
                        onForgetSiteDataOnCloseChange = onForgetSiteDataOnCloseChange,
                        onClearDataOnExitChange = onClearDataOnExitChange,
                        onSaveHistoryChange = onSaveHistoryChange,
                        onSafeBrowsingChange = onSafeBrowsingChange,
                        onJavaScriptChange = onJavaScriptChange,
                        onRemoveDisabledHost = onRemoveDisabledHost,
                        onClearDisabledHosts = onClearDisabledHosts,
                        onOpenContentFiltering = { currentRoute = BraveSettingsRoute.CONTENT_FILTERING },
                        onOpenClearBrowsingData = { currentRoute = BraveSettingsRoute.CLEAR_BROWSING_DATA }
                    )
                }

                BraveSettingsRoute.CONTENT_FILTERING -> {
                    BraveContentFilteringContent(
                        settings = settings,
                        onEnabledFilterListsChange = onEnabledFilterListsChange,
                        onSaveAndRebuildCustomFilters = onSaveAndRebuildCustomFilters
                    )
                }

                BraveSettingsRoute.SEARCH_ENGINES -> {
                    BraveSearchEnginesContent(
                        settings = settings,
                        onSearchEngineChange = onSearchEngineChange,
                        onPrivateSearchEngineChange = onPrivateSearchEngineChange,
                        onSearchSuggestionsChange = onSearchSuggestionsChange
                    )
                }

                BraveSettingsRoute.MEDIA -> {
                    BraveSettingsSwitchRow(
                        title = "Allow media autoplay",
                        checked = settings.allowAutoplay,
                        onCheckedChange = onAllowAutoplayChange
                    )
                    BraveSettingsSwitchRow(
                        title = "Background play",
                        checked = settings.backgroundPlayEnabled,
                        onCheckedChange = onBackgroundPlayChange
                    )
                    BraveSettingsSwitchRow(
                        title = "Hide YouTube distractions",
                        checked = settings.blockYouTubeDistractions,
                        onCheckedChange = onBlockYouTubeDistractionsChange
                    )
                    BraveSettingsSwitchRow(
                        title = "Protected content (DRM)",
                        checked = settings.protectedMediaDrmEnabled,
                        onCheckedChange = onProtectedMediaDrmChange
                    )
                }

                BraveSettingsRoute.APPEARANCE -> {
                    BraveSettingsSwitchRow(
                        title = "Bottom toolbar",
                        checked = settings.bottomToolbarEnabled,
                        onCheckedChange = onBottomToolbarChange
                    )
                    BraveSettingsSwitchRow(
                        title = "Show Home button",
                        checked = settings.showHomeButton,
                        onCheckedChange = onShowHomeButtonChange
                    )
                    BraveSettingsSwitchRow(
                        title = "Always show full URLs",
                        checked = settings.alwaysShowFullUrls,
                        onCheckedChange = onAlwaysShowFullUrlsChange
                    )
                    BraveSettingsSwitchRow(
                        title = "Pull to refresh",
                        checked = settings.swipeToRefreshEnabled,
                        onCheckedChange = onSwipeToRefreshChange
                    )
                    HorizontalDivider()
                    BraveSettingsSwitchRow(
                        title = "Desktop site by default",
                        checked = settings.desktopSiteByDefault,
                        onCheckedChange = onDesktopSiteByDefaultChange
                    )
                    BraveSettingsSwitchRow(
                        title = "Allow website darkening",
                        checked = settings.darkenWebsites,
                        onCheckedChange = onDarkenWebsitesChange,
                        enabled = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                    )
                }

                BraveSettingsRoute.HOMEPAGE -> {
                    BraveHomepageContent(
                        settings = settings,
                        onHomepageSave = onHomepageSave,
                        onShowBraveStatsOnNtpChange = onShowBraveStatsOnNtpChange,
                        onShowShortcutsChange = onShowShortcutsChange,
                        onShowRecentlyVisitedChange = onShowRecentlyVisitedChange
                    )
                }

                BraveSettingsRoute.TABS -> {
                    BraveSettingsSwitchRow(
                        title = "Close tabs on exit",
                        checked = settings.closeTabsOnExit,
                        onCheckedChange = onCloseTabsOnExitChange
                    )
                    BraveSettingsSwitchRow(
                        title = "Enable tab groups",
                        checked = settings.enableTabGroups,
                        onCheckedChange = onEnableTabGroupsChange
                    )
                }

                BraveSettingsRoute.ACCESSIBILITY -> {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Page text size",
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = "${settings.textZoom}%",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Slider(
                            value = settings.textZoom.toFloat().coerceIn(50f, 200f),
                            onValueChange = { onTextZoomChange(it.toInt().coerceIn(50, 200)) },
                            valueRange = 50f..200f,
                            steps = 29,
                            modifier = Modifier.testTag("browser_text_zoom_slider")
                        )
                    }
                    HorizontalDivider()
                    BraveSettingsSwitchRow(
                        title = "Pinch to zoom",
                        checked = settings.pinchZoomEnabled,
                        onCheckedChange = onPinchZoomChange
                    )
                    BraveSettingsSwitchRow(
                        title = "Force enable zoom",
                        checked = settings.forceEnableZoom,
                        onCheckedChange = onForceEnableZoomChange
                    )
                    BraveSettingsSwitchRow(
                        title = "Simplified view",
                        checked = settings.readerModeAvailable,
                        onCheckedChange = onReaderModeAvailableChange
                    )
                }

                BraveSettingsRoute.DOWNLOADS -> {
                    BraveDownloadsSettingsContent(
                        downloadsSettings = downloadsSettings,
                        onVideoQualityCapChange = onVideoQualityCapChange,
                        onAudioOnlyModeChange = onAudioOnlyModeChange,
                        onSubfolderModeChange = onSubfolderModeChange,
                        onWifiOnlyDownloadsChange = onWifiOnlyDownloadsChange,
                        onMaxConcurrentDownloadsChange = onMaxConcurrentDownloadsChange
                    )
                }

                BraveSettingsRoute.SITE_SETTINGS -> {
                    BraveCycleOptionRow(
                        title = "Cookies",
                        valueLabel = settings.cookieBlockingMode.label,
                        onClick = {
                            val next = when (settings.cookieBlockingMode) {
                                BraveCookieBlockingMode.CROSS_SITE -> BraveCookieBlockingMode.ALL
                                BraveCookieBlockingMode.ALL -> BraveCookieBlockingMode.DISABLED
                                BraveCookieBlockingMode.DISABLED -> BraveCookieBlockingMode.CROSS_SITE
                            }
                            onCookieBlockingModeChange(next)
                        }
                    )
                    BraveSettingsSwitchRow(
                        title = "JavaScript",
                        checked = settings.javaScriptEnabled,
                        onCheckedChange = onJavaScriptChange
                    )
                    BraveSettingsSwitchRow(
                        title = "Load images",
                        checked = settings.loadImages,
                        onCheckedChange = onLoadImagesChange
                    )
                    BraveSettingsSwitchRow(
                        title = "Block pop-ups",
                        checked = settings.blockPopups,
                        onCheckedChange = onBlockPopupsChange
                    )
                    BraveSettingsSwitchRow(
                        title = "Block insecure content",
                        checked = settings.blockMixedContent,
                        onCheckedChange = onBlockMixedContentChange
                    )
                    BraveSettingsSwitchRow(
                        title = "Mute sites by default",
                        checked = settings.muteSitesByDefault,
                        onCheckedChange = onMuteSitesByDefaultChange
                    )
                    BraveSettingsSwitchRow(
                        title = "Protected content (DRM)",
                        checked = settings.protectedMediaDrmEnabled,
                        onCheckedChange = onProtectedMediaDrmChange
                    )
                    BraveSettingsSwitchRow(
                        title = "Block external app links",
                        checked = settings.blockExternalApps,
                        onCheckedChange = onBlockExternalAppsChange
                    )
                    HorizontalDivider()
                    BraveSettingsSwitchRow(
                        title = "Location",
                        checked = settings.geolocationEnabled,
                        onCheckedChange = onGeolocationChange
                    )
                    BraveSettingsSwitchRow(
                        title = "Camera & microphone",
                        checked = settings.cameraMicEnabled,
                        onCheckedChange = onCameraMicChange
                    )
                    BraveSettingsSwitchRow(
                        title = "Site storage",
                        checked = settings.domStorageEnabled,
                        onCheckedChange = onDomStorageChange
                    )
                }

                BraveSettingsRoute.LANGUAGES -> {
                    BRAVE_LANGUAGE_OPTIONS.forEach { (code, label) ->
                        val selected = settings.preferredLanguage.equals(code, ignoreCase = true)
                        Surface(
                            onClick = { onPreferredLanguageChange(code) },
                            shape = RoundedCornerShape(12.dp),
                            color = if (selected) MaterialTheme.colorScheme.secondaryContainer
                            else MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(
                                    selected = selected,
                                    onClick = { onPreferredLanguageChange(code) }
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                                )
                            }
                        }
                    }
                }

                BraveSettingsRoute.CLEAR_BROWSING_DATA -> {
                    BraveClearBrowsingDataContent(
                        disabledHostsCount = settings.disabledShieldsHosts.size,
                        clearDataOnExit = settings.clearDataOnExit,
                        onClearDataOnExitChange = onClearDataOnExitChange,
                        onClear = onClearBrowsingData
                    )
                }

                BraveSettingsRoute.ABOUT_ENGINE -> {
                    BraveAboutEngineContent(
                        stats = stats,
                        enabledFilterCount = settings.enabledFilterLists.size,
                        onRebuildEngine = onRebuildFilterEngine,
                        onRequestResetAll = { showResetConfirmation = true }
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }

    if (showResetConfirmation) {
        AlertDialog(
            onDismissRequest = { showResetConfirmation = false },
            title = { Text("Reset browser settings?") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showResetConfirmation = false
                        onResetAllSettings()
                    }
                ) {
                    Text("Reset", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetConfirmation = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun BraveSettingsHubContent(
    settings: BrowserSettingsSnapshot,
    downloadsSettings: BraveDownloadsSettingsSnapshot,
    onNavigate: (BraveSettingsRoute) -> Unit
) {
    BraveSettingsNavRow(
        icon = Icons.Default.Shield,
        title = "Emre Shields & privacy",
        value = settings.shieldsBlockingMode.label,
        onClick = { onNavigate(BraveSettingsRoute.SHIELDS_AND_PRIVACY) }
    )
    BraveSettingsNavRow(
        icon = Icons.Default.Search,
        title = "Search engines",
        value = settings.searchEngine.shortLabel,
        onClick = { onNavigate(BraveSettingsRoute.SEARCH_ENGINES) }
    )
    BraveSettingsNavRow(
        icon = Icons.Default.FilterList,
        title = "Content filtering",
        value = "${settings.enabledFilterLists.size} lists",
        onClick = { onNavigate(BraveSettingsRoute.CONTENT_FILTERING) }
    )
    BraveSettingsNavRow(
        icon = Icons.Default.PlayCircle,
        title = "Media",
        value = "",
        onClick = { onNavigate(BraveSettingsRoute.MEDIA) }
    )

    HorizontalDivider()

    BraveSettingsNavRow(
        icon = Icons.Default.Palette,
        title = "Appearance",
        value = if (settings.bottomToolbarEnabled) "Bottom" else "Top",
        onClick = { onNavigate(BraveSettingsRoute.APPEARANCE) }
    )
    BraveSettingsNavRow(
        icon = Icons.Default.Home,
        title = "Homepage",
        value = if (settings.homepageUrl.isBlank()) "Default" else "Custom",
        onClick = { onNavigate(BraveSettingsRoute.HOMEPAGE) }
    )
    BraveSettingsNavRow(
        icon = Icons.Default.Layers,
        title = "Tabs",
        value = "",
        onClick = { onNavigate(BraveSettingsRoute.TABS) }
    )
    BraveSettingsNavRow(
        icon = Icons.Default.Tune,
        title = "Accessibility",
        value = "${settings.textZoom}%",
        onClick = { onNavigate(BraveSettingsRoute.ACCESSIBILITY) }
    )
    BraveSettingsNavRow(
        icon = Icons.Default.Download,
        title = "Downloads",
        value = downloadsSettings.videoQualityCap.id,
        onClick = { onNavigate(BraveSettingsRoute.DOWNLOADS) }
    )

    HorizontalDivider()

    BraveSettingsNavRow(
        icon = Icons.Default.Language,
        title = "Site settings",
        value = "",
        onClick = { onNavigate(BraveSettingsRoute.SITE_SETTINGS) }
    )
    BraveSettingsNavRow(
        icon = Icons.Default.Language,
        title = "Languages",
        value = languageDisplayLabel(settings.preferredLanguage),
        onClick = { onNavigate(BraveSettingsRoute.LANGUAGES) }
    )
    BraveSettingsNavRow(
        icon = Icons.Default.DeleteSweep,
        title = "Clear browsing data",
        value = "",
        onClick = { onNavigate(BraveSettingsRoute.CLEAR_BROWSING_DATA) }
    )
    BraveSettingsNavRow(
        icon = Icons.Default.Info,
        title = "About Emre engine",
        value = "",
        onClick = { onNavigate(BraveSettingsRoute.ABOUT_ENGINE) }
    )
}

@Composable
private fun BraveShieldsAndPrivacyContent(
    settings: BrowserSettingsSnapshot,
    onShieldsBlockingModeChange: (BraveShieldsBlockingMode) -> Unit,
    onHttpsUpgradeModeChange: (BraveHttpsUpgradeMode) -> Unit,
    onCookieBlockingModeChange: (BraveCookieBlockingMode) -> Unit,
    onFingerprintingModeChange: (BraveFingerprintingMode) -> Unit,
    onCosmeticFilteringChange: (Boolean) -> Unit,
    onBlockCookieConsentNoticesChange: (Boolean) -> Unit,
    onBlockSocialTrackersChange: (Boolean) -> Unit,
    onBlockSwitchToAppNoticesChange: (Boolean) -> Unit,
    onBlockTrackingParamsChange: (Boolean) -> Unit,
    onDeAmpChange: (Boolean) -> Unit,
    onBlockWebRtcLeaksChange: (Boolean) -> Unit,
    onPrivateBrowsingOnlyChange: (Boolean) -> Unit,
    onSendDoNotTrackChange: (Boolean) -> Unit,
    onForgetSiteDataOnCloseChange: (Boolean) -> Unit,
    onClearDataOnExitChange: (Boolean) -> Unit,
    onSaveHistoryChange: (Boolean) -> Unit,
    onSafeBrowsingChange: (Boolean) -> Unit,
    onJavaScriptChange: (Boolean) -> Unit,
    onRemoveDisabledHost: (String) -> Unit,
    onClearDisabledHosts: () -> Unit,
    onOpenContentFiltering: () -> Unit,
    onOpenClearBrowsingData: () -> Unit
) {
    BraveRadioGroupCard(
        title = "Block trackers & ads",
        options = BraveShieldsBlockingMode.entries,
        selected = settings.shieldsBlockingMode,
        labelOf = { it.label },
        onSelect = onShieldsBlockingModeChange
    )
    BraveRadioGroupCard(
        title = "Upgrade connections to HTTPS",
        options = BraveHttpsUpgradeMode.entries,
        selected = settings.httpsUpgradeMode,
        labelOf = { it.label },
        onSelect = onHttpsUpgradeModeChange
    )
    BraveRadioGroupCard(
        title = "Block cookies",
        options = BraveCookieBlockingMode.entries,
        selected = settings.cookieBlockingMode,
        labelOf = { it.label },
        onSelect = onCookieBlockingModeChange
    )
    BraveRadioGroupCard(
        title = "Block fingerprinting",
        options = BraveFingerprintingMode.entries,
        selected = settings.fingerprintingMode,
        labelOf = { it.label },
        onSelect = onFingerprintingModeChange
    )

    HorizontalDivider()
    BraveSettingsSwitchRow(
        title = "Cosmetic filtering",
        checked = settings.cosmeticFilteringEnabled,
        onCheckedChange = onCosmeticFilteringChange
    )
    BraveSettingsSwitchRow(
        title = "Block cookie consent notices",
        checked = settings.blockCookieConsentNotices,
        onCheckedChange = onBlockCookieConsentNoticesChange
    )
    BraveSettingsSwitchRow(
        title = "Block social trackers & logins",
        checked = settings.blockSocialTrackers,
        onCheckedChange = onBlockSocialTrackersChange
    )
    BraveSettingsSwitchRow(
        title = "Block \"Switch to App\" notices",
        checked = settings.blockSwitchToAppNotices,
        onCheckedChange = onBlockSwitchToAppNoticesChange
    )
    BraveSettingsSwitchRow(
        title = "Strip tracking URL parameters",
        checked = settings.blockTrackingParams,
        onCheckedChange = onBlockTrackingParamsChange
    )
    BraveSettingsSwitchRow(
        title = "Auto-redirect AMP pages",
        checked = settings.deAmpEnabled,
        onCheckedChange = onDeAmpChange
    )
    BraveSettingsSwitchRow(
        title = "Block WebRTC IP leaks",
        checked = settings.blockWebRtcLeaks,
        onCheckedChange = onBlockWebRtcLeaksChange
    )
    BraveSettingsSwitchRow(
        title = "Block scripts",
        checked = !settings.javaScriptEnabled,
        onCheckedChange = { block -> onJavaScriptChange(!block) }
    )
    BraveSettingsNavRow(
        icon = Icons.Default.FilterList,
        title = "Content filtering",
        value = "${settings.enabledFilterLists.size} lists",
        onClick = onOpenContentFiltering
    )

    HorizontalDivider()
    BraveSettingsSwitchRow(
        title = "Private Browsing Only",
        checked = settings.privateBrowsingOnly,
        onCheckedChange = onPrivateBrowsingOnlyChange
    )
    BraveSettingsSwitchRow(
        title = "Send \"Do Not Track\" & GPC",
        checked = settings.sendDoNotTrack,
        onCheckedChange = onSendDoNotTrackChange
    )
    BraveSettingsSwitchRow(
        title = "Forget me when I close a site",
        checked = settings.forgetSiteDataOnClose,
        onCheckedChange = onForgetSiteDataOnCloseChange
    )
    BraveSettingsSwitchRow(
        title = "Clear browsing data on exit",
        checked = settings.clearDataOnExit,
        onCheckedChange = onClearDataOnExitChange
    )
    BraveSettingsSwitchRow(
        title = "Save browsing history",
        checked = settings.saveHistory && !settings.privateBrowsingOnly,
        onCheckedChange = onSaveHistoryChange,
        enabled = !settings.privateBrowsingOnly
    )
    BraveSettingsSwitchRow(
        title = "Safe Browsing",
        checked = settings.safeBrowsingEnabled,
        onCheckedChange = onSafeBrowsingChange
    )
    BraveSettingsNavRow(
        icon = Icons.Default.DeleteSweep,
        title = "Clear browsing data",
        value = "",
        onClick = onOpenClearBrowsingData
    )

    if (settings.disabledShieldsHosts.isNotEmpty()) {
        HorizontalDivider()
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Shields Down (${settings.disabledShieldsHosts.size})",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            TextButton(onClick = onClearDisabledHosts) {
                Text("Clear all")
            }
        }
        settings.disabledShieldsHosts.sorted().forEach { host ->
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = host,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = { onRemoveDisabledHost(host) },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.DeleteOutline,
                            contentDescription = "Re-enable Shields for $host",
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BraveContentFilteringContent(
    settings: BrowserSettingsSnapshot,
    onEnabledFilterListsChange: (Set<String>) -> Unit,
    onSaveAndRebuildCustomFilters: (Set<String>, String) -> Unit
) {
    var selectedLists by remember(settings.enabledFilterLists) { mutableStateOf(settings.enabledFilterLists) }
    var customRulesDraft by remember(settings.customFilterRules) { mutableStateOf(settings.customFilterRules) }

    AdBlockEngine.AVAILABLE_FILTER_LISTS.forEach { list ->
        val isChecked = list.id in selectedLists
        BraveCheckboxRow(
            title = list.title,
            checked = isChecked,
            onCheckedChange = { checked ->
                val updated = if (checked) selectedLists + list.id else selectedLists - list.id
                selectedLists = updated
                onEnabledFilterListsChange(updated)
            }
        )
    }

    HorizontalDivider()
    OutlinedTextField(
        value = customRulesDraft,
        onValueChange = { customRulesDraft = it },
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 110.dp)
            .testTag("brave_custom_filters_input"),
        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
        label = { Text("Custom filters") },
        placeholder = { Text("||ads.example.com^") },
        maxLines = 12
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Button(
            onClick = { onSaveAndRebuildCustomFilters(selectedLists, customRulesDraft) },
            modifier = Modifier.weight(1f).testTag("brave_apply_custom_filters")
        ) {
            Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Apply rules")
        }
        if (customRulesDraft.isNotBlank()) {
            OutlinedButton(
                onClick = {
                    customRulesDraft = ""
                    onSaveAndRebuildCustomFilters(selectedLists, "")
                }
            ) {
                Text("Clear")
            }
        }
    }
}

@Composable
private fun BraveSearchEnginesContent(
    settings: BrowserSettingsSnapshot,
    onSearchEngineChange: (BrowserSearchEngine) -> Unit,
    onPrivateSearchEngineChange: (BrowserSearchEngine) -> Unit,
    onSearchSuggestionsChange: (Boolean) -> Unit
) {
    BraveRadioGroupCard(
        title = "Standard tab",
        options = BrowserSearchEngine.entries,
        selected = settings.searchEngine,
        labelOf = { it.label },
        onSelect = onSearchEngineChange
    )
    BraveRadioGroupCard(
        title = "Private tab",
        options = BrowserSearchEngine.entries,
        selected = settings.privateSearchEngine,
        labelOf = { it.label },
        onSelect = onPrivateSearchEngineChange
    )
    HorizontalDivider()
    BraveSettingsSwitchRow(
        title = "Autocomplete suggestions",
        checked = settings.searchSuggestionsEnabled,
        onCheckedChange = onSearchSuggestionsChange
    )
}

@Composable
private fun BraveHomepageContent(
    settings: BrowserSettingsSnapshot,
    onHomepageSave: (String) -> Unit,
    onShowBraveStatsOnNtpChange: (Boolean) -> Unit,
    onShowShortcutsChange: (Boolean) -> Unit,
    onShowRecentlyVisitedChange: (Boolean) -> Unit
) {
    var homepageDraft by remember(settings.homepageUrl) { mutableStateOf(settings.homepageUrl) }
    var homepageError by remember { mutableStateOf<String?>(null) }

    OutlinedTextField(
        value = homepageDraft,
        onValueChange = {
            homepageDraft = it
            homepageError = null
        },
        modifier = Modifier.fillMaxWidth().testTag("browser_homepage_field"),
        singleLine = true,
        label = { Text("Homepage URL") },
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Uri,
            imeAction = ImeAction.Done
        ),
        isError = homepageError != null,
        supportingText = { homepageError?.let { Text(it) } }
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Button(
            onClick = {
                val entered = homepageDraft.trim()
                val candidate = when {
                    entered.isBlank() -> ""
                    entered.startsWith("https://", ignoreCase = true) ||
                        entered.startsWith("http://", ignoreCase = true) -> entered
                    else -> "https://$entered"
                }
                val parsed = Uri.parse(candidate)
                if (candidate.isNotBlank() &&
                    (parsed.scheme !in listOf("http", "https") || parsed.host.isNullOrBlank())
                ) {
                    homepageError = "Invalid URL"
                } else {
                    homepageError = null
                    homepageDraft = candidate
                    onHomepageSave(candidate)
                }
            },
            modifier = Modifier.testTag("browser_save_homepage")
        ) {
            Text("Save")
        }
        TextButton(
            onClick = {
                homepageDraft = ""
                homepageError = null
                onHomepageSave("")
            },
            modifier = Modifier.testTag("browser_reset_homepage")
        ) {
            Text("Reset")
        }
    }

    HorizontalDivider()
    BraveSettingsSwitchRow(
        title = "Show Emre Stats",
        checked = settings.showBraveStatsOnNtp,
        onCheckedChange = onShowBraveStatsOnNtpChange
    )
    BraveSettingsSwitchRow(
        title = "Show shortcuts",
        checked = settings.showShortcuts,
        onCheckedChange = onShowShortcutsChange
    )
    BraveSettingsSwitchRow(
        title = "Show recently visited",
        checked = settings.showRecentlyVisited,
        onCheckedChange = onShowRecentlyVisitedChange
    )
}

@Composable
private fun BraveDownloadsSettingsContent(
    downloadsSettings: BraveDownloadsSettingsSnapshot,
    onVideoQualityCapChange: (DownloaderVideoQuality) -> Unit,
    onAudioOnlyModeChange: (Boolean) -> Unit,
    onSubfolderModeChange: (DownloaderSubfolderMode) -> Unit,
    onWifiOnlyDownloadsChange: (Boolean) -> Unit,
    onMaxConcurrentDownloadsChange: (Int) -> Unit
) {
    BraveRadioGroupCard(
        title = "Folder organization",
        options = DownloaderSubfolderMode.entries,
        selected = downloadsSettings.subfolderMode,
        labelOf = { it.label },
        onSelect = onSubfolderModeChange
    )
    BraveRadioGroupCard(
        title = "Video quality cap",
        options = DownloaderVideoQuality.entries,
        selected = downloadsSettings.videoQualityCap,
        labelOf = { it.label },
        onSelect = onVideoQualityCapChange
    )
    HorizontalDivider()
    BraveSettingsSwitchRow(
        title = "Audio-only mode",
        checked = downloadsSettings.audioOnlyMode,
        onCheckedChange = onAudioOnlyModeChange
    )
    BraveSettingsSwitchRow(
        title = "Wi-Fi only downloads",
        checked = downloadsSettings.wifiOnlyDownloads,
        onCheckedChange = onWifiOnlyDownloadsChange
    )
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Max concurrent downloads",
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = "${downloadsSettings.maxConcurrentDownloads}",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary
            )
        }
        Slider(
            value = downloadsSettings.maxConcurrentDownloads.toFloat().coerceIn(1f, 6f),
            onValueChange = { onMaxConcurrentDownloadsChange(it.toInt().coerceIn(1, 6)) },
            valueRange = 1f..6f,
            steps = 4
        )
    }
}

@Composable
private fun BraveClearBrowsingDataContent(
    disabledHostsCount: Int,
    clearDataOnExit: Boolean,
    onClearDataOnExitChange: (Boolean) -> Unit,
    onClear: (ClearBrowsingDataSelection) -> Unit
) {
    var clearHistory by remember { mutableStateOf(true) }
    var clearCookies by remember { mutableStateOf(true) }
    var clearCache by remember { mutableStateOf(true) }
    var clearFormData by remember { mutableStateOf(true) }
    var clearExceptions by remember { mutableStateOf(false) }

    val anySelected = clearHistory || clearCookies || clearCache || clearFormData || clearExceptions

    BraveSettingsSwitchRow(
        title = "Clear data on exit",
        checked = clearDataOnExit,
        onCheckedChange = onClearDataOnExitChange
    )
    HorizontalDivider()
    BraveCheckboxRow(
        title = "Browsing history",
        checked = clearHistory,
        onCheckedChange = { clearHistory = it }
    )
    BraveCheckboxRow(
        title = "Cookies and site data",
        checked = clearCookies,
        onCheckedChange = { clearCookies = it }
    )
    BraveCheckboxRow(
        title = "Cached images and files",
        checked = clearCache,
        onCheckedChange = { clearCache = it }
    )
    BraveCheckboxRow(
        title = "Form data",
        checked = clearFormData,
        onCheckedChange = { clearFormData = it }
    )
    BraveCheckboxRow(
        title = "Shields site exceptions ($disabledHostsCount)",
        checked = clearExceptions,
        onCheckedChange = { clearExceptions = it }
    )

    Spacer(Modifier.height(4.dp))
    Button(
        onClick = {
            onClear(
                ClearBrowsingDataSelection(
                    clearHistory = clearHistory,
                    clearCookiesAndSiteData = clearCookies,
                    clearCache = clearCache,
                    clearFormData = clearFormData,
                    clearShieldsExceptions = clearExceptions
                )
            )
        },
        enabled = anySelected,
        modifier = Modifier.fillMaxWidth().testTag("browser_confirm_clear_data"),
        shape = RoundedCornerShape(14.dp)
    ) {
        Icon(Icons.Default.DeleteSweep, contentDescription = null)
        Spacer(Modifier.width(8.dp))
        Text("Clear data")
    }
}

@Composable
private fun BraveAboutEngineContent(
    stats: BraveShieldsStats,
    enabledFilterCount: Int,
    onRebuildEngine: () -> Unit,
    onRequestResetAll: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = AdBlockEngine.engineSummary(),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = "Engine: ${if (stats.nativeEngineActive) "Rust JNI" else "Fallback"} • $enabledFilterCount lists • ${stats.totalBlocked} blocked",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }

    OutlinedButton(
        onClick = onRebuildEngine,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp)
    ) {
        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text("Rebuild filter cache")
    }

    OutlinedButton(
        onClick = onRequestResetAll,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp)
    ) {
        Icon(Icons.Default.RestartAlt, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text("Reset settings")
    }
}

@Composable
private fun BraveSettingsNavRow(
    icon: ImageVector,
    title: String,
    value: String,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(20.dp)
            )
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (value.isNotBlank()) {
                Text(
                    text = value,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(
                imageVector = Icons.Default.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
private fun BraveSettingsSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f)
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled
        )
    }
}

@Composable
private fun BraveCheckboxRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Surface(
        onClick = { onCheckedChange(!checked) },
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Checkbox(checked = checked, onCheckedChange = onCheckedChange)
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun <T> BraveRadioGroupCard(
    title: String,
    options: List<T>,
    selected: T,
    labelOf: (T) -> String,
    onSelect: (T) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
            )
            options.forEach { option ->
                val isSelected = option == selected
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelect(option) }
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    RadioButton(
                        selected = isSelected,
                        onClick = { onSelect(option) }
                    )
                    Text(
                        text = labelOf(option),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                    )
                }
            }
        }
    }
}

@Composable
private fun BraveCycleOptionRow(
    title: String,
    valueLabel: String,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = valueLabel,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}
