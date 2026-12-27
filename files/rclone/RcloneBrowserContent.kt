package com.amresalehin.emregallery.files.rclone

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.CompareArrows
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.request.videoFrameMillis
import coil.size.Precision
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import com.amresalehin.emregallery.core.media.formatBytes
import com.amresalehin.emregallery.files.explorer.FileTypeIconBadge
import com.amresalehin.emregallery.files.explorer.resolveFileExtensionBadge
import com.amresalehin.emregallery.gallery.home.HomeFastGridScrollbar
import com.amresalehin.emregallery.gallery.home.HomeFastScrollbar
import com.amresalehin.emregallery.gallery.home.rememberGalleryFlingBehavior

@Composable
internal fun RcloneBrowserContent(
    activeRemote: RcloneRemote,
    currentRemotePath: String,
    currentRemoteServer: RcloneServeInstance?,
    state: RcloneScreenState
) {
    val context = LocalContext.current

    RcloneBreadcrumbBar(
        remoteName = activeRemote.name,
        currentPath = currentRemotePath,
        onNavigate = { targetPath -> state.loadRemoteDirectory(activeRemote, targetPath) }
    )

    RcloneOpeningProgressStrip(
        openingFileName = state.openingFileName,
        openingProgressBytes = state.openingProgressBytes,
        openingTotalBytes = state.openingTotalBytes,
        isRefreshingDirectory = state.isRefreshingDirectory,
        onCancel = { state.cancelOpeningFile() }
    )

    val filteredSorted = remember(state.entries, state.searchQuery, state.sortOrder) {
        filterAndSortRcloneEntries(state.entries, state.searchQuery, state.sortOrder)
    }

    if (state.isLoading) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(strokeWidth = 2.dp)
        }
        return
    }

    if (filteredSorted.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.Folder,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(36.dp)
                )
                Text(
                    text = "Empty folder",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        return
    }

    val gridState = remember(activeRemote.name, currentRemotePath) { LazyGridState() }
    val listState = remember(activeRemote.name, currentRemotePath) { LazyListState() }

    LaunchedEffect(activeRemote.name, currentRemotePath, state.isGridView, filteredSorted) {
        if (filteredSorted.none { it.isDir }) return@LaunchedEffect
        snapshotFlow {
            val visible = if (state.isGridView) {
                gridState.layoutInfo.visibleItemsInfo.map { it.index }
            } else {
                listState.layoutInfo.visibleItemsInfo.map { it.index }
            }
            val first = visible.minOrNull() ?: 0
            val last = visible.maxOrNull() ?: (minOf(filteredSorted.size, 8) - 1)
            first to last
        }
            .distinctUntilChanged()
            .collectLatest { (first, last) ->
                delay(180L)
                val start = first.coerceIn(0, filteredSorted.lastIndex)
                val end = minOf(filteredSorted.lastIndex, last + 4)
                if (start <= end) {
                    val windowDirs = filteredSorted.subList(start, end + 1)
                        .filter { it.isDir }
                    if (windowDirs.isNotEmpty()) {
                        RcloneEngine.prefetchSubdirectories(
                            context = context,
                            remoteName = activeRemote.name,
                            entries = windowDirs,
                            maxDirs = 8,
                            concurrency = 3
                        )
                    }
                }
            }
    }

    val remoteFastScrollSections = remember(filteredSorted, state.sortOrder) {
        buildRcloneFastScrollSections(filteredSorted, state.sortOrder)
    }

    val inSelectionMode = state.inSelectionMode

    Box(modifier = Modifier.fillMaxSize()) {
        if (state.isGridView) {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                state = gridState,
                flingBehavior = rememberGalleryFlingBehavior(),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 92.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                itemsIndexed(filteredSorted, key = { index, it -> "${it.isDir}:${it.path}:$index" }) { _, entry ->
                    val selected = entry.path in state.selectedEntryPaths
                    RcloneEntryGridCard(
                        entry = entry,
                        serveInstance = currentRemoteServer,
                        selected = selected,
                        inSelectionMode = inSelectionMode,
                        onClick = {
                            if (inSelectionMode) {
                                state.toggleSelection(entry)
                            } else {
                                state.openRemoteFile(activeRemote, entry, orderedEntries = filteredSorted)
                            }
                        },
                        onLongClick = { state.toggleSelection(entry) },
                        onMore = { state.propertiesSheetEntry = entry }
                    )
                }
            }
            HomeFastGridScrollbar(
                gridState = gridState,
                thumbColor = MaterialTheme.colorScheme.primary,
                sections = remoteFastScrollSections
            )
        } else {
            LazyColumn(
                state = listState,
                flingBehavior = rememberGalleryFlingBehavior(),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 92.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                itemsIndexed(filteredSorted, key = { index, it -> "${it.isDir}:${it.path}:$index" }) { _, entry ->
                    val selected = entry.path in state.selectedEntryPaths
                    RcloneEntryRow(
                        entry = entry,
                        serveInstance = currentRemoteServer,
                        selected = selected,
                        inSelectionMode = inSelectionMode,
                        onClick = {
                            if (inSelectionMode) {
                                state.toggleSelection(entry)
                            } else {
                                state.openRemoteFile(activeRemote, entry, orderedEntries = filteredSorted)
                            }
                        },
                        onLongClick = { state.toggleSelection(entry) },
                        onStream = if (!inSelectionMode && entry.isStreamableMedia) {
                            { state.streamRemoteMedia(activeRemote, entry, orderedEntries = filteredSorted) }
                        } else null,
                        onMore = { state.propertiesSheetEntry = entry }
                    )
                }
            }
            HomeFastScrollbar(
                listState = listState,
                topContentPadding = 8.dp,
                bottomContentPadding = 92.dp,
                thumbColor = MaterialTheme.colorScheme.primary,
                sections = remoteFastScrollSections
            )
        }
    }
}

@Composable
private fun RcloneOpeningProgressStrip(
    openingFileName: String?,
    openingProgressBytes: Long,
    openingTotalBytes: Long,
    isRefreshingDirectory: Boolean,
    onCancel: () -> Unit
) {
    if (openingFileName != null && openingTotalBytes > 0L && openingProgressBytes > 0L) {
        val fraction = (openingProgressBytes.toFloat() / openingTotalBytes.toFloat()).coerceIn(0f, 1f)
        LinearProgressIndicator(
            progress = { fraction },
            modifier = Modifier
                .fillMaxWidth()
                .height(2.dp)
        )
    } else if (isRefreshingDirectory || openingFileName != null) {
        LinearProgressIndicator(
            modifier = Modifier
                .fillMaxWidth()
                .height(2.dp)
        )
    }
    openingFileName?.let { fileName ->
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 8.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val progressLabel = when {
                openingTotalBytes > 0L && openingProgressBytes > 0L ->
                    "Opening $fileName · ${formatBytes(openingProgressBytes)} / ${formatBytes(openingTotalBytes)}"
                openingProgressBytes > 0L ->
                    "Opening $fileName · ${formatBytes(openingProgressBytes)}"
                else -> "Opening $fileName…"
            }
            Text(
                text = progressLabel,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.weight(1f).basicMarquee(iterations = Int.MAX_VALUE)
            )
            IconButton(
                onClick = onCancel,
                modifier = Modifier.size(28.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.Close,
                    contentDescription = "Cancel opening",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

@Composable
internal fun RcloneBrowserFabSpeedDial(
    expanded: Boolean,
    isServing: Boolean,
    onToggleExpanded: () -> Unit,
    onToggleServe: () -> Unit,
    onSyncFolder: () -> Unit,
    onNewFolder: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.navigationBarsPadding()
    ) {
        AnimatedVisibility(visible = expanded) {
            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                RcloneSpeedDialItem(
                    label = if (isServing) "Stop HTTP serve" else "Serve via HTTP",
                    icon = if (isServing) Icons.Default.Stop else Icons.Default.Language,
                    onClick = onToggleServe
                )
                RcloneSpeedDialItem(
                    label = "Sync this folder",
                    icon = Icons.Default.CompareArrows,
                    onClick = onSyncFolder
                )
                RcloneSpeedDialItem(
                    label = "New folder",
                    icon = Icons.Default.CreateNewFolder,
                    onClick = onNewFolder
                )
            }
        }
        FloatingActionButton(
            onClick = onToggleExpanded,
            shape = RoundedCornerShape(18.dp),
            containerColor = MaterialTheme.colorScheme.inverseSurface,
            contentColor = MaterialTheme.colorScheme.inverseOnSurface
        ) {
            Icon(
                imageVector = if (expanded) Icons.Outlined.Close else Icons.Outlined.Add,
                contentDescription = "Folder actions"
            )
        }
    }
}

@Composable
private fun RcloneSpeedDialItem(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Surface(
            onClick = onClick,
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
            shadowElevation = 4.dp
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
            )
        }
        SmallFloatingActionButton(
            onClick = onClick,
            shape = RoundedCornerShape(14.dp),
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurface
        ) {
            Icon(icon, contentDescription = label, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
internal fun RcloneBreadcrumbBar(
    remoteName: String,
    currentPath: String,
    onNavigate: (String) -> Unit
) {
    val segments = remember(currentPath) {
        currentPath.split('/').filter { it.isNotBlank() }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Surface(
            onClick = { onNavigate("") },
            shape = CircleShape,
            color = if (segments.isEmpty()) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
        ) {
            Text(
                text = "$remoteName:",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (segments.isEmpty()) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
            )
        }
        segments.forEachIndexed { idx, segment ->
            Icon(
                imageVector = Icons.Default.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp)
            )
            val isLast = idx == segments.lastIndex
            val targetPath = segments.take(idx + 1).joinToString("/")
            Surface(
                onClick = { if (!isLast) onNavigate(targetPath) },
                shape = CircleShape,
                color = if (isLast) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
            ) {
                Text(
                    text = segment,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (isLast) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (isLast) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                )
            }
        }
    }
}

@Composable
private fun RcloneEntryPreviewThumb(
    entry: RcloneEntry,
    serveInstance: RcloneServeInstance,
    sizePx: Int,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val previewUrl = remember(serveInstance.addr, entry.path) {
        RcloneServeManager.buildStreamUrl(serveInstance, entry.path)
    }
    val stableCacheKey = remember(serveInstance.remoteName, entry.path, entry.size, entry.modTime) {
        "rclone_preview:${serveInstance.remoteName}:${entry.path}:${entry.size}:${entry.modTime}"
    }
    val request = remember(previewUrl, stableCacheKey, sizePx, entry.isVideo, context) {
        ImageRequest.Builder(context.applicationContext)
            .data(previewUrl)
            .size(sizePx, sizePx)
            .precision(Precision.INEXACT)
            .memoryCacheKey(stableCacheKey)
            .diskCacheKey(stableCacheKey)
            .crossfade(false)
            .apply {
                if (entry.isVideo) {
                    videoFrameMillis(1_000L)
                }
            }
            .build()
    }
    AsyncImage(
        model = request,
        contentDescription = entry.name,
        contentScale = ContentScale.Crop,
        modifier = modifier
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun RcloneEntryRow(
    entry: RcloneEntry,
    serveInstance: RcloneServeInstance?,
    selected: Boolean,
    inSelectionMode: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onStream: (() -> Unit)?,
    onMore: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (selected) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            val showThumb = !inSelectionMode && !selected && canLoadRemotePreview(entry, serveInstance)
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (selected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.size(38.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    if (selected || inSelectionMode) {
                        Icon(
                            imageVector = if (selected) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank,
                            contentDescription = null,
                            tint = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp)
                        )
                    } else {
                        FileTypeIconBadge(
                            icon = entryIconFor(entry),
                            badge = resolveFileExtensionBadge(entry.name, mimeType = entry.mimeType, isDir = entry.isDir),
                            tint = MaterialTheme.colorScheme.onSurface,
                            iconSize = 20.dp
                        )
                    }
                    if (showThumb && serveInstance != null) {
                        RcloneEntryPreviewThumb(
                            entry = entry,
                            serveInstance = serveInstance,
                            sizePx = 160,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
            }
            Column(Modifier.weight(1f)) {
                Text(
                    text = entry.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                )
                val meta = buildString {
                    if (!entry.isDir && entry.size >= 0L) append(formatBytes(entry.size))
                    else if (entry.isDir) append("Folder")
                    val datePart = entry.modTime.substringBefore('T').takeIf { it.length == 10 }
                    if (datePart != null) {
                        if (isNotEmpty()) append(" · ")
                        append(datePart)
                    }
                }
                if (meta.isNotEmpty()) {
                    Text(
                        text = meta,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                    )
                }
            }
            if (!inSelectionMode) {
                if (entry.isStreamableMedia && onStream != null) {
                    IconButton(onClick = onStream, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Default.PlayCircle, contentDescription = "Stream", tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(20.dp))
                    }
                }
                IconButton(onClick = onMore, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Outlined.MoreVert, contentDescription = "Properties", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun RcloneEntryGridCard(
    entry: RcloneEntry,
    serveInstance: RcloneServeInstance?,
    selected: Boolean,
    inSelectionMode: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onMore: () -> Unit
) {
    val showPreviewBanner = canLoadRemotePreview(entry, serveInstance)
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (selected) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
    ) {
        if (showPreviewBanner && serveInstance != null) {
            Column {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(112.dp)
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = entryIconFor(entry),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(28.dp)
                    )
                    RcloneEntryPreviewThumb(
                        entry = entry,
                        serveInstance = serveInstance,
                        sizePx = 360,
                        modifier = Modifier.fillMaxSize()
                    )
                    if (entry.isVideo) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.82f),
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .padding(8.dp)
                                .size(26.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.PlayCircle,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                    if (inSelectionMode || selected) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (selected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .padding(8.dp)
                                .size(28.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = if (selected) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank,
                                    contentDescription = null,
                                    tint = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    } else {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.82f),
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(6.dp)
                                .size(28.dp)
                        ) {
                            IconButton(onClick = onMore, modifier = Modifier.fillMaxSize()) {
                                Icon(
                                    Icons.Outlined.MoreVert,
                                    contentDescription = "Properties",
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = entry.name,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                    )
                    Text(
                        text = if (entry.size >= 0L) formatBytes(entry.size) else "",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                }
            }
        } else {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (selected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.size(40.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            if (selected || inSelectionMode) {
                                Icon(
                                    imageVector = if (selected) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank,
                                    contentDescription = null,
                                    tint = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(22.dp)
                                )
                            } else {
                                FileTypeIconBadge(
                                    icon = entryIconFor(entry),
                                    badge = resolveFileExtensionBadge(entry.name, mimeType = entry.mimeType, isDir = entry.isDir),
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    iconSize = 22.dp
                                )
                            }
                        }
                    }
                    if (!inSelectionMode) {
                        IconButton(onClick = onMore, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Outlined.MoreVert, contentDescription = "Properties", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                        }
                    }
                }
                Text(
                    text = entry.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                )
                Text(
                    text = if (entry.isDir) "Folder" else if (entry.size >= 0L) formatBytes(entry.size) else "",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
        }
    }
}
