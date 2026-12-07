package com.amresalehin.emregallery.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil.compose.AsyncImage
import com.amresalehin.emregallery.data.FuzzySearchMatcher
import com.amresalehin.emregallery.data.HiddenMediaScanner
import com.amresalehin.emregallery.data.MediaItem
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private object ViewOptionsHiddenFolderCache {
    @Volatile
    var discoveredMedia: List<MediaItem> = emptyList()
}

private data class ViewOptionFolderEntry(
    val path: String,
    val name: String,
    val parentPath: String,
    val itemCount: Int,
    val latestTimestampMillis: Long,
    val coverUri: String?,
    val isHiddenOnlyFolder: Boolean
)

private data class ViewOptionFolderSection(
    val key: String,
    val title: String?,
    val folders: List<ViewOptionFolderEntry>
)

@Composable
fun ViewOptionsScreen(
    showHiddenFiles: Boolean,
    onShowHiddenFilesChange: (Boolean) -> Unit,
    onRescanHiddenFiles: () -> Unit,
    folderPaths: List<String>,
    hiddenFolders: Set<String>,
    onFolderVisibilityChange: (String, Boolean) -> Unit,
    onBack: () -> Unit,
    media: List<MediaItem> = emptyList(),
    folderSortOrder: String = "name_asc",
    groupBy: String = "none",
    gridColumns: Int = 2,
    gridStyle: String = "square",
    listViewSelected: Boolean = true,
    onOpenViewOptions: () -> Unit = {}
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val listState = rememberSaveable(saver = LazyListState.Saver) { LazyListState() }
    val coroutineScope = rememberCoroutineScope()
    var allFilesGranted by remember { mutableStateOf(hasAllFilesAccess()) }
    var query by rememberSaveable { mutableStateOf("") }
    var isSearchFocused by remember { mutableStateOf(false) }

    // Signal scroll activity to UiResponsivenessCoordinator so background indexing yields smoothly.
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }
            .distinctUntilChanged()
            .collect { UiResponsivenessCoordinator.setUiBusy("view_options_scroll", it) }
    }
    DisposableEffect(Unit) {
        onDispose { UiResponsivenessCoordinator.setUiBusy("view_options_scroll", false) }
    }

    // When All Files Access is already granted but Show Hidden Files is OFF, show cached hidden
    // folders immediately on frame 1 and refresh in the background via HiddenMediaScanner.
    var discoveredHiddenMedia by remember {
        mutableStateOf(
            if (!showHiddenFiles && allFilesGranted) ViewOptionsHiddenFolderCache.discoveredMedia else emptyList()
        )
    }
    LaunchedEffect(allFilesGranted, showHiddenFiles) {
        if (!showHiddenFiles && allFilesGranted) {
            val scanned = runCatching {
                HiddenMediaScanner.scanHiddenMedia(context.applicationContext, media)
            }.getOrDefault(emptyList())
            ViewOptionsHiddenFolderCache.discoveredMedia = scanned
            discoveredHiddenMedia = scanned
        } else if (showHiddenFiles) {
            discoveredHiddenMedia = emptyList()
        }
    }

    DisposableEffect(lifecycleOwner, showHiddenFiles) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val nowGranted = hasAllFilesAccess()
                val newlyGranted = !allFilesGranted && nowGranted
                allFilesGranted = nowGranted
                if (newlyGranted && showHiddenFiles) {
                    onRescanHiddenFiles()
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val regularFolderKeys = remember(folderPaths) {
        folderPaths.map { normalizeDeviceFolderPath(it).lowercase(Locale.ROOT) }.toSet()
    }

    val discoveredHiddenPaths = remember(discoveredHiddenMedia) {
        discoveredHiddenMedia.asSequence()
            .map { normalizeDeviceFolderPath(it.relativePath) }
            .distinctBy { it.lowercase(Locale.ROOT) }
            .toList()
    }

    val combinedMediaByFolder = remember(media, discoveredHiddenMedia) {
        (media + discoveredHiddenMedia)
            .groupBy { normalizeDeviceFolderPath(it.relativePath).lowercase(Locale.ROOT) }
    }

    val allFolderEntries = remember(
        folderPaths,
        hiddenFolders,
        discoveredHiddenPaths,
        regularFolderKeys,
        combinedMediaByFolder,
        showHiddenFiles
    ) {
        (folderPaths + hiddenFolders + discoveredHiddenPaths)
            .map(::normalizeDeviceFolderPath)
            .distinctBy { it.lowercase(Locale.ROOT) }
            .map { path ->
                val lowerPath = path.lowercase(Locale.ROOT)
                val items = combinedMediaByFolder[lowerPath].orEmpty()
                val latestItem = items.maxByOrNull { item ->
                    if (item.dateTakenMillis > 0L) item.dateTakenMillis else item.dateAddedSeconds * 1_000L
                }
                val latestTimestamp = latestItem?.let { item ->
                    if (item.dateTakenMillis > 0L) item.dateTakenMillis else item.dateAddedSeconds * 1_000L
                } ?: 0L
                val isHiddenOnly = !showHiddenFiles && lowerPath !in regularFolderKeys &&
                    discoveredHiddenPaths.any { it.equals(path, ignoreCase = true) }
                ViewOptionFolderEntry(
                    path = path,
                    name = path.substringAfterLast('/').ifBlank { "Internal storage" },
                    parentPath = path.substringBeforeLast('/', ""),
                    itemCount = items.size,
                    latestTimestampMillis = latestTimestamp,
                    coverUri = latestItem?.uri,
                    isHiddenOnlyFolder = isHiddenOnly
                )
            }
    }

    val hiddenOnlyFolderPaths = remember(allFolderEntries) {
        allFolderEntries.filter { it.isHiddenOnlyFolder }.map { it.path }
    }

    fun isEntryVisible(entry: ViewOptionFolderEntry): Boolean {
        if (entry.isHiddenOnlyFolder) return false
        return !isGalleryFolderHidden(entry.path, hiddenFolders)
    }

    fun toggleEntryVisibility(entry: ViewOptionFolderEntry, visible: Boolean) {
        if (entry.isHiddenOnlyFolder && visible && !showHiddenFiles) {
            // Enable hidden files scanning while keeping all other hidden-only folders off.
            hiddenOnlyFolderPaths.forEach { otherPath ->
                if (!otherPath.equals(entry.path, ignoreCase = true)) {
                    onFolderVisibilityChange(otherPath, false)
                }
            }
            onFolderVisibilityChange(entry.path, true)
            onShowHiddenFilesChange(true)
        } else {
            onFolderVisibilityChange(entry.path, visible)
        }
    }

    val sortedEntries = remember(allFolderEntries, folderSortOrder) {
        when (folderSortOrder) {
            "name_desc" -> allFolderEntries.sortedByDescending { it.name.lowercase(Locale.ROOT) }
            "newest" -> allFolderEntries.sortedWith(
                compareByDescending<ViewOptionFolderEntry> { it.latestTimestampMillis }
                    .thenBy { it.name.lowercase(Locale.ROOT) }
            )
            "oldest" -> allFolderEntries.sortedWith(
                compareBy<ViewOptionFolderEntry> {
                    if (it.latestTimestampMillis > 0L) it.latestTimestampMillis else Long.MAX_VALUE
                }.thenBy { it.name.lowercase(Locale.ROOT) }
            )
            "most_items" -> allFolderEntries.sortedWith(
                compareByDescending<ViewOptionFolderEntry> { it.itemCount }
                    .thenBy { it.name.lowercase(Locale.ROOT) }
            )
            "fewest_items" -> allFolderEntries.sortedWith(
                compareBy<ViewOptionFolderEntry> { it.itemCount }
                    .thenBy { it.name.lowercase(Locale.ROOT) }
            )
            else -> allFolderEntries.sortedBy { it.name.lowercase(Locale.ROOT) }
        }
    }

    val filteredEntries = remember(sortedEntries, query) {
        if (query.isBlank()) sortedEntries else sortedEntries.filter { entry ->
            FuzzySearchMatcher.matchesAny(query, entry.path, entry.name)
        }
    }

    val sections = remember(filteredEntries, groupBy) {
        if (groupBy == "none" || filteredEntries.isEmpty()) {
            listOf(ViewOptionFolderSection(key = "all", title = null, folders = filteredEntries))
        } else {
            val grouped = filteredEntries.groupBy { entry ->
                when (groupBy) {
                    "folder" -> entry.parentPath.ifBlank { "Device root" }
                    "initial" -> entry.name.firstOrNull()?.uppercaseChar()?.toString() ?: "#"
                    "month" -> formatViewOptionMonthKey(entry.latestTimestampMillis)
                    else -> ""
                }
            }
            val positionByPath = filteredEntries.withIndex().associate { (index, entry) -> entry.path to index }
            grouped.entries
                .sortedBy { (_, entries) ->
                    entries.minOfOrNull { positionByPath[it.path] ?: Int.MAX_VALUE } ?: Int.MAX_VALUE
                }
                .map { (key, entries) ->
                    val label = when (groupBy) {
                        "month" -> formatViewOptionMonthLabel(entries.firstOrNull()?.latestTimestampMillis ?: 0L)
                        "folder" -> key.substringAfterLast('/').ifBlank { "Device root" }
                        else -> key
                    }
                    ViewOptionFolderSection(key = key, title = label, folders = entries)
                }
        }
    }

    val columns = gridColumns.coerceIn(1, 6)

    // Offset by 2 for the Show Hidden Files row and Individual Folders header.
    val leadingHeaderItems = 2
    val scrollbarSections = remember(sections, listViewSelected, columns) {
        buildGroupedFastScrollSections(
            sections.map { section ->
                section.title to if (listViewSelected) {
                    section.folders.size
                } else {
                    (section.folders.size + columns - 1) / columns
                }
            }
        ).map { section ->
            section.copy(itemIndex = section.itemIndex + leadingHeaderItems)
        }
    }

    val scrollbarPreviewSections = remember(sections, listViewSelected, columns, folderSortOrder) {
        val result = ArrayList<FastScrollSection>()
        var itemIndex = leadingHeaderItems
        sections.forEach { section ->
            if (section.title != null) itemIndex += 1
            val rows = if (listViewSelected) {
                section.folders.map { listOf(it) }
            } else {
                section.folders.chunked(columns)
            }
            rows.forEach { row ->
                val folder = row.firstOrNull()
                if (folder != null) {
                    val label = when (folderSortOrder) {
                        "newest", "oldest" -> formatViewOptionDateLabel(folder.latestTimestampMillis)
                        "most_items", "fewest_items" ->
                            "${folder.itemCount} ${if (folder.itemCount == 1) "item" else "items"}"
                        else -> folder.name
                    }
                    result += FastScrollSection(itemIndex = itemIndex, label = label)
                }
                itemIndex += 1
            }
        }
        result
    }

    val showBackToTop by remember(listState) {
        derivedStateOf {
            listState.firstVisibleItemIndex > 4 ||
                listState.firstVisibleItemScrollOffset > 1200
        }
    }

    fun handleBack() {
        if (query.isNotEmpty()) {
            query = ""
            keyboardController?.hide()
            focusManager.clearFocus()
        } else if (isSearchFocused) {
            keyboardController?.hide()
            focusManager.clearFocus()
        } else {
            onBack()
        }
    }

    BackHandler(enabled = isSearchFocused || query.isNotEmpty()) {
        handleBack()
    }

    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val topListPadding = statusBarTop + 76.dp
    val bottomListPadding = navBarBottom + 28.dp

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .testTag("settings_card_view_options"),
            contentPadding = PaddingValues(
                top = topListPadding,
                bottom = bottomListPadding
            )
        ) {
            item(key = "show_hidden_files", contentType = "toggle") {
                val toggleHiddenFiles: (Boolean) -> Unit = { enabled ->
                    onShowHiddenFilesChange(enabled)
                    if (enabled && !allFilesGranted) {
                        requestAllFilesAccess(context)
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { toggleHiddenFiles(!showHiddenFiles) }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = "Show Hidden Files & Folders",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (showHiddenFiles && !allFilesGranted) {
                            Text(
                                text = "Grant All Files Access to read hidden folders",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    Switch(
                        checked = showHiddenFiles,
                        onCheckedChange = toggleHiddenFiles,
                        modifier = Modifier.testTag("settings_switch_show_hidden_files")
                    )
                }
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                )
            }

            item(key = "individual_folders_header", contentType = "header") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Individual Folders",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(12.dp))
                    Text(
                        text = if (query.isBlank()) {
                            allFolderEntries.size.toString()
                        } else {
                            "${filteredEntries.size}/${allFolderEntries.size}"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }

            if (filteredEntries.isEmpty()) {
                item(key = "empty_folders", contentType = "empty") {
                    Text(
                        text = if (allFolderEntries.isEmpty()) {
                            "Folders appear here after media is indexed"
                        } else {
                            "No folders match your search"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                    )
                }
            } else {
                sections.forEach { section ->
                    if (section.title != null) {
                        item(
                            key = "section_header_${section.key}",
                            contentType = "section_header"
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = section.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Spacer(Modifier.width(12.dp))
                                Text(
                                    text = section.folders.size.toString(),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }

                    if (listViewSelected) {
                        itemsIndexed(
                            items = section.folders,
                            key = { _, entry -> "${section.key}_${entry.path}" },
                            contentType = { _, _ -> "folder_row" }
                        ) { index, entry ->
                            val isVisible = isEntryVisible(entry)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { toggleEntryVisibility(entry, !isVisible) }
                                    .padding(horizontal = 16.dp, vertical = 10.dp)
                                    .testTag("settings_folder_visibility_row"),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                ViewOptionFolderCover(
                                    entry = entry,
                                    isVisible = isVisible,
                                    iconSize = 22.dp,
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                )
                                Spacer(Modifier.width(12.dp))
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    MiddleEllipsizedText(
                                        text = entry.name,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    if (entry.path.contains('/')) {
                                        MiddleEllipsizedText(
                                            text = entry.path,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                    }
                                }
                                Spacer(Modifier.width(12.dp))
                                Switch(
                                    checked = isVisible,
                                    onCheckedChange = { visible ->
                                        toggleEntryVisibility(entry, visible)
                                    },
                                    modifier = Modifier.testTag(
                                        "settings_switch_folder_${entry.path.hashCode()}"
                                    )
                                )
                            }
                            if (index < section.folders.lastIndex) {
                                HorizontalDivider(
                                    modifier = Modifier.padding(horizontal = 16.dp),
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
                                )
                            }
                        }
                    } else {
                        val rows = section.folders.chunked(columns)
                        itemsIndexed(
                            items = rows,
                            key = { rowIndex, row -> "${section.key}_row_${rowIndex}_${row.first().path}" },
                            contentType = { _, _ -> "folder_grid_row" }
                        ) { rowIndex, rowEntries ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                rowEntries.forEachIndexed { colIndex, entry ->
                                    val isVisible = isEntryVisible(entry)
                                    val tileAspectRatio = if (normalizeHomeGridStyle(gridStyle) == "masonry") {
                                        when ((rowIndex + colIndex) % 3) {
                                            0 -> 1f
                                            1 -> 0.85f
                                            else -> 1.15f
                                        }
                                    } else {
                                        1f
                                    }
                                    ViewOptionFolderGridTile(
                                        entry = entry,
                                        isVisible = isVisible,
                                        aspectRatio = tileAspectRatio,
                                        showPathSubtitle = columns <= 2,
                                        onToggle = { toggleEntryVisibility(entry, !isVisible) },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                repeat(columns - rowEntries.size) {
                                    Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            }
        }

        if (filteredEntries.isNotEmpty()) {
            HomeFastScrollbar(
                listState = listState,
                topContentPadding = topListPadding,
                bottomContentPadding = bottomListPadding,
                thumbColor = MaterialTheme.colorScheme.primary,
                sections = scrollbarSections,
                previewSections = scrollbarPreviewSections
            )
            CollectionBackToTopButton(
                visible = showBackToTop,
                onClick = { coroutineScope.launch { listState.scrollToItem(0) } },
                bottomPadding = navBarBottom + 16.dp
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
                        if (query.isEmpty()) {
                            Text(
                                text = "Search folders…",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        BasicTextField(
                            value = query,
                            onValueChange = { query = it },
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
                    if (query.isNotEmpty()) {
                        IconButton(
                            onClick = { query = "" },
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
}

@Composable
private fun ViewOptionFolderCover(
    entry: ViewOptionFolderEntry,
    isVisible: Boolean,
    iconSize: androidx.compose.ui.unit.Dp,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    Box(
        modifier = modifier
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .alpha(if (isVisible) 1f else 0.45f),
        contentAlignment = Alignment.Center
    ) {
        if (entry.coverUri != null) {
            AsyncImage(
                model = remember(entry.coverUri, context) {
                    ThumbnailUtils.buildThumbnailRequest(context, entry.coverUri, 240, 240)
                },
                contentDescription = entry.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Icon(
                imageVector = Icons.Default.Folder,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(iconSize)
            )
        }
    }
}

@Composable
private fun ViewOptionFolderGridTile(
    entry: ViewOptionFolderEntry,
    isVisible: Boolean,
    aspectRatio: Float,
    showPathSubtitle: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onToggle)
            .testTag("settings_folder_visibility_row"),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(aspectRatio)
                .clip(RoundedCornerShape(14.dp))
        ) {
            ViewOptionFolderCover(
                entry = entry,
                isVisible = isVisible,
                iconSize = 28.dp,
                modifier = Modifier.fillMaxSize()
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
                    .size(26.dp)
                    .testTag("settings_switch_folder_${entry.path.hashCode()}")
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
                text = entry.name,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.fillMaxWidth()
            )
            if (showPathSubtitle && entry.path.contains('/')) {
                MiddleEllipsizedText(
                    text = entry.path,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

private fun formatViewOptionMonthKey(timestampMillis: Long): String {
    if (timestampMillis <= 0L) return "0000-00"
    return SimpleDateFormat("yyyy-MM", Locale.ROOT).format(Date(timestampMillis))
}

private fun formatViewOptionMonthLabel(timestampMillis: Long): String {
    if (timestampMillis <= 0L) return "Other"
    return SimpleDateFormat("MMMM yyyy", Locale.getDefault()).format(Date(timestampMillis))
}

private fun formatViewOptionDateLabel(timestampMillis: Long): String {
    if (timestampMillis <= 0L) return "No items"
    return SimpleDateFormat("d MMM yyyy", Locale.getDefault()).format(Date(timestampMillis))
}
