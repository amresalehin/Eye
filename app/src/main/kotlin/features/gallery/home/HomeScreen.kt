package com.amresalehin.emre.gallery.home

import android.Manifest
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.Coil
import com.amresalehin.emre.core.media.DEFAULT_DISK_LOOK_AHEAD_ROWS
import com.amresalehin.emre.core.media.DEFAULT_DISK_MAX_ITEMS
import com.amresalehin.emre.core.media.DEFAULT_RAM_LOOK_AHEAD_ROWS
import com.amresalehin.emre.core.media.DEFAULT_RAM_LOOK_BEHIND_ROWS
import com.amresalehin.emre.core.media.DEFAULT_RAM_MAX_ITEMS
import com.amresalehin.emre.core.media.DEFAULT_RAM_PREFETCH_ITEMS
import com.amresalehin.emre.core.media.DEFAULT_RAM_MICRO_BATCH_SIZE
import com.amresalehin.emre.core.media.FAST_FLING_RAM_PREFETCH_ITEMS
import com.amresalehin.emre.core.media.FAST_FLING_MICRO_BATCH_SIZE
import com.amresalehin.emre.search.AiFilter
import com.amresalehin.emre.search.FaceFilter
import com.amresalehin.emre.search.GpsFilter
import com.amresalehin.emre.core.catalog.MediaItem
import com.amresalehin.emre.search.MediaTypeFilter
import com.amresalehin.emre.search.OcrTextFilter
import com.amresalehin.emre.gallery.map.PhotoMapLocationCache
import com.amresalehin.emre.search.SearchEngine
import com.amresalehin.emre.search.SearchFilterState
import com.amresalehin.emre.search.TimeRangeFilter
import com.amresalehin.emre.core.media.buildGranularLookAheadPlan
import com.amresalehin.emre.core.media.isFastScrollJump
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.yield
import androidx.compose.runtime.withFrameNanos
import com.amresalehin.emre.core.media.ThumbnailPrewarmManager
import java.util.Locale
import com.amresalehin.emre.core.media.ThumbnailUtils
import com.amresalehin.emre.core.media.destinationTopBarEntrance
import com.amresalehin.emre.core.media.hasMediaLocationPermission
import com.amresalehin.emre.core.media.hasMediaPermission
import com.amresalehin.emre.core.media.shouldLoadCompleteMediaForHome
import com.amresalehin.emre.core.ui.UiResponsivenessCoordinator
import com.amresalehin.emre.core.ui.rememberAutoHideFilterRow
import com.amresalehin.emre.gallery.albums.CollectionBrowserSearchBar
import com.amresalehin.emre.gallery.albums.CollectionMediaListRow
import com.amresalehin.emre.navigation.LocalViewerCoordinatedProgress
import com.amresalehin.emre.search.CustomDateRangeDialog
import com.amresalehin.emre.search.SearchFilterChipsRow
import com.amresalehin.emre.settings.PermissionState

// Granular grid publication: get the first screen of outlines painted immediately,
// then stream remaining rows in small batches without hitching the UI thread.
private const val HOME_GRID_INITIAL_PUBLISH_ROWS = 8
private const val HOME_GRID_PROGRESS_PUBLISH_ROWS = 24
private const val PREFETCH_FLING_MAX_ROWS = DEFAULT_RAM_LOOK_AHEAD_ROWS + DEFAULT_DISK_LOOK_AHEAD_ROWS

internal fun toggleCollapsedGroupLabel(current: Set<String>, groupLabel: String): Set<String> {
    if (groupLabel.isBlank()) return current
    return if (groupLabel in current) current - groupLabel else current + groupLabel
}

@Immutable
private data class HomeGroupedData(
    val sortedMedia: List<MediaItem> = emptyList(),
    val groups: List<DayGroup> = emptyList()
)

/**
 * Identifies the exact inputs used to prepare a Home grid. Media lists are compared
 * by identity because collectionDisplayMedia is memoized; this avoids an O(n) list
 * comparison whenever Home becomes visible again.
 */
internal class HomeGridBuildInputs(
    private val mediaItems: List<MediaItem>,
    private val sortOrder: String,
    private val groupBy: String,
    private val folderSortOrder: String,
    private val randomSeed: Long,
    internal val gridColumns: Int,
    private val isTrueMosaic: Boolean,
    private val isCollectionMediaView: Boolean,
    private val collectionListView: Boolean
) {
    fun matches(
        mediaItems: List<MediaItem>,
        sortOrder: String,
        groupBy: String,
        folderSortOrder: String,
        randomSeed: Long,
        gridColumns: Int,
        isTrueMosaic: Boolean,
        isCollectionMediaView: Boolean,
        collectionListView: Boolean
    ): Boolean =
        this.mediaItems === mediaItems &&
            this.sortOrder == sortOrder &&
            this.groupBy == groupBy &&
            this.folderSortOrder == folderSortOrder &&
            this.randomSeed == randomSeed &&
            this.gridColumns == gridColumns &&
            this.isTrueMosaic == isTrueMosaic &&
            this.isCollectionMediaView == isCollectionMediaView &&
            this.collectionListView == collectionListView
}

@Immutable
internal data class HomeGridData(
    val sortedMedia: List<MediaItem> = emptyList(),
    // Exact flattened order of the rows rendered on Home; viewer navigation must use this
    // rather than the global sort when grouping changes the visible sequence.
    val viewerOrderedMedia: List<MediaItem> = emptyList(),
    val groupedRows: List<Pair<DayGroup, List<List<MediaItem>>>> = emptyList(),
    val predictivePrefetchRows: List<Pair<String, List<MediaItem>>> = emptyList(),
    val predictivePrefetchIndex: Map<String, Int> = emptyMap()
)

internal const val HOME_PINCH_STEP_OUT_THRESHOLD = 0.84f
internal const val HOME_PINCH_STEP_IN_THRESHOLD = 1.19f

internal data class PinchGridStepResult(
    val columns: Int,
    val remainingZoom: Float,
    val stepped: Boolean
)

internal fun computePinchGridStep(
    currentColumns: Int,
    accumulatedZoom: Float,
    zoomChange: Float,
    minColumns: Int = 1,
    maxColumns: Int = 6
): PinchGridStepResult {
    val clampedCols = currentColumns.coerceIn(minColumns, maxColumns)
    if (!zoomChange.isFinite() || zoomChange <= 0f || zoomChange == 1f) {
        return PinchGridStepResult(clampedCols, accumulatedZoom, stepped = false)
    }
    val nextZoom = (accumulatedZoom * zoomChange).coerceIn(0.5f, 2.0f)
    return when {
        nextZoom <= HOME_PINCH_STEP_OUT_THRESHOLD && clampedCols < maxColumns -> {
            PinchGridStepResult(
                columns = (clampedCols + 1).coerceAtMost(maxColumns),
                remainingZoom = 1f,
                stepped = true
            )
        }
        nextZoom >= HOME_PINCH_STEP_IN_THRESHOLD && clampedCols > minColumns -> {
            PinchGridStepResult(
                columns = (clampedCols - 1).coerceAtLeast(minColumns),
                remainingZoom = 1f,
                stepped = true
            )
        }
        (nextZoom < 1f && clampedCols >= maxColumns) || (nextZoom > 1f && clampedCols <= minColumns) -> {
            PinchGridStepResult(clampedCols, 1f, stepped = false)
        }
        else -> {
            PinchGridStepResult(clampedCols, nextZoom, stepped = false)
        }
    }
}

internal data class PendingGridAnchor(
    val uri: String,
    val targetColumns: Int,
    val scrollOffsetPx: Int = 0
)

internal fun resolveAnchoredLazyListIndex(
    groupedRows: List<Pair<DayGroup, List<List<MediaItem>>>>,
    collapsedGroupLabels: Set<String>,
    hasTopAlbumBanner: Boolean,
    anchorUri: String
): Int {
    var itemIndex = if (hasTopAlbumBanner) 1 else 0
    for ((group, rows) in groupedRows) {
        if (group.dayLabel.isNotBlank()) itemIndex++
        if (group.dayLabel !in collapsedGroupLabels) {
            for (row in rows) {
                if (row.any { it.uri == anchorUri }) {
                    return itemIndex
                }
                itemIndex++
            }
        }
    }
    return -1
}

class HomeScreenGridState internal constructor() {
    internal val gridData = mutableStateOf(HomeGridData())
    internal val completedGridInputs = mutableStateOf<HomeGridBuildInputs?>(null)
    internal val hasPreviouslyPublishedMedia = mutableStateOf(false)
}

private fun buildHomeGroupedData(
    media: List<MediaItem>,
    sortOrder: String,
    groupBy: String,
    folderSortOrder: String,
    randomSeed: Long = com.amresalehin.emre.core.catalog.RandomSortOrder.currentSeed()
): HomeGroupedData {
    val isRandom = com.amresalehin.emre.core.catalog.RandomSortOrder.isRandom(sortOrder)
    val sortedMedia = when {
        isRandom -> com.amresalehin.emre.core.catalog.RandomSortOrder.sortMedia(media, randomSeed)
        sortOrder == "date_asc" || sortOrder == "date_taken_asc" -> media.sortedWith(compareBy({ if (it.dateTakenMillis > 0) it.dateTakenMillis else it.dateAddedSeconds * 1000L }, { it.id }))
        sortOrder == "date_added_asc" -> media.sortedWith(compareBy({ it.dateAddedSeconds * 1000L }, { it.id }))
        sortOrder == "date_added_desc" -> media.sortedWith(compareByDescending<MediaItem> { it.dateAddedSeconds * 1000L }.thenBy { it.id })
        sortOrder == "name_asc" -> media.sortedWith(compareBy({ it.name.lowercase(Locale.getDefault()) }, { it.id }))
        sortOrder == "name_desc" -> media.sortedWith(compareByDescending<MediaItem> { it.name.lowercase(Locale.getDefault()) }.thenBy { it.id })
        sortOrder == "size_asc" -> media.sortedWith(compareBy<MediaItem> { it.sizeBytes }.thenBy { it.id })
        sortOrder == "size_desc" -> media.sortedWith(compareByDescending<MediaItem> { it.sizeBytes }.thenBy { it.id })
        else -> media.sortedWith(compareByDescending<MediaItem> { if (it.dateTakenMillis > 0) it.dateTakenMillis else it.dateAddedSeconds * 1000L }.thenBy { it.id })
    }
    val effectiveGroupBy = if (isRandom) "none" else groupBy
    val groups = groupMediaBy(sortedMedia, effectiveGroupBy, folderSortOrder)
    return HomeGroupedData(sortedMedia = sortedMedia, groups = groups)
}

private fun buildHomeGridData(
    grouped: HomeGroupedData,
    groupedRows: List<Pair<DayGroup, List<List<MediaItem>>>>,
    listView: Boolean = false,
    viewerOrderedMedia: List<MediaItem>? = null
): HomeGridData {
    val predictivePrefetchRows = groupedRows.flatMap { (group, rowChunks) ->
        rowChunks.map { row ->
            "day_${group.dayKey}_row_${row.first().uri}" to row
        }
    }
    val predictivePrefetchIndex = HashMap<String, Int>(predictivePrefetchRows.size)
    predictivePrefetchRows.forEachIndexed { index, row ->
        predictivePrefetchIndex[row.first] = index
    }
    return HomeGridData(
        sortedMedia = grouped.sortedMedia,
        viewerOrderedMedia = viewerOrderedMedia ?: if (listView) grouped.groups.flatMap { it.items } else flattenHomeGridRows(groupedRows),
        groupedRows = groupedRows,
        predictivePrefetchRows = predictivePrefetchRows,
        predictivePrefetchIndex = predictivePrefetchIndex
    )
}
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(
    listState: androidx.compose.foundation.lazy.LazyListState = androidx.compose.foundation.lazy.rememberLazyListState(),
    gridState: HomeScreenGridState? = null,
    media: List<MediaItem>,
    loading: Boolean,
    isRefreshing: Boolean = false,
    mediaLoadError: Boolean = false,
    hasMoreMedia: Boolean = false,
    isLoadingMoreMedia: Boolean = false,
    isHydratingMediaOutline: Boolean = false,
    onLoadMoreMedia: (() -> Unit)? = null,
    onMediaPageRetryReset: (() -> Unit)? = null,
    onLoadAllMedia: (() -> Unit)? = null,
    onRefresh: (() -> Unit)? = null,
    albumTitle: String? = null,
    sortOrder: String = "date_desc",
    groupBy: String = "day",
    folderSortOrder: String = "name_asc",
    gridColumns: Int = 3,
    gridStyle: String = "square",
    topContentPadding: Dp,
    bottomContentPadding: Dp,
    onClearAlbumFilter: () -> Unit = {},
    onAddPhotosToAlbum: (() -> Unit)? = null,
    onAiSyncAlbum: (() -> Unit)? = null,
    collectionMediaType: String? = null,
    collectionLoading: Boolean = false,
    collectionListView: Boolean = false,
    onCollectionListViewChange: (Boolean) -> Unit = {},
    onCollectionSortOrderChange: (String) -> Unit = {},
    onCollectionGroupByChange: (String) -> Unit = {},
    onCollectionFolderSortOrderChange: (String) -> Unit = {},
    onCollectionGridColumnsChange: (Int) -> Unit = {},
    onCollectionGridStyleChange: (String) -> Unit = {},
    onPermissionGranted: () -> Unit = {},
    onMoveToBin: (Set<String>) -> Unit = {},
    onMoveToLocked: (Set<String>) -> Unit = {},
    onShareItems: (Set<String>) -> Unit = {},
    onAddToAlbum: ((Set<String>) -> Unit)? = null,
    selectedUris: Set<String> = emptySet(),
    onSelectionChange: (Set<String>) -> Unit = {},
    enableSlideSelection: Boolean = false,
    onOpen: (MediaItem, List<MediaItem>) -> Unit,
    isVisible: Boolean = true
) {
    val context = LocalContext.current
    val homeScope = rememberCoroutineScope()
    val hapticFeedback = androidx.compose.ui.platform.LocalHapticFeedback.current
    val homePrefsRepo = remember(context) { com.amresalehin.emre.core.preferences.PreferencesRepository.getInstance(context.applicationContext) }
    val randomSeed by com.amresalehin.emre.core.catalog.RandomSortOrder.seed.collectAsStateWithLifecycle()
    val photoStacksEnabled by homePrefsRepo.photoStacksEnabled.collectAsStateWithLifecycle(initialValue = false)
    val unstackedStackIds by homePrefsRepo.unstackedStackIds.collectAsStateWithLifecycle(initialValue = emptySet())
    val stackTopPicks by homePrefsRepo.stackTopPicks.collectAsStateWithLifecycle(initialValue = emptyMap())
    val favouritesSet by homePrefsRepo.favourites.collectAsStateWithLifecycle(initialValue = emptySet())

    var pinchGridColumns by remember { mutableIntStateOf(gridColumns.coerceIn(1, 6)) }
    var isPinching by remember { mutableStateOf(false) }
    var showPinchColumnBadge by remember { mutableStateOf(false) }
    var pendingAnchor by remember { mutableStateOf<PendingGridAnchor?>(null) }
    LaunchedEffect(gridColumns) {
        if (!isPinching) {
            val coerced = gridColumns.coerceIn(1, 6)
            if (pinchGridColumns != coerced) {
                pinchGridColumns = coerced
            }
        }
    }
    LaunchedEffect(pinchGridColumns, isPinching) {
        if (isPinching) {
            showPinchColumnBadge = true
        } else if (showPinchColumnBadge) {
            kotlinx.coroutines.delay(750L)
            showPinchColumnBadge = false
        }
    }
    val selectionMode = selectedUris.isNotEmpty()
    val isCollectionMediaView = collectionMediaType == "album" || collectionMediaType == "folder" || collectionMediaType == "tag"
    val showCollectionFilterRow = rememberAutoHideFilterRow(
        listState = listState,
        enabled = isVisible && isCollectionMediaView,
        resetKey = collectionMediaType to albumTitle
    )
    val slideSelectionController = remember(enableSlideSelection) {
        if (enableSlideSelection) HomeSlideSelectionController() else null
    }
    val lazyListCoordinatesRef = remember(listState) {
        java.util.concurrent.atomic.AtomicReference<LayoutCoordinates?>(null)
    }
    // Each grouped section can be collapsed independently. Stable labels survive list
    // reordering; changing the grouping or collection intentionally resets this state.
    var collapsedGroupLabels by rememberSaveable(groupBy, collectionMediaType, albumTitle) {
        mutableStateOf<Set<String>>(emptySet())
    }
    val toggleGroupCollapse: (String) -> Unit = { groupLabel ->
        collapsedGroupLabels = toggleCollapsedGroupLabel(collapsedGroupLabels, groupLabel)
    }
    val showCollectionBackToTop by remember(listState, isCollectionMediaView) {
        derivedStateOf {
            isCollectionMediaView && (listState.firstVisibleItemIndex > 4 || listState.firstVisibleItemScrollOffset > 1200)
        }
    }
    // Keep collection media clear of the solid search-and-filter header overlay.

    val listTopContentPadding = if (isCollectionMediaView) topContentPadding + 56.dp else topContentPadding
    var collectionSearchQuery by rememberSaveable(collectionMediaType, albumTitle) { mutableStateOf("") }
    var collectionFilterState by remember(collectionMediaType, albumTitle) { mutableStateOf(SearchFilterState()) }
    var showCollectionViewOptions by remember { mutableStateOf(false) }
    var showCollectionDatePickerDialog by remember { mutableStateOf(false) }
    val collectionSearchFocusRequester = remember(collectionMediaType, albumTitle) { FocusRequester() }

    var pendingCollectionLocationFilter by remember { mutableStateOf<SearchFilterState?>(null) }
    val collectionLocationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val requestedFilter = pendingCollectionLocationFilter
        pendingCollectionLocationFilter = null
        if (granted && PhotoMapLocationCache.hasMediaLocationPermission(context)) {
            requestedFilter?.let { collectionFilterState = it }
        } else if (requestedFilter != null) {
            Toast.makeText(
                context,
                "Allow media location access to use location filters.",
                Toast.LENGTH_LONG
            ).show()
        }
    }
    fun applyCollectionFilter(newFilter: SearchFilterState) {
        if (
            newFilter.gpsFilter != GpsFilter.ALL &&
            !PhotoMapLocationCache.hasMediaLocationPermission(context)
        ) {
            pendingCollectionLocationFilter = newFilter
            collectionFilterState = newFilter.copy(gpsFilter = GpsFilter.ALL)
            collectionLocationPermissionLauncher.launch(Manifest.permission.ACCESS_MEDIA_LOCATION)
        } else {
            pendingCollectionLocationFilter = null
            collectionFilterState = newFilter
        }
    }

    val customPeopleMap by homePrefsRepo.customPeopleMap.collectAsStateWithLifecycle(initialValue = emptyMap())
    val rawFaceEngineId by remember(context) {
        com.amresalehin.emre.people.data.FaceRecognitionSettings.activeEngineFlow(context)
    }.collectAsStateWithLifecycle()
    val collectionFaceEngineId = com.amresalehin.emre.people.data.FaceRecognitionSettings.normalizeEngineId(rawFaceEngineId)
    var collectionIndexTick by remember { mutableIntStateOf(0) }
    LaunchedEffect(isCollectionMediaView) {
        if (!isCollectionMediaView) return@LaunchedEffect
        coroutineScope {
            launch {
                com.amresalehin.emre.ai.settings.AiStoreEvents.updates.conflate().collect {
                    collectionIndexTick++
                    kotlinx.coroutines.delay(600L)
                }
            }
            launch {
                com.amresalehin.emre.people.data.FaceStoreEvents.peopleUpdates.conflate().collect {
                    collectionIndexTick++
                    kotlinx.coroutines.delay(600L)
                }
            }
            launch {
                com.amresalehin.emre.people.data.FaceStoreEvents.mediaUpdates.conflate().collect {
                    collectionIndexTick++
                    kotlinx.coroutines.delay(600L)
                }
            }
            launch {
                var first = true
                com.amresalehin.emre.ai.ocr.OcrSyncEvents.dataVersion.collect {
                    if (first) {
                        first = false
                    } else {
                        collectionIndexTick++
                        kotlinx.coroutines.delay(600L)
                    }
                }
            }
        }
    }

    val collectionBaseFilteredMedia = remember(
        media,
        collectionSearchQuery,
        collectionFilterState.mediaType,
        collectionFilterState.favoritesOnly,
        collectionFilterState.timeRange,
        favouritesSet,
        isCollectionMediaView
    ) {
        if (!isCollectionMediaView) media else {
            val query = collectionSearchQuery.trim()
            val now = System.currentTimeMillis()
            media.filter { item ->
                val matchesQuery = query.isBlank() || item.name.contains(query, ignoreCase = true) ||
                    item.relativePath.contains(query, ignoreCase = true)
                val matchesType = when (collectionFilterState.mediaType) {
                    MediaTypeFilter.ALL -> true
                    MediaTypeFilter.PHOTOS -> !item.isVideo && !com.amresalehin.emre.core.media.MediaClassifier.isGif(item)
                    MediaTypeFilter.VIDEOS -> item.isVideo
                    MediaTypeFilter.GIFS -> com.amresalehin.emre.core.media.MediaClassifier.isGif(item)
                }
                val matchesFav = !collectionFilterState.favoritesOnly || item.uri in favouritesSet
                val itemTimestamp = if (item.dateTakenMillis > 0L) item.dateTakenMillis else item.dateAddedSeconds * 1000L
                val matchesTime = when (val time = collectionFilterState.timeRange) {
                    is TimeRangeFilter.AllTime -> true
                    is TimeRangeFilter.Last30Days -> itemTimestamp >= now - 30L * 24 * 60 * 60 * 1000L
                    is TimeRangeFilter.Last90Days -> itemTimestamp >= now - 90L * 24 * 60 * 60 * 1000L
                    is TimeRangeFilter.Custom -> itemTimestamp in time.startMillis..time.endMillis
                }
                matchesQuery && matchesType && matchesFav && matchesTime
            }
        }
    }

    val needsAsyncCollectionFilters = isCollectionMediaView && (
        collectionFilterState.gpsFilter != GpsFilter.ALL ||
        collectionFilterState.ocrTextFilter != OcrTextFilter.ALL ||
        collectionFilterState.faceFilter != FaceFilter.ALL ||
        collectionFilterState.aiFilter != AiFilter.ALL
    )
    val collectionSearchEngine = remember(context) { SearchEngine(context) }
    var asyncFilteredCollectionMedia by remember { mutableStateOf<List<MediaItem>?>(null) }
    var isFilteringCollection by remember { mutableStateOf(false) }

    LaunchedEffect(
        collectionBaseFilteredMedia,
        collectionFilterState.gpsFilter,
        collectionFilterState.ocrTextFilter,
        collectionFilterState.faceFilter,
        collectionFilterState.aiFilter,
        customPeopleMap,
        collectionFaceEngineId,
        collectionIndexTick,
        needsAsyncCollectionFilters
    ) {
        if (!needsAsyncCollectionFilters) {
            asyncFilteredCollectionMedia = null
            isFilteringCollection = false
            return@LaunchedEffect
        }
        isFilteringCollection = true
        val asyncOnlyFilter = SearchFilterState(
            gpsFilter = collectionFilterState.gpsFilter,
            ocrTextFilter = collectionFilterState.ocrTextFilter,
            faceFilter = collectionFilterState.faceFilter,
            aiFilter = collectionFilterState.aiFilter
        )
        asyncFilteredCollectionMedia = collectionSearchEngine.filterMediaByAttributes(
            media = collectionBaseFilteredMedia,
            filter = asyncOnlyFilter,
            favourites = favouritesSet,
            customPeopleMap = customPeopleMap,
            faceEngineId = collectionFaceEngineId
        )
        isFilteringCollection = false
    }

    val collectionDisplayMedia = if (needsAsyncCollectionFilters) {
        asyncFilteredCollectionMedia ?: emptyList()
    } else {
        collectionBaseFilteredMedia
    }

    BackHandler(enabled = isVisible && selectionMode) {
        onSelectionChange(emptySet())
    }
    var granted by remember { mutableStateOf(hasMediaPermission(context)) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val hasPermission = hasMediaPermission(context)
        granted = hasPermission
        if (hasPermission) onPermissionGranted()
    }
    LaunchedEffect(Unit) { granted = hasMediaPermission(context) }
    if (!granted) {
        val permissionsToRequest = when {
            Build.VERSION.SDK_INT >= 33 -> arrayOf(
                Manifest.permission.READ_MEDIA_IMAGES,
                Manifest.permission.READ_MEDIA_VIDEO,
                Manifest.permission.ACCESS_MEDIA_LOCATION
            )
            Build.VERSION.SDK_INT >= 29 -> arrayOf(
                Manifest.permission.READ_EXTERNAL_STORAGE,
                Manifest.permission.ACCESS_MEDIA_LOCATION
            )
            else -> arrayOf(
                Manifest.permission.READ_EXTERNAL_STORAGE
            )
        }
        PermissionState { launcher.launch(permissionsToRequest) }
        return
    }

    // Tie prepared rows to the lifetime of this screen's scroll state. Opening a
    // different folder/album creates a fresh LazyListState, so the previous
    // collection's rows cannot flash while the new collection is being prepared.
    // Returning from the viewer keeps the same state and therefore preserves both
    // the rendered rows and the user's scroll position.
    // This state is hoisted by EmreApp for Home and each collection. A collection
    // switch changes the keyed HomeScreen composition; keeping the published grid
    // outside that composition prevents the hidden Home list from being reconstructed
    // as an empty LazyColumn (which would clamp its retained scroll index to zero).
    val persistentGridState = gridState ?: remember(listState) { HomeScreenGridState() }
    var stackVisualSignals by remember {
        mutableStateOf(com.amresalehin.emre.gallery.collections.PhotoStackSignalStore.peekCachedSignals())
    }
    LaunchedEffect(photoStacksEnabled, collectionDisplayMedia, sortOrder) {
        if (!photoStacksEnabled ||
            collectionDisplayMedia.size < 2 ||
            com.amresalehin.emre.core.catalog.RandomSortOrder.isRandom(sortOrder)
        ) {
            return@LaunchedEffect
        }
        val loaded = com.amresalehin.emre.gallery.collections.PhotoStackSignalStore.loadSignalsForMedia(
            context = context,
            media = collectionDisplayMedia,
            onProgressiveUpdate = { partial -> stackVisualSignals = partial }
        )
        stackVisualSignals = loaded
    }
    val stackProjection = remember(
        collectionDisplayMedia,
        photoStacksEnabled,
        unstackedStackIds,
        stackTopPicks,
        favouritesSet,
        sortOrder,
        stackVisualSignals
    ) {
        if (!photoStacksEnabled || com.amresalehin.emre.core.catalog.RandomSortOrder.isRandom(sortOrder)) {
            com.amresalehin.emre.gallery.collections.StackedMediaProjection(collectionDisplayMedia, emptyMap(), emptyMap())
        } else {
            com.amresalehin.emre.gallery.collections.PhotoStackEngine.project(
                sortedMedia = collectionDisplayMedia,
                unstackedIds = unstackedStackIds,
                customTopPicks = stackTopPicks,
                favourites = favouritesSet,
                visualSignals = stackVisualSignals
            )
        }
    }
    val effectiveDisplayMedia = stackProjection.displayMedia
    val stackCountsByUri = remember(stackProjection) {
        stackProjection.stackByTopUri.mapValues { it.value.count }
    }
    var activePhotoStackId by remember { mutableStateOf<String?>(null) }
    var activePhotoStackAnchorUri by remember { mutableStateOf<String?>(null) }
    val activePhotoStack = remember(stackProjection, activePhotoStackId, activePhotoStackAnchorUri) {
        com.amresalehin.emre.gallery.collections.PhotoStackActionPlanner.resolveLiveStack(
            projection = stackProjection,
            stackId = activePhotoStackId,
            fallbackMemberUri = activePhotoStackAnchorUri
        )
    }
    val normalizedGridStyle = normalizeHomeGridStyle(gridStyle)
    val isTrueMosaic = normalizedGridStyle == "mosaic"
    val initialCollectionGridSeed = remember(
        persistentGridState,
        isCollectionMediaView,
        effectiveDisplayMedia,
        sortOrder,
        groupBy,
        folderSortOrder,
        randomSeed,
        pinchGridColumns,
        isTrueMosaic,
        collectionListView
    ) {
        if (isCollectionMediaView &&
            !persistentGridState.hasPreviouslyPublishedMedia.value &&
            effectiveDisplayMedia.isNotEmpty() &&
            effectiveDisplayMedia.size <= 300
        ) {
            val grouped = buildHomeGroupedData(effectiveDisplayMedia, sortOrder, groupBy, folderSortOrder, randomSeed)
            val useListView = collectionListView
            val viewerOrdered = grouped.groups.flatMap { it.items }
            val cols = pinchGridColumns.coerceIn(1, 6)
            val rows = grouped.groups.map { group ->
                val groupRows = when {
                    useListView -> emptyList()
                    isTrueMosaic -> packTrueMosaicRows(group.items, cols)
                    else -> group.items.chunked(cols)
                }
                group to groupRows
            }
            val builtData = buildHomeGridData(
                grouped = grouped,
                groupedRows = rows,
                listView = useListView,
                viewerOrderedMedia = viewerOrdered
            )
            val builtInputs = HomeGridBuildInputs(
                mediaItems = effectiveDisplayMedia,
                sortOrder = sortOrder,
                groupBy = groupBy,
                folderSortOrder = folderSortOrder,
                randomSeed = randomSeed,
                gridColumns = pinchGridColumns,
                isTrueMosaic = isTrueMosaic,
                isCollectionMediaView = true,
                collectionListView = collectionListView
            )
            builtData to builtInputs
        } else {
            null
        }
    }
    SideEffect {
        if (initialCollectionGridSeed != null && !persistentGridState.hasPreviouslyPublishedMedia.value) {
            persistentGridState.gridData.value = initialCollectionGridSeed.first
            persistentGridState.hasPreviouslyPublishedMedia.value = true
            persistentGridState.completedGridInputs.value = initialCollectionGridSeed.second
        }
    }
    var gridData by persistentGridState.gridData
    var completedGridInputs by persistentGridState.completedGridInputs
    // Once real media has been published, never replace that grid with a partial
    // reconstruction. A hidden Home screen can resume at any previously published
    // row, not just a row from a fully completed preparation pass.
    var hasPreviouslyPublishedMedia by persistentGridState.hasPreviouslyPublishedMedia
    var cachedGroupedMedia by remember { mutableStateOf<List<MediaItem>?>(null) }
    var cachedGroupedSortOrder by remember { mutableStateOf<String?>(null) }
    var cachedGroupedGroupBy by remember { mutableStateOf<String?>(null) }
    var cachedGroupedFolderSortOrder by remember { mutableStateOf<String?>(null) }
    var cachedGroupedRandomSeed by remember { mutableLongStateOf(Long.MIN_VALUE) }
    var cachedGroupedData by remember { mutableStateOf<HomeGroupedData?>(null) }

    // Home remains composed while other destinations are shown. Visibility changes
    // restart this effect, but an unchanged completed input set must reuse the current
    // grid rather than rebuilding it and temporarily shrinking the LazyColumn.
    LaunchedEffect(
        isVisible,
        effectiveDisplayMedia,
        sortOrder,
        randomSeed,
        groupBy,
        folderSortOrder,
        pinchGridColumns,
        isTrueMosaic,
        isCollectionMediaView,
        collectionListView,
        loading
    ) {
        if (!isVisible) return@LaunchedEffect
        // During a collection transition, visibleMediaForCurrentFilter is deliberately
        // empty until the async filter completes. Do not publish that transient empty
        // result over a previously rendered Home grid; doing so would clamp its scroll
        // position before the original media rows are restored.
        if (loading && hasPreviouslyPublishedMedia) return@LaunchedEffect
        if (completedGridInputs?.matches(
                mediaItems = effectiveDisplayMedia,
                sortOrder = sortOrder,
                groupBy = groupBy,
                folderSortOrder = folderSortOrder,
                randomSeed = randomSeed,
                gridColumns = pinchGridColumns,
                isTrueMosaic = isTrueMosaic,
                isCollectionMediaView = isCollectionMediaView,
                collectionListView = collectionListView
            ) == true
        ) {
            return@LaunchedEffect
        }

        // Progressive publication is valuable only before the first usable grid exists.
        // For subsequent data/configuration changes, keep the old rows mounted until the
        // complete replacement is ready so LazyListState cannot clamp its saved index.
        val preservePublishedGrid = hasPreviouslyPublishedMedia
        val grouped = cachedGroupedData?.takeIf {
            cachedGroupedMedia === effectiveDisplayMedia &&
                cachedGroupedSortOrder == sortOrder &&
                cachedGroupedGroupBy == groupBy &&
                cachedGroupedFolderSortOrder == folderSortOrder &&
                cachedGroupedRandomSeed == randomSeed
        } ?: withContext(Dispatchers.Default) {
            buildHomeGroupedData(effectiveDisplayMedia, sortOrder, groupBy, folderSortOrder, randomSeed)
        }.also { built ->
            cachedGroupedMedia = effectiveDisplayMedia
            cachedGroupedSortOrder = sortOrder
            cachedGroupedGroupBy = groupBy
            cachedGroupedFolderSortOrder = folderSortOrder
            cachedGroupedRandomSeed = randomSeed
            cachedGroupedData = built
        }
        val useListView = isCollectionMediaView && collectionListView
        // Viewer navigation already needs this exact grouped order. Compute it once and reuse
        // it during progressive publication and when the complete prefetch index is installed.
        val viewerOrderedMedia = withContext(Dispatchers.Default) {
            grouped.groups.flatMap { it.items }
        }

        val preparedRows = ArrayList<Pair<DayGroup, List<List<MediaItem>>>>(grouped.groups.size)
        var pendingItemsSincePublish = 0
        var hasPublishedRows = false
        val columnCount = pinchGridColumns.coerceIn(1, 6)
        val progressPublishItemThreshold = columnCount * HOME_GRID_PROGRESS_PUBLISH_ROWS

        for (group in grouped.groups) {
            if (useListView) {
                preparedRows.add(group to emptyList())
                pendingItemsSincePublish += group.items.size
                if (!preservePublishedGrid &&
                    (!hasPublishedRows || pendingItemsSincePublish >= progressPublishItemThreshold)
                ) {
                    gridData = HomeGridData(
                        sortedMedia = grouped.sortedMedia,
                        viewerOrderedMedia = viewerOrderedMedia,
                        groupedRows = preparedRows.toList()
                    )
                    if (grouped.sortedMedia.isNotEmpty()) hasPreviouslyPublishedMedia = true
                    hasPublishedRows = true
                    pendingItemsSincePublish = 0
                    withFrameNanos { }
                }
                continue
            }

            val groupRows = ArrayList<List<MediaItem>>()
            val groupEntryIndex = preparedRows.size
            preparedRows.add(group to emptyList())

            if (isTrueMosaic) {
                val packedGroupRows = withContext(Dispatchers.Default) {
                    packTrueMosaicRows(group.items, columnCount)
                }
                if (preservePublishedGrid) {
                    groupRows.addAll(packedGroupRows)
                    preparedRows[groupEntryIndex] = group to groupRows.toList()
                } else {
                    var rowOffset = 0
                    while (rowOffset < packedGroupRows.size) {
                        val rowsPerBatch = if (hasPublishedRows) {
                            HOME_GRID_PROGRESS_PUBLISH_ROWS
                        } else {
                            HOME_GRID_INITIAL_PUBLISH_ROWS
                        }
                        val nextRowOffset = (rowOffset + rowsPerBatch)
                            .coerceAtMost(packedGroupRows.size)
                        val batchRows = packedGroupRows.subList(rowOffset, nextRowOffset)
                        groupRows.addAll(batchRows)
                        preparedRows[groupEntryIndex] = group to groupRows.toList()
                        pendingItemsSincePublish += batchRows.sumOf { it.size }
                        rowOffset = nextRowOffset

                        if (!hasPublishedRows || pendingItemsSincePublish >= progressPublishItemThreshold) {
                            gridData = HomeGridData(
                                sortedMedia = grouped.sortedMedia,
                                viewerOrderedMedia = viewerOrderedMedia,
                                groupedRows = preparedRows.toList()
                            )
                            if (grouped.sortedMedia.isNotEmpty()) hasPreviouslyPublishedMedia = true
                            val isFirstPublication = !hasPublishedRows
                            hasPublishedRows = true
                            pendingItemsSincePublish = 0
                            if (isFirstPublication) withFrameNanos { } else yield()
                        }
                    }
                }
            } else {
                var itemOffset = 0
                while (itemOffset < group.items.size) {
                    val rowsPerBatch = if (hasPublishedRows) {
                        HOME_GRID_PROGRESS_PUBLISH_ROWS
                    } else {
                        HOME_GRID_INITIAL_PUBLISH_ROWS
                    }
                    val nextOffset = (itemOffset + columnCount * rowsPerBatch)
                        .coerceAtMost(group.items.size)
                    val batchRows = withContext(Dispatchers.Default) {
                        group.items.subList(itemOffset, nextOffset).chunked(columnCount)
                    }

                    groupRows.addAll(batchRows)
                    preparedRows[groupEntryIndex] = group to groupRows.toList()
                    pendingItemsSincePublish += nextOffset - itemOffset
                    itemOffset = nextOffset

                    if (!preservePublishedGrid &&
                        (!hasPublishedRows || pendingItemsSincePublish >= progressPublishItemThreshold)
                    ) {
                        gridData = HomeGridData(
                            sortedMedia = grouped.sortedMedia,
                            viewerOrderedMedia = viewerOrderedMedia,
                            groupedRows = preparedRows.toList()
                        )
                        if (grouped.sortedMedia.isNotEmpty()) hasPreviouslyPublishedMedia = true
                        val isFirstPublication = !hasPublishedRows
                        hasPublishedRows = true
                        pendingItemsSincePublish = 0

                        // Guarantee that the first real media rows reach a display frame before
                        // the remaining groups and rows continue to be prepared.
                        if (isFirstPublication) withFrameNanos { } else yield()
                    }
                }
            }
        }

        val completeRows = preparedRows.toList()
        val completedGrid = withContext(Dispatchers.Default) {
            buildHomeGridData(
                grouped = grouped,
                groupedRows = completeRows,
                listView = useListView,
                viewerOrderedMedia = viewerOrderedMedia
            )
        }
        gridData = completedGrid
        if (grouped.sortedMedia.isNotEmpty()) hasPreviouslyPublishedMedia = true
        completedGridInputs = HomeGridBuildInputs(
            mediaItems = effectiveDisplayMedia,
            sortOrder = sortOrder,
            groupBy = groupBy,
            folderSortOrder = folderSortOrder,
            randomSeed = randomSeed,
            gridColumns = pinchGridColumns,
            isTrueMosaic = isTrueMosaic,
            isCollectionMediaView = isCollectionMediaView,
            collectionListView = collectionListView
        )
    }

    LaunchedEffect(isCollectionMediaView, pinchGridColumns, isPinching) {
        if (isPinching) return@LaunchedEffect
        if (isCollectionMediaView) {
            if (pinchGridColumns != gridColumns) {
                onCollectionGridColumnsChange(pinchGridColumns)
            }
        } else if (pinchGridColumns != gridColumns) {
            homePrefsRepo.setGridColumns(pinchGridColumns)
        }
    }
    val sortedMedia = gridData.sortedMedia
    val viewerOrderedMedia = gridData.viewerOrderedMedia
    val expandedViewerMedia = remember(viewerOrderedMedia, stackProjection) {
        if (stackProjection.stackByTopUri.isEmpty()) {
            viewerOrderedMedia
        } else {
            viewerOrderedMedia.flatMap { mediaItem ->
                stackProjection.stackByTopUri[mediaItem.uri]?.items ?: listOf(mediaItem)
            }
        }
    }
    val groupedRows = gridData.groupedRows

    SideEffect {
        slideSelectionController?.updateSelection(
            selectedUris = selectedUris,
            onSelectionChange = onSelectionChange,
            onTap = { item ->
                when {
                    item.uri in selectedUris -> onSelectionChange(selectedUris - item.uri)
                    selectionMode -> onSelectionChange(selectedUris + item.uri)
                    else -> onOpen(item, expandedViewerMedia)
                }
            },
            orderedMedia = viewerOrderedMedia
        )
    }

    // Fetch another SQLite page only when the user approaches the end of the
    // currently rendered window. The page-size state restarts this observer after
    // each append, allowing a small amount of continuous scrolling without loading
    // the entire index in advance.
    LaunchedEffect(
        isVisible,
        listState,
        sortedMedia.size,
        media.size,
        hasMoreMedia,
        isLoadingMoreMedia,
        isHydratingMediaOutline,
        sortOrder,
        groupBy,
        albumTitle,
        isCollectionMediaView
    ) {
        if (!isVisible || !hasMoreMedia || isLoadingMoreMedia || isHydratingMediaOutline) return@LaunchedEffect

        // Non-default sorts and folder grouping need the complete input set to preserve
        // their global ordering. Keep that scan progressive; ordinary date-sorted views and
        // small filtered collections advance one bounded MediaStore page at a time.
        if (shouldLoadCompleteMediaForHome(sortOrder, groupBy)) {
            onLoadAllMedia?.invoke()
            return@LaunchedEffect
        }
        if (onLoadMoreMedia == null) return@LaunchedEffect

        snapshotFlow {
            val layoutInfo = listState.layoutInfo
            val lastVisibleIndex = layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
            val totalItems = layoutInfo.totalItemsCount
            val nearLoadedEnd = totalItems >= 5 && lastVisibleIndex >= totalItems - 5
            // Do not treat a short, fully visible filtered grid as a reason to scan the
            // rest of the device. Advance only while the user is scrolling at its end.
            nearLoadedEnd && listState.isScrollInProgress
        }.distinctUntilChanged().collect { nearEnd ->
            if (nearEnd) {
                onLoadMoreMedia()
            } else {
                onMediaPageRetryReset?.invoke()
            }
        }
    }

    // Track dots, section anchors, and sort-value preview labels are computed off-thread
    // so large libraries never allocate/format thousands of date labels on the UI thread.
    val scrollbarSections by produceState<List<FastScrollSection>>(
        initialValue = emptyList(),
        groupedRows,
        groupBy,
        collapsedGroupLabels,
        isCollectionMediaView,
        collectionListView,
        albumTitle
    ) {
        value = withContext(Dispatchers.Default) {
            buildFastScrollSections(
                groupedRows = groupedRows,
                groupBy = groupBy,
                listMode = isCollectionMediaView && collectionListView,
                leadingItemCount = if (!isCollectionMediaView && albumTitle != null) 1 else 0,
                collapsedGroupLabels = collapsedGroupLabels
            )
        }
    }
    val scrollPreviewSections by produceState<List<FastScrollSection>>(
        initialValue = emptyList(),
        groupedRows,
        sortOrder,
        collapsedGroupLabels,
        isCollectionMediaView,
        collectionListView,
        albumTitle
    ) {
        value = withContext(Dispatchers.Default) {
            buildFastScrollSortPreviewSections(
                groupedRows = groupedRows,
                sortOrder = sortOrder,
                listMode = isCollectionMediaView && collectionListView,
                leadingItemCount = if (!isCollectionMediaView && albumTitle != null) 1 else 0,
                collapsedGroupLabels = collapsedGroupLabels
            )
        }
    }
    val predictivePrefetchRows = gridData.predictivePrefetchRows
    val predictivePrefetchIndex = gridData.predictivePrefetchIndex
    var observedScrollDirection by remember(listState) { mutableIntStateOf(1) }

    // Disk look-ahead continues during scrolling, but visible thumbnail requests pre-empt it.
    LaunchedEffect(isVisible, context) {
        ThumbnailPrewarmManager.setActive(context.applicationContext, isVisible)
    }
    LaunchedEffect(gridData, completedGridInputs, pendingAnchor) {
        val anchor = pendingAnchor ?: return@LaunchedEffect
        if (completedGridInputs?.gridColumns != anchor.targetColumns) return@LaunchedEffect
        val targetIndex = resolveAnchoredLazyListIndex(
            groupedRows = gridData.groupedRows,
            collapsedGroupLabels = collapsedGroupLabels,
            hasTopAlbumBanner = !isCollectionMediaView && albumTitle != null,
            anchorUri = anchor.uri
        )
        if (targetIndex >= 0) {
            runCatching { listState.scrollToItem(targetIndex, anchor.scrollOffsetPx) }
        }
        pendingAnchor = null
    }

    LaunchedEffect(isVisible, listState) {
        if (!isVisible) {
            UiResponsivenessCoordinator.setUiBusy("home_scroll", false)
            return@LaunchedEffect
        }
        snapshotFlow { listState.isScrollInProgress }
            .distinctUntilChanged()
            .collect { scrolling ->
                UiResponsivenessCoordinator.setUiBusy("home_scroll", scrolling)
            }
    }
    DisposableEffect(Unit) {
        onDispose { UiResponsivenessCoordinator.setUiBusy("home_scroll", false) }
    }

    val homeDensity = LocalDensity.current.density
    val hasFlingPrewarmHint = remember(listState) { java.util.concurrent.atomic.AtomicBoolean(false) }
    val predictivePrefetchConnection = remember(listState, predictivePrefetchRows, predictivePrefetchIndex, homeDensity) {
        object : NestedScrollConnection {
            override suspend fun onPreFling(available: Velocity): Velocity {
                // Density-scaled threshold (~400 dp/s, matching 1200 px/s on xxhdpi).
                val minFlingVelocityPx = 400f * homeDensity.coerceAtLeast(1f)
                if (predictivePrefetchRows.isEmpty() || kotlin.math.abs(available.y) < minFlingVelocityPx) return Velocity.Zero

                val forward = observedScrollDirection > 0
                val visibleIndices = listState.layoutInfo.visibleItemsInfo.mapNotNull {
                    predictivePrefetchIndex[it.key.toString()]
                }
                if (visibleIndices.isEmpty()) return Velocity.Zero

                val anchor = (if (forward) visibleIndices.maxOrNull() else visibleIndices.minOrNull()) ?: return Velocity.Zero
                val rowsSnapshot = predictivePrefetchRows
                val rowEstimatePx = (75f * homeDensity.coerceAtLeast(1f)).coerceAtLeast(75f)
                homeScope.launch(Dispatchers.Default) {
                    val lastIndex = rowsSnapshot.lastIndex
                    val predictedRows = (kotlin.math.abs(available.y) * 0.35f / rowEstimatePx)
                        .toInt().coerceIn(DEFAULT_RAM_LOOK_AHEAD_ROWS, PREFETCH_FLING_MAX_ROWS)
                    val targetRange = if (forward) {
                        (anchor + 1)..(anchor + predictedRows).coerceAtMost(lastIndex)
                    } else {
                        (anchor - 1) downTo (anchor - predictedRows).coerceAtLeast(0)
                    }
                    val lookAheadItems = targetRange.flatMap { rowsSnapshot[it].second }
                        .asSequence().distinctBy { it.uri }.take(DEFAULT_DISK_MAX_ITEMS).toList()
                    if (lookAheadItems.isNotEmpty()) {
                        hasFlingPrewarmHint.set(true)
                        ThumbnailPrewarmManager.prioritize(
                            context.applicationContext,
                            lookAheadItems
                        )
                    }
                }
                return Velocity.Zero
            }
        }
    }
    // Keep a rolling, directional RAM-prefetch worker active during flings.
    // The viewport is the highest-priority workload; speculative decoding is deliberately
    // tiny during fast scroll and is cancelled/replaced whenever the landing window moves.
    LaunchedEffect(
        isVisible,
        listState,
        predictivePrefetchRows,
        predictivePrefetchIndex
    ) {
        if (!isVisible) return@LaunchedEffect
        val appContext = context.applicationContext
        val imageLoader = Coil.imageLoader(appContext)
        val ramPrefetchWindows = Channel<List<MediaItem>>(Channel.CONFLATED)
        val isScrollingFlow = MutableStateFlow(false)
        val isFastFlingFlow = MutableStateFlow(false)
        var previousFirstItem = -1
        var previousAnchor = -1
        var previousDirection = 1

        val ramPrefetchWorker = launch(Dispatchers.Default) {
            var pendingItems = emptyList<MediaItem>()
            while (currentCoroutineContext().isActive) {
                if (pendingItems.isEmpty()) {
                    pendingItems = ramPrefetchWindows.receiveCatching().getOrNull() ?: break
                }
                ramPrefetchWindows.tryReceive().getOrNull()?.let { latestWindow ->
                    pendingItems = latestWindow
                }
                if (pendingItems.isEmpty()) continue

                // During a rapid fling, give 100% of Coil's fetcher/decoder/GPU bandwidth to
                // visible tiles instead of decoding off-screen rows that will immediately scroll past.
                if (isFastFlingFlow.value) {
                    kotlinx.coroutines.delay(48L)
                    continue
                }

                // While visible tiles are actively decoding during scroll, yield briefly so
                // on-screen tiles always finish first without competing for ImageDecoder slots.
                val hasVisible = ThumbnailPrewarmManager.hasActiveVisibleRequests()
                if (hasVisible && isScrollingFlow.value) {
                    kotlinx.coroutines.delay(32L)
                    continue
                }
                val batchSize = when {
                    hasVisible -> 2
                    isScrollingFlow.value -> 3
                    else -> 6
                }
                val microBatch = pendingItems.take(batchSize)
                pendingItems = pendingItems.drop(microBatch.size)
                val uncached = microBatch.filter { item ->
                    val version = ThumbnailUtils.thumbnailVersionToken(item)
                    !ThumbnailUtils.isThumbnailInMemoryCache(appContext, item.uri, version) &&
                        (!hasVisible || com.amresalehin.emre.core.media.PreparedThumbnailCache.hasPreparedFileFast(
                            context = appContext,
                            uri = item.uri,
                            cacheVersion = version
                        ))
                }
                if (uncached.isNotEmpty()) {
                    supervisorScope {
                        uncached.map { item ->
                            async(Dispatchers.IO) {
                                val version = ThumbnailUtils.thumbnailVersionToken(item)
                                try {
                                    imageLoader.execute(
                                        ThumbnailUtils.buildThumbnailRequest(
                                            context = appContext,
                                            uri = item.uri,
                                            isPrefetch = true,
                                            cacheVersion = version
                                        )
                                    )
                                } catch (cancelled: CancellationException) {
                                    // Re-throw only if the worker itself was cancelled; a yielded
                                    // or coalesced single-item cancellation must never kill the worker.
                                    if (!currentCoroutineContext().isActive) throw cancelled
                                } catch (_: Throwable) {
                                    // Ignore speculative prefetch failures; visible cells will retry.
                                }
                            }
                        }.awaitAll()
                    }
                }
                yield()
            }
        }

        try {
            snapshotFlow {
                val info = listState.layoutInfo.visibleItemsInfo
                val first = if (info.isEmpty()) -1 else info.first().index
                val last = if (info.isEmpty()) -1 else info.last().index
                Triple(first, last, listState.isScrollInProgress)
            }.distinctUntilChanged().conflate().collect { (firstItemIdx, lastItemIdx, isScrolling) ->
                isScrollingFlow.value = isScrolling
                if (!isScrolling) isFastFlingFlow.value = false
                if (firstItemIdx < 0 || lastItemIdx < 0 || predictivePrefetchRows.isEmpty()) {
                    isFastFlingFlow.value = false
                    ramPrefetchWindows.trySend(emptyList())
                    previousFirstItem = firstItemIdx
                    previousAnchor = -1
                    return@collect
                }

                val direction = when {
                    previousFirstItem < 0 -> observedScrollDirection
                    firstItemIdx > previousFirstItem -> 1
                    firstItemIdx < previousFirstItem -> -1
                    else -> observedScrollDirection
                }.let { if (it == 0) 1 else it }
                observedScrollDirection = direction

                // Capture visible keys cheaply on Main, then run index lookup, sorting,
                // look-ahead planning, and prewarm queue updates on Dispatchers.Default.
                val visibleKeys = listState.layoutInfo.visibleItemsInfo.map { it.key }
                val rowsSnapshot = predictivePrefetchRows
                val indexSnapshot = predictivePrefetchIndex
                val prevAnchorSnapshot = previousAnchor
                val prevDirSnapshot = previousDirection

                val stepResult = withContext(Dispatchers.Default) {
                    val visibleRows = visibleKeys
                        .mapNotNull { indexSnapshot[it.toString()] }
                        .distinct()
                        .sorted()
                    if (visibleRows.isEmpty()) {
                        return@withContext null
                    }
                    val anchor = if (direction > 0) visibleRows.last() else visibleRows.first()
                    val fastScrollJump = isFastScrollJump(prevAnchorSnapshot, anchor, isScrolling)
                    isFastFlingFlow.value = fastScrollJump
                    val viewportMoved = anchor != prevAnchorSnapshot || direction != prevDirSnapshot
                    if (viewportMoved || prevAnchorSnapshot < 0 || !isScrolling) {
                        val plan = buildGranularLookAheadPlan(
                            rows = rowsSnapshot,
                            visibleRowIndices = visibleRows,
                            direction = direction,
                            ramAheadRows = when {
                                fastScrollJump -> 4
                                isScrolling -> 6
                                else -> rowsSnapshot.size
                            },
                            ramBehindRows = 0,
                            ramMaxItems = when {
                                fastScrollJump -> FAST_FLING_RAM_PREFETCH_ITEMS
                                isScrolling -> FAST_FLING_RAM_PREFETCH_ITEMS * 2
                                else -> DEFAULT_RAM_PREFETCH_ITEMS
                            },
                            microBatchSize = FAST_FLING_MICRO_BATCH_SIZE,
                            diskAheadRows = if (isScrolling || fastScrollJump) 0 else DEFAULT_DISK_LOOK_AHEAD_ROWS,
                            diskMaxItems = if (isScrolling || fastScrollJump) 0 else DEFAULT_DISK_MAX_ITEMS
                        )
                        // Preserve any landing-window queue staged by onPreFling instead of wiping it
                        // on the first scroll frame; replace it cleanly once the scroll settles.
                        if (!isScrolling && !fastScrollJump) {
                            hasFlingPrewarmHint.set(false)
                            ThumbnailPrewarmManager.prioritize(appContext, plan.diskItems)
                        } else if (!hasFlingPrewarmHint.get()) {
                            ThumbnailPrewarmManager.prioritize(appContext, emptyList())
                        }
                        ramPrefetchWindows.trySend(plan.ramMicroBatches.flatten())
                        anchor to direction
                    } else {
                        prevAnchorSnapshot to prevDirSnapshot
                    }
                }
                if (stepResult == null) {
                    ramPrefetchWindows.trySend(emptyList())
                    previousAnchor = -1
                } else {
                    previousAnchor = stepResult.first
                    previousDirection = stepResult.second
                }
                previousFirstItem = firstItemIdx
            }
        } finally {
            ramPrefetchWindows.close()
            ramPrefetchWorker.cancel()
        }
    }


    val pullRefreshState = rememberPullToRefreshState()

    PullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = {
            hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
            onRefresh?.invoke()
        },
        modifier = Modifier.fillMaxSize(),
        state = pullRefreshState,
        indicator = {
            PullToRefreshDefaults.Indicator(
                state = pullRefreshState,
                isRefreshing = isRefreshing,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = listTopContentPadding)
            )
        }
    ) {
        val density = LocalDensity.current
        val galleryFlingBehavior = rememberGalleryFlingBehavior()
        val currentSelectedUris by rememberUpdatedState(selectedUris)
        val currentSelectionMode by rememberUpdatedState(selectionMode)
        val currentOnSelectionChange by rememberUpdatedState(onSelectionChange)
        val currentOnOpen by rememberUpdatedState(onOpen)
        val currentExpandedViewerMedia by rememberUpdatedState(expandedViewerMedia)
        val stableRowOnLongPress = remember {
            { item: MediaItem -> currentOnSelectionChange(currentSelectedUris + item.uri) }
        }
        val stableRowOnToggleSelection = remember {
            { item: MediaItem ->
                val current = currentSelectedUris
                currentOnSelectionChange(if (item.uri in current) current - item.uri else current + item.uri)
            }
        }
        val stableRowOnOpen = remember {
            { item: MediaItem ->
                if (currentSelectionMode) {
                    val current = currentSelectedUris
                    currentOnSelectionChange(if (item.uri in current) current - item.uri else current + item.uri)
                } else {
                    currentOnOpen(item, currentExpandedViewerMedia)
                }
            }
        }
        val pinchEnabled by rememberUpdatedState(!(isCollectionMediaView && collectionListView))
        val initialScreenWidth = LocalConfiguration.current.screenWidthDp.dp
        var measuredWidthDp by remember(initialScreenWidth) { mutableStateOf(initialScreenWidth) }
        val containerWidth = (measuredWidthDp - 24.dp).coerceAtLeast(120.dp)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .onSizeChanged { size ->
                    if (size.width > 0) {
                        measuredWidthDp = with(density) { size.width.toDp() }
                    }
                }
                .nestedScroll(predictivePrefetchConnection)
        ) {
        androidx.compose.runtime.CompositionLocalProvider(
            LocalPhotoStackCounts provides stackCountsByUri,
            LocalPhotoStackBadgeClick provides { topUri ->
                val clickedStack = stackProjection.stackByTopUri[topUri]
                if (clickedStack != null && clickedStack.count > 1) {
                    activePhotoStackId = clickedStack.id
                    activePhotoStackAnchorUri = topUri
                }
            }
        ) {
        LazyColumn(
            state = listState,
            flingBehavior = galleryFlingBehavior,
            modifier = Modifier
                .fillMaxSize()
                .onGloballyPositioned { coordinates ->
                    lazyListCoordinatesRef.set(coordinates)
                    slideSelectionController?.updateViewport(
                        bounds = coordinates.boundsInRoot(),
                        edgeZonePx = with(density) { 160.dp.toPx() },
                        maxEdgeVelocityPxPerSecond = with(density) { 2_400.dp.toPx() }
                    )
                }
                .pointerInput(slideSelectionController, listState) {
                    val controller = slideSelectionController
                        ?: return@pointerInput

                    coroutineScope {
                        awaitEachGesture {
                            val down = awaitFirstDown(
                                requireUnconsumed = false,
                                pass = PointerEventPass.Initial
                            )
                            // Tapping during an active scroll/fling stops the fling and must never open media.
                            if (listState.isScrollInProgress) {
                                return@awaitEachGesture
                            }
                            val longPress = awaitLongPressOrCancellation(down.id)
                            if (longPress == null) {
                                val upChange = currentEvent.changes.firstOrNull { it.id == down.id }
                                val singlePointer = currentEvent.changes.size == 1
                                val withinTapDuration = upChange != null &&
                                    (upChange.uptimeMillis - down.uptimeMillis) < viewConfiguration.longPressTimeoutMillis
                                if (upChange != null &&
                                    !upChange.pressed &&
                                    !upChange.isConsumed &&
                                    !down.isConsumed &&
                                    singlePointer &&
                                    withinTapDuration &&
                                    !listState.isScrollInProgress
                                ) {
                                    val delta = upChange.position - down.position
                                    val touchSlop = viewConfiguration.touchSlop
                                    val distanceSquared = delta.x * delta.x + delta.y * delta.y
                                    if (distanceSquared <= touchSlop * touchSlop) {
                                        val startCoordinates = lazyListCoordinatesRef.get()
                                            ?: return@awaitEachGesture
                                        val startPositionInRoot = startCoordinates.localToRoot(down.position)
                                        controller.itemAt(startPositionInRoot)?.let(controller::tap)
                                    }
                                }
                                return@awaitEachGesture
                            }

                            val startCoordinates = lazyListCoordinatesRef.get()
                                ?: return@awaitEachGesture
                            val startPositionInRoot = startCoordinates.localToRoot(down.position)
                            val startItem = controller.itemAt(startPositionInRoot)
                                ?: return@awaitEachGesture

                            controller.begin(startItem)
                            try {
                                longPress.consume()
                                var pointerPositionInRoot =
                                    startCoordinates.localToRoot(longPress.position)
                                controller.selectAt(pointerPositionInRoot)

                                val autoScrollJob = launch {
                                    var previousFrameNanos = 0L
                                    while (isActive) {
                                        val frameNanos = withFrameNanos { it }
                                        val previous = previousFrameNanos
                                        previousFrameNanos = frameNanos
                                        val velocity =
                                            controller.edgeScrollVelocity(pointerPositionInRoot)
                                        if (previous == 0L || velocity == 0f) continue

                                        val frameSeconds = (
                                            (frameNanos - previous).coerceAtLeast(0L) /
                                                1_000_000_000f
                                            ).coerceAtMost(0.05f)
                                        val scrollDelta = velocity * frameSeconds
                                        if (kotlin.math.abs(scrollDelta) >= 0.25f) {
                                            listState.scrollBy(scrollDelta)
                                            controller.selectAt(pointerPositionInRoot)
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

                                        val coordinates = lazyListCoordinatesRef.get() ?: break
                                        pointerPositionInRoot = coordinates.localToRoot(change.position)
                                        change.consume()
                                        controller.selectAt(pointerPositionInRoot)
                                    }
                                } finally {
                                    autoScrollJob.cancel()
                                }
                            } finally {
                                controller.end()
                            }
                        }
                    }
                }
                .pointerInput(listState) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        var accumulatedZoom = 1f
                        var pinchEngaged = false
                        try {
                            do {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                if (!pinchEnabled) continue
                                val pressedCount = event.changes.count { it.pressed }
                                if (pressedCount >= 2) {
                                    if (!pinchEngaged) {
                                        pinchEngaged = true
                                        isPinching = true
                                    }
                                    val zoomChange = event.calculateZoom()
                                    event.changes.forEach { it.consume() }
                                    val step = computePinchGridStep(
                                        currentColumns = pinchGridColumns,
                                        accumulatedZoom = accumulatedZoom,
                                        zoomChange = zoomChange
                                    )
                                    accumulatedZoom = step.remainingZoom
                                    if (step.stepped) {
                                        val anchorItem = listState.layoutInfo.visibleItemsInfo.firstOrNull { info ->
                                            val keyStr = info.key as? String
                                            keyStr != null && keyStr.contains("_row_")
                                        }
                                        val anchorUri = (anchorItem?.key as? String)
                                            ?.substringAfter("_row_", "")
                                            ?.takeIf { it.isNotEmpty() }
                                        if (anchorUri != null) {
                                            pendingAnchor = PendingGridAnchor(
                                                uri = anchorUri,
                                                targetColumns = step.columns,
                                                scrollOffsetPx = (-anchorItem.offset).coerceAtLeast(0)
                                            )
                                        }
                                        pinchGridColumns = step.columns
                                        hapticFeedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                } else if (pinchEngaged) {
                                    event.changes.forEach { it.consume() }
                                }
                            } while (event.changes.any { it.pressed })
                        } finally {
                            isPinching = false
                        }
                    }
                },
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = listTopContentPadding,
                bottom = bottomContentPadding
            ),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (!isCollectionMediaView && albumTitle != null) {
                val isCollection = albumTitle in listOf("Locked folder", "Bin", "Archive", "Favourites", "Videos", "Recently added")
                val collectionIcon = when (albumTitle) {
                    "Favourites" -> Icons.Default.Favorite
                    "Videos" -> Icons.Default.PlayCircle
                    "Recently added" -> Icons.Default.Schedule
                    "Locked folder" -> Icons.Outlined.Lock
                    "Bin" -> Icons.Outlined.Delete
                    "Archive" -> Icons.Outlined.Archive
                    else -> Icons.Outlined.Folder
                }
                item {
                    val returnProgress = LocalViewerCoordinatedProgress.current
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp, vertical = 2.dp)
                            .destinationTopBarEntrance(returnProgress),
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(collectionIcon, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(if (isCollection) "Collection" else "Album", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.7f))
                                Text(albumTitle, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSecondaryContainer, maxLines = 1, softWrap = false, modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE))
                            }
                            if (onAddPhotosToAlbum != null) {
                                FilledTonalButton(
                                    onClick = onAddPhotosToAlbum,
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    modifier = Modifier.height(34.dp)
                                ) {
                                    Icon(Icons.Outlined.Add, null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Add photos", style = MaterialTheme.typography.labelMedium)
                                }
                                Spacer(Modifier.width(6.dp))
                            }
                            IconButton(onClick = onClearAlbumFilter, modifier = Modifier.size(32.dp)) {
                                Icon(Icons.Outlined.Close, "Clear filter", tint = MaterialTheme.colorScheme.onSecondaryContainer)
                            }
                        }
                    }
                }
            }

            if (sortedMedia.isEmpty() && mediaLoadError) {
                item(key = "home_media_load_error", contentType = "home_media_load_error") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 48.dp, horizontal = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            "Couldn't load media",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Your gallery couldn't be read. Check media access and try again.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall,
                            textAlign = TextAlign.Center
                        )
                        if (onRefresh != null) {
                            Spacer(Modifier.height(14.dp))
                            OutlinedButton(onClick = { onRefresh.invoke() }) {
                                Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Try again")
                            }
                        }
                    }
                }
            } else if (sortedMedia.isEmpty() && !loading && !isFilteringCollection && collectionDisplayMedia.isEmpty()) {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 48.dp, horizontal = 24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        if (albumTitle != null) {
                            val hasCollectionQueryOrFilter = collectionSearchQuery.isNotBlank() || !collectionFilterState.isDefault
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Icon(Icons.Default.PhotoLibrary, contentDescription = null, modifier = Modifier.size(54.dp), tint = MaterialTheme.colorScheme.primary)
                                Spacer(Modifier.height(12.dp))
                                Text(
                                    when {
                                        hasCollectionQueryOrFilter -> "No matching media"
                                        collectionMediaType == "folder" -> "No media in this folder"
                                        collectionMediaType == "tag" -> "No photos with this tag"
                                        else -> "No photos in this album"
                                    },
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    when {
                                        hasCollectionQueryOrFilter -> "Try adjusting your search or filters."
                                        collectionMediaType == "folder" -> "This folder does not contain accessible photos or videos."
                                        collectionMediaType == "tag" -> "No accessible photos or videos match this tag."
                                        else -> "Add photos from your gallery to populate this album."
                                    },
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    style = MaterialTheme.typography.bodySmall
                                )
                                if (!collectionFilterState.isDefault) {
                                    Spacer(Modifier.height(14.dp))
                                    OutlinedButton(onClick = { collectionFilterState = SearchFilterState() }) {
                                        Text("Clear filters")
                                    }
                                } else if (onAddPhotosToAlbum != null) {
                                    Spacer(Modifier.height(16.dp))
                                    Button(onClick = onAddPhotosToAlbum) {
                                        Icon(Icons.Outlined.Add, null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Add photos")
                                    }
                                }
                            }
                        } else {
                            Text("No photos or videos found", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            } else if (sortedMedia.isNotEmpty()) {
                groupedRows.forEach { (group, rowChunks) ->
                    val isGroupExpanded = group.dayLabel !in collapsedGroupLabels
                    if (group.dayLabel.isNotBlank()) {
                        item(key = "header_${group.dayKey}", contentType = "header") {
                            val allGroupSelected = remember(group.items, selectedUris) {
                                group.items.isNotEmpty() && group.items.all { it.uri in selectedUris }
                            }
                            HomeGroupHeader(
                                group = group,
                                isExpanded = isGroupExpanded,
                                onToggleExpand = { toggleGroupCollapse(group.dayLabel) },
                                allSelected = allGroupSelected,
                                onToggleSelectGroup = {
                                    val groupUris = group.items.map { it.uri }.toSet()
                                    onSelectionChange(
                                        if (allGroupSelected) selectedUris - groupUris else selectedUris + groupUris
                                    )
                                }
                            )
                        }
                    }

                    if (isCollectionMediaView && collectionListView) {
                        if (isGroupExpanded) {
                            items(
                            count = group.items.size,
                            key = { itemIndex -> "collection_list_${group.dayKey}_${group.items[itemIndex].uri}" },
                            contentType = { "collection_list_row" }
                        ) { itemIndex ->
                            val item = group.items[itemIndex]
                            CollectionMediaListRow(
                                item = item,
                                selected = item.uri in selectedUris,
                                onClick = {
                                    if (selectionMode) {
                                        onSelectionChange(if (item.uri in selectedUris) selectedUris - item.uri else selectedUris + item.uri)
                                    } else {
                                        onOpen(item, expandedViewerMedia)
                                    }
                                },
                                onLongClick = { onSelectionChange(selectedUris + item.uri) },
                                dragSelectionController = slideSelectionController
                            )
                        }
                        }
                    } else if (isGroupExpanded) {
                        items(
                            count = rowChunks.size,
                            key = { rIdx -> "day_${group.dayKey}_row_${rowChunks[rIdx].first().uri}" },
                            contentType = { rIdx ->
                                val rowSize = rowChunks[rIdx].size
                                if (isTrueMosaic) "mosaic_quilt_$rowSize" else "photo_row_$rowSize"
                            }
                        ) { rowIndex ->
                            if (isTrueMosaic) {
                                TrueMosaicRow(
                                    items = rowChunks[rowIndex],
                                    containerWidth = containerWidth,
                                    columns = pinchGridColumns,
                                    blockIndex = rowIndex,
                                    isLastRowInGroup = (rowIndex == rowChunks.lastIndex),
                                    selectedUris = selectedUris,
                                    dragSelectionController = slideSelectionController,
                                    onLongPress = stableRowOnLongPress,
                                    onToggleSelection = stableRowOnToggleSelection,
                                    onOpen = stableRowOnOpen
                                )
                            } else {
                                JustifiedMosaicRow(
                                    items = rowChunks[rowIndex],
                                    containerWidth = containerWidth,
                                    rowIndex = rowIndex,
                                    isSquare = (normalizedGridStyle == "square"),
                                    selectedUris = selectedUris,
                                    dragSelectionController = slideSelectionController,
                                    onLongPress = stableRowOnLongPress,
                                    onToggleSelection = stableRowOnToggleSelection,
                                    onOpen = stableRowOnOpen
                                )
                            }
                        }
                    }
                }
            }
            if (isLoadingMoreMedia) {
                item(key = "media_page_loading", contentType = "media_page_loading") {
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp
                        )
                    }
                }
            }
        }
        }

        HomeFastScrollbar(
            listState = listState,
            topContentPadding = listTopContentPadding,
            bottomContentPadding = bottomContentPadding,
            thumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
            sections = scrollbarSections,
            previewSections = scrollPreviewSections
        )

        AnimatedVisibility(
            visible = showCollectionBackToTop,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 16.dp),
            enter = fadeIn(tween(160)) + scaleIn(tween(160)),
            exit = fadeOut(tween(120)) + scaleOut(tween(120))
        ) {
            SmallFloatingActionButton(
                onClick = {
                    homeScope.launch { listState.scrollToItem(0) }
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

        if (isCollectionMediaView) {
            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.background)
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CollectionBrowserSearchBar(
                    query = collectionSearchQuery,
                    onQueryChange = { collectionSearchQuery = it },
                    placeholder = "Search in " + (albumTitle ?: when (collectionMediaType) {
                        "album" -> "album"
                        "tag" -> "tag"
                        else -> "folder"
                    }) + "…",
                    onBack = onClearAlbumFilter,
                    onOpenViewOptions = { showCollectionViewOptions = true },
                    focusRequester = collectionSearchFocusRequester,
                    onAdd = if (collectionMediaType == "album") onAddPhotosToAlbum else null,
                    onAiCreate = if (collectionMediaType == "album") onAiSyncAlbum else null,
                    aiCreateDescription = "Smart match album"
                )
                AnimatedVisibility(
                    visible = showCollectionFilterRow,
                    enter = expandVertically(tween(180)) + fadeIn(tween(140)),
                    exit = shrinkVertically(tween(180)) + fadeOut(tween(120))
                ) {
                    SearchFilterChipsRow(
                        filterState = collectionFilterState,
                        onFilterChange = { applyCollectionFilter(it) },
                        dynamicChips = emptyList(),
                        onToggleDynamicChip = {},
                        onRequestCustomDatePicker = { showCollectionDatePickerDialog = true },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }

        androidx.compose.animation.AnimatedVisibility(
            visible = showPinchColumnBadge,
            enter = androidx.compose.animation.fadeIn(),
            exit = androidx.compose.animation.fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = topContentPadding + 14.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.92f),
                tonalElevation = 4.dp
            ) {
                Text(
                    text = if (pinchGridColumns == 1) "1 column" else "$pinchGridColumns columns",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.inverseOnSurface,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                )
            }
        }
    }

    if (isCollectionMediaView && showCollectionViewOptions) {
        HomeViewOptionsBottomSheet(
            sortOrder = sortOrder,
            groupBy = groupBy,
            folderSortOrder = folderSortOrder,
            gridColumns = gridColumns,
            gridStyle = gridStyle,
            onSortOrderChange = onCollectionSortOrderChange,
            onGroupByChange = onCollectionGroupByChange,
            onFolderSortOrderChange = onCollectionFolderSortOrderChange,
            onGridColumnsChange = onCollectionGridColumnsChange,
            onGridStyleChange = onCollectionGridStyleChange,
            onDismiss = { showCollectionViewOptions = false },
            showListOption = true,
            listViewSelected = collectionListView,
            onListViewSelected = onCollectionListViewChange
        )
    }

    if (isCollectionMediaView && showCollectionDatePickerDialog) {
        val isDarkCollectionTheme = MaterialTheme.colorScheme.background.luminance() < 0.5f
        CustomDateRangeDialog(
            onDismiss = { showCollectionDatePickerDialog = false },
            onDateRangeSelected = { startMillis, endMillis ->
                collectionFilterState = collectionFilterState.copy(
                    timeRange = TimeRangeFilter.Custom(startMillis, endMillis)
                )
                showCollectionDatePickerDialog = false
            },
            isDark = isDarkCollectionTheme
        )
    }

    activePhotoStack?.let { sheetStack ->
        com.amresalehin.emre.gallery.collections.PhotoStackSheet(
            stack = sheetStack,
            onDismiss = {
                activePhotoStackId = null
                activePhotoStackAnchorUri = null
            },
            onOpenInViewer = { chosen, _ ->
                onOpen(chosen, expandedViewerMedia)
            },
            onSetTopPick = { stackId, mediaUri ->
                homeScope.launch {
                    homePrefsRepo.setPhotoStackTopPick(stackId, mediaUri)
                }
            },
            onKeepOnlyTopPick = { urisToBin ->
                if (urisToBin.isNotEmpty()) {
                    if (selectedUris.any { it in urisToBin }) {
                        onSelectionChange(selectedUris - urisToBin)
                    }
                    onMoveToBin(urisToBin)
                }
            },
            onUnstack = { stackId ->
                homeScope.launch {
                    homePrefsRepo.unstackPhotoStack(stackId)
                }
            }
        )
    }
}


