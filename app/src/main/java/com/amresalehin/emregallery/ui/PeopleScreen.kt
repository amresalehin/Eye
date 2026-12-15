package com.amresalehin.emregallery.ui

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.SolidColor
import com.amresalehin.emregallery.face.FaceEngineRegistry
import com.amresalehin.emregallery.face.FaceThumbnailHelper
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.data.PhotoMapLocationCache
import com.amresalehin.emregallery.data.PlaceLocationResolver
import com.amresalehin.emregallery.face.BuffaloLFaceEngine
import com.amresalehin.emregallery.face.EnteFaceConstants
import com.amresalehin.emregallery.face.FaceClusterStore
import com.amresalehin.emregallery.face.FaceRecognitionSettings
import com.amresalehin.emregallery.face.FaceStoreEvents
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import androidx.compose.ui.draw.alpha
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.amresalehin.emregallery.face.FaceProcessingCoordinator
import com.amresalehin.emregallery.face.FaceProcessingOperation
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items as rowItems
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import com.amresalehin.emregallery.face.CorrectionHistoryEntry
import com.amresalehin.emregallery.face.DuplicatePersonSuggestion
import com.amresalehin.emregallery.face.FaceClusterSummary
import com.amresalehin.emregallery.face.NamedPersonPrototype
import com.amresalehin.emregallery.face.PersonSummary
import com.amresalehin.emregallery.face.RawFaceDetection
import com.amresalehin.emregallery.face.ReviewSuggestion
import com.amresalehin.emregallery.face.StoredFace
import java.util.Locale

private enum class PeopleSubView {
    GRID,
    UNKNOWN_FACES,
    REVIEW_QUEUE,
    HIDDEN_PEOPLE
}

private enum class PersonDetailTab {
    ALL,
    HIGHLIGHTS,
    YEARS
}

/** A stable initial key for named people; unnamed/invalid names share the final # group. */
internal fun peopleInitialKey(person: PersonSummary): String {
    if (!person.isNamed) return "#"
    val first = person.displayName.trim().firstOrNull { !it.isWhitespace() } ?: return "#"
    return if (first.isLetterOrDigit()) first.uppercaseChar().toString() else "#"
}

/** Sorts the complete filtered list before optional grouping is applied. */
internal fun sortPeopleSummaries(
    people: List<PersonSummary>,
    sortBy: String,
    sortDirection: String = if (sortBy == "count") "desc" else "asc"
): List<PersonSummary> = when (sortBy) {
    "initial" -> {
        val namedPeople = people.filter { peopleInitialKey(it) != "#" }
        val unnamedPeople = people.filter { peopleInitialKey(it) == "#" }
        val namedComparator = if (sortDirection == "desc") {
            compareByDescending<PersonSummary> { peopleInitialKey(it) }
                .thenByDescending { it.displayName.trim().lowercase(Locale.getDefault()) }
                .thenByDescending { it.faceCount }
        } else {
            compareBy<PersonSummary> { peopleInitialKey(it) }
                .thenBy { it.displayName.trim().lowercase(Locale.getDefault()) }
                .thenByDescending { it.faceCount }
        }
        namedPeople.sortedWith(namedComparator) +
            unnamedPeople.sortedWith(
                compareByDescending<PersonSummary> { it.faceCount }
                    .thenBy { it.displayName.trim().lowercase(Locale.getDefault()) }
            )
    }
    else -> {
        if (sortDirection == "asc") {
            people.sortedWith(
                compareByDescending<PersonSummary> { it.isPinned }
                    .thenByDescending { it.isNamed }
                    .thenBy { it.faceCount }
                    .thenBy { it.displayName.trim().lowercase(Locale.getDefault()) }
                    .thenBy { it.id }
            )
        } else {
            people.sortedWith(
                compareByDescending<PersonSummary> { it.isPinned }
                    .thenByDescending { it.isNamed }
                    .thenByDescending { it.faceCount }
                    .thenBy { it.displayName.trim().lowercase(Locale.getDefault()) }
                    .thenBy { it.id }
            )
        }
    }
}

/** Returns initial groups in the active initial-sort direction; unnamed people stay under #. */
internal fun groupPeopleByInitial(
    people: List<PersonSummary>,
    sortBy: String = "count",
    sortDirection: String = if (sortBy == "count") "desc" else "asc"
): List<Pair<String, List<PersonSummary>>> {
    val grouped = people.groupBy(::peopleInitialKey)
    val namedKeys = grouped.keys.filter { it != "#" }
    val orderedNamedKeys = if (sortBy == "initial" && sortDirection == "desc") {
        namedKeys.sortedDescending()
    } else {
        namedKeys.sorted()
    }
    val orderedKeys = orderedNamedKeys + if ("#" in grouped) listOf("#") else emptyList()
    return orderedKeys.mapNotNull { initial ->
        grouped[initial]?.let { initial to it }
    }
}

/** Group-dot anchors matching the exact full-span header indices in the People LazyGrid. */
internal fun buildPeopleGroupFastScrollSections(
    groups: List<Pair<String, List<PersonSummary>>>
): List<FastScrollSection> = buildGroupedFastScrollSections(
    groups.map { (initial, members) -> initial to members.size }
)

/** Sort-value pill anchors matching the exact cells and optional headers in the People LazyGrid. */
internal fun buildPeopleSortPreviewSections(
    people: List<PersonSummary>,
    groupedByInitials: Boolean,
    initialGroups: List<Pair<String, List<PersonSummary>>>,
    sortBy: String
): List<FastScrollSection> {
    val visibleGroups = if (groupedByInitials) {
        initialGroups
    } else {
        listOf("" to people)
    }
    val sections = ArrayList<FastScrollSection>(people.size)
    var itemIndex = 0

    visibleGroups.forEach { (initial, members) ->
        if (groupedByInitials && initial.isNotBlank()) {
            itemIndex++ // The full-span initial header is a LazyGrid item.
        }
        members.forEach { person ->
            val label = if (sortBy == "count") {
                val suffix = if (person.faceCount == 1) "face" else "faces"
                "${person.faceCount} $suffix"
            } else {
                peopleInitialKey(person)
            }
            sections += FastScrollSection(itemIndex = itemIndex, label = label)
            itemIndex++
        }
    }
    return sections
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
    onOpenPersonMedia: ((MediaItem, List<MediaItem>) -> Unit)? = null
) {
    val context = LocalContext.current
    val restoreVersion by com.amresalehin.emregallery.backup.BackupRestoreEvents.restoreVersion.collectAsStateWithLifecycle()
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
    val activeReloadJob = remember { AtomicReference<Job?>(null) }
    val activeSecondaryJob = remember { AtomicReference<Job?>(null) }
    val pendingReloadDirty = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    var lastAppliedStoreVersion by remember(selectedEngineId, restoreVersion) {
        mutableLongStateOf(initialSnapshot?.version ?: -1L)
    }
    var lastAppliedMediaSignature by remember(selectedEngineId, restoreVersion) {
        mutableIntStateOf(initialSnapshot?.mediaSignature ?: Int.MIN_VALUE)
    }

    var selectedPersonId by remember(initialPersonId) { mutableStateOf<String?>(initialPersonId) }
    var searchQuery by remember { mutableStateOf("") }
    var selectedPeopleFilterIds by remember(selectedEngineId) { mutableStateOf<List<String>>(emptyList()) }
    var selectedLocationFilter by remember(selectedEngineId) { mutableStateOf<String?>(null) }
    var selectedDateRangeFilter by remember(selectedEngineId) { mutableStateOf<PeopleDateRange?>(null) }

    var detailSearchQuery by remember(selectedPersonId) { mutableStateOf("") }
    var detailCoPersonIds by remember(selectedPersonId) { mutableStateOf<List<String>>(emptyList()) }
    var detailLocationFilter by remember(selectedPersonId) { mutableStateOf<String?>(null) }
    var detailDateRangeFilter by remember(selectedPersonId) { mutableStateOf<PeopleDateRange?>(null) }

    var showPeoplePickerSheet by remember { mutableStateOf(false) }
    var showLocationPickerSheet by remember { mutableStateOf(false) }
    var showDateRangePickerSheet by remember { mutableStateOf(false) }

    var activeSubView by remember(selectedEngineId) { mutableStateOf(PeopleSubView.GRID) }
    var unknownFaceCount by remember(selectedEngineId, restoreVersion) { mutableIntStateOf(0) }
    var unknownFaces by remember(selectedEngineId, restoreVersion) { mutableStateOf<List<StoredFace>>(emptyList()) }
    var namedPrototypes by remember(selectedEngineId, restoreVersion) { mutableStateOf<List<NamedPersonPrototype>>(emptyList()) }
    var personFaces by remember(selectedPersonId, selectedEngineId, restoreVersion) { mutableStateOf<List<StoredFace>>(emptyList()) }
    var personClusters by remember(selectedPersonId, selectedEngineId, restoreVersion) { mutableStateOf<List<FaceClusterSummary>>(emptyList()) }
    var hasLoadedSecondaryData by remember(selectedEngineId, restoreVersion) { mutableStateOf(false) }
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
    var showDuplicateSuggestionsSheet by remember { mutableStateOf(false) }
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

    var showAllPeople by remember { mutableStateOf(false) }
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

    // Dialog states
    var renamePersonId by remember { mutableStateOf<String?>(null) }
    var renameValue by remember { mutableStateOf("") }
    var personToMerge by remember { mutableStateOf<PersonSummary?>(null) }
    var selectedTargetMergeId by remember { mutableStateOf<String?>(null) }
    var personMenuExpanded by remember { mutableStateOf(false) }
    var selectedMediaForAction by remember { mutableStateOf<MediaItem?>(null) }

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
                    if (engineId == selectedEngineId) {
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

                        // Stage 2: Deferred secondary metrics (unknown count + O(N^2) duplicate suggestions)
                        val secondaryJob = reloadScope.launch {
                            val indexingActive = FaceProcessingCoordinator.isBusy(context)
                            val (loadedUnknownCount, loadedDuplicates) = withContext(Dispatchers.IO) {
                                val uCount = runCatching {
                                    store.countUnknownFaces(engineId = engineId, availableUris = availableUris)
                                }.getOrDefault(unknownFaceCount)
                                val dups = if (indexingActive) {
                                    duplicateSuggestions
                                } else {
                                    runCatching {
                                        store.findDuplicatePersonSuggestions(engineId = engineId)
                                    }.getOrDefault(duplicateSuggestions)
                                }
                                uCount to dups
                            }
                            if (engineId == selectedEngineId) {
                                unknownFaceCount = loadedUnknownCount
                                duplicateSuggestions = loadedDuplicates
                                hasLoadedSecondaryData = true
                            }
                        }
                        activeSecondaryJob.getAndSet(secondaryJob)?.cancel()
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
        activeSubView = PeopleSubView.GRID
    }

    LaunchedEffect(activeSubView, selectedEngineId, photoByUri, dataRefreshTick, restoreVersion) {
        if (activeSubView != PeopleSubView.UNKNOWN_FACES) {
            if (unknownFaces.isNotEmpty()) unknownFaces = emptyList()
            return@LaunchedEffect
        }
        val engineId = selectedEngineId
        val availableUris = photoByUri.keys
        val loadedUnknown = withContext(Dispatchers.IO) {
            store.getUnknownFaces(engineId = engineId, availableUris = availableUris)
        }
        unknownFaces = loadedUnknown
        unknownFaceCount = loadedUnknown.size
    }

    val needsNamedPrototypes = activeSubView == PeopleSubView.UNKNOWN_FACES || assignTargetFace != null
    LaunchedEffect(needsNamedPrototypes, selectedEngineId, dataRefreshTick, restoreVersion) {
        if (!needsNamedPrototypes) return@LaunchedEffect
        val engineId = selectedEngineId
        namedPrototypes = withContext(Dispatchers.IO) {
            store.getNamedPersonCentroids(engineId = engineId)
        }
    }

    LaunchedEffect(selectedPersonId, selectedEngineId, photoByUri, dataRefreshTick, restoreVersion) {
        val id = selectedPersonId
        if (id == null) {
            personFaces = emptyList()
            personClusters = emptyList()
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
    }

    LaunchedEffect(isVisible, photoByUri, personMediaIndex.size) {
        if (!isVisible) return@LaunchedEffect
        val indexedUris = buildSet {
            personMediaIndex.values.forEach { addAll(it.mediaUris) }
        }
        val candidateUris = if (indexedUris.isNotEmpty()) {
            indexedUris.filter { it in photoByUri }
        } else {
            photoByUri.keys.toList()
        }
        if (candidateUris.isEmpty()) return@LaunchedEffect

        // Populate immediately from already-cached reverse-geocoded places.
        val initialPlaces = LinkedHashMap<String, String>()
        for (uri in candidateUris) {
            PlaceLocationResolver.getCachedPlace(uri)?.let { initialPlaces[uri] = it }
        }
        if (initialPlaces.isNotEmpty()) {
            placeByUri = initialPlaces
        }

        isLoadingLocations = true
        try {
            val resolved = withContext(Dispatchers.IO) {
                PlaceLocationResolver.hydrateFromDisk(context.applicationContext)
                val customPlaceStore = com.amresalehin.emregallery.data.CustomPlaceStore.getInstance(context.applicationContext)
                val map = LinkedHashMap<String, String>(initialPlaces)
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
            placeByUri = resolved
        } finally {
            isLoadingLocations = false
        }
    }

    LaunchedEffect(selectedEngineId, mediaSignature, isVisible, restoreVersion) {
        if (!isVisible) return@LaunchedEffect
        val currentVersion = FaceStoreEvents.currentVersion()
        val cached = store.getCachedPeopleScreenSnapshot(selectedEngineId)
        if (cached != null && cached.mediaSignature == mediaSignature) {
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
                lastAppliedMediaSignature != mediaSignature ||
                !hasLoadedSecondaryData
            ) {
                reload(forceRefresh = false)
            }
        }
    }

    val minimumGroupFaces = FaceRecognitionSettings.minGroupFaces(context, selectedEngineId)
    val visiblePeople = remember(allPeople, personMediaIndex, photoByUri, minimumGroupFaces, selectedEngineId, showAllPeople) {
        allPeople.mapNotNull { person ->
            val index = personMediaIndex[person.id]
            val count = index?.faceCount ?: if (personMediaIndex.isEmpty()) person.faceCount else 0
            if (!showAllPeople && count < minimumGroupFaces && !person.isNamed) null
            else person.copy(
                faceCount = count,
                sampleUri = person.sampleUri?.takeIf { it in photoByUri } ?: index?.mediaUris?.firstOrNull()
            )
        }.sortedWith(compareByDescending<PersonSummary> { it.faceCount }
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

    val hasPets = remember(visiblePeople) { visiblePeople.any { it.isPet } }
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

    val allPersonMedia = remember(selectedPersonId, photoByUri, personMediaIndex, personFaces, selectedEngineId, dataRefreshTick) {
        selectedPersonId?.let { id ->
            val urisFromIndex = personMediaIndex[id]?.mediaUris.orEmpty()
            val uris = if (urisFromIndex.isNotEmpty()) {
                urisFromIndex
            } else {
                personFaces.map { it.mediaUri }.toSet()
            }
            uris.mapNotNull { photoByUri[it] }
                .distinctBy { it.uri }
                .sortedByDescending { PeopleSearchEngine.effectiveCaptureTimeMillis(it) }
        }.orEmpty()
    }

    val detailKnownPlaces = remember(allPersonMedia, placeByUri) {
        PeopleSearchEngine.buildLocationOptions(allPersonMedia, placeByUri)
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

    val detailBaseMedia by produceState<List<MediaItem>>(
        initialValue = if (!hasActiveDetailFilters) allPersonMedia else emptyList(),
        selectedPersonId,
        allPersonMedia,
        hasActiveDetailFilters,
        photoByUri,
        personMediaIndex,
        placeByUri,
        activeDetailCoPersonIds,
        activeDetailLocation,
        activeDetailDateRangeMillis,
        personFaces
    ) {
        val anchorId = selectedPersonId
        if (anchorId == null) {
            value = emptyList()
        } else if (!hasActiveDetailFilters) {
            value = allPersonMedia
        } else {
            if (detailSearchQuery.isNotBlank()) {
                delay(50L)
            }
            value = withContext(Dispatchers.Default) {
                val anchorFallbackUris = personFaces.mapTo(HashSet()) { it.mediaUri }
                PeopleSearchEngine.filterPeoplePhotos(
                    photoByUri = photoByUri,
                    personMediaIndex = personMediaIndex,
                    placeByUri = placeByUri,
                    selectedPersonIds = listOf(anchorId) + activeDetailCoPersonIds,
                    locationQuery = activeDetailLocation,
                    dateRangeMillis = activeDetailDateRangeMillis,
                    fallbackUriLookup = { id ->
                        if (id == anchorId) anchorFallbackUris else emptySet()
                    }
                )
            }
        }
    }
    val detailYearGroups = remember(detailBaseMedia) {
        PeopleSearchEngine.groupPersonMediaByYear(detailBaseMedia)
    }
    LaunchedEffect(detailYearGroups, selectedDetailYear) {
        val yr = selectedDetailYear
        if (yr != null && detailYearGroups.none { it.year == yr }) {
            selectedDetailYear = null
            if (personDetailTab == PersonDetailTab.YEARS) {
                personDetailTab = PersonDetailTab.ALL
            }
        }
    }
    val detailMedia = remember(detailBaseMedia, personDetailTab, selectedDetailYear, personFaces, detailYearGroups) {
        when (personDetailTab) {
            PersonDetailTab.HIGHLIGHTS -> PeopleSearchEngine.buildPersonHighlights(detailBaseMedia, personFaces)
            PersonDetailTab.YEARS -> {
                val yr = selectedDetailYear
                if (yr != null) detailYearGroups.firstOrNull { it.year == yr }?.media.orEmpty()
                else detailBaseMedia
            }
            PersonDetailTab.ALL -> detailBaseMedia
        }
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
    val collapsedDayLabels = remember(selectedPersonId) { mutableStateListOf<String>() }

    val detailGroupedRows by produceState<List<Pair<DayGroup, List<List<MediaItem>>>>>(
        initialValue = emptyList(),
        detailMedia,
        detailSortOrder,
        detailGroupBy,
        detailFolderSortOrder,
        detailPinchGridColumns,
        isDetailTrueMosaic,
        detailListView
    ) {
        value = withContext(Dispatchers.Default) {
            val sorted = when (detailSortOrder) {
                "date_asc", "date_taken_asc" -> detailMedia.sortedWith(
                    compareBy({ if (it.dateTakenMillis > 0) it.dateTakenMillis else it.dateAddedSeconds * 1000L }, { it.id })
                )
                "date_added_asc" -> detailMedia.sortedWith(compareBy({ it.dateAddedSeconds * 1000L }, { it.id }))
                "date_added_desc" -> detailMedia.sortedWith(compareByDescending<MediaItem> { it.dateAddedSeconds * 1000L }.thenBy { it.id })
                "name_asc" -> detailMedia.sortedWith(compareBy({ it.name.lowercase(Locale.getDefault()) }, { it.id }))
                "name_desc" -> detailMedia.sortedWith(compareByDescending<MediaItem> { it.name.lowercase(Locale.getDefault()) }.thenBy { it.id })
                "size_asc" -> detailMedia.sortedWith(compareBy<MediaItem> { it.sizeBytes }.thenBy { it.id })
                "size_desc" -> detailMedia.sortedWith(compareByDescending<MediaItem> { it.sizeBytes }.thenBy { it.id })
                "random" -> com.amresalehin.emregallery.data.RandomSortOrder.sortMedia(detailMedia)
                else -> detailMedia.sortedWith(
                    compareByDescending<MediaItem> { if (it.dateTakenMillis > 0) it.dateTakenMillis else it.dateAddedSeconds * 1000L }.thenBy { it.id }
                )
            }
            val groups = groupMediaBy(sorted, detailGroupBy, detailFolderSortOrder)
            if (detailListView) {
                groups.map { group -> group to emptyList() }
            } else {
                buildGroupedRows(
                    groups = groups,
                    columns = detailPinchGridColumns,
                    isTrueMosaic = isDetailTrueMosaic
                )
            }
        }
    }
    val detailViewerOrderedMedia = remember(detailGroupedRows, detailListView) {
        if (detailListView) {
            detailGroupedRows.flatMap { (group, _) -> group.items }
        } else {
            flattenHomeGridRows(detailGroupedRows)
        }
    }
    val collapsedLabelSet = collapsedDayLabels.toSet()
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

    BackHandler(
        enabled = isVisible && (
            isBulkManagingPersonFaces ||
                selectedPersonId != null ||
                activeSubView != PeopleSubView.GRID ||
                isMainPhotoSearchActive
            )
    ) {
        focusManager.clearFocus()
        keyboardController?.hide()
        when {
            isBulkManagingPersonFaces -> {
                isBulkManagingPersonFaces = false
            }
            selectedPersonId != null -> {
                if (hasActiveDetailFilters) {
                    detailSearchQuery = ""
                    detailCoPersonIds = emptyList()
                    detailLocationFilter = null
                    detailDateRangeFilter = null
                } else if (initialPersonId != null && selectedPersonId == initialPersonId) {
                    onBack()
                } else {
                    selectedPersonId = null
                }
            }
            activeSubView != PeopleSubView.GRID -> {
                activeSubView = PeopleSubView.GRID
            }
            isMainPhotoSearchActive -> {
                searchQuery = ""
                selectedPeopleFilterIds = emptyList()
                selectedLocationFilter = null
                selectedDateRangeFilter = null
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        if (selectedPersonId == null && activeSubView == PeopleSubView.UNKNOWN_FACES) {
            UnknownFacesCollectionView(
                unknownFaces = unknownFaces,
                namedPrototypes = namedPrototypes,
                peopleById = peopleById,
                engineId = selectedEngineId,
                onBack = { activeSubView = PeopleSubView.GRID },
                onAssignSingleFace = { face ->
                    facesToAssign = listOf(face.toFaceKey())
                    assignTargetFace = face
                    assignExcludePersonId = null
                    assignSourceMediaUri = face.mediaUri
                },
                onQuickAssignFaces = { keys, targetPersonId ->
                    val engId = selectedEngineId
                    reloadScope.launch(Dispatchers.IO) {
                        store.assignFacesToPerson(
                            faces = keys,
                            targetPersonId = targetPersonId,
                            engineId = engId
                        )
                        reload()
                    }
                },
                onBulkAssignFaces = { keys ->
                    facesToAssign = keys
                    assignTargetFace = null
                    assignExcludePersonId = null
                    assignSourceMediaUri = null
                },
                onBulkCreatePerson = { keys ->
                    facesToSplit = keys
                },
                onDismissFaces = { keys ->
                    val engId = selectedEngineId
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
                onEditFaceBox = { face ->
                    faceToEditBox = face
                }
            )
        } else if (selectedPersonId == null && activeSubView == PeopleSubView.REVIEW_QUEUE) {
            FaceReviewQueueView(
                suggestions = pendingSuggestions,
                peopleById = peopleById,
                engineId = selectedEngineId,
                onBack = { activeSubView = PeopleSubView.GRID },
                onAccept = { suggestion ->
                    reloadScope.launch(Dispatchers.IO) {
                        store.acceptSuggestion(suggestion.id)
                        reload()
                    }
                },
                onReject = { suggestion ->
                    reloadScope.launch(Dispatchers.IO) {
                        store.rejectSuggestion(suggestion.id)
                        reload()
                    }
                },
                onAssignOther = { suggestion ->
                    facesToAssign = listOf(suggestion.mediaUri to suggestion.faceIndex)
                    assignExcludePersonId = suggestion.suggestedPersonId
                    assignSourceMediaUri = suggestion.mediaUri
                }
            )
        } else if (selectedPersonId == null && activeSubView == PeopleSubView.HIDDEN_PEOPLE) {
            HiddenPeopleManagementView(
                hiddenPeople = hiddenPeople,
                onBack = { activeSubView = PeopleSubView.GRID },
                onInspectPerson = { person ->
                    selectedPersonId = person.id
                },
                onRestorePerson = { person ->
                    reloadScope.launch(Dispatchers.IO) {
                        store.setPersonHidden(person.id, false)
                        reload()
                    }
                },
                onRestoreAll = {
                    val ids = hiddenPeople.map { it.id }
                    reloadScope.launch(Dispatchers.IO) {
                        ids.forEach { id -> store.setPersonHidden(id, false) }
                        reload()
                    }
                }
            )
        } else if (selectedPersonId == null) {
            // Floating capsule search bar matching FavouritesScreen / BinScreen
            Row(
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
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = onBack,
                            modifier = Modifier.size(40.dp)
                        ) {
                            Icon(
                                Icons.Default.ArrowBack,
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
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                        if (searchQuery.isNotEmpty()) {
                            IconButton(
                                onClick = { searchQuery = "" },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    Icons.Default.Close,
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
                                imageVector = Icons.Default.MoreVert,
                                contentDescription = "View options",
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }

            PeopleSearchFilterRow(
                selectedPeople = activeMainPeopleSummaries,
                selectedLocation = activeMainLocation,
                selectedDateRangeLabel = activeMainDateRangeLabel,
                isPersonDetailMode = false,
                onOpenPeoplePicker = { showPeoplePickerSheet = true },
                onOpenLocationPicker = { showLocationPickerSheet = true },
                onOpenDateRangePicker = { showDateRangePickerSheet = true },
                onClearPeople = {
                    if (selectedPeopleFilterIds.isNotEmpty()) selectedPeopleFilterIds = emptyList()
                    else searchQuery = ""
                },
                onClearLocation = {
                    if (!selectedLocationFilter.isNullOrBlank()) selectedLocationFilter = null
                    else searchQuery = ""
                },
                onClearDateRange = {
                    if (selectedDateRangeFilter != null) selectedDateRangeFilter = null
                    else searchQuery = ""
                },
                onClearAll = {
                    searchQuery = ""
                    selectedPeopleFilterIds = emptyList()
                    selectedLocationFilter = null
                    selectedDateRangeFilter = null
                },
                showManagementShortcuts = !isMainPhotoSearchActive,
                unknownFaceCount = unknownFaceCount,
                reviewCount = pendingSuggestions.size,
                duplicateSuggestionCount = duplicateSuggestions.size,
                hiddenCount = hiddenPeople.size,
                canMerge = visiblePeople.size >= 2,
                hasPets = hasPets,
                selectedCategory = selectedCategory,
                onSelectCategory = { selectedCategory = it },
                onOpenUnknownFaces = { activeSubView = PeopleSubView.UNKNOWN_FACES },
                onOpenReviewQueue = { activeSubView = PeopleSubView.REVIEW_QUEUE },
                onOpenDuplicateSuggestions = { showDuplicateSuggestionsSheet = true },
                onOpenMergePeople = {
                    mergeInitialIds = emptyList()
                    showMergeMultipleSheet = true
                },
                onOpenHiddenPeople = { activeSubView = PeopleSubView.HIDDEN_PEOPLE },
                modifier = Modifier.padding(bottom = 6.dp)
            )

            // Photo Search Results when multiple people, location, or date range are active
            if (isMainPhotoSearchActive) {
                val mainDensity = LocalDensity.current
                val initialMainWidth = (LocalConfiguration.current.screenWidthDp.dp - 32.dp).coerceAtLeast(120.dp)
                var mainContainerWidth by remember(initialMainWidth) { mutableStateOf(initialMainWidth) }
                val mainNormStyle = normalizeHomeGridStyle(gridStyle)
                val isMainTrueMosaic = mainNormStyle == "mosaic"

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .onSizeChanged { size ->
                            if (size.width > 0) {
                                mainContainerWidth = (with(mainDensity) { size.width.toDp() } - 32.dp)
                                    .coerceAtLeast(120.dp)
                            }
                        }
                ) {
                    LazyColumn(
                        state = mainSearchListState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 28.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        item(key = "people_search_results_header") {
                            PeopleSearchResultsHeader(
                                people = activeMainPeopleSummaries,
                                locationLabel = activeMainLocation,
                                dateRangeLabel = activeMainDateRangeLabel,
                                resultCount = mainSearchMedia.size,
                                onClear = {
                                    searchQuery = ""
                                    selectedPeopleFilterIds = emptyList()
                                    selectedLocationFilter = null
                                    selectedDateRangeFilter = null
                                }
                            )
                        }

                        if (mainSearchMedia.isEmpty()) {
                            item(key = "people_search_empty") {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 48.dp, horizontal = 24.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.SearchOff,
                                        contentDescription = null,
                                        modifier = Modifier.size(44.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = "No photos",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        textAlign = TextAlign.Center
                                    )
                                    TextButton(
                                        onClick = {
                                            searchQuery = ""
                                            selectedPeopleFilterIds = emptyList()
                                            selectedLocationFilter = null
                                            selectedDateRangeFilter = null
                                        }
                                    ) {
                                        Text("Clear filters")
                                    }
                                }
                            }
                        } else {
                            mainSearchGroupedRows.forEach { (group, rowChunks) ->
                                if (group.dayLabel.isNotBlank()) {
                                    item(key = "main_search_header_${group.dayKey}", contentType = "header") {
                                        HomeGroupHeader(
                                            group = group,
                                            isExpanded = true,
                                            onToggleExpand = {}
                                        )
                                    }
                                }
                                items(
                                    count = rowChunks.size,
                                    key = { rIdx -> "main_search_${group.dayKey}_row_${rowChunks[rIdx].first().uri}" },
                                    contentType = { rIdx ->
                                        if (isMainTrueMosaic) "mosaic_quilt_${rowChunks[rIdx].size}" else "photo_row"
                                    }
                                ) { rowIndex ->
                                    val openHandler: (MediaItem) -> Unit = { clicked ->
                                        if (onOpenPersonMedia != null) {
                                            onOpenPersonMedia(clicked, mainSearchViewerOrderedMedia)
                                        } else {
                                            onOpenMedia(clicked)
                                        }
                                    }
                                    if (isMainTrueMosaic) {
                                        TrueMosaicRow(
                                            items = rowChunks[rowIndex],
                                            containerWidth = mainContainerWidth,
                                            columns = gridColumns.coerceIn(1, 6),
                                            blockIndex = rowIndex,
                                            isLastRowInGroup = (rowIndex == rowChunks.lastIndex),
                                            onOpen = openHandler
                                        )
                                    } else {
                                        JustifiedMosaicRow(
                                            items = rowChunks[rowIndex],
                                            containerWidth = mainContainerWidth,
                                            rowIndex = rowIndex,
                                            isSquare = (mainNormStyle == "square"),
                                            onOpen = openHandler
                                        )
                                    }
                                }
                            }
                        }
                    }
                    val showMainSearchBackToTop by remember(mainSearchListState) {
                        derivedStateOf {
                            mainSearchListState.firstVisibleItemIndex > 0 ||
                                mainSearchListState.firstVisibleItemScrollOffset > 0
                        }
                    }
                    HomeFastScrollbar(
                        listState = mainSearchListState,
                        topContentPadding = 8.dp,
                        bottomContentPadding = 28.dp,
                        thumbColor = MaterialTheme.colorScheme.primary
                    )
                    CollectionBackToTopButton(
                        visible = showMainSearchBackToTop,
                        onClick = { reloadScope.launch { mainSearchListState.animateScrollToItem(0) } },
                        bottomPadding = 20.dp
                    )
                }
            } else if (sortedMatchingPeople.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize().padding(28.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            Icons.Default.Face,
                            contentDescription = null,
                            modifier = Modifier.size(48.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = if (searchQuery.isBlank()) "No face groups found yet" else "No matching people",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Medium,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            text = if (searchQuery.isBlank()) "Scan photos in Index Status to identify people and group their faces." else "Try another name or clear your search.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                        if (searchQuery.isBlank()) {
                            Button(onClick = onOpenIndexStatus) {
                                Text("Open Index Status")
                            }
                        } else {
                            TextButton(onClick = { searchQuery = "" }) {
                                Text("Clear search")
                            }
                        }
                    }
                }
            } else {
                Box(Modifier.fillMaxSize()) {
                    LazyVerticalGrid(
                        state = peopleGridState,
                        columns = GridCells.Fixed(3),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 32.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        if (peopleGroupByInitials) {
                            peopleInitialGroups.forEach { (initial, people) ->
                                item(
                                    key = "people_initial_header_$initial",
                                    span = { GridItemSpan(maxLineSpan) },
                                    contentType = "people_initial_header"
                                ) {
                                    Text(
                                        text = initial,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(top = 2.dp, bottom = 2.dp),
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                                gridItems(
                                    items = people,
                                    key = { it.id },
                                    contentType = { "people_grid_item" }
                                ) { person ->
                                    PeopleGridItem(person = person) {
                                        selectedPersonId = person.id
                                    }
                                }
                            }
                        } else {
                            gridItems(
                                items = sortedMatchingPeople,
                                key = { it.id },
                                contentType = { "people_grid_item" }
                            ) { person ->
                                PeopleGridItem(person = person) {
                                    selectedPersonId = person.id
                                }
                            }
                        }
                    }
                    val showPeopleBackToTop by remember(peopleGridState) {
                        derivedStateOf {
                            peopleGridState.firstVisibleItemIndex > 0 ||
                                peopleGridState.firstVisibleItemScrollOffset > 0
                        }
                    }
                    HomeFastGridScrollbar(
                        gridState = peopleGridState,
                        thumbColor = MaterialTheme.colorScheme.primary,
                        sections = peopleScrollbarSections,
                        previewSections = peopleScrollbarPreviewSections
                    )
                    CollectionBackToTopButton(
                        visible = showPeopleBackToTop,
                        onClick = { reloadScope.launch { peopleGridState.animateScrollToItem(0) } },
                        bottomPadding = 20.dp
                    )
                }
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
            Row(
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
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = {
                                if (initialPersonId != null && selectedPersonId == initialPersonId) {
                                    onBack()
                                } else {
                                    selectedPersonId = null
                                }
                            },
                            modifier = Modifier.size(40.dp)
                        ) {
                            Icon(
                                Icons.Default.ArrowBack,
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
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                        if (detailSearchQuery.isNotEmpty()) {
                            IconButton(
                                onClick = { detailSearchQuery = "" },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    Icons.Default.Close,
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
                                Icons.Default.Tune,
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
                                    Icons.Default.MoreVert,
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
                            leadingIcon = { Icon(Icons.Default.Person, contentDescription = null) },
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
                            text = { Text("Correction history") },
                            leadingIcon = { Icon(Icons.Default.History, contentDescription = null) },
                            onClick = {
                                personMenuExpanded = false
                                reloadScope.launch {
                                    val loaded = withContext(Dispatchers.IO) {
                                        store.getCorrectionHistory(engineId = selectedEngineId, includeReverted = true)
                                    }
                                    correctionHistory = loaded
                                }
                                showCorrectionHistorySheet = true
                            }
                        )
                        DropdownMenuItem(
                            text = { Text(if (selectedPerson?.isHidden == true) "Restore person" else "Hide person") },
                            leadingIcon = {
                                Icon(
                                    if (selectedPerson?.isHidden == true) Icons.Default.Visibility else Icons.Default.VisibilityOff,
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
                },
                modifier = Modifier.padding(bottom = 4.dp)
            )

            val detailDensity = LocalDensity.current
            val initialDetailWidth = (LocalConfiguration.current.screenWidthDp.dp - 32.dp).coerceAtLeast(120.dp)
            var detailContainerWidth by remember(initialDetailWidth) { mutableStateOf(initialDetailWidth) }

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
                    modifier = Modifier
                        .fillMaxSize()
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
                                                Icons.Default.Edit,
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

                            if (detailBaseMedia.size > 3) {
                                LazyRow(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 4.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    item(key = "tab_all") {
                                        PeopleMinimalPill(
                                            label = "All",
                                            selected = personDetailTab == PersonDetailTab.ALL,
                                            onClick = {
                                                personDetailTab = PersonDetailTab.ALL
                                                selectedDetailYear = null
                                            }
                                        )
                                    }
                                    item(key = "tab_highlights") {
                                        PeopleMinimalPill(
                                            label = "Highlights",
                                            selected = personDetailTab == PersonDetailTab.HIGHLIGHTS,
                                            leadingIcon = Icons.Default.AutoAwesome,
                                            onClick = {
                                                personDetailTab = PersonDetailTab.HIGHLIGHTS
                                                selectedDetailYear = null
                                            }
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
                                                }
                                            )
                                        }
                                    }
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
                                        reloadScope.launch(Dispatchers.IO) {
                                            store.acceptSuggestion(suggestion.id)
                                            reload()
                                        }
                                    },
                                    onRejectReview = { suggestion ->
                                        reloadScope.launch(Dispatchers.IO) {
                                            store.rejectSuggestion(suggestion.id)
                                            reload()
                                        }
                                    }
                                )
                            }
                        }
                    }

                    if (detailMedia.isEmpty()) {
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
                                    HomeGroupHeader(
                                        group = group,
                                        isExpanded = isExpanded,
                                        onToggleExpand = {
                                            if (isExpanded) collapsedDayLabels.add(group.dayLabel)
                                            else collapsedDayLabels.remove(group.dayLabel)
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
                                        selected = false,
                                        onClick = {
                                            if (onOpenPersonMedia != null) {
                                                onOpenPersonMedia(item, detailViewerOrderedMedia)
                                            } else {
                                                onOpenMedia(item)
                                            }
                                        },
                                        onLongClick = {}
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
                                    val openHandler: (MediaItem) -> Unit = { clicked ->
                                        if (onOpenPersonMedia != null) {
                                            onOpenPersonMedia(clicked, detailViewerOrderedMedia)
                                        } else {
                                            onOpenMedia(clicked)
                                        }
                                    }
                                    if (isDetailTrueMosaic) {
                                        TrueMosaicRow(
                                            items = rowChunks[rowIndex],
                                            containerWidth = detailContainerWidth,
                                            columns = detailPinchGridColumns,
                                            blockIndex = rowIndex,
                                            isLastRowInGroup = (rowIndex == rowChunks.lastIndex),
                                            onOpen = openHandler
                                        )
                                    } else {
                                        JustifiedMosaicRow(
                                            items = rowChunks[rowIndex],
                                            containerWidth = detailContainerWidth,
                                            rowIndex = rowIndex,
                                            isSquare = (normalizedDetailGridStyle == "square"),
                                            onOpen = openHandler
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
                        visible = showDetailBackToTop,
                        onClick = { reloadScope.launch { detailListState.scrollToItem(0) } }
                    )
                }
            }
        }
    }
    SnackbarHost(
        hostState = snackbarHostState,
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .navigationBarsPadding()
            .padding(bottom = 12.dp)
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
            subtitle = if (selectedPersonId != null) {
                "Select one or more people appearing in the same photos"
            } else {
                "Select people to find photos where they appear together"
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
        val suggestedForSheet = remember(targetFaceForSheet, namedPrototypes, assignExcludePersonId) {
            if (targetFaceForSheet == null || namedPrototypes.isEmpty()) emptyList()
            else UnknownFacesEngine.suggestIdentitiesForFace(
                face = targetFaceForSheet,
                namedPrototypes = namedPrototypes.filter { it.personId != assignExcludePersonId },
                maxSuggestions = 3
            )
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
                    reload(forceRefresh = true)
                }
            }
        )
    }

    val activeFacesToSplit = facesToSplit
    if (activeFacesToSplit != null && activeFacesToSplit.isNotEmpty()) {
        SplitIntoNewPersonDialog(
            title = "New person",
            description = "",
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

    if (showDuplicateSuggestionsSheet) {
        DuplicateMergeSuggestionsSheet(
            suggestions = duplicateSuggestions,
            peopleById = peopleById,
            onDismiss = { showDuplicateSuggestionsSheet = false },
            onMergePair = { sourceId, targetId ->
                reloadScope.launch {
                    val snapshot = withContext(Dispatchers.IO) {
                        store.mergePeopleWithUndoSnapshot(listOf(sourceId), targetId, engineId = selectedEngineId)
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
            },
            onDismissPair = { personAId, personBId ->
                reloadScope.launch(Dispatchers.IO) {
                    store.dismissMergeSuggestion(personAId, personBId, engineId = selectedEngineId)
                    reload()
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

    // Rename Person Dialog
    val currentRenamePersonId = renamePersonId
    if (currentRenamePersonId != null) {
        val targetId = currentRenamePersonId
        AlertDialog(
            onDismissRequest = { renamePersonId = null },
            title = { Text(if (renameValue.isBlank()) "Name this person" else "Rename person") },
            text = {
                OutlinedTextField(
                    value = renameValue,
                    onValueChange = { renameValue = it },
                    singleLine = true,
                    label = { Text("Name") },
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val cleanName = renameValue.trim()
                        val target = targetId
                        renamePersonId = null
                        if (cleanName.isNotBlank()) {
                            reloadScope.launch(Dispatchers.IO) {
                                store.renamePerson(target, cleanName)
                                reload()
                            }
                        }
                    },
                    enabled = renameValue.isNotBlank()
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { renamePersonId = null }) { Text("Cancel") }
            }
        )
    }

    // Merge People Dialog
    val currentPersonToMerge = personToMerge
    if (currentPersonToMerge != null) {
        val sourcePerson = currentPersonToMerge
        val mergeCandidates = visiblePeople.filter { it.id != sourcePerson.id }

        AlertDialog(
            onDismissRequest = { personToMerge = null },
            title = { Text("Merge with someone") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Select the person to combine with ${if (sourcePerson.isNamed) sourcePerson.displayName else "this person"}:",
                        style = MaterialTheme.typography.bodySmall
                    )
                    mergeCandidates.forEach { candidate ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (selectedTargetMergeId == candidate.id) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { selectedTargetMergeId = candidate.id }
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(
                                    selected = selectedTargetMergeId == candidate.id,
                                    onClick = { selectedTargetMergeId = candidate.id }
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    if (candidate.isNamed) candidate.displayName else "Unnamed (${candidate.faceCount} photos)",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val targetMerge = selectedTargetMergeId
                        if (targetMerge != null) {
                            val srcId = sourcePerson.id
                            selectedPersonId = targetMerge
                            personToMerge = null
                            selectedTargetMergeId = null
                            reloadScope.launch(Dispatchers.IO) {
                                store.mergePeople(srcId, targetMerge)
                                reload()
                            }
                        }
                    },
                    enabled = selectedTargetMergeId != null
                ) {
                    Text("Merge")
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    personToMerge = null
                    selectedTargetMergeId = null
                }) {
                    Text("Cancel")
                }
            }
        )
    }

    // Single Photo Action Dialog (Set Cover / Remove Face)
    val currentSelectedMediaForAction = selectedMediaForAction
    val currentSelectedPersonId = selectedPersonId
    if (currentSelectedMediaForAction != null && currentSelectedPersonId != null) {
        val activeMedia = currentSelectedMediaForAction
        val activePersonId = currentSelectedPersonId

        AlertDialog(
            onDismissRequest = { selectedMediaForAction = null },
            title = { Text("Photo options") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(
                        onClick = {
                            val pId = activePersonId
                            val mUri = activeMedia.uri
                            selectedMediaForAction = null
                            reloadScope.launch(Dispatchers.IO) {
                                store.setPersonCover(pId, mUri)
                                reload()
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Photo, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Use as representative cover")
                    }
                    TextButton(
                        onClick = {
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
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.PersonAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Reassign face to another person")
                    }
                    TextButton(
                        onClick = {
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
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurface)
                    ) {
                        Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Remove face from this person")
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { selectedMediaForAction = null }) { Text("Close") }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PeopleViewOptionsBottomSheet(
    groupByInitials: Boolean,
    sortBy: String,
    sortDirection: String,
    selectedEngineId: String,
    engineSelectionEnabled: Boolean,
    onEngineChange: (String) -> Unit,
    onApply: (groupByInitials: Boolean, sortBy: String, sortDirection: String) -> Unit
) {
    var tempGroupByInitials by remember(groupByInitials) {
        mutableStateOf(groupByInitials)
    }
    var tempSortBy by remember(sortBy) {
        mutableStateOf(sortBy)
    }
    var tempSortDirection by remember(sortDirection) {
        mutableStateOf(sortDirection)
    }
    val applySelections = {
        onApply(tempGroupByInitials, tempSortBy, tempSortDirection)
    }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        sheetState = sheetState,
        onDismissRequest = applySelections,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 36.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            Text(
                text = "Face Engine",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                PeopleViewOptionCard(
                    label = "Buffalo-L",
                    icon = Icons.Default.Face,
                    selected = selectedEngineId == BuffaloLFaceEngine.ENGINE_ID,
                    testTag = "people_engine_buffalo_l",
                    enabled = engineSelectionEnabled,
                    modifier = Modifier.weight(1f),
                    onClick = { onEngineChange(BuffaloLFaceEngine.ENGINE_ID) }
                )
                PeopleViewOptionCard(
                    label = "YOLO5",
                    icon = Icons.Default.AutoAwesome,
                    selected = selectedEngineId == EnteFaceConstants.ENGINE_ID,
                    testTag = "people_engine_ente",
                    enabled = engineSelectionEnabled,
                    labelMaxLines = 2,
                    modifier = Modifier.weight(1f),
                    onClick = { onEngineChange(EnteFaceConstants.ENGINE_ID) }
                )
            }

            Text(
                text = "Group By",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                PeopleViewOptionCard(
                    label = "None",
                    icon = Icons.Default.Block,
                    selected = !tempGroupByInitials,
                    testTag = "people_group_none",
                    modifier = Modifier.weight(1f),
                    onClick = { tempGroupByInitials = false }
                )
                PeopleViewOptionCard(
                    label = "Initials",
                    icon = Icons.Default.TextFields,
                    selected = tempGroupByInitials,
                    testTag = "people_group_initials",
                    modifier = Modifier.weight(1f),
                    onClick = { tempGroupByInitials = true }
                )
            }

            Text(
                text = "Sort By",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                PeopleViewOptionCard(
                    label = "Count",
                    icon = Icons.Default.BarChart,
                    selected = tempSortBy == "count",
                    sortDirection = tempSortDirection,
                    testTag = "people_sort_count",
                    modifier = Modifier.weight(1f),
                    onClick = {
                        if (tempSortBy == "count") {
                            tempSortDirection = if (tempSortDirection == "asc") "desc" else "asc"
                        } else {
                            tempSortBy = "count"
                            tempSortDirection = "desc"
                        }
                    },
                    onAscendingClick = {
                        tempSortBy = "count"
                        tempSortDirection = "asc"
                    },
                    onDescendingClick = {
                        tempSortBy = "count"
                        tempSortDirection = "desc"
                    }
                )
                PeopleViewOptionCard(
                    label = "Initial",
                    icon = Icons.Default.SortByAlpha,
                    selected = tempSortBy == "initial",
                    sortDirection = tempSortDirection,
                    testTag = "people_sort_initial",
                    modifier = Modifier.weight(1f),
                    onClick = {
                        if (tempSortBy == "initial") {
                            tempSortDirection = if (tempSortDirection == "asc") "desc" else "asc"
                        } else {
                            tempSortBy = "initial"
                            tempSortDirection = "asc"
                        }
                    },
                    onAscendingClick = {
                        tempSortBy = "initial"
                        tempSortDirection = "asc"
                    },
                    onDescendingClick = {
                        tempSortBy = "initial"
                        tempSortDirection = "desc"
                    }
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    onClick = {
                        tempGroupByInitials = false
                        tempSortBy = "count"
                        tempSortDirection = "desc"
                    },
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("people_view_options_reset")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            Icons.Default.RestartAlt,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Reset to Default",
                            fontWeight = FontWeight.SemiBold,
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PeopleViewOptionCard(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    testTag: String,
    modifier: Modifier = Modifier,
    sortDirection: String? = null,
    onAscendingClick: (() -> Unit)? = null,
    onDescendingClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    labelMaxLines: Int = 1,
    onClick: () -> Unit
) {
    Surface(
        onClick = { if (enabled) onClick() },
        shape = RoundedCornerShape(14.dp),
        color = if (selected) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = if (selected) {
            BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline)
        } else {
            BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        },
        modifier = modifier
            .height(if (labelMaxLines > 1) 88.dp else 82.dp)
            .alpha(if (enabled) 1f else 0.5f)
            .testTag(testTag)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(24.dp),
                    tint = if (selected) {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    }
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (selected && sortDirection == null) {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = "Selected",
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                    if (sortDirection != null && onAscendingClick != null && onDescendingClick != null) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(
                                    if (selected) {
                                        MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.10f)
                                    } else {
                                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.04f)
                                    }
                                )
                                .padding(horizontal = 2.dp, vertical = 2.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(18.dp)
                                    .clickable(onClick = onAscendingClick),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ArrowUpward,
                                    contentDescription = "Ascending",
                                    modifier = Modifier.size(14.dp),
                                    tint = if (selected && sortDirection == "asc") {
                                        MaterialTheme.colorScheme.onSecondaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                                    }
                                )
                            }
                            Spacer(Modifier.height(2.dp))
                            Box(
                                modifier = Modifier
                                    .size(18.dp)
                                    .clickable(onClick = onDescendingClick),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ArrowDownward,
                                    contentDescription = "Descending",
                                    modifier = Modifier.size(14.dp),
                                    tint = if (selected && sortDirection == "desc") {
                                        MaterialTheme.colorScheme.onSecondaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                                    }
                                )
                            }
                        }
                    }
                }
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected) {
                    MaterialTheme.colorScheme.onSecondaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                maxLines = labelMaxLines,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun PeopleGridItem(
    person: PersonSummary,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(contentAlignment = Alignment.TopEnd) {
            PersonAvatar(person = person, size = 108.dp)
            if (person.isPinned) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.surface),
                    modifier = Modifier
                        .padding(4.dp)
                        .size(22.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.Star,
                            contentDescription = "Pinned",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                }
            }
        }
        if (person.isNamed && person.displayName.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = person.displayName,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Normal,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
internal fun PersonAvatar(
    person: PersonSummary,
    size: androidx.compose.ui.unit.Dp = 88.dp,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val targetUri = person.portraitUri ?: person.sampleUri
    val faceIndex = person.portraitFaceIndex ?: 0
    val parsedUri = remember(targetUri) {
        targetUri?.let { runCatching { Uri.parse(it) }.getOrNull() }
    }
    var faceBitmap by remember(
        person.id,
        targetUri,
        faceIndex,
        person.portraitBounds,
        person.engineId
    ) {
        mutableStateOf(
            parsedUri?.let { uri ->
                FaceThumbnailHelper.peekMemoryCache(
                    uri = uri,
                    faceIndex = faceIndex,
                    engineId = person.engineId,
                    providedBounds = person.portraitBounds,
                    cropExpansion = 0.65f,
                    squareCrop = true
                )
            }
        )
    }

    LaunchedEffect(
        person.id,
        targetUri,
        faceIndex,
        person.portraitBounds,
        person.engineId
    ) {
        if (faceBitmap != null) return@LaunchedEffect
        val uri = parsedUri ?: return@LaunchedEffect
        faceBitmap = FaceThumbnailHelper.getFaceCropSuspending(
            context = context,
            uri = uri,
            faceIndex = faceIndex,
            engineId = person.engineId,
            providedBounds = person.portraitBounds,
            // Detector boxes tightly follow facial features; include the head and
            // surrounding context in a square crop for a less zoomed avatar.
            cropExpansion = 0.65f,
            squareCrop = true
        )
    }

    val currentFaceBitmap = faceBitmap
    val currentImageBitmap = remember(currentFaceBitmap) { currentFaceBitmap?.asImageBitmap() }
    if (currentImageBitmap != null) {
        androidx.compose.foundation.Image(
            bitmap = currentImageBitmap,
            contentDescription = if (person.isNamed) person.displayName else "Person",
            modifier = modifier
                .size(size)
                .clip(CircleShape),
            contentScale = ContentScale.Crop
        )
    } else {
        Surface(
            modifier = modifier.size(size),
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primaryContainer
        ) {
            Box(contentAlignment = Alignment.Center) {
                if (person.isNamed && person.displayName.isNotBlank()) {
                    Text(
                        text = person.displayName.trim().take(1).uppercase(),
                        style = MaterialTheme.typography.titleMedium.copy(fontSize = (size.value * 0.38f).sp),
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                } else {
                    Icon(
                        Icons.Default.Face,
                        contentDescription = null,
                        modifier = Modifier.size(size * 0.45f),
                        tint = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }
        }
    }
}

