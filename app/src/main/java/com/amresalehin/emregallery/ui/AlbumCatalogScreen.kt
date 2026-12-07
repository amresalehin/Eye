package com.amresalehin.emregallery.ui

import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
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
import com.amresalehin.emregallery.data.CustomAlbum
import com.amresalehin.emregallery.data.MediaItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale
import java.text.SimpleDateFormat
import java.util.Date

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
    onOpenAlbum: (CustomAlbum) -> Unit,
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

    val mediaByUri = remember(media) { media.associateBy { it.uri } }
    val latestMediaByAlbum = remember(albums, mediaByUri) {
        albums.associate { album ->
            val latest = album.mediaUris.asSequence()
                .mapNotNull { mediaByUri[it] }
                .maxOfOrNull { item ->
                    if (item.dateTakenMillis > 0L) item.dateTakenMillis
                    else item.dateAddedSeconds * 1_000L
                } ?: 0L
            album.id to latest
        }
    }
    val visibleAlbums = remember(albums, searchQuery) {
        val query = searchQuery.trim()
        if (query.isBlank()) albums else albums.filter { album ->
            album.name.contains(query, ignoreCase = true) ||
                album.parentPath.contains(query, ignoreCase = true) ||
                album.fullPath.contains(query, ignoreCase = true)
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

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Spacer(Modifier.statusBarsPadding())
        CollectionBrowserSearchBar(
            query = searchQuery,
            onQueryChange = { searchQuery = it },
            placeholder = "Search albums…",
            onBack = onBack,
            onOpenViewOptions = onOpenViewOptions,
            focusRequester = searchFocusRequester,
            optionsIcon = Icons.Default.MoreVert,
            onAdd = { onCreateAlbum("") },
            addDescription = "New album",
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                .testTag("album_catalogue_search_bar")
        )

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
                        Icon(Icons.Default.PhotoAlbum, contentDescription = null, modifier = Modifier.size(52.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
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
                        Button(onClick = { onCreateAlbum("") }) {
                            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Create album")
                        }
                    }
                }
            } else {
                Box(Modifier.fillMaxSize()) {
                    LazyColumn(
                    state = catalogueListState,
                    modifier = Modifier.fillMaxSize().testTag("album_catalogue_list"),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 28.dp),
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
                                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 2.dp)
                                )
                            }
                        }
                        if (listViewSelected) {
                            items(section.albums, key = { it.id }) { album ->
                                AlbumCatalogListCard(
                                    album = album,
                                    cover = albumMediaData.albumPreviews[album.id]?.firstOrNull(),
                                    count = albumMediaData.albumCounts[album.id] ?: 0,
                                    onClick = { onOpenAlbum(album) }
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
                                        Box(Modifier.weight(1f)) {
                                            AlbumCatalogGridCard(
                                                album = album,
                                                cover = albumMediaData.albumPreviews[album.id]?.firstOrNull(),
                                                count = albumMediaData.albumCounts[album.id] ?: 0,
                                                masonry = gridStyle == "masonry",
                                                onClick = { onOpenAlbum(album) }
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
                        visible = showBackToTop,
                        onClick = { albumScope.launch { catalogueListState.scrollToItem(0) } }
                    )
                }
            }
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
private fun AlbumCatalogListCard(
    album: CustomAlbum,
    cover: MediaItem?,
    count: Int,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)
            .testTag("album_catalogue_row_${album.id}"),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            AlbumCatalogCover(cover, Modifier.size(76.dp).clip(RoundedCornerShape(12.dp)))
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(album.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (album.parentPath.isNotBlank()) {
                    Text(album.parentPath, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.height(4.dp))
                Text("$count ${if (count == 1) "item" else "items"}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(Icons.Default.ChevronRight, contentDescription = "Open album", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun AlbumCatalogGridCard(
    album: CustomAlbum,
    cover: MediaItem?,
    count: Int,
    masonry: Boolean,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)
            .testTag("album_catalogue_grid_${album.id}"),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
    ) {
        Column(Modifier.padding(8.dp)) {
            AlbumCatalogCover(
                cover,
                Modifier.fillMaxWidth().aspectRatio(if (masonry) 0.88f else 1f).clip(RoundedCornerShape(10.dp))
            )
            Spacer(Modifier.height(8.dp))
            Text(album.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("$count items", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
            Icon(Icons.Default.PhotoAlbum, contentDescription = null, modifier = Modifier.size(28.dp))
        }
    }
}

private fun formatAlbumCatalogDate(timestampMillis: Long, pattern: String): String {
    if (timestampMillis <= 0L) return "Unknown date"
    return SimpleDateFormat(pattern, Locale.getDefault()).format(Date(timestampMillis))
}
