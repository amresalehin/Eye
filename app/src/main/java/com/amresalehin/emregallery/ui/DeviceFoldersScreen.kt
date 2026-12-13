package com.amresalehin.emregallery.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.automirrored.filled.ArrowBack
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.amresalehin.emregallery.data.FuzzySearchMatcher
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
    onOpenViewOptions: () -> Unit,
    extraFolderPaths: List<String> = emptyList(),
    visibilityMode: Boolean = false,
    hiddenSectionFolderKeys: Set<String> = emptySet(),
    isFolderVisible: (String) -> Boolean = { true },
    onToggleFolderVisibility: (String, Boolean) -> Unit = { _, _ -> }
) {
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var isSearchFocused by remember { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val searchFocusRequester = remember { FocusRequester() }

    val context = LocalContext.current
    val folderMediaGroups = remember(media, extraFolderPaths) {
        val grouped = media.groupBy { item ->
            item.relativePath.trim().trim('/').ifBlank { "Internal storage" }
        }.toMutableMap()
        val existingLower = grouped.keys.map { it.lowercase(Locale.ROOT) }.toHashSet()
        extraFolderPaths.forEach { rawPath ->
            val normalized = rawPath.trim().trim('/').ifBlank { "Internal storage" }
            if (existingLower.add(normalized.lowercase(Locale.ROOT))) {
                grouped[normalized] = emptyList()
            }
        }
        grouped
    }
    var folderCreationTimestamps by remember {
        mutableStateOf<Map<String, Long>>(DeviceFolderTimestampCache.snapshot())
    }

    LaunchedEffect(folderMediaGroups, context) {
        val missingFolders = folderMediaGroups.filterKeys { folder ->
            !DeviceFolderTimestampCache.contains(folder)
        }
        if (missingFolders.isNotEmpty()) {
            val resolved = withContext(Dispatchers.IO) {
                missingFolders.mapValues { (_, items) ->
                    resolveDeviceFolderCreationTimestamp(context, items)
                }
            }
            DeviceFolderTimestampCache.putAll(resolved)
            folderCreationTimestamps = DeviceFolderTimestampCache.snapshot()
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
            "random" -> com.amresalehin.emregallery.data.RandomSortOrder.sortByKey(folders) { it.path }
            else -> folders.sortedBy { it.name.lowercase(Locale.getDefault()) }
        }
    }
    val filteredFolders = remember(sortedFolders, searchQuery) {
        val query = searchQuery.trim()
        if (query.isBlank()) sortedFolders
        else sortedFolders.filter { folder ->
            FuzzySearchMatcher.matchesAny(query, folder.name, folder.path, folder.parentName)
        }
    }
    val columns = gridColumns.coerceIn(1, 6)
    val sections = remember(filteredFolders, groupBy, visibilityMode, hiddenSectionFolderKeys, isFolderVisible) {
        if (visibilityMode && filteredFolders.isNotEmpty()) {
            val (hiddenList, visibleList) = filteredFolders.partition { folder ->
                val key = normalizeDeviceFolderPath(folder.path).lowercase(Locale.ROOT)
                key in hiddenSectionFolderKeys || !isFolderVisible(folder.path)
            }
            buildList {
                if (visibleList.isNotEmpty()) {
                    add(
                        DeviceFolderSection(
                            key = "visible_folders",
                            title = "Folders (${visibleList.size})",
                            folders = visibleList
                        )
                    )
                }
                if (hiddenList.isNotEmpty()) {
                    add(
                        DeviceFolderSection(
                            key = "hidden_folders",
                            title = "Hidden folders (${hiddenList.size})",
                            folders = hiddenList
                        )
                    )
                }
            }
        } else if (groupBy == "none" || filteredFolders.isEmpty()) {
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

    val hapticFeedback = LocalHapticFeedback.current
    val catalogueListState = rememberSaveable(saver = LazyListState.Saver) { LazyListState() }
    val folderScope = rememberCoroutineScope()
    val showBackToTop by remember(catalogueListState) {
        derivedStateOf {
            catalogueListState.firstVisibleItemIndex > 4 ||
                catalogueListState.firstVisibleItemScrollOffset > 1200
        }
    }

    LaunchedEffect(catalogueListState) {
        snapshotFlow { catalogueListState.isScrollInProgress }
            .distinctUntilChanged()
            .collect { UiResponsivenessCoordinator.setUiBusy("device_folders_scroll", it) }
    }
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose { UiResponsivenessCoordinator.setUiBusy("device_folders_scroll", false) }
    }

    fun handleBack() {
        if (searchQuery.isNotEmpty()) {
            searchQuery = ""
            keyboardController?.hide()
            focusManager.clearFocus()
        } else if (isSearchFocused) {
            keyboardController?.hide()
            focusManager.clearFocus()
        } else {
            onBack()
        }
    }

    if (visibilityMode) {
        BackHandler(enabled = isSearchFocused || searchQuery.isNotEmpty()) {
            handleBack()
        }
    }

    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val floatingTopPadding = statusBarTop + 76.dp
    val floatingBottomPadding = navBarBottom + 28.dp

    @Composable
    fun FolderListContent(
        contentPadding: PaddingValues,
        topScrollbarPadding: androidx.compose.ui.unit.Dp,
        bottomScrollbarPadding: androidx.compose.ui.unit.Dp
    ) {
        if (filteredFolders.isEmpty()) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 24.dp,
                    end = 24.dp,
                    top = contentPadding.calculateTopPadding() + 24.dp,
                    bottom = contentPadding.calculateBottomPadding() + 24.dp
                ),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                item(contentType = "empty") {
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
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag(if (visibilityMode) "settings_card_view_options" else "device_folder_catalogue_list"),
                    contentPadding = contentPadding,
                    verticalArrangement = Arrangement.spacedBy(if (visibilityMode && listViewSelected) 0.dp else 8.dp)
                ) {
                    sections.forEachIndexed { sectionIndex, section ->
                        if (section.title != null) {
                            item(
                                key = "folder_section_${sectionIndex}_${section.key}",
                                contentType = "section_header"
                            ) {
                                Text(
                                    section.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(
                                            start = if (visibilityMode) 16.dp else 0.dp,
                                            end = if (visibilityMode) 16.dp else 0.dp,
                                            top = 12.dp,
                                            bottom = 4.dp
                                        )
                                )
                            }
                        }
                        if (listViewSelected) {
                            itemsIndexed(
                                items = section.folders,
                                key = { _, folder -> "folder_${folder.path}" },
                                contentType = { _, _ -> "folder_list_row" }
                            ) { index, folder ->
                                if (visibilityMode) {
                                    val visible = isFolderVisible(folder.path)
                                    DeviceFolderVisibilityListRow(
                                        folder = folder,
                                        isVisible = visible,
                                        onOpen = { onOpenFolder(folder.path) },
                                        onToggle = { next -> onToggleFolderVisibility(folder.path, next) }
                                    )
                                    if (index < section.folders.lastIndex) {
                                        HorizontalDivider(
                                            modifier = Modifier.padding(horizontal = 16.dp),
                                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
                                        )
                                    }
                                } else {
                                    DeviceFolderListCard(folder = folder, onClick = { onOpenFolder(folder.path) })
                                }
                            }
                        } else {
                            items(
                                items = section.folders.chunked(columns),
                                key = { row -> "folder_grid_${row.firstOrNull()?.path.orEmpty()}" },
                                contentType = { "folder_grid_row" }
                            ) { row ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = if (visibilityMode) 16.dp else 0.dp),
                                    horizontalArrangement = Arrangement.spacedBy(if (visibilityMode) 10.dp else 8.dp)
                                ) {
                                    row.forEach { folder ->
                                        Box(Modifier.weight(1f)) {
                                            if (visibilityMode) {
                                                val visible = isFolderVisible(folder.path)
                                                DeviceFolderVisibilityGridTile(
                                                    folder = folder,
                                                    isVisible = visible,
                                                    masonry = gridStyle == "masonry",
                                                    showPathSubtitle = columns <= 2,
                                                    onOpen = { onOpenFolder(folder.path) },
                                                    onToggle = { onToggleFolderVisibility(folder.path, !visible) }
                                                )
                                            } else {
                                                DeviceFolderGridCard(
                                                    folder = folder,
                                                    masonry = gridStyle == "masonry",
                                                    onClick = { onOpenFolder(folder.path) }
                                                )
                                            }
                                        }
                                    }
                                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                                }
                            }
                        }
                    }
                }
                HomeFastScrollbar(
                    listState = catalogueListState,
                    topContentPadding = topScrollbarPadding,
                    bottomContentPadding = bottomScrollbarPadding,
                    thumbColor = MaterialTheme.colorScheme.primary,
                    sections = scrollbarSections,
                    previewSections = scrollbarPreviewSections
                )
                CollectionBackToTopButton(
                    visible = showBackToTop,
                    onClick = { folderScope.launch { catalogueListState.scrollToItem(0) } },
                    bottomPadding = if (visibilityMode) navBarBottom + 16.dp else 16.dp
                )
            }
        }
    }

    if (visibilityMode) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
        ) {
            if (onRefresh != null) {
                val visibilityPullRefreshState = rememberPullToRefreshState()
                PullToRefreshBox(
                    isRefreshing = isRefreshing,
                    onRefresh = {
                        hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                        onRefresh()
                    },
                    modifier = Modifier.fillMaxSize(),
                    state = visibilityPullRefreshState,
                    indicator = {
                        PullToRefreshDefaults.Indicator(
                            state = visibilityPullRefreshState,
                            isRefreshing = isRefreshing,
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(top = floatingTopPadding - 12.dp)
                        )
                    }
                ) {
                    FolderListContent(
                        contentPadding = PaddingValues(
                            top = floatingTopPadding,
                            bottom = floatingBottomPadding
                        ),
                        topScrollbarPadding = floatingTopPadding,
                        bottomScrollbarPadding = floatingBottomPadding
                    )
                }
            } else {
                FolderListContent(
                    contentPadding = PaddingValues(
                        top = floatingTopPadding,
                        bottom = floatingBottomPadding
                    ),
                    topScrollbarPadding = floatingTopPadding,
                    bottomScrollbarPadding = floatingBottomPadding
                )
            }

            // Wide floating top search bar matching SettingsScreen, ArchiveScreen, and FavouritesScreen.
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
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
                        .testTag("view_options_search_bar")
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
                                .size(44.dp)
                                .testTag("view_options_back_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Back to settings",
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        Icon(
                            imageVector = Icons.Default.Search,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.width(10.dp))
                        Box(
                            modifier = Modifier.weight(1f),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            if (searchQuery.isEmpty()) {
                                Text(
                                    text = "Search folders…",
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
                                    .onFocusChanged { isSearchFocused = it.isFocused }
                                    .testTag("view_options_search_input")
                            )
                        }
                        if (searchQuery.isNotEmpty()) {
                            IconButton(
                                onClick = { searchQuery = "" },
                                modifier = Modifier
                                    .size(36.dp)
                                    .testTag("view_options_search_clear_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Clear search",
                                    modifier = Modifier.size(18.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        IconButton(
                            onClick = onOpenViewOptions,
                            modifier = Modifier
                                .size(40.dp)
                                .testTag("view_options_menu_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.MoreVert,
                                contentDescription = "Sort, view and group options",
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }
        }
    } else {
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
                FolderListContent(
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 28.dp),
                    topScrollbarPadding = 0.dp,
                    bottomScrollbarPadding = 0.dp
                )
            }
        }
    }
}

@Composable
private fun DeviceFolderVisibilityListRow(
    folder: DeviceFolderEntry,
    isVisible: Boolean,
    onOpen: () -> Unit,
    onToggle: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .testTag("settings_folder_visibility_row"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        DeviceFolderCover(
            folder = folder,
            modifier = Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(10.dp))
                .alpha(if (isVisible) 1f else 0.45f)
        )
        Spacer(Modifier.width(12.dp))
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            MiddleEllipsizedText(
                text = folder.name,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.fillMaxWidth()
            )
            if (folder.path.contains('/')) {
                MiddleEllipsizedText(
                    text = folder.path,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Switch(
            checked = isVisible,
            onCheckedChange = onToggle,
            modifier = Modifier.testTag("settings_switch_folder_${folder.path.hashCode()}")
        )
    }
}

@Composable
private fun DeviceFolderVisibilityGridTile(
    folder: DeviceFolderEntry,
    isVisible: Boolean,
    masonry: Boolean,
    showPathSubtitle: Boolean,
    onOpen: () -> Unit,
    onToggle: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onOpen)
            .testTag("settings_folder_visibility_row"),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(if (masonry) 0.88f else 1f)
                .clip(RoundedCornerShape(14.dp))
        ) {
            DeviceFolderCover(
                folder = folder,
                modifier = Modifier
                    .fillMaxSize()
                    .alpha(if (isVisible) 1f else 0.45f)
            )
            Surface(
                shape = CircleShape,
                color = if (isVisible) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHighest
                },
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .size(28.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onToggle)
                    .testTag("settings_switch_folder_${folder.path.hashCode()}")
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (isVisible) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                        contentDescription = if (isVisible) "Folder visible" else "Folder hidden",
                        tint = if (isVisible) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.size(15.dp)
                    )
                }
            }
        }
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(1.dp)
        ) {
            MiddleEllipsizedText(
                text = folder.name,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.fillMaxWidth()
            )
            if (showPathSubtitle && folder.path.contains('/')) {
                MiddleEllipsizedText(
                    text = folder.path,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth()
                )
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

private object DeviceFolderTimestampCache {
    private val cache = java.util.concurrent.ConcurrentHashMap<String, Long>()

    fun contains(folderPath: String): Boolean = cache.containsKey(folderPath)

    fun putAll(entries: Map<String, Long>) {
        cache.putAll(entries)
    }

    fun snapshot(): Map<String, Long> = HashMap(cache)
}
