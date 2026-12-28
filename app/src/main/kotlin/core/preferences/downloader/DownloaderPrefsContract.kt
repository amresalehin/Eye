package com.amresalehin.emregallery.core.preferences

import kotlinx.coroutines.flow.Flow
import com.amresalehin.emregallery.core.media.BrowserSearchEngine

/** Media downloader quality, filter, subfolder, concurrency, and browser search preferences contract. */
interface DownloaderPreferencesContract {
    val videoQualityCap: Flow<DownloaderVideoQuality>
    val audioOnlyMode: Flow<Boolean>
    val preferredAudioFormat: Flow<String>
    val minKbFilter: Flow<Int>
    val minWidthFilter: Flow<Int>
    val minHeightFilter: Flow<Int>
    val showSvg: Flow<Boolean>
    val subfolderMode: Flow<DownloaderSubfolderMode>
    val filenameTemplate: Flow<String>
    val wifiOnlyDownloads: Flow<Boolean>
    val maxConcurrentDownloads: Flow<Int>
    val enabledProviders: Flow<Set<String>>
    val searchEngine: Flow<BrowserSearchEngine>
    suspend fun setVideoQualityCap(quality: DownloaderVideoQuality)
    suspend fun setAudioOnlyMode(enabled: Boolean)
    suspend fun setPreferredAudioFormat(format: String)
    suspend fun setMinKbFilter(minKb: Int)
    suspend fun setMinWidthFilter(minWidth: Int)
    suspend fun setMinHeightFilter(minHeight: Int)
    suspend fun setShowSvg(show: Boolean)
    suspend fun setSubfolderMode(mode: DownloaderSubfolderMode)
    suspend fun setFilenameTemplate(template: String)
    suspend fun setWifiOnlyDownloads(wifiOnly: Boolean)
    suspend fun setMaxConcurrentDownloads(maxConcurrent: Int)
    suspend fun setEnabledProviders(providers: Set<String>)
    suspend fun setSearchEngine(engine: BrowserSearchEngine)
}

internal class DownloaderPreferencesAdapter(
    private val downloaderPrefs: DownloaderPreferencesManager
) : DownloaderPreferencesContract {
    override val videoQualityCap: Flow<DownloaderVideoQuality> get() = downloaderPrefs.videoQualityCap
    override val audioOnlyMode: Flow<Boolean> get() = downloaderPrefs.audioOnlyMode
    override val preferredAudioFormat: Flow<String> get() = downloaderPrefs.preferredAudioFormat
    override val minKbFilter: Flow<Int> get() = downloaderPrefs.minKbFilter
    override val minWidthFilter: Flow<Int> get() = downloaderPrefs.minWidthFilter
    override val minHeightFilter: Flow<Int> get() = downloaderPrefs.minHeightFilter
    override val showSvg: Flow<Boolean> get() = downloaderPrefs.showSvg
    override val subfolderMode: Flow<DownloaderSubfolderMode> get() = downloaderPrefs.subfolderMode
    override val filenameTemplate: Flow<String> get() = downloaderPrefs.filenameTemplate
    override val wifiOnlyDownloads: Flow<Boolean> get() = downloaderPrefs.wifiOnlyDownloads
    override val maxConcurrentDownloads: Flow<Int> get() = downloaderPrefs.maxConcurrentDownloads
    override val enabledProviders: Flow<Set<String>> get() = downloaderPrefs.enabledProviders
    override val searchEngine: Flow<BrowserSearchEngine> get() = downloaderPrefs.searchEngine
    override suspend fun setVideoQualityCap(quality: DownloaderVideoQuality) = downloaderPrefs.setVideoQualityCap(quality)
    override suspend fun setAudioOnlyMode(enabled: Boolean) = downloaderPrefs.setAudioOnlyMode(enabled)
    override suspend fun setPreferredAudioFormat(format: String) = downloaderPrefs.setPreferredAudioFormat(format)
    override suspend fun setMinKbFilter(minKb: Int) = downloaderPrefs.setMinKbFilter(minKb)
    override suspend fun setMinWidthFilter(minWidth: Int) = downloaderPrefs.setMinWidthFilter(minWidth)
    override suspend fun setMinHeightFilter(minHeight: Int) = downloaderPrefs.setMinHeightFilter(minHeight)
    override suspend fun setShowSvg(show: Boolean) = downloaderPrefs.setShowSvg(show)
    override suspend fun setSubfolderMode(mode: DownloaderSubfolderMode) = downloaderPrefs.setSubfolderMode(mode)
    override suspend fun setFilenameTemplate(template: String) = downloaderPrefs.setFilenameTemplate(template)
    override suspend fun setWifiOnlyDownloads(wifiOnly: Boolean) = downloaderPrefs.setWifiOnlyDownloads(wifiOnly)
    override suspend fun setMaxConcurrentDownloads(maxConcurrent: Int) = downloaderPrefs.setMaxConcurrentDownloads(maxConcurrent)
    override suspend fun setEnabledProviders(providers: Set<String>) = downloaderPrefs.setEnabledProviders(providers)
    override suspend fun setSearchEngine(engine: BrowserSearchEngine) = downloaderPrefs.setSearchEngine(engine)
}
