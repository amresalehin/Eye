package com.amresalehin.emregallery.ui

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
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.face.PersonSummary
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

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
    bottomContentPadding: Dp = PEOPLE_FLOATING_BAR_CLEARANCE
) {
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
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 8.dp,
                    bottom = bottomContentPadding
                ),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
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
                    Icons.Default.Face,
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
        Box(Modifier.fillMaxSize()) {
            LazyVerticalGrid(
                state = peopleGridState,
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
                        gridItems(
                            items = people,
                            key = { it.id },
                            contentType = { "people_grid_item" }
                        ) { person ->
                            PeopleGridItem(person = person) {
                                onSelectPerson(person.id)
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
                            onSelectPerson(person.id)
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
                onClick = { coroutineScope.launch { peopleGridState.animateScrollToItem(0) } },
                bottomPadding = bottomContentPadding
            )
        }
    }
}
