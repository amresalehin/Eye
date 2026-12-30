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
    mediaFilter: TelegramMediaFilter = TelegramMediaFilter.ALL,
    sortOrder: TelegramSortOrder = TelegramSortOrder.DATE_DESC,
    groupByMonth: Boolean = true,
    isLoading: Boolean = false,
    liveThumbnailPathsFlow: StateFlow<Map<Int, String>> = EmptyLiveThumbnailPathsFlow,
    liveFileProgressFlow: StateFlow<Map<Int, TelegramLiveFileProgress>> = EmptyLiveFileProgressFlow,
    onRequestThumbnail: (TelegramDriveItem.File) -> Unit = {},
    onCancelThumbnail: (TelegramDriveItem.File) -> Unit = {},
    onOpenFile: (TelegramDriveItem.File) -> Unit,
    onLongPressFile: (TelegramDriveItem.File) -> Unit
) {
    val monthFormatter = remember { SimpleDateFormat("MMMM yyyy", Locale.getDefault()) }

    val filteredMedia = remember(allFiles, mediaFilter, sortOrder) {
        val filtered = allFiles.filter { file ->
            when (mediaFilter) {
                TelegramMediaFilter.ALL -> file.isMedia
                TelegramMediaFilter.PHOTOS -> file.isImage
                TelegramMediaFilter.VIDEOS -> file.isVideo
            }
        }
        when (sortOrder) {
            TelegramSortOrder.DATE_DESC -> filtered.sortedByDescending { it.createdAt }
            TelegramSortOrder.DATE_ASC -> filtered.sortedBy { it.createdAt }
            TelegramSortOrder.SIZE_DESC -> filtered.sortedByDescending { it.size }
            TelegramSortOrder.SIZE_ASC -> filtered.sortedBy { it.size }
            TelegramSortOrder.NAME_ASC -> filtered.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
            TelegramSortOrder.NAME_DESC -> filtered.sortedWith(compareByDescending(String.CASE_INSENSITIVE_ORDER) { it.name })
        }
    }

    val showMonthHeaders = groupByMonth &&
        (sortOrder == TelegramSortOrder.DATE_DESC || sortOrder == TelegramSortOrder.DATE_ASC)

    val groupedByMonth = remember(filteredMedia, showMonthHeaders) {
        if (!showMonthHeaders) {
            emptyList()
        } else {
            val map = linkedMapOf<String, MutableList<TelegramDriveItem.File>>()
            filteredMedia.forEach { file ->
                val label = if (file.createdAt > 0L) {
                    monthFormatter.format(Date(file.createdAt))
                } else {
                    "Earlier"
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
        } else {
            val mediaGridState = rememberLazyGridState()
            val mediaSections = remember(groupedByMonth, filteredMedia, showMonthHeaders, sortOrder) {
                if (showMonthHeaders) {
                    val list = ArrayList<FastScrollSection>(groupedByMonth.size)
                    var idx = 0
                    groupedByMonth.forEach { (monthLabel, itemsInMonth) ->
                        list += FastScrollSection(itemIndex = idx, label = monthLabel)
                        idx += 1 + itemsInMonth.size
                    }
                    list
                } else {
                    val list = ArrayList<FastScrollSection>()
                    var lastLabel: String? = null
                    filteredMedia.forEachIndexed { index, file ->
                        val label = when (sortOrder) {
                            TelegramSortOrder.NAME_ASC, TelegramSortOrder.NAME_DESC -> {
                                val first = file.name.trim().firstOrNull()?.uppercaseChar()
                                if (first != null && first.isLetter()) first.toString() else "#"
                            }
                            TelegramSortOrder.SIZE_DESC, TelegramSortOrder.SIZE_ASC ->
                                TelegramDriveFileUtils.formatSize(file.size)
                            TelegramSortOrder.DATE_DESC, TelegramSortOrder.DATE_ASC ->
                                if (file.createdAt > 0L) monthFormatter.format(Date(file.createdAt)) else "Earlier"
                        }
                        if (label != lastLabel) {
                            list += FastScrollSection(itemIndex = index, label = label)
                            lastLabel = label
                        }
                    }
                    list
                }
            }
            LazyVerticalGrid(
                state = mediaGridState,
                columns = GridCells.Fixed(gridColumns.coerceIn(2, 6)),
                flingBehavior = rememberGalleryFlingBehavior(),
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 112.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                if (showMonthHeaders) {
                    groupedByMonth.forEach { (monthLabel, itemsInMonth) ->
                        item(
                            key = "hdr_$monthLabel",
                            span = { GridItemSpan(maxLineSpan) }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 4.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = monthLabel,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "${itemsInMonth.size}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        items(itemsInMonth, key = { "tl_${it.parentChatId}_${it.id}" }) { file ->
                            TelegramMediaGridTile(
                                file = file,
                                liveThumbnailPathsFlow = liveThumbnailPathsFlow,
                                liveFileProgressFlow = liveFileProgressFlow,
                                onRequestThumbnail = onRequestThumbnail,
                                onCancelThumbnail = onCancelThumbnail,
                                onOpenFile = onOpenFile
                            )
                        }
                    }
                } else {
                    items(filteredMedia, key = { "tl_${it.parentChatId}_${it.id}" }) { file ->
                        TelegramMediaGridTile(
                            file = file,
                            liveThumbnailPathsFlow = liveThumbnailPathsFlow,
                            liveFileProgressFlow = liveFileProgressFlow,
                            onRequestThumbnail = onRequestThumbnail,
                            onCancelThumbnail = onCancelThumbnail,
                            onOpenFile = onOpenFile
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
        }
    }
}

@Composable
private fun TelegramMediaGridTile(
    file: TelegramDriveItem.File,
    liveThumbnailPathsFlow: StateFlow<Map<Int, String>>,
    liveFileProgressFlow: StateFlow<Map<Int, TelegramLiveFileProgress>>,
    onRequestThumbnail: (TelegramDriveItem.File) -> Unit,
    onCancelThumbnail: (TelegramDriveItem.File) -> Unit,
    onOpenFile: (TelegramDriveItem.File) -> Unit
) {
    Box(
        modifier = Modifier
            .aspectRatio(1f)
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable { onOpenFile(file) },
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
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TelegramMediaViewOptionsBottomSheet(
    allFiles: List<TelegramDriveItem.File>,
    mediaFilter: TelegramMediaFilter,
    gridColumns: Int,
    sortOrder: TelegramSortOrder,
    groupByMonth: Boolean,
    onSelectMediaFilter: (TelegramMediaFilter) -> Unit,
    onSelectGridColumns: (Int) -> Unit,
    onSelectSortOrder: (TelegramSortOrder) -> Unit,
    onSelectGroupByMonth: (Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val allCount = remember(allFiles) { allFiles.count { it.isMedia } }
    val photosCount = remember(allFiles) { allFiles.count { it.isImage } }
    val videosCount = remember(allFiles) { allFiles.count { it.isVideo } }
    val selectedGrouping = if (groupByMonth) TelegramMediaGrouping.BY_MONTH else TelegramMediaGrouping.FLAT

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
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
                text = "View options",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold)
            )

            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "Media",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FileToolScrollableChoicePillRow(
                        options = TelegramMediaFilter.entries,
                        selectedOption = mediaFilter,
                        labelFor = { option ->
                            val count = when (option) {
                                TelegramMediaFilter.ALL -> allCount
                                TelegramMediaFilter.PHOTOS -> photosCount
                                TelegramMediaFilter.VIDEOS -> videosCount
                            }
                            if (count > 0) "${option.label} ($count)" else option.label
                        },
                        onSelect = onSelectMediaFilter
                    )

                    Text(
                        text = "Columns",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FileToolScrollableChoicePillRow(
                        options = listOf(2, 3, 4, 5, 6),
                        selectedOption = gridColumns.coerceIn(2, 6),
                        labelFor = { "$it" },
                        onSelect = onSelectGridColumns
                    )

                    Text(
                        text = "Grouping",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FileToolScrollableChoicePillRow(
                        options = TelegramMediaGrouping.entries,
                        selectedOption = selectedGrouping,
                        labelFor = { it.label },
                        onSelect = { onSelectGroupByMonth(it == TelegramMediaGrouping.BY_MONTH) }
                    )
                }
            }

            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "Sort",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FileToolScrollableChoicePillRow(
                        options = TelegramSortOrder.entries,
                        selectedOption = sortOrder,
                        labelFor = { it.label },
                        onSelect = onSelectSortOrder
                    )
                }
            }
        }
    }
}

/**
 * Telefy-style Storage Manager, Cleaner, Transfers, Duplicates, Large Files,
 * Free Up Space, and One-Tap Phone Backup tab in Emre monochrome design.
 */
@Composable
internal fun TelegramStorageTabView(
    repository: TelegramDriveRepository,
    transferRepository: TelegramTransferRepository,
    transfers: List<TelegramTransferInfo>,
    onJumpToCategory: (TelegramFileFilter) -> Unit,
    onOpenFile: (TelegramDriveItem.File) -> Unit,
    onPickBackupFolder: () -> Unit,
    onMessage: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var activeSection by remember { mutableStateOf(TelegramStorageSection.OVERVIEW) }

    val totalCloudBytes by repository.observeTotalCloudStorageUsed().collectAsState(initial = 0L)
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
                if (transfers.isEmpty()) {
                    Box(
                        modifier = Modifier.fillMaxSize().padding(32.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "No transfers",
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
                        if (transfers.any { TelegramTransferStatus.isTerminal(it.status) }) {
                            item {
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
                                            } else if (isActive && transfer.isDownload) {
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
                    val totalReclaimable = duplicates.sumOf { it.reclaimableBytes }
                    LazyColumn(
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 112.dp),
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
                                        label = "Clean all",
                                        selected = true,
                                        onClick = {
                                            val extras = duplicates.flatMap { it.items.drop(1) }
                                            repository.permanentlyDeleteItems(extras)
                                            onMessage("Removing ${extras.size} duplicate copies")
                                        }
                                    )
                                }
                            }
                        }
                        items(duplicates, key = { it.key }) { group ->
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                                modifier = Modifier.fillMaxWidth()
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
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onOpenFile(file) }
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
                                                    overflow = TextOverflow.Ellipsis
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
            overflow = TextOverflow.Ellipsis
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
                OutlinedTextField(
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
