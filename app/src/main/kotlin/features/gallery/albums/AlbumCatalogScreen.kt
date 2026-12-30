package com.amresalehin.emre.gallery.albums

import com.amresalehin.emre.core.ui.EmreTextField
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PhotoAlbum
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import com.amresalehin.emre.core.catalog.CustomAlbum
import com.amresalehin.emre.core.preferences.hasDuplicateCustomAlbumPath
import com.amresalehin.emre.search.FuzzySearchMatcher
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.amresalehin.emre.core.catalog.MediaItem
import com.amresalehin.emre.core.preferences.PreferencesRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale
import java.text.SimpleDateFormat
import java.util.Date
import com.amresalehin.emre.core.media.ThumbnailUtils
import com.amresalehin.emre.gallery.home.FastScrollSection
import com.amresalehin.emre.gallery.home.HomeFastScrollbar
import com.amresalehin.emre.gallery.home.buildGroupedFastScrollSections
import com.amresalehin.emre.gallery.home.rememberGalleryFlingBehavior

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlbumCatalogScreen(
    albums: List<CustomAlbum>,
    media: List<MediaItem>,
    hidden: Set<String>,
    inBin: Set<String>,
    archive: Set<String>,
    isRefreshing: Boolean = false,
    onRefresh: (() -> Unit)? = null,
    onBack: () -> Unit,
    onCreateAlbum: (String) -> Unit,
    onAiCreateAlbum: ((String) -> Unit)? = null,
    onOpenAlbum: (CustomAlbum) -> Unit,
    onRenameAlbum: ((String, String) -> Unit)? = null,
    onDeleteAlbum: ((String) -> Unit)? = null,
    onAddPhotosToAlbum: ((CustomAlbum) -> Unit)? = null,
    folderSortOrder: String = "name_asc",
    groupBy: String = "initial",
    gridColumns: Int = 3,
    gridStyle: String = "masonry",
    listViewSelected: Boolean = true,
    onOpenViewOptions: () -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    val searchFocusRequester = remember { FocusRequester() }
    var albumMediaData by remember { mutableStateOf(AlbumsScreenMediaData()) }
    val context = LocalContext.current
    val prefsRepo = remember(context) { PreferencesRepository.getInstance(context.applicationContext) }
    val pinnedAlbums by prefsRepo.pinnedAlbums.collectAsStateWithLifecycle(initialValue = emptySet())
    val albumActionScope = rememberCoroutineScope()
    var albumToRename by remember { mutableStateOf<CustomAlbum?>(null) }
    var renameText by remember { mutableStateOf("") }
    var albumToDelete by remember { mutableStateOf<CustomAlbum?>(null) }
    var selectedAlbumIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var albumsPendingBatchDelete by remember { mutableStateOf<List<CustomAlbum>>(emptyList()) }
    val selectionMode = selectedAlbumIds.isNotEmpty()

    LaunchedEffect(albums) {
        if (selectedAlbumIds.isNotEmpty()) {
            val validIds = albums.mapTo(HashSet(albums.size)) { it.id }
            val pruned = selectedAlbumIds.filterTo(LinkedHashSet()) { it in validIds }
            if (pruned.size != selectedAlbumIds.size) {
                selectedAlbumIds = pruned
            }
        }
    }

    BackHandler(enabled = selectionMode) {
        selectedAlbumIds = emptySet()
    }

    LaunchedEffect(albums, media, hidden, inBin, archive) {
        albumMediaData = if (albums.isEmpty()) AlbumsScreenMediaData() else {
            withContext(Dispatchers.Default) {
                buildAlbumsScreenMediaData(
                    media = media,
                    hidden = hidden,
                    inBin = inBin,
                    archive = archive,
                    customAlbums = albums,
                    includeFolders = false
                )
            }
        }
    }

    val latestMediaByAlbum = albumMediaData.albumLatestMillis
    val visibleAlbums = remember(albums, searchQuery) {
        val query = searchQuery.trim()
        if (query.isBlank()) albums else albums.filter { album ->
            FuzzySearchMatcher.matchesAny(query, album.name, album.parentPath, album.fullPath)
        }
    }
    val sortedAlbums = remember(visibleAlbums, folderSortOrder, latestMediaByAlbum, albumMediaData.albumCounts) {
        sortAlbumCatalogItems(
            albums = visibleAlbums,
            sortOrder = folderSortOrder,
            latestMediaByAlbum = latestMediaByAlbum,
            albumCounts = albumMediaData.albumCounts
        )
    }
    val albumSections = remember(sortedAlbums, groupBy, latestMediaByAlbum) {
        if (groupBy == "none" || sortedAlbums.isEmpty()) {
            listOf(AlbumCatalogSection("all", null, sortedAlbums))
        } else {
            groupAlbumsInDisplayOrder(
                albums = sortedAlbums,
                groupBy = groupBy,
                latestMediaByAlbum = latestMediaByAlbum
            ).map { (key, entries) ->
                val title = when (groupBy) {
                    "day" -> formatAlbumCatalogDate(latestMediaByAlbum[entries.first().id] ?: 0L, "EEE, d MMM yyyy")
                    "month" -> formatAlbumCatalogDate(latestMediaByAlbum[entries.first().id] ?: 0L, "MMMM yyyy")
                    "year", "initial", "folder" -> key
                    else -> key
                }
                AlbumCatalogSection(key, title, entries)
            }
        }
    }

    val scrollbarSections = remember(albumSections, listViewSelected, gridColumns) {
        val columns = gridColumns.coerceIn(1, 6)
        buildGroupedFastScrollSections(
            albumSections.map { section ->
                section.title to if (listViewSelected) {
                    section.albums.size
                } else {
                    (section.albums.size + columns - 1) / columns
                }
            }
        )
    }
    val scrollbarPreviewSections = remember(
        albumSections,
        listViewSelected,
        gridColumns,
        folderSortOrder,
        latestMediaByAlbum,
        albumMediaData.albumCounts
    ) {
        val result = ArrayList<FastScrollSection>()
        val columns = gridColumns.coerceIn(1, 6)
        var itemIndex = 0
        albumSections.forEach { section ->
            if (section.title != null) itemIndex += 1 // Full-span group header.
            val rows = if (listViewSelected) {
                section.albums.map { listOf(it) }
            } else {
                section.albums.chunked(columns)
            }
            rows.forEach { row ->
                val album = row.firstOrNull()
                if (album != null) {
                    val label = when (folderSortOrder) {
                        "newest", "oldest" -> formatAlbumCatalogDate(
                            latestMediaByAlbum[album.id] ?: 0L,
                            "d MMM yyyy"
                        )
                        "most_items", "fewest_items" -> {
                            val count = albumMediaData.albumCounts[album.id] ?: 0
                            count.toString() + if (count == 1) " item" else " items"
                        }
                        else -> album.name.ifBlank { "Unnamed album" }
                    }
                    result += FastScrollSection(itemIndex = itemIndex, label = label)
                }
                itemIndex += 1 // Each visible album or grid row is one LazyColumn item.
            }
        }
        result
    }

    val activeAlbumToRename = albumToRename
    if (activeAlbumToRename != null && onRenameAlbum != null) {
        val isDuplicateRename = remember(renameText, activeAlbumToRename, albums) {
            hasDuplicateCustomAlbumPath(
                albums = albums,
                name = renameText,
                parentPath = activeAlbumToRename.parentPath,
                excludingAlbumId = activeAlbumToRename.id
            )
        }
        AlertDialog(
            onDismissRequest = { albumToRename = null },
            title = { Text("Rename album") },
            text = {
                EmreTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    label = { Text("New album name") },
                    singleLine = true,
                    isError = isDuplicateRename,
                    supportingText = if (isDuplicateRename) {
                        { Text("An album with this name already exists here.") }
                    } else null,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (renameText.isNotBlank() && !isDuplicateRename) {
                            onRenameAlbum(activeAlbumToRename.id, renameText.trim())
                        }
                        albumToRename = null
                    },
                    enabled = renameText.isNotBlank() && !isDuplicateRename
                ) { Text("Rename") }
            },
            dismissButton = {
                TextButton(onClick = { albumToRename = null }) { Text("Cancel") }
            }
        )
    }

    val activeAlbumToDelete = albumToDelete
    if (activeAlbumToDelete != null && onDeleteAlbum != null) {
        AlertDialog(
            onDismissRequest = { albumToDelete = null },
            title = { Text("Delete album?") },
            text = {
                Text(
                    "Delete \"${activeAlbumToDelete.name}\"? Photos and videos on your device won't be deleted."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteAlbum(activeAlbumToDelete.id)
                        albumToDelete = null
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { albumToDelete = null }) { Text("Cancel") }
            }
        )
    }

    if (albumsPendingBatchDelete.isNotEmpty() && onDeleteAlbum != null) {
        val targets = albumsPendingBatchDelete
        AlertDialog(
            onDismissRequest = { albumsPendingBatchDelete = emptyList() },
            title = { Text("Delete ${targets.size} albums?") },
            text = {
                Text("Photos and videos on your device won't be deleted.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        targets.forEach { onDeleteAlbum(it.id) }
                        albumsPendingBatchDelete = emptyList()
                        selectedAlbumIds = emptySet()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { albumsPendingBatchDelete = emptyList() }) { Text("Cancel") }
            }
        )
    }

    val visibleAlbumIds = remember(sortedAlbums) { sortedAlbums.mapTo(LinkedHashSet()) { it.id } }
    val allVisibleAlbumsSelected = visibleAlbumIds.isNotEmpty() && visibleAlbumIds.all { it in selectedAlbumIds }
    val selectedAlbums = remember(sortedAlbums, selectedAlbumIds) {
        sortedAlbums.filter { it.id in selectedAlbumIds }
    }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
    Column(Modifier.fillMaxSize()) {
        Spacer(Modifier.statusBarsPadding())
        if (selectionMode) {
            CollectionSelectionTopBar(
                selectedCount = selectedAlbumIds.size,
                allSelected = allVisibleAlbumsSelected,
                onClose = { selectedAlbumIds = emptySet() },
                onToggleSelectAll = {
                    selectedAlbumIds = if (allVisibleAlbumsSelected) {
                        selectedAlbumIds - visibleAlbumIds
                    } else {
                        selectedAlbumIds + visibleAlbumIds
                    }
                },
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
            )
        } else {
            CollectionBrowserSearchBar(
                query = searchQuery,
                onQueryChange = { searchQuery = it },
                placeholder = "Search albums…",
                onBack = onBack,
                onOpenViewOptions = onOpenViewOptions,
                focusRequester = searchFocusRequester,
                optionsIcon = Icons.Outlined.MoreVert,
                onAdd = { onCreateAlbum("") },
                addDescription = "New album",
                onAiCreate = onAiCreateAlbum?.let { cb -> { cb("") } },
                aiCreateDescription = "AI create album",
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                    .testTag("album_catalogue_search_bar")
            )
        }

        val hapticFeedback = LocalHapticFeedback.current
        val catalogueListState = rememberLazyListState()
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
            if (sortedAlbums.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(modifier = Modifier.padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Outlined.PhotoAlbum, contentDescription = null, modifier = Modifier.size(52.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(14.dp))
                        Text(
                            if (albums.isEmpty()) "No albums yet" else "No matching albums",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            if (albums.isEmpty()) {
                                "Create an album to collect and organise your favourite photos and videos."
                            } else {
                                "Try another album name or parent folder."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                        Spacer(Modifier.height(18.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (onAiCreateAlbum != null) {
                                OutlinedButton(onClick = { onAiCreateAlbum("") }) {
                                    Icon(Icons.Outlined.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("AI create")
                                }
                            }
                            Button(onClick = { onCreateAlbum("") }) {
                                Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Create album")
                            }
                        }
                    }
                }
            } else {
                Box(Modifier.fillMaxSize()) {
                    LazyColumn(
                    flingBehavior = rememberGalleryFlingBehavior(),
                    state = catalogueListState,
                    modifier = Modifier.fillMaxSize().testTag("album_catalogue_list"),
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        top = 4.dp,
                        bottom = if (selectionMode) 112.dp else 28.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    albumSections.forEachIndexed { sectionIndex, section ->
                        if (section.title != null) {
                            item(key = "album_section_${sectionIndex}_${section.key}") {
                                Text(
                                    section.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 2.dp).basicMarquee(iterations = Int.MAX_VALUE),
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                        if (listViewSelected) {
                            items(section.albums, key = { it.id }) { album ->
                                val isSelected = album.id in selectedAlbumIds
                                AlbumCatalogListCard(
                                    album = album,
                                    cover = albumMediaData.albumPreviews[album.id]?.firstOrNull(),
                                    count = albumMediaData.albumCounts[album.id] ?: 0,
                                    isPinned = album.id in pinnedAlbums,
                                    selected = isSelected,
                                    selectionMode = selectionMode,
                                    onClick = {
                                        if (selectionMode) {
                                            selectedAlbumIds = if (isSelected) selectedAlbumIds - album.id else selectedAlbumIds + album.id
                                        } else {
                                            onOpenAlbum(album)
                                        }
                                    },
                                    onLongClick = {
                                        hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                                        selectedAlbumIds = if (isSelected) selectedAlbumIds - album.id else selectedAlbumIds + album.id
                                    },
                                    onAddPhotos = onAddPhotosToAlbum?.let { cb -> { cb(album) } },
                                    onRename = onRenameAlbum?.let {
                                        {
                                            albumToRename = album
                                            renameText = album.name
                                        }
                                    },
                                    onDelete = onDeleteAlbum?.let { { albumToDelete = album } }
                                )
                            }
                        } else {
                            items(
                                section.albums.chunked(gridColumns.coerceIn(1, 6)),
                                key = { row -> "album_grid_${row.firstOrNull()?.id.orEmpty()}" }
                            ) { row ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    row.forEach { album ->
                                        val isSelected = album.id in selectedAlbumIds
                                        Box(Modifier.weight(1f)) {
                                            AlbumCatalogGridCard(
                                                album = album,
                                                cover = albumMediaData.albumPreviews[album.id]?.firstOrNull(),
                                                count = albumMediaData.albumCounts[album.id] ?: 0,
                                                masonry = gridStyle == "masonry",
                                                isPinned = album.id in pinnedAlbums,
                                                selected = isSelected,
                                                selectionMode = selectionMode,
                                                onClick = {
                                                    if (selectionMode) {
                                                        selectedAlbumIds = if (isSelected) selectedAlbumIds - album.id else selectedAlbumIds + album.id
                                                    } else {
                                                        onOpenAlbum(album)
                                                    }
                                                },
                                                onLongClick = {
                                                    hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                                                    selectedAlbumIds = if (isSelected) selectedAlbumIds - album.id else selectedAlbumIds + album.id
                                                },
                                                onAddPhotos = onAddPhotosToAlbum?.let { cb -> { cb(album) } },
                                                onRename = onRenameAlbum?.let {
                                                    {
                                                        albumToRename = album
                                                        renameText = album.name
                                                    }
                                                },
                                                onDelete = onDeleteAlbum?.let { { albumToDelete = album } }
                                            )
                                        }
                                    }
                                    repeat(gridColumns.coerceIn(1, 6) - row.size) { Spacer(Modifier.weight(1f)) }
                                }
                            }
                        }
                    }
                    }
                    val albumScope = rememberCoroutineScope()
                    val showBackToTop by remember(catalogueListState) {
                        derivedStateOf {
                            catalogueListState.firstVisibleItemIndex > 4 ||
                                catalogueListState.firstVisibleItemScrollOffset > 1200
                        }
                    }
                    HomeFastScrollbar(
                        listState = catalogueListState,
                        topContentPadding = 0.dp,
                        bottomContentPadding = 0.dp,
                        thumbColor = MaterialTheme.colorScheme.primary,
                        sections = scrollbarSections,
                        previewSections = scrollbarPreviewSections
                    )
                    CollectionBackToTopButton(
                        visible = showBackToTop && !selectionMode,
                        onClick = { albumScope.launch { catalogueListState.scrollToItem(0) } }
                    )
                }
            }
        }
    }
    if (selectionMode && selectedAlbums.isNotEmpty()) {
        val singleAlbum = selectedAlbums.singleOrNull()
        val allPinned = selectedAlbums.all { it.id in pinnedAlbums }
        val selectionActions = buildList {
            add(
                CatalogueSelectionAction(
                    label = if (allPinned) "Unpin" else "Pin",
                    icon = Icons.Default.PushPin,
                    testTag = "album_selection_pin",
                    onClick = {
                        val targets = selectedAlbums.map { it.id }
                        val shouldPin = !allPinned
                        albumActionScope.launch {
                            targets.forEach { id ->
                                val currentlyPinned = id in pinnedAlbums
                                if (currentlyPinned != shouldPin) {
                                    prefsRepo.togglePinnedAlbum(id)
                                }
                            }
                        }
                        selectedAlbumIds = emptySet()
                    }
                )
            )
            if (singleAlbum != null && onAddPhotosToAlbum != null) {
                add(
                    CatalogueSelectionAction(
                        label = "Add",
                        icon = Icons.Outlined.Add,
                        testTag = "album_selection_add_photos",
                        onClick = {
                            selectedAlbumIds = emptySet()
                            onAddPhotosToAlbum(singleAlbum)
                        }
                    )
                )
            }
            if (singleAlbum != null && onRenameAlbum != null) {
                add(
                    CatalogueSelectionAction(
                        label = "Rename",
                        icon = Icons.Outlined.Edit,
                        testTag = "album_selection_rename",
                        onClick = {
                            selectedAlbumIds = emptySet()
                            albumToRename = singleAlbum
                            renameText = singleAlbum.name
                        }
                    )
                )
            }
            if (onDeleteAlbum != null) {
                add(
                    CatalogueSelectionAction(
                        label = "Delete",
                        icon = Icons.Outlined.Delete,
                        isDestructive = true,
                        testTag = "album_selection_delete",
                        onClick = {
                            if (singleAlbum != null) {
                                selectedAlbumIds = emptySet()
                                albumToDelete = singleAlbum
                            } else {
                                albumsPendingBatchDelete = selectedAlbums
                            }
                        }
                    )
                )
            }
        }
        CollectionSelectionActionBar(
            actions = selectionActions,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        )
    }
    }
}

internal fun sortAlbumCatalogItems(
    albums: List<CustomAlbum>,
    sortOrder: String,
    latestMediaByAlbum: Map<String, Long>,
    albumCounts: Map<String, Int>
): List<CustomAlbum> {
    val byNameAscending = compareBy<CustomAlbum> { it.name.lowercase(Locale.ROOT) }
        .thenBy { it.parentPath.lowercase(Locale.ROOT) }
        .thenBy { it.id }

    return when (sortOrder) {
        "name_desc" -> albums.sortedWith(
            compareByDescending<CustomAlbum> { it.name.lowercase(Locale.ROOT) }
                .thenBy { it.parentPath.lowercase(Locale.ROOT) }
                .thenBy { it.id }
        )
        "newest" -> albums.sortedWith(
            compareByDescending<CustomAlbum> { latestMediaByAlbum[it.id] ?: 0L }
                .then(byNameAscending)
        )
        "oldest" -> albums.sortedWith(
            compareBy<CustomAlbum> { latestMediaByAlbum[it.id] ?: 0L }
                .then(byNameAscending)
        )
        "most_items" -> albums.sortedWith(
            compareByDescending<CustomAlbum> { albumCounts[it.id] ?: 0 }
                .then(byNameAscending)
        )
        "fewest_items" -> albums.sortedWith(
            compareBy<CustomAlbum> { albumCounts[it.id] ?: 0 }
                .then(byNameAscending)
        )
        "random" -> com.amresalehin.emre.core.catalog.RandomSortOrder.sortByKey(albums) { it.id }
        else -> albums.sortedWith(byNameAscending)
    }
}

/**
 * Builds sections in the order their first album appears in the already-sorted
 * catalogue. Sorting section keys separately would override the selected album
 * sort order and only leave the sort effective inside each section.
 */
internal fun groupAlbumsInDisplayOrder(
    albums: List<CustomAlbum>,
    groupBy: String,
    latestMediaByAlbum: Map<String, Long>
): List<Pair<String, List<CustomAlbum>>> {
    val groups = linkedMapOf<String, MutableList<CustomAlbum>>()
    albums.forEach { album ->
        val key = when (groupBy) {
            "folder" -> album.parentPath.ifBlank { "Albums" }
            "initial" -> album.name.firstOrNull()?.uppercaseChar()?.toString() ?: "#"
            "day" -> formatAlbumCatalogDate(latestMediaByAlbum[album.id] ?: 0L, "yyyy-MM-dd")
            "month" -> formatAlbumCatalogDate(latestMediaByAlbum[album.id] ?: 0L, "yyyy-MM")
            "year" -> formatAlbumCatalogDate(latestMediaByAlbum[album.id] ?: 0L, "yyyy")
            else -> ""
        }
        groups.getOrPut(key) { mutableListOf() }.add(album)
    }
    return groups.map { (key, entries) -> key to entries.toList() }
}

private data class AlbumCatalogSection(
    val key: String,
    val title: String?,
    val albums: List<CustomAlbum>
)

@Composable
private fun AlbumCatalogOverflowMenu(
    onOpen: () -> Unit,
    onAddPhotos: (() -> Unit)?,
    onRename: (() -> Unit)?,
    onDelete: (() -> Unit)?
) {
    if (onAddPhotos == null && onRename == null && onDelete == null) return
    var menuOpen by remember { mutableStateOf(false) }
    Box {
        IconButton(
            onClick = { menuOpen = true },
            modifier = Modifier.size(32.dp)
        ) {
            Icon(
                imageVector = Icons.Outlined.MoreVert,
                contentDescription = "Album options",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
        }
        if (menuOpen) {
            DropdownMenu(
                expanded = true,
                onDismissRequest = { menuOpen = false }
            ) {
                DropdownMenuItem(
                    text = { Text("Open album") },
                    onClick = {
                        menuOpen = false
                        onOpen()
                    },
                    leadingIcon = { Icon(Icons.Default.PhotoLibrary, contentDescription = null) }
                )
                if (onAddPhotos != null) {
                    DropdownMenuItem(
                        text = { Text("Add photos") },
                        onClick = {
                            menuOpen = false
                            onAddPhotos()
                        },
                        leadingIcon = { Icon(Icons.Outlined.Add, contentDescription = null) }
                    )
                }
                if (onRename != null) {
                    DropdownMenuItem(
                        text = { Text("Rename") },
                        onClick = {
                            menuOpen = false
                            onRename()
                        },
                        leadingIcon = { Icon(Icons.Outlined.Edit, contentDescription = null) }
                    )
                }
                if (onDelete != null) {
                    DropdownMenuItem(
                        text = { Text("Delete") },
                        onClick = {
                            menuOpen = false
                            onDelete()
                        },
                        leadingIcon = { Icon(Icons.Outlined.Delete, contentDescription = null) }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AlbumCatalogListCard(
    album: CustomAlbum,
    cover: MediaItem?,
    count: Int,
    isPinned: Boolean = false,
    selected: Boolean = false,
    selectionMode: Boolean = false,
    onClick: () -> Unit,
    onLongClick: () -> Unit = {},
    onAddPhotos: (() -> Unit)? = null,
    onRename: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .testTag("album_catalogue_row_${album.id}"),
        shape = RoundedCornerShape(18.dp),
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
        )
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            AlbumCatalogCover(cover, Modifier.size(76.dp).clip(RoundedCornerShape(12.dp)))
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (isPinned) {
                        Icon(
                            imageVector = Icons.Default.PushPin,
                            contentDescription = "Pinned",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                    Text(album.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false, modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE))
                }
                if (album.parentPath.isNotBlank()) {
                    Text(album.parentPath, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false, modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE))
                }
                Spacer(Modifier.height(4.dp))
                Text(formatItemCount(count), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (selectionMode) {
                Spacer(Modifier.width(8.dp))
                CatalogueSelectionBadge(selected = selected)
            } else if (onAddPhotos != null || onRename != null || onDelete != null) {
                AlbumCatalogOverflowMenu(
                    onOpen = onClick,
                    onAddPhotos = onAddPhotos,
                    onRename = onRename,
                    onDelete = onDelete
                )
            } else {
                Icon(Icons.Default.ChevronRight, contentDescription = "Open album", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AlbumCatalogGridCard(
    album: CustomAlbum,
    cover: MediaItem?,
    count: Int,
    masonry: Boolean,
    isPinned: Boolean = false,
    selected: Boolean = false,
    selectionMode: Boolean = false,
    onClick: () -> Unit,
    onLongClick: () -> Unit = {},
    onAddPhotos: (() -> Unit)? = null,
    onRename: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .testTag("album_catalogue_grid_${album.id}"),
        shape = RoundedCornerShape(16.dp),
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
        )
    ) {
        Column(Modifier.padding(8.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(if (masonry) 0.88f else 1f)
                    .clip(RoundedCornerShape(10.dp))
            ) {
                AlbumCatalogCover(cover, Modifier.fillMaxSize())
                if (selectionMode) {
                    CatalogueSelectionBadge(
                        selected = selected,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp)
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (isPinned) {
                            Icon(
                                imageVector = Icons.Default.PushPin,
                                contentDescription = "Pinned",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(12.dp)
                            )
                        }
                        Text(album.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false, modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE))
                    }
                    Text(formatItemCount(count), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (!selectionMode) {
                    AlbumCatalogOverflowMenu(
                        onOpen = onClick,
                        onAddPhotos = onAddPhotos,
                        onRename = onRename,
                        onDelete = onDelete
                    )
                }
            }
        }
    }
}

@Composable
private fun AlbumCatalogCover(cover: MediaItem?, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
        if (cover != null) {
            AsyncImage(
                model = remember(cover.uri, context) {
                    ThumbnailUtils.buildThumbnailRequest(context, cover.uri, 240, 240)
                },
                contentDescription = "Album cover",
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop
            )
        } else {
            Icon(Icons.Outlined.PhotoAlbum, contentDescription = null, modifier = Modifier.size(28.dp))
        }
    }
}

private val albumCatalogDateFormats = ThreadLocal.withInitial {
    HashMap<String, SimpleDateFormat>()
}

private fun formatAlbumCatalogDate(timestampMillis: Long, pattern: String): String {
    if (timestampMillis <= 0L) return "Unknown date"
    val locale = Locale.getDefault()
    val key = "${locale.toLanguageTag()}|$pattern"
    val formatter = albumCatalogDateFormats.get()!!.getOrPut(key) {
        SimpleDateFormat(pattern, locale)
    }
    return formatter.format(Date(timestampMillis))
}
