package com.amresalehin.emregallery.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.files.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FilesScreen(
    isVisible: Boolean,
    bottomContentPadding: Dp,
    onOpenMenu: () -> Unit,
    onGlobalNavigationVisibilityChanged: (Boolean) -> Unit,
    onOpenMediaInViewer: (MediaItem, List<MediaItem>) -> Unit,
    onNotifyMediaStoreChanged: () -> Unit,
    onShowMessage: (String) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val hasAllFiles = remember(isVisible) { hasAllFilesAccess() }
    var storageVolumes by remember { mutableStateOf<List<StorageVolumeInfo>>(emptyList()) }
    var activeVolumeRoot by remember { mutableStateOf(FileExplorerEngine.primaryStorageRootPath()) }
    var currentPath by remember { mutableStateOf(FileExplorerEngine.primaryStorageRootPath()) }
    var customBookmarks by remember { mutableStateOf<List<QuickBookmark>>(emptyList()) }
    var entries by remember { mutableStateOf<List<FileEntry>>(emptyList()) }
    var isLoading by remember { mutableStateOf(false) }
    var refreshNonce by remember { mutableIntStateOf(0) }

    var sortOrder by remember { mutableStateOf(FileSortOrder()) }
    var viewMode by remember { mutableStateOf(FileViewMode.LIST) }
    var showHidden by remember { mutableStateOf(false) }

    // Search & smart category state
    var isSearchActive by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var searchRecursiveEnabled by remember { mutableStateOf(true) }
    var activeCategory by remember { mutableStateOf<FileCategory?>(null) }

    // Multi-select & clipboard state
    var selectedPaths by remember { mutableStateOf<Set<String>>(emptySet()) }
    var clipboard by remember { mutableStateOf<FileClipboard?>(null) }

    // Modals & sheets
    var showSortSheet by remember { mutableStateOf(false) }
    var showNewMenu by remember { mutableStateOf(false) }
    var showTopOverflow by remember { mutableStateOf(false) }
    var createDialogIsFolder by remember { mutableStateOf<Boolean?>(null) }
    var renameTarget by remember { mutableStateOf<FileEntry?>(null) }
    var deleteTargets by remember { mutableStateOf<List<FileEntry>>(emptyList()) }
    var compressTargets by remember { mutableStateOf<List<FileEntry>>(emptyList()) }
    var propertiesTarget by remember { mutableStateOf<FileEntry?>(null) }
    var propertiesInfo by remember { mutableStateOf<FilePropertiesInfo?>(null) }
    var propertiesLoading by remember { mutableStateOf(false) }
    var calculatingHash by remember { mutableStateOf(false) }
    var textEditorTarget by remember { mutableStateOf<Pair<FileEntry, String>?>(null) }
    var isBusyOperation by remember { mutableStateOf(false) }

    val isSelectionMode = selectedPaths.isNotEmpty()
    val isAtVolumeRoot = currentPath == activeVolumeRoot && activeCategory == null && !isSearchActive

    LaunchedEffect(isVisible, isSelectionMode) {
        if (isVisible) {
            onGlobalNavigationVisibilityChanged(!isSelectionMode)
        }
    }

    // Load storage volumes & bookmarks
    LaunchedEffect(isVisible, refreshNonce) {
        if (!isVisible) return@LaunchedEffect
        val loadedVolumes = withContext(Dispatchers.IO) {
            FileExplorerEngine.discoverStorageVolumes(context)
        }
        val loadedBookmarks = withContext(Dispatchers.IO) {
            FileExplorerEngine.loadCustomBookmarks(context)
        }
        storageVolumes = loadedVolumes
        customBookmarks = loadedBookmarks
        if (loadedVolumes.isNotEmpty() && loadedVolumes.none { it.rootPath == activeVolumeRoot }) {
            activeVolumeRoot = loadedVolumes.first().rootPath
            currentPath = activeVolumeRoot
        }
    }

    // Load directory / category / search results
    LaunchedEffect(
        isVisible,
        currentPath,
        showHidden,
        sortOrder,
        activeCategory,
        isSearchActive,
        searchQuery,
        searchRecursiveEnabled,
        refreshNonce
    ) {
        if (!isVisible) return@LaunchedEffect
        isLoading = true
        val loaded = withContext(Dispatchers.IO) {
            when {
                isSearchActive && searchQuery.isNotBlank() -> {
                    delay(180)
                    if (searchRecursiveEnabled) {
                        FileExplorerEngine.searchRecursive(currentPath, searchQuery, showHidden)
                    } else {
                        val q = searchQuery.trim().lowercase(Locale.ROOT)
                        FileExplorerEngine.listDirectory(currentPath, showHidden, sortOrder)
                            .filter { it.name.lowercase(Locale.ROOT).contains(q) }
                    }
                }
                activeCategory != null -> {
                    FileExplorerEngine.scanCategoryFiles(activeVolumeRoot, activeCategory!!, showHidden)
                }
                else -> {
                    FileExplorerEngine.listDirectory(currentPath, showHidden, sortOrder)
                }
            }
        }
        entries = loaded
        selectedPaths = selectedPaths.intersect(loaded.mapTo(HashSet()) { it.path })
        isLoading = false
    }

    // Load properties when requested
    LaunchedEffect(propertiesTarget) {
        val target = propertiesTarget ?: return@LaunchedEffect
        propertiesLoading = true
        propertiesInfo = withContext(Dispatchers.IO) {
            FileExplorerEngine.inspectProperties(target, includeSha256 = false)
        }
        propertiesLoading = false
    }

    fun triggerRefresh(notifyMediaStorePaths: List<String> = emptyList()) {
        if (notifyMediaStorePaths.isNotEmpty()) {
            FileExplorerEngine.notifyMediaScanner(context, notifyMediaStorePaths)
            onNotifyMediaStoreChanged()
        }
        refreshNonce++
    }

    fun navigateUp(): Boolean {
        if (activeCategory != null) {
            activeCategory = null
            return true
        }
        if (currentPath != activeVolumeRoot) {
            val parent = File(currentPath).parentFile
            if (parent != null && parent.absolutePath.startsWith(activeVolumeRoot)) {
                currentPath = parent.absolutePath
                return true
            } else {
                currentPath = activeVolumeRoot
                return true
            }
        }
        return false
    }

    fun openEntry(entry: FileEntry) {
        if (entry.isDirectory) {
            activeCategory = null
            isSearchActive = false
            searchQuery = ""
            currentPath = entry.path
            return
        }
        when {
            entry.isImage || entry.isVideo -> {
                val siblingMedia = entries
                    .filter { it.isImage || it.isVideo }
                    .map { FileExplorerEngine.toMediaItem(it) }
                val targetItem = siblingMedia.firstOrNull { it.name == entry.name && it.sizeBytes == entry.sizeBytes }
                    ?: FileExplorerEngine.toMediaItem(entry)
                val list = if (siblingMedia.isNotEmpty()) siblingMedia else listOf(targetItem)
                onOpenMediaInViewer(targetItem, list)
            }
            entry.isTextEditable -> {
                scope.launch {
                    val result = withContext(Dispatchers.IO) { FileExplorerEngine.readTextFile(entry.path) }
                    result.onSuccess { text ->
                        textEditorTarget = entry to text
                    }.onFailure { err ->
                        val opened = FileExplorerEngine.openWithSystemApp(context, entry)
                        if (!opened) onShowMessage(err.message ?: "Unable to open file")
                    }
                }
            }
            else -> {
                val opened = FileExplorerEngine.openWithSystemApp(context, entry)
                if (!opened) {
                    onShowMessage("No app found to open ${entry.name}")
                }
            }
        }
    }

    fun toggleSelection(path: String) {
        selectedPaths = if (path in selectedPaths) selectedPaths - path else selectedPaths + path
    }

    // Layered back navigation inside FilesScreen
    BackHandler(enabled = isVisible) {
        when {
            textEditorTarget != null -> textEditorTarget = null
            isSelectionMode -> selectedPaths = emptySet()
            isSearchActive -> {
                isSearchActive = false
                searchQuery = ""
            }
            navigateUp() -> Unit
            else -> onBack()
        }
    }

    val currentFolderName = remember(currentPath, activeVolumeRoot, activeCategory, storageVolumes) {
        when {
            activeCategory != null -> activeCategory!!.label
            currentPath == activeVolumeRoot -> storageVolumes.firstOrNull { it.rootPath == activeVolumeRoot }?.name ?: "Files"
            else -> File(currentPath).name.ifBlank { "Files" }
        }
    }

    val isCurrentBookmarked = remember(currentPath, customBookmarks) {
        customBookmarks.any { it.path == currentPath }
    }

    val defaultBookmarks = remember(activeVolumeRoot) {
        FileExplorerEngine.defaultQuickBookmarks(activeVolumeRoot)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .testTag("files_explorer_screen")
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
        ) {
            // Top App Bar
            FilesTopBar(
                title = currentFolderName,
                subtitle = when {
                    isSelectionMode -> "${selectedPaths.size} selected"
                    activeCategory != null -> "${entries.size} items"
                    currentPath == activeVolumeRoot -> "File Explorer"
                    else -> "${entries.size} items"
                },
                canNavigateUp = !isAtVolumeRoot,
                isSearchActive = isSearchActive,
                searchQuery = searchQuery,
                searchRecursive = searchRecursiveEnabled,
                viewMode = viewMode,
                isCurrentBookmarked = isCurrentBookmarked,
                showHidden = showHidden,
                showOverflow = showTopOverflow,
                onOverflowChange = { showTopOverflow = it },
                onMenuClick = onOpenMenu,
                onNavigateUp = { navigateUp() },
                onSearchToggle = {
                    isSearchActive = !isSearchActive
                    if (!isSearchActive) searchQuery = ""
                },
                onSearchQueryChange = { searchQuery = it },
                onToggleSearchRecursive = { searchRecursiveEnabled = !searchRecursiveEnabled },
                onToggleViewMode = {
                    viewMode = if (viewMode == FileViewMode.LIST) FileViewMode.GRID else FileViewMode.LIST
                },
                onOpenSortSheet = { showSortSheet = true },
                onToggleHidden = { showHidden = !showHidden },
                onRefresh = { triggerRefresh() },
                onNewFolder = { createDialogIsFolder = true },
                onNewTextFile = { createDialogIsFolder = false },
                onToggleBookmark = {
                    if (activeCategory == null) {
                        val added = FileExplorerEngine.toggleCustomBookmark(context, currentPath)
                        customBookmarks = FileExplorerEngine.loadCustomBookmarks(context)
                        onShowMessage(if (added) "Pinned folder to bookmarks" else "Removed from bookmarks")
                    }
                }
            )

            // Permission fallback banner (in case user revoked All Files Access in Settings)
            if (!hasAllFiles) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            Icons.Default.Warning,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onErrorContainer
                        )
                        Column(Modifier.weight(1f)) {
                            Text(
                                "All Files Access required",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                            Text(
                                "Grant storage access to browse and manage all files on this device.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                        FilledTonalButton(onClick = { requestAllFilesAccess(context) }) {
                            Text("Grant")
                        }
                    }
                }
            }

            // Breadcrumb bar (when browsing filesystem)
            if (activeCategory == null) {
                PathBreadcrumbBar(
                    rootPath = activeVolumeRoot,
                    rootLabel = storageVolumes.firstOrNull { it.rootPath == activeVolumeRoot }?.name ?: "Internal",
                    currentPath = currentPath,
                    onSelectPath = { target ->
                        isSearchActive = false
                        searchQuery = ""
                        currentPath = target
                    }
                )
            }

            // Persistent clipboard paste banner
            val activeClipboard = clipboard
            if (activeClipboard != null && activeCategory == null) {
                ClipboardBanner(
                    clipboard = activeClipboard,
                    isBusy = isBusyOperation,
                    onPasteHere = {
                        scope.launch {
                            isBusyOperation = true
                            val result = withContext(Dispatchers.IO) {
                                FileExplorerEngine.pasteClipboard(activeClipboard, currentPath)
                            }
                            isBusyOperation = false
                            if (result.successCount > 0) {
                                clipboard = null
                            }
                            onShowMessage(result.message)
                            triggerRefresh(result.affectedPaths)
                        }
                    },
                    onCancel = { clipboard = null }
                )
            }

            if (isBusyOperation || isLoading) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().height(2.dp)
                )
            }

            // Main content list or grid
            if (viewMode == FileViewMode.LIST) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = 14.dp,
                        end = 14.dp,
                        top = 6.dp,
                        bottom = bottomContentPadding + 76.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (isAtVolumeRoot) {
                        item(key = "storage_dashboard_header") {
                            FilesRootDashboard(
                                volumes = storageVolumes,
                                activeVolumeRoot = activeVolumeRoot,
                                defaultBookmarks = defaultBookmarks,
                                customBookmarks = customBookmarks,
                                onSelectVolume = { vol ->
                                    activeVolumeRoot = vol.rootPath
                                    currentPath = vol.rootPath
                                },
                                onSelectCategory = { cat ->
                                    activeCategory = cat
                                },
                                onSelectBookmark = { bm ->
                                    currentPath = bm.path
                                }
                            )
                        }
                    }

                    if (!isLoading && entries.isEmpty()) {
                        item(key = "empty_state") {
                            FilesEmptyState(
                                title = when {
                                    isSearchActive -> "No matching files"
                                    activeCategory != null -> "No ${activeCategory!!.label.lowercase(Locale.ROOT)} found"
                                    else -> "Folder is empty"
                                },
                                subtitle = when {
                                    isSearchActive -> "Try a different filename or extension"
                                    activeCategory != null -> "No files matched this category on this storage volume"
                                    else -> "Tap + to create a new folder or text file"
                                }
                            )
                        }
                    } else {
                        items(entries, key = { it.path }) { entry ->
                            FileListRow(
                                entry = entry,
                                selected = entry.path in selectedPaths,
                                selectionMode = isSelectionMode,
                                showParentPath = isSearchActive || activeCategory != null,
                                onClick = {
                                    if (isSelectionMode) toggleSelection(entry.path) else openEntry(entry)
                                },
                                onLongClick = { toggleSelection(entry.path) },
                                onAction = { action ->
                                    handleSingleFileAction(
                                        action = action,
                                        entry = entry,
                                        context = context,
                                        scope = scope,
                                        currentPath = currentPath,
                                        onOpen = { openEntry(entry) },
                                        onRename = { renameTarget = entry },
                                        onCopy = { clipboard = FileClipboard(ClipboardOperation.COPY, listOf(entry.path)) },
                                        onMove = { clipboard = FileClipboard(ClipboardOperation.MOVE, listOf(entry.path)) },
                                        onCompress = { compressTargets = listOf(entry) },
                                        onExtractFinished = { res ->
                                            onShowMessage(res.message)
                                            triggerRefresh(res.affectedPaths)
                                        },
                                        onDelete = { deleteTargets = listOf(entry) },
                                        onProperties = { propertiesTarget = entry },
                                        onBookmarkToggled = { added ->
                                            customBookmarks = FileExplorerEngine.loadCustomBookmarks(context)
                                            onShowMessage(if (added) "Pinned \"${entry.name}\"" else "Removed bookmark")
                                        },
                                        onMessage = onShowMessage,
                                        onBusyChange = { isBusyOperation = it }
                                    )
                                }
                            )
                        }
                    }
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 112.dp),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = 14.dp,
                        end = 14.dp,
                        top = 8.dp,
                        bottom = bottomContentPadding + 76.dp
                    ),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    gridItems(entries, key = { it.path }) { entry ->
                        FileGridCard(
                            entry = entry,
                            selected = entry.path in selectedPaths,
                            selectionMode = isSelectionMode,
                            onClick = {
                                if (isSelectionMode) toggleSelection(entry.path) else openEntry(entry)
                            },
                            onLongClick = { toggleSelection(entry.path) }
                        )
                    }
                }
            }
        }

        // Create New FAB (hidden in selection mode or category filter)
        AnimatedVisibility(
            visible = !isSelectionMode && activeCategory == null && !isSearchActive,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 20.dp, bottom = bottomContentPadding + 8.dp)
        ) {
            Box {
                FloatingActionButton(
                    onClick = { showNewMenu = true },
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.testTag("files_create_fab")
                ) {
                    Icon(Icons.Default.Add, contentDescription = "Create new")
                }
                DropdownMenu(
                    expanded = showNewMenu,
                    onDismissRequest = { showNewMenu = false }
                ) {
                    DropdownMenuItem(
                        text = { Text("New folder") },
                        leadingIcon = { Icon(Icons.Default.CreateNewFolder, contentDescription = null) },
                        onClick = {
                            showNewMenu = false
                            createDialogIsFolder = true
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("New text file") },
                        leadingIcon = { Icon(Icons.Default.Description, contentDescription = null) },
                        onClick = {
                            showNewMenu = false
                            createDialogIsFolder = false
                        }
                    )
                }
            }
        }

        // Multi-Select Floating Action Toolbar
        AnimatedVisibility(
            visible = isSelectionMode,
            enter = fadeIn() + slideInVertically { it / 2 },
            exit = fadeOut() + slideOutVertically { it / 2 },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            val selectedEntries = remember(entries, selectedPaths) {
                entries.filter { it.path in selectedPaths }
            }
            FilesSelectionToolbar(
                selectedCount = selectedPaths.size,
                allSelected = selectedPaths.size == entries.size && entries.isNotEmpty(),
                onClose = { selectedPaths = emptySet() },
                onSelectAllToggle = {
                    selectedPaths = if (selectedPaths.size == entries.size) {
                        emptySet()
                    } else {
                        entries.mapTo(HashSet()) { it.path }
                    }
                },
                onCopy = {
                    clipboard = FileClipboard(ClipboardOperation.COPY, selectedPaths.toList())
                    selectedPaths = emptySet()
                    onShowMessage("Ready to copy — open destination and tap Paste")
                },
                onMove = {
                    clipboard = FileClipboard(ClipboardOperation.MOVE, selectedPaths.toList())
                    selectedPaths = emptySet()
                    onShowMessage("Ready to move — open destination and tap Paste")
                },
                onCompress = {
                    compressTargets = selectedEntries
                },
                onShare = {
                    val shared = FileExplorerEngine.shareFiles(context, selectedEntries)
                    if (!shared) onShowMessage("Select at least one file to share")
                    selectedPaths = emptySet()
                },
                onDelete = {
                    deleteTargets = selectedEntries
                }
            )
        }
    }

    // Dialogs & Sheets
    if (showSortSheet) {
        FileSortAndViewSheet(
            sortOrder = sortOrder,
            viewMode = viewMode,
            showHidden = showHidden,
            onSortOrderChange = { sortOrder = it },
            onViewModeChange = { viewMode = it },
            onShowHiddenChange = { showHidden = it },
            onDismiss = { showSortSheet = false }
        )
    }

    createDialogIsFolder?.let { isFolder ->
        CreateFileItemDialog(
            isFolder = isFolder,
            onDismiss = { createDialogIsFolder = null },
            onConfirm = { name ->
                createDialogIsFolder = null
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        if (isFolder) {
                            FileExplorerEngine.createFolder(currentPath, name)
                        } else {
                            FileExplorerEngine.createTextFile(currentPath, name)
                        }
                    }
                    onShowMessage(result.message)
                    triggerRefresh(result.affectedPaths)
                }
            }
        )
    }

    renameTarget?.let { target ->
        RenameFileItemDialog(
            entry = target,
            onDismiss = { renameTarget = null },
            onConfirm = { newName ->
                renameTarget = null
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        FileExplorerEngine.rename(target.path, newName)
                    }
                    onShowMessage(result.message)
                    triggerRefresh(result.affectedPaths)
                }
            }
        )
    }

    if (compressTargets.isNotEmpty()) {
        val targets = compressTargets
        val defaultName = if (targets.size == 1) {
            "${File(targets.first().path).nameWithoutExtension.ifBlank { targets.first().name }}.zip"
        } else {
            "archive_${SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())}.zip"
        }
        CompressZipDialog(
            itemCount = targets.size,
            defaultArchiveName = defaultName,
            onDismiss = { compressTargets = emptyList() },
            onConfirm = { zipFileName ->
                compressTargets = emptyList()
                selectedPaths = emptySet()
                scope.launch {
                    isBusyOperation = true
                    val destZip = File(currentPath, zipFileName).absolutePath
                    val result = withContext(Dispatchers.IO) {
                        FileExplorerEngine.compressToZip(targets.map { it.path }, destZip)
                    }
                    isBusyOperation = false
                    onShowMessage(result.message)
                    triggerRefresh(result.affectedPaths)
                }
            }
        )
    }

    if (deleteTargets.isNotEmpty()) {
        val targets = deleteTargets
        DeleteFilesConfirmDialog(
            targets = targets,
            onDismiss = { deleteTargets = emptyList() },
            onConfirm = {
                deleteTargets = emptyList()
                selectedPaths = emptySet()
                scope.launch {
                    isBusyOperation = true
                    val result = withContext(Dispatchers.IO) {
                        FileExplorerEngine.deletePaths(targets.map { it.path })
                    }
                    isBusyOperation = false
                    onShowMessage(result.message)
                    triggerRefresh(result.affectedPaths)
                }
            }
        )
    }

    if (propertiesTarget != null) {
        FilePropertiesDialog(
            properties = propertiesInfo,
            loading = propertiesLoading,
            calculatingHash = calculatingHash,
            onCalculateSha256 = {
                val target = propertiesTarget ?: return@FilePropertiesDialog
                scope.launch {
                    calculatingHash = true
                    val hash = withContext(Dispatchers.IO) {
                        FileExplorerEngine.computeSha256(File(target.path))
                    }
                    propertiesInfo = propertiesInfo?.copy(sha256 = hash ?: "Unavailable")
                    calculatingHash = false
                }
            },
            onDismiss = {
                propertiesTarget = null
                propertiesInfo = null
                calculatingHash = false
            }
        )
    }

    textEditorTarget?.let { (entry, text) ->
        TextFileEditorDialog(
            entry = entry,
            initialText = text,
            onSave = { updated ->
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        FileExplorerEngine.writeTextFile(entry.path, updated)
                    }
                    result.onSuccess {
                        onShowMessage("Saved ${entry.name}")
                        textEditorTarget = null
                        triggerRefresh(listOf(entry.path))
                    }.onFailure { err ->
                        onShowMessage("Failed to save: ${err.message}")
                    }
                }
            },
            onDismiss = { textEditorTarget = null }
        )
    }
}

private enum class SingleFileAction {
    OPEN, OPEN_WITH, RENAME, COPY, MOVE, COMPRESS, EXTRACT, SHARE, BOOKMARK, PROPERTIES, DELETE
}

private fun handleSingleFileAction(
    action: SingleFileAction,
    entry: FileEntry,
    context: android.content.Context,
    scope: kotlinx.coroutines.CoroutineScope,
    currentPath: String,
    onOpen: () -> Unit,
    onRename: () -> Unit,
    onCopy: () -> Unit,
    onMove: () -> Unit,
    onCompress: () -> Unit,
    onExtractFinished: (FileOperationResult) -> Unit,
    onDelete: () -> Unit,
    onProperties: () -> Unit,
    onBookmarkToggled: (Boolean) -> Unit,
    onMessage: (String) -> Unit,
    onBusyChange: (Boolean) -> Unit
) {
    when (action) {
        SingleFileAction.OPEN -> onOpen()
        SingleFileAction.OPEN_WITH -> {
            if (!FileExplorerEngine.openWithSystemApp(context, entry)) {
                onMessage("No app found to open ${entry.name}")
            }
        }
        SingleFileAction.RENAME -> onRename()
        SingleFileAction.COPY -> {
            onCopy()
            onMessage("Copied \"${entry.name}\" — navigate & tap Paste")
        }
        SingleFileAction.MOVE -> {
            onMove()
            onMessage("Cut \"${entry.name}\" — navigate & tap Paste")
        }
        SingleFileAction.COMPRESS -> onCompress()
        SingleFileAction.EXTRACT -> {
            scope.launch {
                onBusyChange(true)
                val res = withContext(Dispatchers.IO) {
                    FileExplorerEngine.extractZip(entry.path, currentPath)
                }
                onBusyChange(false)
                onExtractFinished(res)
            }
        }
        SingleFileAction.SHARE -> {
            if (!FileExplorerEngine.shareFiles(context, listOf(entry))) {
                onMessage("Cannot share folders directly — compress to ZIP first")
            }
        }
        SingleFileAction.BOOKMARK -> {
            val added = FileExplorerEngine.toggleCustomBookmark(context, entry.path)
            onBookmarkToggled(added)
        }
        SingleFileAction.PROPERTIES -> onProperties()
        SingleFileAction.DELETE -> onDelete()
    }
}

@Composable
private fun FilesTopBar(
    title: String,
    subtitle: String,
    canNavigateUp: Boolean,
    isSearchActive: Boolean,
    searchQuery: String,
    searchRecursive: Boolean,
    viewMode: FileViewMode,
    isCurrentBookmarked: Boolean,
    showHidden: Boolean,
    showOverflow: Boolean,
    onOverflowChange: (Boolean) -> Unit,
    onMenuClick: () -> Unit,
    onNavigateUp: () -> Unit,
    onSearchToggle: () -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onToggleSearchRecursive: () -> Unit,
    onToggleViewMode: () -> Unit,
    onOpenSortSheet: () -> Unit,
    onToggleHidden: () -> Unit,
    onRefresh: () -> Unit,
    onNewFolder: () -> Unit,
    onNewTextFile: () -> Unit,
    onToggleBookmark: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 3.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 8.dp)
    ) {
        if (isSearchActive) {
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onSearchToggle) {
                        Icon(Icons.Default.Close, contentDescription = "Close search")
                    }
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = onSearchQueryChange,
                        placeholder = { Text("Search files & folders…") },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Color.Transparent,
                            unfocusedBorderColor = Color.Transparent
                        ),
                        modifier = Modifier.weight(1f)
                    )
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { onSearchQueryChange("") }) {
                            Icon(Icons.Default.Clear, contentDescription = "Clear query")
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    FilterChip(
                        selected = searchRecursive,
                        onClick = onToggleSearchRecursive,
                        label = { Text("Include subfolders") },
                        leadingIcon = {
                            if (searchRecursive) {
                                Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                        }
                    )
                }
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = if (canNavigateUp) onNavigateUp else onMenuClick) {
                    Icon(
                        imageVector = if (canNavigateUp) Icons.Default.ArrowUpward else Icons.Default.Menu,
                        contentDescription = if (canNavigateUp) "Up folder" else "Open menu"
                    )
                }
                Column(modifier = Modifier.weight(1f).padding(horizontal = 4.dp)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                }
                IconButton(onClick = onSearchToggle) {
                    Icon(Icons.Default.Search, contentDescription = "Search files")
                }
                IconButton(onClick = onToggleViewMode) {
                    Icon(
                        imageVector = if (viewMode == FileViewMode.LIST) Icons.Default.GridView else Icons.Default.ViewAgenda,
                        contentDescription = "Toggle view mode"
                    )
                }
                IconButton(onClick = onOpenSortSheet) {
                    Icon(Icons.Default.SwapVert, contentDescription = "Sort options")
                }
                Box {
                    IconButton(onClick = { onOverflowChange(true) }) {
                        Icon(Icons.Default.MoreVert, contentDescription = "More options")
                    }
                    DropdownMenu(
                        expanded = showOverflow,
                        onDismissRequest = { onOverflowChange(false) }
                    ) {
                        DropdownMenuItem(
                            text = { Text("New folder") },
                            leadingIcon = { Icon(Icons.Default.CreateNewFolder, contentDescription = null) },
                            onClick = { onOverflowChange(false); onNewFolder() }
                        )
                        DropdownMenuItem(
                            text = { Text("New text file") },
                            leadingIcon = { Icon(Icons.Default.Description, contentDescription = null) },
                            onClick = { onOverflowChange(false); onNewTextFile() }
                        )
                        DropdownMenuItem(
                            text = { Text(if (isCurrentBookmarked) "Unpin folder" else "Pin folder") },
                            leadingIcon = {
                                Icon(
                                    if (isCurrentBookmarked) Icons.Default.BookmarkRemove else Icons.Default.BookmarkAdd,
                                    contentDescription = null
                                )
                            },
                            onClick = { onOverflowChange(false); onToggleBookmark() }
                        )
                        DropdownMenuItem(
                            text = { Text(if (showHidden) "Hide dotfiles" else "Show hidden files") },
                            leadingIcon = {
                                Icon(
                                    if (showHidden) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = null
                                )
                            },
                            onClick = { onOverflowChange(false); onToggleHidden() }
                        )
                        DropdownMenuItem(
                            text = { Text("Refresh") },
                            leadingIcon = { Icon(Icons.Default.Refresh, contentDescription = null) },
                            onClick = { onOverflowChange(false); onRefresh() }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PathBreadcrumbBar(
    rootPath: String,
    rootLabel: String,
    currentPath: String,
    onSelectPath: (String) -> Unit
) {
    val segments = remember(rootPath, rootLabel, currentPath) {
        val list = mutableListOf(rootLabel to rootPath)
        val relative = currentPath.removePrefix(rootPath).trimStart('/')
        if (relative.isNotBlank()) {
            var acc = rootPath
            relative.split('/').filter { it.isNotBlank() }.forEach { part ->
                acc = "$acc/$part"
                list.add(part to acc)
            }
        }
        list
    }
    val scrollState = rememberScrollState()
    LaunchedEffect(segments.size) {
        scrollState.animateScrollTo(scrollState.maxValue)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(scrollState)
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        segments.forEachIndexed { index, (label, path) ->
            val isLast = index == segments.lastIndex
            if (index > 0) {
                Icon(
                    imageVector = Icons.Default.ChevronRight,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (isLast) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
                onClick = { onSelectPath(path) }
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (isLast) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (isLast) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        }
    }
}

@Composable
private fun ClipboardBanner(
    clipboard: FileClipboard,
    isBusy: Boolean,
    onPasteHere: () -> Unit,
    onCancel: () -> Unit
) {
    val verb = if (clipboard.operation == ClipboardOperation.COPY) "Copy" else "Move"
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.tertiaryContainer,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 4.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = if (clipboard.operation == ClipboardOperation.COPY) Icons.Default.ContentCopy else Icons.Default.DriveFileMove,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onTertiaryContainer,
                modifier = Modifier.size(20.dp)
            )
            Text(
                text = "$verb ${clipboard.sourcePaths.size} ${if (clipboard.sourcePaths.size == 1) "item" else "items"}",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onTertiaryContainer,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onCancel, enabled = !isBusy) {
                Text("Cancel")
            }
            Button(
                onClick = onPasteHere,
                enabled = !isBusy,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Icon(Icons.Default.ContentPaste, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Paste")
            }
        }
    }
}

@Composable
private fun FilesRootDashboard(
    volumes: List<StorageVolumeInfo>,
    activeVolumeRoot: String,
    defaultBookmarks: List<QuickBookmark>,
    customBookmarks: List<QuickBookmark>,
    onSelectVolume: (StorageVolumeInfo) -> Unit,
    onSelectCategory: (FileCategory) -> Unit,
    onSelectBookmark: (QuickBookmark) -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Storage volume cards
        if (volumes.isNotEmpty()) {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                items(volumes, key = { it.rootPath }) { vol ->
                    val selected = vol.rootPath == activeVolumeRoot
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f) else MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(
                            width = if (selected) 1.5.dp else 1.dp,
                            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                        ),
                        onClick = { onSelectVolume(vol) },
                        modifier = Modifier.width(if (volumes.size == 1) 330.dp else 256.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Default.Storage,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = vol.name,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${formatBytes(vol.freeBytes)} free of ${formatBytes(vol.totalBytes)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            LinearProgressIndicator(
                                progress = { vol.usedFraction },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(CircleShape)
                            )
                        }
                    }
                }
            }
        }

        // Smart Categories Row
        val categories = remember {
            listOf(
                FileCategory.IMAGES to Icons.Default.Image,
                FileCategory.VIDEOS to Icons.Default.Videocam,
                FileCategory.AUDIO to Icons.Default.Audiotrack,
                FileCategory.DOCUMENTS to Icons.Default.Description,
                FileCategory.ARCHIVES to Icons.Default.Archive,
                FileCategory.APKS to Icons.Default.Apps,
                FileCategory.LARGE_FILES to Icons.Default.Storage,
                FileCategory.RECENT to Icons.Default.History
            )
        }
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            items(categories, key = { it.first.name }) { (cat, icon) ->
                AssistChip(
                    onClick = { onSelectCategory(cat) },
                    label = { Text(cat.label) },
                    leadingIcon = {
                        Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
                    },
                    shape = RoundedCornerShape(14.dp)
                )
            }
        }

        // Quick Folders & Pinned Bookmarks
        val allBookmarks = remember(defaultBookmarks, customBookmarks) {
            (customBookmarks + defaultBookmarks).distinctBy { it.path }
        }
        if (allBookmarks.isNotEmpty()) {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                items(allBookmarks, key = { it.path }) { bm ->
                    SuggestionChip(
                        onClick = { onSelectBookmark(bm) },
                        label = { Text(bm.label, maxLines = 1) },
                        icon = {
                            Icon(
                                imageVector = if (bm.isCustom) Icons.Default.Star else Icons.Default.Folder,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                                tint = if (bm.isCustom) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        },
                        shape = RoundedCornerShape(14.dp)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileListRow(
    entry: FileEntry,
    selected: Boolean,
    selectionMode: Boolean,
    showParentPath: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onAction: (SingleFileAction) -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val dateFormatter = remember { SimpleDateFormat("d MMM yyyy", Locale.ENGLISH) }

    val subtitle = remember(entry, showParentPath) {
        val primary = if (entry.isDirectory) {
            "${entry.childCount} ${if (entry.childCount == 1) "item" else "items"}"
        } else {
            val sizeStr = if (entry.sizeBytes == 0L) "0 B" else formatBytes(entry.sizeBytes)
            val dateStr = if (entry.lastModifiedMillis > 0L) dateFormatter.format(Date(entry.lastModifiedMillis)) else ""
            listOf(sizeStr, dateStr).filter { it.isNotBlank() }.joinToString(" · ")
        }
        if (showParentPath) {
            val parent = File(entry.path).parent?.substringAfterLast('/') ?: ""
            if (parent.isNotBlank()) "$primary · $parent" else primary
        } else {
            primary
        }
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        border = if (selected) BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)) else null,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            FileLeadingThumbnail(entry = entry, size = 44.dp)

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = entry.name,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = if (entry.isDirectory) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (entry.isHidden) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f) else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (selectionMode) {
                Icon(
                    imageVector = if (selected) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank,
                    contentDescription = if (selected) "Selected" else "Not selected",
                    tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Box {
                    IconButton(
                        onClick = { menuExpanded = true },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            Icons.Default.MoreVert,
                            contentDescription = "File options",
                            modifier = Modifier.size(20.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("Open") },
                            leadingIcon = { Icon(Icons.Default.FolderOpen, contentDescription = null) },
                            onClick = { menuExpanded = false; onAction(SingleFileAction.OPEN) }
                        )
                        if (!entry.isDirectory) {
                            DropdownMenuItem(
                                text = { Text("Open with…") },
                                leadingIcon = { Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null) },
                                onClick = { menuExpanded = false; onAction(SingleFileAction.OPEN_WITH) }
                            )
                        }
                        DropdownMenuItem(
                            text = { Text("Rename") },
                            leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null) },
                            onClick = { menuExpanded = false; onAction(SingleFileAction.RENAME) }
                        )
                        DropdownMenuItem(
                            text = { Text("Copy") },
                            leadingIcon = { Icon(Icons.Default.ContentCopy, contentDescription = null) },
                            onClick = { menuExpanded = false; onAction(SingleFileAction.COPY) }
                        )
                        DropdownMenuItem(
                            text = { Text("Move") },
                            leadingIcon = { Icon(Icons.Default.DriveFileMove, contentDescription = null) },
                            onClick = { menuExpanded = false; onAction(SingleFileAction.MOVE) }
                        )
                        DropdownMenuItem(
                            text = { Text("Compress to ZIP") },
                            leadingIcon = { Icon(Icons.Default.Archive, contentDescription = null) },
                            onClick = { menuExpanded = false; onAction(SingleFileAction.COMPRESS) }
                        )
                        if (entry.isZipArchive) {
                            DropdownMenuItem(
                                text = { Text("Extract here") },
                                leadingIcon = { Icon(Icons.Default.Unarchive, contentDescription = null) },
                                onClick = { menuExpanded = false; onAction(SingleFileAction.EXTRACT) }
                            )
                        }
                        if (!entry.isDirectory) {
                            DropdownMenuItem(
                                text = { Text("Share") },
                                leadingIcon = { Icon(Icons.Default.Share, contentDescription = null) },
                                onClick = { menuExpanded = false; onAction(SingleFileAction.SHARE) }
                            )
                        } else {
                            DropdownMenuItem(
                                text = { Text("Pin / Unpin folder") },
                                leadingIcon = { Icon(Icons.Default.BookmarkAdd, contentDescription = null) },
                                onClick = { menuExpanded = false; onAction(SingleFileAction.BOOKMARK) }
                            )
                        }
                        DropdownMenuItem(
                            text = { Text("Properties") },
                            leadingIcon = { Icon(Icons.Default.Info, contentDescription = null) },
                            onClick = { menuExpanded = false; onAction(SingleFileAction.PROPERTIES) }
                        )
                        HorizontalDivider()
                        DropdownMenuItem(
                            text = { Text("Delete", color = MaterialTheme.colorScheme.error) },
                            leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
                            onClick = { menuExpanded = false; onAction(SingleFileAction.DELETE) }
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileGridCard(
    entry: FileEntry,
    selected: Boolean,
    selectionMode: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        border = if (selected) BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary) else null,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                FileLeadingThumbnail(entry = entry, size = 56.dp)
                if (selectionMode) {
                    Icon(
                        imageVector = if (selected) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank,
                        contentDescription = null,
                        tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.align(Alignment.TopEnd).size(20.dp)
                    )
                }
            }
            Text(
                text = entry.name,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = if (entry.isDirectory) "${entry.childCount} items" else if (entry.sizeBytes == 0L) "0 B" else formatBytes(entry.sizeBytes),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun FileLeadingThumbnail(entry: FileEntry, size: Dp) {
    val context = LocalContext.current
    if (entry.isImage || entry.isVideo) {
        Box(
            modifier = Modifier
                .size(size)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
            contentAlignment = Alignment.Center
        ) {
            AsyncImage(
                model = ImageRequest.Builder(context)
                    .data(File(entry.path))
                    .crossfade(true)
                    .size(160)
                    .build(),
                contentDescription = entry.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            if (entry.isVideo) {
                Surface(
                    shape = CircleShape,
                    color = Color.Black.copy(alpha = 0.55f),
                    modifier = Modifier.size(22.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }
        }
    } else {
        val (icon, tint, containerColor) = resolveFileVisualStyle(entry)
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = containerColor,
            modifier = Modifier.size(size)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(size * 0.54f)
                )
            }
        }
    }
}

@Composable
private fun resolveFileVisualStyle(entry: FileEntry): Triple<ImageVector, Color, Color> {
    return when {
        entry.isDirectory -> Triple(
            Icons.Default.Folder,
            MaterialTheme.colorScheme.primary,
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
        )
        entry.category == FileCategory.AUDIO -> Triple(
            Icons.Default.Audiotrack,
            Color(0xFF9C27B0),
            Color(0xFF9C27B0).copy(alpha = 0.14f)
        )
        entry.category == FileCategory.DOCUMENTS -> Triple(
            Icons.Default.Description,
            Color(0xFF1976D2),
            Color(0xFF1976D2).copy(alpha = 0.14f)
        )
        entry.category == FileCategory.ARCHIVES -> Triple(
            Icons.Default.Archive,
            Color(0xFFE65100),
            Color(0xFFE65100).copy(alpha = 0.14f)
        )
        entry.category == FileCategory.APKS -> Triple(
            Icons.Default.Apps,
            Color(0xFF2E7D32),
            Color(0xFF2E7D32).copy(alpha = 0.14f)
        )
        entry.isTextEditable -> Triple(
            Icons.Default.Notes,
            Color(0xFF00796B),
            Color(0xFF00796B).copy(alpha = 0.14f)
        )
        else -> Triple(
            Icons.Default.InsertDriveFile,
            MaterialTheme.colorScheme.onSurfaceVariant,
            MaterialTheme.colorScheme.surfaceContainerHigh
        )
    }
}

@Composable
private fun FilesSelectionToolbar(
    selectedCount: Int,
    allSelected: Boolean,
    onClose: () -> Unit,
    onSelectAllToggle: () -> Unit,
    onCopy: () -> Unit,
    onMove: () -> Unit,
    onCompress: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        tonalElevation = 8.dp,
        shadowElevation = 12.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        modifier = Modifier
            .fillMaxWidth()
            .height(64.dp)
            .testTag("files_selection_toolbar")
    ) {
        Row(
            modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose, modifier = Modifier.size(40.dp)) {
                    Icon(Icons.Default.Close, contentDescription = "Cancel selection", modifier = Modifier.size(20.dp))
                }
                Text(
                    text = "$selectedCount",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
                IconButton(onClick = onSelectAllToggle, modifier = Modifier.size(40.dp)) {
                    Icon(
                        imageVector = if (allSelected) Icons.Default.Deselect else Icons.Default.SelectAll,
                        contentDescription = if (allSelected) "Deselect all" else "Select all",
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onCopy, modifier = Modifier.size(40.dp)) {
                    Icon(Icons.Default.ContentCopy, contentDescription = "Copy selected", modifier = Modifier.size(20.dp))
                }
                IconButton(onClick = onMove, modifier = Modifier.size(40.dp)) {
                    Icon(Icons.Default.DriveFileMove, contentDescription = "Move selected", modifier = Modifier.size(20.dp))
                }
                IconButton(onClick = onCompress, modifier = Modifier.size(40.dp)) {
                    Icon(Icons.Default.Archive, contentDescription = "Compress to ZIP", modifier = Modifier.size(20.dp))
                }
                IconButton(onClick = onShare, modifier = Modifier.size(40.dp)) {
                    Icon(Icons.Default.Share, contentDescription = "Share selected", modifier = Modifier.size(20.dp))
                }
                IconButton(onClick = onDelete, modifier = Modifier.size(40.dp)) {
                    Icon(
                        Icons.Default.Delete,
                        contentDescription = "Delete selected",
                        modifier = Modifier.size(20.dp),
                        tint = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    }
}

@Composable
private fun FilesEmptyState(title: String, subtitle: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 64.dp, horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.size(72.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Default.FolderOpen,
                    contentDescription = null,
                    modifier = Modifier.size(34.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold
        )
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
