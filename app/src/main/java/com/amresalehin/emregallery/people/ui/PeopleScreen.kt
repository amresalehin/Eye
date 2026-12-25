package com.amresalehin.emregallery.people.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import com.amresalehin.emregallery.people.engine.FaceEngineRegistry
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Photo
import androidx.compose.material.icons.outlined.DriveFileMove
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.amresalehin.emregallery.core.catalog.MediaItem
import com.amresalehin.emregallery.gallery.map.PhotoMapLocationCache
import com.amresalehin.emregallery.search.PlaceLocationResolver
import com.amresalehin.emregallery.people.engine.BuffaloLFaceEngine
import com.amresalehin.emregallery.people.engine.EnteFaceConstants
import com.amresalehin.emregallery.people.data.FaceClusterStore
import com.amresalehin.emregallery.people.data.FaceRecognitionSettings
import com.amresalehin.emregallery.people.data.FaceStoreEvents
import coil.Coil
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import androidx.compose.ui.draw.alpha
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.amresalehin.emregallery.people.engine.FaceProcessingCoordinator
import com.amresalehin.emregallery.people.engine.FaceProcessingOperation
import androidx.compose.foundation.lazy.items as rowItems
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import com.amresalehin.emregallery.people.data.CorrectionHistoryEntry
import com.amresalehin.emregallery.people.data.DuplicatePersonSuggestion
import com.amresalehin.emregallery.people.data.FaceClusterSummary
import com.amresalehin.emregallery.people.data.NamedPersonPrototype
import com.amresalehin.emregallery.people.data.PersonSummary
import com.amresalehin.emregallery.people.engine.RawFaceDetection
import com.amresalehin.emregallery.people.data.StoredFace
import java.util.Locale
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import com.amresalehin.emregallery.core.media.ThumbnailUtils
import com.amresalehin.emregallery.core.media.destinationTopBarEntrance
import com.amresalehin.emregallery.core.ui.UiResponsivenessCoordinator
import com.amresalehin.emregallery.core.ui.rememberAutoHideFilterRow
import com.amresalehin.emregallery.core.ui.shouldInterceptPeopleBack
import com.amresalehin.emregallery.gallery.albums.CatalogueSelectionAction
import com.amresalehin.emregallery.gallery.albums.CollectionBackToTopButton
import com.amresalehin.emregallery.gallery.albums.CollectionMediaListRow
import com.amresalehin.emregallery.gallery.albums.CollectionSelectionActionBar
import com.amresalehin.emregallery.gallery.albums.CollectionSelectionTopBar
import com.amresalehin.emregallery.gallery.home.DayGroup
import com.amresalehin.emregallery.gallery.home.FastScrollSection
import com.amresalehin.emregallery.gallery.home.HomeFastScrollbar
import com.amresalehin.emregallery.gallery.home.HomeGroupHeader
import com.amresalehin.emregallery.gallery.home.HomeSlideSelectionController
import com.amresalehin.emregallery.gallery.home.HomeViewOptionsBottomSheet
import com.amresalehin.emregallery.gallery.home.JustifiedMosaicRow
import com.amresalehin.emregallery.gallery.home.TrueMosaicRow
import com.amresalehin.emregallery.gallery.home.buildFastScrollSections
import com.amresalehin.emregallery.gallery.home.buildFastScrollSortPreviewSections
import com.amresalehin.emregallery.gallery.home.buildGroupedRows
import com.amresalehin.emregallery.gallery.home.computePinchGridStep
import com.amresalehin.emregallery.gallery.home.flattenHomeGridRows
import com.amresalehin.emregallery.gallery.home.groupMediaBy
import com.amresalehin.emregallery.gallery.home.normalizeHomeGridStyle
import com.amresalehin.emregallery.gallery.home.rememberGalleryFlingBehavior
import com.amresalehin.emregallery.gallery.home.rememberSlideSelectionGestureModifier
import com.amresalehin.emregallery.navigation.GalleryFloatingSnackbarHost
import com.amresalehin.emregallery.navigation.LocalViewerCoordinatedProgress

private enum class PersonDetailTab {
    ALL,
    HIGHLIGHTS,
    YEARS
}

@OptIn(ExperimentalMaterial3Api::class, kotlinx.coroutines.FlowPreview::class)
@Composable
fun PeopleScreen(
    media: List<MediaItem>,
    onBack: () -> Unit,
    onOpenMedia: (MediaItem) -> Unit,
    onOpenIndexStatus: () -> Unit,
    initialPersonId: String? = null,
    isVisible: Boolean = true,
    gridColumns: Int = 3,
    gridStyle: String = "square",
    onOpenPersonMedia: ((MediaItem, List<MediaItem>) -> Unit)? = null,
    isMediaCatalogReady: Boolean = true,
    isRefreshing: Boolean = false,
    onRefresh: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val restoreVersion by com.amresalehin.emregallery.studio.backup.BackupRestoreEvents.restoreVersion.collectAsStateWithLifecycle()
    val store = remember(context, restoreVersion) { FaceClusterStore.getInstance(context.applicationContext) }
    val photoByUri = remember(media) { media.associateBy { it.uri } }
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val snackbarHostState = remember { SnackbarHostState() }

    val rawActiveEngineId by remember(context) {
        FaceRecognitionSettings.activeEngineFlow(context)
    }.collectAsStateWithLifecycle()
    val selectedEngineId = if (rawActiveEngineId == EnteFaceConstants.ENGINE_ID) {
        EnteFaceConstants.ENGINE_ID
    } else {
        BuffaloLFaceEngine.ENGINE_ID
    }
    val mediaSignature = remember(photoByUri) {
        photoByUri.keys.hashCode()
    }
    val initialSnapshot = remember(selectedEngineId, restoreVersion) { store.getCachedPeopleScreenSnapshot(selectedEngineId) }
    var allPeople by remember(selectedEngineId, restoreVersion) {
        mutableStateOf(
            initialSnapshot?.people
                ?: store.getCachedVisiblePeople(selectedEngineId).orEmpty()
        )
    }
    var hiddenPeople by remember(selectedEngineId, restoreVersion) {
        mutableStateOf(initialSnapshot?.hiddenPeople.orEmpty())
    }
    var pendingSuggestions by remember(selectedEngineId, restoreVersion) {
        mutableStateOf(initialSnapshot?.suggestions.orEmpty())
    }
    var personMediaIndex by remember(selectedEngineId, restoreVersion) {
        mutableStateOf(initialSnapshot?.mediaIndex.orEmpty())
    }
    val reloadScope = rememberCoroutineScope()
    val reloadGeneration = remember { AtomicInteger(0) }
    var isLocalPullRefreshing by remember { mutableStateOf(false) }
    val activeReloadJob = remember { AtomicReference<Job?>(null) }
    val pendingReloadDirty = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    var lastAppliedStoreVersion by remember(selectedEngineId, restoreVersion) {
        mutableLongStateOf(initialSnapshot?.version ?: -1L)
    }
    var lastAppliedMediaSignature by remember(selectedEngineId, restoreVersion) {
        mutableIntStateOf(initialSnapshot?.mediaSignature ?: Int.MIN_VALUE)
    }

    var selectedPersonId by remember(initialPersonId) { mutableStateOf<String?>(initialPersonId) }
    var searchQuery by remember { mutableStateOf("") }
    var isMainSearchFocused by remember { mutableStateOf(false) }
    var selectedPeopleFilterIds by remember(selectedEngineId) { mutableStateOf<List<String>>(emptyList()) }
    var selectedLocationFilter by remember(selectedEngineId) { mutableStateOf<String?>(null) }
    var selectedDateRangeFilter by remember(selectedEngineId) { mutableStateOf<PeopleDateRange?>(null) }

    var detailSearchQuery by remember(selectedPersonId) { mutableStateOf("") }
    var isDetailSearchFocused by remember(selectedPersonId) { mutableStateOf(false) }
    var detailCoPersonIds by remember(selectedPersonId) { mutableStateOf<List<String>>(emptyList()) }
    var detailLocationFilter by remember(selectedPersonId) { mutableStateOf<String?>(null) }
    var detailDateRangeFilter by remember(selectedPersonId) { mutableStateOf<PeopleDateRange?>(null) }

    var showPeoplePickerSheet by remember { mutableStateOf(false) }
    var showLocationPickerSheet by remember { mutableStateOf(false) }
    var showDateRangePickerSheet by remember { mutableStateOf(false) }

    var activeTab by remember(selectedEngineId) { mutableStateOf(PeopleTab.HOME) }
    val hiddenListState = rememberLazyListState()
    val historyListState = rememberLazyListState()
    var namedPrototypes by remember(selectedEngineId, restoreVersion) { mutableStateOf<List<NamedPersonPrototype>>(emptyList()) }
    var personFaces by remember(selectedPersonId, selectedEngineId, restoreVersion) { mutableStateOf<List<StoredFace>>(emptyList()) }
    var personClusters by remember(selectedPersonId, selectedEngineId, restoreVersion) { mutableStateOf<List<FaceClusterSummary>>(emptyList()) }
    var hasLoadedPersonFaces by remember(selectedPersonId, selectedEngineId, restoreVersion) { mutableStateOf(false) }
    var isBulkManagingPersonFaces by remember(selectedPersonId) { mutableStateOf(false) }
    var facesToAssign by remember { mutableStateOf<List<FaceKey>?>(null) }
    var assignTargetFace by remember { mutableStateOf<StoredFace?>(null) }
    var assignExcludePersonId by remember { mutableStateOf<String?>(null) }
    var assignSourceMediaUri by remember { mutableStateOf<String?>(null) }
    var faceToEditBox by remember { mutableStateOf<StoredFace?>(null) }
    var facesToSplit by remember { mutableStateOf<List<FaceKey>?>(null) }
    var showMergeMultipleSheet by remember { mutableStateOf(false) }
    var mergeInitialIds by remember { mutableStateOf<List<String>>(emptyList()) }
    var showSplitPersonSheet by remember { mutableStateOf(false) }
    var duplicateSuggestions by remember(selectedEngineId, restoreVersion) { mutableStateOf<List<DuplicatePersonSuggestion>>(emptyList()) }
    var showPersonProfileSheet by remember { mutableStateOf(false) }
    var showCorrectionHistorySheet by remember { mutableStateOf(false) }
    var correctionHistory by remember(selectedEngineId, restoreVersion) { mutableStateOf<List<CorrectionHistoryEntry>>(emptyList()) }
    var selectedCategory by remember(selectedEngineId) { mutableStateOf("all") }
    var personDetailTab by remember(selectedPersonId) { mutableStateOf(PersonDetailTab.ALL) }
    var selectedDetailYear by remember(selectedPersonId) { mutableStateOf<Int?>(null) }
    var dataRefreshTick by remember { mutableIntStateOf(0) }

    val locationCache = remember(context, restoreVersion) { PhotoMapLocationCache.getInstance(context.applicationContext) }
    var placeByUri by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var isLoadingLocations by remember { mutableStateOf(false) }

    var peopleSortBy by remember { mutableStateOf("count") }
    var peopleSortDirection by remember { mutableStateOf("desc") }
    var peopleGroupByInitials by remember { mutableStateOf(false) }
    var showPeopleViewOptions by remember { mutableStateOf(false) }
    var showAvatarPicker by remember { mutableStateOf(false) }
    val peopleGridState = rememberLazyGridState()
    LaunchedEffect(isVisible, peopleGridState) {
        if (!isVisible) {
            UiResponsivenessCoordinator.setUiBusy("people_scroll", false)
            return@LaunchedEffect
        }
        snapshotFlow { peopleGridState.isScrollInProgress }
            .distinctUntilChanged()
            .collect { UiResponsivenessCoordinator.setUiBusy("people_scroll", it) }
    }
    DisposableEffect(Unit) {
        onDispose { UiResponsivenessCoordinator.setUiBusy("people_scroll", false) }
    }

    val isProcessingActive by FaceProcessingCoordinator.isProcessingActive.collectAsStateWithLifecycle()
    val isBusy = isProcessingActive || FaceProcessingCoordinator.isBusy(context)

    fun setEngine(target: String) {
        if (FaceProcessingCoordinator.isBusy(context)) return
        FaceRecognitionSettings.setActiveEngine(context, target)
    }

    // Dialog states (keyed on selectedEngineId so switching engines cannot mutate the wrong engine's records)
    val hapticFeedback = LocalHapticFeedback.current
    var selectedCatalogPersonIds by remember(selectedEngineId) { mutableStateOf<Set<String>>(emptySet()) }
    var renamePersonId by remember(selectedEngineId) { mutableStateOf<String?>(null) }
    var renameValue by remember(selectedEngineId) { mutableStateOf("") }
    var personToMerge by remember(selectedEngineId) { mutableStateOf<PersonSummary?>(null) }
    var selectedTargetMergeId by remember(selectedEngineId) { mutableStateOf<String?>(null) }
    var personMenuExpanded by remember(selectedEngineId) { mutableStateOf(false) }
    var selectedMediaForAction by remember(selectedEngineId) { mutableStateOf<MediaItem?>(null) }
    LaunchedEffect(selectedEngineId) {
        facesToAssign = null
        assignTargetFace = null
        assignExcludePersonId = null
        assignSourceMediaUri = null
        faceToEditBox = null
        facesToSplit = null
        showMergeMultipleSheet = false
        mergeInitialIds = emptyList()
        showSplitPersonSheet = false
        showPersonProfileSheet = false
        selectedCatalogPersonIds = emptySet()
    }

    fun reload(forceRefresh: Boolean = false) {
        // If a fast Stage-1 read is already running, coalesce rather than cancelling it so
        // burst indexing events never starve the People grid from publishing results.
        val existing = activeReloadJob.get()
        if (existing != null && existing.isActive && !forceRefresh) {
            pendingReloadDirty.set(true)
            return
        }
        val request = reloadGeneration.incrementAndGet()
        val job = reloadScope.launch(start = CoroutineStart.LAZY) {
            try {
                do {
                    pendingReloadDirty.set(false)
                    val engineId = selectedEngineId
                    val sig = mediaSignature
                    val availableUris = photoByUri.keys
                    val versionBefore = FaceStoreEvents.currentVersion()
                    // Stage 1: Fast read-only core snapshot (never blocked by unknown/duplicate scans)
                    val snapshot = withContext(Dispatchers.IO) {
                        runCatching {
                            store.loadPeopleScreenSnapshotCached(
                                engineId = engineId,
                                availableUris = availableUris,
                                mediaSignature = sig
                            )
                        }.getOrNull()
                    } ?: return@launch
                    if (engineId == selectedEngineId && request == reloadGeneration.get()) {
                        val changed = snapshot.people != allPeople ||
                            snapshot.hiddenPeople != hiddenPeople ||
                            snapshot.suggestions != pendingSuggestions ||
                            snapshot.mediaIndex.size != personMediaIndex.size
                        allPeople = snapshot.people
                        hiddenPeople = snapshot.hiddenPeople
                        pendingSuggestions = snapshot.suggestions
                        personMediaIndex = snapshot.mediaIndex
                        lastAppliedStoreVersion = maxOf(snapshot.version, versionBefore)
                        lastAppliedMediaSignature = sig
                        if (changed || forceRefresh) dataRefreshTick++
                    }
                } while (pendingReloadDirty.getAndSet(false) && request == reloadGeneration.get())
            } finally {
                activeReloadJob.compareAndSet(coroutineContext[Job], null)
            }
        }
        val prev = activeReloadJob.getAndSet(job)
        if (forceRefresh) {
            prev?.cancel()
        }
        job.start()
    }

    LaunchedEffect(isVisible, initialPersonId) {
        if (isVisible && initialPersonId != null) {
            selectedPersonId = initialPersonId
        }
    }

    LaunchedEffect(selectedEngineId) {
        if (initialPersonId == null) {
            selectedPersonId = null
        }
        activeTab = PeopleTab.HOME
    }

    val needsNamedPrototypes = assignTargetFace != null
    LaunchedEffect(needsNamedPrototypes, selectedEngineId, dataRefreshTick, restoreVersion) {
        if (!needsNamedPrototypes) return@LaunchedEffect
        val engineId = selectedEngineId
        namedPrototypes = withContext(Dispatchers.IO) {
            store.getNamedPersonCentroids(engineId = engineId)
        }
    }

    LaunchedEffect(activeTab, selectedEngineId, dataRefreshTick, restoreVersion) {
        if (activeTab != PeopleTab.HISTORY) return@LaunchedEffect
        val engineId = selectedEngineId
        correctionHistory = withContext(Dispatchers.IO) {
            store.getCorrectionHistory(engineId = engineId, includeReverted = true)
        }
    }

    LaunchedEffect(selectedPersonId, selectedEngineId, photoByUri, dataRefreshTick, restoreVersion) {
        val id = selectedPersonId
        if (id == null) {
            personFaces = emptyList()
            personClusters = emptyList()
            hasLoadedPersonFaces = false
            return@LaunchedEffect
        }
        val (faces, clusters) = withContext(Dispatchers.IO) {
            val loadedFaces = store.facesForCluster(id, selectedEngineId, includeEmbeddings = false)
                .filter { it.mediaUri in photoByUri }
            val loadedClusters = store.clustersForPerson(id, selectedEngineId)
            loadedFaces to loadedClusters
        }
        personFaces = faces
        personClusters = clusters
        hasLoadedPersonFaces = true
    }

    // Load O(N^2) duplicate-person suggestions lazily only when inspecting a person detail view.
    LaunchedEffect(selectedPersonId != null, selectedEngineId, dataRefreshTick, restoreVersion) {
        if (selectedPersonId == null) return@LaunchedEffect
        if (FaceProcessingCoordinator.isBusy(context)) return@LaunchedEffect
        val engineId = selectedEngineId
        val loadedDuplicates = withContext(Dispatchers.IO) {
            runCatching {
                store.findDuplicatePersonSuggestions(
                    engineId = engineId,
                    maxCosineDistance = 0.48f,
                    limit = 60
                )
            }.getOrDefault(duplicateSuggestions)
        }
        if (engineId == selectedEngineId) {
            duplicateSuggestions = loadedDuplicates
        }
    }

    // Defer GPS cache reads and reverse-geocoding until the user actually searches or filters by location.
    val needsLocationIndex = isVisible && (
        showLocationPickerSheet ||
            selectedLocationFilter != null ||
            detailLocationFilter != null ||
            searchQuery.isNotBlank() ||
            detailSearchQuery.isNotBlank()
        )
    LaunchedEffect(needsLocationIndex, photoByUri, personMediaIndex.size) {
        if (!needsLocationIndex) return@LaunchedEffect
        isLoadingLocations = true
        try {
            val resolved = withContext(Dispatchers.IO) {
                val indexedUris = buildSet {
                    personMediaIndex.values.forEach { addAll(it.mediaUris) }
                }
                val candidateUris = if (indexedUris.isNotEmpty()) {
                    indexedUris.filter { it in photoByUri }
                } else {
                    photoByUri.keys.toList()
                }
                if (candidateUris.isEmpty()) return@withContext emptyMap<String, String>()

                PlaceLocationResolver.hydrateFromDisk(context.applicationContext)
                val customPlaceStore = com.amresalehin.emregallery.gallery.map.CustomPlaceStore.getInstance(context.applicationContext)
                val map = LinkedHashMap<String, String>()
                for (uri in candidateUris) {
                    PlaceLocationResolver.getCachedPlace(uri)?.let { map[uri] = it }
                }
                val cachedGps = runCatching { locationCache.loadAll() }.getOrDefault(emptyMap())
                var uncachedLookups = 0
                val maxUncachedLookups = 25
                for (uri in candidateUris) {
                    val point = cachedGps[uri]?.point ?: continue
                    // Prefer user-defined custom places so they behave identically to reverse-geocoded places.
                    val customMatch = customPlaceStore.findMatchingPlace(point.latitude, point.longitude)?.name
                    if (!customMatch.isNullOrBlank()) {
                        map[uri] = customMatch
                        continue
                    }
                    if (uri in map) continue
                    val isBucketCached = PlaceLocationResolver.hasCachedBucket(
                        point.latitude,
                        point.longitude
                    )
                    if (!isBucketCached) {
                        if (uncachedLookups >= maxUncachedLookups) continue
                        uncachedLookups++
                    }
                    val place = PlaceLocationResolver.resolvePlace(
                        context = context.applicationContext,
                        uri = uri,
                        lat = point.latitude,
                        lon = point.longitude
                    )
                    if (!place.isNullOrBlank()) {
                        map[uri] = place
                    }
                }
                map
            }
            if (resolved.isNotEmpty()) {
                placeByUri = resolved
            }
        } finally {
            isLoadingLocations = false
        }
    }

    LaunchedEffect(selectedEngineId, mediaSignature, isVisible, restoreVersion) {
        if (!isVisible) return@LaunchedEffect
        val currentVersion = FaceStoreEvents.currentVersion()
        val cached = store.getCachedPeopleScreenSnapshot(selectedEngineId)
        if (cached != null && (cached.mediaSignature == mediaSignature || allPeople.isEmpty() || personMediaIndex.isEmpty())) {
            allPeople = cached.people
            hiddenPeople = cached.hiddenPeople
            pendingSuggestions = cached.suggestions
            personMediaIndex = cached.mediaIndex
            lastAppliedStoreVersion = cached.version
            lastAppliedMediaSignature = cached.mediaSignature
        }
        kotlinx.coroutines.coroutineScope {
            // Observe StateFlow version so mutations while off-screen or during bursts are never lost.
            launch {
                FaceStoreEvents.versionFlow
                    .debounce { if (FaceProcessingCoordinator.isBusy(context)) 900L else 120L }
                    .collectLatest { version ->
                        if (version != lastAppliedStoreVersion || mediaSignature != lastAppliedMediaSignature) {
                            reload(forceRefresh = false)
                        }
                    }
            }
            launch {
                var wasBusy = FaceProcessingCoordinator.isProcessingActive.value
                FaceProcessingCoordinator.isProcessingActive.collect { active ->
                    if (wasBusy && !active) {
                        reload(forceRefresh = true)
                    }
                    wasBusy = active
                }
            }
            if (lastAppliedStoreVersion != currentVersion ||
                lastAppliedMediaSignature != mediaSignature
            ) {
                reload(forceRefresh = false)
            }
        }
    }

    val hasLoadedMediaIndex = lastAppliedMediaSignature != Int.MIN_VALUE
    val visiblePeople = remember(
        allPeople,
        personMediaIndex,
        photoByUri,
        hasLoadedMediaIndex,
        isMediaCatalogReady
    ) {
        resolveVisiblePeopleSummaries(
            allPeople = allPeople,
            personMediaIndex = personMediaIndex,
            availableUris = photoByUri.keys,
            hasLoadedMediaIndex = hasLoadedMediaIndex,
            isMediaCatalogReady = isMediaCatalogReady
        ).sortedWith(compareByDescending<PersonSummary> { it.faceCount }
            .thenBy { it.displayName.lowercase(Locale.getDefault()) })
    }

    val selectedPerson = remember(visiblePeople, allPeople, hiddenPeople, selectedPersonId, personFaces, selectedEngineId) {
        selectedPersonId?.let { id ->
            visiblePeople.firstOrNull { it.id == id }
                ?: allPeople.firstOrNull { it.id == id }
                ?: hiddenPeople.firstOrNull { it.id == id }
                ?: PersonSummary(
                    id = id,
                    displayName = "",
                    isNamed = false,
                    faceCount = personFaces.size,
                    sampleUri = personFaces.firstOrNull()?.mediaUri,
                    engineId = selectedEngineId
                )
        }
    }

    val knownPlaces = remember(placeByUri) { placeByUri.values.toSet() }
    val peopleById = remember(allPeople, visiblePeople) {
        buildMap {
            allPeople.forEach { put(it.id, it) }
            visiblePeople.forEach { put(it.id, it) }
        }
    }

    val parsedMainSearch = remember(searchQuery, visiblePeople, knownPlaces) {
        PeopleSearchEngine.parseQuery(
            rawQuery = searchQuery,
            people = visiblePeople,
            knownPlaces = knownPlaces
        )
    }

    val isMainPhotoSearchActive = remember(
        selectedPeopleFilterIds,
        selectedLocationFilter,
        selectedDateRangeFilter,
        parsedMainSearch
    ) {
        selectedPeopleFilterIds.isNotEmpty() ||
            !selectedLocationFilter.isNullOrBlank() ||
            selectedDateRangeFilter != null ||
            parsedMainSearch.triggersPhotoSearch
    }

    val activeMainPeopleIds = remember(selectedPeopleFilterIds, parsedMainSearch, isMainPhotoSearchActive) {
        if (!isMainPhotoSearchActive) emptyList()
        else (selectedPeopleFilterIds + parsedMainSearch.matchedPeople.map { it.id }).distinct()
    }
    val activeMainPeopleSummaries = remember(activeMainPeopleIds, peopleById) {
        activeMainPeopleIds.mapNotNull { peopleById[it] }
    }
    val activeMainLocation = remember(selectedLocationFilter, parsedMainSearch) {
        selectedLocationFilter?.trim()?.takeIf { it.isNotEmpty() } ?: parsedMainSearch.locationQuery
    }
    val activeMainDateRangeMillis = remember(selectedDateRangeFilter, parsedMainSearch) {
        selectedDateRangeFilter?.toMillisRange() ?: parsedMainSearch.dateRangeMillis
    }
    val activeMainDateRangeLabel = remember(selectedDateRangeFilter, parsedMainSearch) {
        selectedDateRangeFilter?.label ?: parsedMainSearch.dateRangeLabel
    }

    val mainSearchMedia by produceState<List<MediaItem>>(
        initialValue = emptyList(),
        isMainPhotoSearchActive,
        photoByUri,
        personMediaIndex,
        placeByUri,
        activeMainPeopleIds,
        activeMainLocation,
        activeMainDateRangeMillis,
        selectedEngineId
    ) {
        if (!isMainPhotoSearchActive) {
            value = emptyList()
        } else {
            if (searchQuery.isNotBlank()) {
                delay(50L)
            }
            value = withContext(Dispatchers.Default) {
                PeopleSearchEngine.filterPeoplePhotos(
                    photoByUri = photoByUri,
                    personMediaIndex = personMediaIndex,
                    placeByUri = placeByUri,
                    selectedPersonIds = activeMainPeopleIds,
                    locationQuery = activeMainLocation,
                    dateRangeMillis = activeMainDateRangeMillis
                )
            }
        }
    }

    val mainSearchListState = rememberLazyListState()
    val mainSearchGroupedRows by produceState<List<Pair<DayGroup, List<List<MediaItem>>>>>(
        initialValue = emptyList(),
        mainSearchMedia,
        gridColumns,
        gridStyle
    ) {
        value = if (mainSearchMedia.isEmpty()) {
            emptyList()
        } else {
            withContext(Dispatchers.Default) {
                val groups = groupMediaBy(mainSearchMedia, "day", "name_asc")
                val normStyle = normalizeHomeGridStyle(gridStyle)
                buildGroupedRows(
                    groups = groups,
                    columns = gridColumns.coerceIn(1, 6),
                    isTrueMosaic = (normStyle == "mosaic")
                )
            }
        }
    }
    val mainSearchViewerOrderedMedia = remember(mainSearchGroupedRows) {
        flattenHomeGridRows(mainSearchGroupedRows)
    }

    val categoryFilteredPeople = remember(visiblePeople, selectedCategory) {
        when (selectedCategory) {
            "people" -> visiblePeople.filterNot { it.isPet }
            "pets" -> visiblePeople.filter { it.isPet }
            else -> visiblePeople
        }
    }
    val matchingPeople = remember(categoryFilteredPeople, searchQuery) {
        if (searchQuery.isBlank()) categoryFilteredPeople
        else PeopleSearchEngine.filterPeopleByName(categoryFilteredPeople, searchQuery)
    }

    val sortedMatchingPeople = remember(matchingPeople, peopleSortBy, peopleSortDirection) {
        sortPeopleSummaries(matchingPeople, peopleSortBy, peopleSortDirection)
    }
    val peopleInitialGroups = remember(
        sortedMatchingPeople,
        peopleGroupByInitials,
        peopleSortBy,
        peopleSortDirection
    ) {
        if (peopleGroupByInitials) {
            groupPeopleByInitial(sortedMatchingPeople, peopleSortBy, peopleSortDirection)
        } else {
            emptyList()
        }
    }
    val peopleScrollbarSections = remember(peopleGroupByInitials, peopleInitialGroups) {
        if (peopleGroupByInitials) {
            buildPeopleGroupFastScrollSections(peopleInitialGroups)
        } else {
            emptyList()
        }
    }
    val peopleScrollbarPreviewSections = remember(
        sortedMatchingPeople,
        peopleGroupByInitials,
        peopleInitialGroups,
        peopleSortBy
    ) {
        buildPeopleSortPreviewSections(
            people = sortedMatchingPeople,
            groupedByInitials = peopleGroupByInitials,
            initialGroups = peopleInitialGroups,
            sortBy = peopleSortBy
        )
    }

    // Prefer cached personMediaIndex URIs so arriving personFaces SQLite reads never trigger
    // a redundant full media/grid rebuild when the index already has this person's photos.
    val indexedPersonUris = remember(selectedPersonId, personMediaIndex) {
        selectedPersonId?.let { id -> personMediaIndex[id]?.mediaUris }.orEmpty()
    }
    val fallbackPersonUris = remember(selectedPersonId, indexedPersonUris.isEmpty(), personFaces) {
        if (selectedPersonId != null && indexedPersonUris.isEmpty()) {
            personFaces.mapTo(LinkedHashSet()) { it.mediaUri }
        } else {
            emptySet()
        }
    }
    val activePersonUris = if (indexedPersonUris.isNotEmpty()) indexedPersonUris else fallbackPersonUris
    val allPersonMedia = remember(selectedPersonId, photoByUri, activePersonUris) {
        if (selectedPersonId == null || activePersonUris.isEmpty()) emptyList()
        else activePersonUris.mapNotNull { photoByUri[it] }
    }

    val detailKnownPlaces = remember(allPersonMedia, placeByUri, detailSearchQuery.isNotBlank()) {
        if (detailSearchQuery.isBlank() || allPersonMedia.isEmpty()) emptyList()
        else PeopleSearchEngine.buildLocationOptions(allPersonMedia, placeByUri)
    }
    val detailOtherPeople = remember(visiblePeople, selectedPersonId) {
        visiblePeople.filter { it.id != selectedPersonId }
    }
    val parsedDetailSearch = remember(detailSearchQuery, detailOtherPeople, detailKnownPlaces) {
        PeopleSearchEngine.parseQuery(
            rawQuery = detailSearchQuery,
            people = detailOtherPeople,
            knownPlaces = detailKnownPlaces.map { it.name }.toSet()
        )
    }
    val activeDetailCoPersonIds = remember(detailCoPersonIds, parsedDetailSearch) {
        (detailCoPersonIds + parsedDetailSearch.matchedPeople.map { it.id }).distinct()
    }
    val activeDetailCoPeopleSummaries = remember(activeDetailCoPersonIds, peopleById) {
        activeDetailCoPersonIds.mapNotNull { peopleById[it] }
    }
    val activeDetailLocation = remember(detailLocationFilter, parsedDetailSearch) {
        detailLocationFilter?.trim()?.takeIf { it.isNotEmpty() }
            ?: parsedDetailSearch.locationQuery
            ?: parsedDetailSearch.remainingText.takeIf { it.isNotBlank() }
    }
    val activeDetailDateRangeMillis = remember(detailDateRangeFilter, parsedDetailSearch) {
        detailDateRangeFilter?.toMillisRange() ?: parsedDetailSearch.dateRangeMillis
    }
    val activeDetailDateRangeLabel = remember(detailDateRangeFilter, parsedDetailSearch) {
        detailDateRangeFilter?.label ?: parsedDetailSearch.dateRangeLabel
    }
    val hasActiveDetailFilters = remember(
        detailSearchQuery,
        detailCoPersonIds,
        detailLocationFilter,
        detailDateRangeFilter
    ) {
        detailSearchQuery.isNotBlank() ||
            detailCoPersonIds.isNotEmpty() ||
            !detailLocationFilter.isNullOrBlank() ||
            detailDateRangeFilter != null
    }

    // Only run async filtering when filters are active; unfiltered person detail resolves on frame 0.
    val filteredDetailMedia by produceState<List<MediaItem>>(
        initialValue = emptyList(),
        selectedPersonId,
        hasActiveDetailFilters,
        photoByUri,
        personMediaIndex,
        placeByUri,
        activeDetailCoPersonIds,
        activeDetailLocation,
        activeDetailDateRangeMillis,
        fallbackPersonUris
    ) {
        val anchorId = selectedPersonId
        if (anchorId == null || !hasActiveDetailFilters) {
            value = emptyList()
        } else {
            if (detailSearchQuery.isNotBlank()) {
                delay(50L)
            }
            value = withContext(Dispatchers.Default) {
                PeopleSearchEngine.filterPeoplePhotos(
                    photoByUri = photoByUri,
                    personMediaIndex = personMediaIndex,
                    placeByUri = placeByUri,
                    selectedPersonIds = listOf(anchorId) + activeDetailCoPersonIds,
                    locationQuery = activeDetailLocation,
                    dateRangeMillis = activeDetailDateRangeMillis,
                    fallbackUriLookup = { id ->
                        if (id == anchorId) fallbackPersonUris else emptySet()
                    }
                )
            }
        }
    }
    val detailBaseMedia = if (!hasActiveDetailFilters) allPersonMedia else filteredDetailMedia

    val detailYearGroups by produceState<List<PersonYearGroup>>(
        initialValue = emptyList(),
        detailBaseMedia
    ) {
        value = if (detailBaseMedia.isEmpty()) {
            emptyList()
        } else {
            withContext(Dispatchers.Default) {
                PeopleSearchEngine.groupPersonMediaByYear(detailBaseMedia)
            }
        }
    }
    LaunchedEffect(detailYearGroups, selectedDetailYear) {
        val yr = selectedDetailYear
        if (yr != null && detailYearGroups.isNotEmpty() && detailYearGroups.none { it.year == yr }) {
            selectedDetailYear = null
            if (personDetailTab == PersonDetailTab.YEARS) {
                personDetailTab = PersonDetailTab.ALL
            }
        }
    }
    val detailMedia = when (personDetailTab) {
        PersonDetailTab.HIGHLIGHTS -> remember(detailBaseMedia, personFaces) {
            PeopleSearchEngine.buildPersonHighlights(detailBaseMedia, personFaces)
        }
        PersonDetailTab.YEARS -> remember(detailBaseMedia, selectedDetailYear, detailYearGroups) {
            val yr = selectedDetailYear
            if (yr != null) detailYearGroups.firstOrNull { it.year == yr }?.media.orEmpty()
            else detailBaseMedia
        }
        PersonDetailTab.ALL -> detailBaseMedia
    }

    var detailPinchGridColumns by remember {
        mutableIntStateOf(gridColumns.coerceIn(1, 6))
    }
    LaunchedEffect(gridColumns) {
        detailPinchGridColumns = gridColumns.coerceIn(1, 6)
    }
    var detailGridStyle by remember(gridStyle) {
        mutableStateOf(normalizeHomeGridStyle(gridStyle))
    }
    var detailSortOrder by remember { mutableStateOf("date_taken_desc") }
    var detailGroupBy by remember { mutableStateOf("day") }
    var detailFolderSortOrder by remember { mutableStateOf("name_asc") }
    var detailListView by remember { mutableStateOf(false) }
    var showPersonDetailViewOptions by remember(selectedPersonId) { mutableStateOf(false) }

    val normalizedDetailGridStyle = normalizeHomeGridStyle(detailGridStyle)
    val isDetailTrueMosaic = normalizedDetailGridStyle == "mosaic"

    val detailListState = remember(selectedPersonId) { LazyListState() }
    val showPersonDetailFilterRow = rememberAutoHideFilterRow(
        listState = detailListState,
        enabled = selectedPersonId != null,
        resetKey = selectedPersonId
    )
    val collapsedDayLabels = remember(selectedPersonId) { mutableStateListOf<String>() }

    fun computeDetailGroupedRows(items: List<MediaItem>): List<Pair<DayGroup, List<List<MediaItem>>>> {
        if (items.isEmpty()) return emptyList()
        val sorted = when (detailSortOrder) {
            "date_asc", "date_taken_asc" -> items.sortedWith(
                compareBy({ if (it.dateTakenMillis > 0) it.dateTakenMillis else it.dateAddedSeconds * 1000L }, { it.id })
            )
            "date_added_asc" -> items.sortedWith(compareBy({ it.dateAddedSeconds * 1000L }, { it.id }))
            "date_added_desc" -> items.sortedWith(compareByDescending<MediaItem> { it.dateAddedSeconds * 1000L }.thenBy { it.id })
            "name_asc" -> items.sortedWith(compareBy({ it.name.lowercase(Locale.getDefault()) }, { it.id }))
            "name_desc" -> items.sortedWith(compareByDescending<MediaItem> { it.name.lowercase(Locale.getDefault()) }.thenBy { it.id })
            "size_asc" -> items.sortedWith(compareBy<MediaItem> { it.sizeBytes }.thenBy { it.id })
            "size_desc" -> items.sortedWith(compareByDescending<MediaItem> { it.sizeBytes }.thenBy { it.id })
            "random" -> com.amresalehin.emregallery.core.catalog.RandomSortOrder.sortMedia(items)
            else -> items.sortedWith(
                compareByDescending<MediaItem> { if (it.dateTakenMillis > 0) it.dateTakenMillis else it.dateAddedSeconds * 1000L }.thenBy { it.id }
            )
        }
        val groups = groupMediaBy(sorted, detailGroupBy, detailFolderSortOrder)
        return if (detailListView) {
            groups.map { group -> group to emptyList() }
        } else {
            buildGroupedRows(
                groups = groups,
                columns = detailPinchGridColumns,
                isTrueMosaic = isDetailTrueMosaic
            )
        }
    }

    // Build rows synchronously on frame 0 for typical person sizes (<= 500 items); offload larger
    // collections to a single background pass without an intermediate blank hop.
    val useSyncDetailGrouping = detailMedia.size <= 500
    val syncDetailGroupedRows = remember(
        useSyncDetailGrouping,
        detailMedia,
        detailSortOrder,
        detailGroupBy,
        detailFolderSortOrder,
        detailPinchGridColumns,
        isDetailTrueMosaic,
        detailListView
    ) {
        if (useSyncDetailGrouping) computeDetailGroupedRows(detailMedia) else emptyList()
    }
    val asyncDetailGroupedRows by produceState<List<Pair<DayGroup, List<List<MediaItem>>>>>(
        initialValue = emptyList(),
        useSyncDetailGrouping,
        detailMedia,
        detailSortOrder,
        detailGroupBy,
        detailFolderSortOrder,
        detailPinchGridColumns,
        isDetailTrueMosaic,
        detailListView
    ) {
        value = if (useSyncDetailGrouping || detailMedia.isEmpty()) {
            emptyList()
        } else {
            withContext(Dispatchers.Default) {
                computeDetailGroupedRows(detailMedia)
            }
        }
    }
    val detailGroupedRows = if (useSyncDetailGrouping) syncDetailGroupedRows else asyncDetailGroupedRows
    val detailViewerOrderedMedia = remember(detailGroupedRows, detailListView) {
        if (detailListView) {
            detailGroupedRows.flatMap { (group, _) -> group.items }
        } else {
            flattenHomeGridRows(detailGroupedRows)
        }
    }
    val collapsedLabelSet by remember(collapsedDayLabels) {
        derivedStateOf { collapsedDayLabels.toSet() }
    }
    val detailLeadingCount = if (selectedPerson != null) 1 else 0
    val detailScrollbarSections by produceState<List<FastScrollSection>>(
        initialValue = emptyList(),
        detailGroupedRows,
        detailGroupBy,
        detailListView,
        collapsedLabelSet,
        detailLeadingCount
    ) {
        value = withContext(Dispatchers.Default) {
            buildFastScrollSections(
                groupedRows = detailGroupedRows,
                groupBy = detailGroupBy,
                listMode = detailListView,
                leadingItemCount = detailLeadingCount,
                collapsedGroupLabels = collapsedLabelSet
            )
        }
    }
    val detailScrollbarPreviewSections by produceState<List<FastScrollSection>>(
        initialValue = emptyList(),
        detailGroupedRows,
        detailSortOrder,
        detailListView,
        collapsedLabelSet,
        detailLeadingCount
    ) {
        value = withContext(Dispatchers.Default) {
            buildFastScrollSortPreviewSections(
                groupedRows = detailGroupedRows,
                sortOrder = detailSortOrder,
                listMode = detailListView,
                leadingItemCount = detailLeadingCount,
                collapsedGroupLabels = collapsedLabelSet
            )
        }
    }

    fun handleHomeTopBarBack() {
        if (isMainSearchFocused || searchQuery.isNotEmpty() || isMainPhotoSearchActive) {
            searchQuery = ""
            selectedPeopleFilterIds = emptyList()
            selectedLocationFilter = null
            selectedDateRangeFilter = null
            isMainSearchFocused = false
            focusManager.clearFocus()
            keyboardController?.hide()
        } else {
            onBack()
        }
    }

    fun handleDetailTopBarBack() {
        if (isDetailSearchFocused || hasActiveDetailFilters) {
            detailSearchQuery = ""
            detailCoPersonIds = emptyList()
            detailLocationFilter = null
            detailDateRangeFilter = null
            isDetailSearchFocused = false
            focusManager.clearFocus()
            keyboardController?.hide()
        } else if (initialPersonId != null && selectedPersonId == initialPersonId) {
            onBack()
        } else {
            selectedPersonId = null
        }
    }

    BackHandler(
        enabled = shouldInterceptPeopleBack(
            isVisible = isVisible,
            isBulkManagingPersonFaces = isBulkManagingPersonFaces,
            selectedPersonId = selectedPersonId,
            initialPersonId = initialPersonId,
            isDetailSearchFocused = isDetailSearchFocused,
            hasActiveDetailFilters = hasActiveDetailFilters,
            activeTab = activeTab,
            isMainSearchFocused = isMainSearchFocused,
            searchQuery = searchQuery,
            isMainPhotoSearchActive = isMainPhotoSearchActive
        )
    ) {
        focusManager.clearFocus()
        keyboardController?.hide()
        when {
            isBulkManagingPersonFaces -> {
                isBulkManagingPersonFaces = false
            }
            selectedPersonId != null -> {
                handleDetailTopBarBack()
            }
            activeTab != PeopleTab.HOME -> {
                activeTab = PeopleTab.HOME
            }
            isMainSearchFocused || searchQuery.isNotEmpty() || isMainPhotoSearchActive -> {
                handleHomeTopBarBack()
            }
        }
    }

    val catalogSelectionMode = selectedCatalogPersonIds.isNotEmpty() &&
        selectedPersonId == null &&
        activeTab == PeopleTab.HOME &&
        !isMainPhotoSearchActive

    LaunchedEffect(visiblePeople, selectedPersonId, activeTab, isMainPhotoSearchActive) {
        if (selectedCatalogPersonIds.isNotEmpty()) {
            if (selectedPersonId != null || activeTab != PeopleTab.HOME || isMainPhotoSearchActive) {
                selectedCatalogPersonIds = emptySet()
            } else {
                val validIds = visiblePeople.mapTo(HashSet(visiblePeople.size)) { it.id }
                val pruned = selectedCatalogPersonIds.filterTo(LinkedHashSet()) { it in validIds }
                if (pruned.size != selectedCatalogPersonIds.size) {
                    selectedCatalogPersonIds = pruned
                }
            }
        }
    }

    BackHandler(enabled = isVisible && catalogSelectionMode) {
        selectedCatalogPersonIds = emptySet()
    }

    val showPeopleBottomBar = selectedPersonId == null && !isBulkManagingPersonFaces

    Box(modifier = Modifier.fillMaxSize()) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        if (selectedPersonId == null && activeTab == PeopleTab.HIDDEN) {
            val hiddenPullRefreshState = rememberPullToRefreshState()
            val effectiveHiddenRefreshing = isRefreshing || isLocalPullRefreshing
            PullToRefreshBox(
                isRefreshing = effectiveHiddenRefreshing,
                onRefresh = {
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                    isLocalPullRefreshing = true
                    onRefresh?.invoke()
                    reload(forceRefresh = true)
                    reloadScope.launch {
                        kotlinx.coroutines.delay(550L)
                        isLocalPullRefreshing = false
                    }
                },
                modifier = Modifier.fillMaxSize(),
                state = hiddenPullRefreshState,
                indicator = {
                    PullToRefreshDefaults.Indicator(
                        state = hiddenPullRefreshState,
                        isRefreshing = effectiveHiddenRefreshing,
                        modifier = Modifier.align(Alignment.TopCenter)
                    )
                }
            ) {
            HiddenPeopleManagementView(
                hiddenPeople = hiddenPeople,
                onBack = { activeTab = PeopleTab.HOME },
                onInspectPerson = { person ->
                    selectedPersonId = person.id
                },
                onRestorePerson = { person ->
                    reloadScope.launch {
                        withContext(Dispatchers.IO) {
                            store.setPersonHidden(person.id, false)
                        }
                        reload(forceRefresh = true)
                        snackbarHostState.currentSnackbarData?.dismiss()
                        val res = snackbarHostState.showSnackbar(
                            message = "Restored",
                            actionLabel = "Undo",
                            duration = SnackbarDuration.Short
                        )
                        if (res == SnackbarResult.ActionPerformed) {
                            withContext(Dispatchers.IO) {
                                store.setPersonHidden(person.id, true)
                            }
                            reload(forceRefresh = true)
                        }
                    }
                },
                onRestoreAll = {
                    val ids = hiddenPeople.map { it.id }
                    reloadScope.launch {
                        withContext(Dispatchers.IO) {
                            ids.forEach { id -> store.setPersonHidden(id, false) }
                        }
                        reload(forceRefresh = true)
                        if (ids.isNotEmpty()) {
                            snackbarHostState.currentSnackbarData?.dismiss()
                            val res = snackbarHostState.showSnackbar(
                                message = "Restored ${ids.size} people",
                                actionLabel = "Undo",
                                duration = SnackbarDuration.Short
                            )
                            if (res == SnackbarResult.ActionPerformed) {
                                withContext(Dispatchers.IO) {
                                    ids.forEach { id -> store.setPersonHidden(id, true) }
                                }
                                reload(forceRefresh = true)
                            }
                        }
                    }
                },
                onRestoreSelected = { targets ->
                    val ids = targets.map { it.id }
                    reloadScope.launch {
                        withContext(Dispatchers.IO) {
                            ids.forEach { id -> store.setPersonHidden(id, false) }
                        }
                        reload(forceRefresh = true)
                        if (ids.isNotEmpty()) {
                            snackbarHostState.currentSnackbarData?.dismiss()
                            val res = snackbarHostState.showSnackbar(
                                message = if (ids.size == 1) "Restored" else "Restored ${ids.size} people",
                                actionLabel = "Undo",
                                duration = SnackbarDuration.Short
                            )
                            if (res == SnackbarResult.ActionPerformed) {
                                withContext(Dispatchers.IO) {
                                    ids.forEach { id -> store.setPersonHidden(id, true) }
                                }
                                reload(forceRefresh = true)
                            }
                        }
                    }
                },
                listState = hiddenListState,
                bottomContentPadding = PEOPLE_FLOATING_BAR_CLEARANCE
            )
            }
        } else if (selectedPersonId == null && activeTab == PeopleTab.HISTORY) {
            PeopleHistoryView(
                entries = correctionHistory,
                peopleById = peopleById,
                engineId = selectedEngineId,
                onBack = { activeTab = PeopleTab.HOME },
                onUndoEntry = { entry ->
                    reloadScope.launch {
                        val loaded = withContext(Dispatchers.IO) {
                            store.undoCorrectionById(entry.id)
                            store.getCorrectionHistory(engineId = selectedEngineId, includeReverted = true)
                        }
                        correctionHistory = loaded
                        reload(forceRefresh = true)
                        snackbarHostState.currentSnackbarData?.dismiss()
                        snackbarHostState.showSnackbar(
                            message = "Undone",
                            duration = SnackbarDuration.Short
                        )
                    }
                },
                onClearHistory = {
                    reloadScope.launch {
                        withContext(Dispatchers.IO) {
                            store.clearCorrectionHistory(engineId = selectedEngineId)
                        }
                        correctionHistory = emptyList()
                    }
                },
                listState = historyListState,
                bottomContentPadding = PEOPLE_FLOATING_BAR_CLEARANCE,
                isRefreshing = isRefreshing || isLocalPullRefreshing,
                onRefresh = {
                    isLocalPullRefreshing = true
                    onRefresh?.invoke()
                    reload(forceRefresh = true)
                    reloadScope.launch {
                        kotlinx.coroutines.delay(550L)
                        isLocalPullRefreshing = false
                    }
                }
            )
        } else if (selectedPersonId == null) {
            // Floating capsule search bar matching FavouritesScreen / BinScreen
            val visibleCatalogPersonIds = remember(sortedMatchingPeople) {
                sortedMatchingPeople.mapTo(LinkedHashSet()) { it.id }
            }
            val allVisiblePeopleSelected = visibleCatalogPersonIds.isNotEmpty() &&
                visibleCatalogPersonIds.all { it in selectedCatalogPersonIds }
            if (catalogSelectionMode) {
                CollectionSelectionTopBar(
                    selectedCount = selectedCatalogPersonIds.size,
                    allSelected = allVisiblePeopleSelected,
                    onClose = { selectedCatalogPersonIds = emptySet() },
                    onToggleSelectAll = {
                        selectedCatalogPersonIds = if (allVisiblePeopleSelected) {
                            selectedCatalogPersonIds - visibleCatalogPersonIds
                        } else {
                            selectedCatalogPersonIds + visibleCatalogPersonIds
                        }
                    },
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                )
            } else Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    tonalElevation = 4.dp,
                    shadowElevation = 8.dp,
                    border = BorderStroke(
                        1.dp,
                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .destinationTopBarEntrance(LocalViewerCoordinatedProgress.current)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = ::handleHomeTopBarBack,
                            modifier = Modifier.size(40.dp)
                        ) {
                            Icon(
                                Icons.Outlined.ArrowBack,
                                contentDescription = "Back",
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(20.dp)
                            )
                        }

                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 4.dp),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            if (searchQuery.isEmpty()) {
                                Text(
                                    "Search people",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            androidx.compose.foundation.text.BasicTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodyMedium.copy(
                                    color = MaterialTheme.colorScheme.onSurface
                                ),
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                keyboardActions = KeyboardActions(
                                    onSearch = {
                                        focusManager.clearFocus()
                                        keyboardController?.hide()
                                    }
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .onFocusChanged { isMainSearchFocused = it.isFocused }
                            )
                        }

                        if (searchQuery.isNotEmpty()) {
                            IconButton(
                                onClick = { searchQuery = "" },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    Icons.Outlined.Close,
                                    contentDescription = "Clear",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                        }

                        IconButton(
                            onClick = { showPeopleViewOptions = true },
                            modifier = Modifier.size(40.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.MoreVert,
                                contentDescription = "View options",
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }

            val isInitialPeopleLoad = allPeople.isEmpty() &&
                lastAppliedStoreVersion == -1L &&
                lastAppliedMediaSignature == Int.MIN_VALUE
            val peopleMainPullRefreshState = rememberPullToRefreshState()
            val effectiveMainRefreshing = isRefreshing || isLocalPullRefreshing
            PullToRefreshBox(
                isRefreshing = effectiveMainRefreshing,
                onRefresh = {
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                    isLocalPullRefreshing = true
                    onRefresh?.invoke()
                    reload(forceRefresh = true)
                    reloadScope.launch {
                        kotlinx.coroutines.delay(550L)
                        isLocalPullRefreshing = false
                    }
                },
                modifier = Modifier.fillMaxSize(),
                state = peopleMainPullRefreshState,
                indicator = {
                    PullToRefreshDefaults.Indicator(
                        state = peopleMainPullRefreshState,
                        isRefreshing = effectiveMainRefreshing,
                        modifier = Modifier.align(Alignment.TopCenter)
                    )
                }
            ) {
            PeopleMainBrowseContent(
                isMainPhotoSearchActive = isMainPhotoSearchActive,
                isInitialLoading = isInitialPeopleLoad,
                gridColumns = gridColumns,
                gridStyle = gridStyle,
                mainSearchListState = mainSearchListState,
                activeMainPeopleSummaries = activeMainPeopleSummaries,
                activeMainLocation = activeMainLocation,
                activeMainDateRangeLabel = activeMainDateRangeLabel,
                mainSearchMedia = mainSearchMedia,
                mainSearchGroupedRows = mainSearchGroupedRows,
                mainSearchViewerOrderedMedia = mainSearchViewerOrderedMedia,
                sortedMatchingPeople = sortedMatchingPeople,
                searchQuery = searchQuery,
                peopleGridState = peopleGridState,
                peopleGroupByInitials = peopleGroupByInitials,
                peopleInitialGroups = peopleInitialGroups,
                peopleScrollbarSections = peopleScrollbarSections,
                peopleScrollbarPreviewSections = peopleScrollbarPreviewSections,
                coroutineScope = reloadScope,
                onOpenMedia = onOpenMedia,
                onOpenPersonMedia = onOpenPersonMedia,
                onOpenIndexStatus = onOpenIndexStatus,
                onClearMainFilters = {
                    searchQuery = ""
                    selectedPeopleFilterIds = emptyList()
                    selectedLocationFilter = null
                    selectedDateRangeFilter = null
                },
                onClearSearchQuery = { searchQuery = "" },
                selectedPersonIds = selectedCatalogPersonIds,
                onLongClickPerson = { person ->
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                    selectedCatalogPersonIds = if (person.id in selectedCatalogPersonIds) {
                        selectedCatalogPersonIds - person.id
                    } else {
                        selectedCatalogPersonIds + person.id
                    }
                },
                onSelectPerson = { personId ->
                    if (catalogSelectionMode) {
                        selectedCatalogPersonIds = if (personId in selectedCatalogPersonIds) {
                            selectedCatalogPersonIds - personId
                        } else {
                            selectedCatalogPersonIds + personId
                        }
                    } else {
                        selectedPersonId = personId
                    }
                },
                bottomContentPadding = PEOPLE_FLOATING_BAR_CLEARANCE
            )
            }
        } else if (isBulkManagingPersonFaces && selectedPerson != null) {
            PersonBulkFaceManagerView(
                personName = if (selectedPerson.isNamed) selectedPerson.displayName else "Person",
                faces = personFaces,
                engineId = selectedEngineId,
                onExit = { isBulkManagingPersonFaces = false },
                onBulkReassign = { keys ->
                    facesToAssign = keys
                    assignExcludePersonId = selectedPerson.id
                    assignSourceMediaUri = null
                },
                onBulkSplit = { keys ->
                    facesToSplit = keys
                },
                onBulkRemove = { keys ->
                    val engId = selectedEngineId
                    isBulkManagingPersonFaces = false
                    reloadScope.launch(Dispatchers.IO) {
                        store.removeFacesFromPerson(keys, engineId = engId)
                        reload()
                    }
                }
            )
        } else {
            // Selected Person Own Page (Matching Image 2)
            var selectedDetailUris by remember(selectedPerson?.id) { mutableStateOf<Set<String>>(emptySet()) }
            val detailSelectionMode = selectedDetailUris.isNotEmpty()
            val detailSlideSelectionController = remember(selectedPerson?.id) { HomeSlideSelectionController() }
            val allDetailUris = remember(detailMedia) { detailMedia.mapTo(HashSet()) { it.uri } }
            val allDetailSelected = allDetailUris.isNotEmpty() && allDetailUris.all { it in selectedDetailUris }

            LaunchedEffect(allDetailUris) {
                if (selectedDetailUris.isNotEmpty()) {
                    val pruned = selectedDetailUris.intersect(allDetailUris)
                    if (pruned != selectedDetailUris) selectedDetailUris = pruned
                }
            }

            if (detailSelectionMode) {
                CollectionSelectionTopBar(
                    selectedCount = selectedDetailUris.size,
                    allSelected = allDetailSelected,
                    onClose = { selectedDetailUris = emptySet() },
                    onToggleSelectAll = {
                        selectedDetailUris = if (allDetailSelected) emptySet() else allDetailUris
                    },
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                )
            } else Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    tonalElevation = 4.dp,
                    shadowElevation = 8.dp,
                    border = BorderStroke(
                        1.dp,
                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .destinationTopBarEntrance(LocalViewerCoordinatedProgress.current)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = ::handleDetailTopBarBack,
                            modifier = Modifier.size(40.dp)
                        ) {
                            Icon(
                                Icons.Outlined.ArrowBack,
                                contentDescription = "Back",
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(20.dp)
                            )
                        }

                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 4.dp),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            if (detailSearchQuery.isEmpty()) {
                                Text(
                                    text = if (selectedPerson?.isNamed == true) "Search ${selectedPerson.displayName}" else "Search",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            androidx.compose.foundation.text.BasicTextField(
                                value = detailSearchQuery,
                                onValueChange = { detailSearchQuery = it },
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodyMedium.copy(
                                    color = MaterialTheme.colorScheme.onSurface
                                ),
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                keyboardActions = KeyboardActions(
                                    onSearch = {
                                        focusManager.clearFocus()
                                        keyboardController?.hide()
                                    }
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .onFocusChanged { isDetailSearchFocused = it.isFocused }
                            )
                        }

                        if (detailSearchQuery.isNotEmpty()) {
                            IconButton(
                                onClick = { detailSearchQuery = "" },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    Icons.Outlined.Close,
                                    contentDescription = "Clear",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                        }

                        IconButton(
                            onClick = { showPersonDetailViewOptions = true },
                            modifier = Modifier
                                .size(38.dp)
                                .testTag("person_detail_view_options_button")
                        ) {
                            Icon(
                                Icons.Outlined.Tune,
                                contentDescription = "View options",
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(20.dp)
                            )
                        }

                        Box {
                            IconButton(
                                onClick = { personMenuExpanded = true },
                                modifier = Modifier.size(38.dp)
                            ) {
                                Icon(
                                    Icons.Outlined.MoreVert,
                                    contentDescription = "Options",
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                    DropdownMenu(
                        expanded = personMenuExpanded,
                        onDismissRequest = { personMenuExpanded = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("Profile") },
                            leadingIcon = { Icon(Icons.Outlined.Person, contentDescription = null) },
                            onClick = {
                                personMenuExpanded = false
                                showPersonProfileSheet = true
                            }
                        )
                        DropdownMenuItem(
                            text = { Text(if (selectedPerson?.isPinned == true) "Unpin" else "Pin to top") },
                            leadingIcon = { Icon(Icons.Default.Star, contentDescription = null) },
                            onClick = {
                                personMenuExpanded = false
                                if (selectedPerson != null) {
                                    reloadScope.launch(Dispatchers.IO) {
                                        store.setPersonPinned(selectedPerson.id, !selectedPerson.isPinned)
                                        reload()
                                    }
                                }
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Select faces") },
                            leadingIcon = { Icon(Icons.Default.CheckBox, contentDescription = null) },
                            onClick = {
                                personMenuExpanded = false
                                isBulkManagingPersonFaces = true
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Split group") },
                            leadingIcon = { Icon(Icons.Default.CompareArrows, contentDescription = null) },
                            onClick = {
                                personMenuExpanded = false
                                showSplitPersonSheet = true
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Merge people") },
                            leadingIcon = { Icon(Icons.Default.MergeType, contentDescription = null) },
                            onClick = {
                                personMenuExpanded = false
                                mergeInitialIds = selectedPerson?.id?.let { listOf(it) }.orEmpty()
                                showMergeMultipleSheet = true
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("History") },
                            leadingIcon = { Icon(Icons.Default.History, contentDescription = null) },
                            onClick = {
                                personMenuExpanded = false
                                selectedPersonId = null
                                activeTab = PeopleTab.HISTORY
                            }
                        )
                        DropdownMenuItem(
                            text = { Text(if (selectedPerson?.isHidden == true) "Restore person" else "Hide person") },
                            leadingIcon = {
                                Icon(
                                    if (selectedPerson?.isHidden == true) Icons.Outlined.Visibility else Icons.Default.VisibilityOff,
                                    contentDescription = null
                                )
                            },
                            onClick = {
                                personMenuExpanded = false
                                if (selectedPerson != null) {
                                    reloadScope.launch(Dispatchers.IO) {
                                        store.setPersonHidden(selectedPerson.id, !selectedPerson.isHidden)
                                        reload()
                                    }
                                    if (!selectedPerson.isHidden) selectedPersonId = null
                                }
                            }
                        )
                    }
                }
                }
            }
            }

            AnimatedVisibility(
                visible = showPersonDetailFilterRow,
                enter = expandVertically(tween(180)) + fadeIn(tween(140)),
                exit = shrinkVertically(tween(180)) + fadeOut(tween(120))
            ) {
                PeopleSearchFilterRow(
                    selectedPeople = activeDetailCoPeopleSummaries,
                    selectedLocation = activeDetailLocation,
                    selectedDateRangeLabel = activeDetailDateRangeLabel,
                    isPersonDetailMode = true,
                    onOpenPeoplePicker = { showPeoplePickerSheet = true },
                    onOpenLocationPicker = { showLocationPickerSheet = true },
                    onOpenDateRangePicker = { showDateRangePickerSheet = true },
                    onClearPeople = {
                        if (detailCoPersonIds.isNotEmpty()) detailCoPersonIds = emptyList()
                        else detailSearchQuery = ""
                    },
                    onClearLocation = {
                        if (!detailLocationFilter.isNullOrBlank()) detailLocationFilter = null
                        else detailSearchQuery = ""
                    },
                    onClearDateRange = {
                        if (detailDateRangeFilter != null) detailDateRangeFilter = null
                        else detailSearchQuery = ""
                    },
                    onClearAll = {
                        detailSearchQuery = ""
                        detailCoPersonIds = emptyList()
                        detailLocationFilter = null
                        detailDateRangeFilter = null
                        personDetailTab = PersonDetailTab.ALL
                        selectedDetailYear = null
                    },
                    hasExtraActiveFilter = personDetailTab != PersonDetailTab.ALL,
                    extraPills = if (detailBaseMedia.size > 3) {
                        {
                            item(key = "tab_highlights") {
                                val isHighlights = personDetailTab == PersonDetailTab.HIGHLIGHTS
                                PeopleMinimalPill(
                                    label = "Highlights",
                                    selected = isHighlights,
                                    leadingIcon = Icons.Outlined.AutoAwesome,
                                    onClick = {
                                        personDetailTab = if (isHighlights) PersonDetailTab.ALL else PersonDetailTab.HIGHLIGHTS
                                        selectedDetailYear = null
                                    },
                                    onClear = if (isHighlights) {
                                        {
                                            personDetailTab = PersonDetailTab.ALL
                                            selectedDetailYear = null
                                        }
                                    } else null
                                )
                            }
                            if (detailYearGroups.size > 1) {
                                rowItems(detailYearGroups, key = { "yr_${it.year}" }) { group ->
                                    val isYearSelected = personDetailTab == PersonDetailTab.YEARS && selectedDetailYear == group.year
                                    PeopleMinimalPill(
                                        label = group.label,
                                        selected = isYearSelected,
                                        onClick = {
                                            if (isYearSelected) {
                                                personDetailTab = PersonDetailTab.ALL
                                                selectedDetailYear = null
                                            } else {
                                                personDetailTab = PersonDetailTab.YEARS
                                                selectedDetailYear = group.year
                                            }
                                        },
                                        onClear = if (isYearSelected) {
                                            {
                                                personDetailTab = PersonDetailTab.ALL
                                                selectedDetailYear = null
                                            }
                                        } else null
                                    )
                                }
                            }
                        }
                    } else null,
                    modifier = Modifier.padding(bottom = 4.dp)
                    )
                }

            val detailDensity = LocalDensity.current
            val detailFlingBehavior = rememberGalleryFlingBehavior()
            val initialDetailWidth = (LocalConfiguration.current.screenWidthDp.dp - 32.dp).coerceAtLeast(120.dp)
            var detailContainerWidth by remember(initialDetailWidth) { mutableStateOf(initialDetailWidth) }
            val currentDetailOnOpenPersonMedia by rememberUpdatedState(onOpenPersonMedia)
            val currentDetailOnOpenMedia by rememberUpdatedState(onOpenMedia)
            val currentDetailViewerOrderedMedia by rememberUpdatedState(detailViewerOrderedMedia)
            val stableDetailOpenHandler = remember {
                { clicked: MediaItem ->
                    val openWithList = currentDetailOnOpenPersonMedia
                    if (openWithList != null) {
                        openWithList(clicked, currentDetailViewerOrderedMedia)
                    } else {
                        currentDetailOnOpenMedia(clicked)
                    }
                }
            }

            LaunchedEffect(isVisible, detailListState) {
                if (!isVisible) {
                    UiResponsivenessCoordinator.setUiBusy("people_detail_scroll", false)
                    return@LaunchedEffect
                }
                snapshotFlow { detailListState.isScrollInProgress }
                    .distinctUntilChanged()
                    .collect { UiResponsivenessCoordinator.setUiBusy("people_detail_scroll", it) }
            }
            DisposableEffect(Unit) {
                onDispose { UiResponsivenessCoordinator.setUiBusy("people_detail_scroll", false) }
            }

            // Rolling RAM thumbnail prefetch for Person Detail photo grid (mirrors HomeScreen).
            val detailPrefetchRows = remember(detailGroupedRows) {
                detailGroupedRows.flatMap { (group, chunks) ->
                    chunks.map { row -> "person_day_${group.dayKey}_row_${row.first().uri}" to row }
                }
            }
            val detailPrefetchIndex = remember(detailPrefetchRows) {
                HashMap<String, Int>(detailPrefetchRows.size).apply {
                    detailPrefetchRows.forEachIndexed { idx, pair -> put(pair.first, idx) }
                }
            }
            LaunchedEffect(isVisible, detailListState, detailPrefetchRows, detailPrefetchIndex, context) {
                if (!isVisible || detailPrefetchRows.isEmpty()) return@LaunchedEffect
                val appContext = context.applicationContext
                val imageLoader = Coil.imageLoader(appContext)
                snapshotFlow {
                    val info = detailListState.layoutInfo.visibleItemsInfo
                    val lastKey = info.lastOrNull()?.key?.toString()
                    lastKey to detailListState.isScrollInProgress
                }.distinctUntilChanged().conflate().collect { (lastKey, _) ->
                    val anchorRow = lastKey?.let(detailPrefetchIndex::get)
                        ?: detailListState.layoutInfo.visibleItemsInfo
                            .mapNotNull { detailPrefetchIndex[it.key.toString()] }
                            .maxOrNull()
                        ?: return@collect
                    val startRow = (anchorRow + 1).coerceIn(0, detailPrefetchRows.size)
                    val endRow = (anchorRow + 7).coerceIn(0, detailPrefetchRows.size)
                    if (startRow >= endRow) return@collect
                    val hasVisible = com.amresalehin.emregallery.core.media.ThumbnailPrewarmManager.hasActiveVisibleRequests()
                    val candidates = detailPrefetchRows.subList(startRow, endRow)
                        .flatMap { it.second }
                        .filter { item ->
                            !ThumbnailUtils.isThumbnailInMemoryCache(appContext, item.uri) &&
                                (!hasVisible || com.amresalehin.emregallery.core.media.PreparedThumbnailCache.hasPreparedFileFast(appContext, item.uri))
                        }
                        .take(24)
                    if (candidates.isNotEmpty()) {
                        candidates.chunked(4).forEach { batch ->
                            coroutineScope {
                                batch.map { item ->
                                    async(Dispatchers.IO) {
                                        imageLoader.execute(
                                            ThumbnailUtils.buildThumbnailRequest(
                                                appContext,
                                                item.uri,
                                                isPrefetch = true
                                            )
                                        )
                                    }
                                }.awaitAll()
                            }
                        }
                    }
                }
            }

            SideEffect {
                detailSlideSelectionController.updateSelection(
                    selectedUris = selectedDetailUris,
                    onSelectionChange = { selectedDetailUris = it },
                    onTap = { clicked ->
                        if (selectedDetailUris.isNotEmpty()) {
                            selectedDetailUris = if (clicked.uri in selectedDetailUris) {
                                selectedDetailUris - clicked.uri
                            } else {
                                selectedDetailUris + clicked.uri
                            }
                        } else {
                            stableDetailOpenHandler(clicked)
                        }
                    },
                    orderedMedia = detailViewerOrderedMedia
                )
            }

            val detailPullRefreshState = rememberPullToRefreshState()
            val effectiveDetailRefreshing = isRefreshing || isLocalPullRefreshing
            PullToRefreshBox(
                isRefreshing = effectiveDetailRefreshing,
                onRefresh = {
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                    isLocalPullRefreshing = true
                    onRefresh?.invoke()
                    reload(forceRefresh = true)
                    reloadScope.launch {
                        kotlinx.coroutines.delay(550L)
                        isLocalPullRefreshing = false
                    }
                },
                modifier = Modifier.fillMaxSize(),
                state = detailPullRefreshState,
                indicator = {
                    PullToRefreshDefaults.Indicator(
                        state = detailPullRefreshState,
                        isRefreshing = effectiveDetailRefreshing,
                        modifier = Modifier.align(Alignment.TopCenter)
                    )
                }
            ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .onSizeChanged { size ->
                        if (size.width > 0) {
                            detailContainerWidth = (with(detailDensity) { size.width.toDp() } - 32.dp)
                                .coerceAtLeast(120.dp)
                        }
                    }
            ) {
                LazyColumn(
                    state = detailListState,
                    flingBehavior = detailFlingBehavior,
                    modifier = Modifier
                        .fillMaxSize()
                        .then(rememberSlideSelectionGestureModifier(detailSlideSelectionController, detailListState))
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                var accumulatedZoom = 1f
                                var pinchEngaged = false
                                do {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    val pressedCount = event.changes.count { it.pressed }
                                    if (pressedCount >= 2) {
                                        pinchEngaged = true
                                        val zoomChange = event.calculateZoom()
                                        event.changes.forEach { it.consume() }
                                        val step = computePinchGridStep(
                                            currentColumns = detailPinchGridColumns,
                                            accumulatedZoom = accumulatedZoom,
                                            zoomChange = zoomChange
                                        )
                                        accumulatedZoom = step.remainingZoom
                                        if (step.stepped) {
                                            detailPinchGridColumns = step.columns
                                        }
                                    } else if (pinchEngaged) {
                                        event.changes.forEach { it.consume() }
                                    }
                                } while (event.changes.any { it.pressed })
                            }
                        },
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 28.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    if (selectedPerson != null) {
                        item(
                            key = "person_profile_header_${selectedPerson.id}",
                            contentType = "person_profile_header"
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 4.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(contentAlignment = Alignment.BottomEnd) {
                                    PersonAvatar(person = selectedPerson, size = 90.dp)
                                    Surface(
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                                        border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.surface),
                                        modifier = Modifier
                                            .size(32.dp)
                                            .clickable { showAvatarPicker = true }
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = Icons.Default.PhotoCamera,
                                                contentDescription = "Pick avatar",
                                                tint = MaterialTheme.colorScheme.onSurface,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                }

                                Spacer(Modifier.width(18.dp))

                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            text = if (selectedPerson.isNamed) selectedPerson.displayName else "Add name",
                                            style = MaterialTheme.typography.titleLarge,
                                            fontWeight = FontWeight.Bold,
                                            color = if (selectedPerson.isNamed) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.primary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.clickable {
                                                renamePersonId = selectedPerson.id
                                                renameValue = if (selectedPerson.isNamed) selectedPerson.displayName else ""
                                            }
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        IconButton(
                                            onClick = {
                                                renamePersonId = selectedPerson.id
                                                renameValue = if (selectedPerson.isNamed) selectedPerson.displayName else ""
                                            },
                                            modifier = Modifier.size(32.dp)
                                        ) {
                                            Icon(
                                                Icons.Outlined.Edit,
                                                contentDescription = "Edit name",
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }

                                    val countText = if (hasActiveDetailFilters && detailMedia.size != allPersonMedia.size) {
                                        "${java.text.NumberFormat.getInstance().format(detailMedia.size)} of ${java.text.NumberFormat.getInstance().format(allPersonMedia.size)} photos"
                                    } else {
                                        "${java.text.NumberFormat.getInstance().format(detailMedia.size)} ${if (detailMedia.size == 1) "photo" else "photos"}"
                                    }
                                    val metaParts = buildList {
                                        add(countText)
                                        if (selectedPerson.isMe) add("Me")
                                        if (selectedPerson.isPet) add("Pet")
                                        if (selectedPerson.relationship.isNotBlank()) add(selectedPerson.relationship)
                                    }
                                    Text(
                                        text = metaParts.joinToString(" · "),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }

                    if (selectedPerson != null) {
                        val personDuplicateCandidates = duplicateSuggestions.mapNotNull { sug ->
                            val otherId = when (selectedPerson.id) {
                                sug.personAId -> sug.personBId
                                sug.personBId -> sug.personAId
                                else -> null
                            } ?: return@mapNotNull null
                            val otherPerson = peopleById[otherId] ?: return@mapNotNull null
                            sug to otherPerson
                        }
                        val personReviewSuggestions = pendingSuggestions.filter {
                            it.suggestedPersonId == selectedPerson.id
                        }
                        if (personDuplicateCandidates.isNotEmpty() || personReviewSuggestions.isNotEmpty()) {
                            item(
                                key = "person_suggestion_prompt_${selectedPerson.id}",
                                contentType = "person_suggestion_prompt"
                            ) {
                                PersonDetailSuggestionPromptCard(
                                    person = selectedPerson,
                                    duplicateCandidates = personDuplicateCandidates,
                                    reviewSuggestions = personReviewSuggestions,
                                    engineId = selectedEngineId,
                                    onMergeCandidate = { candidateId ->
                                        val targetId = selectedPerson.id
                                        reloadScope.launch {
                                            val snapshot = withContext(Dispatchers.IO) {
                                                store.mergePeopleWithUndoSnapshot(
                                                    listOf(candidateId),
                                                    targetId,
                                                    engineId = selectedEngineId
                                                )
                                            }
                                            reload()
                                            if (snapshot != null) {
                                                snackbarHostState.currentSnackbarData?.dismiss()
                                                val res = snackbarHostState.showSnackbar(
                                                    message = "Merged",
                                                    actionLabel = "Undo",
                                                    duration = SnackbarDuration.Short
                                                )
                                                if (res == SnackbarResult.ActionPerformed) {
                                                    withContext(Dispatchers.IO) {
                                                        val undone = snapshot.correctionHistoryId?.let {
                                                            store.undoCorrectionById(it)
                                                        } == true
                                                        if (!undone) {
                                                            store.undoMerge(snapshot)
                                                        }
                                                    }
                                                    reload(forceRefresh = true)
                                                }
                                            }
                                        }
                                    },
                                    onDismissDuplicate = { personAId, personBId ->
                                        reloadScope.launch(Dispatchers.IO) {
                                            store.dismissMergeSuggestion(
                                                personAId,
                                                personBId,
                                                engineId = selectedEngineId
                                            )
                                            reload()
                                        }
                                    },
                                    onAcceptReview = { suggestion ->
                                        pendingSuggestions = pendingSuggestions.filterNot { it.id == suggestion.id }
                                        reloadScope.launch(Dispatchers.IO) {
                                            store.acceptSuggestion(suggestion.id)
                                            reload()
                                        }
                                    },
                                    onRejectReview = { suggestion ->
                                        pendingSuggestions = pendingSuggestions.filterNot { it.id == suggestion.id }
                                        reloadScope.launch(Dispatchers.IO) {
                                            store.rejectSuggestion(suggestion.id)
                                            reload()
                                        }
                                    }
                                )
                            }
                        }
                    }

                    if (detailMedia.isEmpty() && (hasLoadedMediaIndex || hasLoadedPersonFaces)) {
                        item(key = "person_empty_state", contentType = "person_empty_state") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 48.dp, horizontal = 24.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = if (hasActiveDetailFilters) {
                                            "No photos match these filters"
                                        } else {
                                            "No photos in this group"
                                        },
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        textAlign = TextAlign.Center
                                    )
                                    if (hasActiveDetailFilters) {
                                        TextButton(
                                            onClick = {
                                                detailSearchQuery = ""
                                                detailCoPersonIds = emptyList()
                                                detailLocationFilter = null
                                                detailDateRangeFilter = null
                                            }
                                        ) {
                                            Text("Clear filters")
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        detailGroupedRows.forEach { (group, rowChunks) ->
                            val isExpanded = group.dayLabel !in collapsedLabelSet
                            if (group.dayLabel.isNotBlank()) {
                                item(key = "header_${group.dayKey}", contentType = "header") {
                                    val allGroupSelected = remember(group.items, selectedDetailUris) {
                                        group.items.isNotEmpty() && group.items.all { it.uri in selectedDetailUris }
                                    }
                                    HomeGroupHeader(
                                        group = group,
                                        isExpanded = isExpanded,
                                        onToggleExpand = {
                                            if (isExpanded) collapsedDayLabels.add(group.dayLabel)
                                            else collapsedDayLabels.remove(group.dayLabel)
                                        },
                                        allSelected = allGroupSelected,
                                        onToggleSelectGroup = {
                                            val groupUris = group.items.mapTo(HashSet()) { it.uri }
                                            selectedDetailUris = if (allGroupSelected) {
                                                selectedDetailUris - groupUris
                                            } else {
                                                selectedDetailUris + groupUris
                                            }
                                        }
                                    )
                                }
                            }

                            if (isExpanded && detailListView) {
                                items(
                                    count = group.items.size,
                                    key = { itemIndex -> "person_list_${group.dayKey}_${group.items[itemIndex].uri}" },
                                    contentType = { "person_list_row" }
                                ) { itemIndex ->
                                    val item = group.items[itemIndex]
                                    CollectionMediaListRow(
                                        item = item,
                                        selected = item.uri in selectedDetailUris,
                                        onClick = {
                                            if (detailSelectionMode) {
                                                selectedDetailUris = if (item.uri in selectedDetailUris) {
                                                    selectedDetailUris - item.uri
                                                } else {
                                                    selectedDetailUris + item.uri
                                                }
                                            } else if (onOpenPersonMedia != null) {
                                                onOpenPersonMedia(item, detailViewerOrderedMedia)
                                            } else {
                                                onOpenMedia(item)
                                            }
                                        },
                                        onLongClick = {
                                            hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                                            selectedDetailUris = selectedDetailUris + item.uri
                                        },
                                        dragSelectionController = detailSlideSelectionController
                                    )
                                }
                            } else if (isExpanded) {
                                items(
                                    count = rowChunks.size,
                                    key = { rIdx -> "person_day_${group.dayKey}_row_${rowChunks[rIdx].first().uri}" },
                                    contentType = { rIdx ->
                                        if (isDetailTrueMosaic) "mosaic_quilt_${rowChunks[rIdx].size}" else "photo_row"
                                    }
                                ) { rowIndex ->
                                    if (isDetailTrueMosaic) {
                                        TrueMosaicRow(
                                            items = rowChunks[rowIndex],
                                            containerWidth = detailContainerWidth,
                                            columns = detailPinchGridColumns,
                                            blockIndex = rowIndex,
                                            isLastRowInGroup = (rowIndex == rowChunks.lastIndex),
                                            selectedUris = selectedDetailUris,
                                            dragSelectionController = detailSlideSelectionController,
                                            onLongPress = { item ->
                                                hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                                                selectedDetailUris = selectedDetailUris + item.uri
                                            },
                                            onToggleSelection = { item ->
                                                selectedDetailUris = if (item.uri in selectedDetailUris) {
                                                    selectedDetailUris - item.uri
                                                } else {
                                                    selectedDetailUris + item.uri
                                                }
                                            },
                                            onOpen = stableDetailOpenHandler
                                        )
                                    } else {
                                        JustifiedMosaicRow(
                                            items = rowChunks[rowIndex],
                                            containerWidth = detailContainerWidth,
                                            rowIndex = rowIndex,
                                            isSquare = (normalizedDetailGridStyle == "square"),
                                            selectedUris = selectedDetailUris,
                                            dragSelectionController = detailSlideSelectionController,
                                            onLongPress = { item ->
                                                hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                                                selectedDetailUris = selectedDetailUris + item.uri
                                            },
                                            onToggleSelection = { item ->
                                                selectedDetailUris = if (item.uri in selectedDetailUris) {
                                                    selectedDetailUris - item.uri
                                                } else {
                                                    selectedDetailUris + item.uri
                                                }
                                            },
                                            onOpen = stableDetailOpenHandler
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                if (detailMedia.isNotEmpty()) {
                    val showDetailBackToTop by remember(detailListState) {
                        derivedStateOf {
                            detailListState.firstVisibleItemIndex > 4 ||
                                detailListState.firstVisibleItemScrollOffset > 1200
                        }
                    }
                    HomeFastScrollbar(
                        listState = detailListState,
                        topContentPadding = 4.dp,
                        bottomContentPadding = 28.dp,
                        thumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        sections = detailScrollbarSections,
                        previewSections = detailScrollbarPreviewSections
                    )
                    CollectionBackToTopButton(
                        visible = showDetailBackToTop && !detailSelectionMode,
                        onClick = { reloadScope.launch { detailListState.scrollToItem(0) } }
                    )
                }
                if (detailSelectionMode && selectedPerson != null) {
                    val activePersonId = selectedPerson.id
                    val selectedList = remember(selectedDetailUris) { selectedDetailUris.toList() }
                    val detailActions = buildList {
                        if (selectedList.size == 1) {
                            add(
                                CatalogueSelectionAction(
                                    label = "Cover",
                                    icon = Icons.Outlined.Photo,
                                    onClick = {
                                        val mUri = selectedList.first()
                                        selectedDetailUris = emptySet()
                                        reloadScope.launch(Dispatchers.IO) {
                                            store.setPersonCover(activePersonId, mUri)
                                            reload()
                                        }
                                    }
                                )
                            )
                        }
                        add(
                            CatalogueSelectionAction(
                                label = "Move",
                                icon = Icons.Outlined.DriveFileMove,
                                onClick = {
                                    val uris = selectedList
                                    val engId = selectedEngineId
                                    selectedDetailUris = emptySet()
                                    reloadScope.launch(Dispatchers.IO) {
                                        val keys = uris.flatMap { mUri ->
                                            store.facesForMedia(mUri, engineId = engId)
                                                .filter { it.personId == activePersonId }
                                                .map { it.mediaUri to it.faceIndex }
                                        }
                                        if (keys.isNotEmpty()) {
                                            withContext(Dispatchers.Main) {
                                                facesToAssign = keys
                                                assignExcludePersonId = activePersonId
                                                assignSourceMediaUri = uris.singleOrNull()
                                            }
                                        }
                                    }
                                }
                            )
                        )
                        add(
                            CatalogueSelectionAction(
                                label = "Remove",
                                icon = Icons.Outlined.Delete,
                                isDestructive = true,
                                onClick = {
                                    val uris = selectedList
                                    val engId = selectedEngineId
                                    selectedDetailUris = emptySet()
                                    reloadScope.launch(Dispatchers.IO) {
                                        val keys = uris.flatMap { mUri ->
                                            store.facesForMedia(mUri, engineId = engId)
                                                .filter { it.personId == activePersonId }
                                                .map { it.mediaUri to it.faceIndex }
                                        }
                                        if (keys.isNotEmpty()) {
                                            store.removeFacesFromPerson(keys, engineId = engId)
                                            reload()
                                        }
                                    }
                                }
                            )
                        )
                    }
                    CollectionSelectionActionBar(
                        actions = detailActions,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(horizontal = 16.dp, vertical = 16.dp)
                    )
                }
            }
            }
        }
    }
    if (showPeopleBottomBar) {
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(92.dp)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color.Transparent,
                            MaterialTheme.colorScheme.background.copy(alpha = 0.55f),
                            MaterialTheme.colorScheme.background.copy(alpha = 0.96f)
                        )
                    )
                )
        )
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            if (catalogSelectionMode) {
                val selectedPeople = remember(visiblePeople, selectedCatalogPersonIds) {
                    visiblePeople.filter { it.id in selectedCatalogPersonIds }
                }
                val singlePerson = selectedPeople.singleOrNull()
                val allPinned = selectedPeople.isNotEmpty() && selectedPeople.all { it.isPinned }
                val peopleSelectionActions = buildList {
                    if (singlePerson != null) {
                        add(
                            CatalogueSelectionAction(
                                label = "Rename",
                                icon = Icons.Outlined.Edit,
                                testTag = "people_selection_rename",
                                onClick = {
                                    selectedCatalogPersonIds = emptySet()
                                    renamePersonId = singlePerson.id
                                    renameValue = if (singlePerson.isNamed) singlePerson.displayName else ""
                                }
                            )
                        )
                    }
                    if (selectedPeople.isNotEmpty()) {
                        add(
                            CatalogueSelectionAction(
                                label = if (allPinned) "Unpin" else "Pin",
                                icon = Icons.Default.PushPin,
                                testTag = "people_selection_pin",
                                onClick = {
                                    val targets = selectedPeople.map { it.id }
                                    val shouldPin = !allPinned
                                    selectedCatalogPersonIds = emptySet()
                                    reloadScope.launch {
                                        withContext(Dispatchers.IO) {
                                            targets.forEach { id -> store.setPersonPinned(id, shouldPin) }
                                        }
                                        reload(forceRefresh = true)
                                    }
                                }
                            )
                        )
                        if (visiblePeople.size > 1) {
                            add(
                                CatalogueSelectionAction(
                                    label = "Merge",
                                    icon = Icons.Default.MergeType,
                                    testTag = "people_selection_merge",
                                    onClick = {
                                        val ids = selectedPeople.map { it.id }
                                        selectedCatalogPersonIds = emptySet()
                                        if (singlePerson != null) {
                                            personToMerge = singlePerson
                                            selectedTargetMergeId = null
                                        } else {
                                            mergeInitialIds = ids
                                            showMergeMultipleSheet = true
                                        }
                                    }
                                )
                            )
                        }
                        add(
                            CatalogueSelectionAction(
                                label = "Hide",
                                icon = Icons.Default.VisibilityOff,
                                isDestructive = true,
                                testTag = "people_selection_hide",
                                onClick = {
                                    val ids = selectedPeople.map { it.id }
                                    selectedCatalogPersonIds = emptySet()
                                    reloadScope.launch {
                                        withContext(Dispatchers.IO) {
                                            ids.forEach { id -> store.setPersonHidden(id, true) }
                                        }
                                        reload(forceRefresh = true)
                                        snackbarHostState.currentSnackbarData?.dismiss()
                                        val res = snackbarHostState.showSnackbar(
                                            message = if (ids.size == 1) "Hidden" else "Hidden ${ids.size} people",
                                            actionLabel = "Undo",
                                            duration = SnackbarDuration.Short
                                        )
                                        if (res == SnackbarResult.ActionPerformed) {
                                            withContext(Dispatchers.IO) {
                                                ids.forEach { id -> store.setPersonHidden(id, false) }
                                            }
                                            reload(forceRefresh = true)
                                        }
                                    }
                                }
                            )
                        )
                    }
                }
                CollectionSelectionActionBar(actions = peopleSelectionActions)
            } else PeopleFloatingNavigationBar(
                current = activeTab,
                hiddenBadgeCount = hiddenPeople.size,
                onSelect = { tab ->
                    focusManager.clearFocus()
                    keyboardController?.hide()
                    if (tab == activeTab) {
                        reloadScope.launch {
                            when (tab) {
                                PeopleTab.HOME -> {
                                    if (isMainPhotoSearchActive) {
                                        mainSearchListState.animateScrollToItem(0)
                                    } else {
                                        peopleGridState.animateScrollToItem(0)
                                    }
                                }
                                PeopleTab.HIDDEN -> hiddenListState.animateScrollToItem(0)
                                PeopleTab.HISTORY -> historyListState.animateScrollToItem(0)
                            }
                        }
                    } else {
                        activeTab = tab
                    }
                }
            )
        }
    }
    GalleryFloatingSnackbarHost(
        hostState = snackbarHostState,
        modifier = Modifier.align(Alignment.BottomCenter)
    )
    }

    if (showPersonDetailViewOptions && selectedPersonId != null) {
        HomeViewOptionsBottomSheet(
            sortOrder = detailSortOrder,
            groupBy = detailGroupBy,
            folderSortOrder = detailFolderSortOrder,
            gridColumns = detailPinchGridColumns,
            gridStyle = detailGridStyle,
            onSortOrderChange = { detailSortOrder = it },
            onGroupByChange = { detailGroupBy = it },
            onFolderSortOrderChange = { detailFolderSortOrder = it },
            onGridColumnsChange = { detailPinchGridColumns = it.coerceIn(1, 6) },
            onGridStyleChange = { detailGridStyle = normalizeHomeGridStyle(it) },
            onDismiss = { showPersonDetailViewOptions = false },
            showListOption = true,
            listViewSelected = detailListView,
            onListViewSelected = { detailListView = it }
        )
    }

    if (showPeoplePickerSheet) {
        val pinnedIds = selectedPersonId?.let { setOf(it) }.orEmpty()
        val initialSelection = if (selectedPersonId != null) detailCoPersonIds else selectedPeopleFilterIds
        PeopleMultiSelectSheet(
            title = if (selectedPersonId != null) {
                "Photos with ${selectedPerson?.takeIf { it.isNamed }?.displayName ?: "this person"}"
            } else {
                "People appearing together"
            },
            allPeople = visiblePeople,
            pinnedPersonIds = pinnedIds,
            initialSelectedIds = initialSelection,
            personMediaIndex = personMediaIndex,
            availablePhotoUris = photoByUri.keys,
            onDismiss = { showPeoplePickerSheet = false },
            onApply = { chosenIds ->
                if (selectedPersonId != null) {
                    detailCoPersonIds = chosenIds
                } else {
                    selectedPeopleFilterIds = chosenIds
                }
                showPeoplePickerSheet = false
            }
        )
    }

    if (showLocationPickerSheet) {
        val locationScopeMedia = remember(selectedPersonId, allPersonMedia, activeMainPeopleIds, photoByUri, personMediaIndex) {
            if (selectedPersonId != null) {
                allPersonMedia
            } else if (activeMainPeopleIds.isNotEmpty()) {
                PeopleSearchEngine.intersectPersonMediaUris(activeMainPeopleIds, personMediaIndex)
                    .mapNotNull { photoByUri[it] }
            } else {
                photoByUri.values.toList()
            }
        }
        val locationOptions = remember(locationScopeMedia, placeByUri) {
            PeopleSearchEngine.buildLocationOptions(locationScopeMedia, placeByUri)
        }
        PeopleLocationPickerSheet(
            locations = locationOptions,
            selectedLocation = if (selectedPersonId != null) detailLocationFilter else selectedLocationFilter,
            isLoadingLocations = isLoadingLocations,
            onDismiss = { showLocationPickerSheet = false },
            onSelectLocation = { chosenLocation ->
                if (selectedPersonId != null) {
                    detailLocationFilter = chosenLocation
                } else {
                    selectedLocationFilter = chosenLocation
                }
                showLocationPickerSheet = false
            }
        )
    }

    if (showDateRangePickerSheet) {
        PeopleDateRangePickerSheet(
            selectedDateRange = if (selectedPersonId != null) detailDateRangeFilter else selectedDateRangeFilter,
            onDismiss = { showDateRangePickerSheet = false },
            onSelectDateRange = { chosenRange ->
                if (selectedPersonId != null) {
                    detailDateRangeFilter = chosenRange
                } else {
                    selectedDateRangeFilter = chosenRange
                }
                showDateRangePickerSheet = false
            }
        )
    }

    val activeFacesToAssign = facesToAssign
    if (activeFacesToAssign != null && activeFacesToAssign.isNotEmpty()) {
        val openPhotoHandler: (() -> Unit)? = assignSourceMediaUri?.let { uri ->
            photoByUri[uri]?.let { mediaItem ->
                {
                    facesToAssign = null
                    assignTargetFace = null
                    assignSourceMediaUri = null
                    onOpenMedia(mediaItem)
                }
            }
        }
        val targetFaceForSheet = assignTargetFace
        val suggestedForSheet by produceState<List<IdentitySuggestion>>(
            initialValue = emptyList(),
            key1 = targetFaceForSheet,
            key2 = namedPrototypes,
            key3 = assignExcludePersonId
        ) {
            value = if (targetFaceForSheet == null || namedPrototypes.isEmpty()) {
                emptyList()
            } else {
                val faceWithEmbedding = if (targetFaceForSheet.embedding.isNotEmpty()) {
                    targetFaceForSheet
                } else {
                    val fetched = withContext(Dispatchers.IO) {
                        store.getFaceEmbeddings(
                            faces = listOf(targetFaceForSheet.toFaceKey()),
                            engineId = selectedEngineId
                        )[targetFaceForSheet.toFaceKey()]
                    }
                    if (fetched != null && fetched.isNotEmpty()) {
                        targetFaceForSheet.copy(embedding = fetched)
                    } else {
                        targetFaceForSheet
                    }
                }
                withContext(Dispatchers.Default) {
                    suggestIdentitiesForFace(
                        face = faceWithEmbedding,
                        namedPrototypes = namedPrototypes.filter { it.personId != assignExcludePersonId },
                        maxSuggestions = 3
                    )
                }
            }
        }
        val editBoxHandler: (() -> Unit)? = targetFaceForSheet?.let { face ->
            {
                facesToAssign = null
                assignTargetFace = null
                assignExcludePersonId = null
                assignSourceMediaUri = null
                faceToEditBox = face
            }
        }
        AssignFacesSheet(
            faceCount = activeFacesToAssign.size,
            allPeople = visiblePeople,
            excludePersonId = assignExcludePersonId,
            suggestedIdentities = suggestedForSheet,
            onOpenPhoto = openPhotoHandler,
            onEditBoundingBox = editBoxHandler,
            onDismissDetection = {
                val keys = activeFacesToAssign
                val engId = selectedEngineId
                facesToAssign = null
                assignTargetFace = null
                assignExcludePersonId = null
                assignSourceMediaUri = null
                isBulkManagingPersonFaces = false
                reloadScope.launch {
                    val (snapshot, historyId) = withContext(Dispatchers.IO) {
                        store.dismissFacesWithHistoryId(faces = keys, engineId = engId)
                    }
                    reload(forceRefresh = true)
                    if (snapshot.isNotEmpty()) {
                        snackbarHostState.currentSnackbarData?.dismiss()
                        val res = snackbarHostState.showSnackbar(
                            message = if (snapshot.size == 1) "Face dismissed" else "${snapshot.size} faces dismissed",
                            actionLabel = "Undo",
                            duration = SnackbarDuration.Short
                        )
                        if (res == SnackbarResult.ActionPerformed) {
                            withContext(Dispatchers.IO) {
                                val undone = historyId?.let { store.undoCorrectionById(it) } == true
                                if (!undone) {
                                    store.restoreDismissedFaces(snapshot, engineId = engId)
                                }
                            }
                            reload(forceRefresh = true)
                        }
                    }
                }
            },
            onDismiss = {
                facesToAssign = null
                assignTargetFace = null
                assignExcludePersonId = null
                assignSourceMediaUri = null
            },
            onAssignToExisting = { targetPerson ->
                val keys = activeFacesToAssign
                val engId = selectedEngineId
                facesToAssign = null
                assignTargetFace = null
                assignExcludePersonId = null
                assignSourceMediaUri = null
                isBulkManagingPersonFaces = false
                reloadScope.launch(Dispatchers.IO) {
                    store.assignFacesToPerson(
                        faces = keys,
                        targetPersonId = targetPerson.id,
                        engineId = engId
                    )
                    reload()
                }
            },
            onCreateNewPerson = { newName ->
                val keys = activeFacesToAssign
                val engId = selectedEngineId
                facesToAssign = null
                assignTargetFace = null
                assignExcludePersonId = null
                assignSourceMediaUri = null
                isBulkManagingPersonFaces = false
                reloadScope.launch(Dispatchers.IO) {
                    store.splitFacesIntoNewPerson(
                        faces = keys,
                        newPersonName = newName,
                        engineId = engId
                    )
                    reload()
                }
            }
        )
    }

    val activeFaceToEditBox = faceToEditBox
    if (activeFaceToEditBox != null) {
        FaceBoundingBoxEditorDialog(
            face = activeFaceToEditBox,
            onDismiss = { faceToEditBox = null },
            onSave = { left, top, right, bottom ->
                val target = activeFaceToEditBox
                val engId = selectedEngineId
                faceToEditBox = null
                reloadScope.launch(Dispatchers.IO) {
                    val reEmbedded = runCatching {
                        val factory = FaceEngineRegistry.getFactory(engId)
                        if (factory != null && factory.isInstalled(context) && !FaceProcessingCoordinator.isBusy(context)) {
                            val opHandle = FaceProcessingCoordinator.runIfIdle {
                                FaceProcessingCoordinator.beginOperation(
                                    operationId = "reembed_box_${System.nanoTime()}",
                                    type = FaceProcessingOperation.EMBEDDING,
                                    engineId = engId,
                                    description = "Re-embedding edited face box"
                                )
                            }
                            if (opHandle != null) {
                                opHandle.use {
                                    val threshold = FaceRecognitionSettings.detectionConfidence(context, engId)
                                    factory.create(context, threshold).use { engine ->
                                        engine.embedFaces(
                                            Uri.parse(target.mediaUri),
                                            listOf(
                                                RawFaceDetection(
                                                    faceIndex = target.faceIndex,
                                                    bounds = android.graphics.RectF(left, top, right, bottom)
                                                )
                                            )
                                        ).firstOrNull()?.embedding
                                    }
                                }
                            } else null
                        } else null
                    }.getOrNull()
                    store.updateFaceBoundingBox(
                        mediaUri = target.mediaUri,
                        faceIndex = target.faceIndex,
                        left = left,
                        top = top,
                        right = right,
                        bottom = bottom,
                        engineId = engId,
                        newEmbedding = reEmbedded
                    )
                    com.amresalehin.emregallery.people.data.FaceThumbnailFetcher.invalidate(target.mediaUri, context)
                    reload(forceRefresh = true)
                }
            }
        )
    }

    val activeFacesToSplit = facesToSplit
    if (activeFacesToSplit != null && activeFacesToSplit.isNotEmpty()) {
        SplitIntoNewPersonDialog(
            title = "New person",
            onDismiss = { facesToSplit = null },
            onConfirm = { newName ->
                val keys = activeFacesToSplit
                val engId = selectedEngineId
                facesToSplit = null
                isBulkManagingPersonFaces = false
                reloadScope.launch(Dispatchers.IO) {
                    store.splitFacesIntoNewPerson(
                        faces = keys,
                        newPersonName = newName,
                        engineId = engId
                    )
                    reload()
                }
            }
        )
    }

    if (showMergeMultipleSheet) {
        MergeMultiplePeopleSheet(
            allPeople = visiblePeople,
            initialSelectedIds = mergeInitialIds,
            onDismiss = {
                showMergeMultipleSheet = false
                mergeInitialIds = emptyList()
            },
            onConfirmMerge = { sourceIds, targetId ->
                showMergeMultipleSheet = false
                mergeInitialIds = emptyList()
                if (selectedPersonId != null && selectedPersonId in sourceIds) {
                    selectedPersonId = targetId
                }
                reloadScope.launch {
                    val snapshot = withContext(Dispatchers.IO) {
                        store.mergePeopleWithUndoSnapshot(sourceIds, targetId, engineId = selectedEngineId)
                    }
                    reload(forceRefresh = true)
                    if (snapshot != null) {
                        snackbarHostState.currentSnackbarData?.dismiss()
                        val res = snackbarHostState.showSnackbar(
                            message = "Merged",
                            actionLabel = "Undo",
                            duration = SnackbarDuration.Short
                        )
                        if (res == SnackbarResult.ActionPerformed) {
                            withContext(Dispatchers.IO) {
                                val undone = snapshot.correctionHistoryId?.let {
                                    store.undoCorrectionById(it)
                                } == true
                                if (!undone) {
                                    store.undoMerge(snapshot)
                                }
                            }
                            reload(forceRefresh = true)
                        }
                    }
                }
            }
        )
    }

    if (showPersonProfileSheet && selectedPerson != null) {
        PersonProfileSheet(
            person = selectedPerson,
            onDismiss = { showPersonProfileSheet = false },
            onSave = { name, relationship, aliases, birthday, isPinned, isMe, isPet, showLess, allowRecognition, allowMemories, allowSearch ->
                val targetId = selectedPerson.id
                showPersonProfileSheet = false
                reloadScope.launch(Dispatchers.IO) {
                    if (name.isNotBlank()) {
                        store.renamePerson(targetId, name)
                    }
                    store.updatePersonProfile(
                        personId = targetId,
                        relationship = relationship,
                        aliases = aliases,
                        birthday = birthday
                    )
                    store.setPersonPinned(targetId, isPinned)
                    store.setPersonIsMe(targetId, isMe, engineId = selectedEngineId)
                    store.setPersonIsPet(targetId, isPet)
                    store.setPersonShowLess(targetId, showLess)
                    store.setPersonPrivacy(
                        personId = targetId,
                        allowRecognition = allowRecognition,
                        allowMemories = allowMemories,
                        allowSearch = allowSearch
                    )
                    reload()
                }
            }
        )
    }

    if (showCorrectionHistorySheet) {
        CorrectionHistorySheet(
            entries = correctionHistory,
            onDismiss = { showCorrectionHistorySheet = false },
            onUndoEntry = { entry ->
                reloadScope.launch {
                    val loaded = withContext(Dispatchers.IO) {
                        store.undoCorrectionById(entry.id)
                        store.getCorrectionHistory(engineId = selectedEngineId, includeReverted = true)
                    }
                    correctionHistory = loaded
                    reload(forceRefresh = true)
                }
            }
        )
    }

    if (showSplitPersonSheet && selectedPerson != null) {
        SplitPersonGroupSheet(
            personName = if (selectedPerson.isNamed) selectedPerson.displayName else "this group",
            clusters = personClusters,
            engineId = selectedEngineId,
            onDismiss = { showSplitPersonSheet = false },
            onSplitCluster = { clusterId, newName ->
                showSplitPersonSheet = false
                reloadScope.launch(Dispatchers.IO) {
                    store.splitCluster(clusterId, newName)
                    reload()
                }
            },
            onSelectFacesToSplit = {
                showSplitPersonSheet = false
                isBulkManagingPersonFaces = true
            }
        )
    }

    // People view options use the same modal-sheet/card visual language as Home.
    if (showPeopleViewOptions && selectedPersonId == null) {
        PeopleViewOptionsBottomSheet(
            groupByInitials = peopleGroupByInitials,
            sortBy = peopleSortBy,
            sortDirection = peopleSortDirection,
            selectedEngineId = selectedEngineId,
            engineSelectionEnabled = !isBusy,
            onEngineChange = { target -> setEngine(target) },
            onApply = { groupByInitials, sortBy, sortDirection ->
                peopleGroupByInitials = groupByInitials
                peopleSortBy = sortBy
                peopleSortDirection = sortDirection
                showPeopleViewOptions = false
            },
        )
    }

    // Face-Crop Cover Photo Picker Sheet
    if (showAvatarPicker && selectedPerson != null) {
        PersonCoverFacePickerSheet(
            faces = personFaces,
            currentCoverUri = selectedPerson.portraitUri,
            currentCoverFaceIndex = selectedPerson.portraitFaceIndex,
            engineId = selectedEngineId,
            onDismiss = { showAvatarPicker = false },
            onSelectFace = { chosenFace ->
                val targetId = selectedPerson.id
                showAvatarPicker = false
                reloadScope.launch(Dispatchers.IO) {
                    store.setPersonCoverFace(targetId, chosenFace.mediaUri, chosenFace.faceIndex, engineId = selectedEngineId)
                    reload()
                }
            },
            onResetAuto = {
                val targetId = selectedPerson.id
                showAvatarPicker = false
                reloadScope.launch(Dispatchers.IO) {
                    store.clearPersonCover(targetId)
                    reload()
                }
            }
        )
    }

    val currentRenamePersonId = renamePersonId
    if (currentRenamePersonId != null) {
        val targetId = currentRenamePersonId
        PeopleRenamePersonDialog(
            renameValue = renameValue,
            onRenameValueChange = { renameValue = it },
            onConfirm = { cleanName ->
                renamePersonId = null
                if (cleanName.isNotBlank()) {
                    reloadScope.launch(Dispatchers.IO) {
                        store.renamePerson(targetId, cleanName)
                        reload()
                    }
                }
            },
            onDismiss = { renamePersonId = null }
        )
    }

    val currentPersonToMerge = personToMerge
    if (currentPersonToMerge != null) {
        val sourcePerson = currentPersonToMerge
        val mergeCandidates = visiblePeople.filter { it.id != sourcePerson.id }
        PeopleMergePersonDialog(
            sourcePerson = sourcePerson,
            mergeCandidates = mergeCandidates,
            selectedTargetMergeId = selectedTargetMergeId,
            onSelectTarget = { selectedTargetMergeId = it },
            onConfirmMerge = { targetMerge ->
                val srcId = sourcePerson.id
                selectedPersonId = targetMerge
                personToMerge = null
                selectedTargetMergeId = null
                reloadScope.launch(Dispatchers.IO) {
                    store.mergePeople(srcId, targetMerge)
                    reload()
                }
            },
            onDismiss = {
                personToMerge = null
                selectedTargetMergeId = null
            }
        )
    }

    val currentSelectedMediaForAction = selectedMediaForAction
    val currentSelectedPersonId = selectedPersonId
    if (currentSelectedMediaForAction != null && currentSelectedPersonId != null) {
        val activeMedia = currentSelectedMediaForAction
        val activePersonId = currentSelectedPersonId
        PeopleSinglePhotoActionDialog(
            onSetCover = {
                val pId = activePersonId
                val mUri = activeMedia.uri
                selectedMediaForAction = null
                reloadScope.launch(Dispatchers.IO) {
                    store.setPersonCover(pId, mUri)
                    reload()
                }
            },
            onReassignFace = {
                val pId = activePersonId
                val mUri = activeMedia.uri
                val engId = selectedEngineId
                selectedMediaForAction = null
                reloadScope.launch(Dispatchers.IO) {
                    val matchingFaces = store.facesForMedia(mUri, engineId = engId)
                        .filter { it.personId == pId }
                        .map { it.mediaUri to it.faceIndex }
                        .ifEmpty { listOf(mUri to 0) }
                    withContext(Dispatchers.Main) {
                        facesToAssign = matchingFaces
                        assignExcludePersonId = pId
                        assignSourceMediaUri = mUri
                    }
                }
            },
            onRemoveFace = {
                val pId = activePersonId
                val mUri = activeMedia.uri
                val engId = selectedEngineId
                selectedMediaForAction = null
                reloadScope.launch(Dispatchers.IO) {
                    val faces = store.facesForMedia(mUri, engineId = engId)
                    faces.filter { it.personId == pId }.forEach { face ->
                        store.removeFaceFromPerson(face.mediaUri, face.faceIndex, engineId = engId)
                    }
                    reload()
                }
            },
            onDismiss = { selectedMediaForAction = null }
        )
    }
}
