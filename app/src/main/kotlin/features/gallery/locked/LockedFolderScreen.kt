package com.amresalehin.emre.gallery.locked

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.fragment.app.FragmentActivity
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import coil.size.Size
import com.amresalehin.emre.search.FuzzySearchMatcher
import com.amresalehin.emre.core.media.MediaClassifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.amresalehin.emre.core.catalog.MediaItem
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import com.amresalehin.emre.core.media.ThumbnailBoundsTracker
import com.amresalehin.emre.core.media.ThumbnailUtils
import com.amresalehin.emre.core.media.destinationTopBarEntrance
import com.amresalehin.emre.core.ui.shouldInterceptLockedFolderBack
import com.amresalehin.emre.gallery.albums.CollectionBackToTopButton
import com.amresalehin.emre.gallery.home.HomeFastGridScrollbar
import com.amresalehin.emre.gallery.home.HomeFastStaggeredGridScrollbar
import com.amresalehin.emre.gallery.home.HomeSlideSelectionController
import com.amresalehin.emre.gallery.home.ObserveScrollBusy
import com.amresalehin.emre.gallery.home.SectionSelectAllHeader
import com.amresalehin.emre.gallery.home.buildGroupedFastScrollSections
import com.amresalehin.emre.gallery.home.buildGroupedGridSortPreviewSections
import com.amresalehin.emre.gallery.home.normalizeHomeGridStyle
import com.amresalehin.emre.gallery.home.rememberGalleryFlingBehavior
import com.amresalehin.emre.gallery.home.rememberSlideSelectionGestureModifier
import com.amresalehin.emre.gallery.home.rememberSlideSelectionTargetModifier
import com.amresalehin.emre.gallery.home.trueMediaAspectRatio
import com.amresalehin.emre.navigation.LocalViewerCoordinatedProgress
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import com.amresalehin.emre.gallery.home.FastScrollSection
import com.amresalehin.emre.gallery.home.HomeFastScrollbar
import com.amresalehin.emre.gallery.home.JustifiedMosaicRow
import com.amresalehin.emre.gallery.home.TrueMosaicRow
import com.amresalehin.emre.gallery.home.packTrueMosaicRows
import com.amresalehin.emre.gallery.collections.*
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.navigationBarsPadding
import com.amresalehin.emre.gallery.albums.CatalogueSelectionAction
import com.amresalehin.emre.gallery.albums.CollectionSelectionActionBar
import com.amresalehin.emre.gallery.albums.CollectionSelectionTopBar

/**
 * Filters private Locked Folder media by filename, path, URI, MIME type, and media kind.
 * An empty query preserves the original item order.
 */
fun filterLockedFolderItems(items: List<MediaItem>, query: String): List<MediaItem> {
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

private fun lockedFolderItemTimestamp(item: MediaItem): Long =
    item.dateTakenMillis.takeIf { it > 0L } ?: item.dateAddedSeconds * 1_000L

fun sortLockedFolderItems(items: List<MediaItem>, sortOrder: String): List<MediaItem> = when (sortOrder) {
    "date_taken_asc" -> items.sortedWith(compareBy<MediaItem> { lockedFolderItemTimestamp(it) }.thenBy { it.id })
    "date_added_asc" -> items.sortedWith(compareBy<MediaItem> { it.dateAddedSeconds }.thenBy { it.id })
    "date_added_desc" -> items.sortedWith(compareByDescending<MediaItem> { it.dateAddedSeconds }.thenBy { it.id })
    "name_asc" -> items.sortedWith(compareBy<MediaItem> { it.name.lowercase(Locale.ROOT) }.thenBy { it.id })
    "name_desc" -> items.sortedWith(compareByDescending<MediaItem> { it.name.lowercase(Locale.ROOT) }.thenBy { it.id })
    "size_asc" -> items.sortedWith(compareBy<MediaItem> { it.sizeBytes }.thenBy { it.id })
    "size_desc" -> items.sortedWith(compareByDescending<MediaItem> { it.sizeBytes }.thenBy { it.id })
    "random" -> com.amresalehin.emre.core.catalog.RandomSortOrder.sortMedia(items)
    else -> items.sortedWith(compareByDescending<MediaItem> { lockedFolderItemTimestamp(it) }.thenBy { it.id })
}

internal data class LockedFolderItemSection(
    val key: String,
    val title: String?,
    val items: List<MediaItem>,
    val latestTimestampMillis: Long
)

internal fun groupLockedFolderItems(items: List<MediaItem>, groupBy: String): List<LockedFolderItemSection> {
    if (items.isEmpty()) return emptyList()
    if (groupBy == "none") {
        return listOf(LockedFolderItemSection("all", null, items, items.maxOfOrNull(::lockedFolderItemTimestamp) ?: 0L))
    }
    val grouped = items.groupBy { item ->
        when (groupBy) {
            "day" -> formatLockedFolderTimestamp(lockedFolderItemTimestamp(item), "yyyy-MM-dd")
            "month" -> formatLockedFolderTimestamp(lockedFolderItemTimestamp(item), "yyyy-MM")
            "year" -> formatLockedFolderTimestamp(lockedFolderItemTimestamp(item), "yyyy")
            "folder" -> item.relativePath.trim().trim('/').ifBlank { "Internal storage" }
            "initial" -> item.name.firstOrNull()?.uppercaseChar()?.toString() ?: "#"
            else -> "all"
        }
    }
    val sections = grouped.map { (key, sectionItems) ->
        val latest = sectionItems.maxOfOrNull(::lockedFolderItemTimestamp) ?: 0L
        val title = when (groupBy) {
            "day" -> if (latest > 0L) formatLockedFolderTimestamp(latest, "EEE, d MMM yyyy") else "Unknown date"
            "month" -> if (latest > 0L) formatLockedFolderTimestamp(latest, "MMMM yyyy") else "Unknown date"
            "year" -> key
            "folder" -> key.substringAfterLast('/').ifBlank { "Internal storage" }
            "initial" -> key
            else -> null
        }
        LockedFolderItemSection(key, title, sectionItems, latest)
    }
    return if (groupBy in setOf("day", "month", "year")) {
        sections.sortedWith(compareByDescending<LockedFolderItemSection> { it.latestTimestampMillis }.thenBy { it.key })
    } else {
        sections.sortedBy { it.key.lowercase(Locale.ROOT) }
    }
}

private fun formatLockedFolderTimestamp(timestampMillis: Long, pattern: String): String {
    if (timestampMillis <= 0L) return "Unknown date"
    return SimpleDateFormat(pattern, Locale.getDefault()).format(Date(timestampMillis))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LockedFolderScreen(
    items: List<MediaItem>,
    availableGalleryMedia: List<MediaItem>,
    isUnlocked: Boolean,
    hasPinSet: Boolean,
    onBack: () -> Unit,
    onOpen: (MediaItem) -> Unit,
    onUnlockItem: (MediaItem) -> Unit,
    onUnlockBatch: (Set<String>) -> Unit,
    onDeleteBatchToBin: (Set<String>) -> Unit,
    onAddItemsToLocked: (Set<String>) -> Unit,
    onSetPin: (String) -> Unit,
    onVerifyPin: suspend (String) -> Boolean,
    onUnlockSuccess: () -> Unit,
    onLockAgain: () -> Unit,
    needsLegacyPinMigration: Boolean = false,
    lockoutUntilMillis: Long = 0L,
    onGetLockoutRemainingMillis: suspend () -> Long = { 0L },
    onResetPinLockout: () -> Unit = {},
    sortOrder: String = "date_taken_desc",
    groupBy: String = "none",
    gridColumns: Int = 2,
    gridStyle: String = "square",
    listViewSelected: Boolean = false,
    onOpenViewOptions: () -> Unit = {},
    isRefreshing: Boolean = false,
    onRefresh: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    var searchQuery by remember { mutableStateOf("") }
    var isSearchFocused by remember { mutableStateOf(false) }
    var selectedUris by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showAddPhotosSheet by remember { mutableStateOf(false) }
    var confirmBatchMoveToBin by remember { mutableStateOf(false) }
    val sortedItems = remember(items, sortOrder) { sortLockedFolderItems(items, sortOrder) }
    val visibleItems by produceState(
        initialValue = if (searchQuery.isBlank()) sortedItems else filterLockedFolderItems(sortedItems.take(150), searchQuery),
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
                filterLockedFolderItems(sortedItems, searchQuery)
            }
        }
    }
    val sections = remember(visibleItems, groupBy) { groupLockedFolderItems(visibleItems, groupBy) }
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
    ObserveScrollBusy("locked_folder_scroll") {
        gridState.isScrollInProgress || rowListState.isScrollInProgress
    }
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
            selectedUris.isNotEmpty() -> selectedUris = emptySet()
            isSearchFocused || searchQuery.isNotEmpty() -> {
                searchQuery = ""
                isSearchFocused = false
                focusManager.clearFocus()
                keyboardController?.hide()
            }
            else -> onBack()
        }
    }

    // Clear private search and selection state as soon as the vault is locked.
    LaunchedEffect(isUnlocked) {
        if (!isUnlocked) {
            searchQuery = ""
            isSearchFocused = false
            selectedUris = emptySet()
            showAddPhotosSheet = false
            focusManager.clearFocus()
            keyboardController?.hide()
        }
    }

    BackHandler(
        enabled = shouldInterceptLockedFolderBack(
            isUnlocked = isUnlocked,
            hasSelection = selectedUris.isNotEmpty(),
            isSearchFocused = isSearchFocused,
            searchQuery = searchQuery
        )
    ) {
        handleBack()
    }

    if (!isUnlocked) {
        LockedFolderAuthView(
            hasPinSet = hasPinSet,
            needsLegacyPinMigration = needsLegacyPinMigration,
            lockoutUntilMillis = lockoutUntilMillis,
            onGetLockoutRemainingMillis = onGetLockoutRemainingMillis,
            onResetPinLockout = onResetPinLockout,
            onBack = onBack,
            onSetPin = onSetPin,
            onVerifyPin = onVerifyPin,
            onUnlockSuccess = onUnlockSuccess
        )
    } else {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
        ) {
            // Unified full-width search pill with vault actions.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                if (selectedUris.isNotEmpty()) {
                    CollectionSelectionTopBar(
                        selectedCount = selectedUris.size,
                        allSelected = allVisibleItemsSelected,
                        onClose = { selectedUris = emptySet() },
                        onToggleSelectAll = {
                            selectedUris = if (allVisibleItemsSelected) {
                                selectedUris - visibleUris
                            } else {
                                selectedUris + visibleUris
                            }
                        }
                    )
                } else {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    tonalElevation = 4.dp,
                    shadowElevation = 8.dp,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .destinationTopBarEntrance(LocalViewerCoordinatedProgress.current)
                        .testTag("locked_folder_search_bar")
                ) {
                    Row(
                        modifier = Modifier.fillMaxSize().padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = ::handleBack,
                            modifier = Modifier.size(40.dp).testTag("locked_folder_back_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                                contentDescription = "Back to Albums",
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }

                        Box(
                            modifier = Modifier.weight(1f).padding(vertical = 4.dp),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            if (searchQuery.isEmpty()) {
                                Text(
                                    text = "Search locked folder",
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
                                textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .onFocusChanged { isSearchFocused = it.isFocused }
                                    .testTag("locked_folder_search_input")
                            )
                        }

                        if (searchQuery.isNotEmpty()) {
                            IconButton(
                                onClick = { searchQuery = "" },
                                modifier = Modifier.size(32.dp).testTag("locked_folder_search_clear_button")
                            ) {
                                Icon(
                                    Icons.Outlined.Close,
                                    contentDescription = "Clear search",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                        }

                        IconButton(
                            onClick = onOpenViewOptions,
                            modifier = Modifier.size(36.dp).testTag("locked_folder_view_options_button")
                        ) {
                            Icon(
                                Icons.Outlined.MoreVert,
                                contentDescription = "Sort, group and view options",
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }

                        IconButton(
                            onClick = { showAddPhotosSheet = true },
                            modifier = Modifier.size(36.dp).testTag("locked_folder_add_photos_button")
                        ) {
                            Icon(
                                Icons.Outlined.Add,
                                contentDescription = "Add photos to Locked folder",
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }

                        IconButton(
                            onClick = {
                                searchQuery = ""
                                isSearchFocused = false
                                selectedUris = emptySet()
                                focusManager.clearFocus()
                                keyboardController?.hide()
                                onLockAgain()
                            },
                            modifier = Modifier.size(36.dp).testTag("locked_folder_lock_now_button")
                        ) {
                            Icon(
                                Icons.Outlined.Lock,
                                contentDescription = "Lock folder now",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                }
            }

            if (items.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize().padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier.size(88.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(Icons.Outlined.Lock, contentDescription = null, modifier = Modifier.size(44.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
                            }
                        }
                        Spacer(Modifier.height(20.dp))
                        Text("Locked folder is empty", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Photos and videos in your Locked folder stay private and will not appear in your gallery, albums, or search.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                        Spacer(Modifier.height(24.dp))
                        Button(
                            onClick = { showAddPhotosSheet = true },
                            modifier = Modifier.testTag("locked_folder_empty_add_button")
                        ) {
                            Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Add photos to Locked folder")
                        }
                    }
                }
            } else if (visibleItems.isEmpty()) {
                Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("No matching items", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Try a different name, file type, or path.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            } else {
                val hapticFeedback = LocalHapticFeedback.current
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
                            modifier = Modifier.align(Alignment.TopCenter)
                        )
                    }
                ) {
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
                                .testTag("locked_folder_items_grid"),
                            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 14.dp, bottom = 32.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            sectionRows.forEach { (sectionIndex, rows) ->
                                val section = sections[sectionIndex]
                                section.title?.let { title ->
                                    item(key = "locked_folder_section_${section.key}_$sectionIndex") {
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
                                                .testTag("locked_folder_group_header_$sectionIndex")
                                        )
                                    }
                                }
                                items(
                                    count = rows.size,
                                    key = { rIdx -> "locked_folder_row_${sectionIndex}_${rows[rIdx].first().uri}" },
                                    contentType = { rIdx ->
                                        val rowSize = rows[rIdx].size
                                        if (isTrueMosaic) "locked_folder_mosaic_quilt_$rowSize" else "locked_folder_masonry_row_$rowSize"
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
                        .testTag("locked_folder_items_grid"),
                    contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 14.dp, bottom = 32.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    sections.forEachIndexed { sectionIndex, section ->
                        section.title?.let { title ->
                            item(
                                key = "locked_folder_section_${section.key}_$sectionIndex",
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
                                        .testTag("locked_folder_group_header_$sectionIndex")
                                )
                            }
                        }
                        gridItems(section.items, key = { it.uri }) { item ->
                            val isSelected = item.uri in selectedUris
                            LockedMediaCard(
                                item = item,
                                isSelected = isSelected,
                                selectionMode = selectedUris.isNotEmpty(),
                                listViewSelected = listViewSelected,
                                gridStyle = gridStyle,
                                dragSelectionController = slideSelectionController,
                                onOpen = {
                                    if (selectedUris.isNotEmpty()) {
                                        selectedUris = if (isSelected) selectedUris - item.uri else selectedUris + item.uri
                                    } else {
                                        onOpen(item)
                                    }
                                },
                                onLongPress = { selectedUris = selectedUris + item.uri },
                                onUnlock = { onUnlockItem(item) }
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
                        visible = showBackToTop && selectedUris.isEmpty(),
                        onClick = {
                            scrollScope.launch {
                                if (useHomeRows) rowListState.scrollToItem(0)
                                else gridState.scrollToItem(0)
                            }
                        }
                    )
                    this@Column.AnimatedVisibility(
                        visible = selectedUris.isNotEmpty(),
                        enter = fadeIn(tween(180)) + slideInVertically(tween(220)) { it / 2 },
                        exit = fadeOut(tween(160)) + slideOutVertically(tween(180)) { it / 2 },
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .navigationBarsPadding()
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                    ) {
                        CollectionSelectionActionBar(
                            actions = listOf(
                                CatalogueSelectionAction(
                                    label = "Move out",
                                    icon = Icons.Outlined.LockOpen,
                                    onClick = {
                                        val targets = selectedUris
                                        selectedUris = emptySet()
                                        onUnlockBatch(targets)
                                    }
                                ),
                                CatalogueSelectionAction(
                                    label = "Bin",
                                    icon = Icons.Outlined.Delete,
                                    isDestructive = true,
                                    onClick = {
                                        val targets = selectedUris
                                        selectedUris = emptySet()
                                        onDeleteBatchToBin(targets)
                                    }
                                )
                            )
                        )
                    }
                }
                }
            }

            }
        }

    // Modal Sheet for adding photos from gallery to locked folder
    if (isUnlocked && showAddPhotosSheet) {
        AddPhotosToLockedSheet(
            availableMedia = availableGalleryMedia,
            onDismiss = { showAddPhotosSheet = false },
            onAddSelected = { selected ->
                showAddPhotosSheet = false
                onAddItemsToLocked(selected)
            }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LockedMediaCard(
    item: MediaItem,
    isSelected: Boolean,
    selectionMode: Boolean,
    listViewSelected: Boolean,
    gridStyle: String,
    dragSelectionController: HomeSlideSelectionController? = null,
    onOpen: () -> Unit,
    onLongPress: () -> Unit,
    onUnlock: () -> Unit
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
                LockedMediaThumbnail(
                    item = item,
                    isSelected = isSelected,
                    selectionMode = selectionMode,
                    onOpen = onOpen,
                    onLongPress = onLongPress,
                    dragSelectionController = dragSelectionController,
                    modifier = Modifier.size(76.dp)
                )
                Spacer(Modifier.width(10.dp))
                LockedMediaDetails(
                    item = item,
                    onUnlock = onUnlock,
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
                LockedMediaThumbnail(
                    item = item,
                    isSelected = isSelected,
                    selectionMode = selectionMode,
                    onOpen = onOpen,
                    onLongPress = onLongPress,
                    dragSelectionController = dragSelectionController,
                    modifier = Modifier.fillMaxWidth().aspectRatio(aspectRatio)
                )
                LockedMediaDetails(
                    item = item,
                    onUnlock = onUnlock,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LockedMediaThumbnail(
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
            model = remember(item.uri, context) {
                ThumbnailUtils.buildThumbnailRequest(context, item.uri)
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
                modifier = Modifier.align(Alignment.Center).size(36.dp),
                tint = Color.White
            )
        }
        Surface(
            modifier = Modifier.align(Alignment.TopEnd).padding(8.dp),
            shape = CircleShape,
            color = Color.Black.copy(alpha = 0.65f)
        ) {
            Icon(
                Icons.Outlined.Lock,
                contentDescription = "In locked folder",
                modifier = Modifier.padding(6.dp).size(14.dp),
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
private fun LockedMediaDetails(
    item: MediaItem,
    onUnlock: () -> Unit,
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
        Spacer(Modifier.height(6.dp))
        OutlinedButton(
            onClick = onUnlock,
            modifier = Modifier.fillMaxWidth().height(34.dp),
            contentPadding = PaddingValues(horizontal = 8.dp)
        ) {
            Icon(Icons.Outlined.LockOpen, contentDescription = null, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(6.dp))
            Text("Move out", style = MaterialTheme.typography.labelSmall, maxLines = 1)
        }
    }
}

@Composable
private fun LockedFolderAuthView(
    hasPinSet: Boolean,
    needsLegacyPinMigration: Boolean = false,
    lockoutUntilMillis: Long = 0L,
    onGetLockoutRemainingMillis: suspend () -> Long = { 0L },
    onResetPinLockout: () -> Unit = {},
    onBack: () -> Unit,
    onSetPin: (String) -> Unit,
    onVerifyPin: suspend (String) -> Boolean,
    onUnlockSuccess: () -> Unit
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    var enteredPin by remember { mutableStateOf("") }
    var isConfirmingSetup by remember { mutableStateOf(false) }
    var firstPinEntry by remember { mutableStateOf("") }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var isVerifying by remember { mutableStateOf(false) }
    var hasAutoPromptedBiometric by remember { mutableStateOf(false) }
    var lockoutRemainingSeconds by remember { mutableStateOf(0L) }

    val biometricAvailable = remember(context) { BiometricAuthHelper.isBiometricAvailable(context) }

    LaunchedEffect(lockoutUntilMillis) {
        while (true) {
            val remainingMs = (lockoutUntilMillis - System.currentTimeMillis()).coerceAtLeast(0L)
            val remainingSec = (remainingMs + 999L) / 1000L
            lockoutRemainingSeconds = remainingSec
            if (remainingSec > 0L) {
                errorMessage = "Too many attempts. Try again in ${remainingSec}s."
                delay(1000L)
            } else {
                if (errorMessage?.startsWith("Too many attempts.") == true) {
                    errorMessage = null
                }
                break
            }
        }
    }

    LaunchedEffect(needsLegacyPinMigration) {
        if (needsLegacyPinMigration && errorMessage == null) {
            errorMessage = "Enter your PIN once to upgrade vault security."
        }
    }

    // Trigger biometric authentication safely
    val launchBiometricAuth = {
        val activity = context as? FragmentActivity
        if (activity != null && !needsLegacyPinMigration && lockoutRemainingSeconds <= 0L) {
            BiometricAuthHelper.authenticate(
                activity = activity,
                title = "Unlock Locked Folder",
                subtitle = "Authenticate to access private media",
                onSuccess = {
                    onResetPinLockout()
                    onUnlockSuccess()
                },
                onError = { err -> errorMessage = err }
            )
        }
    }

    // Auto-launch biometric prompt ONLY ONCE when initially opening the Locked Folder with an existing PIN
    LaunchedEffect(needsLegacyPinMigration, lockoutRemainingSeconds) {
        if (hasPinSet && biometricAvailable && !hasAutoPromptedBiometric && !needsLegacyPinMigration && lockoutRemainingSeconds <= 0L) {
            hasAutoPromptedBiometric = true
            delay(300)
            launchBiometricAuth()
        }
    }

    val onDigitClick: (String) -> Unit = { digit ->
        if (enteredPin.length < 6 && !isVerifying && lockoutRemainingSeconds <= 0L) {
            val newPin = enteredPin + digit
            enteredPin = newPin

            if (hasPinSet && newPin.length == 6) {
                // PIN verification mode (normal unlock)
                isVerifying = true
                coroutineScope.launch {
                    val verified = onVerifyPin(newPin)
                    isVerifying = false
                    if (verified) {
                        onUnlockSuccess()
                    } else {
                        val remMs = onGetLockoutRemainingMillis()
                        if (remMs > 0L) {
                            val remSec = (remMs + 999L) / 1000L
                            lockoutRemainingSeconds = remSec
                            errorMessage = "Too many attempts. Try again in ${remSec}s."
                        } else {
                            errorMessage = "Incorrect PIN. Try again."
                        }
                        enteredPin = ""
                    }
                }
            } else if (!hasPinSet && isConfirmingSetup) {
                // Real-time mismatch check on every typed digit
                if (!firstPinEntry.startsWith(newPin)) {
                    errorMessage = "Digits do not match"
                } else {
                    errorMessage = null
                }
            } else {
                errorMessage = null
            }
        }
    }

    val onBackspaceClick: () -> Unit = {
        if (enteredPin.isNotEmpty() && !isVerifying) {
            val newPin = enteredPin.dropLast(1)
            enteredPin = newPin
            if (!hasPinSet && isConfirmingSetup) {
                if (!firstPinEntry.startsWith(newPin)) {
                    errorMessage = "Digits do not match"
                } else {
                    errorMessage = null
                }
            } else {
                errorMessage = null
            }
        }
    }

    // Determine special action in the in-built keyboard undo button's slot
    val specialAction: PinSpecialAction? = when {
        !hasPinSet && !isConfirmingSetup && enteredPin.length == 6 -> PinSpecialAction.REENTER
        !hasPinSet && isConfirmingSetup && enteredPin.length == 6 && enteredPin == firstPinEntry -> PinSpecialAction.CONFIRM
        else -> null
    }

    val onSpecialActionClick: () -> Unit = {
        when (specialAction) {
            PinSpecialAction.REENTER -> {
                firstPinEntry = enteredPin
                enteredPin = ""
                isConfirmingSetup = true
                errorMessage = null
            }
            PinSpecialAction.CONFIRM -> {
                onSetPin(enteredPin)
                onUnlockSuccess()
            }
            null -> {}
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Floating 3-piece pill top header matching Storage & Data / Backup & Restore
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                tonalElevation = 6.dp,
                shadowElevation = 8.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                onClick = onBack,
                modifier = Modifier.size(44.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = "Back",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                tonalElevation = 6.dp,
                shadowElevation = 8.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
            ) {
                Text(
                    text = "Locked folder",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                        .basicMarquee(iterations = Int.MAX_VALUE)
                )
            }
            Spacer(modifier = Modifier.size(44.dp))
        }

        Spacer(Modifier.weight(0.5f))

        // Shield / Lock Icon
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primaryContainer,
            modifier = Modifier.size(76.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    Icons.Outlined.Lock,
                    contentDescription = null,
                    modifier = Modifier.size(38.dp),
                    tint = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
        }

        Spacer(Modifier.height(18.dp))

        Text(
            text = when {
                !hasPinSet && !isConfirmingSetup -> "Set up Locked Folder PIN"
                !hasPinSet && isConfirmingSetup -> "Confirm your 6-digit PIN"
                else -> "Enter PIN"
            },
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )

        Spacer(Modifier.height(8.dp))

        Text(
            text = when {
                !hasPinSet && !isConfirmingSetup -> "Choose a 6-digit PIN to secure your private items"
                !hasPinSet && isConfirmingSetup -> "Re-enter the same 6-digit PIN to confirm"
                else -> "Enter your 6-digit PIN to access locked photos"
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 32.dp)
        )

        Spacer(Modifier.height(24.dp))

        // 6 PIN Dots
        Row(
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            for (i in 0 until 6) {
                val filled = i < enteredPin.length
                val isMismatch = !hasPinSet && isConfirmingSetup && errorMessage != null && i == enteredPin.length - 1
                val dotColor = when {
                    isMismatch -> MaterialTheme.colorScheme.error
                    filled -> MaterialTheme.colorScheme.primary
                    else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)
                }
                Box(
                    modifier = Modifier
                        .size(16.dp)
                        .clip(CircleShape)
                        .background(dotColor)
                )
            }
        }

        if (!hasPinSet && isConfirmingSetup) {
            Spacer(Modifier.height(10.dp))
            TextButton(
                onClick = {
                    isConfirmingSetup = false
                    enteredPin = ""
                    firstPinEntry = ""
                    errorMessage = null
                }
            ) {
                Text("Start over with a different PIN", style = MaterialTheme.typography.labelMedium)
            }
        }

        Spacer(Modifier.height(12.dp))

        // Error message text if any
        AnimatedVisibility(
            visible = errorMessage != null,
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically()
        ) {
            Text(
                text = errorMessage.orEmpty(),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 24.dp)
            )
        }

        Spacer(Modifier.weight(1f))

        // Number Keypad with Re-enter / Confirm appearing in place of built-in undo button
        PinKeypad(
            onDigitClick = onDigitClick,
            onBackspaceClick = onBackspaceClick,
            showBiometric = hasPinSet && biometricAvailable,
            onBiometricClick = { launchBiometricAuth() },
            specialAction = specialAction,
            onSpecialActionClick = onSpecialActionClick,
            enteredPinNotEmpty = enteredPin.isNotEmpty()
        )

        Spacer(Modifier.height(24.dp))
    }
}

private enum class PinSpecialAction {
    REENTER,
    CONFIRM
}

@Composable
private fun PinKeypad(
    onDigitClick: (String) -> Unit,
    onBackspaceClick: () -> Unit,
    showBiometric: Boolean,
    onBiometricClick: () -> Unit,
    specialAction: PinSpecialAction? = null,
    onSpecialActionClick: () -> Unit = {},
    enteredPinNotEmpty: Boolean = false
) {
    val keys = listOf(
        listOf("1", "2", "3"),
        listOf("4", "5", "6"),
        listOf("7", "8", "9"),
        listOf("action", "0", "backspace")
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 44.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        keys.forEach { row ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                row.forEach { key ->
                    when (key) {
                        "action" -> {
                            if (showBiometric) {
                                IconButton(
                                    onClick = onBiometricClick,
                                    modifier = Modifier.size(68.dp)
                                ) {
                                    Icon(
                                        Icons.Outlined.Fingerprint,
                                        contentDescription = "Unlock with biometrics",
                                        modifier = Modifier.size(34.dp),
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                            } else {
                                Spacer(Modifier.size(68.dp))
                            }
                        }
                        "backspace" -> {
                            when (specialAction) {
                                PinSpecialAction.REENTER -> {
                                    Surface(
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.primary,
                                        onClick = onSpecialActionClick,
                                        modifier = Modifier
                                            .size(68.dp)
                                            .testTag("pin_reenter_button")
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                                Icon(
                                                    imageVector = Icons.AutoMirrored.Outlined.ArrowForward,
                                                    contentDescription = "Re-enter",
                                                    modifier = Modifier.size(20.dp),
                                                    tint = MaterialTheme.colorScheme.onPrimary
                                                )
                                                Text(
                                                    text = "Re-enter",
                                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                                    fontWeight = FontWeight.Bold,
                                                    color = MaterialTheme.colorScheme.onPrimary
                                                )
                                            }
                                        }
                                    }
                                }
                                PinSpecialAction.CONFIRM -> {
                                    Surface(
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.primary,
                                        onClick = onSpecialActionClick,
                                        modifier = Modifier
                                            .size(68.dp)
                                            .testTag("pin_confirm_button")
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                                Icon(
                                                    imageVector = Icons.Outlined.Check,
                                                    contentDescription = "Confirm",
                                                    modifier = Modifier.size(20.dp),
                                                    tint = MaterialTheme.colorScheme.onPrimary
                                                )
                                                Text(
                                                    text = "Confirm",
                                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                                    fontWeight = FontWeight.Bold,
                                                    color = MaterialTheme.colorScheme.onPrimary
                                                )
                                            }
                                        }
                                    }
                                }
                                null -> {
                                    IconButton(
                                        onClick = onBackspaceClick,
                                        enabled = enteredPinNotEmpty,
                                        modifier = Modifier.size(68.dp)
                                    ) {
                                        Icon(
                                            Icons.Default.Backspace,
                                            contentDescription = "Delete digit",
                                            modifier = Modifier.size(26.dp),
                                            tint = if (enteredPinNotEmpty) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                                        )
                                    }
                                }
                            }
                        }
                        else -> {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                onClick = { onDigitClick(key) },
                                modifier = Modifier.size(68.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(
                                        text = key,
                                        style = MaterialTheme.typography.headlineMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddPhotosToLockedSheet(
    availableMedia: List<MediaItem>,
    onDismiss: () -> Unit,
    onAddSelected: (Set<String>) -> Unit
) {
    var selectedForLock by remember { mutableStateOf<Set<String>>(emptySet()) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.85f)
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "Add photos to Locked folder",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        "${selectedForLock.size} selected to hide",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Button(
                    onClick = { onAddSelected(selectedForLock) },
                    enabled = selectedForLock.isNotEmpty()
                ) {
                    Text("Move to Locked")
                }
            }

            Spacer(Modifier.height(14.dp))

            if (availableMedia.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Text("No other photos found in gallery", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                LazyVerticalGrid(
                    flingBehavior = rememberGalleryFlingBehavior(),
                    columns = GridCells.Fixed(3),
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    contentPadding = PaddingValues(bottom = 24.dp)
                ) {
                    gridItems(availableMedia, key = { it.uri }) { item ->
                        val isSelected = item.uri in selectedForLock
                        Box(
                            modifier = Modifier
                                .aspectRatio(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .border(
                                    width = if (isSelected) 2.dp else 0.dp,
                                    color = if (isSelected) MaterialTheme.colorScheme.primary else Color.Transparent,
                                    shape = RoundedCornerShape(8.dp)
                                )
                                .clickable {
                                    selectedForLock = if (isSelected) selectedForLock - item.uri else selectedForLock + item.uri
                                }
                        ) {
                            val context = LocalContext.current
                            AsyncImage(
                                model = remember(item.uri, context) {
                                    ThumbnailUtils.buildThumbnailRequest(context, item.uri)
                                },
                                contentDescription = item.name,
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.Crop
                            )
                            Surface(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(6.dp),
                                shape = CircleShape,
                                color = if (isSelected) MaterialTheme.colorScheme.primary else Color.Black.copy(alpha = 0.45f)
                            ) {
                                Icon(
                                    imageVector = if (isSelected) Icons.Outlined.CheckCircle else Icons.Default.RadioButtonUnchecked,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier
                                        .padding(3.dp)
                                        .size(16.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
