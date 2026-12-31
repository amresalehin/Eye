package com.amresalehin.emre.search

import android.Manifest
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.saveable.rememberSaveable
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material3.*
import com.amresalehin.emre.ai.settings.AiStoreEvents
import com.amresalehin.emre.ai.embeddings.MediaKnowledgeEvents
import com.amresalehin.emre.ai.embeddings.SemanticStoreEvents
import com.amresalehin.emre.people.data.FaceRecognitionSettings
import com.amresalehin.emre.people.data.FaceStoreEvents
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.amresalehin.emre.ai.ocr.TesseractOcr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.util.*
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.PhotoAlbum
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import com.amresalehin.emre.core.catalog.CustomAlbum
import com.amresalehin.emre.core.catalog.MediaColorEvents
import com.amresalehin.emre.core.catalog.MediaColorPaletteStore
import com.amresalehin.emre.core.catalog.MediaItem
import com.amresalehin.emre.core.catalog.MediaNoteEvents
import com.amresalehin.emre.core.catalog.NamedColorFilter
import com.amresalehin.emre.core.catalog.RandomSortOrder
import com.amresalehin.emre.core.media.ThumbnailUtils
import com.amresalehin.emre.core.media.SimilarMediaFinder
import com.amresalehin.emre.core.media.SimilarMediaMatch
import com.amresalehin.emre.core.media.hasMediaLocationPermission
import com.amresalehin.emre.core.ui.rememberAutoHideFilterRow
import com.amresalehin.emre.core.ui.shouldInterceptSearchBack
import com.amresalehin.emre.gallery.albums.CatalogueSelectionBadge
import com.amresalehin.emre.gallery.home.DayGroup
import com.amresalehin.emre.gallery.home.FastScrollSection
import com.amresalehin.emre.gallery.home.HomeFastScrollbar
import com.amresalehin.emre.gallery.home.HomeSlideSelectionController
import com.amresalehin.emre.gallery.home.HomeViewOptionsBottomSheet
import com.amresalehin.emre.gallery.home.JustifiedMosaicRow
import com.amresalehin.emre.gallery.home.ObserveScrollBusy
import com.amresalehin.emre.gallery.home.TrueMosaicRow
import com.amresalehin.emre.gallery.home.buildFastScrollSections
import com.amresalehin.emre.gallery.home.buildFastScrollSortPreviewSections
import com.amresalehin.emre.gallery.home.buildGroupedRows
import com.amresalehin.emre.gallery.home.groupMediaBy
import com.amresalehin.emre.gallery.home.normalizeHomeGridStyle
import com.amresalehin.emre.gallery.home.rememberGalleryFlingBehavior
import com.amresalehin.emre.gallery.map.CustomPlaceStore
import com.amresalehin.emre.gallery.map.PhotoMapLocationCache
import com.amresalehin.emre.gallery.viewer.FaceCropThumbnail
import com.amresalehin.emre.navigation.HomeSelectionTopBar
import com.amresalehin.emre.navigation.HomeSelectionToolbar
import com.amresalehin.emre.navigation.SearchStage
import com.amresalehin.emre.notes.InAppMarkdownNoteDialog

internal fun shouldExitSearchToOriginOnBack(
    returnToOriginOnActiveFilter: Boolean,
    hasActiveFilter: Boolean
): Boolean = returnToOriginOnActiveFilter && hasActiveFilter

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class, kotlinx.coroutines.FlowPreview::class)
@Composable
fun SearchScreen(
    query: String,
    stage: SearchStage,
    allMedia: List<MediaItem>,
    recentSearches: List<String>,
    customAlbums: List<CustomAlbum>,
    customTagsMap: Map<String, Set<String>>,
    customPeopleMap: Map<String, Set<String>>,
    favourites: Set<String>,
    themePref: String = "system",
    sortOrder: String = "date_desc",
    groupBy: String = "day",
    folderSortOrder: String = "name_asc",
    gridColumns: Int = 3,
    gridStyle: String = "masonry",
    listView: Boolean = false,
    onSortOrderChange: (String) -> Unit = {},
    onGroupByChange: (String) -> Unit = {},
    onFolderSortOrderChange: (String) -> Unit = {},
    onGridColumnsChange: (Int) -> Unit = {},
    onGridStyleChange: (String) -> Unit = {},
    onListViewChange: (Boolean) -> Unit = {},
    onQueryChange: (String) -> Unit,
    onSubmitSearch: (String) -> Unit,
    onClearRecent: () -> Unit,
    onBack: () -> Unit,
    onOpenMedia: (MediaItem, List<MediaItem>) -> Unit,
    onOpenSuggestion: (SearchSuggestion) -> Unit,
    initialFilter: SearchFilterState? = null,
    returnToOriginOnActiveFilterBack: Boolean = false,
    onConsumeInitialFilter: () -> Unit = {},
    onShareSelected: (List<MediaItem>) -> Unit = {},
    onMoveSelectedToLocked: (List<MediaItem>) -> Unit = {},
    onMoveSelectedToBin: (List<MediaItem>) -> Unit = {},
    onAddSelectedToAlbum: (List<MediaItem>) -> Unit = {},
    onOpenAskEmre: () -> Unit = {},
    onOpenIndexingStatus: () -> Unit = {},
    onOpenFiles: () -> Unit = {},
    isRefreshing: Boolean = false,
    onRefresh: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // Build the reusable URI lookup off the main thread. Keeping the current media list
    // usable while this map is prepared prevents a large library from blocking composition.
    val allMediaByUri by produceState<Map<String, MediaItem>?>(initialValue = null, allMedia) {
        value = withContext(Dispatchers.Default) { allMedia.associateBy { it.uri } }
    }
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val focusRequester = remember { FocusRequester() }

    val isDark = when (themePref) {
        "dark" -> true
        "light" -> false
        else -> isSystemInDarkTheme()
    }

    val searchEngine = remember { SearchEngine(context) }
    val rawFaceEngineId by remember(context) {
        FaceRecognitionSettings.activeEngineFlow(context)
    }.collectAsStateWithLifecycle()
    val faceEngineId = com.amresalehin.emre.people.data.FaceRecognitionSettings.normalizeEngineId(rawFaceEngineId)
    var faceStoreUpdateTick by remember { mutableIntStateOf(0) }
    var searchSuggestionConfig by remember(context) {
        mutableStateOf(SearchSuggestionLayoutPrefs.load(context))
    }
    var showCustomizeSuggestionsDialog by remember { mutableStateOf(false) }
    var rediscoverShuffleSeed by remember { mutableIntStateOf(0) }
    var activeSuggestionNoteFile by remember { mutableStateOf<java.io.File?>(null) }

    val rediscoverItems by produceState(
        initialValue = emptyList<SearchRediscoverItem>(),
        key1 = allMedia,
        key2 = rediscoverShuffleSeed
    ) {
        value = if (allMedia.isEmpty()) {
            emptyList()
        } else {
            withContext(Dispatchers.Default) {
                computeRediscoverItems(allMedia, shuffleSeed = rediscoverShuffleSeed)
            }
        }
    }

    LaunchedEffect(allMedia, allMediaByUri) {
        if (allMedia.isNotEmpty()) {
            withContext(Dispatchers.Default) {
                searchEngine.prewarmSnapshot(allMedia, allMediaByUri)
            }
        }
    }

    // Reverse Image Search State (uses SimilarMediaFinder embeddings + dHash/colour fallback)
    var reverseImageQueryUri by rememberSaveable { mutableStateOf<String?>(null) }
    var reverseImageMatches by remember { mutableStateOf<List<SimilarMediaMatch>>(emptyList()) }
    var isReverseImageSearching by remember { mutableStateOf(false) }
    val reverseImagePickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { pickedUri ->
        if (pickedUri != null) {
            focusManager.clearFocus()
            keyboardController?.hide()
            reverseImageQueryUri = pickedUri.toString()
        }
    }
    val launchReverseImagePicker: () -> Unit = {
        reverseImagePickerLauncher.launch(
            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
        )
    }
    LaunchedEffect(reverseImageQueryUri, allMedia) {
        val uriStr = reverseImageQueryUri
        if (uriStr == null) {
            reverseImageMatches = emptyList()
            isReverseImageSearching = false
            return@LaunchedEffect
        }
        isReverseImageSearching = true
        val parsedUri = runCatching { Uri.parse(uriStr) }.getOrNull()
        reverseImageMatches = if (parsedUri != null) {
            SimilarMediaFinder.findSimilarByUri(
                context = context,
                imageUri = parsedUri,
                candidates = allMedia
            )
        } else {
            emptyList()
        }
        isReverseImageSearching = false
    }

    // Search & Filter State
    var filterState by remember { mutableStateOf(SearchFilterState()) }
    var pendingLocationFilter by remember { mutableStateOf<SearchFilterState?>(null) }
    val locationPermissionLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { granted ->
        val requestedFilter = pendingLocationFilter
        pendingLocationFilter = null
        if (granted && PhotoMapLocationCache.hasMediaLocationPermission(context)) {
            requestedFilter?.let { filterState = it }
        } else if (requestedFilter != null) {
            Toast.makeText(
                context,
                "Allow media location access to use location filters.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    fun applyFilter(newFilter: SearchFilterState) {
        if (
            newFilter.gpsFilter != GpsFilter.ALL &&
            !PhotoMapLocationCache.hasMediaLocationPermission(context)
        ) {
            pendingLocationFilter = newFilter
            filterState = newFilter.copy(gpsFilter = GpsFilter.ALL)
            locationPermissionLauncher.launch(Manifest.permission.ACCESS_MEDIA_LOCATION)
        } else {
            pendingLocationFilter = null
            filterState = newFilter
        }
    }

    var showViewOptionsSheet by remember { mutableStateOf(false) }
    var showDatePickerDialog by remember { mutableStateOf(false) }

    // Treat filtered Discovery destinations as result screens as well.
    val isResultsScreen = stage == SearchStage.RESULTS ||
        (!filterState.isDefault && stage == SearchStage.DISCOVERY)
    val submittedResultsListState = rememberLazyListState()
    ObserveScrollBusy("search_results_scroll") { submittedResultsListState.isScrollInProgress }
    val showResultFilterRow = rememberAutoHideFilterRow(
        listState = submittedResultsListState,
        enabled = isResultsScreen,
        resetKey = query to filterState
    )

    LaunchedEffect(initialFilter) {
        if (initialFilter != null) {
            applyFilter(initialFilter)
            onConsumeInitialFilter()
        }
    }

    // Collapsed Date Groups State for State C
    val collapsedGroups = remember { mutableStateMapOf<Long, Boolean>() }

    // Discovery Data for State A — peek cached discovery in 0ms on the UI thread (zero
    // full-library scans during composition); if uncached, the effect below populates the
    // fast in-memory pass on Dispatchers.Default before SQLite-backed sections finish.
    var discoveryData by remember {
        mutableStateOf<DiscoveryData?>(searchEngine.peekCachedDiscoveryContent())
    }

    // Live Suggestions for State B
    var liveSuggestions by remember { mutableStateOf<List<SearchSuggestion>>(emptyList()) }

    // Search Results for State C
    var searchResultsData by remember {
        mutableStateOf(SearchResultData(query = "", items = emptyList(), dynamicChips = emptyList(), totalPhotosCount = 0, totalVideosCount = 0))
    }


    // Load Discovery Data when entering Search / changing media / updating AI metadata
    var aiUpdateTick by remember { mutableIntStateOf(0) }
    var semanticUpdateTick by remember { mutableIntStateOf(0) }
    var ocrIndexTick by remember { mutableIntStateOf(0) }
    val noteDataVersion by MediaNoteEvents.dataVersion.collectAsState()
    var colorUpdateTick by remember { mutableIntStateOf(0) }
    var metadataUpdateTick by remember { mutableIntStateOf(0) }
    val customPlaces by remember(context) { CustomPlaceStore.getInstance(context).places }.collectAsState()
    val searchSettings by remember(context) { SearchSettingsStore.settingsFlow(context) }.collectAsState()
    val randomSortSeed by RandomSortOrder.seed.collectAsState()
    val effectiveRandomSeed = if (RandomSortOrder.isRandom(sortOrder)) randomSortSeed else 0L

    // Separate user-driven input changes from background library/index refreshes.
    // Only a new user query/filter/sort gates the UI while Phase 1 runs; background
    // indexing updates refresh results silently in place without blanking the grid.
    val shouldComputeSearchResults = stage == SearchStage.RESULTS || !filterState.isDefault
    val userSearchInputKey = remember(
        query,
        filterState,
        sortOrder,
        effectiveRandomSeed,
        faceEngineId,
        searchSettings
    ) { Any() }
    val searchRefreshKey = remember(
        userSearchInputKey,
        allMedia,
        customAlbums,
        customTagsMap,
        customPeopleMap,
        favourites,
        aiUpdateTick,
        semanticUpdateTick,
        ocrIndexTick,
        noteDataVersion,
        colorUpdateTick,
        metadataUpdateTick,
        customPlaces,
        faceStoreUpdateTick
    ) { Any() }
    var completedUserSearchKey by remember { mutableStateOf<Any?>(null) }
    var isSemanticEnrichmentRunning by remember { mutableStateOf(false) }
    val isSearchRunning = shouldComputeSearchResults &&
        (completedUserSearchKey !== userSearchInputKey ||
            (isSemanticEnrichmentRunning && searchResultsData.items.isEmpty()))
    LaunchedEffect(Unit) {
        AiStoreEvents.updates.debounce(400L).collectLatest { aiUpdateTick++ }
    }
    LaunchedEffect(Unit) {
        com.amresalehin.emre.backup.BackupRestoreEvents.restoreCompleted.collect {
            ocrIndexTick++
            aiUpdateTick++
            faceStoreUpdateTick++
        }
    }
    LaunchedEffect(Unit) {
        val pending = kotlinx.coroutines.flow.MutableStateFlow(0L)
        kotlinx.coroutines.coroutineScope {
            launch {
                SemanticStoreEvents.updates.collect { pending.value++ }
            }
            launch {
                MediaKnowledgeEvents.updates.collect { pending.value++ }
            }
            launch {
                var lastHandled = 0L
                while (true) {
                    delay(1_500L)
                    val current = pending.value
                    if (current != lastHandled && stage != SearchStage.TYPING) {
                        lastHandled = current
                        semanticUpdateTick++
                    }
                }
            }
        }
    }
    // Mirror AlbumsScreen's face-card refresh triggers. Face indexing can update
    // media rows before the aggregate person list emits its people-level event.
    LaunchedEffect(context) {
        merge(
            FaceStoreEvents.peopleUpdates.map { Unit },
            FaceStoreEvents.mediaUpdates.map { Unit }
        ).debounce(180L).collectLatest {
            faceStoreUpdateTick++
        }
    }

    // React immediately (debounced) to live OCR result writes, deletes, and cache clears
    // from Viewer, Background Worker, Foreground Service, or OCR Settings.
    LaunchedEffect(context) {
        var first = true
        com.amresalehin.emre.ai.ocr.OcrSyncEvents.dataVersion
            .debounce(180L)
            .collectLatest {
                if (first) {
                    first = false
                    return@collectLatest
                }
                ocrIndexTick++
            }
    }

    // React (debounced) to MediaColorPaletteStore batch updates so progressive color
    // extraction refreshes results cleanly without cancelling in-flight passes.
    LaunchedEffect(context) {
        var first = true
        MediaColorEvents.dataVersion
            .debounce(250L)
            .collectLatest {
                if (first) {
                    first = false
                    return@collectLatest
                }
                colorUpdateTick++
            }
    }

    // React (debounced) to UnifiedMetadataStore background FTS4 indexing and EXIF edits
    // so instant full-text EXIF/Gear/C2PA results refresh live without cancelling in-flight passes.
    LaunchedEffect(context) {
        var first = true
        com.amresalehin.emre.metadata.MetadataSyncEvents.version
            .debounce(250L)
            .collectLatest {
                if (first) {
                    first = false
                    return@collectLatest
                }
                metadataUpdateTick++
            }
    }

    // Import OCR cache files created by older app versions into the searchable SQLite FTS
    // index. This runs off the UI thread and is incremental; new OCR results index on save.
    LaunchedEffect(allMedia) {
        if (allMedia.isNotEmpty()) {
            delay(1_200)
            val imported = withContext(Dispatchers.IO) {
                TesseractOcr.indexExistingCachedResults(context, allMedia)
            }
            if (imported > 0) ocrIndexTick++
        }
    }
    LaunchedEffect(
        stage,
        allMedia,
        customAlbums,
        customTagsMap,
        customPeopleMap,
        customPlaces,
        favourites,
        aiUpdateTick,
        ocrIndexTick,
        faceEngineId,
        faceStoreUpdateTick
    ) {
        if (stage == SearchStage.DISCOVERY || discoveryData == null) {
            if (discoveryData == null && allMedia.isNotEmpty()) {
                discoveryData = withContext(Dispatchers.Default) {
                    searchEngine.getInstantDiscoveryContent(
                        media = allMedia,
                        customAlbums = customAlbums,
                        customTagsMap = customTagsMap,
                        favourites = favourites
                    )
                }
            }
            discoveryData = searchEngine.getDiscoveryContent(
                media = allMedia,
                customAlbums = customAlbums,
                customTagsMap = customTagsMap,
                customPeopleMap = customPeopleMap,
                favourites = favourites,
                faceEngineId = faceEngineId
            )
        }
    }

    // Dismiss focus/keyboard whenever showing results or an active filter.
    // Never auto-focus or pop the keyboard on Discovery entry; let the user tap the search input explicitly.
    LaunchedEffect(stage, isResultsScreen, initialFilter) {
        if (isResultsScreen || initialFilter != null) {
            focusManager.clearFocus()
            keyboardController?.hide()
        }
    }

    // Debounced Live Suggestions computation for State B
    LaunchedEffect(
        query,
        stage,
        allMedia,
        customAlbums,
        customTagsMap,
        customPeopleMap,
        customPlaces,
        recentSearches,
        aiUpdateTick,
        ocrIndexTick,
        faceEngineId,
        faceStoreUpdateTick
    ) {
        if (stage == SearchStage.TYPING && query.isNotBlank()) {
            delay(45) // Debounce typing; LaunchedEffect automatically cancels stale requests
            val suggestions = searchEngine.getLiveSuggestions(
                query = query,
                media = allMedia,
                recentSearches = recentSearches,
                customAlbums = customAlbums,
                customTagsMap = customTagsMap,
                customPeopleMap = customPeopleMap,
                mediaByUri = allMediaByUri,
                faceEngineId = faceEngineId
            )
            currentCoroutineContext().ensureActive()
            liveSuggestions = suggestions
        } else {
            liveSuggestions = emptyList()
        }
    }

    // Compute Search Results for State C or whenever query/filters/sort/index data change.
    // Background index ticks refresh in place without blanking the results grid.
    LaunchedEffect(searchRefreshKey, stage) {
        if (shouldComputeSearchResults) {
            val isNewUserInput = completedUserSearchKey !== userSearchInputKey
            val needsPhase2Enrichment = query.isNotBlank() || filterState.selectedColor != null
            if (isNewUserInput || !needsPhase2Enrichment) {
                // Phase 1: Instant indexed/lexical results matching live-suggestion speed.
                val fastResults = searchEngine.searchMedia(
                    query = query,
                    media = allMedia,
                    filter = filterState,
                    sortMode = null,
                    customAlbums = customAlbums,
                    customTagsMap = customTagsMap,
                    customPeopleMap = customPeopleMap,
                    favourites = favourites,
                    sortOrder = sortOrder,
                    mediaByUri = allMediaByUri,
                    faceEngineId = faceEngineId,
                    includeHeavyEnrichment = false,
                    searchSettings = searchSettings
                )
                currentCoroutineContext().ensureActive()
                if (isNewUserInput || hasSearchResultsChanged(searchResultsData, fastResults)) {
                    searchResultsData = fastResults
                }
                completedUserSearchKey = userSearchInputKey
            }

            // Phase 2: Background fuzzy, semantic/knowledge vector, and color palette enrichment.
            // On background index ticks for an already-displayed query/color filter, run Phase 2 directly so
            // existing enriched hits don't briefly disappear during Phase 1 and pop back in Phase 2.
            if (needsPhase2Enrichment) {
                isSemanticEnrichmentRunning = true
                try {
                    if (isNewUserInput && query.isNotBlank()) {
                        delay(16L)
                    }
                    val enrichedResults = searchEngine.searchMedia(
                        query = query,
                        media = allMedia,
                        filter = filterState,
                        sortMode = null,
                        customAlbums = customAlbums,
                        customTagsMap = customTagsMap,
                        customPeopleMap = customPeopleMap,
                        favourites = favourites,
                        sortOrder = sortOrder,
                        mediaByUri = allMediaByUri,
                        faceEngineId = faceEngineId,
                        includeHeavyEnrichment = true,
                        searchSettings = searchSettings
                    )
                    currentCoroutineContext().ensureActive()
                    if (hasSearchResultsChanged(searchResultsData, enrichedResults)) {
                        searchResultsData = enrichedResults
                    }
                    completedUserSearchKey = userSearchInputKey
                } finally {
                    isSemanticEnrichmentRunning = false
                }
            }
        }
    }

    // Backing out of a filter-only result set should return to Discovery.
    // Clearing the filter while staying in RESULTS would immediately run an empty
    // query against the unfiltered library, making the entire media collection appear.
    var selectedDiscoveryLabel by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(filterState.isDefault) {
        if (filterState.isDefault) {
            selectedDiscoveryLabel = null
        }
    }

    val activeFilterTitle = remember(filterState, selectedDiscoveryLabel, customPlaces) {
        when {
            filterState.selectedColor != null ->
                MediaColorPaletteStore.NAMED_COLORS.firstOrNull {
                    it.key.equals(filterState.selectedColor, ignoreCase = true)
                }?.label ?: filterState.selectedColor
            filterState.selectedCustomPlaceId != null ->
                customPlaces.firstOrNull { it.id == filterState.selectedCustomPlaceId }?.name
                    ?: filterState.selectedPlace
                    ?: "Place"
            filterState.selectedPlace != null -> filterState.selectedPlace
            filterState.selectedTag != null -> "#${filterState.selectedTag}"
            filterState.selectedAiCollection != null -> filterState.selectedAiCollection
            filterState.selectedPersonId != null -> selectedDiscoveryLabel ?: "Person"
            filterState.selectedAlbumId != null -> selectedDiscoveryLabel
                ?: filterState.selectedAlbumId?.removePrefix("folder:")?.substringAfterLast('/')
            filterState.gpsFilter == GpsFilter.HAS_GPS -> "With Location"
            filterState.gpsFilter == GpsFilter.NO_GPS -> "Without Location"
            filterState.ocrTextFilter == OcrTextFilter.HAS_TEXT -> "Text in photos"
            filterState.ocrTextFilter == OcrTextFilter.NO_TEXT -> "Without Text"
            filterState.faceFilter == FaceFilter.HAS_FACE -> "With People"
            filterState.faceFilter == FaceFilter.NO_FACE -> "Without People"
            filterState.aiFilter == AiFilter.AI_ANALYZED -> "AI Analyzed"
            filterState.aiFilter == AiFilter.NOT_ANALYZED -> "Not AI Analyzed"
            filterState.favoritesOnly -> "Favorites"
            filterState.mediaType == MediaTypeFilter.PHOTOS -> "Photos"
            filterState.mediaType == MediaTypeFilter.VIDEOS -> "Videos"
            filterState.mediaType == MediaTypeFilter.GIFS -> "GIFs"
            filterState.timeRange != TimeRangeFilter.AllTime -> selectedDiscoveryLabel ?: "Date range"
            else -> selectedDiscoveryLabel
        }
    }

    fun clearFilterAndReturnToDiscoveryIfNeeded() {
        selectedDiscoveryLabel = null
        filterState = SearchFilterState()
        if (query.isBlank()) {
            onQueryChange("")
        }
    }

    // Handle internal search back steps only; let EmreApp's PredictiveBackHandler handle exiting Search.
    val shouldInterceptSearchBack = shouldInterceptSearchBack(
        returnToOriginOnActiveFilter = returnToOriginOnActiveFilterBack,
        hasActiveFilter = !filterState.isDefault,
        stage = stage,
        query = query
    )
    BackHandler(enabled = shouldInterceptSearchBack || reverseImageQueryUri != null) {
        when {
            reverseImageQueryUri != null -> {
                reverseImageQueryUri = null
            }
            !filterState.isDefault -> {
                clearFilterAndReturnToDiscoveryIfNeeded()
            }
            stage == SearchStage.RESULTS && query.isNotBlank() -> {
                onQueryChange(query)
            }
            stage == SearchStage.TYPING && query.isNotEmpty() -> {
                onQueryChange("")
            }
        }
    }

    val bgColor = searchBgColor(isDark)
    val textColor = searchPrimaryTextColor(isDark)
    val secondaryText = searchSecondaryTextColor(isDark)
    val cardSurface = searchCardSurfaceColor(isDark)
    val dividerColor = searchDividerColor(isDark)
    val selectedSurface = searchSelectedSurfaceColor(isDark)

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = bgColor
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 16.dp)
        ) {
            Spacer(Modifier.height(10.dp))

            // TOP SEARCH BAR CAPSULE (Present in All 3 States)
            SearchBarCapsule(
                query = query,
                onQueryChange = { newQuery ->
                    if (reverseImageQueryUri != null && newQuery.isNotEmpty()) {
                        reverseImageQueryUri = null
                    }
                    onQueryChange(newQuery)
                },
                onSearchSubmit = { submittedQuery ->
                    reverseImageQueryUri = null
                    focusManager.clearFocus()
                    keyboardController?.hide()
                    onSubmitSearch(submittedQuery)
                },
                onClearQuery = {
                    reverseImageQueryUri = null
                    onQueryChange("")
                },
                onBack = {
                    focusManager.clearFocus()
                    keyboardController?.hide()
                    when {
                        reverseImageQueryUri != null -> {
                            reverseImageQueryUri = null
                        }
                        shouldExitSearchToOriginOnBack(
                            returnToOriginOnActiveFilter = returnToOriginOnActiveFilterBack,
                            hasActiveFilter = !filterState.isDefault
                        ) -> onBack()
                        !filterState.isDefault -> clearFilterAndReturnToDiscoveryIfNeeded()
                        stage == SearchStage.RESULTS -> onQueryChange("")
                        else -> onBack()
                    }
                },
                showResultActions = isResultsScreen,
                onOpenViewOptionsSheet = { showViewOptionsSheet = true },
                focusRequester = focusRequester,
                isDark = isDark,
                activeFilterLabel = activeFilterTitle,
                onClearActiveFilter = { clearFilterAndReturnToDiscoveryIfNeeded() },
                onReverseImageSearch = launchReverseImagePicker,
                isReverseImageSearchActive = reverseImageQueryUri != null
            )

            // Keep quick filters visible while browsing submitted results, even with the keyboard dismissed.
            AnimatedVisibility(
                visible = reverseImageQueryUri == null && (WindowInsets.isImeVisible || (isResultsScreen && showResultFilterRow)),
                enter = expandVertically(tween(200)) + fadeIn(tween(150)),
                exit = shrinkVertically(tween(200)) + fadeOut(tween(150)),
                modifier = Modifier.clipToBounds()
            ) {
                Column {
                    Spacer(Modifier.height(8.dp))
                    SearchFilterChipsRow(
                        filterState = filterState,
                        onFilterChange = { newFilter -> applyFilter(newFilter) },
                        dynamicChips = if (isResultsScreen) searchResultsData.dynamicChips else emptyList(),
                        onToggleDynamicChip = { chip ->
                            // Toggle active dynamic entity chip
                            filterState = when (chip.kind) {
                                ChipKind.ALBUM -> {
                                    if (filterState.selectedAlbumId == chip.value) {
                                        filterState.copy(selectedAlbumId = null)
                                    } else {
                                        filterState.copy(selectedAlbumId = chip.value)
                                    }
                                }
                                ChipKind.PERSON -> {
                                    if (filterState.selectedPersonId == chip.value) {
                                        filterState.copy(selectedPersonId = null)
                                    } else {
                                        filterState.copy(selectedPersonId = chip.value)
                                    }
                                }
                                ChipKind.PLACE -> {
                                    if (chip.id.startsWith("custom_place_")) {
                                        if (filterState.selectedCustomPlaceId == chip.value) {
                                            filterState.copy(selectedCustomPlaceId = null, selectedPlace = null)
                                        } else {
                                            filterState.copy(selectedCustomPlaceId = chip.value, selectedPlace = chip.label)
                                        }
                                    } else {
                                        if (filterState.selectedCustomPlaceId == null && filterState.selectedPlace == chip.value) {
                                            filterState.copy(selectedPlace = null, selectedCustomPlaceId = null)
                                        } else {
                                            filterState.copy(selectedPlace = chip.value, selectedCustomPlaceId = null)
                                        }
                                    }
                                }
                                ChipKind.TAG -> {
                                    if (filterState.selectedTag == chip.value) {
                                        filterState.copy(selectedTag = null)
                                    } else {
                                        filterState.copy(selectedTag = chip.value)
                                    }
                                }
                            }
                        },
                        onRequestCustomDatePicker = { showDatePickerDialog = true },
                        isDark = isDark
                    )
                }
            }

            Spacer(Modifier.height(6.dp))

            // SCREEN BODY ACCORDING TO CURRENT STAGE
            val searchHaptic = LocalHapticFeedback.current
            val searchPullRefreshState = rememberPullToRefreshState()
            PullToRefreshBox(
                isRefreshing = isRefreshing,
                onRefresh = {
                    searchHaptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onRefresh?.invoke()
                },
                modifier = Modifier.fillMaxSize().weight(1f).clipToBounds(),
                state = searchPullRefreshState,
                indicator = {
                    PullToRefreshDefaults.Indicator(
                        state = searchPullRefreshState,
                        isRefreshing = isRefreshing,
                        modifier = Modifier.align(Alignment.TopCenter)
                    )
                }
            ) {
                when {
                    reverseImageQueryUri != null -> {
                        ReverseImageSearchResultsContent(
                            queryImageUri = reverseImageQueryUri!!,
                            matches = reverseImageMatches,
                            isSearching = isReverseImageSearching,
                            gridColumns = gridColumns,
                            onChangeImage = launchReverseImagePicker,
                            onClear = { reverseImageQueryUri = null },
                            onOpenMedia = onOpenMedia,
                            isDark = isDark,
                            onShareSelected = onShareSelected,
                            onMoveSelectedToLocked = onMoveSelectedToLocked,
                            onMoveSelectedToBin = onMoveSelectedToBin,
                            onAddSelectedToAlbum = onAddSelectedToAlbum
                        )
                    }

                    stage == SearchStage.RESULTS || (!filterState.isDefault && stage == SearchStage.DISCOVERY) -> {
                        Column(modifier = Modifier.fillMaxSize()) {
                            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        SubmittedResultsContent(
                            query = query,
                            resultsData = searchResultsData,
                            isSearching = isSearchRunning,
                            resultsListState = submittedResultsListState,
                            gridColumns = gridColumns,
                            sortOrder = sortOrder,
                            groupBy = groupBy,
                          folderSortOrder = folderSortOrder,
                            gridStyle = gridStyle,
                            listView = listView,
                            hasActiveFilters = !filterState.isDefault,
                            activeFilterTitle = activeFilterTitle,
                            onResetFilters = { clearFilterAndReturnToDiscoveryIfNeeded() },
                            collapsedGroups = collapsedGroups,
                            onToggleGroupCollapse = { key ->
                                collapsedGroups[key] = !(collapsedGroups[key] ?: false)
                            },
                            onOpenMedia = { item ->
                                onOpenMedia(item, searchResultsData.items)
                            },
                            onShareSelected = onShareSelected,
                            onMoveSelectedToLocked = onMoveSelectedToLocked,
                            onMoveSelectedToBin = onMoveSelectedToBin,
                            onAddSelectedToAlbum = onAddSelectedToAlbum,
                            searchSettings = searchSettings,
                            isDark = isDark
                        )
                            }
                        }
                    }

                    stage == SearchStage.TYPING -> {
                        // STATE B: Typing / live suggestions
                        TypingLiveSuggestionsContent(
                            query = query,
                            suggestions = liveSuggestions,
                            onSelectSuggestion = { suggestion ->
                                val isOperatorTemplate = suggestion.type == SuggestionType.OPERATOR &&
                                    (suggestion.targetQuery ?: suggestion.title).endsWith(":")
                                if (!isOperatorTemplate) {
                                    focusManager.clearFocus()
                                    keyboardController?.hide()
                                }

                                // Media suggestions should open the matched asset itself.
                                // AI-enriched title matches represent individual media rows and
                                // open directly in the viewer.
                                val targetMediaUri = when (suggestion.type) {
                                    SuggestionType.FILE, SuggestionType.DOCUMENT -> suggestion.thumbnailUri
                                    SuggestionType.AI_MEDIA -> suggestion.thumbnailUri
                                        .takeIf { suggestion.id.startsWith("ai_item_") }
                                    else -> null
                                }
                                val targetMedia = targetMediaUri?.let { uri ->
                                    allMediaByUri?.get(uri) ?: allMedia.firstOrNull { it.uri == uri }
                                }

                                when {
                                    targetMedia != null -> {
                                        onOpenMedia(targetMedia, allMedia)
                                    }
                                    suggestion.type == SuggestionType.ALBUM -> {
                                        onOpenSuggestion(suggestion)
                                    }
                                    suggestion.type == SuggestionType.PERSON &&
                                        suggestion.targetFilter?.selectedPersonId?.startsWith("name:") != true -> {
                                        // Face-cluster people have a dedicated People detail view.
                                        onOpenSuggestion(suggestion)
                                    }
                                    suggestion.targetFilter != null -> {
                                        // Places, tags, and manually named people open directly
                                        // into their filtered media results.
                                        applyFilter(suggestion.targetFilter)
                                        onQueryChange("")
                                        onSubmitSearch("")
                                    }
                                    suggestion.type == SuggestionType.OPERATOR -> {
                                        val target = suggestion.targetQuery ?: suggestion.title
                                        onQueryChange(target)
                                        if (target.endsWith(":")) {
                                            // Operator template (e.g. `year:`): keep typing so user can pick/type a value.
                                            focusRequester.requestFocus()
                                            keyboardController?.show()
                                        } else {
                                            onSubmitSearch(target)
                                        }
                                    }
                                    else -> {
                                        // Non-entity suggestions (such as recent queries) remain
                                        // searchable rather than being mistaken for destinations.
                                        val q = suggestion.targetQuery ?: suggestion.title
                                        onQueryChange(q)
                                        onSubmitSearch(q)
                                    }
                                }
                            },
                            onFillSuggestion = { suggestion ->
                                val q = suggestion.targetQuery ?: suggestion.title
                                onQueryChange(q)
                                focusRequester.requestFocus()
                                keyboardController?.show()
                            },
                            onSubmitQuery = {
                                focusManager.clearFocus()
                                keyboardController?.hide()
                                onSubmitSearch(query.trim())
                            },
                            isDark = isDark
                        )
                    }

                    else -> {
                        // STATE A: Discovery content (Search opened, no query entered, no filter pills active)
                        DiscoveryContent(
                            discoveryData = discoveryData,
                            recentSearches = recentSearches,
                            onSelectRecent = { selectedQuery ->
                                selectedDiscoveryLabel = null
                                onQueryChange(selectedQuery)
                                focusManager.clearFocus()
                                keyboardController?.hide()
                                onSubmitSearch(selectedQuery)
                            },
                            onClearRecent = onClearRecent,
                            onSelectCategory = { category ->
                                if (category.filterAction != null) {
                                    selectedDiscoveryLabel = category.title
                                    filterState = category.filterAction
                                } else {
                                    selectedDiscoveryLabel = null
                                }
                                // A discovery filter already identifies the intended result set.
                                // Do not also search for the card/entity label: that would
                                // intersect the filter with an unrelated text query (e.g. "Photos").
                                val q = if (category.filterAction != null) {
                                    ""
                                } else {
                                    category.queryAction ?: category.title
                                }
                                onQueryChange(q)
                                focusManager.clearFocus()
                                keyboardController?.hide()
                                onSubmitSearch(q)
                            },
                            onSelectEntity = { entity ->
                                if (entity.filterAction != null) {
                                    selectedDiscoveryLabel = entity.title
                                    filterState = entity.filterAction
                                } else {
                                    selectedDiscoveryLabel = null
                                }
                                val q = if (entity.filterAction != null) {
                                    ""
                                } else {
                                    entity.queryAction ?: entity.title
                                }
                                onQueryChange(q)
                                focusManager.clearFocus()
                                keyboardController?.hide()
                                onSubmitSearch(q)
                            },
                            onSelectColor = { colorFilter ->
                                selectedDiscoveryLabel = colorFilter.label
                                filterState = filterState.copy(selectedColor = colorFilter.key)
                                onQueryChange("")
                                focusManager.clearFocus()
                                keyboardController?.hide()
                                onSubmitSearch("")
                            },
                            layoutConfig = searchSuggestionConfig,
                            rediscoverItems = rediscoverItems,
                            onShuffleRediscover = { rediscoverShuffleSeed++ },
                            onOpenMedia = onOpenMedia,
                            onOpenCustomizeSuggestions = { showCustomizeSuggestionsDialog = true },
                            isDark = isDark
                        )
                    }
                }
            }
        }
    }

    // Reuse the exact Home settings sheet. Search also exposes its List view.
    if (showViewOptionsSheet) {
        HomeViewOptionsBottomSheet(
            sortOrder = sortOrder,
            groupBy = groupBy,
             folderSortOrder = folderSortOrder,
            gridColumns = gridColumns,
            gridStyle = gridStyle,
            onSortOrderChange = onSortOrderChange,
            onGroupByChange = onGroupByChange,
             onFolderSortOrderChange = onFolderSortOrderChange,
            onGridColumnsChange = onGridColumnsChange,
            onGridStyleChange = onGridStyleChange,
            onDismiss = { showViewOptionsSheet = false },
            showListOption = true,
            listViewSelected = listView,
            onListViewSelected = onListViewChange,
            showSearchSettingsSection = true,
            showRelevanceSortOption = true
        )
    }

    // Custom Date Range Dialog
    if (showDatePickerDialog) {
        CustomDateRangeDialog(
            onDismiss = { showDatePickerDialog = false },
            onDateRangeSelected = { startMillis, endMillis ->
                filterState = filterState.copy(
                    timeRange = TimeRangeFilter.Custom(startMillis, endMillis)
                )
                showDatePickerDialog = false
            },
            isDark = isDark
        )
    }

    if (showCustomizeSuggestionsDialog) {
        CustomizeSearchSuggestionsDialog(
            config = searchSuggestionConfig,
            onUpdate = { updated ->
                searchSuggestionConfig = updated
                SearchSuggestionLayoutPrefs.save(context, updated)
            },
            onReset = {
                searchSuggestionConfig = SearchSuggestionLayoutPrefs.reset(context)
            },
            onDismiss = { showCustomizeSuggestionsDialog = false }
        )
    }

    activeSuggestionNoteFile?.let { noteFile ->
        InAppMarkdownNoteDialog(
            file = noteFile,
            onDismiss = { activeSuggestionNoteFile = null },
            onSaved = {
                com.amresalehin.emre.notes.KnowledgeLinkEvents.notifyChanged()
            }
        )
    }
}

/**
 * Discovery Content for State A.
 * Strictly uses real app data. Omits empty sections!
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DiscoveryContent(
    discoveryData: DiscoveryData?,
    recentSearches: List<String>,
    onSelectRecent: (String) -> Unit,
    onClearRecent: () -> Unit,
    onSelectCategory: (DiscoveryCategory) -> Unit,
    onSelectEntity: (DiscoveryEntityItem) -> Unit,
    onSelectColor: (NamedColorFilter) -> Unit = {},
    layoutConfig: SearchSuggestionLayoutConfig = SearchSuggestionLayoutConfig(),
    rediscoverItems: List<SearchRediscoverItem> = emptyList(),
    onShuffleRediscover: () -> Unit = {},
    onOpenMedia: (MediaItem, List<MediaItem>) -> Unit = { _, _ -> },
    onOpenCustomizeSuggestions: () -> Unit = {},
    isDark: Boolean = false
) {
    val textColor = searchPrimaryTextColor(isDark)
    val secondaryText = searchSecondaryTextColor(isDark)
    val cardSurface = searchCardSurfaceColor(isDark)
    val dividerCol = searchDividerColor(isDark)
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val discoveryListState = rememberLazyListState()
    var expandedDiscoverySections by remember { mutableStateOf<Set<SearchSuggestionSectionId>>(emptySet()) }
    val sectionCardColor = MaterialTheme.colorScheme.surfaceContainerLow
    val sectionBorderColor = dividerCol.copy(alpha = if (isDark) 0.55f else 0.72f)

    LaunchedEffect(discoveryListState.isScrollInProgress) {
        if (discoveryListState.isScrollInProgress) {
            focusManager.clearFocus()
            keyboardController?.hide()
        }
    }

    LazyColumn(
        state = discoveryListState,
        flingBehavior = rememberGalleryFlingBehavior(),
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(top = 8.dp, bottom = 28.dp)
    ) {
        layoutConfig.visibleSections.forEach { section ->
            when (section) {
                SearchSuggestionSectionId.RECENT_SEARCHES -> {
        // 1. Recent Searches (Separated 20.dp pill card)
        if (recentSearches.isNotEmpty()) {
            item(key = "discovery_section_recent") {
                DiscoverySectionCard(
                    cornerRadius = 20.dp,
                    containerColor = sectionCardColor,
                    borderColor = sectionBorderColor,
                    verticalPadding = 14.dp
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Recent Searches",
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 16.sp
                                ),
                                color = textColor
                            )
                            Text(
                                text = "Clear all",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                                color = secondaryText,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable(onClick = onClearRecent)
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                                    .testTag("recent_search_clear_all")
                            )
                        }

                        LazyRow(
                            flingBehavior = rememberGalleryFlingBehavior(),
                            contentPadding = PaddingValues(horizontal = 14.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            items(recentSearches, key = { it }) { recentQuery ->
                                Surface(
                                    modifier = Modifier
                                        .height(36.dp)
                                        .clip(CircleShape)
                                        .clickable { onSelectRecent(recentQuery) }
                                        .testTag("recent_chip_$recentQuery"),
                                    shape = CircleShape,
                                    color = cardSurface,
                                    border = BorderStroke(1.dp, dividerCol)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.History,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                            tint = secondaryText
                                        )
                                        Text(
                                            text = recentQuery,
                                            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
                                            color = textColor,
                                            maxLines = 1,
                                            softWrap = false,
                                            modifier = Modifier
                                                .widthIn(max = 180.dp)
                                                .basicMarquee(iterations = Int.MAX_VALUE)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

                }
                SearchSuggestionSectionId.MEMORIES_SERENDIPITY -> {
                    if (rediscoverItems.isNotEmpty()) {
                        item(key = "search_suggest_rediscover") {
                            DiscoverySectionCard(
                                cornerRadius = 22.dp,
                                containerColor = sectionCardColor,
                                borderColor = sectionBorderColor,
                                verticalPadding = 14.dp
                            ) {
                                SearchRediscoverSection(
                                    items = rediscoverItems,
                                    onShuffle = onShuffleRediscover,
                                    onOpenMedia = onOpenMedia,
                                    isDark = isDark
                                )
                            }
                        }
                    }
                }
                SearchSuggestionSectionId.CATEGORIES -> {
        // 2. Search by Category (Separated 24.dp grid card)
        if (discoveryData != null && discoveryData.categories.isNotEmpty()) {
            item(key = "discovery_section_categories") {
                DiscoverySectionCard(
                    cornerRadius = 24.dp,
                    containerColor = sectionCardColor,
                    borderColor = sectionBorderColor,
                    horizontalPadding = 14.dp,
                    verticalPadding = 15.dp
                ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Categories",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp
                        ),
                        color = textColor
                    )

                    // 2-column grid of compact category cards with mini-thumbnails
                    val chunkedCats = discoveryData.categories.chunked(2)
                    chunkedCats.forEach { rowCategories ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            rowCategories.forEach { category ->
                                Surface(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(108.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .clickable { onSelectCategory(category) }
                                        .testTag("category_card_${category.id}"),
                                    shape = RoundedCornerShape(14.dp),
                                    color = cardSurface,
                                    border = BorderStroke(1.dp, dividerCol.copy(alpha = 0.8f))
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .padding(10.dp),
                                        verticalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Row(
                                                modifier = Modifier.weight(1f),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                val catIcon = when (category.id) {
                                                    "cat_photos" -> Icons.Default.Image
                                                    "cat_videos" -> Icons.Default.Videocam
                                                    "cat_docs" -> Icons.Default.Description
                                                    "cat_ai" -> Icons.Outlined.AutoAwesome
                                                    "cat_favs" -> Icons.Default.Favorite
                                                    else -> Icons.Outlined.Folder
                                                }
                                                Icon(catIcon, null, modifier = Modifier.size(16.dp), tint = textColor)
                                                Text(
                                                    text = category.title,
                                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                                    color = textColor,
                                                    maxLines = 1,
                                                    softWrap = false,
                                                    modifier = Modifier
                                                        .weight(1f, fill = false)
                                                        .basicMarquee(iterations = Int.MAX_VALUE)
                                                )
                                            }
                                            Icon(
                                                Icons.Default.ChevronRight,
                                                null,
                                                modifier = Modifier.size(16.dp),
                                                tint = secondaryText
                                            )
                                        }

                                        // Mini-thumbnails row
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            for (uri in category.sampleUris.take(3)) {
                                                AsyncImage(
                                                    model = remember(uri, context) {
                                                        ThumbnailUtils.buildThumbnailRequest(context, uri)
                                                    },
                                                    contentDescription = null,
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .height(52.dp)
                                                        .clip(RoundedCornerShape(6.dp)),
                                                    contentScale = ContentScale.Crop
                                                )
                                            }
                                            // Fill empty slots if fewer than 3
                                            for (i in 0 until (3 - category.sampleUris.size)) {
                                                Spacer(Modifier.weight(1f))
                                            }
                                        }
                                    }
                                }
                            }
                            if (rowCategories.size == 1) {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
                }
            }
        }

                }
                SearchSuggestionSectionId.COLORS -> {
                    item(key = "search_suggest_colors") {
                        DiscoverySectionCard(
                            cornerRadius = 20.dp,
                            containerColor = sectionCardColor,
                            borderColor = sectionBorderColor,
                            verticalPadding = 14.dp
                        ) {
                            SearchColorsSection(
                                onSelectColor = onSelectColor,
                                isDark = isDark
                            )
                        }
                    }
                }
                SearchSuggestionSectionId.PEOPLE -> {
        // 3. Real People (Horizontal strip or expanded grid with See all)
        if (discoveryData != null && discoveryData.people.isNotEmpty()) {
            val isPeopleExpanded = SearchSuggestionSectionId.PEOPLE in expandedDiscoverySections
            item(key = "discovery_section_people") {
                DiscoverySectionCard(
                    cornerRadius = 22.dp,
                    containerColor = sectionCardColor,
                    borderColor = sectionBorderColor,
                    verticalPadding = 14.dp
                ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    DiscoverySectionHeader(
                        title = "People",
                        totalCount = discoveryData.people.size,
                        collapseThreshold = 4,
                        isExpanded = isPeopleExpanded,
                        onToggleExpand = {
                            expandedDiscoverySections = if (isPeopleExpanded) {
                                expandedDiscoverySections - SearchSuggestionSectionId.PEOPLE
                            } else {
                                expandedDiscoverySections + SearchSuggestionSectionId.PEOPLE
                            }
                        },
                        textColor = textColor,
                        secondaryText = secondaryText,
                        seeAllTestTag = "discovery_people_see_all"
                    )

                    val renderPersonTile: @Composable (DiscoveryEntityItem, Modifier) -> Unit = { person, tileModifier ->
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = tileModifier
                                .clickable { onSelectEntity(person) }
                                .testTag("discovery_person_${person.id}")
                        ) {
                            if (person.isPerson && person.personEngineId != null) {
                                Surface(
                                    modifier = Modifier.size(64.dp),
                                    shape = CircleShape,
                                    color = cardSurface,
                                    border = BorderStroke(1.dp, dividerCol)
                                ) {
                                    FaceCropThumbnail(
                                        mediaUri = person.thumbnailUri,
                                        faceIndex = person.personFaceIndex,
                                        engineId = person.personEngineId
                                            ?: FaceRecognitionSettings.getActiveEngine(context),
                                        contentDescription = person.title.takeIf { it.isNotBlank() } ?: "Person",
                                        fallbackText = person.title.takeIf { it.isNotBlank() },
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .clip(CircleShape)
                                    )
                                }
                            } else if (person.thumbnailUri != null) {
                                AsyncImage(
                                    model = remember(person.thumbnailUri, context) {
                                        ThumbnailUtils.buildThumbnailRequest(context, person.thumbnailUri)
                                    },
                                    contentDescription = person.title,
                                    modifier = Modifier
                                        .size(64.dp)
                                        .clip(CircleShape)
                                        .border(1.dp, dividerCol, CircleShape),
                                    contentScale = ContentScale.Crop
                                )
                            } else {
                                Surface(
                                    modifier = Modifier.size(64.dp),
                                    shape = CircleShape,
                                    color = cardSurface,
                                    border = BorderStroke(1.dp, dividerCol)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(Icons.Outlined.Person, null, tint = secondaryText, modifier = Modifier.size(28.dp))
                                    }
                                }
                            }
                            if (person.title.isNotBlank()) {
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = person.title,
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                                    color = textColor,
                                    textAlign = TextAlign.Center,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .basicMarquee(iterations = Int.MAX_VALUE)
                                )
                            }
                            if (!person.subtitle.isNullOrBlank()) {
                                Text(
                                    text = person.subtitle,
                                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                                    color = secondaryText,
                                    textAlign = TextAlign.Center,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .basicMarquee(iterations = Int.MAX_VALUE)
                                )
                            }
                        }
                    }

                    if (isPeopleExpanded) {
                        Column(
                            modifier = Modifier.padding(horizontal = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            discoveryData.people.chunked(4).forEach { rowPeople ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    rowPeople.forEach { person ->
                                        renderPersonTile(person, Modifier.weight(1f))
                                    }
                                    repeat(4 - rowPeople.size) {
                                        Spacer(Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    } else {
                        LazyRow(
                            flingBehavior = rememberGalleryFlingBehavior(),
                            contentPadding = PaddingValues(horizontal = 14.dp),
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            items(discoveryData.people, key = { it.id }) { person ->
                                renderPersonTile(person, Modifier.width(72.dp))
                            }
                        }
                    }
                }
                }
            }
        }

                }
                SearchSuggestionSectionId.PLACES -> {
        // 4. Real Places (Horizontal strip or expanded 3-column grid with See all)
        if (discoveryData != null && discoveryData.places.isNotEmpty()) {
            val isPlacesExpanded = SearchSuggestionSectionId.PLACES in expandedDiscoverySections
            item(key = "discovery_section_places") {
                DiscoverySectionCard(
                    cornerRadius = 22.dp,
                    containerColor = sectionCardColor,
                    borderColor = sectionBorderColor,
                    verticalPadding = 14.dp
                ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    DiscoverySectionHeader(
                        title = "Places",
                        totalCount = discoveryData.places.size,
                        collapseThreshold = 3,
                        isExpanded = isPlacesExpanded,
                        onToggleExpand = {
                            expandedDiscoverySections = if (isPlacesExpanded) {
                                expandedDiscoverySections - SearchSuggestionSectionId.PLACES
                            } else {
                                expandedDiscoverySections + SearchSuggestionSectionId.PLACES
                            }
                        },
                        textColor = textColor,
                        secondaryText = secondaryText,
                        seeAllTestTag = "discovery_places_see_all"
                    )

                    val renderPlaceCard: @Composable (DiscoveryEntityItem, Modifier) -> Unit = { place, cardModifier ->
                        Surface(
                            modifier = cardModifier
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { onSelectEntity(place) }
                                .testTag("discovery_place_${place.id}"),
                            shape = RoundedCornerShape(12.dp),
                            color = cardSurface,
                            border = BorderStroke(1.dp, dividerCol)
                        ) {
                            Column {
                                if (place.thumbnailUri != null) {
                                    AsyncImage(
                                        model = remember(place.thumbnailUri, context) {
                                            ThumbnailUtils.buildThumbnailRequest(context, place.thumbnailUri)
                                        },
                                        contentDescription = place.title,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(76.dp),
                                        contentScale = ContentScale.Crop
                                    )
                                } else {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(76.dp)
                                            .background(dividerCol.copy(alpha = 0.5f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(Icons.Outlined.Place, null, tint = secondaryText)
                                    }
                                }
                                Column(Modifier.fillMaxWidth().padding(8.dp)) {
                                    Text(
                                        text = place.title,
                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                        color = textColor,
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .basicMarquee(iterations = Int.MAX_VALUE)
                                    )
                                    if (!place.subtitle.isNullOrBlank()) {
                                        Text(
                                            text = place.subtitle,
                                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                                            color = secondaryText,
                                            maxLines = 1,
                                            softWrap = false,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .basicMarquee(iterations = Int.MAX_VALUE)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (isPlacesExpanded) {
                        Column(
                            modifier = Modifier.padding(horizontal = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            discoveryData.places.chunked(3).forEach { rowPlaces ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    rowPlaces.forEach { place ->
                                        renderPlaceCard(place, Modifier.weight(1f))
                                    }
                                    repeat(3 - rowPlaces.size) {
                                        Spacer(Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    } else {
                        LazyRow(
                            flingBehavior = rememberGalleryFlingBehavior(),
                            contentPadding = PaddingValues(horizontal = 14.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            items(discoveryData.places, key = { it.id }) { place ->
                                renderPlaceCard(place, Modifier.width(118.dp))
                            }
                        }
                    }
                }
                }
            }
        }

                }
                SearchSuggestionSectionId.ALBUMS -> {
        // 5. Real Albums (Horizontal strip or expanded 3-column grid with See all)
        if (discoveryData != null && discoveryData.albums.isNotEmpty()) {
            val isAlbumsExpanded = SearchSuggestionSectionId.ALBUMS in expandedDiscoverySections
            item(key = "discovery_section_albums") {
                DiscoverySectionCard(
                    cornerRadius = 22.dp,
                    containerColor = sectionCardColor,
                    borderColor = sectionBorderColor,
                    verticalPadding = 14.dp
                ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    DiscoverySectionHeader(
                        title = "Albums",
                        totalCount = discoveryData.albums.size,
                        collapseThreshold = 3,
                        isExpanded = isAlbumsExpanded,
                        onToggleExpand = {
                            expandedDiscoverySections = if (isAlbumsExpanded) {
                                expandedDiscoverySections - SearchSuggestionSectionId.ALBUMS
                            } else {
                                expandedDiscoverySections + SearchSuggestionSectionId.ALBUMS
                            }
                        },
                        textColor = textColor,
                        secondaryText = secondaryText,
                        seeAllTestTag = "discovery_albums_see_all"
                    )

                    val renderAlbumCard: @Composable (DiscoveryEntityItem, Modifier) -> Unit = { album, cardModifier ->
                        Surface(
                            modifier = cardModifier
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { onSelectEntity(album) }
                                .testTag("discovery_album_${album.id}"),
                            shape = RoundedCornerShape(12.dp),
                            color = cardSurface,
                            border = BorderStroke(1.dp, dividerCol)
                        ) {
                            Column {
                                if (album.thumbnailUri != null) {
                                    AsyncImage(
                                        model = remember(album.thumbnailUri, context) {
                                            ThumbnailUtils.buildThumbnailRequest(context, album.thumbnailUri)
                                        },
                                        contentDescription = album.title,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(76.dp),
                                        contentScale = ContentScale.Crop
                                    )
                                } else {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(76.dp)
                                            .background(dividerCol.copy(alpha = 0.5f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(Icons.Outlined.PhotoAlbum, null, tint = secondaryText)
                                    }
                                }
                                Column(Modifier.fillMaxWidth().padding(8.dp)) {
                                    Text(
                                        text = album.title,
                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                        color = textColor,
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .basicMarquee(iterations = Int.MAX_VALUE)
                                    )
                                    if (!album.subtitle.isNullOrBlank()) {
                                        Text(
                                            text = album.subtitle,
                                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                                            color = secondaryText,
                                            maxLines = 1,
                                            softWrap = false,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .basicMarquee(iterations = Int.MAX_VALUE)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (isAlbumsExpanded) {
                        Column(
                            modifier = Modifier.padding(horizontal = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            discoveryData.albums.chunked(3).forEach { rowAlbums ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    rowAlbums.forEach { album ->
                                        renderAlbumCard(album, Modifier.weight(1f))
                                    }
                                    repeat(3 - rowAlbums.size) {
                                        Spacer(Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    } else {
                        LazyRow(
                            flingBehavior = rememberGalleryFlingBehavior(),
                            contentPadding = PaddingValues(horizontal = 14.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            items(discoveryData.albums, key = { it.id }) { album ->
                                renderAlbumCard(album, Modifier.width(118.dp))
                            }
                        }
                    }
                }
                }
            }
        }

                }
                SearchSuggestionSectionId.FOLDERS -> {
        // 6. Device folders stay visually separate from user-created Albums.
        if (discoveryData != null && discoveryData.folders.isNotEmpty()) {
            val isFoldersExpanded = SearchSuggestionSectionId.FOLDERS in expandedDiscoverySections
            item(key = "discovery_section_folders") {
                DiscoverySectionCard(
                    cornerRadius = 22.dp,
                    containerColor = sectionCardColor,
                    borderColor = sectionBorderColor,
                    verticalPadding = 14.dp
                ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    DiscoverySectionHeader(
                        title = "Folders",
                        totalCount = discoveryData.folders.size,
                        collapseThreshold = 3,
                        isExpanded = isFoldersExpanded,
                        onToggleExpand = {
                            expandedDiscoverySections = if (isFoldersExpanded) {
                                expandedDiscoverySections - SearchSuggestionSectionId.FOLDERS
                            } else {
                                expandedDiscoverySections + SearchSuggestionSectionId.FOLDERS
                            }
                        },
                        textColor = textColor,
                        secondaryText = secondaryText,
                        seeAllTestTag = "discovery_folders_see_all"
                    )

                    val renderFolderCard: @Composable (DiscoveryEntityItem, Modifier) -> Unit = { folder, cardModifier ->
                        Surface(
                            modifier = cardModifier
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { onSelectEntity(folder) }
                                .testTag("discovery_folder_${folder.id}"),
                            shape = RoundedCornerShape(12.dp),
                            color = cardSurface,
                            border = BorderStroke(1.dp, dividerCol)
                        ) {
                            Column {
                                if (folder.thumbnailUri != null) {
                                    AsyncImage(
                                        model = remember(folder.thumbnailUri, context) {
                                            ThumbnailUtils.buildThumbnailRequest(context, folder.thumbnailUri)
                                        },
                                        contentDescription = folder.title,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(76.dp),
                                        contentScale = ContentScale.Crop
                                    )
                                } else {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(76.dp)
                                            .background(dividerCol.copy(alpha = 0.5f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(Icons.Outlined.Folder, null, tint = secondaryText)
                                    }
                                }
                                Column(Modifier.fillMaxWidth().padding(8.dp)) {
                                    Text(
                                        text = folder.title,
                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                        color = textColor,
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .basicMarquee(iterations = Int.MAX_VALUE)
                                    )
                                    if (!folder.subtitle.isNullOrBlank()) {
                                        Text(
                                            text = folder.subtitle,
                                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                                            color = secondaryText,
                                            maxLines = 1,
                                            softWrap = false,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .basicMarquee(iterations = Int.MAX_VALUE)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (isFoldersExpanded) {
                        Column(
                            modifier = Modifier.padding(horizontal = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            discoveryData.folders.chunked(3).forEach { rowFolders ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    rowFolders.forEach { folder ->
                                        renderFolderCard(folder, Modifier.weight(1f))
                                    }
                                    repeat(3 - rowFolders.size) {
                                        Spacer(Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    } else {
                        LazyRow(
                            flingBehavior = rememberGalleryFlingBehavior(),
                            contentPadding = PaddingValues(horizontal = 14.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            items(discoveryData.folders, key = { it.id }) { folder ->
                                renderFolderCard(folder, Modifier.width(118.dp))
                            }
                        }
                    }
                }
                }
            }
        }

                }
                SearchSuggestionSectionId.TAGS -> {
        // 7. Real Tags (Horizontal strip or expanded FlowRow with See all)
        if (discoveryData != null && discoveryData.tags.isNotEmpty()) {
            val isTagsExpanded = SearchSuggestionSectionId.TAGS in expandedDiscoverySections
            item(key = "discovery_section_tags") {
                DiscoverySectionCard(
                    cornerRadius = 20.dp,
                    containerColor = sectionCardColor,
                    borderColor = sectionBorderColor,
                    verticalPadding = 14.dp
                ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    DiscoverySectionHeader(
                        title = "Tags",
                        totalCount = discoveryData.tags.size,
                        collapseThreshold = 5,
                        isExpanded = isTagsExpanded,
                        onToggleExpand = {
                            expandedDiscoverySections = if (isTagsExpanded) {
                                expandedDiscoverySections - SearchSuggestionSectionId.TAGS
                            } else {
                                expandedDiscoverySections + SearchSuggestionSectionId.TAGS
                            }
                        },
                        textColor = textColor,
                        secondaryText = secondaryText,
                        seeAllTestTag = "discovery_tags_see_all"
                    )

                    val renderTagChip: @Composable (DiscoveryEntityItem) -> Unit = { tag ->
                        Surface(
                            modifier = Modifier
                                .height(34.dp)
                                .clip(CircleShape)
                                .clickable { onSelectEntity(tag) }
                                .testTag("discovery_tag_${tag.id}"),
                            shape = CircleShape,
                            color = cardSurface,
                            border = BorderStroke(1.dp, dividerCol)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(Icons.Default.Tag, null, modifier = Modifier.size(15.dp), tint = secondaryText)
                                Text(
                                    text = tag.title,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = textColor,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier
                                        .widthIn(max = 180.dp)
                                        .basicMarquee(iterations = Int.MAX_VALUE)
                                )
                                if (!tag.subtitle.isNullOrBlank()) {
                                    Text(
                                        text = tag.subtitle,
                                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                                        color = secondaryText,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }
                    }

                    if (isTagsExpanded) {
                        FlowRow(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            discoveryData.tags.forEach { tag ->
                                renderTagChip(tag)
                            }
                        }
                    } else {
                        LazyRow(
                            flingBehavior = rememberGalleryFlingBehavior(),
                            contentPadding = PaddingValues(horizontal = 14.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            items(discoveryData.tags, key = { it.id }) { tag ->
                                renderTagChip(tag)
                            }
                        }
                    }
                }
                }
            }
        }
                }
            }
        }

        item(key = "search_suggest_customize_footer") {
            CustomizeSearchSuggestionsFooterButton(
                onClick = onOpenCustomizeSuggestions,
                isDark = isDark
            )
        }
    }
}

@Composable
private fun DiscoverySectionCard(
    cornerRadius: Dp,
    containerColor: Color,
    borderColor: Color,
    horizontalPadding: Dp = 0.dp,
    verticalPadding: Dp = 14.dp,
    content: @Composable () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(cornerRadius),
        color = containerColor,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = horizontalPadding, vertical = verticalPadding)
        ) {
            content()
        }
    }
}

@Composable
private fun DiscoverySectionHeader(
    title: String,
    totalCount: Int,
    collapseThreshold: Int,
    isExpanded: Boolean,
    onToggleExpand: () -> Unit,
    textColor: Color,
    secondaryText: Color,
    seeAllTestTag: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium.copy(
                fontWeight = FontWeight.Bold,
                fontSize = 16.sp
            ),
            color = textColor
        )
        if (totalCount > collapseThreshold) {
            Text(
                text = if (isExpanded) "Show less" else "See all ($totalCount)",
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                color = secondaryText,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onToggleExpand)
                    .padding(horizontal = 8.dp, vertical = 4.dp)
                    .testTag(seeAllTestTag)
            )
        }
    }
}

/**
 * State B: Live Suggestions Content while typing.
 * Maximum 1-2 per category, compact rows, northwest arrow, submit button.
 */
@Composable
private fun TypingLiveSuggestionsContent(
    query: String,
    suggestions: List<SearchSuggestion>,
    onSelectSuggestion: (SearchSuggestion) -> Unit,
    onFillSuggestion: (SearchSuggestion) -> Unit,
    onSubmitQuery: () -> Unit,
    isDark: Boolean = false
) {
    val textColor = searchPrimaryTextColor(isDark)
    val secondaryText = searchSecondaryTextColor(isDark)
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val suggestionsListState = rememberLazyListState()
    var expandedTypes by remember(query) { mutableStateOf<Set<SuggestionType>>(emptySet()) }
    val groupedSections = remember(suggestions) {
        val sectionOrder = listOf(
            SuggestionType.OPERATOR,
            SuggestionType.RECENT,
            SuggestionType.PERSON,
            SuggestionType.PLACE,
            SuggestionType.ALBUM,
            SuggestionType.TAG,
            SuggestionType.FILE,
            SuggestionType.DOCUMENT,
            SuggestionType.AI_MEDIA
        )
        val byType = suggestions.groupBy { it.type }
        sectionOrder.mapNotNull { type ->
            val items = byType[type]
            if (items.isNullOrEmpty()) null else type to items
        }
    }
    val defaultVisiblePerSection = 4
    val dividerColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (isDark) 0.35f else 0.55f)

    LaunchedEffect(suggestionsListState.isScrollInProgress) {
        if (suggestionsListState.isScrollInProgress) {
            focusManager.clearFocus()
            keyboardController?.hide()
        }
    }

    LazyColumn(
        state = suggestionsListState,
        flingBehavior = rememberGalleryFlingBehavior(),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 4.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        // Direct Query Action Row
        item {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onSubmitQuery)
                    .testTag("submit_query_row"),
                color = Color.Transparent
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Search,
                        contentDescription = null,
                        modifier = Modifier.size(22.dp),
                        tint = textColor
                    )
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = query,
                            style = MaterialTheme.typography.bodyLarge.copy(
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp
                            ),
                            color = textColor,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                        )
                        val parsedHint = remember(query) {
                            SearchQueryParser.parse(query).formatSummary()
                        }
                        Text(
                            text = parsedHint.ifBlank { "Search photos, locations, and text" },
                            style = MaterialTheme.typography.bodySmall,
                            color = secondaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Icon(
                        imageVector = Icons.Default.NorthWest,
                        contentDescription = "Submit search",
                        tint = secondaryText.copy(alpha = 0.7f),
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }

        // Grouped Live Suggestion Sections with dividers and per-type "See all"
        groupedSections.forEachIndexed { sectionIndex, (type, sectionItems) ->
            val isExpanded = type in expandedTypes
            val hasMore = sectionItems.size > defaultVisiblePerSection
            val visibleItems = if (isExpanded || !hasMore) {
                sectionItems
            } else {
                sectionItems.take(defaultVisiblePerSection)
            }
            val sectionTitle = when (type) {
                SuggestionType.OPERATOR -> "Filters & operators"
                SuggestionType.RECENT -> "Recent searches"
                SuggestionType.PERSON -> "People"
                SuggestionType.PLACE -> "Places"
                SuggestionType.ALBUM -> "Albums & folders"
                SuggestionType.TAG -> "Tags"
                SuggestionType.FILE -> "Files"
                SuggestionType.DOCUMENT -> "Text in photos"
                SuggestionType.AI_MEDIA -> "AI insights"
            }

            item(key = "suggestion_divider_${type.name}") {
                HorizontalDivider(
                    modifier = Modifier.padding(
                        top = if (sectionIndex == 0) 4.dp else 8.dp,
                        bottom = 6.dp
                    ),
                    thickness = 0.5.dp,
                    color = dividerColor
                )
            }

            item(key = "suggestion_header_${type.name}") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = sectionTitle,
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 0.2.sp
                        ),
                        color = secondaryText
                    )
                    if (hasMore) {
                        Text(
                            text = if (isExpanded) "Show less" else "See all (${sectionItems.size})",
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = FontWeight.SemiBold
                            ),
                            color = textColor,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    expandedTypes = if (isExpanded) {
                                        expandedTypes - type
                                    } else {
                                        expandedTypes + type
                                    }
                                }
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                                .testTag("suggestion_see_all_${type.name.lowercase()}")
                        )
                    }
                }
            }

            items(visibleItems, key = { it.id }) { suggestion ->
                SearchSuggestionRow(
                    suggestion = suggestion,
                    onClick = { onSelectSuggestion(suggestion) },
                    onFillQuery = { onFillSuggestion(suggestion) },
                    isDark = isDark
                )
            }
        }
    }
}

private data class PreparedSearchGridData(
    val sourceItems: List<MediaItem>,
    val columnCount: Int,
    val isTrueMosaic: Boolean,
    val groupBy: String,
    val folderSortOrder: String,
    val listMode: Boolean,
    val groupedRows: List<Pair<DayGroup, List<List<MediaItem>>>>
)

/**
 * State C: Submitted Search Results.
 * Date-grouped masonry photo grid, Sort/View controls beside results header.
 */
@Composable
private fun SubmittedResultsContent(
    query: String,
    resultsData: SearchResultData,
    isSearching: Boolean,
    resultsListState: LazyListState,
    gridColumns: Int,
    sortOrder: String,
    groupBy: String,
    folderSortOrder: String,
    gridStyle: String,
    listView: Boolean,
    hasActiveFilters: Boolean,
    activeFilterTitle: String? = null,
    onResetFilters: () -> Unit,
    collapsedGroups: Map<Long, Boolean>,
    onToggleGroupCollapse: (Long) -> Unit,
    onOpenMedia: (MediaItem) -> Unit,
    onShareSelected: (List<MediaItem>) -> Unit,
    onMoveSelectedToLocked: (List<MediaItem>) -> Unit,
    onMoveSelectedToBin: (List<MediaItem>) -> Unit,
    onAddSelectedToAlbum: (List<MediaItem>) -> Unit,
    searchSettings: SearchSettings = SearchSettings(),
    isDark: Boolean = false
) {
    if (isSearching) {
        return
    }

    val results = resultsData.items
    val totalCount = results.size

    if (totalCount == 0) {
        SearchEmptyState(
            query = query,
            hasActiveFilters = hasActiveFilters,
            onResetFilters = onResetFilters,
            isDark = isDark
        )
        return
    }

    // Share the same lazy-list state and fast scrollbar behaviour as Home.
    val resultsScope = rememberCoroutineScope()
    var selectedResultUris by remember(query, hasActiveFilters) { mutableStateOf<Set<String>>(emptySet()) }
    val slideSelectionController = remember(query, hasActiveFilters) { HomeSlideSelectionController() }
    val selectionMode = selectedResultUris.isNotEmpty()
    val showResultsBackToTop by remember(resultsListState) {
        derivedStateOf {
            resultsListState.firstVisibleItemIndex > 4 ||
                resultsListState.firstVisibleItemScrollOffset > 1200
        }
    }
    val homeGridColumns = gridColumns.coerceIn(1, 6)
    val normalizedGridStyle = normalizeHomeGridStyle(gridStyle)
    val isTrueMosaic = normalizedGridStyle == "mosaic"

    // Search used to regroup and chunk its results synchronously during composition.
    // Prepare the exact same grouped-row structure as Home off the UI thread instead.
    var preparedGrid by remember { mutableStateOf<PreparedSearchGridData?>(null) }
    val isRelevanceOrdered = sortOrder == "relevance" || (
        searchSettings.preferRelevanceSort &&
            query.isNotBlank() &&
            (sortOrder == "date_desc" || sortOrder == "date_taken_desc")
    )
    val effectiveGroupBy = if (
        RandomSortOrder.isRandom(sortOrder) ||
        (searchSettings.flattenGroupingOnRelevance && isRelevanceOrdered)
    ) "none" else groupBy
    LaunchedEffect(results, homeGridColumns, isTrueMosaic, effectiveGroupBy, folderSortOrder, listView) {
        val nextGrid = withContext(Dispatchers.Default) {
            val groups = groupMediaBy(results, effectiveGroupBy, folderSortOrder)
            val rows = if (listView) {
                groups.map { group -> group to emptyList<List<MediaItem>>() }
            } else {
                buildGroupedRows(groups, homeGridColumns, isTrueMosaic = isTrueMosaic)
            }
            PreparedSearchGridData(
                sourceItems = results,
                columnCount = homeGridColumns,
                isTrueMosaic = isTrueMosaic,
                groupBy = effectiveGroupBy,
                folderSortOrder = folderSortOrder,
                listMode = listView,
                groupedRows = rows
            )
        }
        preparedGrid = nextGrid
    }

    // Keep showing the previously prepared grid in place while incremental search additions
    // regroup off the UI thread so the LazyColumn is never torn down or flashed blank.
    val currentGrid = preparedGrid ?: return
    val groupedRows = currentGrid.groupedRows
    // Read snapshot-map entries during composition so collapsing/expanding a group
    // immediately rebuilds the following scrollbar anchors at their current item indices.
    val collapsedGroupLabels = groupedRows.mapNotNull { (group, _) ->
        group.dayLabel.takeIf { it.isNotBlank() && collapsedGroups[group.dayKey] == true }
    }.toSet()
    // Search uses the same split sources as Home: group headers for dots, sort values for the pill.
    val scrollbarSections by produceState<List<FastScrollSection>>(
        initialValue = emptyList(),
        groupedRows,
        groupBy,
        listView,
        collapsedGroupLabels
    ) {
        value = withContext(Dispatchers.Default) {
            buildFastScrollSections(
                groupedRows = groupedRows,
                groupBy = groupBy,
                listMode = listView,
                leadingItemCount = 1, // SearchResultsHeader is the first LazyColumn item.
                collapsedGroupLabels = collapsedGroupLabels
            )
        }
    }
    val scrollPreviewSections by produceState<List<FastScrollSection>>(
        initialValue = emptyList(),
        groupedRows,
        sortOrder,
        listView,
        collapsedGroupLabels
    ) {
        value = withContext(Dispatchers.Default) {
            buildFastScrollSortPreviewSections(
                groupedRows = groupedRows,
                sortOrder = sortOrder,
                listMode = listView,
                leadingItemCount = 1,
                collapsedGroupLabels = collapsedGroupLabels
            )
        }
    }
    val selectionOrderedMedia = remember(groupedRows, listView) {
        groupedRows.flatMap { (group, rows) ->
            if (listView) group.items else rows.flatten()
        }
    }
    val viewMode = when {
        listView -> SearchViewMode.LIST
        normalizedGridStyle == "square" -> SearchViewMode.GRID
        normalizedGridStyle == "mosaic" -> SearchViewMode.MOSAIC
        else -> SearchViewMode.MASONRY
    }

    BackHandler(enabled = selectionMode) {
        selectedResultUris = emptySet()
    }

    SideEffect {
        slideSelectionController.updateSelection(
            selectedUris = selectedResultUris,
            onSelectionChange = { selectedResultUris = it },
            onTap = { item ->
                when {
                    item.uri in selectedResultUris ->
                        selectedResultUris = selectedResultUris - item.uri
                    selectionMode ->
                        selectedResultUris = selectedResultUris + item.uri
                    else -> onOpenMedia(item)
                }
            },
            orderedMedia = selectionOrderedMedia
        )
    }

    val density = LocalDensity.current
    val initialWidth = (LocalConfiguration.current.screenWidthDp.dp - 32.dp).coerceAtLeast(120.dp)
    var containerWidth by remember(initialWidth) { mutableStateOf(initialWidth) }
    var resultsListCoordinates by remember(resultsListState) {
        mutableStateOf<LayoutCoordinates?>(null)
    }
    val latestResultsListCoordinates = rememberUpdatedState(resultsListCoordinates)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { size ->
                if (size.width > 0) {
                    containerWidth = with(density) { size.width.toDp() }
                }
            }
    ) {

        LazyColumn(
            flingBehavior = rememberGalleryFlingBehavior(),
            state = resultsListState,
            modifier = Modifier
                .fillMaxSize()
                .onGloballyPositioned { coordinates ->
                    resultsListCoordinates = coordinates
                    slideSelectionController.updateViewport(
                        bounds = coordinates.boundsInRoot(),
                        edgeZonePx = with(density) { 160.dp.toPx() },
                        maxEdgeVelocityPxPerSecond = with(density) { 2_400.dp.toPx() }
                    )
                }
                .pointerInput(slideSelectionController, resultsListState) {
                    coroutineScope {
                        awaitEachGesture {
                            val down = awaitFirstDown(
                                requireUnconsumed = false,
                                pass = PointerEventPass.Initial
                            )
                            val startCoordinates = latestResultsListCoordinates.value
                                ?: return@awaitEachGesture
                            val startPositionInRoot = startCoordinates.localToRoot(down.position)
                            val startItem = slideSelectionController.itemAt(startPositionInRoot)
                                ?: return@awaitEachGesture

                            val longPress = awaitLongPressOrCancellation(down.id)
                            if (longPress == null) {
                                val upChange = currentEvent.changes.firstOrNull { it.id == down.id }
                                if (upChange != null && !upChange.pressed && !upChange.isConsumed) {
                                    val delta = upChange.position - down.position
                                    val touchSlop = viewConfiguration.touchSlop
                                    val distanceSquared = delta.x * delta.x + delta.y * delta.y
                                    if (distanceSquared <= touchSlop * touchSlop) {
                                        slideSelectionController.tap(startItem)
                                    }
                                }
                                return@awaitEachGesture
                            }

                            slideSelectionController.begin(startItem)
                            try {
                                longPress.consume()
                                var pointerPositionInRoot =
                                    startCoordinates.localToRoot(longPress.position)
                                slideSelectionController.selectAt(pointerPositionInRoot)

                                val autoScrollJob = launch {
                                    var previousFrameNanos = 0L
                                    while (isActive) {
                                        val frameNanos = withFrameNanos { it }
                                        val previous = previousFrameNanos
                                        previousFrameNanos = frameNanos
                                        val velocity =
                                            slideSelectionController.edgeScrollVelocity(pointerPositionInRoot)
                                        if (previous == 0L || velocity == 0f) continue

                                        val frameSeconds = (
                                            (frameNanos - previous).coerceAtLeast(0L) /
                                                1_000_000_000f
                                            ).coerceAtMost(0.05f)
                                        val scrollDelta = velocity * frameSeconds
                                        if (kotlin.math.abs(scrollDelta) >= 0.25f) {
                                            resultsListState.scrollBy(scrollDelta)
                                            slideSelectionController.selectAt(pointerPositionInRoot)
                                        }
                                    }
                                }

                                try {
                                    while (true) {
                                        val event = awaitPointerEvent(PointerEventPass.Initial)
                                        val change = event.changes.firstOrNull { it.id == down.id }
                                            ?: break
                                        if (!change.pressed) break
                                        if (event.changes.any { it.id != down.id && it.pressed }) break

                                        val coordinates = latestResultsListCoordinates.value ?: break
                                        pointerPositionInRoot = coordinates.localToRoot(change.position)
                                        change.consume()
                                        slideSelectionController.selectAt(pointerPositionInRoot)
                                    }
                                } finally {
                                    autoScrollJob.cancel()
                                }
                            } finally {
                                slideSelectionController.end()
                            }
                        }
                    }
                },
            contentPadding = PaddingValues(top = 4.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            item(key = "search_results_header", contentType = "header") {
                SearchResultsHeader(
                    queryTitle = query.ifBlank { activeFilterTitle ?: "All results" },
                    totalCount = totalCount,
                    photosCount = resultsData.totalPhotosCount,
                    videosCount = resultsData.totalVideosCount,
                    isDark = isDark,
                    parsedSummary = resultsData.parsedSummary
                )
            }

            groupedRows.forEach { (group, rows) ->
                val isCollapsed = collapsedGroups[group.dayKey] == true

                if (group.dayLabel.isNotBlank()) {
                    item(
                        key = "search_date_group_${group.dayKey}",
                        contentType = "date_header"
                    ) {
                        val allGroupSelected = remember(group.items, selectedResultUris) {
                            group.items.isNotEmpty() && group.items.all { it.uri in selectedResultUris }
                        }
                        Column(modifier = Modifier.fillMaxWidth()) {
                            SearchDateGroupHeader(
                                label = group.dayLabel,
                                count = group.items.size,
                                isExpanded = !isCollapsed,
                                onToggleExpand = { onToggleGroupCollapse(group.dayKey) },
                                isDark = isDark,
                                allSelected = allGroupSelected,
                                onToggleSelectGroup = {
                                    val groupUris = group.items.mapTo(HashSet()) { it.uri }
                                    selectedResultUris = if (allGroupSelected) {
                                        selectedResultUris - groupUris
                                    } else {
                                        selectedResultUris + groupUris
                                    }
                                }
                            )
                            Spacer(Modifier.height(4.dp))
                        }
                    }
                }

                when (viewMode) {
                    SearchViewMode.MASONRY -> {
                        if (!isCollapsed) {
                        items(
                            count = rows.size,
                            key = { rowIndex ->
                                "search_masonry_${group.dayKey}_${rows[rowIndex].first().uri}"
                            },
                            contentType = { rowIndex -> "search_masonry_row_${rows[rowIndex].size}" }
                        ) { rowIndex ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .then(
                                        if (rowIndex == rows.lastIndex) {
                                            Modifier.padding(bottom = 12.dp)
                                        } else {
                                            Modifier
                                        }
                                    )
                            ) {
                                JustifiedMosaicRow(
                                    items = rows[rowIndex],
                                    containerWidth = containerWidth,
                                    rowIndex = rowIndex,
                                    isSquare = false,
                                    selectedUris = selectedResultUris,
                                    dragSelectionController = slideSelectionController,
                                    onToggleSelection = { item ->
                                        selectedResultUris = if (item.uri in selectedResultUris) {
                                            selectedResultUris - item.uri
                                        } else {
                                            selectedResultUris + item.uri
                                        }
                                    },
                                    onOpen = onOpenMedia
                                )
                                OcrRowSnippetsStrip(
                                    rowItems = rows[rowIndex],
                                    snippetsByUri = resultsData.ocrSnippetsByUri,
                                    onOpen = onOpenMedia,
                                    isDark = isDark
                                )
                            }
                        }
                        }
                    }

                    SearchViewMode.MOSAIC -> {
                        if (!isCollapsed) {
                        items(
                            count = rows.size,
                            key = { rowIndex ->
                                "search_mosaic_${group.dayKey}_${rows[rowIndex].first().uri}"
                            },
                            contentType = { rowIndex -> "search_mosaic_quilt_${rows[rowIndex].size}" }
                        ) { rowIndex ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .then(
                                        if (rowIndex == rows.lastIndex) {
                                            Modifier.padding(bottom = 12.dp)
                                        } else {
                                            Modifier
                                        }
                                    )
                            ) {
                                TrueMosaicRow(
                                    items = rows[rowIndex],
                                    containerWidth = containerWidth,
                                    columns = homeGridColumns,
                                    blockIndex = rowIndex,
                                    isLastRowInGroup = (rowIndex == rows.lastIndex),
                                    selectedUris = selectedResultUris,
                                    dragSelectionController = slideSelectionController,
                                    onToggleSelection = { item ->
                                        selectedResultUris = if (item.uri in selectedResultUris) {
                                            selectedResultUris - item.uri
                                        } else {
                                            selectedResultUris + item.uri
                                        }
                                    },
                                    onOpen = onOpenMedia
                                )
                                OcrRowSnippetsStrip(
                                    rowItems = rows[rowIndex],
                                    snippetsByUri = resultsData.ocrSnippetsByUri,
                                    onOpen = onOpenMedia,
                                    isDark = isDark
                                )
                            }
                        }
                        }
                    }

                    SearchViewMode.GRID -> {
                        if (!isCollapsed) {
                        items(
                            count = rows.size,
                            key = { rowIndex ->
                                "search_square_${group.dayKey}_${rows[rowIndex].first().uri}"
                            },
                            contentType = { rowIndex -> "search_square_row_${rows[rowIndex].size}" }
                        ) { rowIndex ->
                            Column(modifier = Modifier.fillMaxWidth()) {
                                JustifiedMosaicRow(
                                    items = rows[rowIndex],
                                    containerWidth = containerWidth,
                                    rowIndex = rowIndex,
                                    isSquare = true,
                                    selectedUris = selectedResultUris,
                                    dragSelectionController = slideSelectionController,
                                    onToggleSelection = { item ->
                                        selectedResultUris = if (item.uri in selectedResultUris) {
                                            selectedResultUris - item.uri
                                        } else {
                                            selectedResultUris + item.uri
                                        }
                                    },
                                    onOpen = onOpenMedia
                                )
                                OcrRowSnippetsStrip(
                                    rowItems = rows[rowIndex],
                                    snippetsByUri = resultsData.ocrSnippetsByUri,
                                    onOpen = onOpenMedia,
                                    isDark = isDark
                                )
                            }
                        }
                        }
                    }

                    SearchViewMode.LIST -> {
                        if (!isCollapsed) {
                        items(
                            count = group.items.size,
                            key = { itemIndex ->
                                "search_list_${group.dayKey}_${group.items[itemIndex].uri}"
                            },
                            contentType = { "search_list_row" }
                        ) { itemIndex ->
                            val rowItem = group.items[itemIndex]
                            val rowSelected = rowItem.uri in selectedResultUris
                            CompactMediaListRow(
                                item = rowItem,
                                selected = rowSelected,
                                selectionMode = selectedResultUris.isNotEmpty(),
                                onOpen = {
                                    if (selectedResultUris.isNotEmpty()) {
                                        selectedResultUris = if (rowSelected) {
                                            selectedResultUris - rowItem.uri
                                        } else {
                                            selectedResultUris + rowItem.uri
                                        }
                                    } else {
                                        onOpenMedia(rowItem)
                                    }
                                },
                                onLongClick = {
                                    selectedResultUris = if (rowSelected) {
                                        selectedResultUris - rowItem.uri
                                    } else {
                                        selectedResultUris + rowItem.uri
                                    }
                                },
                                matchCategories = if (searchSettings.showMatchBadges) {
                                    resultsData.matchCategoriesByUri[rowItem.uri].orEmpty()
                                } else {
                                    emptySet()
                                },
                                ocrSnippet = resultsData.ocrSnippetsByUri[rowItem.uri],
                                isDark = isDark
                            )
                        }
                        }
                    }
                }
            }
        }

        // Search content is inset by the screen's 16.dp horizontal padding.
        // Offset only the scrollbar overlay so its track reaches the same right
        // screen edge as Home without moving the results grid or changing its viewport.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .offset(x = 16.dp)
        ) {
            HomeFastScrollbar(
                listState = resultsListState,
                topContentPadding = 4.dp,
                bottomContentPadding = 32.dp,
                thumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
                sections = scrollbarSections,
                previewSections = scrollPreviewSections
            )
        }

        AnimatedVisibility(
            visible = showResultsBackToTop && !selectionMode,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 16.dp),
            enter = fadeIn(tween(160)) + scaleIn(tween(160)),
            exit = fadeOut(tween(120)) + scaleOut(tween(120))
        ) {
            SmallFloatingActionButton(
                onClick = {
                    resultsScope.launch { resultsListState.scrollToItem(0) }
                },
                shape = CircleShape,
                elevation = FloatingActionButtonDefaults.elevation(
                    defaultElevation = 0.dp,
                    pressedElevation = 0.dp,
                    focusedElevation = 0.dp,
                    hoveredElevation = 0.dp
                ),
                containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.55f),
                contentColor = MaterialTheme.colorScheme.onSurface
            ) {
                Icon(
                    imageVector = Icons.Outlined.KeyboardArrowUp,
                    contentDescription = "Back to top"
                )
            }
        }

        AnimatedVisibility(
            visible = selectionMode,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(horizontal = 4.dp, vertical = 6.dp),
            enter = fadeIn(tween(180)) + slideInVertically(tween(220)) { -it / 2 },
            exit = fadeOut(tween(160)) + slideOutVertically(tween(180)) { -it / 2 }
        ) {
            HomeSelectionTopBar(
                selectedCount = selectedResultUris.size,
                allSelected = results.isNotEmpty() && selectedResultUris.size == results.size,
                onClose = { selectedResultUris = emptySet() },
                onSelectAllToggle = {
                    selectedResultUris = if (selectedResultUris.size == results.size) {
                        emptySet()
                    } else {
                        results.map { it.uri }.toSet()
                    }
                }
            )
        }

        AnimatedVisibility(
            visible = selectionMode,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 20.dp)
                .padding(bottom = 16.dp),
            enter = fadeIn(tween(180)) + slideInVertically(tween(220)) { it / 2 },
            exit = fadeOut(tween(160)) + slideOutVertically(tween(180)) { it / 2 }
        ) {
            HomeSelectionToolbar(
                onShare = {
                    onShareSelected(results.filter { it.uri in selectedResultUris })
                },
                onMoveToLocked = {
                    val selectedItems = results.filter { it.uri in selectedResultUris }
                    selectedResultUris = emptySet()
                    onMoveSelectedToLocked(selectedItems)
                },
                onMoveToBin = {
                    val selectedItems = results.filter { it.uri in selectedResultUris }
                    selectedResultUris = emptySet()
                    onMoveSelectedToBin(selectedItems)
                },
                onAddToAlbum = {
                    val selectedItems = results.filter { it.uri in selectedResultUris }
                    selectedResultUris = emptySet()
                    onAddSelectedToAlbum(selectedItems)
                }
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CompactMediaListRow(
    item: MediaItem,
    selected: Boolean = false,
    selectionMode: Boolean = false,
    onOpen: () -> Unit,
    onLongClick: () -> Unit = {},
    matchCategories: Set<SearchMatchCategory> = emptySet(),
    ocrSnippet: String? = null,
    isDark: Boolean = false
) {
    val textColor = searchPrimaryTextColor(isDark)
    val secondaryText = searchSecondaryTextColor(isDark)
    val cardSurface = if (selected) MaterialTheme.colorScheme.secondaryContainer else searchCardSurfaceColor(isDark)
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .combinedClickable(
                onClick = onOpen,
                onLongClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onLongClick()
                }
            )
            .testTag("media_row_${item.id}"),
        shape = RoundedCornerShape(10.dp),
        color = cardSurface,
        border = if (selected) BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary) else null
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AsyncImage(
                model = remember(item.uri, item.dateModifiedSeconds, item.sizeBytes, item.durationMillis, item.isVideo, context) {
                    ThumbnailUtils.buildThumbnailRequest(
                        context = context,
                        uri = item.uri,
                        cacheVersion = ThumbnailUtils.thumbnailVersionToken(item)
                    )
                },
                contentDescription = item.name,
                modifier = Modifier
                    .size(54.dp)
                    .clip(RoundedCornerShape(8.dp)),
                contentScale = ContentScale.Crop
            )

            Spacer(Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = textColor,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                )
                val badgeSummary = remember(matchCategories) {
                    if (matchCategories.isEmpty()) null
                    else matchCategories.take(3).joinToString(" · ") { it.label }
                }
                Text(
                    text = if (badgeSummary != null) {
                        "${item.relativePath} · $badgeSummary"
                    } else {
                        item.relativePath
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = secondaryText,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                )
                if (!ocrSnippet.isNullOrBlank()) {
                    Text(
                        text = ocrSnippet,
                        style = MaterialTheme.typography.bodySmall,
                        color = textColor.copy(alpha = 0.8f),
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                    )
                }
            }

            if (selectionMode) {
                Spacer(Modifier.width(8.dp))
                CatalogueSelectionBadge(selected = selected)
            } else if (item.isVideo) {
                Icon(
                    imageVector = Icons.Outlined.PlayArrow,
                    contentDescription = "Video",
                    modifier = Modifier.size(20.dp),
                    tint = secondaryText
                )
            }
        }
    }
}

/**
 * Custom Date Range Picker Dialog.
 */
@Composable
internal fun CustomDateRangeDialog(
    onDismiss: () -> Unit,
    onDateRangeSelected: (startMillis: Long, endMillis: Long) -> Unit,
    isDark: Boolean = false
) {
    val textColor = searchPrimaryTextColor(isDark)
    val secondaryText = searchSecondaryTextColor(isDark)
    val cardSurface = searchCardSurfaceColor(isDark)

    var startDaysAgo by remember { mutableIntStateOf(30) }
    var endDaysAgo by remember { mutableIntStateOf(0) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = cardSurface,
        title = {
            Text(
                text = "Select Date Range",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = textColor
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(
                    text = "Filter items taken between:",
                    style = MaterialTheme.typography.bodyMedium,
                    color = secondaryText
                )

                listOf(
                    Pair("Past week (7 days)", 7 to 0),
                    Pair("Past month (30 days)", 30 to 0),
                    Pair("Past 6 months (180 days)", 180 to 0),
                    Pair("Past year (365 days)", 365 to 0),
                    Pair("Older than 1 year", -1 to 365)
                ).forEach { (label, range) ->
                    val isSelected = startDaysAgo == range.first && endDaysAgo == range.second
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                startDaysAgo = range.first
                                endDaysAgo = range.second
                            }
                            .padding(vertical = 8.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = isSelected,
                            onClick = {
                                startDaysAgo = range.first
                                endDaysAgo = range.second
                            }
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(text = label, color = textColor, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val now = System.currentTimeMillis()
                    val startMillis = if (startDaysAgo < 0) 0L else now - (startDaysAgo.toLong() * 24 * 60 * 60 * 1000L)
                    val endMillis = now - (endDaysAgo.toLong() * 24 * 60 * 60 * 1000L)
                    onDateRangeSelected(startMillis, endMillis)
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = textColor,
                    contentColor = searchBgColor(isDark)
                )
            ) {
                Text("Apply")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = secondaryText)
            }
        }
    )
}

private fun hasSearchResultsChanged(old: SearchResultData, new: SearchResultData): Boolean {
    if (old.query != new.query ||
        old.totalPhotosCount != new.totalPhotosCount ||
        old.totalVideosCount != new.totalVideosCount ||
        old.parsedSummary != new.parsedSummary ||
        old.dynamicChips != new.dynamicChips ||
        old.matchCategoriesByUri != new.matchCategoriesByUri ||
        old.ocrSnippetsByUri != new.ocrSnippetsByUri ||
        old.items.size != new.items.size
    ) {
        return true
    }
    for (i in old.items.indices) {
        if (old.items[i].uri != new.items[i].uri) return true
    }
    return false
}

@Composable
private fun OcrRowSnippetsStrip(
    rowItems: List<MediaItem>,
    snippetsByUri: Map<String, String>,
    onOpen: (MediaItem) -> Unit,
    isDark: Boolean
) {
    if (snippetsByUri.isEmpty()) return
    val matchedEntries = remember(rowItems, snippetsByUri) {
        rowItems.mapNotNull { item ->
            val snippet = snippetsByUri[item.uri]?.trim()?.takeIf { it.isNotEmpty() }
            if (snippet != null) item to snippet else null
        }
    }
    if (matchedEntries.isEmpty()) return

    val cardSurface = searchCardSurfaceColor(isDark)
    val dividerColor = searchDividerColor(isDark)
    val secondaryText = searchSecondaryTextColor(isDark)
    val textColor = searchPrimaryTextColor(isDark)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp, bottom = 4.dp)
            .testTag("search_ocr_snippets_strip"),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        matchedEntries.forEach { (item, snippet) ->
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = cardSurface,
                border = BorderStroke(1.dp, dividerColor.copy(alpha = 0.55f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { onOpen(item) }
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = item.name.substringBeforeLast('.'),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = textColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 96.dp)
                    )
                    Text(
                        text = "“$snippet”",
                        style = MaterialTheme.typography.bodySmall,
                        color = secondaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}
