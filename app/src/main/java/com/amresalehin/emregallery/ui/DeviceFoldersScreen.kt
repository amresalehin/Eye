package com.amresalehin.emregallery.ui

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
import android.content.Context
import android.net.Uri
import android.os.Environment
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.amresalehin.emregallery.data.MediaItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.BasicFileAttributes
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private data class DeviceFolderEntry(
    val path: String,
    val items: List<MediaItem>,
    val creationTimestampMillis: Long
) {
    val name: String
        get() = path.substringAfterLast('/').ifBlank { "Internal storage" }

    val parentPath: String
        get() = path.substringBeforeLast('/', "")

    val parentName: String
        get() = parentPath.substringAfterLast('/').ifBlank { "Device root" }

    val latestTimestampMillis: Long
        get() = items.maxOfOrNull {
            if (it.dateTakenMillis > 0L) it.dateTakenMillis else it.dateAddedSeconds * 1_000L
        } ?: 0L
}

private data class DeviceFolderSection(
    val key: String,
    val title: String?,
    val folders: List<DeviceFolderEntry>
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeviceFoldersScreen(
    media: List<MediaItem>,
    isRefreshing: Boolean = false,
    onRefresh: (() -> Unit)? = null,
    onBack: () -> Unit,
    onOpenFolder: (String) -> Unit,
    folderSortOrder: String = "name_asc",
    groupBy: String = "initial",
    gridColumns: Int = 3,
    gridStyle: String = "square",
    listViewSelected: Boolean = true,
    onOpenViewOptions: () -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    val searchFocusRequester = remember { FocusRequester() }

    val context = LocalContext.current
    val folderMediaGroups = remember(media) {
        media.groupBy { item ->
            item.relativePath.trim().trim('/').ifBlank { "Internal storage" }
        }
    }
    var folderCreationTimestamps by remember(media) { mutableStateOf<Map<String, Long>>(emptyMap()) }

    LaunchedEffect(folderMediaGroups, context) {
        folderCreationTimestamps = withContext(Dispatchers.IO) {
            folderMediaGroups.mapValues { (_, items) ->
                resolveDeviceFolderCreationTimestamp(context, items)
            }
        }
    }

    val folders = remember(folderMediaGroups, folderCreationTimestamps) {
        folderMediaGroups.map { (path, items) ->
            DeviceFolderEntry(
                path = path,
                items = items,
                creationTimestampMillis = folderCreationTimestamps[path] ?: 0L
            )
        }
    }
    val sortedFolders = remember(folders, folderSortOrder) {
        when (folderSortOrder) {
            "name_desc" -> folders.sortedByDescending { it.name.lowercase(Locale.getDefault()) }
            "newest" -> folders.sortedByDescending { it.latestTimestampMillis }
            "oldest" -> folders.sortedBy { it.latestTimestampMillis }
            "most_items" -> folders.sortedByDescending { it.items.size }
            "fewest_items" -> folders.sortedBy { it.items.size }
            else -> folders.sortedBy { it.name.lowercase(Locale.getDefault()) }
        }
    }
    val filteredFolders = remember(sortedFolders, searchQuery) {
        val query = searchQuery.trim()
        if (query.isBlank()) sortedFolders
        else sortedFolders.filter { folder ->
            folder.path.contains(query, ignoreCase = true) ||
                folder.name.contains(query, ignoreCase = true) ||
                folder.parentName.contains(query, ignoreCase = true)
        }
    }
    val columns = gridColumns.coerceIn(1, 6)
    val sections = remember(filteredFolders, groupBy) {
        if (groupBy == "none" || filteredFolders.isEmpty()) {
            listOf(DeviceFolderSection(key = "all", title = null, folders = filteredFolders))
        } else {
            val grouped = filteredFolders.groupBy { folder ->
                when (groupBy) {
                    "folder" -> folder.parentPath.ifBlank { "Device root" }
                    "initial" -> folder.name.firstOrNull()?.uppercaseChar()?.toString() ?: "#"
                    "day" -> formatDeviceFolderDate(folder.creationTimestampMillis, "yyyy-MM-dd")
                    "month" -> formatDeviceFolderDate(folder.creationTimestampMillis, "yyyy-MM")
                    "year" -> formatDeviceFolderDate(folder.creationTimestampMillis, "yyyy")
                    else -> ""
                }
            }
            val sortPositionByFolderPath = filteredFolders.withIndex()
                .associate { (index, folder) -> folder.path to index }

            grouped.entries
                .sortedBy { (_, entries) ->
                    entries.minOfOrNull { folder ->
                        sortPositionByFolderPath[folder.path] ?: Int.MAX_VALUE
                    } ?: Int.MAX_VALUE
                }
                .map { (key, entries) ->
                    val label = when (groupBy) {
                        "day" -> formatDeviceFolderDate(entries.firstOrNull()?.creationTimestampMillis ?: 0L, "EEE, d MMM yyyy")
                        "month" -> formatDeviceFolderDate(entries.firstOrNull()?.creationTimestampMillis ?: 0L, "MMMM yyyy")
                        "year" -> key
                        "initial" -> key
                        "folder" -> key.substringAfterLast('/').ifBlank { "Device root" }
                        else -> key
                    }
                    DeviceFolderSection(key = key, title = label, folders = entries)
                }
        }
    }

    val scrollbarSections = remember(sections, listViewSelected, columns) {
        buildGroupedFastScrollSections(
            sections.map { section ->
                section.title to if (listViewSelected) {
                    section.folders.size
                } else {
                    (section.folders.size + columns - 1) / columns
                }
            }
        )
    }
    val scrollbarPreviewSections = remember(sections, listViewSelected, columns, folderSortOrder) {
        val result = ArrayList<FastScrollSection>()
        var itemIndex = 0
        sections.forEach { section ->
            if (section.title != null) itemIndex += 1 // Full-span group header.
            val rows = if (listViewSelected) {
                section.folders.map { listOf(it) }
            } else {
                section.folders.chunked(columns)
            }
            rows.forEach { row ->
                val folder = row.firstOrNull()
                if (folder != null) {
                    val label = when (folderSortOrder) {
                        "newest", "oldest" -> formatDeviceFolderDate(
                            folder.latestTimestampMillis,
                            "d MMM yyyy"
                        )
                        "most_items", "fewest_items" ->
                            folder.items.size.toString() +
                                if (folder.items.size == 1) " item" else " items"
                        else -> folder.name.ifBlank { "Internal storage" }
                    }
                    result += FastScrollSection(itemIndex = itemIndex, label = label)
                }
                itemIndex += 1 // Each visible folder or grid row is one LazyColumn item.
            }
        }
        result
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Spacer(Modifier.statusBarsPadding())
        CollectionBrowserSearchBar(
            query = searchQuery,
            onQueryChange = { searchQuery = it },
            placeholder = "Search folders…",
            onBack = onBack,
            onOpenViewOptions = onOpenViewOptions,
            focusRequester = searchFocusRequester,
            optionsIcon = Icons.Default.MoreVert,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                .testTag("device_folder_catalogue_search_bar")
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
            if (filteredFolders.isEmpty()) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    item {
                        Icon(
                            Icons.Default.FolderOff,
                            contentDescription = null,
                            modifier = Modifier.size(44.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(12.dp))
                        Text(
                            if (folders.isEmpty()) "No device folders found" else "No matching folders",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            if (folders.isEmpty()) {
                                "Folders appear here when accessible photos or videos are found on your device."
                            } else {
                                "Try another folder name or path."
                            },
                            textAlign = TextAlign.Center,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            } else {
                Box(Modifier.fillMaxSize()) {
                    LazyColumn(
                    state = catalogueListState,
                    modifier = Modifier.fillMaxSize().testTag("device_folder_catalogue_list"),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 28.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    sections.forEachIndexed { sectionIndex, section ->
                        if (section.title != null) {
                            item(key = "folder_section_${sectionIndex}_${section.key}") {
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
                            items(section.folders, key = { "folder_${it.path}" }) { folder ->
                                DeviceFolderListCard(folder = folder, onClick = { onOpenFolder(folder.path) })
                            }
                        } else {
                            items(
                                section.folders.chunked(columns),
                                key = { row -> "folder_grid_${row.firstOrNull()?.path.orEmpty()}" }
                            ) { row ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    row.forEach { folder ->
                                        Box(Modifier.weight(1f)) {
                                            DeviceFolderGridCard(
                                                folder = folder,
                                                masonry = gridStyle == "masonry",
                                                onClick = { onOpenFolder(folder.path) }
                                            )
                                        }
                                    }
                                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                                }
                            }
                        }
                    }
                    }
                    val folderScope = rememberCoroutineScope()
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
                        onClick = { folderScope.launch { catalogueListState.scrollToItem(0) } }
                    )
                }
            }
        }
    }
}

@Composable
private fun DeviceFolderListCard(
    folder: DeviceFolderEntry,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)
            .testTag("device_folder_row_${folder.path.hashCode()}"),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
    ) {
        Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            DeviceFolderCover(folder = folder, modifier = Modifier.size(72.dp).clip(RoundedCornerShape(12.dp)))
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                MiddleEllipsizedText(
                    text = folder.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.fillMaxWidth(),
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    "In ${folder.parentName}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "${folder.items.size} ${if (folder.items.size == 1) "item" else "items"} · ${folder.items.count { it.isVideo }} videos",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Icon(Icons.Default.ChevronRight, contentDescription = "Open folder", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun DeviceFolderGridCard(
    folder: DeviceFolderEntry,
    masonry: Boolean,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)
            .testTag("device_folder_grid_${folder.path.hashCode()}"),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
    ) {
        Column(Modifier.padding(8.dp)) {
            DeviceFolderCover(
                folder = folder,
                modifier = Modifier.fillMaxWidth()
                    .aspectRatio(if (masonry) 0.88f else 1f)
                    .clip(RoundedCornerShape(10.dp))
            )
            Spacer(Modifier.height(8.dp))
            MiddleEllipsizedText(
                text = folder.name,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.fillMaxWidth(),
                fontWeight = FontWeight.SemiBold
            )
            Text(
                "${folder.items.size} items",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun DeviceFolderCover(
    folder: DeviceFolderEntry,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val cover = remember(folder.items) { folder.items.firstOrNull() }
    Box(
        modifier.background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center
    ) {
        if (cover != null) {
            AsyncImage(
                model = remember(cover.uri, context) {
                    ThumbnailUtils.buildThumbnailRequest(context, cover.uri, 240, 240)
                },
                contentDescription = "Folder preview",
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop
            )
        } else {
            Icon(Icons.Default.Folder, contentDescription = null, modifier = Modifier.size(28.dp))
        }
    }
}

private fun resolveDeviceFolderCreationTimestamp(
    context: Context,
    items: List<MediaItem>
): Long {
    val firstItem = items.firstOrNull() ?: return 0L
    val volumeName = Uri.parse(firstItem.uri).pathSegments.firstOrNull()
    val storageRoot = resolveDeviceStorageRoot(context, volumeName)
    val relativePath = firstItem.relativePath.trim().trim('/')
    val directory = if (relativePath.isBlank()) storageRoot else File(storageRoot, relativePath)

    val filesystemCreationTime = runCatching {
        if (!directory.isDirectory) return@runCatching 0L
        Files.readAttributes(directory.toPath(), BasicFileAttributes::class.java)
            .creationTime()
            .toMillis()
    }.getOrDefault(0L)

    if (filesystemCreationTime > 0L) return filesystemCreationTime

    // MediaStore does not expose a directory DATE_ADDED value. Use the earliest
    // contained media DATE_ADDED value when filesystem creation metadata is unavailable.
    return items.asSequence()
        .map { it.dateAddedSeconds }
        .filter { it > 0L }
        .minOrNull()
        ?.times(1_000L)
        ?: 0L
}

private fun resolveDeviceStorageRoot(context: Context, volumeName: String?): File {
    if (volumeName.isNullOrBlank() ||
        volumeName == "external" ||
        volumeName == "external_primary"
    ) {
        return Environment.getExternalStorageDirectory()
    }

    val volumeFilesDirectory = context.getExternalFilesDirs(null)
        .filterNotNull()
        .firstOrNull { directory ->
            directory.absolutePath.split(File.separator)
                .any { segment -> segment.equals(volumeName, ignoreCase = true) }
        }

    if (volumeFilesDirectory != null) {
        val marker = "${File.separator}Android${File.separator}data${File.separator}"
        val markerIndex = volumeFilesDirectory.absolutePath.indexOf(marker)
        if (markerIndex > 0) {
            return File(volumeFilesDirectory.absolutePath.substring(0, markerIndex))
        }
    }

    return File("/storage", volumeName)
}

private fun formatDeviceFolderDate(timestampMillis: Long, pattern: String): String {
    if (timestampMillis <= 0L) return "Unknown date"
    return SimpleDateFormat(pattern, Locale.getDefault()).format(Date(timestampMillis))
}
