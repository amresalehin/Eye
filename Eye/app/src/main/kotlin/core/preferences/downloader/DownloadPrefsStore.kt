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
 * Reactive DataStore flows and dual-write mutators for Media Downloader settings
 * (quality, audio mode, filters, subfolders, concurrency, providers, and results snapshot).
 */
internal class MediaDownloaderPreferencesStore(
    private val appContext: Context,
    private val syncPrefs: SharedPreferences
) {

    val videoQualityCap: Flow<DownloaderVideoQuality> = appContext.galleryDataStore.data.map { prefs ->
        DownloaderVideoQuality.fromId(prefs[DownloaderPreferencesKeys.KEY_VIDEO_QUALITY] ?: syncPrefs.getString(DownloaderPreferencesKeys.PREF_VIDEO_QUALITY, "BEST"))
    }.distinctUntilChanged()

    val audioOnlyMode: Flow<Boolean> = appContext.galleryDataStore.data.map { prefs ->
        prefs[DownloaderPreferencesKeys.KEY_AUDIO_ONLY] ?: syncPrefs.getBoolean(DownloaderPreferencesKeys.PREF_AUDIO_ONLY, false)
    }.distinctUntilChanged()

    val preferredAudioFormat: Flow<String> = appContext.galleryDataStore.data.map { prefs ->
        prefs[DownloaderPreferencesKeys.KEY_AUDIO_FORMAT] ?: syncPrefs.getString(DownloaderPreferencesKeys.PREF_AUDIO_FORMAT, "M4A") ?: "M4A"
    }.distinctUntilChanged()

    val minKbFilter: Flow<Int> = appContext.galleryDataStore.data.map { prefs ->
        (prefs[DownloaderPreferencesKeys.KEY_MIN_KB] ?: syncPrefs.getInt(DownloaderPreferencesKeys.PREF_MIN_KB, 1)).coerceAtLeast(0)
    }.distinctUntilChanged()

    val minWidthFilter: Flow<Int> = appContext.galleryDataStore.data.map { prefs ->
        (prefs[DownloaderPreferencesKeys.KEY_MIN_WIDTH] ?: syncPrefs.getInt(DownloaderPreferencesKeys.PREF_MIN_WIDTH, 0)).coerceAtLeast(0)
    }.distinctUntilChanged()

    val minHeightFilter: Flow<Int> = appContext.galleryDataStore.data.map { prefs ->
        (prefs[DownloaderPreferencesKeys.KEY_MIN_HEIGHT] ?: syncPrefs.getInt(DownloaderPreferencesKeys.PREF_MIN_HEIGHT, 0)).coerceAtLeast(0)
    }.distinctUntilChanged()

    val showSvg: Flow<Boolean> = appContext.galleryDataStore.data.map { prefs ->
        prefs[DownloaderPreferencesKeys.KEY_SHOW_SVG] ?: syncPrefs.getBoolean(DownloaderPreferencesKeys.PREF_SHOW_SVG, false)
    }.distinctUntilChanged()

    val subfolderMode: Flow<DownloaderSubfolderMode> = appContext.galleryDataStore.data.map { prefs ->
        DownloaderSubfolderMode.fromId(prefs[DownloaderPreferencesKeys.KEY_SUBFOLDER_MODE] ?: syncPrefs.getString(DownloaderPreferencesKeys.PREF_SUBFOLDER_MODE, "FLAT"))
    }.distinctUntilChanged()

    val filenameTemplate: Flow<String> = appContext.galleryDataStore.data.map { prefs ->
        prefs[DownloaderPreferencesKeys.KEY_FILENAME_TEMPLATE] ?: syncPrefs.getString(DownloaderPreferencesKeys.PREF_FILENAME_TEMPLATE, DownloaderPreferencesKeys.DEFAULT_FILENAME_TEMPLATE) ?: DownloaderPreferencesKeys.DEFAULT_FILENAME_TEMPLATE
    }.distinctUntilChanged()

    val wifiOnlyDownloads: Flow<Boolean> = appContext.galleryDataStore.data.map { prefs ->
        prefs[DownloaderPreferencesKeys.KEY_WIFI_ONLY] ?: syncPrefs.getBoolean(DownloaderPreferencesKeys.PREF_WIFI_ONLY, false)
    }.distinctUntilChanged()

    val maxConcurrentDownloads: Flow<Int> = appContext.galleryDataStore.data.map { prefs ->
        (prefs[DownloaderPreferencesKeys.KEY_MAX_CONCURRENT] ?: syncPrefs.getInt(DownloaderPreferencesKeys.PREF_MAX_CONCURRENT, 3)).coerceIn(1, 6)
    }.distinctUntilChanged()

    val enabledProviders: Flow<Set<String>> = appContext.galleryDataStore.data.map { prefs ->
        prefs[DownloaderPreferencesKeys.KEY_ENABLED_PROVIDERS] ?: DownloaderPreferencesKeys.DEFAULT_PROVIDERS
    }.distinctUntilChanged()

    val searchEngine: Flow<BrowserSearchEngine> = appContext.galleryDataStore.data.map { prefs ->
        val raw = prefs[DownloaderPreferencesKeys.KEY_SEARCH_ENGINE] ?: syncPrefs.getString(DownloaderPreferencesKeys.PREF_SEARCH_ENGINE, BrowserSearchEngine.DUCKDUCKGO.name)
        BrowserSearchEngine.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: BrowserSearchEngine.DUCKDUCKGO
    }.distinctUntilChanged()

    /** Single-collector combined snapshot replacing 7 independent DataStore flows in DownloaderResultsPage. */
    val resultsSettings: Flow<DownloaderResultsSettingsSnapshot> = appContext.galleryDataStore.data.map { prefs ->
        val rawEngine = prefs[DownloaderPreferencesKeys.KEY_SEARCH_ENGINE] ?: syncPrefs.getString(DownloaderPreferencesKeys.PREF_SEARCH_ENGINE, BrowserSearchEngine.DUCKDUCKGO.name)
        val engine = BrowserSearchEngine.entries.firstOrNull { it.name.equals(rawEngine, ignoreCase = true) }
            ?: BrowserSearchEngine.DUCKDUCKGO
        DownloaderResultsSettingsSnapshot(
            minKbFilter = (prefs[DownloaderPreferencesKeys.KEY_MIN_KB] ?: syncPrefs.getInt(DownloaderPreferencesKeys.PREF_MIN_KB, 1)).coerceAtLeast(0),
            minWidthFilter = (prefs[DownloaderPreferencesKeys.KEY_MIN_WIDTH] ?: syncPrefs.getInt(DownloaderPreferencesKeys.PREF_MIN_WIDTH, 0)).coerceAtLeast(0),
            minHeightFilter = (prefs[DownloaderPreferencesKeys.KEY_MIN_HEIGHT] ?: syncPrefs.getInt(DownloaderPreferencesKeys.PREF_MIN_HEIGHT, 0)).coerceAtLeast(0),
            showSvg = prefs[DownloaderPreferencesKeys.KEY_SHOW_SVG] ?: syncPrefs.getBoolean(DownloaderPreferencesKeys.PREF_SHOW_SVG, false),
            videoQualityCap = DownloaderVideoQuality.fromId(prefs[DownloaderPreferencesKeys.KEY_VIDEO_QUALITY] ?: syncPrefs.getString(DownloaderPreferencesKeys.PREF_VIDEO_QUALITY, "BEST")),
            audioOnlyMode = prefs[DownloaderPreferencesKeys.KEY_AUDIO_ONLY] ?: syncPrefs.getBoolean(DownloaderPreferencesKeys.PREF_AUDIO_ONLY, false),
            searchEngine = engine
        )
    }.distinctUntilChanged()

    suspend fun setVideoQualityCap(quality: DownloaderVideoQuality) {
        syncPrefs.edit().putString(DownloaderPreferencesKeys.PREF_VIDEO_QUALITY, quality.id).apply()
        appContext.galleryDataStore.edit { it[DownloaderPreferencesKeys.KEY_VIDEO_QUALITY] = quality.id }
    }

    suspend fun setAudioOnlyMode(enabled: Boolean) {
        syncPrefs.edit().putBoolean(DownloaderPreferencesKeys.PREF_AUDIO_ONLY, enabled).apply()
        appContext.galleryDataStore.edit { it[DownloaderPreferencesKeys.KEY_AUDIO_ONLY] = enabled }
    }

    suspend fun setPreferredAudioFormat(format: String) {
        val clean = format.trim().uppercase(Locale.ROOT).takeIf { it in setOf("M4A", "MP3", "OPUS") } ?: "M4A"
        syncPrefs.edit().putString(DownloaderPreferencesKeys.PREF_AUDIO_FORMAT, clean).apply()
        appContext.galleryDataStore.edit { it[DownloaderPreferencesKeys.KEY_AUDIO_FORMAT] = clean }
    }

    suspend fun setMinKbFilter(minKb: Int) {
        val clamped = minKb.coerceIn(0, 50_000)
        syncPrefs.edit().putInt(DownloaderPreferencesKeys.PREF_MIN_KB, clamped).apply()
        appContext.galleryDataStore.edit { it[DownloaderPreferencesKeys.KEY_MIN_KB] = clamped }
    }

    suspend fun setMinWidthFilter(minWidth: Int) {
        val clamped = minWidth.coerceIn(0, 3840)
        syncPrefs.edit().putInt(DownloaderPreferencesKeys.PREF_MIN_WIDTH, clamped).apply()
        appContext.galleryDataStore.edit { it[DownloaderPreferencesKeys.KEY_MIN_WIDTH] = clamped }
    }

    suspend fun setMinHeightFilter(minHeight: Int) {
        val clamped = minHeight.coerceIn(0, 2160)
        syncPrefs.edit().putInt(DownloaderPreferencesKeys.PREF_MIN_HEIGHT, clamped).apply()
        appContext.galleryDataStore.edit { it[DownloaderPreferencesKeys.KEY_MIN_HEIGHT] = clamped }
    }

    suspend fun setShowSvg(show: Boolean) {
        syncPrefs.edit().putBoolean(DownloaderPreferencesKeys.PREF_SHOW_SVG, show).apply()
        appContext.galleryDataStore.edit { it[DownloaderPreferencesKeys.KEY_SHOW_SVG] = show }
    }

    suspend fun setSubfolderMode(mode: DownloaderSubfolderMode) {
        syncPrefs.edit().putString(DownloaderPreferencesKeys.PREF_SUBFOLDER_MODE, mode.id).apply()
        appContext.galleryDataStore.edit { it[DownloaderPreferencesKeys.KEY_SUBFOLDER_MODE] = mode.id }
    }

    suspend fun setFilenameTemplate(template: String) {
        val clean = template.trim().ifBlank { DownloaderPreferencesKeys.DEFAULT_FILENAME_TEMPLATE }
        syncPrefs.edit().putString(DownloaderPreferencesKeys.PREF_FILENAME_TEMPLATE, clean).apply()
        appContext.galleryDataStore.edit { it[DownloaderPreferencesKeys.KEY_FILENAME_TEMPLATE] = clean }
    }

    suspend fun setWifiOnlyDownloads(wifiOnly: Boolean) {
        syncPrefs.edit().putBoolean(DownloaderPreferencesKeys.PREF_WIFI_ONLY, wifiOnly).apply()
        appContext.galleryDataStore.edit { it[DownloaderPreferencesKeys.KEY_WIFI_ONLY] = wifiOnly }
    }

    suspend fun setMaxConcurrentDownloads(maxConcurrent: Int) {
        val clamped = maxConcurrent.coerceIn(1, 16)
        syncPrefs.edit().putInt(DownloaderPreferencesKeys.PREF_MAX_CONCURRENT, clamped).apply()
        appContext.galleryDataStore.edit { it[DownloaderPreferencesKeys.KEY_MAX_CONCURRENT] = clamped }
    }

    suspend fun setEnabledProviders(providers: Set<String>) {
        val safe = providers.ifEmpty { setOf("static") }
        appContext.galleryDataStore.edit { it[DownloaderPreferencesKeys.KEY_ENABLED_PROVIDERS] = safe }
    }

    suspend fun setSearchEngine(engine: BrowserSearchEngine) {
        syncPrefs.edit().putString(DownloaderPreferencesKeys.PREF_SEARCH_ENGINE, engine.name).apply()
        appContext.galleryDataStore.edit { it[DownloaderPreferencesKeys.KEY_SEARCH_ENGINE] = engine.name }
    }
}
