package com.amresalehin.emregallery.core.preferences

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey

/**
 * Single source of truth for all SharedPreferences and Jetpack DataStore keys
 * and defaults used by the Media Downloader and Browser preference stores.
 */
internal object DownloaderPreferencesKeys {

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
    const val PREF_VIDEO_QUALITY = "video_quality_cap"
    const val PREF_AUDIO_ONLY = "audio_only_mode"
    const val PREF_AUDIO_FORMAT = "preferred_audio_format"
    const val PREF_MIN_KB = "min_kb_filter"
    const val PREF_MIN_WIDTH = "min_width_filter"
    const val PREF_MIN_HEIGHT = "min_height_filter"
    const val PREF_SHOW_SVG = "show_svg"
    const val PREF_SUBFOLDER_MODE = "subfolder_mode"
    const val PREF_FILENAME_TEMPLATE = "filename_template"
    const val PREF_WIFI_ONLY = "wifi_only_downloads"
    const val PREF_MAX_CONCURRENT = "max_concurrent_downloads"
    const val PREF_SEARCH_ENGINE = "browser_search_engine"
    const val PREF_BROWSER_JAVASCRIPT = "browser_javascript_enabled"
    const val PREF_BROWSER_AD_BLOCKING = "browser_ad_blocking_enabled"
    const val PREF_BROWSER_LOAD_IMAGES = "browser_load_images"
    const val PREF_BROWSER_THIRD_PARTY_COOKIES = "browser_third_party_cookies"
    const val PREF_BROWSER_SAVE_HISTORY = "browser_save_history"
    const val PREF_BROWSER_DESKTOP_BY_DEFAULT = "browser_desktop_site_by_default"
    const val PREF_BROWSER_TEXT_ZOOM = "browser_text_zoom"
    const val PREF_BROWSER_SAFE_BROWSING = "browser_safe_browsing"
    const val PREF_BROWSER_BLOCK_POPUPS = "browser_block_popups"
    const val PREF_BROWSER_BLOCK_MIXED_CONTENT = "browser_block_mixed_content"
    const val PREF_BROWSER_ALLOW_AUTOPLAY = "browser_allow_autoplay"
    const val PREF_BROWSER_PINCH_ZOOM = "browser_pinch_zoom"
    const val PREF_BROWSER_HOMEPAGE_URL = "browser_homepage_url"
    const val PREF_BROWSER_SHOW_SHORTCUTS = "browser_show_shortcuts"
    const val PREF_BROWSER_SHOW_RECENTLY_VISITED = "browser_show_recently_visited"
    const val PREF_BROWSER_DARKEN_WEBSITES = "browser_darken_websites"
    const val PREF_BRAVE_SHIELDS_MODE = "brave_shields_mode"
    const val PREF_BRAVE_HTTPS_UPGRADE = "brave_https_upgrade"
    const val PREF_BRAVE_COOKIE_MODE = "brave_cookie_mode"
    const val PREF_BRAVE_FINGERPRINTING = "brave_fingerprinting"
    const val PREF_BRAVE_COSMETIC_FILTERING = "brave_cosmetic_filtering"
    const val PREF_BRAVE_BLOCK_COOKIE_NOTICES = "brave_block_cookie_notices"
    const val PREF_BRAVE_BLOCK_SOCIAL_TRACKERS = "brave_block_social_trackers"
    const val PREF_BRAVE_BLOCK_TRACKING_PARAMS = "brave_block_tracking_params"
    const val PREF_BRAVE_DE_AMP = "brave_de_amp"
    const val PREF_BRAVE_DO_NOT_TRACK = "brave_do_not_track"
    const val PREF_BRAVE_FORGET_ON_CLOSE = "brave_forget_on_close"
    const val PREF_BRAVE_DISABLED_HOSTS = "brave_disabled_hosts"
    const val PREF_BRAVE_FILTER_LISTS = "brave_filter_lists"
    const val PREF_BRAVE_CUSTOM_FILTERS = "brave_custom_filters"
    const val PREF_BRAVE_SEARCH_SUGGESTIONS = "brave_search_suggestions"
    const val PREF_BRAVE_CLOSE_TABS_ON_EXIT = "brave_close_tabs_on_exit"
    const val PREF_BRAVE_ENABLE_TAB_GROUPS = "brave_enable_tab_groups"
    const val PREF_BRAVE_BACKGROUND_PLAY = "brave_background_play"
    const val PREF_BRAVE_BLOCK_YT_DISTRACTIONS = "brave_block_yt_distractions"
    const val PREF_BRAVE_BOTTOM_TOOLBAR = "brave_bottom_toolbar"
    const val PREF_BRAVE_SHOW_SHIELDS_ICON = "brave_show_shields_icon"
    const val PREF_BRAVE_SWIPE_TO_REFRESH = "brave_swipe_to_refresh"
    const val PREF_BRAVE_FORCE_ZOOM = "brave_force_zoom"
    const val PREF_BRAVE_READER_MODE = "brave_reader_mode"
    const val PREF_BRAVE_BLOCK_EXTERNAL_APPS = "brave_block_external_apps"
    const val PREF_BRAVE_GEOLOCATION = "brave_geolocation"
    const val PREF_BRAVE_CAMERA_MIC = "brave_camera_mic"
    const val PREF_BRAVE_DOM_STORAGE = "brave_dom_storage"
    const val PREF_BRAVE_PRIVATE_SEARCH_ENGINE = "brave_private_search_engine"
    const val PREF_BRAVE_PRIVATE_ONLY = "brave_private_only"
    const val PREF_BRAVE_BLOCK_SWITCH_APP = "brave_block_switch_app"
    const val PREF_BRAVE_BLOCK_WEBRTC = "brave_block_webrtc"
    const val PREF_BRAVE_CLEAR_ON_EXIT = "brave_clear_on_exit"
    const val PREF_BRAVE_SHOW_HOME_BTN = "brave_show_home_btn"
    const val PREF_BRAVE_FULL_URLS = "brave_full_urls"
    const val PREF_BRAVE_SHOW_NTP_STATS = "brave_show_ntp_stats"
    const val PREF_BRAVE_PROTECTED_DRM = "brave_protected_drm"
    const val PREF_BRAVE_MUTE_BY_DEFAULT = "brave_mute_by_default"
    const val PREF_BRAVE_PREFERRED_LANG = "brave_preferred_lang"
    val KEY_VIDEO_QUALITY = stringPreferencesKey(PREF_VIDEO_QUALITY)
    val KEY_AUDIO_ONLY = booleanPreferencesKey(PREF_AUDIO_ONLY)
    val KEY_AUDIO_FORMAT = stringPreferencesKey(PREF_AUDIO_FORMAT)
    val KEY_MIN_KB = intPreferencesKey(PREF_MIN_KB)
    val KEY_MIN_WIDTH = intPreferencesKey(PREF_MIN_WIDTH)
    val KEY_MIN_HEIGHT = intPreferencesKey(PREF_MIN_HEIGHT)
    val KEY_SHOW_SVG = booleanPreferencesKey(PREF_SHOW_SVG)
    val KEY_SUBFOLDER_MODE = stringPreferencesKey(PREF_SUBFOLDER_MODE)
    val KEY_FILENAME_TEMPLATE = stringPreferencesKey(PREF_FILENAME_TEMPLATE)
    val KEY_WIFI_ONLY = booleanPreferencesKey(PREF_WIFI_ONLY)
    val KEY_MAX_CONCURRENT = intPreferencesKey(PREF_MAX_CONCURRENT)
    val KEY_ENABLED_PROVIDERS = stringSetPreferencesKey("enabled_providers")
    val KEY_SEARCH_ENGINE = stringPreferencesKey(PREF_SEARCH_ENGINE)
    val KEY_BROWSER_JAVASCRIPT = booleanPreferencesKey(PREF_BROWSER_JAVASCRIPT)
    val KEY_BROWSER_JAVASCRIPT_DEFAULT_MIGRATED =
        booleanPreferencesKey("browser_javascript_default_migrated_v1")
    val KEY_BROWSER_AD_BLOCKING = booleanPreferencesKey(PREF_BROWSER_AD_BLOCKING)
    val KEY_BROWSER_LOAD_IMAGES = booleanPreferencesKey(PREF_BROWSER_LOAD_IMAGES)
    val KEY_BROWSER_THIRD_PARTY_COOKIES = booleanPreferencesKey(PREF_BROWSER_THIRD_PARTY_COOKIES)
    val KEY_BROWSER_SAVE_HISTORY = booleanPreferencesKey(PREF_BROWSER_SAVE_HISTORY)
    val KEY_BROWSER_DESKTOP_BY_DEFAULT = booleanPreferencesKey(PREF_BROWSER_DESKTOP_BY_DEFAULT)
    val KEY_BROWSER_TEXT_ZOOM = intPreferencesKey(PREF_BROWSER_TEXT_ZOOM)
    val KEY_BROWSER_SAFE_BROWSING = booleanPreferencesKey(PREF_BROWSER_SAFE_BROWSING)
    val KEY_BROWSER_BLOCK_POPUPS = booleanPreferencesKey(PREF_BROWSER_BLOCK_POPUPS)
    val KEY_BROWSER_BLOCK_MIXED_CONTENT = booleanPreferencesKey(PREF_BROWSER_BLOCK_MIXED_CONTENT)
    val KEY_BROWSER_ALLOW_AUTOPLAY = booleanPreferencesKey(PREF_BROWSER_ALLOW_AUTOPLAY)
    val KEY_BROWSER_PINCH_ZOOM = booleanPreferencesKey(PREF_BROWSER_PINCH_ZOOM)
    val KEY_BROWSER_HOMEPAGE_URL = stringPreferencesKey(PREF_BROWSER_HOMEPAGE_URL)
    val KEY_BROWSER_SHOW_SHORTCUTS = booleanPreferencesKey(PREF_BROWSER_SHOW_SHORTCUTS)
    val KEY_BROWSER_SHOW_RECENTLY_VISITED = booleanPreferencesKey(PREF_BROWSER_SHOW_RECENTLY_VISITED)
    val KEY_BROWSER_DARKEN_WEBSITES = booleanPreferencesKey(PREF_BROWSER_DARKEN_WEBSITES)
    val KEY_BRAVE_SHIELDS_MODE = stringPreferencesKey(PREF_BRAVE_SHIELDS_MODE)
    val KEY_BRAVE_HTTPS_UPGRADE = stringPreferencesKey(PREF_BRAVE_HTTPS_UPGRADE)
    val KEY_BRAVE_COOKIE_MODE = stringPreferencesKey(PREF_BRAVE_COOKIE_MODE)
    val KEY_BRAVE_FINGERPRINTING = stringPreferencesKey(PREF_BRAVE_FINGERPRINTING)
    val KEY_BRAVE_COSMETIC_FILTERING = booleanPreferencesKey(PREF_BRAVE_COSMETIC_FILTERING)
    val KEY_BRAVE_BLOCK_COOKIE_NOTICES = booleanPreferencesKey(PREF_BRAVE_BLOCK_COOKIE_NOTICES)
    val KEY_BRAVE_BLOCK_SOCIAL_TRACKERS = booleanPreferencesKey(PREF_BRAVE_BLOCK_SOCIAL_TRACKERS)
    val KEY_BRAVE_BLOCK_TRACKING_PARAMS = booleanPreferencesKey(PREF_BRAVE_BLOCK_TRACKING_PARAMS)
    val KEY_BRAVE_DE_AMP = booleanPreferencesKey(PREF_BRAVE_DE_AMP)
    val KEY_BRAVE_DO_NOT_TRACK = booleanPreferencesKey(PREF_BRAVE_DO_NOT_TRACK)
    val KEY_BRAVE_FORGET_ON_CLOSE = booleanPreferencesKey(PREF_BRAVE_FORGET_ON_CLOSE)
    val KEY_BRAVE_DISABLED_HOSTS = stringSetPreferencesKey(PREF_BRAVE_DISABLED_HOSTS)
    val KEY_BRAVE_FILTER_LISTS = stringSetPreferencesKey(PREF_BRAVE_FILTER_LISTS)
    val KEY_BRAVE_CUSTOM_FILTERS = stringPreferencesKey(PREF_BRAVE_CUSTOM_FILTERS)
    val KEY_BRAVE_SEARCH_SUGGESTIONS = booleanPreferencesKey(PREF_BRAVE_SEARCH_SUGGESTIONS)
    val KEY_BRAVE_CLOSE_TABS_ON_EXIT = booleanPreferencesKey(PREF_BRAVE_CLOSE_TABS_ON_EXIT)
    val KEY_BRAVE_ENABLE_TAB_GROUPS = booleanPreferencesKey(PREF_BRAVE_ENABLE_TAB_GROUPS)
    val KEY_BRAVE_BACKGROUND_PLAY = booleanPreferencesKey(PREF_BRAVE_BACKGROUND_PLAY)
    val KEY_BRAVE_BLOCK_YT_DISTRACTIONS = booleanPreferencesKey(PREF_BRAVE_BLOCK_YT_DISTRACTIONS)
    val KEY_BRAVE_BOTTOM_TOOLBAR = booleanPreferencesKey(PREF_BRAVE_BOTTOM_TOOLBAR)
    val KEY_BRAVE_SHOW_SHIELDS_ICON = booleanPreferencesKey(PREF_BRAVE_SHOW_SHIELDS_ICON)
    val KEY_BRAVE_SWIPE_TO_REFRESH = booleanPreferencesKey(PREF_BRAVE_SWIPE_TO_REFRESH)
    val KEY_BRAVE_FORCE_ZOOM = booleanPreferencesKey(PREF_BRAVE_FORCE_ZOOM)
    val KEY_BRAVE_READER_MODE = booleanPreferencesKey(PREF_BRAVE_READER_MODE)
    val KEY_BRAVE_BLOCK_EXTERNAL_APPS = booleanPreferencesKey(PREF_BRAVE_BLOCK_EXTERNAL_APPS)
    val KEY_BRAVE_GEOLOCATION = booleanPreferencesKey(PREF_BRAVE_GEOLOCATION)
    val KEY_BRAVE_CAMERA_MIC = booleanPreferencesKey(PREF_BRAVE_CAMERA_MIC)
    val KEY_BRAVE_DOM_STORAGE = booleanPreferencesKey(PREF_BRAVE_DOM_STORAGE)
    val KEY_BRAVE_PRIVATE_SEARCH_ENGINE = stringPreferencesKey(PREF_BRAVE_PRIVATE_SEARCH_ENGINE)
    val KEY_BRAVE_PRIVATE_ONLY = booleanPreferencesKey(PREF_BRAVE_PRIVATE_ONLY)
    val KEY_BRAVE_BLOCK_SWITCH_APP = booleanPreferencesKey(PREF_BRAVE_BLOCK_SWITCH_APP)
    val KEY_BRAVE_BLOCK_WEBRTC = booleanPreferencesKey(PREF_BRAVE_BLOCK_WEBRTC)
    val KEY_BRAVE_CLEAR_ON_EXIT = booleanPreferencesKey(PREF_BRAVE_CLEAR_ON_EXIT)
    val KEY_BRAVE_SHOW_HOME_BTN = booleanPreferencesKey(PREF_BRAVE_SHOW_HOME_BTN)
    val KEY_BRAVE_FULL_URLS = booleanPreferencesKey(PREF_BRAVE_FULL_URLS)
    val KEY_BRAVE_SHOW_NTP_STATS = booleanPreferencesKey(PREF_BRAVE_SHOW_NTP_STATS)
    val KEY_BRAVE_PROTECTED_DRM = booleanPreferencesKey(PREF_BRAVE_PROTECTED_DRM)
    val KEY_BRAVE_MUTE_BY_DEFAULT = booleanPreferencesKey(PREF_BRAVE_MUTE_BY_DEFAULT)
    val KEY_BRAVE_PREFERRED_LANG = stringPreferencesKey(PREF_BRAVE_PREFERRED_LANG)
}
