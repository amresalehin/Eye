package com.amresalehin.emregallery.gallery.home

import android.content.Context
import com.amresalehin.emregallery.core.catalog.CustomAlbum
import com.amresalehin.emregallery.core.catalog.DeviceFolderCollectionLoader
import com.amresalehin.emregallery.core.catalog.EmreMediaFilter
import com.amresalehin.emregallery.core.catalog.MediaItem
import com.amresalehin.emregallery.core.catalog.MediaLibraryState
import com.amresalehin.emregallery.core.catalog.MetadataNameNormalizer
import com.amresalehin.emregallery.core.catalog.PreparedFolderCollection
import com.amresalehin.emregallery.core.preferences.EmrePreferencesStateHolder
import com.amresalehin.emregallery.gallery.albums.normalizeDeviceFolderPath
import com.amresalehin.emregallery.gallery.map.PhotoMapBackgroundIndexer
import com.amresalehin.emregallery.intelligence.ask.AiMetadataStore
import com.amresalehin.emregallery.navigation.Destination
import com.amresalehin.emregallery.navigation.EmreNavigationController
import com.amresalehin.emregallery.navigation.EmreNavigationState
import kotlinx.coroutines.CoroutineScope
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

data class VisibleMediaUiState(
    val homeVisibleMedia: List<MediaItem> = emptyList(),
    val homeVisibleMediaReady: Boolean = false,
    val visibleMediaForCurrentFilter: List<MediaItem> = emptyList(),
    val visibleMediaLoading: Boolean = false,
    val folderCollectionLoading: Boolean = false,
    val peopleMedia: List<MediaItem> = emptyList(),
    val peopleMediaReady: Boolean = false
)

internal data class VisibleFilterInputs(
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
 * Computes derived Home, active-collection, tag, device-folder, and People media views
 * and coordinates collection navigation with progressive folder loading.
 */
internal class EmreVisibleMediaCoordinator(
    private val appContext: Context,
    private val scope: CoroutineScope,
    private val mediaState: StateFlow<MediaLibraryState>,
    private val prefsSlices: EmrePreferencesStateHolder,
    private val navigation: EmreNavigationController,
    private val folderLoader: DeviceFolderCollectionLoader,
    private val hiddenFolderStore: EmreHiddenFolderStore
) {
    private val navigationState: StateFlow<EmreNavigationState> = navigation.state

    private val _visibleMediaState = MutableStateFlow(VisibleMediaUiState())
    val state: StateFlow<VisibleMediaUiState> = _visibleMediaState.asStateFlow()

    private var standardVisibleMedia: List<MediaItem> = emptyList()
    private var completedFilterInputs: VisibleFilterInputs? = null
    private var completedFilterIdentity: Triple<String?, Destination, Boolean>? = null
    private var filterJob: Job? = null
    private var peopleFilterJob: Job? = null
    private var tagAiLoadJob: Job? = null
    private val activeTagMatchedUris = MutableStateFlow<Set<String>>(emptySet())

    fun startObserving() {
        observeHomeVisibleMedia()
        observeVisibleMedia()
        observePeopleMedia()
    }

    private fun observeHomeVisibleMedia() {
        scope.launch {
            combine(
                mediaState.map { it.media to it.loading }.distinctUntilChanged(),
                prefsSlices.collections.map { Triple(it.hidden, it.inBin, it.archive) }.distinctUntilChanged(),
                prefsSlices.general.map { it.hiddenFolders }.distinctUntilChanged()
            ) { mediaAndLoading, visibility, hiddenFolders -> Triple(mediaAndLoading, visibility, hiddenFolders) }
                .distinctUntilChanged().collect { (mediaAndLoading, visibility, hiddenFolders) ->
                    val (media, mediaLoading) = mediaAndLoading
                    val (hidden, inBin, archive) = visibility
                    val filtered = if (media.size <= 150) {
                        EmreMediaFilter.filterStandardVisible(media, hidden, inBin, archive, hiddenFolders)
                    } else {
                        withContext(Dispatchers.Default) {
                            EmreMediaFilter.filterStandardVisible(media, hidden, inBin, archive, hiddenFolders)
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
            hiddenFolderStore.mediaByPath,
            activeTagMatchedUris
        ) { inputs, cachedHiddenMedia, tagUris ->
            hiddenFolderStore.attachHiddenFolderMedia(inputs.copy(tagMatchedUris = tagUris), cachedHiddenMedia)
        }.distinctUntilChanged()

        scope.launch {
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

        scope.launch {
            folderLoader.preparedCollection.collect { prepared ->
                val nav = navigationState.value
                val collections = prefsSlices.collections.value
                val inputs = hiddenFolderStore.attachHiddenFolderMedia(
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
                    hiddenFolderStore.mediaByPath.value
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
        scope.launch {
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
                            EmreMediaFilter.filterStandardVisible(
                                media = media,
                                hidden = collections.hidden,
                                inBin = collections.inBin,
                                archive = collections.archive,
                                hiddenFolders = hiddenFolders
                            )
                        } else {
                            withContext(Dispatchers.Default) {
                                EmreMediaFilter.filterStandardVisible(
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

    fun openCollection(filter: String, returnDestination: Destination) {
        folderLoader.cancelAndClear()
        tagAiLoadJob?.cancel()
        tagAiLoadJob = null
        activeTagMatchedUris.value = emptySet()
        val media = mediaState.value.media
        if (media.size <= 1_000) {
            val c = prefsSlices.collections.value
            val hiddenFolders = prefsSlices.general.value.hiddenFolders
            val immediate = EmreMediaFilter.filterVisibleMedia(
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
        val tagFilter = EmreMediaFilter.encodeTagFilter(normalizedPath)
        folderLoader.cancelAndClear()
        tagAiLoadJob?.cancel()
        tagAiLoadJob = null

        val seededUris = precomputedUris ?: emptySet()
        activeTagMatchedUris.value = seededUris

        val media = mediaState.value.media
        if (media.size <= 1_000) {
            val c = prefsSlices.collections.value
            val hiddenFolders = prefsSlices.general.value.hiddenFolders
            val immediate = EmreMediaFilter.filterVisibleMedia(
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
            tagAiLoadJob = scope.launch {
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
            hiddenFolderStore.ensureLoaded(requestedPath)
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
        val inputs = hiddenFolderStore.attachHiddenFolderMedia(baseInputs, hiddenFolderStore.mediaByPath.value)
        if (inputs.hiddenFolderMediaReady && inputs.media.size <= 1_000) {
            val immediate = EmreMediaFilter.filterVisibleMedia(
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

    fun performBackNavigation() {
        navigation.performBackNavigation(onInvalidateDeviceFolderScan = {
            folderLoader.cancelAndClear()
        })
    }
}
