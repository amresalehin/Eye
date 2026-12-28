package com.amresalehin.emregallery.core.preferences

import com.amresalehin.emregallery.core.media.BrowserSearchEngine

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
    FLAT("FLAT", "Single Folder", "Save all files directly in Downloads/Emre"),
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
enum class ShieldsBlockingMode(val id: String, val label: String, val description: String) {
    AGGRESSIVE("aggressive", "Aggressive", "Block first-party & third-party trackers, ads, and strict cosmetic elements"),
    STANDARD("standard", "Standard", "Block third-party trackers and ads while preserving site compatibility"),
    DISABLED("disabled", "Disabled", "Allow trackers and ads on all sites");

    companion object {
        fun fromId(id: String?): ShieldsBlockingMode =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: STANDARD
    }
}

enum class ShieldsHttpsUpgradeMode(val id: String, val label: String, val description: String) {
    STRICT("strict", "Strict", "Always upgrade HTTP connections and block insecure fallback"),
    STANDARD("standard", "Standard", "Upgrade HTTP connections to HTTPS whenever possible"),
    DISABLED("disabled", "Disabled", "Do not automatically upgrade HTTP connections");

    companion object {
        fun fromId(id: String?): ShieldsHttpsUpgradeMode =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: STANDARD
    }
}

enum class ShieldsCookieBlockingMode(val id: String, val label: String, val description: String) {
    CROSS_SITE("cross_site", "Block cross-site cookies", "Prevent third-party sites from setting tracking cookies"),
    ALL("all", "Block all cookies", "Block all cookies (may break logins on some sites)"),
    DISABLED("disabled", "Allow all cookies", "Allow first-party and third-party cookies");

    companion object {
        fun fromId(id: String?): ShieldsCookieBlockingMode =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: CROSS_SITE
    }
}

enum class ShieldsFingerprintingMode(val id: String, val label: String, val description: String) {
    STRICT("strict", "Strict", "Maximum canvas, WebGL, audio, and hardware fingerprinting protection"),
    STANDARD("standard", "Standard", "Randomize fingerprinting signals while keeping sites functional"),
    DISABLED("disabled", "Disabled", "Do not alter browser fingerprinting APIs");

    companion object {
        fun fromId(id: String?): ShieldsFingerprintingMode =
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
    val shieldsBlockingMode: ShieldsBlockingMode = ShieldsBlockingMode.STANDARD,
    val httpsUpgradeMode: ShieldsHttpsUpgradeMode = ShieldsHttpsUpgradeMode.STANDARD,
    val cookieBlockingMode: ShieldsCookieBlockingMode = ShieldsCookieBlockingMode.CROSS_SITE,
    val fingerprintingMode: ShieldsFingerprintingMode = ShieldsFingerprintingMode.STANDARD,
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
    val showShieldsStatsOnNtp: Boolean = false,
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
