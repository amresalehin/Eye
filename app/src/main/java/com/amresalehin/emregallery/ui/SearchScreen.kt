package com.amresalehin.emregallery.ui

import android.Manifest
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import com.amresalehin.emregallery.ai.AiStoreEvents
import com.amresalehin.emregallery.data.preferences.AiConfig
import com.amresalehin.emregallery.data.preferences.AiPreferencesManager
import com.amresalehin.emregallery.semantic.MediaKnowledgeEvents
import com.amresalehin.emregallery.semantic.SemanticStoreEvents
import com.amresalehin.emregallery.face.FaceRecognitionSettings
import com.amresalehin.emregallery.face.FaceStoreEvents
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.amresalehin.emregallery.data.*
import com.amresalehin.emregallery.ocr.TesseractOcr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.*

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
    onAddSelectedToAlbum: (List<MediaItem>) -> Unit = {}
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
    val faceEngineId = if (rawFaceEngineId == com.amresalehin.emregallery.face.EnteFaceConstants.ENGINE_ID) {
        com.amresalehin.emregallery.face.EnteFaceConstants.ENGINE_ID
    } else {
        com.amresalehin.emregallery.face.BuffaloLFaceEngine.ENGINE_ID
    }
    var faceStoreUpdateTick by remember { mutableIntStateOf(0) }

    // Search & Filter State
    var filterState by remember { mutableStateOf(SearchFilterState()) }
    var aiNaturalSearchEnabled by remember { mutableStateOf(false) }
    val aiPrefs = remember(context) { AiPreferencesManager(context.applicationContext) }
    val aiConfig by aiPrefs.aiConfig.collectAsState(initial = AiConfig())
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

    // Discovery Data for State A — seed immediately from in-memory metadata so tapping
    // the search bar displays suggestions on the very first frame without waiting for DB I/O.
    var discoveryData by remember {
        mutableStateOf<DiscoveryData?>(
            if (allMedia.isNotEmpty()) {
                searchEngine.getInstantDiscoveryContent(
                    media = allMedia,
                    customAlbums = customAlbums,
                    customTagsMap = customTagsMap,
                    favourites = favourites
                )
            } else null
        )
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
    val colorDataVersion by MediaColorEvents.dataVersion.collectAsState()
    val customPlaces by remember(context) { CustomPlaceStore.getInstance(context).places }.collectAsState()
    val randomSortSeed by RandomSortOrder.seed.collectAsState()
    val effectiveRandomSeed = if (RandomSortOrder.isRandom(sortOrder)) randomSortSeed else 0L

    // A request key changes immediately when any search input changes, so stale empty
    // results are never rendered during the frame before the new search coroutine starts.
    val shouldComputeSearchResults = stage == SearchStage.RESULTS || !filterState.isDefault
    val searchRequestKey = remember(
        query,
        filterState,
        sortOrder,
        effectiveRandomSeed,
        allMedia,
        customAlbums,
        customTagsMap,
        customPeopleMap,
        favourites,
        aiUpdateTick,
        semanticUpdateTick,
        ocrIndexTick,
        noteDataVersion,
        colorDataVersion,
        customPlaces,
        faceEngineId,
        faceStoreUpdateTick,
        aiNaturalSearchEnabled
    ) { Any() }
    var completedSearchRequestKey by remember { mutableStateOf<Any?>(null) }
    val isSearchRunning = shouldComputeSearchResults &&
        completedSearchRequestKey !== searchRequestKey
    LaunchedEffect(Unit) {
        AiStoreEvents.updates.collect { aiUpdateTick++ }
    }
    LaunchedEffect(Unit) {
        com.amresalehin.emregallery.backup.BackupRestoreEvents.restoreCompleted.collect {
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
                    if (current != lastHandled) {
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
        com.amresalehin.emregallery.ocr.OcrSyncEvents.dataVersion
            .debounce(180L)
            .collectLatest {
                if (first) {
                    first = false
                    return@collectLatest
                }
                ocrIndexTick++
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

    // Auto-focus input when in Discovery or Typing mode
    LaunchedEffect(stage) {
        if (stage == SearchStage.DISCOVERY || stage == SearchStage.TYPING) {
            runCatching {
                focusRequester.requestFocus()
                keyboardController?.show()
            }
        } else {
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
            delay(80) // Debounce typing; LaunchedEffect automatically cancels stale requests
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

    // Compute Search Results for State C or whenever query/filters/sort change.
    // The request key drives the UI loading state synchronously, before this effect runs.
    LaunchedEffect(searchRequestKey, stage, faceEngineId, faceStoreUpdateTick) {
        if (shouldComputeSearchResults) {
            val results = searchEngine.searchMedia(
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
                useAiQueryTranslation = aiNaturalSearchEnabled
            )
            // Do not publish results from a request which was cancelled by newer input.
            currentCoroutineContext().ensureActive()
            searchResultsData = results
            completedSearchRequestKey = searchRequestKey
        }
    }

    // Backing out of a filter-only result set should return to Discovery.
    // Clearing the filter while staying in RESULTS would immediately run an empty
    // query against the unfiltered library, making the entire media collection appear.
    fun clearFilterAndReturnToDiscoveryIfNeeded() {
        filterState = SearchFilterState()
        if (query.isBlank()) {
            onQueryChange("")
        }
    }

    // Handle Back Press navigation cleanly
    BackHandler {
        when {
            shouldExitSearchToOriginOnBack(
                returnToOriginOnActiveFilter = returnToOriginOnActiveFilterBack,
                hasActiveFilter = !filterState.isDefault
            ) -> onBack()
            !filterState.isDefault -> {
                clearFilterAndReturnToDiscoveryIfNeeded()
            }
            stage == SearchStage.RESULTS -> {
                // If in results, go back to typing/discovery
                if (query.isNotBlank()) {
                    onQueryChange(query)
                } else {
                    onBack()
                }
            }
            stage == SearchStage.TYPING -> {
                if (query.isNotEmpty()) {
                    onQueryChange("")
                } else {
                    onBack()
                }
            }
            stage == SearchStage.DISCOVERY -> {
                onBack()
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
                    onQueryChange(newQuery)
                },
                onSearchSubmit = { submittedQuery ->
                    focusManager.clearFocus()
                    keyboardController?.hide()
                    onSubmitSearch(submittedQuery)
                },
                onClearQuery = {
                    onQueryChange("")
                    focusRequester.requestFocus()
                    keyboardController?.show()
                },
                onBack = {
                    focusManager.clearFocus()
                    keyboardController?.hide()
                    when {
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
                aiNaturalSearchEnabled = aiNaturalSearchEnabled,
                onToggleAiNaturalSearch = {
                    if (!aiNaturalSearchEnabled && (!aiConfig.enabled || !aiConfig.isConfigured)) {
                        Toast.makeText(
                            context,
                            "Configure and enable an AI provider in Settings to use AI search.",
                            Toast.LENGTH_SHORT
                        ).show()
                    } else {
                        aiNaturalSearchEnabled = !aiNaturalSearchEnabled
                    }
                },
                focusRequester = focusRequester,
                isDark = isDark
            )

            // Keep quick filters visible while browsing submitted results, even with the keyboard dismissed.
            AnimatedVisibility(
                visible = WindowInsets.isImeVisible || (isResultsScreen && showResultFilterRow),
                enter = expandVertically(tween(200)) + fadeIn(tween(150)),
                exit = shrinkVertically(tween(200)) + fadeOut(tween(150))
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
                                    if (filterState.selectedPlace == chip.value) {
                                        filterState.copy(selectedPlace = null)
                                    } else {
                                        filterState.copy(selectedPlace = chip.value)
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
            Box(modifier = Modifier.fillMaxSize().weight(1f)) {
                when {
                    stage == SearchStage.RESULTS || (!filterState.isDefault && stage == SearchStage.DISCOVERY) -> {
                        var selectedMatchCategory by remember(searchResultsData.query, filterState) {
                            mutableStateOf<SearchMatchCategory?>(null)
                        }
                        val matchCategoryCounts = remember(searchResultsData.items, searchResultsData.matchCategoriesByUri) {
                            val counts = LinkedHashMap<SearchMatchCategory, Int>()
                            for (item in searchResultsData.items) {
                                val cats = searchResultsData.matchCategoriesByUri[item.uri] ?: continue
                                for (cat in cats) {
                                    counts[cat] = (counts[cat] ?: 0) + 1
                                }
                            }
                            counts.entries.sortedByDescending { it.value }
                        }
                        val displayedResultsData = remember(searchResultsData, selectedMatchCategory) {
                            val cat = selectedMatchCategory
                            if (cat == null) {
                                searchResultsData
                            } else {
                                val filtered = searchResultsData.items.filter { item ->
                                    searchResultsData.matchCategoriesByUri[item.uri]?.contains(cat) == true
                                }
                                searchResultsData.copy(
                                    items = filtered,
                                    totalPhotosCount = filtered.count { !it.isVideo },
                                    totalVideosCount = filtered.count { it.isVideo }
                                )
                            }
                        }
                        Column(modifier = Modifier.fillMaxSize()) {
                            val kbAnswer = searchResultsData.aiKnowledgeAnswer
                            if (!kbAnswer.isNullOrBlank() && !isSearchRunning) {
                                Surface(
                                    shape = RoundedCornerShape(18.dp),
                                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(bottom = 8.dp)
                                        .testTag("search_knowledge_answer_card")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.Top
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.AutoAwesome,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier
                                                .padding(top = 2.dp, end = 10.dp)
                                                .size(16.dp)
                                        )
                                        Text(
                                            text = kbAnswer,
                                            style = MaterialTheme.typography.bodySmall.copy(
                                                fontSize = 13.sp,
                                                lineHeight = 18.sp,
                                                color = textColor
                                            )
                                        )
                                    }
                                }
                            }
                            // Found-by match category filter pills (categorizes results by how they were matched)
                            if (!isSearchRunning && matchCategoryCounts.isNotEmpty() && searchResultsData.items.isNotEmpty()) {
                                AnimatedVisibility(
                                    visible = showResultFilterRow,
                                    enter = expandVertically(tween(180)) + fadeIn(tween(140)),
                                    exit = shrinkVertically(tween(180)) + fadeOut(tween(120))
                                ) {
                                    LazyRow(
                                    flingBehavior = rememberGalleryFlingBehavior(),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(bottom = 8.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    item(key = "match_cat_all") {
                                        val isSelected = selectedMatchCategory == null
                                        Surface(
                                            shape = CircleShape,
                                            color = if (isSelected) MaterialTheme.colorScheme.inverseSurface else cardSurface,
                                            border = if (isSelected) null else BorderStroke(1.dp, dividerColor),
                                            modifier = Modifier
                                                .height(32.dp)
                                                .clip(CircleShape)
                                                .clickable { selectedMatchCategory = null }
                                        ) {
                                            Box(
                                                modifier = Modifier.padding(horizontal = 12.dp),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Text(
                                                    text = "All (${searchResultsData.items.size})",
                                                    style = MaterialTheme.typography.labelMedium.copy(
                                                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium
                                                    ),
                                                    color = if (isSelected) MaterialTheme.colorScheme.inverseOnSurface else textColor
                                                )
                                            }
                                        }
                                    }
                                    items(matchCategoryCounts, key = { it.key.name }) { (category, count) ->
                                        val isSelected = selectedMatchCategory == category
                                        Surface(
                                            shape = CircleShape,
                                            color = if (isSelected) MaterialTheme.colorScheme.inverseSurface else cardSurface,
                                            border = if (isSelected) null else BorderStroke(1.dp, dividerColor),
                                            modifier = Modifier
                                                .height(32.dp)
                                                .clip(CircleShape)
                                                .clickable {
                                                    selectedMatchCategory = if (isSelected) null else category
                                                }
                                        ) {
                                            Box(
                                                modifier = Modifier.padding(horizontal = 12.dp),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Text(
                                                    text = "${category.label} ($count)",
                                                    style = MaterialTheme.typography.labelMedium.copy(
                                                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium
                                                    ),
                                                    color = if (isSelected) MaterialTheme.colorScheme.inverseOnSurface else textColor
                                                )
                                            }
                                        }
                                    }
                                    }
                                }
                            }
                            Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
                        SubmittedResultsContent(
                            query = query,
                            resultsData = displayedResultsData,
                            isSearching = isSearchRunning,
                            resultsListState = submittedResultsListState,
                            gridColumns = gridColumns,
                            sortOrder = sortOrder,
                            groupBy = groupBy,
                          folderSortOrder = folderSortOrder,
                            gridStyle = gridStyle,
                            listView = listView,
                            hasActiveFilters = !filterState.isDefault,
                            activeFilterTitle = when {
                                filterState.selectedColor != null ->
                                    MediaColorPaletteStore.NAMED_COLORS.firstOrNull {
                                        it.key.equals(filterState.selectedColor, ignoreCase = true)
                                    }?.label ?: filterState.selectedColor
                                filterState.selectedPlace != null -> filterState.selectedPlace
                                filterState.selectedTag != null -> "#${filterState.selectedTag}"
                                filterState.selectedAiCollection != null -> filterState.selectedAiCollection
                                filterState.ocrTextFilter == OcrTextFilter.HAS_TEXT -> "Documents"
                                filterState.aiFilter == AiFilter.AI_ANALYZED -> "AI Analyzed"
                                filterState.favoritesOnly -> "Favorites"
                                filterState.mediaType == MediaTypeFilter.PHOTOS -> "Photos"
                                filterState.mediaType == MediaTypeFilter.VIDEOS -> "Videos"
                                filterState.mediaType == MediaTypeFilter.GIFS -> "GIFs"
                                else -> null
                            },
                            onResetFilters = { clearFilterAndReturnToDiscoveryIfNeeded() },
                            collapsedGroups = collapsedGroups,
                            onToggleGroupCollapse = { key ->
                                collapsedGroups[key] = !(collapsedGroups[key] ?: false)
                            },
                            onOpenMedia = { item ->
                                onOpenMedia(item, displayedResultsData.items)
                            },
                            onShareSelected = onShareSelected,
                            onMoveSelectedToLocked = onMoveSelectedToLocked,
                            onMoveSelectedToBin = onMoveSelectedToBin,
                            onAddSelectedToAlbum = onAddSelectedToAlbum,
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
                                onQueryChange(selectedQuery)
                                focusManager.clearFocus()
                                keyboardController?.hide()
                                onSubmitSearch(selectedQuery)
                            },
                            onClearRecent = onClearRecent,
                            onSelectCategory = { category ->
                                if (category.filterAction != null) {
                                    filterState = category.filterAction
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
                                    filterState = entity.filterAction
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
                                filterState = filterState.copy(selectedColor = colorFilter.key)
                                onQueryChange("")
                                focusManager.clearFocus()
                                keyboardController?.hide()
                                onSubmitSearch("")
                            },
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
            onListViewSelected = onListViewChange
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
}

/**
 * Discovery Content for State A.
 * Strictly uses real app data. Omits empty sections!
 */
@Composable
private fun DiscoveryContent(
    discoveryData: DiscoveryData?,
    recentSearches: List<String>,
    onSelectRecent: (String) -> Unit,
    onClearRecent: () -> Unit,
    onSelectCategory: (DiscoveryCategory) -> Unit,
    onSelectEntity: (DiscoveryEntityItem) -> Unit,
    onSelectColor: (NamedColorFilter) -> Unit = {},
    isDark: Boolean = false
) {
    val textColor = searchPrimaryTextColor(isDark)
    val secondaryText = searchSecondaryTextColor(isDark)
    val cardSurface = searchCardSurfaceColor(isDark)
    val dividerCol = searchDividerColor(isDark)
    val context = LocalContext.current

    LazyColumn(
        flingBehavior = rememberGalleryFlingBehavior(),
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(20.dp),
        contentPadding = PaddingValues(top = 8.dp, bottom = 28.dp)
    ) {
        // 1. Recent Searches (Only if non-empty!)
        if (recentSearches.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Recent searches",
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
                                .clip(RoundedCornerShape(4.dp))
                                .clickable(onClick = onClearRecent)
                                .padding(horizontal = 4.dp, vertical = 2.dp)
                                .testTag("recent_search_clear_all")
                        )
                    }

                    LazyRow(
                        flingBehavior = rememberGalleryFlingBehavior(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        items(recentSearches.take(8), key = { it }) { recentQuery ->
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
                                        color = textColor
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 2. Search by Category (Photos, Videos, Documents, Favorites - only if non-empty)
        if (discoveryData != null && discoveryData.categories.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = "Search by category",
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
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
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
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                val catIcon = when (category.id) {
                                                    "cat_photos" -> Icons.Default.Image
                                                    "cat_videos" -> Icons.Default.Videocam
                                                    "cat_docs" -> Icons.Default.Description
                                                    "cat_ai" -> Icons.Outlined.AutoAwesome
                                                    "cat_favs" -> Icons.Default.Favorite
                                                    else -> Icons.Default.Folder
                                                }
                                                Icon(catIcon, null, modifier = Modifier.size(16.dp), tint = textColor)
                                                Text(
                                                    text = category.title,
                                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                                    color = textColor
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

        // 2b. Search by Colour (Horizontal strip of major colour swatches)
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Search by colour",
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp
                    ),
                    color = textColor
                )
                LazyRow(
                    flingBehavior = rememberGalleryFlingBehavior(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    items(MediaColorPaletteStore.NAMED_COLORS, key = { it.key }) { colorFilter ->
                        Surface(
                            modifier = Modifier
                                .height(36.dp)
                                .clip(CircleShape)
                                .clickable { onSelectColor(colorFilter) }
                                .testTag("discovery_color_${colorFilter.key}"),
                            shape = CircleShape,
                            color = cardSurface,
                            border = BorderStroke(1.dp, dividerCol)
                        ) {
                            Row(
                                modifier = Modifier.padding(start = 8.dp, end = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(7.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(16.dp)
                                        .clip(CircleShape)
                                        .background(Color(colorFilter.sampleArgb))
                                        .border(0.75.dp, dividerCol, CircleShape)
                                )
                                Text(
                                    text = colorFilter.label,
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                                    color = textColor
                                )
                            }
                        }
                    }
                }
            }
        }

        // 3. Real People (Horizontal strip of recognized person clusters)
        if (discoveryData != null && discoveryData.people.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "People",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp
                        ),
                        color = textColor
                    )

                    LazyRow(
                        flingBehavior = rememberGalleryFlingBehavior(),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        items(discoveryData.people, key = { it.id }) { person ->
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier
                                    .width(72.dp)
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
                                            Icon(Icons.Default.Person, null, tint = secondaryText, modifier = Modifier.size(28.dp))
                                        }
                                    }
                                }
                                if (person.title.isNotBlank()) {
                                    Spacer(Modifier.height(6.dp))
                                    Text(
                                        text = person.title,
                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                                        color = textColor,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (!person.subtitle.isNullOrBlank()) {
                                    Text(
                                        text = person.subtitle,
                                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                                        color = secondaryText,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 4. Real Places (Horizontal strip of indexed locations)
        if (discoveryData != null && discoveryData.places.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Places",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp
                        ),
                        color = textColor
                    )

                    LazyRow(
                        flingBehavior = rememberGalleryFlingBehavior(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        items(discoveryData.places, key = { it.id }) { place ->
                            Surface(
                                modifier = Modifier
                                    .width(118.dp)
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
                                            Icon(Icons.Default.Place, null, tint = secondaryText)
                                        }
                                    }
                                    Column(Modifier.padding(8.dp)) {
                                        Text(
                                            text = place.title,
                                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                            color = textColor,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (!place.subtitle.isNullOrBlank()) {
                                            Text(
                                                text = place.subtitle,
                                                style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                                                color = secondaryText,
                                                maxLines = 1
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

        // 5. Real Albums (Horizontal strip of existing albums)
        if (discoveryData != null && discoveryData.albums.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Albums",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp
                        ),
                        color = textColor
                    )

                    LazyRow(
                        flingBehavior = rememberGalleryFlingBehavior(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        items(discoveryData.albums, key = { it.id }) { album ->
                            Surface(
                                modifier = Modifier
                                    .width(118.dp)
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
                                            Icon(Icons.Default.PhotoAlbum, null, tint = secondaryText)
                                        }
                                    }
                                    Column(Modifier.padding(8.dp)) {
                                        Text(
                                            text = album.title,
                                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                            color = textColor,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (!album.subtitle.isNullOrBlank()) {
                                            Text(
                                                text = album.subtitle,
                                                style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                                                color = secondaryText,
                                                maxLines = 1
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

        // 6. Device folders stay visually separate from user-created Albums.
        if (discoveryData != null && discoveryData.folders.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Device folders",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp
                        ),
                        color = textColor
                    )

                    LazyRow(
                        flingBehavior = rememberGalleryFlingBehavior(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        items(discoveryData.folders, key = { it.id }) { folder ->
                            Surface(
                                modifier = Modifier
                                    .width(118.dp)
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
                                            Icon(Icons.Default.Folder, null, tint = secondaryText)
                                        }
                                    }
                                    Column(Modifier.padding(8.dp)) {
                                        Text(
                                            text = folder.title,
                                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                            color = textColor,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (!folder.subtitle.isNullOrBlank()) {
                                            Text(
                                                text = folder.subtitle,
                                                style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                                                color = secondaryText,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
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

        // 7. Real Tags (If user has created tags)
        if (discoveryData != null && discoveryData.tags.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Tags",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp
                        ),
                        color = textColor
                    )

                    LazyRow(
                        flingBehavior = rememberGalleryFlingBehavior(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        items(discoveryData.tags, key = { it.id }) { tag ->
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
                                    Text(text = tag.title, style = MaterialTheme.typography.labelMedium, color = textColor)
                                    if (!tag.subtitle.isNullOrBlank()) {
                                        Text(text = tag.subtitle, style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp), color = secondaryText)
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

    LazyColumn(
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
                        imageVector = Icons.Default.Search,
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
                            overflow = TextOverflow.Ellipsis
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

        // Live Suggestion Rows (Grouped or ordered cleanly, max 1-2 per category)
        items(suggestions, key = { it.id }) { suggestion ->
            SearchSuggestionRow(
                suggestion = suggestion,
                onClick = { onSelectSuggestion(suggestion) },
                onFillQuery = { onFillSuggestion(suggestion) },
                isDark = isDark
            )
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
    var selectedResultUris by remember(results) { mutableStateOf<Set<String>>(emptySet()) }
    val slideSelectionController = remember(results) { HomeSlideSelectionController() }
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
    val effectiveGroupBy = if (RandomSortOrder.isRandom(sortOrder)) "none" else groupBy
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

    val currentGrid = preparedGrid
    if (currentGrid == null ||
        currentGrid.sourceItems !== results ||
        currentGrid.columnCount != homeGridColumns ||
        currentGrid.isTrueMosaic != isTrueMosaic ||
        currentGrid.groupBy != effectiveGroupBy ||
        currentGrid.folderSortOrder != folderSortOrder ||
        currentGrid.listMode != listView
    ) return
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
                        Column(modifier = Modifier.fillMaxWidth()) {
                            SearchDateGroupHeader(
                                label = group.dayLabel,
                                count = group.items.size,
                                isExpanded = !isCollapsed,
                                onToggleExpand = { onToggleGroupCollapse(group.dayKey) },
                                isDark = isDark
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
                            CompactMediaListRow(
                                item = group.items[itemIndex],
                                onOpen = { onOpenMedia(group.items[itemIndex]) },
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
                    imageVector = Icons.Default.KeyboardArrowUp,
                    contentDescription = "Back to top"
                )
            }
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
                selectedUris = selectedResultUris,
                totalCount = results.size,
                onClose = { selectedResultUris = emptySet() },
                onSelectAllToggle = {
                    selectedResultUris = if (selectedResultUris.size == results.size) {
                        emptySet()
                    } else {
                        results.map { it.uri }.toSet()
                    }
                },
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

@Composable
private fun CompactMediaListRow(
    item: MediaItem,
    onOpen: () -> Unit,
    isDark: Boolean = false
) {
    val textColor = searchPrimaryTextColor(isDark)
    val secondaryText = searchSecondaryTextColor(isDark)
    val cardSurface = searchCardSurfaceColor(isDark)
    val context = LocalContext.current

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onOpen)
            .testTag("media_row_${item.id}"),
        shape = RoundedCornerShape(10.dp),
        color = cardSurface
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AsyncImage(
                model = remember(item.uri, context) {
                    ThumbnailUtils.buildThumbnailRequest(context, item.uri)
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
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = item.relativePath,
                    style = MaterialTheme.typography.bodySmall,
                    color = secondaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (item.isVideo) {
                Icon(
                    imageVector = Icons.Default.PlayArrow,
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
private fun CustomDateRangeDialog(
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
