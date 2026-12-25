package com.amresalehin.emregallery.gallery.home

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.amresalehin.emregallery.intelligence.ask.AiMetadataStore
import com.amresalehin.emregallery.core.catalog.CustomAlbum
import com.amresalehin.emregallery.core.catalog.MetadataNameNormalizer
import com.amresalehin.emregallery.core.catalog.HiddenMediaScanner
import com.amresalehin.emregallery.core.storage.LockedVaultManager
import com.amresalehin.emregallery.core.catalog.MediaItem
import com.amresalehin.emregallery.core.catalog.MediaRepository
import com.amresalehin.emregallery.core.preferences.PreferencesRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.amresalehin.emregallery.core.catalog.DeviceFolderCollectionLoader
import com.amresalehin.emregallery.core.catalog.GalleryMediaFilter
import com.amresalehin.emregallery.core.catalog.GalleryMediaLoader
import com.amresalehin.emregallery.core.catalog.MediaLibraryState
import com.amresalehin.emregallery.core.catalog.PreparedFolderCollection
import com.amresalehin.emregallery.core.media.hasMediaLocationPermission
import com.amresalehin.emregallery.core.preferences.GalleryPreferencesCoordinator
import com.amresalehin.emregallery.core.preferences.GalleryPreferencesStateHolder
import com.amresalehin.emregallery.gallery.albums.normalizeDeviceFolderPath
import com.amresalehin.emregallery.gallery.map.PhotoMapBackgroundIndexer
import com.amresalehin.emregallery.navigation.Destination
import com.amresalehin.emregallery.navigation.GalleryNavigationController
import com.amresalehin.emregallery.navigation.GalleryNavigationState

data class VisibleMediaUiState(
    val homeVisibleMedia: List<MediaItem> = emptyList(),
    val homeVisibleMediaReady: Boolean = false,
    val visibleMediaForCurrentFilter: List<MediaItem> = emptyList(),
    val visibleMediaLoading: Boolean = false,
    val folderCollectionLoading: Boolean = false,
    val peopleMedia: List<MediaItem> = emptyList(),
    val peopleMediaReady: Boolean = false
)

private data class VisibleFilterInputs(
    val media: List<MediaItem>,
    val hidden: Set<String>,
    val inBin: Set<String>,
    val archive: Set<String>,
    val hiddenFolders: Set<String>,
    val favourites: Set<String>,
    val albumFilter: String?,
    val albumFilterReturnDestination: Destination,
    val customAlbums: List<CustomAlbum>,
    val isDeviceFolderCollection: Boolean,
    val hiddenFolderMediaReady: Boolean = true,
    val customTagsMap: Map<String, Set<String>> = emptyMap(),
    val tagMatchedUris: Set<String> = emptySet()
)

/**
 * Top-level ViewModel for EmreGallery, coordinating media loading/pagination,
 * navigation state, preferences, progressive folder loading, and derived media views.
 */
class GalleryViewModel(application: Application) : AndroidViewModel(application) {
    private val appContext: Context get() = getApplication<Application>().applicationContext

    val prefs = PreferencesRepository.getInstance(appContext)
    val mediaRepository = MediaRepository(appContext.contentResolver, appContext)
    val lockedVaultManager = LockedVaultManager(appContext)
    val navigation = GalleryNavigationController()

    private val mediaLoader = GalleryMediaLoader(
        appContext = appContext,
        lockedVaultManager = lockedVaultManager,
        scope = viewModelScope
    )
    private val folderLoader = DeviceFolderCollectionLoader(viewModelScope)
    private val prefsCoordinator = GalleryPreferencesCoordinator(
        prefs = prefs,
        scope = viewModelScope,
        onSetAlbumCatalogListView = { navigation.setAlbumCatalogListView(it) }
    )

    val mediaState: StateFlow<MediaLibraryState> = mediaLoader.state
    val prefsSlices = GalleryPreferencesStateHolder(prefs, viewModelScope)
    val navigationState: StateFlow<GalleryNavigationState> = navigation.state

    private val _visibleMediaState = MutableStateFlow(VisibleMediaUiState())
    val visibleMediaState: StateFlow<VisibleMediaUiState> = _visibleMediaState.asStateFlow()

    private var standardVisibleMedia: List<MediaItem> = emptyList()
    private var completedFilterInputs: VisibleFilterInputs? = null
    private var completedFilterIdentity: Triple<String?, Destination, Boolean>? = null
    private var filterJob: Job? = null
    private var peopleFilterJob: Job? = null
    private var tagAiLoadJob: Job? = null
    private val activeTagMatchedUris = MutableStateFlow<Set<String>>(emptySet())
    // Full hidden-folder contents are loaded only after the user opens that folder.
    // They stay scoped to folder collections and never enter the Home media catalogue.
    private val hiddenFolderMediaByPath = MutableStateFlow<Map<String, List<MediaItem>>>(emptyMap())
    private val hiddenFolderScanJobs = mutableMapOf<String, Job>()

    init {
        mediaLoader.startInitialLoad()
        observeVisibleHiddenFolders()
        observeDestinationAutoLoad()
        observeHomeVisibleMedia()
        observeVisibleMedia()
        observePeopleMedia()
    }

    private fun observeVisibleHiddenFolders() {
        viewModelScope.launch {
            prefsSlices.general
                .map { it.visibleHiddenFolders }
                .distinctUntilChanged()
                .collect { visibleHiddenFolders ->
                    mediaLoader.setVisibleHiddenFolders(visibleHiddenFolders)
                }
        }
    }

    fun setHiddenGalleryFolderVisible(path: String, visible: Boolean) {
        viewModelScope.launch { prefs.setHiddenGalleryFolderVisible(path, visible) }
    }

    fun setGalleryFolderVisible(path: String, visible: Boolean) {
        viewModelScope.launch { prefs.setGalleryFolderVisible(path, visible) }
    }

    private fun observeDestinationAutoLoad() {
        viewModelScope.launch {
            navigationState
                .map { it.destination }
                .distinctUntilChanged()
                .collect { dest ->
                    mediaLoader.onDestinationChanged(dest)
                }
        }

        viewModelScope.launch {
            combine(
                navigationState.map { it.destination }.distinctUntilChanged(),
                mediaState.map { Triple(it.hasMoreMedia, it.isLoadingMoreMedia, it.isHydratingMediaOutline) }
                    .distinctUntilChanged(),
                mediaState.map { it.autoLoadBlockedDestination }.distinctUntilChanged()
            ) { dest, paginationFlags, blockedDest ->
                Triple(dest, paginationFlags, blockedDest)
            }.collect { (dest, paginationFlags, blockedDest) ->
                val (hasMore, isLoadingMore, isHydrating) = paginationFlags
                if (dest in COMPLETE_MEDIA_DESTINATIONS &&
                    hasMore &&
                    !isLoadingMore &&
                    !isHydrating &&
                    blockedDest != dest
                ) {
                    mediaLoader.loadAllMedia(dest)
                }
            }
        }
    }

    private fun observeHomeVisibleMedia() {
        viewModelScope.launch {
            combine(
                mediaState.map { it.media to it.loading }.distinctUntilChanged(),
                prefsSlices.collections.map { Triple(it.hidden, it.inBin, it.archive) }.distinctUntilChanged(),
                prefsSlices.general.map { it.hiddenFolders }.distinctUntilChanged()
            ) { mediaAndLoading, visibility, hiddenFolders -> Triple(mediaAndLoading, visibility, hiddenFolders) }
                .distinctUntilChanged().collect { (mediaAndLoading, visibility, hiddenFolders) ->
                    val (media, mediaLoading) = mediaAndLoading
                    val (hidden, inBin, archive) = visibility
                    val filtered = if (media.size <= 150) {
                        GalleryMediaFilter.filterStandardVisible(media, hidden, inBin, archive, hiddenFolders)
                    } else {
                        withContext(Dispatchers.Default) {
                            GalleryMediaFilter.filterStandardVisible(media, hidden, inBin, archive, hiddenFolders)
                        }
                    }
                    val isReady = !mediaLoading || filtered.isNotEmpty()
                    _visibleMediaState.update {
                        it.copy(
                            homeVisibleMedia = filtered,
                            homeVisibleMediaReady = isReady
                        )
                    }
                    if (filtered.size > 90 && com.amresalehin.emregallery.gallery.map.PhotoMapLocationCache.hasMediaLocationPermission(appContext)) {
                        PhotoMapBackgroundIndexer.ensureIndexing(appContext, filtered, forceRescan = false)
                    }
                }
        }
    }

    private fun observeVisibleMedia() {
        val baseInputsFlow = combine(
            mediaState.map { it.media },
            prefsSlices.collections,
            prefsSlices.general.map { it.hiddenFolders }.distinctUntilChanged(),
            navigationState.map { Triple(it.albumFilter, it.albumFilterReturnDestination, it.isDeviceFolderCollection) }
        ) { media, collections, hiddenFolders, navFilter ->
            VisibleFilterInputs(
                media = media,
                hidden = collections.hidden,
                inBin = collections.inBin,
                archive = collections.archive,
                hiddenFolders = hiddenFolders,
                favourites = collections.favourites,
                albumFilter = navFilter.first,
                albumFilterReturnDestination = navFilter.second,
                customAlbums = collections.customAlbums,
                isDeviceFolderCollection = navFilter.third,
                customTagsMap = collections.customTagsMap
            )
        }
        val inputsFlow = combine(
            baseInputsFlow,
            hiddenFolderMediaByPath,
            activeTagMatchedUris
        ) { inputs, cachedHiddenMedia, tagUris ->
            attachHiddenFolderMedia(inputs.copy(tagMatchedUris = tagUris), cachedHiddenMedia)
        }.distinctUntilChanged()

        viewModelScope.launch {
            inputsFlow.collect { inputs ->
                if (!inputs.hiddenFolderMediaReady) {
                    filterJob?.cancel()
                    publishVisibleMediaState(inputs, folderLoader.preparedCollection.value)
                    return@collect
                }
                if (completedFilterInputs == inputs) {
                    publishVisibleMediaState(inputs, folderLoader.preparedCollection.value)
                    return@collect
                }
                publishVisibleMediaState(inputs, folderLoader.preparedCollection.value)
                filterJob?.cancel()
                filterJob = launch {
                    val filtered = folderLoader.computeStandardVisible(
                        media = inputs.media,
                        hidden = inputs.hidden,
                        inBin = inputs.inBin,
                        archive = inputs.archive,
                        favourites = inputs.favourites,
                        albumFilter = inputs.albumFilter,
                        albumFilterReturnDestination = inputs.albumFilterReturnDestination,
                        customAlbums = inputs.customAlbums,
                        isDeviceFolderCollection = inputs.isDeviceFolderCollection,
                        hiddenFolders = inputs.hiddenFolders,
                        customTagsMap = inputs.customTagsMap,
                        tagMatchedUris = inputs.tagMatchedUris
                    )
                    standardVisibleMedia = filtered
                    completedFilterInputs = inputs
                    completedFilterIdentity = Triple(inputs.albumFilter, inputs.albumFilterReturnDestination, inputs.isDeviceFolderCollection)
                    publishVisibleMediaState(inputs, folderLoader.preparedCollection.value)
                }
            }
        }

        viewModelScope.launch {
            folderLoader.preparedCollection.collect { prepared ->
                val nav = navigationState.value
                val collections = prefsSlices.collections.value
                val inputs = attachHiddenFolderMedia(
                    VisibleFilterInputs(
                        media = mediaState.value.media,
                        hidden = collections.hidden,
                        inBin = collections.inBin,
                        archive = collections.archive,
                        hiddenFolders = prefsSlices.general.value.hiddenFolders,
                        favourites = collections.favourites,
                        albumFilter = nav.albumFilter,
                        albumFilterReturnDestination = nav.albumFilterReturnDestination,
                        customAlbums = collections.customAlbums,
                        isDeviceFolderCollection = nav.isDeviceFolderCollection,
                        customTagsMap = collections.customTagsMap,
                        tagMatchedUris = activeTagMatchedUris.value
                    ),
                    hiddenFolderMediaByPath.value
                )
                publishVisibleMediaState(inputs, prepared)
            }
        }
    }

    private fun publishVisibleMediaState(
        inputs: VisibleFilterInputs,
        prepared: PreparedFolderCollection?
    ) {
        val currentIdentity = Triple(
            inputs.albumFilter,
            inputs.albumFilterReturnDestination,
            inputs.isDeviceFolderCollection
        )
        val preparedForCurrentFilter = inputs.albumFilter?.let { currentAlbumFilter ->
            prepared?.takeIf { p ->
                inputs.isDeviceFolderCollection &&
                    p.folderPath.equals(normalizeDeviceFolderPath(currentAlbumFilter), ignoreCase = true) &&
                    p.returnDestination == inputs.albumFilterReturnDestination &&
                    p.sourceMedia === inputs.media &&
                    p.sourceHidden === inputs.hidden &&
                    p.sourceInBin === inputs.inBin &&
                    p.sourceArchive === inputs.archive
            }
        }

        val visibleForFilter = if (!inputs.hiddenFolderMediaReady) {
            emptyList()
        } else if (inputs.isDeviceFolderCollection && preparedForCurrentFilter != null) {
            preparedForCurrentFilter.filteredMedia
        } else if (completedFilterIdentity == currentIdentity) {
            standardVisibleMedia
        } else {
            emptyList()
        }

        val isVisibleLoading = !inputs.hiddenFolderMediaReady ||
            (completedFilterInputs != inputs &&
                !(inputs.isDeviceFolderCollection && preparedForCurrentFilter != null))

        val isFolderLoading = inputs.isDeviceFolderCollection &&
            (!inputs.hiddenFolderMediaReady ||
                (completedFilterIdentity != currentIdentity &&
                    preparedForCurrentFilter?.isComplete != true))

        _visibleMediaState.update { state ->
            state.copy(
                visibleMediaForCurrentFilter = visibleForFilter,
                visibleMediaLoading = isVisibleLoading,
                folderCollectionLoading = isFolderLoading
            )
        }
    }

    private fun observePeopleMedia() {
        viewModelScope.launch {
            combine(
                combine(
                    navigationState.map { it.hasOpenedPeopleScreen }.distinctUntilChanged(),
                    mediaState.map { it.media to it.isCatalogReady }.distinctUntilChanged(),
                    prefsSlices.collections
                ) { hasOpenedPeople, mediaAndReadiness, collections ->
                    Triple(hasOpenedPeople, mediaAndReadiness, collections)
                },
                prefsSlices.general.map { it.hiddenFolders }.distinctUntilChanged()
            ) { base, hiddenFolders -> base to hiddenFolders }
                .collect { (base, hiddenFolders) ->
                    val (hasOpenedPeople, mediaAndReadiness, collections) = base
                    val (media, isCatalogReady) = mediaAndReadiness
                    peopleFilterJob?.cancel()
                    if (!hasOpenedPeople) {
                        _visibleMediaState.update {
                            it.copy(peopleMedia = emptyList(), peopleMediaReady = false)
                        }
                        return@collect
                    }
                    // Do not let PeopleScreen interpret a partial or stale list as authoritative.
                    _visibleMediaState.update { it.copy(peopleMediaReady = false) }
                    peopleFilterJob = launch {
                        val filtered = if (media.size <= 150) {
                            GalleryMediaFilter.filterStandardVisible(
                                media = media,
                                hidden = collections.hidden,
                                inBin = collections.inBin,
                                archive = collections.archive,
                                hiddenFolders = hiddenFolders
                            )
                        } else {
                            withContext(Dispatchers.Default) {
                                GalleryMediaFilter.filterStandardVisible(
                                    media = media,
                                    hidden = collections.hidden,
                                    inBin = collections.inBin,
                                    archive = collections.archive,
                                    hiddenFolders = hiddenFolders
                                )
                            }
                        }
                        _visibleMediaState.update {
                            it.copy(peopleMedia = filtered, peopleMediaReady = isCatalogReady)
                        }
                    }
                }
        }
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

    // --- Navigation Actions Coordinated with Folder Loader ---
    fun openCollection(filter: String, returnDestination: Destination) {
        folderLoader.cancelAndClear()
        tagAiLoadJob?.cancel()
        tagAiLoadJob = null
        activeTagMatchedUris.value = emptySet()
        val media = mediaState.value.media
        if (media.size <= 1_000) {
            val c = prefsSlices.collections.value
            val hiddenFolders = prefsSlices.general.value.hiddenFolders
            val immediate = GalleryMediaFilter.filterVisibleMedia(
                media = media,
                hidden = c.hidden,
                inBin = c.inBin,
                archive = c.archive,
                hiddenFolders = hiddenFolders,
                favourites = c.favourites,
                albumFilter = filter,
                albumFilterReturnDestination = returnDestination,
                customAlbums = c.customAlbums,
                isDeviceFolderCollection = false,
                customTagsMap = c.customTagsMap
            )
            val inputs = VisibleFilterInputs(
                media = media,
                hidden = c.hidden,
                inBin = c.inBin,
                archive = c.archive,
                hiddenFolders = hiddenFolders,
                favourites = c.favourites,
                albumFilter = filter,
                albumFilterReturnDestination = returnDestination,
                customAlbums = c.customAlbums,
                isDeviceFolderCollection = false,
                customTagsMap = c.customTagsMap
            )
            standardVisibleMedia = immediate
            completedFilterInputs = inputs
            completedFilterIdentity = Triple(filter, returnDestination, false)
            _visibleMediaState.update {
                it.copy(
                    visibleMediaForCurrentFilter = immediate,
                    visibleMediaLoading = false,
                    folderCollectionLoading = false
                )
            }
        } else {
            // Avoid blocking the main thread on large libraries; observeVisibleMedia computes on Dispatchers.Default.
            _visibleMediaState.update {
                it.copy(
                    visibleMediaForCurrentFilter = emptyList(),
                    visibleMediaLoading = true,
                    folderCollectionLoading = false
                )
            }
        }
        navigation.openCollection(filter, returnDestination)
    }

    fun openTagCollection(
        tagPath: String,
        precomputedUris: Set<String>? = null,
        returnDestination: Destination = Destination.TAG_TREE
    ) {
        val normalizedPath = MetadataNameNormalizer.normalizeTagPath(tagPath).ifEmpty { tagPath.trim() }
        if (normalizedPath.isEmpty()) return
        val tagFilter = GalleryMediaFilter.encodeTagFilter(normalizedPath)
        folderLoader.cancelAndClear()
        tagAiLoadJob?.cancel()
        tagAiLoadJob = null

        val seededUris = precomputedUris ?: emptySet()
        activeTagMatchedUris.value = seededUris

        val media = mediaState.value.media
        if (media.size <= 1_000) {
            val c = prefsSlices.collections.value
            val hiddenFolders = prefsSlices.general.value.hiddenFolders
            val immediate = GalleryMediaFilter.filterVisibleMedia(
                media = media,
                hidden = c.hidden,
                inBin = c.inBin,
                archive = c.archive,
                hiddenFolders = hiddenFolders,
                favourites = c.favourites,
                albumFilter = tagFilter,
                albumFilterReturnDestination = returnDestination,
                customAlbums = c.customAlbums,
                isDeviceFolderCollection = false,
                customTagsMap = c.customTagsMap,
                tagMatchedUris = seededUris
            )
            val inputs = VisibleFilterInputs(
                media = media,
                hidden = c.hidden,
                inBin = c.inBin,
                archive = c.archive,
                hiddenFolders = hiddenFolders,
                favourites = c.favourites,
                albumFilter = tagFilter,
                albumFilterReturnDestination = returnDestination,
                customAlbums = c.customAlbums,
                isDeviceFolderCollection = false,
                customTagsMap = c.customTagsMap,
                tagMatchedUris = seededUris
            )
            standardVisibleMedia = immediate
            completedFilterInputs = inputs
            completedFilterIdentity = Triple(tagFilter, returnDestination, false)
            _visibleMediaState.update {
                it.copy(
                    visibleMediaForCurrentFilter = immediate,
                    visibleMediaLoading = false,
                    folderCollectionLoading = false
                )
            }
        } else {
            _visibleMediaState.update {
                it.copy(
                    visibleMediaForCurrentFilter = emptyList(),
                    visibleMediaLoading = true,
                    folderCollectionLoading = false
                )
            }
        }

        navigation.openCollection(tagFilter, returnDestination)

        if (precomputedUris == null) {
            tagAiLoadJob = viewModelScope.launch {
                val aiMatchedUris = withContext(Dispatchers.IO) {
                    runCatching {
                        val store = AiMetadataStore.getInstance(appContext)
                        val matched = HashSet<String>()
                        store.getAllCompleted().forEach { (uri, analysis) ->
                            if (analysis.tags.any { rawTag ->
                                    MetadataNameNormalizer.tagPathMatches(
                                        rawTag = rawTag,
                                        targetPath = normalizedPath,
                                        includeDescendants = true
                                    )
                                }
                            ) {
                                matched += uri
                            }
                        }
                        matched
                    }.getOrDefault(emptySet())
                }
                if (navigationState.value.albumFilter == tagFilter) {
                    activeTagMatchedUris.value = aiMatchedUris
                }
            }
        }
    }

    fun openDeviceFolder(folderPath: String, returnDestination: Destination) {
        val requestedPath = normalizeDeviceFolderPath(folderPath)
        folderLoader.cancelAndClear()
        tagAiLoadJob?.cancel()
        tagAiLoadJob = null
        activeTagMatchedUris.value = emptySet()
        if (returnDestination == Destination.HIDDEN_FOLDERS) {
            ensureHiddenFolderMediaLoaded(requestedPath)
        }

        val collections = prefsSlices.collections.value
        val baseInputs = VisibleFilterInputs(
            media = mediaState.value.media,
            hidden = collections.hidden,
            inBin = collections.inBin,
            archive = collections.archive,
            hiddenFolders = prefsSlices.general.value.hiddenFolders,
            favourites = collections.favourites,
            albumFilter = requestedPath,
            albumFilterReturnDestination = returnDestination,
            customAlbums = collections.customAlbums,
            isDeviceFolderCollection = true
        )
        val inputs = attachHiddenFolderMedia(baseInputs, hiddenFolderMediaByPath.value)
        if (inputs.hiddenFolderMediaReady && inputs.media.size <= 1_000) {
            val immediate = GalleryMediaFilter.filterVisibleMedia(
                media = inputs.media,
                hidden = inputs.hidden,
                inBin = inputs.inBin,
                archive = inputs.archive,
                hiddenFolders = inputs.hiddenFolders,
                favourites = inputs.favourites,
                albumFilter = requestedPath,
                albumFilterReturnDestination = returnDestination,
                customAlbums = inputs.customAlbums,
                isDeviceFolderCollection = true
            )
            standardVisibleMedia = immediate
            completedFilterInputs = inputs
            completedFilterIdentity = Triple(requestedPath, returnDestination, true)
            _visibleMediaState.update {
                it.copy(
                    visibleMediaForCurrentFilter = immediate,
                    visibleMediaLoading = false,
                    folderCollectionLoading = false
                )
            }
        } else {
            completedFilterInputs = null
            completedFilterIdentity = null
            _visibleMediaState.update {
                it.copy(
                    visibleMediaForCurrentFilter = emptyList(),
                    visibleMediaLoading = true,
                    folderCollectionLoading = true
                )
            }
        }
        navigation.openDeviceFolder(requestedPath, returnDestination)
    }

    private fun hiddenFolderCacheKey(folderPath: String): String =
        normalizeDeviceFolderPath(folderPath).lowercase(java.util.Locale.ROOT)

    private fun ensureHiddenFolderMediaLoaded(folderPath: String) {
        val key = hiddenFolderCacheKey(folderPath)
        if (key.isBlank() ||
            hiddenFolderMediaByPath.value.containsKey(key) ||
            hiddenFolderScanJobs[key]?.isActive == true
        ) {
            return
        }
        hiddenFolderScanJobs[key] = viewModelScope.launch {
            try {
                val scanned = HiddenMediaScanner.scanHiddenMediaInFolder(
                    context = appContext,
                    folderRelativePath = folderPath,
                    // Keep a folder-specific copy even when this folder is currently enabled in
                    // Home; its Home visibility may be turned off again after this scan.
                    existingMedia = emptyList()
                )
                hiddenFolderMediaByPath.update { cached ->
                    if (cached.containsKey(key)) cached
                    else cached + (key to scanned)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                android.util.Log.w(
                    "GalleryViewModel",
                    "Could not load hidden folder contents for $folderPath",
                    error
                )
                // Finish the loading state even when storage traversal fails; regular MediaStore
                // entries in the selected folder can still be displayed.
                hiddenFolderMediaByPath.update { cached ->
                    if (cached.containsKey(key)) cached else cached + (key to emptyList())
                }
            } finally {
                hiddenFolderScanJobs.remove(key)
            }
        }
    }

    private fun attachHiddenFolderMedia(
        inputs: VisibleFilterInputs,
        cachedHiddenMedia: Map<String, List<MediaItem>>
    ): VisibleFilterInputs {
        val folderPath = inputs.albumFilter
        if (!inputs.isDeviceFolderCollection ||
            inputs.albumFilterReturnDestination != Destination.HIDDEN_FOLDERS ||
            folderPath == null
        ) {
            return inputs.copy(hiddenFolderMediaReady = true)
        }

        val key = hiddenFolderCacheKey(folderPath)
        val folderMedia = cachedHiddenMedia[key] ?: return inputs.copy(hiddenFolderMediaReady = false)
        if (folderMedia.isEmpty()) return inputs.copy(hiddenFolderMediaReady = true)

        val seenUris = HashSet<String>(inputs.media.size + folderMedia.size)
        val merged = ArrayList<MediaItem>(inputs.media.size + folderMedia.size)
        inputs.media.forEach { item ->
            if (seenUris.add(item.uri)) merged += item
        }
        folderMedia.forEach { item ->
            if (seenUris.add(item.uri)) merged += item
        }
        return inputs.copy(media = merged, hiddenFolderMediaReady = true)
    }

    fun performBackNavigation() {
        navigation.performBackNavigation(onInvalidateDeviceFolderScan = {
            folderLoader.cancelAndClear()
        })
    }

    // --- Preference & Metadata Mutations ---
    fun completeWelcome() {
        com.amresalehin.emregallery.LaunchState.persistWelcome(appContext, true)
        viewModelScope.launch {
            prefs.setCompletedWelcome(true)
            refreshMedia()
        }
    }

    fun setTheme(theme: String) {
        viewModelScope.launch { prefs.setTheme(theme) }
    }

    fun deleteCustomAlbum(albumId: String) {
        viewModelScope.launch { prefs.deleteCustomAlbum(albumId) }
    }

    fun renameCustomAlbum(albumId: String, newName: String) {
        viewModelScope.launch { prefs.renameCustomAlbum(albumId, newName) }
    }

    fun removeMediaBatchFromCustomAlbum(albumId: String, uris: Collection<String>) {
        viewModelScope.launch { prefs.removeMediaBatchFromCustomAlbum(albumId, uris) }
    }

    fun toggleFavourite(uri: String) {
        viewModelScope.launch { prefs.toggleFavourite(uri) }
    }

    fun setArchived(uri: String, archived: Boolean) {
        viewModelScope.launch { prefs.setArchived(uri, archived) }
    }

    fun addTagForMedia(uri: String, tag: String) {
        viewModelScope.launch { prefs.addTagForMedia(uri, tag) }
    }

    fun addTagsForMedia(uri: String, tags: Collection<String>) {
        viewModelScope.launch { prefs.addTagsForMedia(uri, tags) }
    }

    fun addTagForMediaBatch(uris: Collection<String>, tag: String) {
        viewModelScope.launch { prefs.addTagForMediaBatch(uris, tag) }
    }

    fun renameTagPath(oldPath: String, newPath: String, includeAiTags: Boolean = true) {
        viewModelScope.launch {
            prefs.renameTagPath(oldPath, newPath)
            if (includeAiTags) {
                withContext(Dispatchers.IO) {
                    runCatching {
                        com.amresalehin.emregallery.intelligence.ask.AiMetadataStore
                            .getInstance(appContext)
                            .renameTagPath(oldPath, newPath)
                    }
                }
            }
        }
    }

    fun deleteTagPath(path: String, includeDescendants: Boolean = true, includeAiTags: Boolean = true) {
        viewModelScope.launch {
            prefs.deleteTagPath(path, includeDescendants)
            if (includeAiTags) {
                withContext(Dispatchers.IO) {
                    runCatching {
                        com.amresalehin.emregallery.intelligence.ask.AiMetadataStore
                            .getInstance(appContext)
                            .deleteTagPath(path, includeDescendants)
                    }
                }
            }
        }
    }

    fun addPersonForMedia(uri: String, person: String) {
        viewModelScope.launch { prefs.addPersonForMedia(uri, person) }
    }

    fun addRecentSearch(query: String) {
        viewModelScope.launch { prefs.addRecentSearch(query) }
    }

    fun clearRecentSearches() {
        viewModelScope.launch { prefs.clearRecentSearches() }
    }

    val lockedFolderLockoutUntilMillis = prefs.lockedFolderLockoutUntilMillis
    val needsLegacyPinMigration = prefs.needsLegacyPinMigration

    fun setLockedFolderPin(pin: String) {
        viewModelScope.launch { prefs.setLockedFolderPin(pin) }
    }

    suspend fun verifyLockedFolderPin(pin: String): Boolean = prefs.verifyLockedFolderPin(pin)

    suspend fun getPinLockoutRemainingMillis(): Long = prefs.getPinLockoutRemainingMillis()

    fun resetPinLockout() {
        viewModelScope.launch { prefs.resetPinLockout() }
    }

    fun setOcrModel(model: String) {
        viewModelScope.launch { prefs.setOcrModel(model) }
    }

    fun setOcrEngine(engine: String) {
        viewModelScope.launch { prefs.setOcrEngine(engine) }
    }

    fun toggleOcrLanguage(code: String) =
        prefsCoordinator.toggleOcrLanguage(prefsSlices.ocr.value.languages, code)

    fun toggleMlKitLanguage(code: String) =
        prefsCoordinator.toggleMlKitLanguage(prefsSlices.ocr.value.mlKitLanguages, code)

    fun togglePpOcrScriptPack(code: String) =
        prefsCoordinator.togglePpOcrScriptPack(prefsSlices.ocr.value.ppOcrScriptPacks, code)

    fun setOcrAutoIndexEnabled(enabled: Boolean) {
        viewModelScope.launch {
            prefs.setOcrAutoIndexEnabled(enabled)
            com.amresalehin.emregallery.intelligence.ocr.OcrBackgroundScheduler.syncSchedule(
                context = getApplication<Application>(),
                enabled = enabled,
                enqueueCatchUp = enabled
            )
        }
    }

    // --- Collection & Search Presentation Preferences ---
    fun setCollectionListView(collectionMediaType: String?, enabled: Boolean) =
        prefsCoordinator.setCollectionListView(collectionMediaType, enabled)

    fun setCollectionSortOrder(collectionMediaType: String?, value: String) =
        prefsCoordinator.setCollectionSortOrder(collectionMediaType, value)

    fun setFolderSortOrder(value: String) {
        viewModelScope.launch { prefs.setFolderSortOrder(value) }
    }

    fun setCollectionGroupBy(collectionMediaType: String?, value: String) =
        prefsCoordinator.setCollectionGroupBy(collectionMediaType, value)

    fun setCollectionGridColumns(collectionMediaType: String?, value: Int) =
        prefsCoordinator.setCollectionGridColumns(collectionMediaType, value)

    fun setCollectionGridStyle(collectionMediaType: String?, value: String) =
        prefsCoordinator.setCollectionGridStyle(collectionMediaType, value)

    fun setSearchSortOrder(value: String) { viewModelScope.launch { prefs.setSearchSortOrder(value) } }
    fun setSearchGroupBy(value: String) { viewModelScope.launch { prefs.setSearchGroupBy(value) } }
    fun setSearchGridColumns(value: Int) { viewModelScope.launch { prefs.setSearchGridColumns(value) } }
    fun setSearchGridStyle(value: String) { viewModelScope.launch { prefs.setSearchGridStyle(value) } }
    fun setSearchListView(value: Boolean) { viewModelScope.launch { prefs.setSearchListView(value) } }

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

    private companion object {
        val COMPLETE_MEDIA_DESTINATIONS = setOf(
            Destination.ALBUMS,
            Destination.FAVOURITES,
            Destination.BIN,
            Destination.ARCHIVE,
            Destination.MAP,
            Destination.PEOPLE,
            Destination.CONSTELLATION,
            Destination.VISUAL_GRAPH,
            Destination.IMAGE_TOOLBOX,
            Destination.VIDEO_EDITOR,
            Destination.BATCH_ORGANIZER,
            Destination.DATE_FIXER,
            Destination.DEVICE_FOLDERS,
            Destination.HIDDEN_FOLDERS,
            Destination.ALBUM_CATALOG,
            Destination.TAG_TREE,
            Destination.LIBRARY_OVERVIEW,
            Destination.INDEXING_STATUS,
            Destination.SEARCH
        )
    }
}
