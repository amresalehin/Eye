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
