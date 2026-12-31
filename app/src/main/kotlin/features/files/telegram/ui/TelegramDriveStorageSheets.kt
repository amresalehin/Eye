package com.amresalehin.emre.files.telegram
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll

import android.content.Context
import android.os.Environment
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import com.amresalehin.emre.gallery.home.GroupSelectAllCheckbox
import com.amresalehin.emre.gallery.albums.CollectionBackToTopButton
import com.amresalehin.emre.core.ui.EmreTextField
import androidx.compose.runtime.derivedStateOf
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.DriveFileMove
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import com.amresalehin.emre.gallery.home.FastScrollSection
import com.amresalehin.emre.gallery.home.HomeFastGridScrollbar
import com.amresalehin.emre.files.explorer.FileToolScrollableChoicePillRow
import com.amresalehin.emre.gallery.home.rememberGalleryFlingBehavior
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.activity.compose.BackHandler
import com.amresalehin.emre.gallery.albums.CatalogueSelectionAction
import com.amresalehin.emre.gallery.albums.CollectionSelectionActionBar
import com.amresalehin.emre.gallery.albums.CollectionSelectionTopBar
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items as staggeredItems
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import com.amresalehin.emre.core.catalog.RandomSortOrder
import kotlin.math.abs
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.BoxWithConstraints
import com.amresalehin.emre.gallery.home.HomeFastScrollbar
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.layout.fillMaxHeight

internal enum class TelegramMediaFilter(val label: String) {
    ALL("All"),
    PHOTOS("Photos"),
    VIDEOS("Videos")
}

internal enum class TelegramStorageSection(val label: String) {
    OVERVIEW("Overview"),
    TRANSFERS("Transfers"),
    DUPLICATES("Duplicates"),
    LARGE("Large"),
    FREE_UP("Free Up"),
    BACKUP("Backup")
}

internal enum class TelegramMediaGrouping(val label: String) {
    BY_MONTH("By month"),
    FLAT("Flat grid")
}

/**
 * Telefy-style Monthly Photo & Video Timeline Gallery in Emre monochrome style.
 * Filter, columns, grouping, and sort are controlled from `TelegramMediaViewOptionsBottomSheet`.
 */
@Composable
internal fun TelegramMediaTimelineView(
    allFiles: List<TelegramDriveItem.File>,
    gridColumns: Int,
    gridStyle: String = "square",
    listView: Boolean = false,
    mediaFilter: TelegramMediaFilter = TelegramMediaFilter.ALL,
    sortOrder: TelegramSortOrder = TelegramSortOrder.DATE_DESC,
    sortKey: String = "",
    groupByMonth: Boolean = true,
    groupBy: String = "",
    isLoading: Boolean = false,
    selectedIds: Set<Long> = emptySet(),
    liveThumbnailPathsFlow: StateFlow<Map<Int, String>> = EmptyLiveThumbnailPathsFlow,
    liveFileProgressFlow: StateFlow<Map<Int, TelegramLiveFileProgress>> = EmptyLiveFileProgressFlow,
    onRequestThumbnail: (TelegramDriveItem.File) -> Unit = {},
    onCancelThumbnail: (TelegramDriveItem.File) -> Unit = {},
    onOpenFile: (TelegramDriveItem.File) -> Unit,
    onLongPressFile: (TelegramDriveItem.File) -> Unit,
    onToggleGroupSelection: ((List<TelegramDriveItem.File>) -> Unit)? = null,
    listState: LazyListState = rememberLazyListState(),
    mediaGridState: LazyGridState = rememberLazyGridState(),
    staggeredState: LazyStaggeredGridState = rememberLazyStaggeredGridState(),
    mosaicListState: LazyListState = rememberLazyListState()
) {
    val coroutineScope = rememberCoroutineScope()
    val isSelectionMode = selectedIds.isNotEmpty()
    val safeColumns = gridColumns.coerceIn(1, 6)
    val effectiveStyle = when (gridStyle.trim().lowercase()) {
        "masonry" -> "masonry"
        "mosaic" -> "mosaic"
        else -> "square"
    }
    val effectiveSortKey = sortKey.ifBlank {
        when (sortOrder) {
            TelegramSortOrder.DATE_DESC -> "date_taken_desc"
            TelegramSortOrder.DATE_ASC -> "date_taken_asc"
            TelegramSortOrder.NAME_ASC -> "name_asc"
            TelegramSortOrder.NAME_DESC -> "name_desc"
            TelegramSortOrder.SIZE_DESC -> "size_desc"
            TelegramSortOrder.SIZE_ASC -> "size_asc"
        }
    }
    val effectiveGroupBy = groupBy.ifBlank { if (groupByMonth) "month" else "none" }
        .trim().lowercase()
    val dayFormatter = remember { SimpleDateFormat("MMM d, yyyy", Locale.getDefault()) }
    val monthFormatter = remember { SimpleDateFormat("MMMM yyyy", Locale.getDefault()) }
    val yearFormatter = remember { SimpleDateFormat("yyyy", Locale.getDefault()) }
    val shuffleVersion by RandomSortOrder.seed.collectAsState()

    val filteredMedia = remember(allFiles, mediaFilter, effectiveSortKey, shuffleVersion) {
        val filtered = allFiles.filter { file ->
            when (mediaFilter) {
                TelegramMediaFilter.ALL -> file.isMedia
                TelegramMediaFilter.PHOTOS -> file.isImage
                TelegramMediaFilter.VIDEOS -> file.isVideo
            }
        }
        when {
            RandomSortOrder.isRandom(effectiveSortKey) -> filtered.sortedBy {
                RandomSortOrder.hashKey("${it.parentChatId}_${it.id}", shuffleVersion)
            }
            effectiveSortKey == "date_taken_asc" || effectiveSortKey == "date_added_asc" -> filtered.sortedBy { it.createdAt }
            effectiveSortKey == "size_desc" -> filtered.sortedByDescending { it.size }
            effectiveSortKey == "size_asc" -> filtered.sortedBy { it.size }
            effectiveSortKey == "name_asc" -> filtered.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
            effectiveSortKey == "name_desc" -> filtered.sortedWith(compareByDescending(String.CASE_INSENSITIVE_ORDER) { it.name })
            else -> filtered.sortedByDescending { it.createdAt }
        }
    }

    val showGroupHeaders = effectiveGroupBy != "none" && !RandomSortOrder.isRandom(effectiveSortKey)
    val groupedMedia = remember(filteredMedia, showGroupHeaders, effectiveGroupBy) {
        if (!showGroupHeaders) {
            emptyList()
        } else {
            val map = linkedMapOf<String, MutableList<TelegramDriveItem.File>>()
            filteredMedia.forEach { file ->
                val label = when (effectiveGroupBy) {
                    "day" -> if (file.createdAt > 0L) dayFormatter.format(Date(file.createdAt)) else "Earlier"
                    "year" -> if (file.createdAt > 0L) yearFormatter.format(Date(file.createdAt)) else "Earlier"
                    "initial" -> {
                        val first = file.name.trim().firstOrNull()?.uppercaseChar()
                        if (first != null && first.isLetter()) first.toString() else "#"
                    }
                    else -> if (file.createdAt > 0L) monthFormatter.format(Date(file.createdAt)) else "Earlier"
                }
                map.getOrPut(label) { mutableListOf() }.add(file)
            }
            map.entries.toList()
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        if (filteredMedia.isEmpty()) {
            if (isLoading) {
                Box(modifier = Modifier.fillMaxSize())
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = when (mediaFilter) {
                            TelegramMediaFilter.ALL -> "No cloud media yet"
                            TelegramMediaFilter.PHOTOS -> "No cloud photos yet"
                            TelegramMediaFilter.VIDEOS -> "No cloud videos yet"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            }
        } else if (listView) {
            LazyColumn(
                state = listState,
                flingBehavior = rememberGalleryFlingBehavior(),
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 112.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                if (showGroupHeaders) {
                    groupedMedia.forEach { (groupLabel, itemsInGroup) ->
                        item(key = "lhdr_$groupLabel") {
                            val allGroupSelected = remember(itemsInGroup, selectedIds) {
                                itemsInGroup.isNotEmpty() && itemsInGroup.all { it.id in selectedIds }
                            }
                            TelegramMediaGroupHeader(
                                label = groupLabel,
                                count = itemsInGroup.size,
                                allSelected = allGroupSelected,
                                onToggleSelectGroup = onToggleGroupSelection?.let { toggle -> { toggle(itemsInGroup) } }
                            )
                        }
                        items(itemsInGroup, key = { "ll_${it.parentChatId}_${it.id}" }) { file ->
                            TelegramMediaListRow(
                                file = file,
                                selected = file.id in selectedIds,
                                selectionMode = isSelectionMode,
                                dateText = if (file.createdAt > 0L) dayFormatter.format(Date(file.createdAt)) else "",
                                liveThumbnailPathsFlow = liveThumbnailPathsFlow,
                                liveFileProgressFlow = liveFileProgressFlow,
                                onRequestThumbnail = onRequestThumbnail,
                                onCancelThumbnail = onCancelThumbnail,
                                onOpenFile = onOpenFile,
                                onLongPressFile = onLongPressFile
                            )
                        }
                    }
                } else {
                    items(filteredMedia, key = { "ll_${it.parentChatId}_${it.id}" }) { file ->
                        TelegramMediaListRow(
                            file = file,
                            selected = file.id in selectedIds,
                            selectionMode = isSelectionMode,
                            dateText = if (file.createdAt > 0L) dayFormatter.format(Date(file.createdAt)) else "",
                            liveThumbnailPathsFlow = liveThumbnailPathsFlow,
                            liveFileProgressFlow = liveFileProgressFlow,
                            onRequestThumbnail = onRequestThumbnail,
                            onCancelThumbnail = onCancelThumbnail,
                            onOpenFile = onOpenFile,
                            onLongPressFile = onLongPressFile
                        )
                    }
                }
            }
            val listSections = remember(groupedMedia, showGroupHeaders) {
                if (!showGroupHeaders) emptyList()
                else {
                    val out = ArrayList<FastScrollSection>(groupedMedia.size)
                    var idx = 0
                    groupedMedia.forEach { (label, groupItems) ->
                        out += FastScrollSection(itemIndex = idx, label = label)
                        idx += 1 + groupItems.size
                    }
                    out
                }
            }
            HomeFastScrollbar(
                listState = listState,
                topContentPadding = 6.dp,
                bottomContentPadding = 112.dp,
                sections = listSections,
                previewSections = listSections,
                thumbColor = MaterialTheme.colorScheme.primary
            )
            val showListBackToTop by remember(listState) {
                derivedStateOf { listState.firstVisibleItemIndex > 2 }
            }
            CollectionBackToTopButton(
                visible = showListBackToTop,
                onClick = { coroutineScope.launch { listState.scrollToItem(0) } },
                bottomPadding = 96.dp
            )
        } else if (effectiveStyle == "masonry") {
            val masonryRatios = remember { listOf(0.72f, 0.90f, 1.0f, 1.35f) }
            LazyVerticalStaggeredGrid(
                state = staggeredState,
                columns = StaggeredGridCells.Fixed(safeColumns),
                flingBehavior = rememberGalleryFlingBehavior(),
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 112.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalItemSpacing = 4.dp,
                modifier = Modifier.fillMaxSize()
            ) {
                if (showGroupHeaders) {
                    groupedMedia.forEach { (groupLabel, itemsInGroup) ->
                        item(
                            key = "mhdr_$groupLabel",
                            span = StaggeredGridItemSpan.FullLine
                        ) {
                            val allGroupSelected = remember(itemsInGroup, selectedIds) {
                                itemsInGroup.isNotEmpty() && itemsInGroup.all { it.id in selectedIds }
                            }
                            TelegramMediaGroupHeader(
                                label = groupLabel,
                                count = itemsInGroup.size,
                                allSelected = allGroupSelected,
                                onToggleSelectGroup = onToggleGroupSelection?.let { toggle -> { toggle(itemsInGroup) } }
                            )
                        }
                        staggeredItems(itemsInGroup, key = { "ms_${it.parentChatId}_${it.id}" }) { file ->
                            val ratio = masonryRatios[abs(file.id.hashCode()) % masonryRatios.size]
                            TelegramMediaGridTile(
                                file = file,
                                aspectRatio = ratio,
                                selected = file.id in selectedIds,
                                selectionMode = isSelectionMode,
                                liveThumbnailPathsFlow = liveThumbnailPathsFlow,
                                liveFileProgressFlow = liveFileProgressFlow,
                                onRequestThumbnail = onRequestThumbnail,
                                onCancelThumbnail = onCancelThumbnail,
                                onOpenFile = onOpenFile,
                                onLongPressFile = onLongPressFile
                            )
                        }
                    }
                } else {
                    staggeredItems(filteredMedia, key = { "ms_${it.parentChatId}_${it.id}" }) { file ->
                        val ratio = masonryRatios[abs(file.id.hashCode()) % masonryRatios.size]
                        TelegramMediaGridTile(
                            file = file,
                            aspectRatio = ratio,
                            selected = file.id in selectedIds,
                            selectionMode = isSelectionMode,
                            liveThumbnailPathsFlow = liveThumbnailPathsFlow,
                            liveFileProgressFlow = liveFileProgressFlow,
                            onRequestThumbnail = onRequestThumbnail,
                            onCancelThumbnail = onCancelThumbnail,
                            onOpenFile = onOpenFile,
                            onLongPressFile = onLongPressFile
                        )
                    }
                }
            }
            val showMasonryBackToTop by remember(staggeredState) {
                derivedStateOf { staggeredState.firstVisibleItemIndex > 2 }
            }
            CollectionBackToTopButton(
                visible = showMasonryBackToTop,
                onClick = { coroutineScope.launch { staggeredState.scrollToItem(0) } },
                bottomPadding = 96.dp
            )
        } else {
            val mediaSections = remember(groupedMedia, filteredMedia, showGroupHeaders, effectiveSortKey) {
                if (showGroupHeaders) {
                    val list = ArrayList<FastScrollSection>(groupedMedia.size)
                    var idx = 0
                    groupedMedia.forEach { (label, itemsInGroup) ->
                        list += FastScrollSection(itemIndex = idx, label = label)
                        idx += 1 + itemsInGroup.size
                    }
                    list
                } else {
                    val list = ArrayList<FastScrollSection>()
                    var lastLabel: String? = null
                    filteredMedia.forEachIndexed { index, file ->
                        val label = when {
                            effectiveSortKey.startsWith("name") -> {
                                val first = file.name.trim().firstOrNull()?.uppercaseChar()
                                if (first != null && first.isLetter()) first.toString() else "#"
                            }
                            effectiveSortKey.startsWith("size") ->
                                TelegramDriveFileUtils.formatSize(file.size)
                            else -> if (file.createdAt > 0L) monthFormatter.format(Date(file.createdAt)) else "Earlier"
                        }
                        if (label != lastLabel) {
                            list += FastScrollSection(itemIndex = index, label = label)
                            lastLabel = label
                        }
                    }
                    list
                }
            }
            if (effectiveStyle == "mosaic") {
                val mosaicSections = remember(groupedMedia, showGroupHeaders, safeColumns) {
                    if (!showGroupHeaders) emptyList()
                    else {
                        val out = ArrayList<FastScrollSection>(groupedMedia.size)
                        var idx = 0
                        groupedMedia.forEach { (label, groupItems) ->
                            out += FastScrollSection(itemIndex = idx, label = label)
                            idx += 1 + groupItems.chunked(safeColumns).size
                        }
                        out
                    }
                }
                BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                    val containerWidth = (maxWidth - 24.dp).coerceAtLeast(120.dp)
                    LazyColumn(
                        state = mosaicListState,
                        flingBehavior = rememberGalleryFlingBehavior(),
                        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 112.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        if (showGroupHeaders) {
                            groupedMedia.forEach { (groupLabel, itemsInGroup) ->
                                item(key = "qhdr_$groupLabel") {
                                    val allGroupSelected = remember(itemsInGroup, selectedIds) {
                                itemsInGroup.isNotEmpty() && itemsInGroup.all { it.id in selectedIds }
                            }
                            TelegramMediaGroupHeader(
                                label = groupLabel,
                                count = itemsInGroup.size,
                                allSelected = allGroupSelected,
                                onToggleSelectGroup = onToggleGroupSelection?.let { toggle -> { toggle(itemsInGroup) } }
                            )
                                }
                                val rows = itemsInGroup.chunked(safeColumns)
                                items(rows.size, key = { r -> "qrow_${groupLabel}_$r" }) { r ->
                                    val rowItems = rows[r]
                                    val aspects = telegramMosaicAspectRatios(rowItems, r)
                                    val rowH = telegramMosaicRowHeight(containerWidth, rowItems.size, aspects)
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(rowH),
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        rowItems.forEachIndexed { i, file ->
                                            TelegramMediaGridTile(
                                                file = file,
                                                aspectRatio = aspects[i],
                                                selected = file.id in selectedIds,
                                                selectionMode = isSelectionMode,
                                                liveThumbnailPathsFlow = liveThumbnailPathsFlow,
                                                liveFileProgressFlow = liveFileProgressFlow,
                                                onRequestThumbnail = onRequestThumbnail,
                                                onCancelThumbnail = onCancelThumbnail,
                                                onOpenFile = onOpenFile,
                                                onLongPressFile = onLongPressFile,
                                                fillHeight = true,
                                                modifier = Modifier
                                                    .weight(aspects[i])
                                                    .fillMaxHeight()
                                            )
                                        }
                                    }
                                }
                            }
                        } else {
                            val rows = filteredMedia.chunked(safeColumns)
                            items(rows.size, key = { r -> "qrow_flat_$r" }) { r ->
                                val rowItems = rows[r]
                                val aspects = telegramMosaicAspectRatios(rowItems, r)
                                val rowH = telegramMosaicRowHeight(containerWidth, rowItems.size, aspects)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(rowH),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    rowItems.forEachIndexed { i, file ->
                                        TelegramMediaGridTile(
                                            file = file,
                                            aspectRatio = aspects[i],
                                            selected = file.id in selectedIds,
                                            selectionMode = isSelectionMode,
                                            liveThumbnailPathsFlow = liveThumbnailPathsFlow,
                                            liveFileProgressFlow = liveFileProgressFlow,
                                            onRequestThumbnail = onRequestThumbnail,
                                            onCancelThumbnail = onCancelThumbnail,
                                            onOpenFile = onOpenFile,
                                            onLongPressFile = onLongPressFile,
                                            fillHeight = true,
                                            modifier = Modifier
                                                .weight(aspects[i])
                                                .fillMaxHeight()
                                        )
                                    }
                                }
                            }
                        }
                    }
                    HomeFastScrollbar(
                        listState = mosaicListState,
                        topContentPadding = 6.dp,
                        bottomContentPadding = 112.dp,
                        sections = mosaicSections,
                        previewSections = mosaicSections,
                        thumbColor = MaterialTheme.colorScheme.primary
                    )
                    val showMosaicBackToTop by remember(mosaicListState) {
                        derivedStateOf { mosaicListState.firstVisibleItemIndex > 2 }
                    }
                    CollectionBackToTopButton(
                        visible = showMosaicBackToTop,
                        onClick = { coroutineScope.launch { mosaicListState.scrollToItem(0) } },
                        bottomPadding = 96.dp
                    )
                }
            } else {
                LazyVerticalGrid(
                    state = mediaGridState,
                    columns = GridCells.Fixed(safeColumns),
                    flingBehavior = rememberGalleryFlingBehavior(),
                    contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 112.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    if (showGroupHeaders) {
                        groupedMedia.forEach { (groupLabel, itemsInGroup) ->
                            item(
                                key = "hdr_$groupLabel",
                                span = { GridItemSpan(maxLineSpan) }
                            ) {
                                val allGroupSelected = remember(itemsInGroup, selectedIds) {
                                itemsInGroup.isNotEmpty() && itemsInGroup.all { it.id in selectedIds }
                            }
                            TelegramMediaGroupHeader(
                                label = groupLabel,
                                count = itemsInGroup.size,
                                allSelected = allGroupSelected,
                                onToggleSelectGroup = onToggleGroupSelection?.let { toggle -> { toggle(itemsInGroup) } }
                            )
                            }
                            items(
                                count = itemsInGroup.size,
                                key = { idx -> "tl_${itemsInGroup[idx].parentChatId}_${itemsInGroup[idx].id}" }
                            ) { idx ->
                                val file = itemsInGroup[idx]
                                TelegramMediaGridTile(
                                    file = file,
                                    aspectRatio = 1f,
                                    selected = file.id in selectedIds,
                                    selectionMode = isSelectionMode,
                                    liveThumbnailPathsFlow = liveThumbnailPathsFlow,
                                    liveFileProgressFlow = liveFileProgressFlow,
                                    onRequestThumbnail = onRequestThumbnail,
                                    onCancelThumbnail = onCancelThumbnail,
                                    onOpenFile = onOpenFile,
                                    onLongPressFile = onLongPressFile
                                )
                            }
                        }
                    } else {
                        items(
                            count = filteredMedia.size,
                            key = { idx -> "tl_${filteredMedia[idx].parentChatId}_${filteredMedia[idx].id}" }
                        ) { idx ->
                            val file = filteredMedia[idx]
                            TelegramMediaGridTile(
                                file = file,
                                aspectRatio = 1f,
                                selected = file.id in selectedIds,
                                selectionMode = isSelectionMode,
                                liveThumbnailPathsFlow = liveThumbnailPathsFlow,
                                liveFileProgressFlow = liveFileProgressFlow,
                                onRequestThumbnail = onRequestThumbnail,
                                onCancelThumbnail = onCancelThumbnail,
                                onOpenFile = onOpenFile,
                                onLongPressFile = onLongPressFile
                            )
                        }
                    }
                }
                HomeFastGridScrollbar(
                    gridState = mediaGridState,
                    thumbColor = MaterialTheme.colorScheme.primary,
                    sections = mediaSections,
                    previewSections = mediaSections
                )
                val showGridBackToTop by remember(mediaGridState) {
                    derivedStateOf { mediaGridState.firstVisibleItemIndex > 2 }
                }
                CollectionBackToTopButton(
                    visible = showGridBackToTop,
                    onClick = { coroutineScope.launch { mediaGridState.scrollToItem(0) } },
                    bottomPadding = 96.dp
                )
            }
        }
    }
}

@Composable
private fun TelegramMediaGroupHeader(
    label: String,
    count: Int,
    allSelected: Boolean = false,
    onToggleSelectGroup: (() -> Unit)? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (onToggleSelectGroup != null) {
            GroupSelectAllCheckbox(
                allSelected = allSelected,
                contentDescription = if (allSelected) "Deselect all in $label" else "Select all in $label",
                onClick = onToggleSelectGroup
            )
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text = label,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier
                .weight(1f)
                .basicMarquee(iterations = Int.MAX_VALUE)
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = "$count",
            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TelegramMediaListRow(
    file: TelegramDriveItem.File,
    selected: Boolean,
    selectionMode: Boolean,
    dateText: String,
    liveThumbnailPathsFlow: StateFlow<Map<Int, String>>,
    liveFileProgressFlow: StateFlow<Map<Int, TelegramLiveFileProgress>>,
    onRequestThumbnail: (TelegramDriveItem.File) -> Unit,
    onCancelThumbnail: (TelegramDriveItem.File) -> Unit,
    onOpenFile: (TelegramDriveItem.File) -> Unit,
    onLongPressFile: (TelegramDriveItem.File) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (selected) MaterialTheme.colorScheme.surfaceContainerHighest else MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .combinedClickable(
                onClick = { if (selectionMode) onLongPressFile(file) else onOpenFile(file) },
                onLongClick = { onLongPressFile(file) }
            )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                contentAlignment = Alignment.Center
            ) {
                TelegramFileThumbnail(
                    item = file,
                    onRequestThumbnail = onRequestThumbnail,
                    liveThumbnailPathsFlow = liveThumbnailPathsFlow,
                    liveFileProgressFlow = liveFileProgressFlow,
                    onCancelThumbnail = onCancelThumbnail,
                    decodeSizePx = 160,
                    iconSize = 22.dp,
                    modifier = Modifier.fillMaxSize()
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = file.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                )
                val meta = listOfNotNull(
                    if (file.isVideo) "Video" else "Photo",
                    TelegramDriveFileUtils.formatSize(file.size),
                    dateText.takeIf { it.isNotBlank() }
                ).joinToString(" · ")
                Text(
                    text = meta,
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
            if (selectionMode) {
                Icon(
                    imageVector = if (selected) Icons.Filled.CheckCircle else Icons.Outlined.CheckCircle,
                    contentDescription = null,
                    tint = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
private fun telegramMosaicAspectRatios(
    items: List<TelegramDriveItem.File>,
    rowIndex: Int
): List<Float> = items.mapIndexed { index, item ->
    when ((item.id.hashCode() + rowIndex + index).mod(4)) {
        0 -> 0.72f
        1 -> 0.9f
        2 -> 1.0f
        else -> 1.35f
    }
}

private fun telegramMosaicRowHeight(
    containerWidth: Dp,
    itemCount: Int,
    aspectRatios: List<Float>
): Dp {
    val totalGap = 4.dp * (itemCount - 1).coerceAtLeast(0)
    val aspectSum = aspectRatios.sum().coerceAtLeast(0.1f)
    return ((containerWidth - totalGap) / aspectSum).coerceIn(72.dp, 220.dp)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TelegramMediaGridTile(
    file: TelegramDriveItem.File,
    selected: Boolean,
    selectionMode: Boolean,
    liveThumbnailPathsFlow: StateFlow<Map<Int, String>>,
    liveFileProgressFlow: StateFlow<Map<Int, TelegramLiveFileProgress>>,
    onRequestThumbnail: (TelegramDriveItem.File) -> Unit,
    onCancelThumbnail: (TelegramDriveItem.File) -> Unit,
    onOpenFile: (TelegramDriveItem.File) -> Unit,
    onLongPressFile: (TelegramDriveItem.File) -> Unit,
    aspectRatio: Float = 1f,
    fillHeight: Boolean = false,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .then(if (fillHeight) Modifier else Modifier.aspectRatio(aspectRatio))
            .clip(RoundedCornerShape(6.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .then(
                if (selected) Modifier.border(2.dp, MaterialTheme.colorScheme.onSurface, RoundedCornerShape(6.dp))
                else Modifier
            )
            .combinedClickable(
                onClick = { if (selectionMode) onLongPressFile(file) else onOpenFile(file) },
                onLongClick = { onLongPressFile(file) }
            ),
        contentAlignment = Alignment.Center
    ) {
        TelegramFileThumbnail(
            item = file,
            onRequestThumbnail = onRequestThumbnail,
            liveThumbnailPathsFlow = liveThumbnailPathsFlow,
            liveFileProgressFlow = liveFileProgressFlow,
            onCancelThumbnail = onCancelThumbnail,
            decodeSizePx = 224,
            iconSize = 26.dp,
            modifier = Modifier.fillMaxSize()
        )

        if (file.isVideo) {
            Surface(
                shape = CircleShape,
                color = Color.Black.copy(alpha = 0.62f),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(5.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.PlayArrow,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(12.dp)
                    )
                    Text(
                        text = TelegramDriveFileUtils.formatSize(file.size),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White
                    )
                }
            }
        }

        if (selectionMode) {
            Surface(
                shape = CircleShape,
                color = if (selected) MaterialTheme.colorScheme.inverseSurface else Color.Black.copy(alpha = 0.45f),
                border = if (selected) null else BorderStroke(1.5.dp, Color.White.copy(alpha = 0.85f)),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .size(22.dp)
            ) {
                if (selected) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Outlined.Check,
                            contentDescription = "Selected",
                            tint = MaterialTheme.colorScheme.inverseOnSurface,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }
        }
    }
}

/**
 * Telefy-style Storage Manager, Cleaner, Transfers, Duplicates, Large Files,
 * Free Up Space, and One-Tap Phone Backup tab in Emre monochrome design.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun TelegramStorageTabView(
    repository: TelegramDriveRepository,
    transferRepository: TelegramTransferRepository,
    transfers: List<TelegramTransferInfo>,
    selectedIds: Set<Long> = emptySet(),
    onToggleSelectFile: (TelegramDriveItem.File) -> Unit = {},
    onJumpToCategory: (TelegramFileFilter) -> Unit,
    onOpenFile: (TelegramDriveItem.File) -> Unit,
    onPickBackupFolder: () -> Unit,
    onMessage: (String) -> Unit
) {
    val isSelectionMode = selectedIds.isNotEmpty()
    val scope = rememberCoroutineScope()
    var activeSection by remember { mutableStateOf(TelegramStorageSection.OVERVIEW) }
    var showSmartDupCleanup by remember { mutableStateOf(false) }

    val totalCloudBytes by repository.observeTotalCloudStorageUsed().collectAsState(initial = 0L)
    val chatStorageStats = remember(totalCloudBytes, activeSection) {
        if (activeSection == TelegramStorageSection.OVERVIEW) repository.getChatStorageStats() else emptyList()
    }
    val linkedChatsList by repository.telegramChats.collectAsState()
    val linkedChatsMap = remember(linkedChatsList) { linkedChatsList.associateBy { it.chatId } }
    val transferSpeeds by transferRepository.transferSpeeds.collectAsState()
    val typeStats by repository.observeCloudFileTypeStats().collectAsState(initial = emptyList())
    val duplicates by repository.observeCloudDuplicates().collectAsState(initial = emptyList())
    val largeFiles by repository.observeLargeCloudFiles().collectAsState(initial = emptyList())
    val backupFolders by repository.backupFolders.collectAsState()
    val autoBackupEnabled by repository.autoBackupEnabled.collectAsState()
    val backupWifiOnly by repository.backupWifiOnly.collectAsState()
    val freeUpAfterUpload by repository.freeUpSpaceAfterUpload.collectAsState()
    val backedUpCount by repository.observeBackedUpFileCount().collectAsState(initial = 0)
    val scopedCacheBytes by repository.observeScopedCacheSize().collectAsState(initial = 0L)

    var reclaimableFiles by remember { mutableStateOf<List<TelegramBackedUpFile>>(emptyList()) }
    var scanningReclaimable by remember { mutableStateOf(false) }

    LaunchedEffect(activeSection, backedUpCount) {
        if (activeSection == TelegramStorageSection.FREE_UP) {
            scanningReclaimable = true
            reclaimableFiles = withContext(Dispatchers.IO) { repository.scanReclaimableLocalFiles() }
            scanningReclaimable = false
        }
    }

    val activeTransfersCount = remember(transfers) {
        transfers.count { !TelegramTransferStatus.isTerminal(it.status) }
    }

    var storagePillsVisible by remember { mutableStateOf(true) }
    LaunchedEffect(activeSection) {
        storagePillsVisible = true
    }
    val storageScrollConnection = remember {
        object : NestedScrollConnection {
            private var accumulatedDy = 0f
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                val dy = available.y
                if (dy < -1f) {
                    accumulatedDy = if (accumulatedDy < 0f) accumulatedDy + dy else dy
                    if (accumulatedDy < -36f && storagePillsVisible) {
                        storagePillsVisible = false
                        accumulatedDy = 0f
                    }
                } else if (dy > 1f) {
                    accumulatedDy = if (accumulatedDy > 0f) accumulatedDy + dy else dy
                    if (accumulatedDy > 20f && !storagePillsVisible) {
                        storagePillsVisible = true
                        accumulatedDy = 0f
                    }
                }
                return Offset.Zero
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(storageScrollConnection)
    ) {
        AnimatedVisibility(
            visible = storagePillsVisible,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
            ) {
                FileToolScrollableChoicePillRow(
                    options = TelegramStorageSection.entries,
                    selectedOption = activeSection,
                    labelFor = { sec ->
                        when {
                            sec == TelegramStorageSection.TRANSFERS && activeTransfersCount > 0 ->
                                "${sec.label} ($activeTransfersCount)"
                            sec == TelegramStorageSection.DUPLICATES && duplicates.isNotEmpty() ->
                                "${sec.label} (${duplicates.size})"
                            else -> sec.label
                        }
                    },
                    onSelect = { activeSection = it }
                )
            }
        }

        when (activeSection) {
            TelegramStorageSection.OVERVIEW -> {
                LazyColumn(
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 112.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    item {
                        SettingsSectionCard(title = "Cloud Storage") {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.Bottom
                            ) {
                                Text(
                                    text = TelegramDriveFileUtils.formatSize(totalCloudBytes),
                                    style = MaterialTheme.typography.headlineSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "${typeStats.sumOf { it.count }} files",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Spacer(Modifier.height(10.dp))
                            if (typeStats.isEmpty()) {
                                Text(
                                    text = "No cloud files indexed yet",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                val denom = totalCloudBytes.coerceAtLeast(1L).toFloat()
                                typeStats.forEach { stat ->
                                    val filterTarget = when (stat.category) {
                                        "Photos" -> TelegramFileFilter.PHOTOS
                                        "Videos" -> TelegramFileFilter.VIDEOS
                                        "Audio" -> TelegramFileFilter.AUDIO
                                        "Documents" -> TelegramFileFilter.DOCUMENTS
                                        "APKs" -> TelegramFileFilter.APKS
                                        "Archives" -> TelegramFileFilter.ARCHIVES
                                        else -> TelegramFileFilter.ALL
                                    }
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(10.dp))
                                            .clickable { onJumpToCategory(filterTarget) }
                                            .padding(vertical = 6.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(
                                                text = "${stat.category} (${stat.count})",
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.Medium
                                            )
                                            Text(
                                                text = TelegramDriveFileUtils.formatSize(stat.totalSize),
                                                style = MaterialTheme.typography.labelMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        Spacer(Modifier.height(4.dp))
                                        LinearProgressIndicator(
                                            progress = { (stat.totalSize.toFloat() / denom).coerceIn(0.02f, 1f) },
                                            color = MaterialTheme.colorScheme.onSurface,
                                            trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(5.dp)
                                                .clip(CircleShape)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (chatStorageStats.isNotEmpty()) {
                        item {
                            val maxChatBytes = chatStorageStats.maxOfOrNull { it.cloudBytes }?.coerceAtLeast(1L) ?: 1L
                            SettingsSectionCard(title = "Storage by Chat") {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    chatStorageStats.take(8).forEach { stat ->
                                        val title = linkedChatsMap[stat.chatId]?.title ?: stat.chatTitle
                                        val fraction = (stat.cloudBytes.toFloat() / maxChatBytes.toFloat()).coerceIn(0.04f, 1f)
                                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    text = title,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    fontWeight = FontWeight.Medium,
                                                    maxLines = 1,
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .basicMarquee(iterations = Int.MAX_VALUE)
                                                )
                                                Text(
                                                    text = "${stat.fileCount} · ${TelegramDriveFileUtils.formatSize(stat.cloudBytes)}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .height(6.dp)
                                                    .clip(RoundedCornerShape(3.dp))
                                                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxWidth(fraction)
                                                        .height(6.dp)
                                                        .clip(RoundedCornerShape(3.dp))
                                                        .background(MaterialTheme.colorScheme.onSurface)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    item {
                        SettingsSectionCard(title = "Local Cache") {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column {
                                    Text(
                                        text = TelegramDriveFileUtils.formatSize(scopedCacheBytes),
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = "Scoped Telegram Drive cache",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                MonochromePill(
                                    label = "Clean",
                                    selected = true,
                                    onClick = {
                                        repository.clearScopedCache(clearMedia = true, clearThumbnails = true) {
                                            onMessage("Telegram Drive cache cleared")
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            }

            TelegramStorageSection.TRANSFERS -> {
                val parallelLimit by transferRepository.parallelTransferLimit.collectAsState()
                LazyColumn(
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 112.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    item(key = "transfers_controls_hdr") {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "Parallel",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    TelegramTransferRepository.PARALLEL_LIMIT_OPTIONS.forEach { limit ->
                                        MonochromePill(
                                            label = "$limit",
                                            selected = parallelLimit == limit,
                                            onClick = {
                                                transferRepository.setParallelTransferLimit(limit)
                                                onMessage("Parallel transfers: $limit")
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                    if (transfers.any { TelegramTransferStatus.isTerminal(it.status) }) {
                        item(key = "transfers_clear_finished") {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End
                            ) {
                                MonochromePill(
                                    label = "Clear finished",
                                    selected = false,
                                    onClick = { transferRepository.clearCompleted() }
                                )
                            }
                        }
                    }
                    if (transfers.isEmpty()) {
                        item(key = "transfers_empty") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 48.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "No transfers",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    } else {
                        items(transfers, key = { it.remoteUniqueId }) { transfer ->
                            val isActive = !TelegramTransferStatus.isTerminal(transfer.status)
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = transfer.fileName,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            modifier = Modifier
                                                .weight(1f)
                                                .basicMarquee(iterations = Int.MAX_VALUE)
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            text = transfer.status,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    if (isActive) {
                                        LinearProgressIndicator(
                                            progress = { transfer.progress.coerceIn(0f, 1f) },
                                            color = MaterialTheme.colorScheme.onSurface,
                                            trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(4.dp)
                                                .clip(CircleShape)
                                        )
                                    }
                                    val speedInfo = transferSpeeds[transfer.remoteUniqueId]
                                    val speedSuffix = if (isActive && speedInfo != null && speedInfo.bytesPerSec > 0L) {
                                        val speedStr = "${TelegramDriveFileUtils.formatSize(speedInfo.bytesPerSec)}/s"
                                        val etaStr = when {
                                            speedInfo.etaSeconds < 0L -> ""
                                            speedInfo.etaSeconds < 60L -> " · ${speedInfo.etaSeconds}s"
                                            else -> " · ${speedInfo.etaSeconds / 60L}m ${speedInfo.etaSeconds % 60L}s"
                                        }
                                        " · $speedStr$etaStr"
                                    } else {
                                        ""
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "${if (transfer.isDownload) "Download" else "Upload"} · ${TelegramDriveFileUtils.formatSize(transfer.totalSize)}$speedSuffix",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                            if (TelegramTransferStatus.isPaused(transfer.status)) {
                                                TextButton(onClick = { transferRepository.resumeTransfer(transfer.remoteUniqueId) }) {
                                                    Text("Resume")
                                                }
                                            } else if (isActive) {
                                                TextButton(onClick = { transferRepository.pauseTransfer(transfer.remoteUniqueId) }) {
                                                    Text("Pause")
                                                }
                                            } else if (TelegramTransferStatus.isFailed(transfer.status)) {
                                                TextButton(onClick = { transferRepository.retryTransfer(transfer.remoteUniqueId) }) {
                                                    Text("Retry")
                                                }
                                            }
                                            if (isActive) {
                                                TextButton(onClick = { transferRepository.cancelTransfer(transfer.remoteUniqueId) }) {
                                                    Text("Cancel")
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

            TelegramStorageSection.DUPLICATES -> {
                if (duplicates.isEmpty()) {
                    Box(
                        modifier = Modifier.fillMaxSize().padding(32.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "No duplicate cloud files",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    var selectedDupKeys by remember { mutableStateOf<Set<String>>(emptySet()) }
                    val isDupSelectionMode = selectedDupKeys.isNotEmpty()
                    BackHandler(enabled = isDupSelectionMode) { selectedDupKeys = emptySet() }
                    val totalReclaimable = duplicates.sumOf { it.reclaimableBytes }
                    Box(modifier = Modifier.fillMaxSize()) {
                        LazyColumn(
                            contentPadding = PaddingValues(
                                start = 16.dp,
                                end = 16.dp,
                                top = if (isDupSelectionMode) 68.dp else 8.dp,
                                bottom = 112.dp
                            ),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.fillMaxSize()
                        ) {
                            item {
                                SettingsSectionCard(title = "Duplicates") {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "${duplicates.size} groups · ${TelegramDriveFileUtils.formatSize(totalReclaimable)}",
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium
                                        )
                                        MonochromePill(
                                            label = "Smart Clean",
                                            selected = true,
                                            onClick = { showSmartDupCleanup = true }
                                        )
                                    }
                                }
                            }
                            items(duplicates, key = { it.key }) { group ->
                                val isGroupSelected = group.key in selectedDupKeys
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = if (isGroupSelected) {
                                        MaterialTheme.colorScheme.surfaceContainerHighest
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerLow
                                    },
                                    border = BorderStroke(
                                        width = if (isGroupSelected) 1.5.dp else 1.dp,
                                        color = if (isGroupSelected) {
                                            MaterialTheme.colorScheme.onSurface
                                        } else {
                                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                                        }
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(16.dp))
                                        .combinedClickable(
                                            onClick = {
                                                if (isDupSelectionMode) {
                                                    selectedDupKeys = if (isGroupSelected) {
                                                        selectedDupKeys - group.key
                                                    } else {
                                                        selectedDupKeys + group.key
                                                    }
                                                }
                                            },
                                            onLongClick = {
                                                selectedDupKeys = if (isGroupSelected) {
                                                    selectedDupKeys - group.key
                                                } else {
                                                    selectedDupKeys + group.key
                                                }
                                            }
                                        )
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(14.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = group.displayName,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.Medium,
                                                maxLines = 1,
                                                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                            )
                                            Text(
                                                text = "${group.items.size} copies · ${TelegramDriveFileUtils.formatSize(group.fileSize)} each",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        Spacer(Modifier.width(8.dp))
                                        if (isDupSelectionMode) {
                                            Icon(
                                                imageVector = if (isGroupSelected) Icons.Filled.CheckCircle else Icons.Outlined.CheckCircle,
                                                contentDescription = null,
                                                tint = if (isGroupSelected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                                                modifier = Modifier.size(20.dp)
                                            )
                                        } else {
                                            MonochromePill(
                                                label = "Keep 1",
                                                selected = false,
                                                onClick = {
                                                    val extras = group.items.drop(1)
                                                    repository.permanentlyDeleteItems(extras)
                                                    onMessage("Deleted ${extras.size} duplicate${if (extras.size == 1) "" else "s"}")
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        if (isDupSelectionMode) {
                            CollectionSelectionTopBar(
                                selectedCount = selectedDupKeys.size,
                                allSelected = selectedDupKeys.size == duplicates.size,
                                onClose = { selectedDupKeys = emptySet() },
                                onToggleSelectAll = {
                                    selectedDupKeys = if (selectedDupKeys.size == duplicates.size) {
                                        emptySet()
                                    } else {
                                        duplicates.map { it.key }.toSet()
                                    }
                                },
                                modifier = Modifier
                                    .align(Alignment.TopCenter)
                                    .padding(horizontal = 14.dp, vertical = 6.dp)
                            )
                            CollectionSelectionActionBar(
                                actions = listOf(
                                    CatalogueSelectionAction(
                                        label = "Keep 1",
                                        icon = Icons.Outlined.DeleteOutline,
                                        isDestructive = true,
                                        onClick = {
                                            val extras = duplicates
                                                .filter { it.key in selectedDupKeys }
                                                .flatMap { it.items.drop(1) }
                                            selectedDupKeys = emptySet()
                                            repository.permanentlyDeleteItems(extras)
                                            onMessage("Removing ${extras.size} duplicate copies")
                                        }
                                    )
                                ),
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .navigationBarsPadding()
                                    .padding(horizontal = 16.dp, vertical = 12.dp)
                            )
                        }
                    }
                }
            }

            TelegramStorageSection.LARGE -> {
                if (largeFiles.isEmpty()) {
                    Box(
                        modifier = Modifier.fillMaxSize().padding(32.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "No files over 25 MB",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 112.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(largeFiles, key = { "lg_${it.parentChatId}_${it.id}" }) { file ->
                            val isSelected = file.id in selectedIds
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = if (isSelected) MaterialTheme.colorScheme.surfaceContainerHighest else MaterialTheme.colorScheme.surfaceContainerLow,
                                border = BorderStroke(
                                    width = if (isSelected) 1.5.dp else 1.dp,
                                    color = if (isSelected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(16.dp))
                                    .combinedClickable(
                                        onClick = { if (isSelectionMode) onToggleSelectFile(file) else onOpenFile(file) },
                                        onLongClick = { onToggleSelectFile(file) }
                                    )
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = iconForTelegramFile(file),
                                        contentDescription = null,
                                        modifier = Modifier.size(22.dp)
                                    )
                                    Spacer(Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = file.name,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                        )
                                        Text(
                                            text = TelegramDriveFileUtils.formatSize(file.size),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    IconButton(onClick = {
                                        repository.permanentlyDeleteItems(listOf(file))
                                        onMessage("Deleted ${file.name}")
                                    }) {
                                        Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete")
                                    }
                                }
                            }
                        }
                    }
                }
            }

            TelegramStorageSection.FREE_UP -> {
                val reclaimBytes = remember(reclaimableFiles) { reclaimableFiles.sumOf { it.fileSize } }
                LazyColumn(
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 112.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    item {
                        SettingsSectionCard(title = "Free Up Phone Space") {
                            if (scanningReclaimable) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                    Text("Scanning backed-up files...", style = MaterialTheme.typography.bodySmall)
                                }
                            } else {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = TelegramDriveFileUtils.formatSize(reclaimBytes),
                                            style = MaterialTheme.typography.headlineSmall,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Text(
                                            text = "${reclaimableFiles.size} backed-up files on phone",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    if (reclaimableFiles.isNotEmpty()) {
                                        MonochromePill(
                                            label = "Free up",
                                            selected = true,
                                            onClick = {
                                                scope.launch {
                                                    val (count, bytes) = withContext(Dispatchers.IO) {
                                                        repository.freeUpLocalBackedUpFiles(reclaimableFiles)
                                                    }
                                                    reclaimableFiles = withContext(Dispatchers.IO) {
                                                        repository.scanReclaimableLocalFiles()
                                                    }
                                                    onMessage("Freed ${TelegramDriveFileUtils.formatSize(bytes)} ($count files)")
                                                }
                                            }
                                        )
                                    }
                                }
                            }
                            Spacer(Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Auto-delete after backup", style = MaterialTheme.typography.bodyMedium)
                                Switch(
                                    checked = freeUpAfterUpload,
                                    onCheckedChange = { repository.setFreeUpSpaceAfterUpload(it) }
                                )
                            }
                        }
                    }

                    items(reclaimableFiles, key = { it.fileHash }) { entry ->
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Outlined.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = entry.fileName,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                    )
                                    Text(
                                        text = TelegramDriveFileUtils.formatSize(entry.fileSize),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }

            TelegramStorageSection.BACKUP -> {
                val presets = remember { TelegramDriveFileUtils.defaultPhoneBackupFolders() }
                LazyColumn(
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 112.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    item {
                        SettingsSectionCard(title = "Phone Backup") {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                MonochromePill(
                                    label = "Back up phone",
                                    selected = true,
                                    onClick = {
                                        repository.triggerFullPhoneBackup()
                                        onMessage("Whole-phone backup started")
                                    }
                                )
                                MonochromePill(
                                    label = "Sync folders",
                                    selected = false,
                                    onClick = {
                                        if (backupFolders.isEmpty()) {
                                            onMessage("Select at least one folder first")
                                        } else {
                                            repository.triggerManualBackup()
                                            onMessage("Folder backup started")
                                        }
                                    }
                                )
                                MonochromePill(
                                    label = "Add folder",
                                    selected = false,
                                    onClick = onPickBackupFolder
                                )
                            }
                            Spacer(Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Auto-backup", style = MaterialTheme.typography.bodyMedium)
                                Switch(
                                    checked = autoBackupEnabled,
                                    onCheckedChange = { repository.setAutoBackupEnabled(it) }
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Wi-Fi only", style = MaterialTheme.typography.bodyMedium)
                                Switch(
                                    checked = backupWifiOnly,
                                    onCheckedChange = { repository.setBackupWifiOnly(it) }
                                )
                            }
                        }
                    }

                    if (presets.isNotEmpty()) {
                        item {
                            SettingsSectionCard(title = "Quick Folders") {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    presets.forEach { (label, path) ->
                                        val isAdded = path in backupFolders
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(10.dp))
                                                .clickable {
                                                    if (isAdded) repository.removeBackupFolder(path)
                                                    else repository.addBackupFolder(path)
                                                }
                                                .padding(vertical = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                                Text(
                                                    text = path.substringAfter("0/"),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    softWrap = false,
                                                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                                )
                                            }
                                            MonochromePill(
                                                label = if (isAdded) "Added" else "Add",
                                                selected = isAdded,
                                                onClick = {
                                                    if (isAdded) repository.removeBackupFolder(path)
                                                    else repository.addBackupFolder(path)
                                                }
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
    }
    if (showSmartDupCleanup) {
        TelegramSmartDuplicateCleanupDialog(
            groups = duplicates,
            onDismiss = { showSmartDupCleanup = false },
            onCleanup = { mode ->
                showSmartDupCleanup = false
                val moved = repository.cleanupDuplicates(duplicates, mode)
                onMessage("Moved $moved duplicate file(s) to Trash")
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TelegramLinkChatsSheet(
    repository: TelegramDriveRepository,
    onDismiss: () -> Unit,
    onMessage: (String) -> Unit
) {
    var chats by remember { mutableStateOf<List<TelegramLinkableChat>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }

    LaunchedEffect(Unit) {
        repository.fetchLinkableChats { list ->
            chats = list
            loading = false
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface,
        dragHandle = { BottomSheetDefaults.DragHandle() },
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Link Telegram Chats",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            if (loading) {
                Box(
                    modifier = Modifier.fillMaxWidth().padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                }
            } else if (chats.isEmpty()) {
                Text(
                    text = "No chats available",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 16.dp)
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(chats, key = { it.chatId }) { chat ->
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = chat.title,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                    )
                                    Text(
                                        text = chat.typeLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Spacer(Modifier.width(8.dp))
                                MonochromePill(
                                    label = if (chat.isLinked) "Linked" else "Link",
                                    selected = chat.isLinked,
                                    onClick = {
                                        if (chat.isLinked) {
                                            repository.unlinkChatFolder(chat.chatId)
                                            chats = chats.map { if (it.chatId == chat.chatId) it.copy(isLinked = false) else it }
                                            onMessage("Unlinked ${chat.title}")
                                        } else {
                                            repository.linkChatAsFolder(chat.chatId)
                                            chats = chats.map { if (it.chatId == chat.chatId) it.copy(isLinked = true) else it }
                                            onMessage("Linked ${chat.title}")
                                        }
                                    }
                                )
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
internal fun TelegramFolderColorSheet(
    folder: TelegramDriveItem.Folder,
    onSelectColor: (TelegramFolderColor) -> Unit,
    onDismiss: () -> Unit
) {
    val currentColor = TelegramFolderColor.fromKey(folder.colorKey)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface,
        dragHandle = { BottomSheetDefaults.DragHandle() },
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = "Folder label",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            FileToolScrollableChoicePillRow(
                options = TelegramFolderColor.entries,
                selectedOption = currentColor,
                labelFor = { it.label },
                onSelect = {
                    onSelectColor(it)
                    onDismiss()
                }
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TelegramFilePropertiesSheet(
    file: TelegramDriveItem.File,
    onOpen: () -> Unit,
    onDownload: () -> Unit,
    onInspectZip: (() -> Unit)?,
    onCopyToFolder: () -> Unit,
    onMove: () -> Unit,
    onRename: () -> Unit,
    onShare: () -> Unit,
    onToggleStar: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit
) {
    val dateFmt = remember { SimpleDateFormat("dd MMM yyyy, HH:mm", Locale.getDefault()) }
    val category = remember(file.name, file.mimeType) {
        TelegramDriveFileUtils.classifyFileCategory(file.name, file.mimeType)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface,
        dragHandle = { BottomSheetDefaults.DragHandle() },
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = file.name,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    PropertyRow("Category", category.label)
                    PropertyRow("Size", TelegramDriveFileUtils.formatSize(file.size))
                    PropertyRow("MIME", file.mimeType)
                    if (file.createdAt > 0L) {
                        PropertyRow("Date", dateFmt.format(Date(file.createdAt)))
                    }
                    PropertyRow("Vault", if (file.isEncrypted) "AES-256 Encrypted" else "Standard")
                    if (file.isSplit) {
                        PropertyRow("Parts", "${file.totalParts} parts")
                    }
                    PropertyRow("Local cache", if (!file.localPath.isNullOrBlank() && File(file.localPath).exists()) "Cached" else "Cloud only")
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MonochromePill(label = "Open", selected = true, onClick = { onDismiss(); onOpen() })
                MonochromePill(label = "Download", selected = false, onClick = { onDismiss(); onDownload() })
                if (onInspectZip != null) {
                    MonochromePill(label = "Inspect ZIP", selected = false, onClick = { onDismiss(); onInspectZip() })
                }
                MonochromePill(label = "Share", selected = false, onClick = { onDismiss(); onShare() })
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MonochromePill(label = "Copy", selected = false, onClick = { onDismiss(); onCopyToFolder() })
                MonochromePill(label = "Move", selected = false, onClick = { onDismiss(); onMove() })
                MonochromePill(label = "Rename", selected = false, onClick = { onDismiss(); onRename() })
                MonochromePill(label = if (file.isStarred) "Unstar" else "Star", selected = file.isStarred, onClick = { onDismiss(); onToggleStar() })
                MonochromePill(label = "Delete", selected = false, onClick = { onDismiss(); onDelete() })
            }
        }
    }
}

@Composable
private fun PropertyRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TelegramZipInspectorSheet(
    zipFile: File,
    displayName: String,
    onDismiss: () -> Unit,
    onMessage: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var entries by remember { mutableStateOf<List<TelegramZipEntryInfo>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var extracting by remember { mutableStateOf(false) }

    LaunchedEffect(zipFile.absolutePath) {
        entries = withContext(Dispatchers.IO) { TelegramDriveFileUtils.listZipEntries(zipFile) }
        loading = false
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface,
        dragHandle = { BottomSheetDefaults.DragHandle() },
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = displayName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                    )
                    Text(
                        text = "${entries.size} entries",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.width(8.dp))
                MonochromePill(
                    label = if (extracting) "Extracting..." else "Extract",
                    selected = true,
                    onClick = {
                        if (extracting) return@MonochromePill
                        extracting = true
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                runCatching {
                                    val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                                    val destDir = File(downloads, displayName.substringBeforeLast('.').ifBlank { "extracted" })
                                    TelegramDriveFileUtils.extractZipArchive(zipFile, destDir)
                                }
                            }
                            extracting = false
                            result.onSuccess { files ->
                                onMessage("Extracted ${files.size} files to Downloads")
                                onDismiss()
                            }.onFailure { err ->
                                onMessage("Extract failed: ${err.message}")
                            }
                        }
                    }
                )
            }

            if (loading) {
                Box(modifier = Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 380.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(entries, key = { it.name }) { entry ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = if (entry.isDirectory) Icons.Outlined.Folder else Icons.Outlined.Archive,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = entry.name,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                    modifier = Modifier
                                        .weight(1f)
                                        .basicMarquee(iterations = Int.MAX_VALUE)
                                )
                                if (!entry.isDirectory && entry.size > 0L) {
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = TelegramDriveFileUtils.formatSize(entry.size),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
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

@Composable
internal fun TelegramVaultUnlockDialog(
    masterPassword: TelegramMasterPassword,
    sessionVault: TelegramSessionVault,
    onUnlocked: () -> Unit,
    onDismiss: () -> Unit
) {
    var input by remember { mutableStateOf("") }
    var errorText by remember { mutableStateOf<String?>(null) }
    val isSet = remember { masterPassword.isPasswordSet() }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        title = {
            Text(
                text = if (isSet) "Unlock Private Vault" else "Set Vault Password",
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                EmreTextField(
                    value = input,
                    onValueChange = {
                        input = it
                        errorText = null
                    },
                    label = { Text("Password") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
                errorText?.let {
                    Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (isSet) {
                        if (masterPassword.verifyPassword(input)) {
                            sessionVault.unlock(input)
                            onUnlocked()
                        } else {
                            errorText = "Incorrect password"
                        }
                    } else {
                        if (input.length < 4) {
                            errorText = "At least 4 characters"
                        } else {
                            masterPassword.setPassword(input)
                            sessionVault.unlock(input)
                            onUnlocked()
                        }
                    }
                }
            ) {
                Text(if (isSet) "Unlock" else "Create")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
