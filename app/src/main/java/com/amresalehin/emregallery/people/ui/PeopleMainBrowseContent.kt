package com.amresalehin.emregallery.people.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material.icons.outlined.Face
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalContext
import coil.Coil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.amresalehin.emregallery.core.catalog.MediaItem
import com.amresalehin.emregallery.people.data.PersonSummary
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import com.amresalehin.emregallery.core.media.ThumbnailUtils
import com.amresalehin.emregallery.gallery.albums.CollectionBackToTopButton
import com.amresalehin.emregallery.gallery.albums.CollectionSelectionTopBar
import com.amresalehin.emregallery.gallery.home.DayGroup
import com.amresalehin.emregallery.gallery.home.FastScrollSection
import com.amresalehin.emregallery.gallery.home.HomeFastGridScrollbar
import com.amresalehin.emregallery.gallery.home.HomeFastScrollbar
import com.amresalehin.emregallery.gallery.home.HomeGroupHeader
import com.amresalehin.emregallery.gallery.home.HomeSlideSelectionController
import com.amresalehin.emregallery.gallery.home.JustifiedMosaicRow
import com.amresalehin.emregallery.gallery.home.TrueMosaicRow
import com.amresalehin.emregallery.gallery.home.normalizeHomeGridStyle
import com.amresalehin.emregallery.gallery.home.rememberGalleryFlingBehavior
import com.amresalehin.emregallery.gallery.home.rememberSlideSelectionGestureModifier

@Composable
internal fun PeopleMainBrowseContent(
    isMainPhotoSearchActive: Boolean,
    isInitialLoading: Boolean = false,
    gridColumns: Int,
    gridStyle: String,
    mainSearchListState: LazyListState,
    activeMainPeopleSummaries: List<PersonSummary>,
    activeMainLocation: String?,
    activeMainDateRangeLabel: String?,
    mainSearchMedia: List<MediaItem>,
    mainSearchGroupedRows: List<Pair<DayGroup, List<List<MediaItem>>>>,
    mainSearchViewerOrderedMedia: List<MediaItem>,
    sortedMatchingPeople: List<PersonSummary>,
    searchQuery: String,
    peopleGridState: LazyGridState,
    peopleGroupByInitials: Boolean,
    peopleInitialGroups: List<Pair<String, List<PersonSummary>>>,
    peopleScrollbarSections: List<FastScrollSection>,
    peopleScrollbarPreviewSections: List<FastScrollSection>,
    coroutineScope: CoroutineScope,
    onOpenMedia: (MediaItem) -> Unit,
    onOpenPersonMedia: ((MediaItem, List<MediaItem>) -> Unit)?,
    onOpenIndexStatus: () -> Unit,
    onClearMainFilters: () -> Unit,
    onClearSearchQuery: () -> Unit,
    onSelectPerson: (String) -> Unit,
    selectedPersonIds: Set<String> = emptySet(),
    onLongClickPerson: (PersonSummary) -> Unit = {},
    bottomContentPadding: Dp = PEOPLE_FLOATING_BAR_CLEARANCE
) {
    val galleryFlingBehavior = rememberGalleryFlingBehavior()
    if (isMainPhotoSearchActive) {
        val mainDensity = LocalDensity.current
        val initialMainWidth = (LocalConfiguration.current.screenWidthDp.dp - 32.dp).coerceAtLeast(120.dp)
        var mainContainerWidth by remember(initialMainWidth) { mutableStateOf(initialMainWidth) }
        val mainNormStyle = normalizeHomeGridStyle(gridStyle)
        val isMainTrueMosaic = mainNormStyle == "mosaic"
        val currentOnOpenPersonMedia by rememberUpdatedState(onOpenPersonMedia)
        val currentOnOpenMedia by rememberUpdatedState(onOpenMedia)
        val currentMainViewerOrderedMedia by rememberUpdatedState(mainSearchViewerOrderedMedia)
        val stableMainOpenHandler = remember {
            { clicked: MediaItem ->
                val openWithList = currentOnOpenPersonMedia
                if (openWithList != null) {
                    openWithList(clicked, currentMainViewerOrderedMedia)
                } else {
                    currentOnOpenMedia(clicked)
                }
            }
        }
        var selectedMainSearchUris by remember { mutableStateOf<Set<String>>(emptySet()) }
        val mainSearchSlideController = remember { HomeSlideSelectionController() }
        val allMainSearchUris = remember(mainSearchMedia) { mainSearchMedia.mapTo(HashSet()) { it.uri } }
        val allMainSearchSelected = allMainSearchUris.isNotEmpty() && allMainSearchUris.all { it in selectedMainSearchUris }

        LaunchedEffect(allMainSearchUris) {
            if (selectedMainSearchUris.isNotEmpty()) {
                val pruned = selectedMainSearchUris.intersect(allMainSearchUris)
                if (pruned != selectedMainSearchUris) selectedMainSearchUris = pruned
            }
        }

        SideEffect {
            mainSearchSlideController.updateSelection(
                selectedUris = selectedMainSearchUris,
                onSelectionChange = { selectedMainSearchUris = it },
                onTap = { clicked ->
                    if (selectedMainSearchUris.isNotEmpty()) {
                        selectedMainSearchUris = if (clicked.uri in selectedMainSearchUris) {
                            selectedMainSearchUris - clicked.uri
                        } else {
                            selectedMainSearchUris + clicked.uri
                        }
                    } else {
                        stableMainOpenHandler(clicked)
                    }
                },
                orderedMedia = mainSearchViewerOrderedMedia
            )
        }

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
                flingBehavior = galleryFlingBehavior,
                modifier = Modifier
                    .fillMaxSize()
                    .then(rememberSlideSelectionGestureModifier(mainSearchSlideController, mainSearchListState)),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 8.dp,
                    bottom = bottomContentPadding
                ),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                if (selectedMainSearchUris.isNotEmpty()) {
                    item(key = "people_search_selection_bar") {
                        CollectionSelectionTopBar(
                            selectedCount = selectedMainSearchUris.size,
                            allSelected = allMainSearchSelected,
                            onClose = { selectedMainSearchUris = emptySet() },
                            onToggleSelectAll = {
                                selectedMainSearchUris = if (allMainSearchSelected) emptySet() else allMainSearchUris
                            }
                        )
                    }
                }
                item(key = "people_search_results_header") {
                    PeopleSearchResultsHeader(
                        people = activeMainPeopleSummaries,
                        locationLabel = activeMainLocation,
                        dateRangeLabel = activeMainDateRangeLabel,
                        resultCount = mainSearchMedia.size,
                        onClear = onClearMainFilters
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
                                modifier = Modifier.size(36.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "No photos",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                            TextButton(onClick = onClearMainFilters) {
                                Text("Clear filters")
                            }
                        }
                    }
                } else {
                    mainSearchGroupedRows.forEach { (group, rowChunks) ->
                        if (group.dayLabel.isNotBlank()) {
                            item(key = "main_search_header_${group.dayKey}", contentType = "header") {
                                val allGroupSelected = remember(group.items, selectedMainSearchUris) {
                                    group.items.isNotEmpty() && group.items.all { it.uri in selectedMainSearchUris }
                                }
                                HomeGroupHeader(
                                    group = group,
                                    isExpanded = true,
                                    onToggleExpand = {},
                                    allSelected = allGroupSelected,
                                    onToggleSelectGroup = {
                                        val groupUris = group.items.mapTo(HashSet()) { it.uri }
                                        selectedMainSearchUris = if (allGroupSelected) {
                                            selectedMainSearchUris - groupUris
                                        } else {
                                            selectedMainSearchUris + groupUris
                                        }
                                    }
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
                            if (isMainTrueMosaic) {
                                TrueMosaicRow(
                                    items = rowChunks[rowIndex],
                                    containerWidth = mainContainerWidth,
                                    columns = gridColumns.coerceIn(1, 6),
                                    blockIndex = rowIndex,
                                    isLastRowInGroup = (rowIndex == rowChunks.lastIndex),
                                    selectedUris = selectedMainSearchUris,
                                    dragSelectionController = mainSearchSlideController,
                                    onToggleSelection = { clicked ->
                                        selectedMainSearchUris = if (clicked.uri in selectedMainSearchUris) {
                                            selectedMainSearchUris - clicked.uri
                                        } else {
                                            selectedMainSearchUris + clicked.uri
                                        }
                                    },
                                    onOpen = stableMainOpenHandler
                                )
                            } else {
                                JustifiedMosaicRow(
                                    items = rowChunks[rowIndex],
                                    containerWidth = mainContainerWidth,
                                    rowIndex = rowIndex,
                                    isSquare = (mainNormStyle == "square"),
                                    selectedUris = selectedMainSearchUris,
                                    dragSelectionController = mainSearchSlideController,
                                    onToggleSelection = { clicked ->
                                        selectedMainSearchUris = if (clicked.uri in selectedMainSearchUris) {
                                            selectedMainSearchUris - clicked.uri
                                        } else {
                                            selectedMainSearchUris + clicked.uri
                                        }
                                    },
                                    onOpen = stableMainOpenHandler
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
                bottomContentPadding = bottomContentPadding,
                thumbColor = MaterialTheme.colorScheme.primary
            )
            CollectionBackToTopButton(
                visible = showMainSearchBackToTop,
                onClick = { coroutineScope.launch { mainSearchListState.animateScrollToItem(0) } },
                bottomPadding = bottomContentPadding
            )
        }
    } else if (sortedMatchingPeople.isEmpty() && isInitialLoading) {
        Box(modifier = Modifier.fillMaxSize())
    } else if (sortedMatchingPeople.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 28.dp)
                .padding(bottom = bottomContentPadding),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    Icons.Outlined.Face,
                    contentDescription = null,
                    modifier = Modifier.size(36.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = if (searchQuery.isBlank()) "No people yet" else "No matching people",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                if (searchQuery.isBlank()) {
                    Button(
                        shape = CircleShape,
                        onClick = onOpenIndexStatus
                    ) {
                        Text("Index Status")
                    }
                } else {
                    TextButton(onClick = onClearSearchQuery) {
                        Text("Clear search")
                    }
                }
            }
        }
    } else {
        val context = LocalContext.current
        val orderedPeopleForPrefetch = remember(
            peopleGroupByInitials,
            peopleInitialGroups,
            sortedMatchingPeople
        ) {
            if (peopleGroupByInitials) {
                peopleInitialGroups.flatMap { it.second }
            } else {
                sortedMatchingPeople
            }
        }
        // Rolling avatar RAM-prefetch ahead of the People grid viewport so circular face
        // avatars paint immediately on scroll instead of decoding only after entering view.
        LaunchedEffect(peopleGridState, orderedPeopleForPrefetch, context) {
            if (orderedPeopleForPrefetch.isEmpty()) return@LaunchedEffect
            val appContext = context.applicationContext
            val imageLoader = Coil.imageLoader(appContext)
            var lastPrefetchedRange = IntRange.EMPTY
            snapshotFlow {
                val visible = peopleGridState.layoutInfo.visibleItemsInfo
                if (visible.isEmpty()) -1 to -1
                else visible.first().index to visible.last().index
            }.distinctUntilChanged().conflate().collect { (firstVis, lastVis) ->
                if (firstVis < 0 || lastVis < 0) return@collect
                val startIdx = (lastVis + 1).coerceIn(0, orderedPeopleForPrefetch.size)
                val endIdx = (lastVis + 24).coerceIn(0, orderedPeopleForPrefetch.size)
                val targetRange = startIdx until endIdx
                if (targetRange.isEmpty() || targetRange == lastPrefetchedRange) return@collect
                lastPrefetchedRange = targetRange
                val candidates = orderedPeopleForPrefetch.subList(startIdx, endIdx).filter { person ->
                    val uri = (person.portraitUri ?: person.sampleUri)?.takeIf { it.isNotBlank() }
                        ?: return@filter false
                    !ThumbnailUtils.isFaceThumbnailInMemoryCache(
                        context = appContext,
                        mediaUri = uri,
                        faceIndex = person.portraitFaceIndex ?: 0,
                        engineId = person.engineId
                    )
                }
                if (candidates.isNotEmpty()) {
                    candidates.chunked(4).forEach { batch ->
                        coroutineScope {
                            batch.map { person ->
                                val uri = (person.portraitUri ?: person.sampleUri)!!
                                async(Dispatchers.IO) {
                                    imageLoader.execute(
                                        ThumbnailUtils.buildFaceThumbnailRequest(
                                            context = appContext,
                                            mediaUri = uri,
                                            faceIndex = person.portraitFaceIndex ?: 0,
                                            engineId = person.engineId,
                                            bounds = person.portraitBounds
                                        )
                                    )
                                }
                            }.awaitAll()
                        }
                    }
                }
            }
        }
        Box(Modifier.fillMaxSize()) {
            LazyVerticalGrid(
                state = peopleGridState,
                flingBehavior = galleryFlingBehavior,
                columns = GridCells.Fixed(3),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 12.dp,
                    bottom = bottomContentPadding
                ),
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
                        val isSelectionMode = selectedPersonIds.isNotEmpty()
                        gridItems(
                            items = people,
                            key = { it.id },
                            contentType = { "people_grid_item" }
                        ) { person ->
                            PeopleGridItem(
                                person = person,
                                selected = person.id in selectedPersonIds,
                                selectionMode = isSelectionMode,
                                onLongClick = { onLongClickPerson(person) },
                                onClick = { onSelectPerson(person.id) }
                            )
                        }
                    }
                } else {
                    val isSelectionMode = selectedPersonIds.isNotEmpty()
                    gridItems(
                        items = sortedMatchingPeople,
                        key = { it.id },
                        contentType = { "people_grid_item" }
                    ) { person ->
                        PeopleGridItem(
                            person = person,
                            selected = person.id in selectedPersonIds,
                            selectionMode = isSelectionMode,
                            onLongClick = { onLongClickPerson(person) },
                            onClick = { onSelectPerson(person.id) }
                        )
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
                onClick = { coroutineScope.launch { peopleGridState.animateScrollToItem(0) } },
                bottomPadding = bottomContentPadding
            )
        }
    }
}
