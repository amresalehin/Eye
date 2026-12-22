package com.amresalehin.emregallery.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStore
import com.amresalehin.emregallery.data.preferences.AiConfig
import com.amresalehin.emregallery.data.preferences.AiProviderProfile
import com.amresalehin.emregallery.data.preferences.AiFeatureSlot
import com.amresalehin.emregallery.data.preferences.AiPreferencesManager
import com.amresalehin.emregallery.data.preferences.DownloaderPreferencesManager
import com.amresalehin.emregallery.data.preferences.DownloaderSubfolderMode
import com.amresalehin.emregallery.data.preferences.DownloaderVideoQuality
import com.amresalehin.emregallery.data.preferences.MediaCollectionsPreferencesManager
import com.amresalehin.emregallery.data.preferences.OcrPreferencesManager
import com.amresalehin.emregallery.data.preferences.UiPreferencesManager
import com.amresalehin.emregallery.data.preferences.VaultPreferencesManager
import kotlinx.coroutines.flow.Flow

val Context.galleryDataStore: DataStore<Preferences> by preferencesDataStore(name = "emre_gallery")

/**
 * Unified facade providing access to domain-specific preference managers:
 * - [uiPrefs]: UI, theme, sorting, grouping, and onboarding preferences
 * - [vaultPrefs]: Security, locked folder PIN hash, and biometrics
 * - [ocrPrefs]: OCR models, languages, and engines
 * - [mediaPrefs]: Albums, tags, people, favorites, trash bin, archive, and search history
 * - [aiPrefs]: Custom API key AI configuration & Shots Studio-style smart organization
 */
class PreferencesRepository(context: Context) {

    private val uiPrefs = UiPreferencesManager(context)
    private val vaultPrefs = VaultPreferencesManager(context)
    private val ocrPrefs = OcrPreferencesManager(context)
    private val mediaPrefs = MediaCollectionsPreferencesManager(context)
    val downloaderPrefs = DownloaderPreferencesManager(context)
    val aiPrefs = AiPreferencesManager(context)

    // --- Onboarding & UI Navigation ---
    fun isWelcomeCompletedSync(): Boolean = uiPrefs.isWelcomeCompletedSync()
    val hasCompletedWelcome: Flow<Boolean> get() = uiPrefs.hasCompletedWelcome
    suspend fun setCompletedWelcome(completed: Boolean) = uiPrefs.setCompletedWelcome(completed)

    val homeScrollPosition: Flow<Pair<Int, Int>> get() = uiPrefs.homeScrollPosition
    suspend fun saveHomeScrollPosition(index: Int, offset: Int) = uiPrefs.saveHomeScrollPosition(index, offset)
    suspend fun clearHomeScrollPosition() = uiPrefs.clearHomeScrollPosition()

    val theme: Flow<String> get() = uiPrefs.theme
    suspend fun setTheme(value: String) = uiPrefs.setTheme(value)

    val visibleHiddenGalleryFolders: Flow<Set<String>> get() = uiPrefs.visibleHiddenGalleryFolders
    suspend fun setHiddenGalleryFolderVisible(path: String, visible: Boolean) =
        uiPrefs.setHiddenGalleryFolderVisible(path, visible)
    val hiddenGalleryFolders: Flow<Set<String>> get() = uiPrefs.hiddenGalleryFolders
    suspend fun setGalleryFolderVisible(path: String, visible: Boolean) =
        uiPrefs.setGalleryFolderVisible(path, visible)

    val sortOrder: Flow<String> get() = uiPrefs.sortOrder
    suspend fun setSortOrder(value: String) = uiPrefs.setSortOrder(value)
    val photoStacksEnabled: Flow<Boolean> get() = uiPrefs.photoStacksEnabled
    suspend fun setPhotoStacksEnabled(enabled: Boolean) = uiPrefs.setPhotoStacksEnabled(enabled)
    val unstackedStackIds: Flow<Set<String>> get() = uiPrefs.unstackedStackIds
    suspend fun unstackPhotoStack(stackId: String) = uiPrefs.unstackPhotoStack(stackId)
    val stackTopPicks: Flow<Map<String, String>> get() = uiPrefs.stackTopPicks
    suspend fun setPhotoStackTopPick(stackId: String, mediaUri: String) = uiPrefs.setPhotoStackTopPick(stackId, mediaUri)

    val groupBy: Flow<String> get() = uiPrefs.groupBy
    suspend fun setGroupBy(value: String) = uiPrefs.setGroupBy(value)

    val folderSortOrder: Flow<String> get() = uiPrefs.folderSortOrder
    suspend fun setFolderSortOrder(value: String) = uiPrefs.setFolderSortOrder(value)

    val gridColumns: Flow<Int> get() = uiPrefs.gridColumns
    suspend fun setGridColumns(value: Int) = uiPrefs.setGridColumns(value)

    val gridStyle: Flow<String> get() = uiPrefs.gridStyle
    suspend fun setGridStyle(value: String) = uiPrefs.setGridStyle(value)

    val deviceFoldersCatalogueSortOrder: Flow<String> get() = uiPrefs.deviceFoldersCatalogueSortOrder
    suspend fun setDeviceFoldersCatalogueSortOrder(value: String) = uiPrefs.setDeviceFoldersCatalogueSortOrder(value)
    val deviceFoldersCatalogueGroupBy: Flow<String> get() = uiPrefs.deviceFoldersCatalogueGroupBy
    suspend fun setDeviceFoldersCatalogueGroupBy(value: String) = uiPrefs.setDeviceFoldersCatalogueGroupBy(value)
    val albumCatalogueGroupBy: Flow<String> get() = uiPrefs.albumCatalogueGroupBy
    suspend fun setAlbumCatalogueGroupBy(value: String) = uiPrefs.setAlbumCatalogueGroupBy(value)
    val albumCatalogueSortOrder: Flow<String> get() = uiPrefs.albumCatalogueSortOrder
    suspend fun setAlbumCatalogueSortOrder(value: String) = uiPrefs.setAlbumCatalogueSortOrder(value)
    val albumCatalogueGridColumns: Flow<Int> get() = uiPrefs.albumCatalogueGridColumns
    suspend fun setAlbumCatalogueGridColumns(value: Int) = uiPrefs.setAlbumCatalogueGridColumns(value)
    val albumCatalogueGridStyle: Flow<String> get() = uiPrefs.albumCatalogueGridStyle
    suspend fun setAlbumCatalogueGridStyle(value: String) = uiPrefs.setAlbumCatalogueGridStyle(value)
    val albumCatalogueListView: Flow<Boolean> get() = uiPrefs.albumCatalogueListView
    suspend fun setAlbumCatalogueListView(value: Boolean) = uiPrefs.setAlbumCatalogueListView(value)
    val tagTreeGroupBy: Flow<String> get() = uiPrefs.tagTreeGroupBy
    suspend fun setTagTreeGroupBy(value: String) = uiPrefs.setTagTreeGroupBy(value)
    val tagTreeSortOrder: Flow<String> get() = uiPrefs.tagTreeSortOrder
    suspend fun setTagTreeSortOrder(value: String) = uiPrefs.setTagTreeSortOrder(value)
    val tagTreeGridColumns: Flow<Int> get() = uiPrefs.tagTreeGridColumns
    suspend fun setTagTreeGridColumns(value: Int) = uiPrefs.setTagTreeGridColumns(value)
    val tagTreeGridStyle: Flow<String> get() = uiPrefs.tagTreeGridStyle
    suspend fun setTagTreeGridStyle(value: String) = uiPrefs.setTagTreeGridStyle(value)
    val tagTreeListView: Flow<Boolean> get() = uiPrefs.tagTreeListView
    suspend fun setTagTreeListView(value: Boolean) = uiPrefs.setTagTreeListView(value)
    val deviceFoldersCatalogueGridColumns: Flow<Int> get() = uiPrefs.deviceFoldersCatalogueGridColumns
    suspend fun setDeviceFoldersCatalogueGridColumns(value: Int) = uiPrefs.setDeviceFoldersCatalogueGridColumns(value)
    val deviceFoldersCatalogueGridStyle: Flow<String> get() = uiPrefs.deviceFoldersCatalogueGridStyle
    suspend fun setDeviceFoldersCatalogueGridStyle(value: String) = uiPrefs.setDeviceFoldersCatalogueGridStyle(value)
    val deviceFoldersCatalogueListView: Flow<Boolean> get() = uiPrefs.deviceFoldersCatalogueListView
    suspend fun setDeviceFoldersCatalogueListView(value: Boolean) = uiPrefs.setDeviceFoldersCatalogueListView(value)

    // Search presentation settings are deliberately separate from Home settings.
    val searchSortOrder: Flow<String> get() = uiPrefs.searchSortOrder
    suspend fun setSearchSortOrder(value: String) = uiPrefs.setSearchSortOrder(value)

    val searchGroupBy: Flow<String> get() = uiPrefs.searchGroupBy
    suspend fun setSearchGroupBy(value: String) = uiPrefs.setSearchGroupBy(value)

    val searchGridColumns: Flow<Int> get() = uiPrefs.searchGridColumns
    suspend fun setSearchGridColumns(value: Int) = uiPrefs.setSearchGridColumns(value)

    val searchGridStyle: Flow<String> get() = uiPrefs.searchGridStyle
    suspend fun setSearchGridStyle(value: String) = uiPrefs.setSearchGridStyle(value)

    val searchListView: Flow<Boolean> get() = uiPrefs.searchListView
    suspend fun setSearchListView(value: Boolean) = uiPrefs.setSearchListView(value)

    val albumContentSortOrder: Flow<String> get() = uiPrefs.albumContentSortOrder
    suspend fun setAlbumContentSortOrder(value: String) = uiPrefs.setAlbumContentSortOrder(value)
    val albumContentGroupBy: Flow<String> get() = uiPrefs.albumContentGroupBy
    suspend fun setAlbumContentGroupBy(value: String) = uiPrefs.setAlbumContentGroupBy(value)
    val albumContentGridColumns: Flow<Int> get() = uiPrefs.albumContentGridColumns
    suspend fun setAlbumContentGridColumns(value: Int) = uiPrefs.setAlbumContentGridColumns(value)
    val albumContentGridStyle: Flow<String> get() = uiPrefs.albumContentGridStyle
    suspend fun setAlbumContentGridStyle(value: String) = uiPrefs.setAlbumContentGridStyle(value)
    val albumContentListView: Flow<Boolean> get() = uiPrefs.albumContentListView
    suspend fun setAlbumContentListView(value: Boolean) = uiPrefs.setAlbumContentListView(value)

    val folderContentSortOrder: Flow<String> get() = uiPrefs.folderContentSortOrder
    suspend fun setFolderContentSortOrder(value: String) = uiPrefs.setFolderContentSortOrder(value)
    val folderContentGroupBy: Flow<String> get() = uiPrefs.folderContentGroupBy
    suspend fun setFolderContentGroupBy(value: String) = uiPrefs.setFolderContentGroupBy(value)
    val folderContentGridColumns: Flow<Int> get() = uiPrefs.folderContentGridColumns
    suspend fun setFolderContentGridColumns(value: Int) = uiPrefs.setFolderContentGridColumns(value)
    val folderContentGridStyle: Flow<String> get() = uiPrefs.folderContentGridStyle
    suspend fun setFolderContentGridStyle(value: String) = uiPrefs.setFolderContentGridStyle(value)
    val folderContentListView: Flow<Boolean> get() = uiPrefs.folderContentListView
    suspend fun setFolderContentListView(value: Boolean) = uiPrefs.setFolderContentListView(value)

    val binSortOrder: Flow<String> get() = uiPrefs.binSortOrder
    suspend fun setBinSortOrder(value: String) = uiPrefs.setBinSortOrder(value)
    val binGroupBy: Flow<String> get() = uiPrefs.binGroupBy
    suspend fun setBinGroupBy(value: String) = uiPrefs.setBinGroupBy(value)
    val binGridColumns: Flow<Int> get() = uiPrefs.binGridColumns
    suspend fun setBinGridColumns(value: Int) = uiPrefs.setBinGridColumns(value)
    val binGridStyle: Flow<String> get() = uiPrefs.binGridStyle
    suspend fun setBinGridStyle(value: String) = uiPrefs.setBinGridStyle(value)
    val binListView: Flow<Boolean> get() = uiPrefs.binListView
    suspend fun setBinListView(value: Boolean) = uiPrefs.setBinListView(value)

    val favouritesSortOrder: Flow<String> get() = uiPrefs.favouritesSortOrder
    suspend fun setFavouritesSortOrder(value: String) = uiPrefs.setFavouritesSortOrder(value)
    val favouritesGroupBy: Flow<String> get() = uiPrefs.favouritesGroupBy
    suspend fun setFavouritesGroupBy(value: String) = uiPrefs.setFavouritesGroupBy(value)
    val favouritesGridColumns: Flow<Int> get() = uiPrefs.favouritesGridColumns
    suspend fun setFavouritesGridColumns(value: Int) = uiPrefs.setFavouritesGridColumns(value)
    val favouritesGridStyle: Flow<String> get() = uiPrefs.favouritesGridStyle
    suspend fun setFavouritesGridStyle(value: String) = uiPrefs.setFavouritesGridStyle(value)
    val favouritesListView: Flow<Boolean> get() = uiPrefs.favouritesListView
    suspend fun setFavouritesListView(value: Boolean) = uiPrefs.setFavouritesListView(value)

    val lockedFolderSortOrder: Flow<String> get() = uiPrefs.lockedFolderSortOrder
    suspend fun setLockedFolderSortOrder(value: String) = uiPrefs.setLockedFolderSortOrder(value)
    val lockedFolderGroupBy: Flow<String> get() = uiPrefs.lockedFolderGroupBy
    suspend fun setLockedFolderGroupBy(value: String) = uiPrefs.setLockedFolderGroupBy(value)
    val lockedFolderGridColumns: Flow<Int> get() = uiPrefs.lockedFolderGridColumns
    suspend fun setLockedFolderGridColumns(value: Int) = uiPrefs.setLockedFolderGridColumns(value)
    val lockedFolderGridStyle: Flow<String> get() = uiPrefs.lockedFolderGridStyle
    suspend fun setLockedFolderGridStyle(value: String) = uiPrefs.setLockedFolderGridStyle(value)
    val lockedFolderListView: Flow<Boolean> get() = uiPrefs.lockedFolderListView
    suspend fun setLockedFolderListView(value: Boolean) = uiPrefs.setLockedFolderListView(value)

    val archiveSortOrder: Flow<String> get() = uiPrefs.archiveSortOrder
    suspend fun setArchiveSortOrder(value: String) = uiPrefs.setArchiveSortOrder(value)
    val archiveGroupBy: Flow<String> get() = uiPrefs.archiveGroupBy
    suspend fun setArchiveGroupBy(value: String) = uiPrefs.setArchiveGroupBy(value)
    val archiveGridColumns: Flow<Int> get() = uiPrefs.archiveGridColumns
    suspend fun setArchiveGridColumns(value: Int) = uiPrefs.setArchiveGridColumns(value)
    val archiveGridStyle: Flow<String> get() = uiPrefs.archiveGridStyle
    suspend fun setArchiveGridStyle(value: String) = uiPrefs.setArchiveGridStyle(value)
    val archiveListView: Flow<Boolean> get() = uiPrefs.archiveListView
    suspend fun setArchiveListView(value: Boolean) = uiPrefs.setArchiveListView(value)

    // --- Vault & Security ---
    val lockedFolderPinHash: Flow<String?> get() = vaultPrefs.lockedFolderPinHash
    val lockedFolderBiometricEnabled: Flow<Boolean> get() = vaultPrefs.lockedFolderBiometricEnabled
    val lockedFolderLockoutUntilMillis: Flow<Long> get() = vaultPrefs.lockedFolderLockoutUntilMillis
    val needsLegacyPinMigration: Flow<Boolean> get() = vaultPrefs.needsLegacyPinMigration
    suspend fun setLockedFolderPin(pin: String) = vaultPrefs.setLockedFolderPin(pin)
    suspend fun verifyLockedFolderPin(pin: String): Boolean = vaultPrefs.verifyLockedFolderPin(pin)
    suspend fun getPinLockoutRemainingMillis(): Long = vaultPrefs.getPinLockoutRemainingMillis()
    suspend fun resetPinLockout() = vaultPrefs.resetPinLockout()
    suspend fun clearLockedFolderPin() = vaultPrefs.clearLockedFolderPin()
    suspend fun setLockedFolderBiometricEnabled(enabled: Boolean) = vaultPrefs.setLockedFolderBiometricEnabled(enabled)

    // --- OCR & Machine Learning ---
    val ocrLanguages: Flow<Set<String>> get() = ocrPrefs.ocrLanguages
    val mlKitLanguages: Flow<Set<String>> get() = ocrPrefs.mlKitLanguages
    val ppOcrScriptPacks: Flow<Set<String>> get() = ocrPrefs.ppOcrScriptPacks
    val ocrModel: Flow<String> get() = ocrPrefs.ocrModel
    val ocrEngine: Flow<String> get() = ocrPrefs.ocrEngine
    val ocrAutoIndexEnabled: Flow<Boolean> get() = ocrPrefs.ocrAutoIndexEnabled
    suspend fun setOcrLanguages(languages: Set<String>) = ocrPrefs.setOcrLanguages(languages)
    suspend fun setMlKitLanguages(languages: Set<String>) = ocrPrefs.setMlKitLanguages(languages)
    suspend fun setPpOcrScriptPacks(packs: Set<String>) = ocrPrefs.setPpOcrScriptPacks(packs)
    suspend fun setOcrModel(modelId: String) = ocrPrefs.setOcrModel(modelId)
    suspend fun setOcrEngine(engine: String) = ocrPrefs.setOcrEngine(engine)
    suspend fun setOcrAutoIndexEnabled(enabled: Boolean) = ocrPrefs.setOcrAutoIndexEnabled(enabled)

    // --- Media Collections & Metadata ---
    val favourites: Flow<Set<String>> get() = mediaPrefs.favourites
    val hidden: Flow<Set<String>> get() = mediaPrefs.hidden
    val bin: Flow<Set<String>> get() = mediaPrefs.bin
    val archive: Flow<Set<String>> get() = mediaPrefs.archive
    val recentSearches: Flow<List<String>> get() = mediaPrefs.recentSearches
    val customAlbums: Flow<List<CustomAlbum>> get() = mediaPrefs.customAlbums
    val customTagsMap: Flow<Map<String, Set<String>>> get() = mediaPrefs.customTagsMap
    val customPeopleMap: Flow<Map<String, Set<String>>> get() = mediaPrefs.customPeopleMap

    suspend fun saveCustomAlbums(albums: List<CustomAlbum>) = mediaPrefs.saveCustomAlbums(albums)
    suspend fun createCustomAlbum(name: String, parentPath: String = ""): CustomAlbum = mediaPrefs.createCustomAlbum(name, parentPath)
    suspend fun deleteCustomAlbum(albumId: String) = mediaPrefs.deleteCustomAlbum(albumId)
    suspend fun renameCustomAlbum(albumId: String, newName: String) = mediaPrefs.renameCustomAlbum(albumId, newName)
    suspend fun addMediaToCustomAlbum(albumId: String, uri: String) = mediaPrefs.addMediaToCustomAlbum(albumId, uri)
    suspend fun addMediaBatchToCustomAlbum(albumId: String, uris: Collection<String>) =
        mediaPrefs.addMediaBatchToCustomAlbum(albumId, uris)
    suspend fun removeMediaFromCustomAlbum(albumId: String, uri: String) = mediaPrefs.removeMediaFromCustomAlbum(albumId, uri)
    suspend fun removeMediaBatchFromCustomAlbum(albumId: String, uris: Collection<String>) =
        mediaPrefs.removeMediaBatchFromCustomAlbum(albumId, uris)

    val pinnedFolders: Flow<Set<String>> get() = mediaPrefs.pinnedFolders
    val pinnedAlbums: Flow<Set<String>> get() = mediaPrefs.pinnedAlbums
    suspend fun togglePinnedFolder(folderKey: String) = mediaPrefs.togglePinnedFolder(folderKey)
    suspend fun togglePinnedAlbum(albumId: String) = mediaPrefs.togglePinnedAlbum(albumId)

    suspend fun toggleFavourite(uri: String) = mediaPrefs.toggleFavourite(uri)
    suspend fun setHidden(uri: String, hiddenVal: Boolean) = mediaPrefs.setHidden(uri, hiddenVal)
    suspend fun setHiddenBatch(uris: Collection<String>, hiddenVal: Boolean) = mediaPrefs.setHiddenBatch(uris, hiddenVal)
    suspend fun setInBin(uri: String, inBin: Boolean) = mediaPrefs.setInBin(uri, inBin)
    suspend fun setInBinBatch(uris: Collection<String>, inBin: Boolean) = mediaPrefs.setInBinBatch(uris, inBin)
    suspend fun removePermanently(uris: Collection<String>) = mediaPrefs.removePermanently(uris)
    suspend fun setArchived(uri: String, archivedVal: Boolean) = mediaPrefs.setArchived(uri, archivedVal)
    suspend fun setArchivedBatch(uris: Collection<String>, archivedVal: Boolean) = mediaPrefs.setArchivedBatch(uris, archivedVal)

    suspend fun addRecentSearch(query: String) = mediaPrefs.addRecentSearch(query)
    suspend fun clearRecentSearches() = mediaPrefs.clearRecentSearches()
    suspend fun addTagForMedia(uri: String, tag: String) = mediaPrefs.addTagForMedia(uri, tag)
    suspend fun addTagsForMedia(uri: String, tags: Collection<String>) = mediaPrefs.addTagsForMedia(uri, tags)
    suspend fun addTagForMediaBatch(uris: Collection<String>, tag: String) = mediaPrefs.addTagForMediaBatch(uris, tag)
    suspend fun renameTagPath(oldPath: String, newPath: String) = mediaPrefs.renameTagPath(oldPath, newPath)
    suspend fun deleteTagPath(path: String, includeDescendants: Boolean = true) = mediaPrefs.deleteTagPath(path, includeDescendants)
    suspend fun ensureAlbumAndAddMedia(albumName: String, uri: String) = mediaPrefs.ensureAlbumAndAddMedia(albumName, uri)
    suspend fun ensureAlbumsAndAddMedia(albumNames: Collection<String>, uri: String) =
        mediaPrefs.ensureAlbumsAndAddMedia(albumNames, uri)
    suspend fun addPersonForMedia(uri: String, person: String) = mediaPrefs.addPersonForMedia(uri, person)

    // --- Unified Custom API AI ---
    val aiConfig: Flow<AiConfig> get() = aiPrefs.aiConfig
    val aiProviders: Flow<List<AiProviderProfile>> get() = aiPrefs.providers
    val aiFeatureAssignments: Flow<Map<AiFeatureSlot, String>> get() = aiPrefs.featureAssignments
    fun aiConfigFor(slot: AiFeatureSlot): Flow<AiConfig> = aiPrefs.configFor(slot)
    suspend fun setAiFeatureProvider(slot: AiFeatureSlot, providerId: String?) = aiPrefs.setFeatureProvider(slot, providerId)
    val activeAiProviderId: Flow<String> get() = aiPrefs.activeProviderId
    suspend fun addAiProvider(name: String): String = aiPrefs.addProvider(name)
    suspend fun selectAiProvider(id: String) = aiPrefs.selectProvider(id)
    suspend fun renameAiProvider(id: String, name: String) = aiPrefs.renameProvider(id, name)
    suspend fun deleteAiProvider(id: String) = aiPrefs.deleteProvider(id)
    suspend fun setAiEnabled(enabled: Boolean) = aiPrefs.setEnabled(enabled)
    suspend fun setAiBaseUrl(baseUrl: String) = aiPrefs.setBaseUrl(baseUrl)
    suspend fun setAiApiKey(apiKey: String) = aiPrefs.setApiKey(apiKey)
    suspend fun setAiModelId(modelId: String) = aiPrefs.setModelId(modelId)
    suspend fun saveAiEndpointConfig(baseUrl: String, apiKey: String, modelId: String) =
        aiPrefs.saveEndpointConfig(baseUrl, apiKey, modelId)
    suspend fun saveAiProviderConfig(
        providerId: String,
        name: String,
        baseUrl: String,
        apiKey: String,
        modelId: String,
        protocolOverride: String = "auto",
        customHeadersJson: String = ""
    ): String = aiPrefs.saveProviderConfig(
        providerId = providerId,
        name = name,
        baseUrl = baseUrl,
        apiKey = apiKey,
        modelId = modelId,
        protocolOverride = protocolOverride,
        customHeadersJson = customHeadersJson
    )
    suspend fun setAiAutoApplyTags(enabled: Boolean) = aiPrefs.setAutoApplyTags(enabled)
    suspend fun setAiAutoOrganizeCollections(enabled: Boolean) = aiPrefs.setAutoOrganizeCollections(enabled)
    suspend fun setAiCustomPromptInstructions(instructions: String) = aiPrefs.setCustomPromptInstructions(instructions)
    suspend fun setAiAnalysisPromptTemplate(template: String) = aiPrefs.setAnalysisPromptTemplate(template)
    suspend fun setAnalysisOutputRequirements(requirements: String) =
        aiPrefs.setAnalysisOutputRequirements(requirements)
    suspend fun setAiAnalysisOutputRequirements(requirements: String) =
        aiPrefs.setAnalysisOutputRequirements(requirements)
    suspend fun setAiAnalysisSystemPrompt(prompt: String) =
        aiPrefs.setAnalysisSystemPrompt(prompt)
    suspend fun setAiAnalysisFinalPromptOverride(prompt: String) =
        aiPrefs.setAnalysisFinalPromptOverride(prompt)
    suspend fun setAiStrictLocalOnly(strict: Boolean) = aiPrefs.setStrictLocalOnly(strict)
    suspend fun setAiBatchDelayMs(delayMs: Long) = aiPrefs.setBatchDelayMs(delayMs)
    suspend fun setAiMediaAnalysisPrivacy(
        includeMetadataContext: Boolean,
        includeFileName: Boolean,
        includeLocalPath: Boolean,
        includeDateTime: Boolean,
        includeLocation: Boolean,
        includePeople: Boolean
    ) = aiPrefs.setMediaAnalysisPrivacy(
        includeMetadataContext = includeMetadataContext,
        includeFileName = includeFileName,
        includeLocalPath = includeLocalPath,
        includeDateTime = includeDateTime,
        includeLocation = includeLocation,
        includePeople = includePeople
    )
    suspend fun setAiMediaAnalysisRequestParams(
        temperature: Float,
        maxTokens: Int,
        timeoutSec: Int,
        forceJsonMode: Boolean,
        imageMaxDimension: Int,
        imageJpegQuality: Int
    ) = aiPrefs.setMediaAnalysisRequestParams(
        temperature = temperature,
        maxTokens = maxTokens,
        timeoutSec = timeoutSec,
        forceJsonMode = forceJsonMode,
        imageMaxDimension = imageMaxDimension,
        imageJpegQuality = imageJpegQuality
    )

    // --- Media Downloader Customizability ---
    val videoQualityCap: Flow<DownloaderVideoQuality> get() = downloaderPrefs.videoQualityCap
    val audioOnlyMode: Flow<Boolean> get() = downloaderPrefs.audioOnlyMode
    val preferredAudioFormat: Flow<String> get() = downloaderPrefs.preferredAudioFormat
    val minKbFilter: Flow<Int> get() = downloaderPrefs.minKbFilter
    val minWidthFilter: Flow<Int> get() = downloaderPrefs.minWidthFilter
    val minHeightFilter: Flow<Int> get() = downloaderPrefs.minHeightFilter
    val showSvg: Flow<Boolean> get() = downloaderPrefs.showSvg
    val subfolderMode: Flow<DownloaderSubfolderMode> get() = downloaderPrefs.subfolderMode
    val filenameTemplate: Flow<String> get() = downloaderPrefs.filenameTemplate
    val wifiOnlyDownloads: Flow<Boolean> get() = downloaderPrefs.wifiOnlyDownloads
    val maxConcurrentDownloads: Flow<Int> get() = downloaderPrefs.maxConcurrentDownloads
    val enabledProviders: Flow<Set<String>> get() = downloaderPrefs.enabledProviders
    val searchEngine: Flow<BrowserSearchEngine> get() = downloaderPrefs.searchEngine

    suspend fun setVideoQualityCap(quality: DownloaderVideoQuality) = downloaderPrefs.setVideoQualityCap(quality)
    suspend fun setAudioOnlyMode(enabled: Boolean) = downloaderPrefs.setAudioOnlyMode(enabled)
    suspend fun setPreferredAudioFormat(format: String) = downloaderPrefs.setPreferredAudioFormat(format)
    suspend fun setMinKbFilter(minKb: Int) = downloaderPrefs.setMinKbFilter(minKb)
    suspend fun setMinWidthFilter(minWidth: Int) = downloaderPrefs.setMinWidthFilter(minWidth)
    suspend fun setMinHeightFilter(minHeight: Int) = downloaderPrefs.setMinHeightFilter(minHeight)
    suspend fun setShowSvg(show: Boolean) = downloaderPrefs.setShowSvg(show)
    suspend fun setSubfolderMode(mode: DownloaderSubfolderMode) = downloaderPrefs.setSubfolderMode(mode)
    suspend fun setFilenameTemplate(template: String) = downloaderPrefs.setFilenameTemplate(template)
    suspend fun setWifiOnlyDownloads(wifiOnly: Boolean) = downloaderPrefs.setWifiOnlyDownloads(wifiOnly)
    suspend fun setMaxConcurrentDownloads(maxConcurrent: Int) = downloaderPrefs.setMaxConcurrentDownloads(maxConcurrent)
    suspend fun setEnabledProviders(providers: Set<String>) = downloaderPrefs.setEnabledProviders(providers)
    suspend fun setSearchEngine(engine: BrowserSearchEngine) = downloaderPrefs.setSearchEngine(engine)

    companion object {
        @Volatile
        private var sharedInstance: PreferencesRepository? = null
        @Volatile
        private var sharedAppContext: Context? = null

        fun getInstance(context: Context): PreferencesRepository {
            val appCtx = context.applicationContext
            val existing = sharedInstance
            if (existing != null && sharedAppContext === appCtx) return existing
            return synchronized(this) {
                val current = sharedInstance
                if (current != null && sharedAppContext === appCtx) {
                    current
                } else {
                    PreferencesRepository(appCtx).also {
                        sharedInstance = it
                        sharedAppContext = appCtx
                    }
                }
            }
        }
    }
}
