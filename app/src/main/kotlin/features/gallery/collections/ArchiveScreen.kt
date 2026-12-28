package com.amresalehin.emregallery.gallery.collections

import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items as staggeredItems
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Unarchive
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.amresalehin.emregallery.search.FuzzySearchMatcher
import com.amresalehin.emregallery.core.media.MediaClassifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import com.amresalehin.emregallery.core.catalog.MediaItem
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.amresalehin.emregallery.core.media.ThumbnailBoundsTracker
import com.amresalehin.emregallery.core.media.ThumbnailUtils
import com.amresalehin.emregallery.core.media.destinationTopBarEntrance
import com.amresalehin.emregallery.core.media.trackThumbnailBounds
import com.amresalehin.emregallery.gallery.albums.CollectionBackToTopButton
import com.amresalehin.emregallery.gallery.home.HomeFastGridScrollbar
import com.amresalehin.emregallery.gallery.home.HomeFastStaggeredGridScrollbar
import com.amresalehin.emregallery.gallery.home.HomeSlideSelectionController
import com.amresalehin.emregallery.gallery.home.ObserveScrollBusy
import com.amresalehin.emregallery.gallery.home.PrefetchUpcomingMediaThumbnails
import com.amresalehin.emregallery.gallery.home.SectionSelectAllHeader
import com.amresalehin.emregallery.gallery.home.buildGroupedFastScrollSections
import com.amresalehin.emregallery.gallery.home.buildGroupedGridSortPreviewSections
import com.amresalehin.emregallery.gallery.home.normalizeHomeGridStyle
import com.amresalehin.emregallery.gallery.home.rememberGalleryFlingBehavior
import com.amresalehin.emregallery.gallery.home.rememberSlideSelectionGestureModifier
import com.amresalehin.emregallery.gallery.home.rememberSlideSelectionTargetModifier
import com.amresalehin.emregallery.gallery.home.trueMediaAspectRatio
import com.amresalehin.emregallery.navigation.LocalViewerCoordinatedProgress
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import com.amresalehin.emregallery.gallery.home.FastScrollSection
import com.amresalehin.emregallery.gallery.home.HomeFastScrollbar
import com.amresalehin.emregallery.gallery.home.JustifiedMosaicRow
import com.amresalehin.emregallery.gallery.home.TrueMosaicRow
import com.amresalehin.emregallery.gallery.home.packTrueMosaicRows
import com.amresalehin.emregallery.gallery.locked.*

/**
 * Filters archived media by filename, path, URI, MIME type, and media kind.
 * An empty query preserves the original item order.
 */
fun filterArchiveItems(items: List<MediaItem>, query: String): List<MediaItem> {
    val normalizedQuery = query.trim()
    if (normalizedQuery.isEmpty()) return items

    return items.filter { item ->
        val isGif = !item.isVideo && MediaClassifier.isGif(item)
        FuzzySearchMatcher.matchesAny(
            normalizedQuery,
            item.name,
            item.relativePath,
            item.uri,
            item.mimeType.orEmpty(),
            if (item.isVideo) "video" else "image",
            if (isGif) "gif" else if (!item.isVideo) "photo" else null
        )
    }
}

private fun archiveItemTimestamp(item: MediaItem): Long =
    item.dateTakenMillis.takeIf { it > 0L } ?: item.dateAddedSeconds * 1_000L

fun sortArchiveItems(items: List<MediaItem>, sortOrder: String): List<MediaItem> = when (sortOrder) {
    "date_taken_asc" -> items.sortedWith(compareBy<MediaItem> { archiveItemTimestamp(it) }.thenBy { it.id })
    "date_added_asc" -> items.sortedWith(compareBy<MediaItem> { it.dateAddedSeconds }.thenBy { it.id })
    "date_added_desc" -> items.sortedWith(compareByDescending<MediaItem> { it.dateAddedSeconds }.thenBy { it.id })
    "name_asc" -> items.sortedWith(compareBy<MediaItem> { it.name.lowercase(Locale.ROOT) }.thenBy { it.id })
    "name_desc" -> items.sortedWith(compareByDescending<MediaItem> { it.name.lowercase(Locale.ROOT) }.thenBy { it.id })
    "size_asc" -> items.sortedWith(compareBy<MediaItem> { it.sizeBytes }.thenBy { it.id })
    "size_desc" -> items.sortedWith(compareByDescending<MediaItem> { it.sizeBytes }.thenBy { it.id })
    "random" -> com.amresalehin.emregallery.core.catalog.RandomSortOrder.sortMedia(items)
    else -> items.sortedWith(compareByDescending<MediaItem> { archiveItemTimestamp(it) }.thenBy { it.id })
}

internal data class ArchiveItemSection(
    val key: String,
    val title: String?,
    val items: List<MediaItem>,
    val latestTimestampMillis: Long
)

internal fun groupArchiveItems(items: List<MediaItem>, groupBy: String): List<ArchiveItemSection> {
    if (items.isEmpty()) return emptyList()
    if (groupBy == "none") {
        return listOf(ArchiveItemSection("all", null, items, items.maxOfOrNull(::archiveItemTimestamp) ?: 0L))
    }
    val grouped = items.groupBy { item ->
        when (groupBy) {
            "day" -> formatArchiveTimestamp(archiveItemTimestamp(item), "yyyy-MM-dd")
            "month" -> formatArchiveTimestamp(archiveItemTimestamp(item), "yyyy-MM")
            "year" -> formatArchiveTimestamp(archiveItemTimestamp(item), "yyyy")
            "folder" -> item.relativePath.trim().trim('/').ifBlank { "Internal storage" }
            "initial" -> item.name.firstOrNull()?.uppercaseChar()?.toString() ?: "#"
            else -> "all"
        }
    }
    val sections = grouped.map { (key, sectionItems) ->
        val latest = sectionItems.maxOfOrNull(::archiveItemTimestamp) ?: 0L
        val title = when (groupBy) {
            "day" -> if (latest > 0L) formatArchiveTimestamp(latest, "EEE, d MMM yyyy") else "Unknown date"
            "month" -> if (latest > 0L) formatArchiveTimestamp(latest, "MMMM yyyy") else "Unknown date"
            "year" -> key
            "folder" -> key.substringAfterLast('/').ifBlank { "Internal storage" }
            "initial" -> key
            else -> null
        }
        ArchiveItemSection(key, title, sectionItems, latest)
    }
    return if (groupBy in setOf("day", "month", "year")) {
        sections.sortedWith(compareByDescending<ArchiveItemSection> { it.latestTimestampMillis }.thenBy { it.key })
    } else {
        sections.sortedBy { it.key.lowercase(Locale.ROOT) }
    }
}

private fun formatArchiveTimestamp(timestampMillis: Long, pattern: String): String {
    if (timestampMillis <= 0L) return "Unknown date"
    return SimpleDateFormat(pattern, Locale.getDefault()).format(Date(timestampMillis))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArchiveScreen(
    items: List<MediaItem>,
    isRefreshing: Boolean = false,
    onRefresh: (() -> Unit)? = null,
    onBack: () -> Unit,
    onOpen: (MediaItem) -> Unit,
    onUnarchive: (MediaItem) -> Unit,
    sortOrder: String = "date_taken_desc",
    groupBy: String = "none",
    gridColumns: Int = 2,
    gridStyle: String = "square",
    listViewSelected: Boolean = false,
    onOpenViewOptions: () -> Unit = {}
) {
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    var searchQuery by remember { mutableStateOf("") }
    var isSearchFocused by remember { mutableStateOf(false) }
    var selectedUris by remember { mutableStateOf<Set<String>>(emptySet()) }
    val selectionMode = selectedUris.isNotEmpty()
    val sortedItems = remember(items, sortOrder) { sortArchiveItems(items, sortOrder) }
    val visibleItems by produceState(
        initialValue = if (searchQuery.isBlank()) sortedItems else filterArchiveItems(sortedItems.take(150), searchQuery),
        sortedItems,
        searchQuery
    ) {
        if (searchQuery.isBlank()) {
            value = sortedItems
        } else {
            if (sortedItems.size > 150) {
                delay(40L)
            }
            value = withContext(Dispatchers.Default) {
                filterArchiveItems(sortedItems, searchQuery)
            }
        }
    }
    val sections = remember(visibleItems, groupBy) { groupArchiveItems(visibleItems, groupBy) }
    val scrollbarSections = remember(sections) {
        buildGroupedFastScrollSections(sections.map { section -> section.title to section.items.size })
    }
    val scrollbarPreviewSections = remember(sections, sortOrder) {
        buildGroupedGridSortPreviewSections(
            groups = sections.map { section -> section.title to section.items },
            sortOrder = sortOrder
        )
    }
    val visibleUris = remember(visibleItems) { visibleItems.map { it.uri }.toSet() }
    val allVisibleItemsSelected = visibleUris.isNotEmpty() && visibleUris.all { it in selectedUris }
    val gridState = rememberLazyGridState()
    val rowListState = rememberLazyListState()
    ObserveScrollBusy("archive_scroll") {
        gridState.isScrollInProgress || rowListState.isScrollInProgress
    }
    PrefetchUpcomingMediaThumbnails(
        media = visibleItems,
        visibleLastIndexProvider = {
            val gridLast = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
            val staggeredLast = (rowListState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1) * gridColumns.coerceIn(1, 6)
            maxOf(gridLast, staggeredLast)
        }
    )
    val slideSelectionController = remember { HomeSlideSelectionController() }

    SideEffect {
        slideSelectionController.updateSelection(
            selectedUris = selectedUris,
            onSelectionChange = { selectedUris = it },
            onTap = { item ->
                if (selectedUris.isNotEmpty()) {
                    selectedUris = if (item.uri in selectedUris) {
                        selectedUris - item.uri
                    } else {
                        selectedUris + item.uri
                    }
                } else {
                    onOpen(item)
                }
            },
            orderedMedia = visibleItems
        )
    }

    fun handleBack() {
        if (selectionMode) {
            selectedUris = emptySet()
        } else if (isSearchFocused || searchQuery.isNotEmpty()) {
            searchQuery = ""
            isSearchFocused = false
            focusManager.clearFocus()
            keyboardController?.hide()
        } else {
            onBack()
        }
    }

    BackHandler(enabled = selectionMode || isSearchFocused || searchQuery.isNotEmpty()) {
        handleBack()
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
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
                    .testTag("archive_search_bar")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = ::handleBack,
                        modifier = Modifier
                            .size(40.dp)
                            .testTag("archive_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = if (selectionMode) "Exit selection" else "Back to Albums",
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .padding(vertical = 4.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        if (searchQuery.isEmpty()) {
                            Text(
                                text = "Search archive",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        BasicTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(
                                onSearch = {
                                    keyboardController?.hide()
                                    focusManager.clearFocus()
                                }
                            ),
                            textStyle = MaterialTheme.typography.bodyMedium.copy(
                                color = MaterialTheme.colorScheme.onSurface
                            ),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            modifier = Modifier
                                .fillMaxWidth()
                                .onFocusChanged { focusState ->
                                    isSearchFocused = focusState.isFocused
                                }
                                .testTag("archive_search_input")
                        )
                    }

                    if (searchQuery.isNotEmpty()) {
                        IconButton(
                            onClick = { searchQuery = "" },
                            modifier = Modifier
                                .size(32.dp)
                                .testTag("archive_search_clear_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = "Clear search",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                    }

                    IconButton(
                        onClick = onOpenViewOptions,
                        modifier = Modifier.size(36.dp).testTag("archive_view_options_button")
                    ) {
                        Icon(
                            Icons.Outlined.MoreVert,
                            contentDescription = "Sort, group and view options",
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = selectionMode,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = { selectedUris = emptySet() },
                        modifier = Modifier.testTag("archive_selection_close")
                    ) {
                        Icon(Icons.Outlined.Close, contentDescription = "Exit selection")
                    }
                    Text(
                        "${selectedUris.size} selected",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                    TextButton(
                        onClick = {
                            selectedUris = if (allVisibleItemsSelected) {
                                selectedUris - visibleUris
                            } else {
                                selectedUris + visibleUris
                            }
                        },
                        enabled = visibleUris.isNotEmpty(),
                        modifier = Modifier.testTag("archive_select_all")
                    ) {
                        Text(if (allVisibleItemsSelected) "Deselect all" else "Select all")
                    }
                    FilledTonalButton(
                        onClick = {
                            val targets = visibleItems.filter { it.uri in selectedUris }
                            selectedUris = emptySet()
                            targets.forEach(onUnarchive)
                        },
                        enabled = selectedUris.isNotEmpty(),
                        modifier = Modifier.testTag("archive_unarchive_selected"),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Icon(Icons.Outlined.Unarchive, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Unarchive")
                    }
                }
            }
        }

        val hapticFeedback = LocalHapticFeedback.current
        val pullRefreshState = rememberPullToRefreshState()

        PullToRefreshBox(
            isRefreshing = isRefreshing,
            onRefresh = {
                hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                onRefresh?.invoke()
            },
            modifier = Modifier.fillMaxSize().weight(1f),
            state = pullRefreshState,
            indicator = {
                PullToRefreshDefaults.Indicator(
                    state = pullRefreshState,
                    isRefreshing = isRefreshing,
                    modifier = Modifier.align(Alignment.TopCenter)
                )
            }
        ) {
            when {
                items.isEmpty() -> {
                    Box(
                        Modifier.fillMaxSize().padding(28.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(
                                Icons.Outlined.Archive,
                                contentDescription = null,
                                modifier = Modifier.size(76.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                            )
                            Spacer(Modifier.height(16.dp))
                            Text(
                                "Archive is empty",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "Archived photos and videos remain in your library but are kept out of the main gallery.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }

                visibleItems.isEmpty() -> {
                    Box(
                        modifier = Modifier.fillMaxSize().padding(28.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                "No matching items",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "Try a different name, file type, or path.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }

                else -> {
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val normalizedStyle = normalizeHomeGridStyle(gridStyle)
                    val useHomeRows = !listViewSelected && (normalizedStyle == "mosaic" || normalizedStyle == "masonry")
                    if (useHomeRows) {
                        val cols = gridColumns.coerceIn(1, 6)
                        val isTrueMosaic = normalizedStyle == "mosaic"
                        val containerWidth = (maxWidth - 24.dp).coerceAtLeast(1.dp)
                        val (sectionRows, rowFastScrollSections) = remember(sections, cols, isTrueMosaic) {
                            val built = ArrayList<Pair<Int, List<List<MediaItem>>>>(sections.size)
                            val fast = ArrayList<FastScrollSection>()
                            var idx = 0
                            sections.forEachIndexed { sIdx, section ->
                                val rows = if (isTrueMosaic) packTrueMosaicRows(section.items, cols) else section.items.chunked(cols)
                                section.title?.let { title ->
                                    fast.add(FastScrollSection(label = title, itemIndex = idx))
                                    idx += 1
                                }
                                idx += rows.size
                                built.add(sIdx to rows)
                            }
                            built to fast
                        }
                        LazyColumn(
                            flingBehavior = rememberGalleryFlingBehavior(),
                            state = rowListState,
                            modifier = Modifier
                                .fillMaxSize()
                                .then(rememberSlideSelectionGestureModifier(slideSelectionController, rowListState))
                                .testTag("archive_items_grid"),
                            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 14.dp, bottom = 28.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            sectionRows.forEach { (sectionIndex, rows) ->
                                val section = sections[sectionIndex]
                                section.title?.let { title ->
                                    item(key = "archive_section_${section.key}_$sectionIndex") {
                                        val allSectionSelected = section.items.isNotEmpty() && section.items.all { it.uri in selectedUris }
                                        SectionSelectAllHeader(
                                            title = title,
                                            itemCount = section.items.size,
                                            allSelected = allSectionSelected,
                                            onToggleSelectGroup = {
                                                val sectionUris = section.items.mapTo(HashSet()) { it.uri }
                                                selectedUris = if (allSectionSelected) {
                                                    selectedUris - sectionUris
                                                } else {
                                                    selectedUris + sectionUris
                                                }
                                            },
                                            modifier = Modifier
                                                .padding(top = 6.dp, bottom = 2.dp)
                                                .testTag("archive_group_header_$sectionIndex")
                                        )
                                    }
                                }
                                items(
                                    count = rows.size,
                                    key = { rIdx -> "archive_row_${sectionIndex}_${rows[rIdx].first().uri}" },
                                    contentType = { rIdx ->
                                        val rowSize = rows[rIdx].size
                                        if (isTrueMosaic) "archive_mosaic_quilt_$rowSize" else "archive_masonry_row_$rowSize"
                                    }
                                ) { rowIndex ->
                                    val rowItems = rows[rowIndex]
                                    if (isTrueMosaic) {
                                        TrueMosaicRow(
                                            items = rowItems,
                                            containerWidth = containerWidth,
                                            columns = cols,
                                            blockIndex = rowIndex,
                                            isLastRowInGroup = (rowIndex == rows.lastIndex),
                                            selectedUris = selectedUris,
                                            dragSelectionController = slideSelectionController,
                                            onLongPress = { item -> selectedUris = selectedUris + item.uri },
                                            onToggleSelection = { item ->
                                                selectedUris = if (item.uri in selectedUris) selectedUris - item.uri else selectedUris + item.uri
                                            },
                                            onOpen = { item -> onOpen(item) }
                                        )
                                    } else {
                                        JustifiedMosaicRow(
                                            items = rowItems,
                                            containerWidth = containerWidth,
                                            rowIndex = rowIndex,
                                            isSquare = false,
                                            selectedUris = selectedUris,
                                            dragSelectionController = slideSelectionController,
                                            onLongPress = { item -> selectedUris = selectedUris + item.uri },
                                            onToggleSelection = { item ->
                                                selectedUris = if (item.uri in selectedUris) selectedUris - item.uri else selectedUris + item.uri
                                            },
                                            onOpen = { item -> onOpen(item) }
                                        )
                                    }
                                }
                            }
                        }
                        HomeFastScrollbar(
                            listState = rowListState,
                            topContentPadding = 14.dp,
                            bottomContentPadding = 28.dp,
                            thumbColor = MaterialTheme.colorScheme.primary,
                            sections = rowFastScrollSections
                        )
                    } else {
                        LazyVerticalGrid(
                        flingBehavior = rememberGalleryFlingBehavior(),
                        state = gridState,
                        columns = GridCells.Fixed(if (listViewSelected) 1 else gridColumns.coerceIn(1, 6)),
                        modifier = Modifier
                            .fillMaxSize()
                            .then(rememberSlideSelectionGestureModifier(slideSelectionController, gridState))
                            .testTag("archive_items_grid"),
                        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 14.dp, bottom = 28.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        sections.forEachIndexed { sectionIndex, section ->
                            section.title?.let { title ->
                                item(
                                    key = "archive_section_${section.key}_$sectionIndex",
                                    span = { GridItemSpan(maxLineSpan) }
                                ) {
                                    val allSectionSelected = section.items.isNotEmpty() && section.items.all { it.uri in selectedUris }
                                    SectionSelectAllHeader(
                                        title = title,
                                        itemCount = section.items.size,
                                        allSelected = allSectionSelected,
                                        onToggleSelectGroup = {
                                            val sectionUris = section.items.mapTo(HashSet()) { it.uri }
                                            selectedUris = if (allSectionSelected) {
                                                selectedUris - sectionUris
                                            } else {
                                                selectedUris + sectionUris
                                            }
                                        },
                                        modifier = Modifier
                                            .padding(top = 6.dp, bottom = 2.dp)
                                            .testTag("archive_group_header_$sectionIndex")
                                    )
                                }
                            }
                            gridItems(section.items, key = { it.uri }) { item ->
                                val isSelected = item.uri in selectedUris
                                ArchiveMediaCard(
                                    item = item,
                                    isSelected = isSelected,
                                    selectionMode = selectionMode,
                                    dragSelectionController = slideSelectionController,
                                    gridStyle = gridStyle,
                                    listViewSelected = listViewSelected,
                                    onOpen = {
                                        if (selectionMode) {
                                            selectedUris = if (isSelected) selectedUris - item.uri else selectedUris + item.uri
                                        } else {
                                            onOpen(item)
                                        }
                                    },
                                    onUnarchive = { onUnarchive(item) }
                                )
                            }
                        }
                    }
                        HomeFastGridScrollbar(
                            gridState = gridState,
                            thumbColor = MaterialTheme.colorScheme.primary,
                            sections = scrollbarSections,
                            previewSections = scrollbarPreviewSections
                        )
                    }
                    val scrollScope = rememberCoroutineScope()
                    val showBackToTop by remember(useHomeRows, gridState, rowListState) {
                        derivedStateOf {
                            if (useHomeRows) {
                                rowListState.firstVisibleItemIndex > 4 ||
                                    rowListState.firstVisibleItemScrollOffset > 1200
                            } else {
                                gridState.firstVisibleItemIndex > 4 ||
                                    gridState.firstVisibleItemScrollOffset > 1200
                            }
                        }
                    }
                    CollectionBackToTopButton(
                        visible = showBackToTop,
                        onClick = {
                            scrollScope.launch {
                                if (useHomeRows) rowListState.scrollToItem(0)
                                else gridState.scrollToItem(0)
                            }
                        }
                    )
                    }
                }
            }
        }
    }
}

@Composable
private fun ArchiveMediaCard(
    item: MediaItem,
    isSelected: Boolean,
    selectionMode: Boolean,
    dragSelectionController: HomeSlideSelectionController?,
    gridStyle: String,
    listViewSelected: Boolean,
    onOpen: () -> Unit,
    onUnarchive: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            if (isSelected) 2.dp else 1.dp,
            if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        if (listViewSelected) {
            Row(
                modifier = Modifier.padding(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ArchiveMediaThumbnail(
                    item = item,
                    isSelected = isSelected,
                    selectionMode = selectionMode,
                    dragSelectionController = dragSelectionController,
                    onOpen = onOpen,
                    modifier = Modifier.size(76.dp)
                )
                Spacer(Modifier.width(10.dp))
                ArchiveMediaDetails(
                    item = item,
                    onUnarchive = onUnarchive,
                    modifier = Modifier.weight(1f)
                )
            }
        } else {
            Column {
                val normalizedStyle = normalizeHomeGridStyle(gridStyle)
                val aspectRatio = when {
                    normalizedStyle == "mosaic" -> trueMediaAspectRatio(item)
                    normalizedStyle == "masonry" && item.width > 0 && item.height > 0 ->
                        (item.width.toFloat() / item.height.toFloat()).coerceIn(0.65f, 1.5f)
                    else -> 1f
                }
                ArchiveMediaThumbnail(
                    item = item,
                    isSelected = isSelected,
                    selectionMode = selectionMode,
                    dragSelectionController = dragSelectionController,
                    onOpen = onOpen,
                    modifier = Modifier.fillMaxWidth().aspectRatio(aspectRatio)
                )
                ArchiveMediaDetails(
                    item = item,
                    onUnarchive = onUnarchive,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp)
                )
            }
        }
    }
}

@Composable
private fun ArchiveMediaThumbnail(
    item: MediaItem,
    isSelected: Boolean,
    selectionMode: Boolean,
    dragSelectionController: HomeSlideSelectionController?,
    onOpen: () -> Unit,
    modifier: Modifier
) {
    val context = LocalContext.current
    Box(
        modifier = modifier
            .trackThumbnailBounds(item.uri)
            .then(rememberSlideSelectionTargetModifier(item, dragSelectionController))
            .clip(RoundedCornerShape(12.dp))
            .then(
                if (dragSelectionController == null) {
                    Modifier.clickable(onClick = onOpen)
                } else {
                    Modifier.semantics { onClick { onOpen(); true } }
                }
            )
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
            modifier = Modifier.fillMaxSize().graphicsLayer {
                alpha = if (ThumbnailBoundsTracker.activeViewerUri == item.uri) 0f else 1f
            },
            contentScale = ContentScale.Crop
        )
        if (item.isVideo) {
            Icon(
                Icons.Default.PlayCircle,
                contentDescription = "Video",
                modifier = Modifier.align(Alignment.Center).size(36.dp).graphicsLayer {
                    alpha = if (ThumbnailBoundsTracker.activeViewerUri == item.uri) 0f else 1f
                },
                tint = Color.White
            )
        }
        Surface(
            modifier = Modifier.align(Alignment.TopEnd).padding(8.dp),
            shape = CircleShape,
            color = Color.Black.copy(alpha = 0.55f)
        ) {
            Icon(
                Icons.Outlined.Archive,
                contentDescription = "Archived",
                modifier = Modifier.padding(6.dp).size(16.dp),
                tint = Color.White
            )
        }
        if (selectionMode) {
            Surface(
                modifier = Modifier.align(Alignment.TopStart).padding(8.dp),
                shape = CircleShape,
                color = if (isSelected) MaterialTheme.colorScheme.primary else Color.Black.copy(alpha = 0.45f)
            ) {
                Icon(
                    imageVector = if (isSelected) Icons.Outlined.CheckCircle else Icons.Default.RadioButtonUnchecked,
                    contentDescription = if (isSelected) "Selected" else "Not selected",
                    modifier = Modifier.padding(4.dp).size(18.dp),
                    tint = Color.White
                )
            }
        }
    }
}

@Composable
private fun ArchiveMediaDetails(
    item: MediaItem,
    onUnarchive: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier) {
        Text(
            item.name,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
        )
        Text(
            item.relativePath.trimEnd('/').ifBlank { "Internal storage" },
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
        )
        Spacer(Modifier.height(8.dp))
        FilledTonalButton(
            onClick = onUnarchive,
            modifier = Modifier.fillMaxWidth().height(36.dp),
            contentPadding = PaddingValues(horizontal = 8.dp)
        ) {
            Icon(Icons.Outlined.Unarchive, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("Unarchive", style = MaterialTheme.typography.labelMedium, maxLines = 1)
        }
    }
}
