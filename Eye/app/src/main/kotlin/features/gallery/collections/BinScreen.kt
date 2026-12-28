package com.amresalehin.emregallery.gallery.collections

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.onClick
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteForever
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.runtime.*
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import coil.size.Size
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
 * Filters Bin contents by filename, path, URI, MIME type, and media kind.
 * An empty query preserves the original item order.
 */
fun filterBinItems(items: List<MediaItem>, query: String): List<MediaItem> {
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

internal data class BinItemSection(
    val key: String,
    val title: String?,
    val items: List<MediaItem>,
    val latestTimestampMillis: Long
)

private fun binItemTimestamp(item: MediaItem): Long =
    item.dateTakenMillis.takeIf { it > 0L } ?: item.dateAddedSeconds * 1_000L

fun sortBinItems(items: List<MediaItem>, sortOrder: String): List<MediaItem> = when (sortOrder) {
    "date_taken_asc" -> items.sortedWith(compareBy<MediaItem> { binItemTimestamp(it) }.thenBy { it.id })
    "date_added_asc" -> items.sortedWith(compareBy<MediaItem> { it.dateAddedSeconds }.thenBy { it.id })
    "name_asc" -> items.sortedWith(compareBy<MediaItem> { it.name.lowercase(Locale.ROOT) }.thenBy { it.id })
    "name_desc" -> items.sortedWith(compareByDescending<MediaItem> { it.name.lowercase(Locale.ROOT) }.thenBy { it.id })
    "size_asc" -> items.sortedWith(compareBy<MediaItem> { it.sizeBytes }.thenBy { it.id })
    "size_desc" -> items.sortedWith(compareByDescending<MediaItem> { it.sizeBytes }.thenBy { it.id })
    "random" -> com.amresalehin.emregallery.core.catalog.RandomSortOrder.sortMedia(items)
    "date_added_desc" -> items.sortedWith(compareByDescending<MediaItem> { it.dateAddedSeconds }.thenBy { it.id })
    else -> items.sortedWith(compareByDescending<MediaItem> { binItemTimestamp(it) }.thenBy { it.id })
}

internal fun groupBinItems(items: List<MediaItem>, groupBy: String): List<BinItemSection> {
    if (items.isEmpty()) return emptyList()
    if (groupBy == "none") {
        return listOf(BinItemSection("all", null, items, items.maxOfOrNull(::binItemTimestamp) ?: 0L))
    }

    val grouped = items.groupBy { item ->
        when (groupBy) {
            "day" -> formatBinTimestamp(binItemTimestamp(item), "yyyy-MM-dd")
            "month" -> formatBinTimestamp(binItemTimestamp(item), "yyyy-MM")
            "year" -> formatBinTimestamp(binItemTimestamp(item), "yyyy")
            "folder" -> item.relativePath.trim().trim('/').ifBlank { "Internal storage" }
            "initial" -> item.name.firstOrNull()?.uppercaseChar()?.toString() ?: "#"
            else -> "all"
        }
    }
    val sections = grouped.map { (key, sectionItems) ->
        val latest = sectionItems.maxOfOrNull(::binItemTimestamp) ?: 0L
        val title = when (groupBy) {
            "day" -> if (latest > 0L) formatBinTimestamp(latest, "EEE, d MMM yyyy") else "Unknown date"
            "month" -> if (latest > 0L) formatBinTimestamp(latest, "MMMM yyyy") else "Unknown date"
            "year" -> key
            "folder" -> key.substringAfterLast('/').ifBlank { "Internal storage" }
            "initial" -> key
            else -> null
        }
        BinItemSection(key, title, sectionItems, latest)
    }
    return if (groupBy in setOf("day", "month", "year")) {
        sections.sortedWith(
            compareByDescending<BinItemSection> { it.latestTimestampMillis }
                .thenBy { it.key }
        )
    } else {
        sections.sortedBy { it.key.lowercase(Locale.ROOT) }
    }
}

private fun formatBinTimestamp(timestampMillis: Long, pattern: String): String {
    if (timestampMillis <= 0L) return "Unknown date"
    return SimpleDateFormat(pattern, Locale.getDefault()).format(Date(timestampMillis))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BinScreen(
    items: List<MediaItem>,
    isRefreshing: Boolean = false,
    onRefresh: (() -> Unit)? = null,
    onBack: () -> Unit,
    onOpen: (MediaItem) -> Unit,
    onRestore: (MediaItem) -> Unit,
    onRestoreBatch: (Set<String>) -> Unit,
    onDeletePermanently: (MediaItem) -> Unit,
    onDeletePermanentlyBatch: (List<MediaItem>) -> Unit,
    onEmptyBin: (List<MediaItem>) -> Unit,
    sortOrder: String = "date_taken_desc",
    groupBy: String = "day",
    gridColumns: Int = 2,
    gridStyle: String = "square",
    listViewSelected: Boolean = false,
    onOpenViewOptions: () -> Unit
) {
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    var searchQuery by remember { mutableStateOf("") }
    var isSearchFocused by remember { mutableStateOf(false) }
    var confirmEmptyBin by remember { mutableStateOf(false) }
    var itemToPermanentlyDelete by remember { mutableStateOf<MediaItem?>(null) }
    var confirmBatchDeletePermanently by remember { mutableStateOf(false) }
    var selectedUris by remember { mutableStateOf<Set<String>>(emptySet()) }
    val selectionMode = selectedUris.isNotEmpty()
    val sortedItems = remember(items, sortOrder) { sortBinItems(items, sortOrder) }
    val visibleItems by produceState(
        initialValue = if (searchQuery.isBlank()) sortedItems else filterBinItems(sortedItems.take(150), searchQuery),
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
                filterBinItems(sortedItems, searchQuery)
            }
        }
    }
    val sections = remember(visibleItems, groupBy) { groupBinItems(visibleItems, groupBy) }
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
    ObserveScrollBusy("bin_scroll") {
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
        when {
            selectionMode -> selectedUris = emptySet()
            isSearchFocused || searchQuery.isNotEmpty() -> {
                searchQuery = ""
                isSearchFocused = false
                focusManager.clearFocus()
                keyboardController?.hide()
            }
            else -> onBack()
        }
    }

    BackHandler(enabled = selectionMode || isSearchFocused || searchQuery.isNotEmpty()) {
        handleBack()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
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
                    .testTag("bin_search_bar")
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
                            .testTag("bin_back_button")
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
                                text = "Search bin",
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
                                .testTag("bin_search_input")
                        )
                    }

                    if (searchQuery.isNotEmpty()) {
                        IconButton(
                            onClick = { searchQuery = "" },
                            modifier = Modifier
                                .size(32.dp)
                                .testTag("bin_search_clear_button")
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
                        modifier = Modifier
                            .size(36.dp)
                            .testTag("bin_view_options_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.MoreVert,
                            contentDescription = "Sort, group and view options",
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }

                    IconButton(
                        onClick = { confirmEmptyBin = true },
                        enabled = items.isNotEmpty(),
                        modifier = Modifier
                            .size(36.dp)
                            .testTag("bin_empty_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.DeleteForever,
                            contentDescription = "Empty bin",
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }

        // Selection Action Bar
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
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { selectedUris = emptySet() }) {
                        Icon(Icons.Outlined.Close, contentDescription = "Exit selection")
                    }
                    Text(
                        "${selectedUris.size} selected",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = {
                            selectedUris = if (allVisibleItemsSelected) {
                                selectedUris - visibleUris
                            } else {
                                selectedUris + visibleUris
                            }
                        },
                        enabled = visibleUris.isNotEmpty()
                    ) {
                        Text(if (allVisibleItemsSelected) "Deselect all" else "Select all")
                    }
                    FilledTonalButton(
                        onClick = {
                            onRestoreBatch(selectedUris)
                            selectedUris = emptySet()
                        },
                        modifier = Modifier.padding(horizontal = 4.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Icon(Icons.Outlined.Restore, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Restore")
                    }
                    IconButton(
                        onClick = { confirmBatchDeletePermanently = true },
                        modifier = Modifier.testTag("bin_delete_selected_permanently")
                    ) {
                        Icon(
                            Icons.Outlined.DeleteForever,
                            contentDescription = "Delete selected permanently",
                            tint = MaterialTheme.colorScheme.onSurface
                        )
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
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(32.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier.size(92.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        Icons.Outlined.DeleteOutline,
                                        contentDescription = null,
                                        modifier = Modifier.size(48.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Spacer(Modifier.height(20.dp))
                            Text(
                                "Bin is empty",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(Modifier.height(8.dp))
                            Text(
                                "Photos and videos you move to the Bin will appear here. You can restore them or permanently remove them from your device.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }

                visibleItems.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(32.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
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
                                .testTag("bin_items_grid"),
                            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 14.dp, bottom = 32.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            sectionRows.forEach { (sectionIndex, rows) ->
                                val section = sections[sectionIndex]
                                section.title?.let { title ->
                                    item(key = "bin_section_${section.key}_$sectionIndex") {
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
                                                .testTag("bin_group_header_$sectionIndex")
                                        )
                                    }
                                }
                                items(
                                    count = rows.size,
                                    key = { rIdx -> "bin_row_${sectionIndex}_${rows[rIdx].first().uri}" },
                                    contentType = { rIdx ->
                                        val rowSize = rows[rIdx].size
                                        if (isTrueMosaic) "bin_mosaic_quilt_$rowSize" else "bin_masonry_row_$rowSize"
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
                            bottomContentPadding = 32.dp,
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
                            .testTag("bin_items_grid"),
                        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 14.dp, bottom = 32.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        sections.forEachIndexed { sectionIndex, section ->
                            section.title?.let { title ->
                                item(
                                    key = "bin_section_${section.key}_$sectionIndex",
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
                                            .testTag("bin_group_header_$sectionIndex")
                                    )
                                }
                            }
                            gridItems(section.items, key = { it.uri }) { item ->
                                val isSelected = item.uri in selectedUris
                                BinItemCard(
                                    item = item,
                                    isSelected = isSelected,
                                    selectionMode = selectionMode,
                                    listViewSelected = listViewSelected,
                                    gridStyle = gridStyle,
                                    dragSelectionController = slideSelectionController,
                                    onOpen = {
                                        if (selectionMode) {
                                            selectedUris = if (isSelected) selectedUris - item.uri else selectedUris + item.uri
                                        } else {
                                            onOpen(item)
                                        }
                                    },
                                    onLongPress = { selectedUris = selectedUris + item.uri },
                                    onRestore = { onRestore(item) },
                                    onDeletePermanently = { itemToPermanentlyDelete = item }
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

    if (confirmEmptyBin) {
        AlertDialog(
            onDismissRequest = { confirmEmptyBin = false },
            icon = { Icon(Icons.Outlined.DeleteForever, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface) },
            title = { Text("Empty Bin?") },
            text = { Text("Permanently delete all ${items.size} items in the Bin from this device? This action cannot be undone.") },
            confirmButton = {
                Button(
                    onClick = {
                        confirmEmptyBin = false
                        onEmptyBin(items)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.onSurface,
                        contentColor = MaterialTheme.colorScheme.surface
                    )
                ) { Text("Empty Bin") }
            },
            dismissButton = {
                TextButton(onClick = { confirmEmptyBin = false }) { Text("Cancel") }
            }
        )
    }

    // Confirmation dialog: Delete single item permanently
    val currentItemToDelete = itemToPermanentlyDelete
    if (currentItemToDelete != null) {
        val target = currentItemToDelete
        AlertDialog(
            onDismissRequest = { itemToPermanentlyDelete = null },
            icon = { Icon(Icons.Outlined.DeleteForever, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface) },
            title = { Text("Delete permanently?") },
            text = { Text("Permanently delete \"${target.name}\" from this device? This action cannot be undone.") },
            confirmButton = {
                Button(
                    onClick = {
                        val item = target
                        itemToPermanentlyDelete = null
                        onDeletePermanently(item)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.onSurface,
                        contentColor = MaterialTheme.colorScheme.surface
                    )
                ) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { itemToPermanentlyDelete = null }) { Text("Cancel") }
            }
        )
    }

    // Confirmation dialog: Delete selected batch permanently
    if (confirmBatchDeletePermanently) {
        AlertDialog(
            onDismissRequest = { confirmBatchDeletePermanently = false },
            icon = { Icon(Icons.Outlined.DeleteForever, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface) },
            title = { Text("Delete permanently?") },
            text = { Text("Permanently delete ${selectedUris.size} selected items from this device? This action cannot be undone.") },
            confirmButton = {
                Button(
                    onClick = {
                        confirmBatchDeletePermanently = false
                        val targets = items.filter { it.uri in selectedUris }
                        selectedUris = emptySet()
                        onDeletePermanentlyBatch(targets)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.onSurface,
                        contentColor = MaterialTheme.colorScheme.surface
                    )
                ) { Text("Delete permanently") }
            },
            dismissButton = {
                TextButton(onClick = { confirmBatchDeletePermanently = false }) { Text("Cancel") }
            }
        )
    }
}
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BinItemCard(
    item: MediaItem,
    isSelected: Boolean,
    selectionMode: Boolean,
    listViewSelected: Boolean,
    gridStyle: String,
    dragSelectionController: HomeSlideSelectionController? = null,
    onOpen: () -> Unit,
    onLongPress: () -> Unit,
    onRestore: () -> Unit,
    onDeletePermanently: () -> Unit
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
                BinItemThumbnail(
                    item = item,
                    isSelected = isSelected,
                    selectionMode = selectionMode,
                    onOpen = onOpen,
                    onLongPress = onLongPress,
                    dragSelectionController = dragSelectionController,
                    modifier = Modifier.size(76.dp).clip(RoundedCornerShape(12.dp))
                )
                Spacer(Modifier.width(10.dp))
                BinItemDetails(
                    item = item,
                    onRestore = onRestore,
                    onDeletePermanently = onDeletePermanently,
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
                BinItemThumbnail(
                    item = item,
                    isSelected = isSelected,
                    selectionMode = selectionMode,
                    onOpen = onOpen,
                    onLongPress = onLongPress,
                    dragSelectionController = dragSelectionController,
                    modifier = Modifier.fillMaxWidth().aspectRatio(aspectRatio)
                )
                BinItemDetails(
                    item = item,
                    onRestore = onRestore,
                    onDeletePermanently = onDeletePermanently,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp)
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BinItemThumbnail(
    item: MediaItem,
    isSelected: Boolean,
    selectionMode: Boolean,
    onOpen: () -> Unit,
    onLongPress: () -> Unit,
    dragSelectionController: HomeSlideSelectionController? = null,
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
                    Modifier.combinedClickable(onClick = onOpen, onLongClick = onLongPress)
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
        if (selectionMode) {
            Surface(
                modifier = Modifier.align(Alignment.TopStart).padding(8.dp),
                shape = CircleShape,
                color = if (isSelected) MaterialTheme.colorScheme.primary else Color.Black.copy(alpha = 0.45f)
            ) {
                Icon(
                    imageVector = if (isSelected) Icons.Outlined.CheckCircle else Icons.Default.RadioButtonUnchecked,
                    contentDescription = if (isSelected) "Selected" else "Not selected",
                    tint = Color.White,
                    modifier = Modifier.padding(4.dp).size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun BinItemDetails(
    item: MediaItem,
    onRestore: () -> Unit,
    onDeletePermanently: () -> Unit,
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
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilledTonalButton(
                onClick = onRestore,
                modifier = Modifier.weight(1f).height(36.dp),
                contentPadding = PaddingValues(horizontal = 6.dp)
            ) {
                Icon(Icons.Outlined.Restore, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Restore", style = MaterialTheme.typography.labelSmall, maxLines = 1)
            }
            IconButton(onClick = onDeletePermanently, modifier = Modifier.size(36.dp)) {
                Icon(
                    Icons.Outlined.DeleteForever,
                    contentDescription = "Delete ${item.name} permanently",
                    tint = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}
