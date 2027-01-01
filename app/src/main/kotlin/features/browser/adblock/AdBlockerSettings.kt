package com.amresalehin.emre.browser.adblock

import com.amresalehin.emre.core.ui.EmreTextField
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.amresalehin.emre.core.media.BrowserSearchEngine
import com.amresalehin.emre.core.preferences.ShieldsCookieBlockingMode
import com.amresalehin.emre.core.preferences.ShieldsFingerprintingMode
import com.amresalehin.emre.core.preferences.ShieldsHttpsUpgradeMode
import com.amresalehin.emre.core.preferences.ShieldsBlockingMode
import com.amresalehin.emre.core.preferences.BrowserSettingsSnapshot
import com.amresalehin.emre.core.preferences.DownloaderSubfolderMode
import com.amresalehin.emre.core.preferences.DownloaderVideoQuality

enum class ShieldsSettingsRoute(val title: String) {
    MAIN("Browser settings"),
    SHIELDS_AND_PRIVACY("Ad Blocker"),
    CONTENT_FILTERING("Filters"),
    SEARCH_ENGINES("Search"),
    MEDIA("Media"),
    APPEARANCE("Appearance"),
    HOMEPAGE("Homepage"),
    TABS("Tabs"),
    ACCESSIBILITY("Accessibility"),
    DOWNLOADS("Downloads"),
    SITE_SETTINGS("Site settings"),
    LANGUAGES("Languages"),
    CLEAR_BROWSING_DATA("Clear data"),
    ABOUT_ENGINE("Engine")
}

data class ClearBrowsingDataSelection(
    val clearHistory: Boolean = true,
    val clearCookiesAndSiteData: Boolean = true,
    val clearCache: Boolean = true,
    val clearFormData: Boolean = true,
    val clearShieldsExceptions: Boolean = false
)

data class ShieldsDownloadsSettingsSnapshot(
    val videoQualityCap: DownloaderVideoQuality = DownloaderVideoQuality.BEST,
    val audioOnlyMode: Boolean = false,
    val subfolderMode: DownloaderSubfolderMode = DownloaderSubfolderMode.FLAT,
    val wifiOnlyDownloads: Boolean = false,
    val maxConcurrentDownloads: Int = 3
)

private data class BrowserSettingsGridEntry(
    val title: String,
    val icon: ImageVector,
    val route: ShieldsSettingsRoute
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

/**
 * Per-site Emre Shields panel opened from the browser overflow menu.
 */
@Composable
fun ShieldsPanelDialog(
    currentUrl: String,
    settings: BrowserSettingsSnapshot,
    stats: ShieldsStats,
    onToggleSiteShields: (host: String, shieldsUp: Boolean) -> Unit,
    onBlockingModeChange: (ShieldsBlockingMode) -> Unit,
    onJavaScriptChange: (Boolean) -> Unit,
    onFingerprintingModeChange: (ShieldsFingerprintingMode) -> Unit,
    onCookieModeChange: (ShieldsCookieBlockingMode) -> Unit,
    onOpenGlobalShieldsSettings: () -> Unit,
    onDismiss: () -> Unit
) {
    val host = remember(currentUrl) { AdBlockEngine.normalizeHost(currentUrl) }
    val isSecure = currentUrl.startsWith("https://", ignoreCase = true)
    val siteShieldsUp = host.isBlank() ||
        (settings.shieldsBlockingMode != ShieldsBlockingMode.DISABLED && !settings.disabledShieldsHosts.contains(host))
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
                        text = if (siteShieldsUp) "Ad Blocker ON" else "Ad Blocker OFF",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (host.isNotBlank()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = if (isSecure) Icons.Outlined.Lock else Icons.Outlined.LockOpen,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(12.dp)
                            )
                            Text(
                                text = host,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                            )
                        }
                    }
                }
                if (host.isNotBlank()) {
                    Switch(
                        checked = siteShieldsUp,
                        onCheckedChange = { checked ->
                            if (checked && settings.shieldsBlockingMode == ShieldsBlockingMode.DISABLED) {
                                onBlockingModeChange(ShieldsBlockingMode.STANDARD)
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
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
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
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLowest,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            recentBlocked.forEach { blockedUrl ->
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
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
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
                            text = "Advanced",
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
                        ShieldsCycleOptionRow(
                            title = "Trackers & ads",
                            valueLabel = settings.shieldsBlockingMode.label,
                            onClick = {
                                val next = when (settings.shieldsBlockingMode) {
                                    ShieldsBlockingMode.STANDARD -> ShieldsBlockingMode.AGGRESSIVE
                                    ShieldsBlockingMode.AGGRESSIVE -> ShieldsBlockingMode.DISABLED
                                    ShieldsBlockingMode.DISABLED -> ShieldsBlockingMode.STANDARD
                                }
                                onBlockingModeChange(next)
                            }
                        )
                        ShieldsCycleOptionRow(
                            title = "Cookies",
                            valueLabel = settings.cookieBlockingMode.label,
                            onClick = {
                                val next = when (settings.cookieBlockingMode) {
                                    ShieldsCookieBlockingMode.CROSS_SITE -> ShieldsCookieBlockingMode.ALL
                                    ShieldsCookieBlockingMode.ALL -> ShieldsCookieBlockingMode.DISABLED
                                    ShieldsCookieBlockingMode.DISABLED -> ShieldsCookieBlockingMode.CROSS_SITE
                                }
                                onCookieModeChange(next)
                            }
                        )
                        ShieldsCycleOptionRow(
                            title = "Fingerprinting",
                            valueLabel = settings.fingerprintingMode.label,
                            onClick = {
                                val next = when (settings.fingerprintingMode) {
                                    ShieldsFingerprintingMode.STANDARD -> ShieldsFingerprintingMode.STRICT
                                    ShieldsFingerprintingMode.STRICT -> ShieldsFingerprintingMode.DISABLED
                                    ShieldsFingerprintingMode.DISABLED -> ShieldsFingerprintingMode.STANDARD
                                }
                                onFingerprintingModeChange(next)
                            }
                        )
                        ShieldsSettingsSwitchRow(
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
                Text("Defaults")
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
 * Emre Browser Settings matching Emre's 2-column tile grid and zero-explanatory-text style.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShieldsSettingsScreen(
    settings: BrowserSettingsSnapshot,
    downloadsSettings: ShieldsDownloadsSettingsSnapshot,
    stats: ShieldsStats,
    initialRoute: ShieldsSettingsRoute = ShieldsSettingsRoute.MAIN,
    onSearchEngineChange: (BrowserSearchEngine) -> Unit,
    onPrivateSearchEngineChange: (BrowserSearchEngine) -> Unit,
    onSearchSuggestionsChange: (Boolean) -> Unit,
    onShieldsBlockingModeChange: (ShieldsBlockingMode) -> Unit,
    onHttpsUpgradeModeChange: (ShieldsHttpsUpgradeMode) -> Unit,
    onCookieBlockingModeChange: (ShieldsCookieBlockingMode) -> Unit,
    onFingerprintingModeChange: (ShieldsFingerprintingMode) -> Unit,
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
    onShowShieldsStatsOnNtpChange: (Boolean) -> Unit,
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
    isVisible: Boolean = true,
    modifier: Modifier = Modifier
) {
    var currentRoute by remember(initialRoute) { mutableStateOf(initialRoute) }
    var showResetConfirmation by remember { mutableStateOf(false) }

    BackHandler(enabled = isVisible && currentRoute != ShieldsSettingsRoute.MAIN) {
        currentRoute = ShieldsSettingsRoute.MAIN
    }

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .testTag("browser_settings_screen"),
        containerColor = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onSurface,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            // Floating 3-piece pill header matching Storage & Data and Backup & Restore.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    onClick = {
                        if (currentRoute != ShieldsSettingsRoute.MAIN) {
                            currentRoute = ShieldsSettingsRoute.MAIN
                        } else {
                            onBack()
                        }
                    },
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                    tonalElevation = 6.dp,
                    shadowElevation = 8.dp,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                    modifier = Modifier.size(44.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = "Back",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }

                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                    tonalElevation = 6.dp,
                    shadowElevation = 8.dp,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .padding(horizontal = 8.dp)
                ) {
                    Text(
                        text = currentRoute.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .padding(horizontal = 16.dp, vertical = 10.dp)
                            .basicMarquee(iterations = Int.MAX_VALUE)
                    )
                }

                Spacer(Modifier.size(44.dp))
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(
                    start = 16.dp,
                    end = 16.dp,
                    top = innerPadding.calculateTopPadding() + 10.dp,
                    bottom = innerPadding.calculateBottomPadding() + 10.dp
                ),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            when (currentRoute) {
                ShieldsSettingsRoute.MAIN -> {
                    BraveSettingsHubContent(onNavigate = { currentRoute = it })
                }

                ShieldsSettingsRoute.SHIELDS_AND_PRIVACY -> {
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
                        onOpenContentFiltering = { currentRoute = ShieldsSettingsRoute.CONTENT_FILTERING },
                        onOpenClearBrowsingData = { currentRoute = ShieldsSettingsRoute.CLEAR_BROWSING_DATA }
                    )
                }

                ShieldsSettingsRoute.CONTENT_FILTERING -> {
                    BraveContentFilteringContent(
                        settings = settings,
                        onEnabledFilterListsChange = onEnabledFilterListsChange,
                        onSaveAndRebuildCustomFilters = onSaveAndRebuildCustomFilters
                    )
                }

                ShieldsSettingsRoute.SEARCH_ENGINES -> {
                    BraveSearchEnginesContent(
                        settings = settings,
                        onSearchEngineChange = onSearchEngineChange,
                        onPrivateSearchEngineChange = onPrivateSearchEngineChange,
                        onSearchSuggestionsChange = onSearchSuggestionsChange
                    )
                }

                ShieldsSettingsRoute.MEDIA -> {
                    ShieldsSettingsSwitchRow(
                        title = "Autoplay",
                        checked = settings.allowAutoplay,
                        onCheckedChange = onAllowAutoplayChange
                    )
                    ShieldsSettingsSwitchRow(
                        title = "Background play",
                        checked = settings.backgroundPlayEnabled,
                        onCheckedChange = onBackgroundPlayChange
                    )
                    ShieldsSettingsSwitchRow(
                        title = "Hide YouTube distractions",
                        checked = settings.blockYouTubeDistractions,
                        onCheckedChange = onBlockYouTubeDistractionsChange
                    )
                    ShieldsSettingsSwitchRow(
                        title = "Protected content (DRM)",
                        checked = settings.protectedMediaDrmEnabled,
                        onCheckedChange = onProtectedMediaDrmChange
                    )
                }

                ShieldsSettingsRoute.APPEARANCE -> {
                    ShieldsSettingsSwitchRow(
                        title = "Bottom toolbar",
                        checked = settings.bottomToolbarEnabled,
                        onCheckedChange = onBottomToolbarChange
                    )
                    ShieldsSettingsSwitchRow(
                        title = "Show Home button",
                        checked = settings.showHomeButton,
                        onCheckedChange = onShowHomeButtonChange
                    )
                    ShieldsSettingsSwitchRow(
                        title = "Show Ad Blocker icon",
                        checked = settings.showShieldsIconInToolbar,
                        onCheckedChange = onShowShieldsIconChange
                    )
                    ShieldsSettingsSwitchRow(
                        title = "Always show full URLs",
                        checked = settings.alwaysShowFullUrls,
                        onCheckedChange = onAlwaysShowFullUrlsChange
                    )
                    ShieldsSettingsSwitchRow(
                        title = "Pull to refresh",
                        checked = settings.swipeToRefreshEnabled,
                        onCheckedChange = onSwipeToRefreshChange
                    )
                    ShieldsSettingsSwitchRow(
                        title = "Desktop site by default",
                        checked = settings.desktopSiteByDefault,
                        onCheckedChange = onDesktopSiteByDefaultChange
                    )
                    ShieldsSettingsSwitchRow(
                        title = "Website darkening",
                        checked = settings.darkenWebsites,
                        onCheckedChange = onDarkenWebsitesChange,
                        enabled = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                    )
                }

                ShieldsSettingsRoute.HOMEPAGE -> {
                    BraveHomepageContent(
                        settings = settings,
                        onHomepageSave = onHomepageSave,
                        onShowShieldsStatsOnNtpChange = onShowShieldsStatsOnNtpChange,
                        onShowShortcutsChange = onShowShortcutsChange,
                        onShowRecentlyVisitedChange = onShowRecentlyVisitedChange
                    )
                }

                ShieldsSettingsRoute.TABS -> {
                    ShieldsSettingsSwitchRow(
                        title = "Close tabs on exit",
                        checked = settings.closeTabsOnExit,
                        onCheckedChange = onCloseTabsOnExitChange
                    )
                }

                ShieldsSettingsRoute.ACCESSIBILITY -> {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        tonalElevation = 2.dp,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        var pendingTextZoom by remember(settings.textZoom) {
                            mutableFloatStateOf(settings.textZoom.toFloat().coerceIn(50f, 200f))
                        }
                        Column(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "Page text size",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "${pendingTextZoom.toInt()}%",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            Slider(
                                value = pendingTextZoom,
                                onValueChange = { pendingTextZoom = it.coerceIn(50f, 200f) },
                                onValueChangeFinished = {
                                    val committed = pendingTextZoom.toInt().coerceIn(50, 200)
                                    if (committed != settings.textZoom) {
                                        onTextZoomChange(committed)
                                    }
                                },
                                valueRange = 50f..200f,
                                steps = 29,
                                modifier = Modifier.testTag("browser_text_zoom_slider")
                            )
                        }
                    }
                    ShieldsSettingsSwitchRow(
                        title = "Pinch to zoom",
                        checked = settings.pinchZoomEnabled,
                        onCheckedChange = onPinchZoomChange
                    )
                    ShieldsSettingsSwitchRow(
                        title = "Force enable zoom",
                        checked = settings.forceEnableZoom,
                        onCheckedChange = onForceEnableZoomChange
                    )
                    ShieldsSettingsSwitchRow(
                        title = "Simplified view",
                        checked = settings.readerModeAvailable,
                        onCheckedChange = onReaderModeAvailableChange
                    )
                }

                ShieldsSettingsRoute.DOWNLOADS -> {
                    ShieldsDownloadsSettingsContent(
                        downloadsSettings = downloadsSettings,
                        onVideoQualityCapChange = onVideoQualityCapChange,
                        onAudioOnlyModeChange = onAudioOnlyModeChange,
                        onSubfolderModeChange = onSubfolderModeChange,
                        onWifiOnlyDownloadsChange = onWifiOnlyDownloadsChange,
                        onMaxConcurrentDownloadsChange = onMaxConcurrentDownloadsChange
                    )
                }

                ShieldsSettingsRoute.SITE_SETTINGS -> {
                    ShieldsCycleOptionRow(
                        title = "Cookies",
                        valueLabel = settings.cookieBlockingMode.label,
                        onClick = {
                            val next = when (settings.cookieBlockingMode) {
                                ShieldsCookieBlockingMode.CROSS_SITE -> ShieldsCookieBlockingMode.ALL
                                ShieldsCookieBlockingMode.ALL -> ShieldsCookieBlockingMode.DISABLED
                                ShieldsCookieBlockingMode.DISABLED -> ShieldsCookieBlockingMode.CROSS_SITE
                            }
                            onCookieBlockingModeChange(next)
                        }
                    )
                    ShieldsSettingsSwitchRow(
                        title = "JavaScript",
                        checked = settings.javaScriptEnabled,
                        onCheckedChange = onJavaScriptChange
                    )
                    ShieldsSettingsSwitchRow(
                        title = "Load images",
                        checked = settings.loadImages,
                        onCheckedChange = onLoadImagesChange
                    )
                    ShieldsSettingsSwitchRow(
                        title = "Block pop-ups",
                        checked = settings.blockPopups,
                        onCheckedChange = onBlockPopupsChange
                    )
                    ShieldsSettingsSwitchRow(
                        title = "Block insecure content",
                        checked = settings.blockMixedContent,
                        onCheckedChange = onBlockMixedContentChange
                    )
                    ShieldsSettingsSwitchRow(
                        title = "Mute sites",
                        checked = settings.muteSitesByDefault,
                        onCheckedChange = onMuteSitesByDefaultChange
                    )
                    ShieldsSettingsSwitchRow(
                        title = "Protected content (DRM)",
                        checked = settings.protectedMediaDrmEnabled,
                        onCheckedChange = onProtectedMediaDrmChange
                    )
                    ShieldsSettingsSwitchRow(
                        title = "Block external apps",
                        checked = settings.blockExternalApps,
                        onCheckedChange = onBlockExternalAppsChange
                    )
                    ShieldsSettingsSwitchRow(
                        title = "Location",
                        checked = settings.geolocationEnabled,
                        onCheckedChange = onGeolocationChange
                    )
                    ShieldsSettingsSwitchRow(
                        title = "Camera & microphone",
                        checked = settings.cameraMicEnabled,
                        onCheckedChange = onCameraMicChange
                    )
                    ShieldsSettingsSwitchRow(
                        title = "Site storage",
                        checked = settings.domStorageEnabled,
                        onCheckedChange = onDomStorageChange
                    )
                }

                ShieldsSettingsRoute.LANGUAGES -> {
                    BRAVE_LANGUAGE_OPTIONS.forEach { (code, label) ->
                        val selected = settings.preferredLanguage.equals(code, ignoreCase = true)
                        Surface(
                            onClick = { onPreferredLanguageChange(code) },
                            shape = RoundedCornerShape(16.dp),
                            color = if (selected) MaterialTheme.colorScheme.secondaryContainer
                            else MaterialTheme.colorScheme.surfaceContainer,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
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
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                                )
                            }
                        }
                    }
                }

                ShieldsSettingsRoute.CLEAR_BROWSING_DATA -> {
                    ShieldsClearBrowsingDataContent(
                        disabledHostsCount = settings.disabledShieldsHosts.size,
                        clearDataOnExit = settings.clearDataOnExit,
                        onClearDataOnExitChange = onClearDataOnExitChange,
                        onClear = onClearBrowsingData
                    )
                }

                ShieldsSettingsRoute.ABOUT_ENGINE -> {
                    ShieldsAboutEngineContent(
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

private data class BrowserSettingsCategorySection(
    val title: String,
    val entries: List<BrowserSettingsGridEntry>
)

@Composable
private fun BraveSettingsHubContent(
    onNavigate: (ShieldsSettingsRoute) -> Unit
) {
    val sections = remember {
        listOf(
            BrowserSettingsCategorySection(
                title = "General",
                entries = listOf(
                    BrowserSettingsGridEntry("Search", Icons.Outlined.Search, ShieldsSettingsRoute.SEARCH_ENGINES),
                    BrowserSettingsGridEntry("Homepage", Icons.Outlined.Home, ShieldsSettingsRoute.HOMEPAGE),
                    BrowserSettingsGridEntry("Tabs", Icons.Default.Layers, ShieldsSettingsRoute.TABS),
                    BrowserSettingsGridEntry("Downloads", Icons.Default.Download, ShieldsSettingsRoute.DOWNLOADS)
                )
            ),
            BrowserSettingsCategorySection(
                title = "Privacy & Security",
                entries = listOf(
                    BrowserSettingsGridEntry("Ad Blocker", Icons.Default.Shield, ShieldsSettingsRoute.SHIELDS_AND_PRIVACY),
                    BrowserSettingsGridEntry("Filters", Icons.Default.FilterList, ShieldsSettingsRoute.CONTENT_FILTERING),
                    BrowserSettingsGridEntry("Site settings", Icons.Outlined.Settings, ShieldsSettingsRoute.SITE_SETTINGS),
                    BrowserSettingsGridEntry("Clear data", Icons.Default.DeleteSweep, ShieldsSettingsRoute.CLEAR_BROWSING_DATA)
                )
            ),
            BrowserSettingsCategorySection(
                title = "Display & Media",
                entries = listOf(
                    BrowserSettingsGridEntry("Appearance", Icons.Default.Palette, ShieldsSettingsRoute.APPEARANCE),
                    BrowserSettingsGridEntry("Media", Icons.Default.PlayCircle, ShieldsSettingsRoute.MEDIA),
                    BrowserSettingsGridEntry("Accessibility", Icons.Outlined.Tune, ShieldsSettingsRoute.ACCESSIBILITY),
                    BrowserSettingsGridEntry("Languages", Icons.Default.Language, ShieldsSettingsRoute.LANGUAGES)
                )
            ),
            BrowserSettingsCategorySection(
                title = "About",
                entries = listOf(
                    BrowserSettingsGridEntry("Engine", Icons.Outlined.Info, ShieldsSettingsRoute.ABOUT_ENGINE)
                )
            )
        )
    }

    sections.forEachIndexed { sectionIndex, section ->
        if (sectionIndex > 0) {
            Spacer(modifier = Modifier.height(6.dp))
        }
        Text(
            text = section.title,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
        )
        val rows = remember(section.entries) { section.entries.chunked(2) }
        rows.forEach { row ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                row.forEach { entry ->
                    Surface(
                        onClick = { onNavigate(entry.route) },
                        modifier = Modifier
                            .weight(1f)
                            .height(64.dp),
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        tonalElevation = 2.dp,
                        shadowElevation = 3.5.dp,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = entry.icon,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                            Text(
                                text = entry.title,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.weight(1f).basicMarquee(iterations = Int.MAX_VALUE)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BraveShieldsAndPrivacyContent(
    settings: BrowserSettingsSnapshot,
    onShieldsBlockingModeChange: (ShieldsBlockingMode) -> Unit,
    onHttpsUpgradeModeChange: (ShieldsHttpsUpgradeMode) -> Unit,
    onCookieBlockingModeChange: (ShieldsCookieBlockingMode) -> Unit,
    onFingerprintingModeChange: (ShieldsFingerprintingMode) -> Unit,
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
    ShieldsRadioGroupCard(
        title = "Trackers & ads",
        options = ShieldsBlockingMode.entries,
        selected = settings.shieldsBlockingMode,
        labelOf = { it.label },
        onSelect = onShieldsBlockingModeChange
    )
    ShieldsRadioGroupCard(
        title = "HTTPS upgrade",
        options = ShieldsHttpsUpgradeMode.entries,
        selected = settings.httpsUpgradeMode,
        labelOf = { it.label },
        onSelect = onHttpsUpgradeModeChange
    )
    ShieldsRadioGroupCard(
        title = "Cookies",
        options = ShieldsCookieBlockingMode.entries,
        selected = settings.cookieBlockingMode,
        labelOf = { it.label },
        onSelect = onCookieBlockingModeChange
    )
    ShieldsRadioGroupCard(
        title = "Fingerprinting",
        options = ShieldsFingerprintingMode.entries,
        selected = settings.fingerprintingMode,
        labelOf = { it.label },
        onSelect = onFingerprintingModeChange
    )
    ShieldsSettingsSwitchRow(
        title = "Hide page ad elements",
        checked = settings.cosmeticFilteringEnabled,
        onCheckedChange = onCosmeticFilteringChange
    )
    ShieldsSettingsSwitchRow(
        title = "Block cookie notices",
        checked = settings.blockCookieConsentNotices,
        onCheckedChange = onBlockCookieConsentNoticesChange
    )
    ShieldsSettingsSwitchRow(
        title = "Block social trackers",
        checked = settings.blockSocialTrackers,
        onCheckedChange = onBlockSocialTrackersChange
    )
    ShieldsSettingsSwitchRow(
        title = "Block app banners",
        checked = settings.blockSwitchToAppNotices,
        onCheckedChange = onBlockSwitchToAppNoticesChange
    )
    ShieldsSettingsSwitchRow(
        title = "Strip tracking URLs",
        checked = settings.blockTrackingParams,
        onCheckedChange = onBlockTrackingParamsChange
    )
    ShieldsSettingsSwitchRow(
        title = "Auto-redirect AMP",
        checked = settings.deAmpEnabled,
        onCheckedChange = onDeAmpChange
    )
    ShieldsSettingsSwitchRow(
        title = "Block WebRTC leaks",
        checked = settings.blockWebRtcLeaks,
        onCheckedChange = onBlockWebRtcLeaksChange
    )
    ShieldsSettingsSwitchRow(
        title = "Block scripts",
        checked = !settings.javaScriptEnabled,
        onCheckedChange = { block -> onJavaScriptChange(!block) }
    )
    ShieldsSettingsNavRow(
        icon = Icons.Default.FilterList,
        title = "Filters",
        value = "${settings.enabledFilterLists.size}",
        onClick = onOpenContentFiltering
    )
    ShieldsSettingsSwitchRow(
        title = "Private only",
        checked = settings.privateBrowsingOnly,
        onCheckedChange = onPrivateBrowsingOnlyChange
    )
    ShieldsSettingsSwitchRow(
        title = "Do Not Track",
        checked = settings.sendDoNotTrack,
        onCheckedChange = onSendDoNotTrackChange
    )
    ShieldsSettingsSwitchRow(
        title = "Forget on close",
        checked = settings.forgetSiteDataOnClose,
        onCheckedChange = onForgetSiteDataOnCloseChange
    )
    ShieldsSettingsSwitchRow(
        title = "Clear on exit",
        checked = settings.clearDataOnExit,
        onCheckedChange = onClearDataOnExitChange
    )
    ShieldsSettingsSwitchRow(
        title = "Save history",
        checked = settings.saveHistory && !settings.privateBrowsingOnly,
        onCheckedChange = onSaveHistoryChange,
        enabled = !settings.privateBrowsingOnly
    )
    ShieldsSettingsSwitchRow(
        title = "Safe Browsing",
        checked = settings.safeBrowsingEnabled,
        onCheckedChange = onSafeBrowsingChange
    )
    ShieldsSettingsNavRow(
        icon = Icons.Default.DeleteSweep,
        title = "Clear data",
        value = "",
        onClick = onOpenClearBrowsingData
    )

    if (settings.disabledShieldsHosts.isNotEmpty()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Disabled Sites (${settings.disabledShieldsHosts.size})",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            TextButton(onClick = onClearDisabledHosts) {
                Text("Clear all")
            }
        }
        settings.disabledShieldsHosts.sorted().forEach { host ->
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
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
                        modifier = Modifier.weight(1f).basicMarquee(iterations = Int.MAX_VALUE),
                        maxLines = 1,
                        softWrap = false
                    )
                    IconButton(
                        onClick = { onRemoveDisabledHost(host) },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.DeleteOutline,
                            contentDescription = "Remove",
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
        ShieldsCheckboxRow(
            title = list.title,
            checked = isChecked,
            onCheckedChange = { checked ->
                val updated = if (checked) selectedLists + list.id else selectedLists - list.id
                selectedLists = updated
                onEnabledFilterListsChange(updated)
            }
        )
    }

    EmreTextField(
        value = customRulesDraft,
        onValueChange = { customRulesDraft = it },
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 110.dp)
            .testTag("brave_custom_filters_input"),
        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
        label = { Text("Custom filters") },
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
            Icon(Icons.Outlined.Check, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Apply")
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
    ShieldsRadioGroupCard(
        title = "Standard tab",
        options = BrowserSearchEngine.entries,
        selected = settings.searchEngine,
        labelOf = { it.label },
        onSelect = onSearchEngineChange
    )
    ShieldsRadioGroupCard(
        title = "Private tab",
        options = BrowserSearchEngine.entries,
        selected = settings.privateSearchEngine,
        labelOf = { it.label },
        onSelect = onPrivateSearchEngineChange
    )
    ShieldsSettingsSwitchRow(
        title = "Autocomplete",
        checked = settings.searchSuggestionsEnabled,
        onCheckedChange = onSearchSuggestionsChange
    )
}

@Composable
private fun BraveHomepageContent(
    settings: BrowserSettingsSnapshot,
    onHomepageSave: (String) -> Unit,
    onShowShieldsStatsOnNtpChange: (Boolean) -> Unit,
    onShowShortcutsChange: (Boolean) -> Unit,
    onShowRecentlyVisitedChange: (Boolean) -> Unit
) {
    var homepageDraft by remember(settings.homepageUrl) { mutableStateOf(settings.homepageUrl) }
    var homepageError by remember { mutableStateOf<String?>(null) }

    EmreTextField(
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

    ShieldsSettingsSwitchRow(
        title = "Show Emre Stats",
        checked = settings.showShieldsStatsOnNtp,
        onCheckedChange = onShowShieldsStatsOnNtpChange
    )
    ShieldsSettingsSwitchRow(
        title = "Show shortcuts",
        checked = settings.showShortcuts,
        onCheckedChange = onShowShortcutsChange
    )
    ShieldsSettingsSwitchRow(
        title = "Show recently visited",
        checked = settings.showRecentlyVisited,
        onCheckedChange = onShowRecentlyVisitedChange
    )
}

@Composable
private fun ShieldsDownloadsSettingsContent(
    downloadsSettings: ShieldsDownloadsSettingsSnapshot,
    onVideoQualityCapChange: (DownloaderVideoQuality) -> Unit,
    onAudioOnlyModeChange: (Boolean) -> Unit,
    onSubfolderModeChange: (DownloaderSubfolderMode) -> Unit,
    onWifiOnlyDownloadsChange: (Boolean) -> Unit,
    onMaxConcurrentDownloadsChange: (Int) -> Unit
) {
    ShieldsRadioGroupCard(
        title = "Folders",
        options = DownloaderSubfolderMode.entries,
        selected = downloadsSettings.subfolderMode,
        labelOf = { it.label },
        onSelect = onSubfolderModeChange
    )
    ShieldsRadioGroupCard(
        title = "Video quality",
        options = DownloaderVideoQuality.entries,
        selected = downloadsSettings.videoQualityCap,
        labelOf = { it.label },
        onSelect = onVideoQualityCapChange
    )
    ShieldsSettingsSwitchRow(
        title = "Audio only",
        checked = downloadsSettings.audioOnlyMode,
        onCheckedChange = onAudioOnlyModeChange
    )
    ShieldsSettingsSwitchRow(
        title = "Wi-Fi only",
        checked = downloadsSettings.wifiOnlyDownloads,
        onCheckedChange = onWifiOnlyDownloadsChange
    )
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 2.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        var pendingMaxConcurrent by remember(downloadsSettings.maxConcurrentDownloads) {
            mutableFloatStateOf(downloadsSettings.maxConcurrentDownloads.toFloat().coerceIn(1f, 6f))
        }
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Concurrent downloads",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "${pendingMaxConcurrent.toInt()}",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Slider(
                value = pendingMaxConcurrent,
                onValueChange = { pendingMaxConcurrent = it.coerceIn(1f, 16f) },
                onValueChangeFinished = {
                    val committed = pendingMaxConcurrent.toInt().coerceIn(1, 16)
                    if (committed != downloadsSettings.maxConcurrentDownloads) {
                        onMaxConcurrentDownloadsChange(committed)
                    }
                },
                valueRange = 1f..16f,
                steps = 4
            )
        }
    }
}

@Composable
private fun ShieldsClearBrowsingDataContent(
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

    ShieldsSettingsSwitchRow(
        title = "Clear on exit",
        checked = clearDataOnExit,
        onCheckedChange = onClearDataOnExitChange
    )
    ShieldsCheckboxRow(
        title = "History",
        checked = clearHistory,
        onCheckedChange = { clearHistory = it }
    )
    ShieldsCheckboxRow(
        title = "Cookies & site data",
        checked = clearCookies,
        onCheckedChange = { clearCookies = it }
    )
    ShieldsCheckboxRow(
        title = "Cache",
        checked = clearCache,
        onCheckedChange = { clearCache = it }
    )
    ShieldsCheckboxRow(
        title = "Form data",
        checked = clearFormData,
        onCheckedChange = { clearFormData = it }
    )
    ShieldsCheckboxRow(
        title = "Ad Blocker exceptions ($disabledHostsCount)",
        checked = clearExceptions,
        onCheckedChange = { clearExceptions = it }
    )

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
        shape = RoundedCornerShape(16.dp)
    ) {
        Icon(Icons.Default.DeleteSweep, contentDescription = null)
        Spacer(Modifier.width(8.dp))
        Text("Clear data")
    }
}

@Composable
private fun ShieldsAboutEngineContent(
    stats: ShieldsStats,
    enabledFilterCount: Int,
    onRebuildEngine: () -> Unit,
    onRequestResetAll: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 2.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = AdBlockEngine.engineSummary(),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = "$enabledFilterCount lists • ${stats.totalBlocked} blocked",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }

    OutlinedButton(
        onClick = onRebuildEngine,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp)
    ) {
        Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text("Rebuild cache")
    }

    OutlinedButton(
        onClick = onRequestResetAll,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp)
    ) {
        Icon(Icons.Default.RestartAlt, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text("Reset settings")
    }
}

@Composable
private fun ShieldsSettingsNavRow(
    icon: ImageVector,
    title: String,
    value: String,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 2.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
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
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f).basicMarquee(iterations = Int.MAX_VALUE),
                maxLines = 1,
                softWrap = false
            )
            if (value.isNotBlank()) {
                Text(
                    text = value,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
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
private fun ShieldsSettingsSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 2.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange,
                enabled = enabled
            )
        }
    }
}

@Composable
private fun ShieldsCheckboxRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Surface(
        onClick = { onCheckedChange(!checked) },
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 2.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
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
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun <T> ShieldsRadioGroupCard(
    title: String,
    options: List<T>,
    selected: T,
    labelOf: (T) -> String,
    onSelect: (T) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 2.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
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
private fun ShieldsCycleOptionRow(
    title: String,
    valueLabel: String,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 2.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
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
