package com.amresalehin.emregallery.gallery.home

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.amresalehin.emregallery.core.catalog.DeviceFolderCollectionLoader
import com.amresalehin.emregallery.core.catalog.EmreMediaLoader
import com.amresalehin.emregallery.core.catalog.MediaLibraryState
import com.amresalehin.emregallery.core.catalog.MediaRepository
import com.amresalehin.emregallery.core.preferences.EmrePreferencesCoordinator
import com.amresalehin.emregallery.core.preferences.EmrePreferencesStateHolder
import com.amresalehin.emregallery.core.preferences.PreferencesRepository
import com.amresalehin.emregallery.gallery.locked.LockedVaultManager
import com.amresalehin.emregallery.navigation.Destination
import com.amresalehin.emregallery.navigation.EmreNavigationController
import com.amresalehin.emregallery.navigation.EmreNavigationState
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Top-level ViewModel for EmreGallery, wiring media loading/pagination, navigation state,
 * preferences, hidden-folder scanning, and derived visible media coordinators.
 */
class EmreViewModel(application: Application) : AndroidViewModel(application) {
    private val appContext: Context get() = getApplication<Application>().applicationContext

    val prefs = PreferencesRepository.getInstance(appContext)
    val mediaRepository = MediaRepository(appContext.contentResolver, appContext)
    val lockedVaultManager = LockedVaultManager(appContext)
    val navigation = EmreNavigationController()

    private val mediaLoader = EmreMediaLoader(
        appContext = appContext,
        lockedVaultManager = lockedVaultManager,
        scope = viewModelScope
    )
    private val folderLoader = DeviceFolderCollectionLoader(viewModelScope)
    private val prefsCoordinator = EmrePreferencesCoordinator(
        prefs = prefs,
        scope = viewModelScope,
        onSetAlbumCatalogListView = { navigation.setAlbumCatalogListView(it) }
    )

    val mediaState: StateFlow<MediaLibraryState> = mediaLoader.state
    val prefsSlices = EmrePreferencesStateHolder(prefs, viewModelScope)
    val navigationState: StateFlow<EmreNavigationState> = navigation.state

    private val hiddenFolderStore = EmreHiddenFolderStore(
        appContext = appContext,
        scope = viewModelScope
    )
    private val visibleMediaCoordinator = EmreVisibleMediaCoordinator(
        appContext = appContext,
        scope = viewModelScope,
        mediaState = mediaState,
        prefsSlices = prefsSlices,
        navigation = navigation,
        folderLoader = folderLoader,
        hiddenFolderStore = hiddenFolderStore
    )
    private val autoLoadCoordinator = EmreCatalogAutoLoadCoordinator(
        scope = viewModelScope,
        mediaLoader = mediaLoader,
        mediaState = mediaState,
        navigationState = navigationState,
        prefsSlices = prefsSlices
    )
    private val metadataActions = EmreMetadataActionCoordinator(
        application = application,
        appContext = appContext,
        prefs = prefs,
        prefsSlices = prefsSlices,
        prefsCoordinator = prefsCoordinator,
        scope = viewModelScope,
        onRefreshMedia = { refreshMedia() }
    )

    val visibleMediaState: StateFlow<VisibleMediaUiState> = visibleMediaCoordinator.state

    val lockedFolderLockoutUntilMillis = prefs.lockedFolderLockoutUntilMillis
    val needsLegacyPinMigration = prefs.needsLegacyPinMigration

    init {
        mediaLoader.startInitialLoad()
        autoLoadCoordinator.startObserving()
        visibleMediaCoordinator.startObserving()
    }

    // --- Media Loading Actions ---
    fun refreshMedia(userInitiated: Boolean = false) = mediaLoader.refreshMedia(userInitiated)

    fun refreshVaultItems() {
        viewModelScope.launch { mediaLoader.refreshVaultItems() }
    }

    fun loadMoreMedia() = mediaLoader.loadMoreMedia(navigation.current.destination)

    fun loadAllMedia() = mediaLoader.loadAllMedia(navigation.current.destination)

    fun resetAutoLoadRetryForCurrentDestination() =
        mediaLoader.clearAutoLoadBlockFor(navigation.current.destination)

    // --- Collection & Folder Navigation ---
    fun openCollection(filter: String, returnDestination: Destination) =
        visibleMediaCoordinator.openCollection(filter, returnDestination)

    fun openTagCollection(
        tagPath: String,
        precomputedUris: Set<String>? = null,
        returnDestination: Destination = Destination.TAG_TREE
    ) = visibleMediaCoordinator.openTagCollection(tagPath, precomputedUris, returnDestination)

    fun openDeviceFolder(folderPath: String, returnDestination: Destination) =
        visibleMediaCoordinator.openDeviceFolder(folderPath, returnDestination)

    fun performBackNavigation() = visibleMediaCoordinator.performBackNavigation()

    // --- Preference & Metadata Mutations ---
    fun setHiddenGalleryFolderVisible(path: String, visible: Boolean) =
        metadataActions.setHiddenGalleryFolderVisible(path, visible)

    fun setGalleryFolderVisible(path: String, visible: Boolean) =
        metadataActions.setGalleryFolderVisible(path, visible)

    fun completeWelcome() = metadataActions.completeWelcome()

    fun setTheme(theme: String) = metadataActions.setTheme(theme)

    fun deleteCustomAlbum(albumId: String) = metadataActions.deleteCustomAlbum(albumId)

    fun renameCustomAlbum(albumId: String, newName: String) =
        metadataActions.renameCustomAlbum(albumId, newName)

    fun removeMediaBatchFromCustomAlbum(albumId: String, uris: Collection<String>) =
        metadataActions.removeMediaBatchFromCustomAlbum(albumId, uris)

    fun toggleFavourite(uri: String) = metadataActions.toggleFavourite(uri)

    fun setArchived(uri: String, archived: Boolean) = metadataActions.setArchived(uri, archived)

    fun addTagForMedia(uri: String, tag: String) = metadataActions.addTagForMedia(uri, tag)

    fun addTagsForMedia(uri: String, tags: Collection<String>) =
        metadataActions.addTagsForMedia(uri, tags)

    fun addTagForMediaBatch(uris: Collection<String>, tag: String) =
        metadataActions.addTagForMediaBatch(uris, tag)

    fun renameTagPath(oldPath: String, newPath: String, includeAiTags: Boolean = true) =
        metadataActions.renameTagPath(oldPath, newPath, includeAiTags)

    fun deleteTagPath(path: String, includeDescendants: Boolean = true, includeAiTags: Boolean = true) =
        metadataActions.deleteTagPath(path, includeDescendants, includeAiTags)

    fun addPersonForMedia(uri: String, person: String) =
        metadataActions.addPersonForMedia(uri, person)

    fun addRecentSearch(query: String) = metadataActions.addRecentSearch(query)

    fun clearRecentSearches() = metadataActions.clearRecentSearches()

    fun setLockedFolderPin(pin: String) = metadataActions.setLockedFolderPin(pin)

    suspend fun verifyLockedFolderPin(pin: String): Boolean =
        metadataActions.verifyLockedFolderPin(pin)

    suspend fun getPinLockoutRemainingMillis(): Long =
        metadataActions.getPinLockoutRemainingMillis()

    fun resetPinLockout() = metadataActions.resetPinLockout()

    fun setOcrModel(model: String) = metadataActions.setOcrModel(model)

    fun setOcrEngine(engine: String) = metadataActions.setOcrEngine(engine)

    fun toggleOcrLanguage(code: String) = metadataActions.toggleOcrLanguage(code)

    fun toggleMlKitLanguage(code: String) = metadataActions.toggleMlKitLanguage(code)

    fun togglePpOcrScriptPack(code: String) = metadataActions.togglePpOcrScriptPack(code)

    fun setOcrAutoIndexEnabled(enabled: Boolean) = metadataActions.setOcrAutoIndexEnabled(enabled)

    // --- Collection & Search Presentation Preferences ---
    fun setCollectionListView(collectionMediaType: String?, enabled: Boolean) =
        prefsCoordinator.setCollectionListView(collectionMediaType, enabled)

    fun setCollectionSortOrder(collectionMediaType: String?, value: String) =
        prefsCoordinator.setCollectionSortOrder(collectionMediaType, value)

    fun setFolderSortOrder(value: String) = metadataActions.setFolderSortOrder(value)

    fun setCollectionGroupBy(collectionMediaType: String?, value: String) =
        prefsCoordinator.setCollectionGroupBy(collectionMediaType, value)

    fun setCollectionGridColumns(collectionMediaType: String?, value: Int) =
        prefsCoordinator.setCollectionGridColumns(collectionMediaType, value)

    fun setCollectionGridStyle(collectionMediaType: String?, value: String) =
        prefsCoordinator.setCollectionGridStyle(collectionMediaType, value)

    fun setSearchSortOrder(value: String) = metadataActions.setSearchSortOrder(value)

    fun setSearchGroupBy(value: String) = metadataActions.setSearchGroupBy(value)

    fun setSearchGridColumns(value: Int) = metadataActions.setSearchGridColumns(value)

    fun setSearchGridStyle(value: String) = metadataActions.setSearchGridStyle(value)

    fun setSearchListView(value: Boolean) = metadataActions.setSearchListView(value)

    fun updateViewOptionsSortOrder(dest: Destination, value: String) =
        prefsCoordinator.updateViewOptionsSortOrder(dest, value)

    fun updateViewOptionsGroupBy(dest: Destination, value: String) =
        prefsCoordinator.updateViewOptionsGroupBy(dest, value)

    fun updateViewOptionsFolderSortOrder(dest: Destination, value: String) =
        prefsCoordinator.updateViewOptionsFolderSortOrder(dest, value)

    fun updateViewOptionsGridColumns(dest: Destination, value: Int) =
        prefsCoordinator.updateViewOptionsGridColumns(dest, value)

    fun updateViewOptionsGridStyle(dest: Destination, value: String) =
        prefsCoordinator.updateViewOptionsGridStyle(dest, value)

    fun updateViewOptionsListView(dest: Destination, value: Boolean) =
        prefsCoordinator.updateViewOptionsListView(dest, value)
}
