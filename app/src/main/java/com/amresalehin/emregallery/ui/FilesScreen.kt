package com.amresalehin.emregallery.ui

import android.net.Uri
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
import androidx.compose.foundation.lazy.grid.GridItemSpan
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
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.files.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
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
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    // Re-check MANAGE_EXTERNAL_STORAGE on ON_RESUME so returning from Settings refreshes immediately
    var resumeTick by remember { mutableIntStateOf(0) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                resumeTick++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val hasAllFiles = remember(isVisible, resumeTick) { hasAllFilesAccess() }

    val initialRoot = remember { FileExplorerEngine.primaryStorageRootPath() }
    var storageVolumes by remember { mutableStateOf<List<StorageVolumeInfo>>(emptyList()) }
    var tabs by remember {
        mutableStateOf(
            listOf(
                FileExplorerTab(
                    id = "tab_main",
                    volumeRoot = initialRoot,
                    currentPath = initialRoot,
                    isOnLanding = true
                )
            )
        )
    }
    var activeTabId by remember { mutableStateOf("tab_main") }
    val activeTab = remember(tabs, activeTabId) {
        tabs.firstOrNull { it.id == activeTabId } ?: tabs.first()
    }
    val activeVolumeRoot = activeTab.volumeRoot
    val currentPath = activeTab.currentPath
    val activeCategory = activeTab.activeCategory

    fun updateActiveTab(transform: (FileExplorerTab) -> FileExplorerTab) {
        tabs = tabs.map { if (it.id == activeTab.id) transform(it) else it }
    }

    fun navigateToPath(targetPath: String, newVolumeRoot: String? = null) {
        val resolvedRoot = newVolumeRoot ?: storageVolumes
            .firstOrNull { FileExplorerHardening.isWithinRoot(targetPath, it.rootPath) }
            ?.rootPath
            ?: activeVolumeRoot
        updateActiveTab {
            it.copy(
                volumeRoot = resolvedRoot,
                currentPath = targetPath,
                activeCategory = null,
                isOnLanding = false
            )
        }
        FilesPreferencesStore.recordRecentDirectory(context, targetPath)
    }

    var customBookmarks by remember { mutableStateOf<List<QuickBookmark>>(emptyList()) }
    var trashCount by remember { mutableIntStateOf(0) }
    var entries by remember { mutableStateOf<List<FileEntry>>(emptyList()) }
    var isLoading by remember { mutableStateOf(false) }
    var isRefreshing by remember { mutableStateOf(false) }
    var refreshNonce by remember { mutableIntStateOf(0) }

    // Persisted display preferences
    var sortOrder by remember { mutableStateOf(FilesPreferencesStore.loadSortOrder(context)) }
    var groupBy by remember { mutableStateOf(FilesPreferencesStore.loadGroupBy(context)) }
    var viewMode by remember { mutableStateOf(FilesPreferencesStore.loadViewMode(context)) }
    var gridColumns by remember { mutableIntStateOf(FilesPreferencesStore.loadGridColumns(context)) }
    var showHidden by remember { mutableStateOf(FilesPreferencesStore.loadShowHidden(context)) }

    // Search state
    var isSearchActive by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var searchRecursiveEnabled by remember { mutableStateOf(true) }

    // Multi-select & clipboard
    var selectedPaths by remember { mutableStateOf<Set<String>>(emptySet()) }
    var clipboard by remember { mutableStateOf<FileClipboard?>(null) }

    // Standard dialogs
    var showSortSheet by remember { mutableStateOf(false) }
    var showTabSwitcher by remember { mutableStateOf(false) }
    var showNewMenu by remember { mutableStateOf(false) }
    var showTopOverflow by remember { mutableStateOf(false) }
    var createDialogIsFolder by remember { mutableStateOf<Boolean?>(null) }
    var renameTarget by remember { mutableStateOf<FileEntry?>(null) }
    var batchRenameTargets by remember { mutableStateOf<List<FileEntry>>(emptyList()) }
    var deleteTargets by remember { mutableStateOf<List<FileEntry>>(emptyList()) }
    var compressTargets by remember { mutableStateOf<List<FileEntry>>(emptyList()) }

    // Properties & multi-hash state
    var propertiesTarget by remember { mutableStateOf<FileEntry?>(null) }
    var propertiesInfo by remember { mutableStateOf<FilePropertiesInfo?>(null) }
    var propertiesLoading by remember { mutableStateOf(false) }
    var multiHashResult by remember { mutableStateOf<MultiHashResult?>(null) }
    var computingHashes by remember { mutableStateOf(false) }

    // Universal built-in viewers
    var pdfViewerTarget by remember { mutableStateOf<FileEntry?>(null) }
    var audioPlayerTarget by remember { mutableStateOf<FileEntry?>(null) }
    var zipBrowserTarget by remember { mutableStateOf<FileEntry?>(null) }
    var apkInspectorTarget by remember { mutableStateOf<FileEntry?>(null) }
    var hexViewerTarget by remember { mutableStateOf<FileEntry?>(null) }
    var textEditorTarget by remember { mutableStateOf<Pair<FileEntry, String>?>(null) }

    // Power tool sheets
    var showStorageAnalyzer by remember { mutableStateOf(false) }
    var showDuplicateFinder by remember { mutableStateOf(false) }
    var showRecycleBin by remember { mutableStateOf(false) }

    var isBusyOperation by remember { mutableStateOf(false) }

    val isSelectionMode = selectedPaths.isNotEmpty()
    val isOnLanding = activeTab.isOnLanding && activeCategory == null && !isSearchActive
    val hasOpenViewerOrSheet = pdfViewerTarget != null ||
        audioPlayerTarget != null ||
        zipBrowserTarget != null ||
        apkInspectorTarget != null ||
        hexViewerTarget != null ||
        textEditorTarget != null ||
        showStorageAnalyzer ||
        showDuplicateFinder ||
        showRecycleBin

    LaunchedEffect(isVisible, isSelectionMode) {
        if (isVisible) {
            onGlobalNavigationVisibilityChanged(!isSelectionMode)
        }
    }

    // Refresh volumes, bookmarks, and trash count
    LaunchedEffect(isVisible, refreshNonce, resumeTick) {
        if (!isVisible) return@LaunchedEffect
        val (loadedVolumes, loadedBookmarks, trashed) = withContext(Dispatchers.IO) {
            Triple(
                FileExplorerEngine.discoverStorageVolumes(context),
                FileExplorerEngine.loadCustomBookmarks(context),
                FileExplorerToolsEngine.listTrash(context).size
            )
        }
        storageVolumes = loadedVolumes
        customBookmarks = loadedBookmarks
        trashCount = trashed
        if (loadedVolumes.isNotEmpty() && loadedVolumes.none { it.rootPath == activeVolumeRoot }) {
            val fallback = loadedVolumes.first().rootPath
            updateActiveTab { it.copy(volumeRoot = fallback, currentPath = fallback) }
        }
    }

    // Load directory / category / search results
    LaunchedEffect(
        isVisible,
        isOnLanding,
        currentPath,
        activeVolumeRoot,
        showHidden,
        sortOrder,
        activeCategory,
        isSearchActive,
        searchQuery,
        searchRecursiveEnabled,
        refreshNonce,
        resumeTick
    ) {
        if (!isVisible) return@LaunchedEffect
        if (isOnLanding) {
            entries = emptyList()
            selectedPaths = emptySet()
            isLoading = false
            isRefreshing = false
            return@LaunchedEffect
        }
        isLoading = true
        val loaded = withContext(Dispatchers.IO) {
            when {
                isSearchActive && searchQuery.isNotBlank() -> {
                    delay(180)
                    val searchRoot = if (activeTab.isOnLanding) activeVolumeRoot else currentPath
                    val raw = if (searchRecursiveEnabled || activeTab.isOnLanding) {
                        FileExplorerEngine.searchRecursive(searchRoot, searchQuery, showHidden)
                    } else {
                        val q = searchQuery.trim().lowercase(Locale.ROOT)
                        FileExplorerEngine.listDirectory(currentPath, showHidden, sortOrder)
                            .filter { it.name.lowercase(Locale.ROOT).contains(q) }
                    }
                    FileExplorerEngine.sortEntries(raw, sortOrder)
                }
                activeCategory != null -> {
                    val scanned = FileExplorerEngine.scanCategoryFiles(activeVolumeRoot, activeCategory, showHidden)
                    FileExplorerEngine.sortEntries(scanned, sortOrder)
                }
                else -> {
                    FileExplorerEngine.listDirectory(currentPath, showHidden, sortOrder)
                }
            }
        }
        entries = loaded
        selectedPaths = selectedPaths.intersect(loaded.mapTo(HashSet()) { it.path })
        isLoading = false
        isRefreshing = false
    }

    val groupedEntries = remember(entries, groupBy) {
        FileExplorerEngine.groupEntries(entries, groupBy)
    }

    // Load properties when requested
    LaunchedEffect(propertiesTarget) {
        val target = propertiesTarget ?: return@LaunchedEffect
        propertiesLoading = true
        multiHashResult = null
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
            updateActiveTab { it.copy(activeCategory = null) }
            return true
        }
        if (!activeTab.isOnLanding) {
            if (currentPath != activeVolumeRoot) {
                val parent = File(currentPath).parentFile
                if (parent != null && FileExplorerHardening.isWithinRoot(parent.absolutePath, activeVolumeRoot)) {
                    navigateToPath(parent.absolutePath, activeVolumeRoot)
                } else {
                    navigateToPath(activeVolumeRoot, activeVolumeRoot)
                }
            } else {
                updateActiveTab { it.copy(isOnLanding = true) }
            }
            return true
        }
        return false
    }

    fun openEntry(entry: FileEntry) {
        if (entry.isDirectory) {
            isSearchActive = false
            searchQuery = ""
            navigateToPath(entry.path)
            return
        }
        when (FileExplorerHardening.resolveOpenStrategy(entry)) {
            FileOpenStrategy.GALLERY_VIEWER -> {
                val targetUri = Uri.fromFile(File(entry.path)).toString()
                val siblingMedia = entries
                    .filter { it.isImage || it.isVideo }
                    .map { FileExplorerEngine.toMediaItem(it) }
                val targetItem = siblingMedia.firstOrNull { it.uri == targetUri }
                    ?: FileExplorerEngine.toMediaItem(entry)
                val list = if (siblingMedia.any { it.uri == targetItem.uri }) siblingMedia else listOf(targetItem)
                onOpenMediaInViewer(targetItem, list)
            }
            FileOpenStrategy.PDF_VIEWER -> {
                pdfViewerTarget = entry
            }
            FileOpenStrategy.AUDIO_PLAYER -> {
                audioPlayerTarget = entry
            }
            FileOpenStrategy.ZIP_BROWSER -> {
                zipBrowserTarget = entry
            }
            FileOpenStrategy.APK_INSPECTOR -> {
                apkInspectorTarget = entry
            }
            FileOpenStrategy.TEXT_EDITOR -> {
                scope.launch {
                    val result = withContext(Dispatchers.IO) { FileExplorerEngine.readTextFile(entry.path) }
                    result.onSuccess { text ->
                        textEditorTarget = entry to text
                    }.onFailure { err ->
                        val opened = FileExplorerEngine.openWithSystemApp(context, entry)
                        if (!opened) {
                            onShowMessage(err.message ?: "Opening in Hex inspector")
                            hexViewerTarget = entry
                        }
                    }
                }
            }
            FileOpenStrategy.HEX_OR_EXTERNAL -> {
                val lower = entry.name.lowercase(Locale.ROOT)
                if (lower.endsWith(".tar") || lower.endsWith(".gz") || lower.endsWith(".tgz") || lower.endsWith(".tar.gz")) {
                    val destParent = File(entry.path).parent ?: currentPath
                    scope.launch {
                        isBusyOperation = true
                        val res = withContext(Dispatchers.IO) {
                            FileExplorerToolsEngine.extractTarOrGzip(entry.path, destParent)
                        }
                        isBusyOperation = false
                        onShowMessage(res.message)
                        triggerRefresh(res.affectedPaths)
                    }
                } else {
                    val opened = FileExplorerEngine.openWithSystemApp(context, entry)
                    if (!opened) {
                        hexViewerTarget = entry
                    }
                }
            }
        }
    }

    fun toggleSelection(path: String) {
        selectedPaths = if (path in selectedPaths) selectedPaths - path else selectedPaths + path
    }

    fun openNewTab(path: String? = null, volumeRoot: String = activeVolumeRoot) {
        val newId = "tab_${UUID.randomUUID().toString().take(8)}"
        val startOnLanding = path == null
        tabs = tabs + FileExplorerTab(
            id = newId,
            volumeRoot = volumeRoot,
            currentPath = path ?: volumeRoot,
            isOnLanding = startOnLanding
        )
        activeTabId = newId
        selectedPaths = emptySet()
        showTabSwitcher = false
    }

    fun closeTab(id: String) {
        if (tabs.size <= 1) {
            updateActiveTab {
                it.copy(
                    currentPath = it.volumeRoot,
                    activeCategory = null,
                    isOnLanding = true
                )
            }
            selectedPaths = emptySet()
            showTabSwitcher = false
            return
        }
        val remaining = tabs.filterNot { it.id == id }
        tabs = remaining
        if (activeTabId == id) {
            activeTabId = remaining.last().id
            selectedPaths = emptySet()
        }
    }

    // Gate BackHandler so Android 14–15 predictive back works natively when on landing page
    val shouldInterceptBack = isVisible && (
        hasOpenViewerOrSheet ||
            showTabSwitcher ||
            isSelectionMode ||
            isSearchActive ||
            activeCategory != null ||
            !activeTab.isOnLanding
        )
    BackHandler(enabled = shouldInterceptBack) {
        when {
            pdfViewerTarget != null -> pdfViewerTarget = null
            audioPlayerTarget != null -> audioPlayerTarget = null
            zipBrowserTarget != null -> zipBrowserTarget = null
            apkInspectorTarget != null -> apkInspectorTarget = null
            hexViewerTarget != null -> hexViewerTarget = null
            textEditorTarget != null -> textEditorTarget = null
            showStorageAnalyzer -> showStorageAnalyzer = false
            showDuplicateFinder -> showDuplicateFinder = false
            showRecycleBin -> showRecycleBin = false
            showTabSwitcher -> showTabSwitcher = false
            isSelectionMode -> selectedPaths = emptySet()
            isSearchActive -> {
                isSearchActive = false
                searchQuery = ""
            }
            navigateUp() -> Unit
            else -> onBack()
        }
    }

    val currentFolderName = remember(currentPath, activeVolumeRoot, activeCategory, isOnLanding, storageVolumes) {
        when {
            activeCategory != null -> activeCategory.label
            isOnLanding -> "Files"
            currentPath == activeVolumeRoot -> storageVolumes.firstOrNull { it.rootPath == activeVolumeRoot }?.name ?: "Internal storage"
            else -> File(currentPath).name.ifBlank { "Files" }
        }
    }

    val isCurrentBookmarked = remember(currentPath, customBookmarks) {
        customBookmarks.any { it.path == currentPath }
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
            // Eye-consistent Floating Pill Top Bar
            FilesFloatingTopBar(
                title = currentFolderName,
                subtitle = when {
                    isSelectionMode -> "${selectedPaths.size} selected"
                    isOnLanding -> null
                    else -> "${entries.size} ${if (entries.size == 1) "item" else "items"}"
                },
                canNavigateUp = !isOnLanding,
                isSearchActive = isSearchActive,
                searchQuery = searchQuery,
                searchRecursive = searchRecursiveEnabled,
                tabCount = tabs.size,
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
                onOpenViewOptions = { showSortSheet = true },
                onOpenTabs = { showTabSwitcher = true },
                onToggleHidden = {
                    val next = !showHidden
                    showHidden = next
                    FilesPreferencesStore.saveShowHidden(context, next)
                },
                onRefresh = { triggerRefresh() },
                onNewFolder = { createDialogIsFolder = true },
                onNewTextFile = { createDialogIsFolder = false },
                onToggleBookmark = {
                    if (!isOnLanding && activeCategory == null) {
                        val added = FileExplorerEngine.toggleCustomBookmark(context, currentPath)
                        customBookmarks = FileExplorerEngine.loadCustomBookmarks(context)
                        onShowMessage(if (added) "Pinned folder to bookmarks" else "Removed from bookmarks")
                    }
                },
                onNewTab = { openNewTab() },
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
            )

            // Permission fallback banner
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

            // Breadcrumb bar (only inside storage paths, not on landing page)
            if (!isOnLanding && activeCategory == null) {
                PathBreadcrumbBar(
                    rootPath = activeVolumeRoot,
                    rootLabel = storageVolumes.firstOrNull { it.rootPath == activeVolumeRoot }?.name ?: "Internal",
                    currentPath = currentPath,
                    onSelectPath = { target ->
                        isSearchActive = false
                        searchQuery = ""
                        navigateToPath(target, activeVolumeRoot)
                    }
                )
            }

            // Persistent clipboard paste banner
            val activeClipboard = clipboard
            if (activeClipboard != null && !isOnLanding && activeCategory == null) {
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

            // Pull-to-refresh container wrapping both List and Grid views
            PullToRefreshBox(
                isRefreshing = isRefreshing,
                onRefresh = {
                    isRefreshing = true
                    triggerRefresh()
                },
                modifier = Modifier.weight(1f).fillMaxWidth()
            ) {
                val emptyTitle = when {
                    isSearchActive -> "No matching files"
                    activeCategory != null -> "No ${activeCategory.label.lowercase(Locale.ROOT)} found"
                    else -> "Folder is empty"
                }
                val emptySubtitle = when {
                    isSearchActive -> "Try a different filename or extension"
                    activeCategory != null -> "No files matched this category on this storage volume"
                    else -> "Tap + to create a new folder or text file"
                }

                if (isOnLanding) {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = 14.dp,
                            end = 14.dp,
                            top = 6.dp,
                            bottom = bottomContentPadding + 24.dp
                        ),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        item(key = "storage_dashboard_header") {
                            FilesRootDashboard(
                                volumes = storageVolumes,
                                customBookmarks = customBookmarks,
                                trashCount = trashCount,
                                onSelectVolume = { vol -> navigateToPath(vol.rootPath, vol.rootPath) },
                                onSelectCategory = { cat -> updateActiveTab { it.copy(activeCategory = cat) } },
                                onSelectBookmark = { bm -> navigateToPath(bm.path) },
                                onOpenAnalyzer = { showStorageAnalyzer = true },
                                onOpenDuplicates = { showDuplicateFinder = true },
                                onOpenTrash = { showRecycleBin = true }
                            )
                        }
                    }
                } else if (viewMode == FileViewMode.LIST) {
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
                        if (!isLoading && entries.isEmpty()) {
                            item(key = "empty_state") {
                                FilesEmptyState(title = emptyTitle, subtitle = emptySubtitle)
                            }
                        } else {
                            groupedEntries.forEach { group ->
                                if (group.title != null) {
                                    item(key = "group_header_${group.key}") {
                                        FilesGroupHeader(
                                            title = group.title,
                                            count = group.entries.size
                                        )
                                    }
                                }
                                items(group.entries, key = { it.path }) { entry ->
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
                                                fallbackDirPath = currentPath,
                                                onOpen = { openEntry(entry) },
                                                onInspectHex = { hexViewerTarget = entry },
                                                onOpenInNewTab = { openNewTab(path = entry.path) },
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
                    }
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(gridColumns.coerceIn(1, 6)),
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
                        if (!isLoading && entries.isEmpty()) {
                            item(
                                key = "empty_state_grid",
                                span = { GridItemSpan(maxLineSpan) }
                            ) {
                                FilesEmptyState(title = emptyTitle, subtitle = emptySubtitle)
                            }
                        } else {
                            groupedEntries.forEach { group ->
                                if (group.title != null) {
                                    item(
                                        key = "group_header_grid_${group.key}",
                                        span = { GridItemSpan(maxLineSpan) }
                                    ) {
                                        FilesGroupHeader(
                                            title = group.title,
                                            count = group.entries.size
                                        )
                                    }
                                }
                                gridItems(group.entries, key = { it.path }) { entry ->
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
                }
            }
        }

        // Create New FAB
        AnimatedVisibility(
            visible = !isSelectionMode && !isOnLanding && activeCategory == null && !isSearchActive,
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
                    DropdownMenuItem(
                        text = { Text("New folder tab") },
                        leadingIcon = { Icon(Icons.Default.Layers, contentDescription = null) },
                        onClick = {
                            showNewMenu = false
                            openNewTab()
                        }
                    )
                }
            }
        }

        // Eye-consistent Multi-Select Floating Action Toolbar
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
            FilesSelectionFloatingBar(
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
                onBatchRename = {
                    batchRenameTargets = selectedEntries
                },
                onCompressZip = {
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

    // --- Dialogs, Universal Viewers & Power Tool Sheets ---

    if (showSortSheet) {
        FileSortAndViewSheet(
            sortOrder = sortOrder,
            groupBy = groupBy,
            viewMode = viewMode,
            gridColumns = gridColumns,
            showHidden = showHidden,
            onSortOrderChange = {
                sortOrder = it
                FilesPreferencesStore.saveSortOrder(context, it)
            },
            onGroupByChange = {
                groupBy = it
                FilesPreferencesStore.saveGroupBy(context, it)
            },
            onViewModeChange = {
                viewMode = it
                FilesPreferencesStore.saveViewMode(context, it)
            },
            onGridColumnsChange = {
                gridColumns = it
                FilesPreferencesStore.saveGridColumns(context, it)
            },
            onShowHiddenChange = {
                showHidden = it
                FilesPreferencesStore.saveShowHidden(context, it)
            },
            onDismiss = { showSortSheet = false }
        )
    }

    if (showTabSwitcher) {
        FilesTabSwitcherSheet(
            tabs = tabs,
            activeTabId = activeTab.id,
            onSelectTab = { id ->
                activeTabId = id
                selectedPaths = emptySet()
                showTabSwitcher = false
            },
            onCloseTab = { id -> closeTab(id) },
            onNewTab = { openNewTab() },
            onDismiss = { showTabSwitcher = false }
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

    if (batchRenameTargets.isNotEmpty()) {
        val targets = batchRenameTargets
        BatchRenameDialog(
            entries = targets,
            onConfirm = { previews ->
                batchRenameTargets = emptyList()
                selectedPaths = emptySet()
                scope.launch {
                    isBusyOperation = true
                    val res = withContext(Dispatchers.IO) {
                        FileExplorerToolsEngine.executeBatchRename(previews)
                    }
                    isBusyOperation = false
                    onShowMessage(res.message)
                    triggerRefresh(res.affectedPaths)
                }
            },
            onDismiss = { batchRenameTargets = emptyList() }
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
                val validated = FileExplorerHardening.validateFileName(zipFileName)
                val safeZipName = validated.getOrElse {
                    onShowMessage(it.message ?: "Invalid archive name")
                    return@CompressZipDialog
                }
                compressTargets = emptyList()
                selectedPaths = emptySet()
                scope.launch {
                    isBusyOperation = true
                    val destZip = File(currentPath, safeZipName).absolutePath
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
        FilesDeleteActionDialog(
            targets = targets,
            onMoveToRecycleBin = {
                deleteTargets = emptyList()
                selectedPaths = emptySet()
                scope.launch {
                    isBusyOperation = true
                    val res = withContext(Dispatchers.IO) {
                        FileExplorerToolsEngine.moveToTrash(context, targets.map { it.path })
                    }
                    isBusyOperation = false
                    onShowMessage(res.message)
                    triggerRefresh(res.affectedPaths)
                }
            },
            onDeletePermanently = {
                deleteTargets = emptyList()
                selectedPaths = emptySet()
                scope.launch {
                    isBusyOperation = true
                    val res = withContext(Dispatchers.IO) {
                        FileExplorerEngine.deletePaths(targets.map { it.path })
                    }
                    isBusyOperation = false
                    onShowMessage(res.message)
                    triggerRefresh(res.affectedPaths)
                }
            },
            onDismiss = { deleteTargets = emptyList() }
        )
    }

    if (propertiesTarget != null) {
        MultiHashPropertiesDialog(
            properties = propertiesInfo,
            loading = propertiesLoading,
            multiHash = multiHashResult,
            computingHashes = computingHashes,
            onComputeAllHashes = {
                val target = propertiesTarget ?: return@MultiHashPropertiesDialog
                scope.launch {
                    computingHashes = true
                    multiHashResult = withContext(Dispatchers.IO) {
                        FileExplorerToolsEngine.computeAllHashes(File(target.path))
                    }
                    computingHashes = false
                }
            },
            onDismiss = {
                propertiesTarget = null
                propertiesInfo = null
                multiHashResult = null
                computingHashes = false
            }
        )
    }

    // Universal Built-in Viewers
    pdfViewerTarget?.let { entry ->
        PdfViewerDialog(
            entry = entry,
            onOpenExternal = { FileExplorerEngine.openWithSystemApp(context, entry) },
            onShare = { FileExplorerEngine.shareFiles(context, listOf(entry)) },
            onDismiss = { pdfViewerTarget = null }
        )
    }

    audioPlayerTarget?.let { entry ->
        AudioPlayerBottomSheet(
            entry = entry,
            onOpenExternal = { FileExplorerEngine.openWithSystemApp(context, entry) },
            onShare = { FileExplorerEngine.shareFiles(context, listOf(entry)) },
            onDismiss = { audioPlayerTarget = null }
        )
    }

    zipBrowserTarget?.let { entry ->
        val destDir = File(entry.path).parent ?: currentPath
        ZipArchiveBrowserDialog(
            entry = entry,
            onExtractAll = {
                zipBrowserTarget = null
                scope.launch {
                    isBusyOperation = true
                    val res = withContext(Dispatchers.IO) {
                        FileExplorerEngine.extractZip(entry.path, destDir)
                    }
                    isBusyOperation = false
                    onShowMessage(res.message)
                    triggerRefresh(res.affectedPaths)
                }
            },
            onExtractEntry = { entryName ->
                scope.launch {
                    isBusyOperation = true
                    val res = withContext(Dispatchers.IO) {
                        FileExplorerToolsEngine.extractSingleZipEntry(entry.path, entryName, destDir)
                    }
                    isBusyOperation = false
                    onShowMessage(res.message)
                    triggerRefresh(res.affectedPaths)
                }
            },
            onDismiss = { zipBrowserTarget = null }
        )
    }

    apkInspectorTarget?.let { entry ->
        ApkInspectorDialog(
            entry = entry,
            onInstallOrOpen = {
                apkInspectorTarget = null
                if (!FileExplorerEngine.openWithSystemApp(context, entry)) {
                    onShowMessage("Unable to launch APK installer")
                }
            },
            onDismiss = { apkInspectorTarget = null }
        )
    }

    hexViewerTarget?.let { entry ->
        HexBinaryViewerDialog(
            entry = entry,
            onOpenExternal = { FileExplorerEngine.openWithSystemApp(context, entry) },
            onDismiss = { hexViewerTarget = null }
        )
    }

    textEditorTarget?.let { (entry, text) ->
        EnhancedTextCodeEditorDialog(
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
            onOpenExternal = { FileExplorerEngine.openWithSystemApp(context, entry) },
            onDismiss = { textEditorTarget = null }
        )
    }

    // Power Tool Sheets
    if (showStorageAnalyzer) {
        StorageAnalyzerBottomSheet(
            rootPath = currentPath,
            showHidden = showHidden,
            onJumpToPath = { targetPath ->
                showStorageAnalyzer = false
                val targetFile = File(targetPath)
                val destDir = if (targetFile.isDirectory) targetFile.absolutePath else (targetFile.parent ?: currentPath)
                navigateToPath(destDir)
            },
            onDeleteFile = { fileEntry ->
                showStorageAnalyzer = false
                deleteTargets = listOf(fileEntry)
            },
            onDismiss = { showStorageAnalyzer = false }
        )
    }

    if (showDuplicateFinder) {
        DuplicateFinderBottomSheet(
            rootPath = currentPath,
            showHidden = showHidden,
            onDeletePaths = { paths ->
                showDuplicateFinder = false
                scope.launch {
                    isBusyOperation = true
                    val res = withContext(Dispatchers.IO) {
                        FileExplorerToolsEngine.moveToTrash(context, paths)
                    }
                    isBusyOperation = false
                    onShowMessage(res.message)
                    triggerRefresh(res.affectedPaths)
                }
            },
            onDismiss = { showDuplicateFinder = false }
        )
    }

    if (showRecycleBin) {
        FilesRecycleBinSheet(
            onRestore = { ids ->
                scope.launch {
                    isBusyOperation = true
                    val res = withContext(Dispatchers.IO) {
                        FileExplorerToolsEngine.restoreFromTrash(context, ids)
                    }
                    isBusyOperation = false
                    onShowMessage(res.message)
                    triggerRefresh(res.affectedPaths)
                }
            },
            onDeletePermanently = { ids ->
                scope.launch {
                    isBusyOperation = true
                    val res = withContext(Dispatchers.IO) {
                        FileExplorerToolsEngine.deleteFromTrashPermanently(context, ids)
                    }
                    isBusyOperation = false
                    onShowMessage(res.message)
                    triggerRefresh()
                }
            },
            onEmptyTrash = {
                scope.launch {
                    isBusyOperation = true
                    val res = withContext(Dispatchers.IO) {
                        FileExplorerToolsEngine.emptyTrash(context)
                    }
                    isBusyOperation = false
                    onShowMessage(res.message)
                    triggerRefresh()
                }
            },
            onDismiss = { showRecycleBin = false }
        )
    }
}

private enum class SingleFileAction {
    OPEN, OPEN_WITH, OPEN_IN_NEW_TAB, INSPECT_HEX, RENAME, COPY, MOVE, COMPRESS, EXTRACT, SHARE, BOOKMARK, PROPERTIES, DELETE
}

private fun handleSingleFileAction(
    action: SingleFileAction,
    entry: FileEntry,
    context: android.content.Context,
    scope: kotlinx.coroutines.CoroutineScope,
    fallbackDirPath: String,
    onOpen: () -> Unit,
    onInspectHex: () -> Unit,
    onOpenInNewTab: () -> Unit,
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
        SingleFileAction.OPEN_IN_NEW_TAB -> onOpenInNewTab()
        SingleFileAction.INSPECT_HEX -> onInspectHex()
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
            val destParent = File(entry.path).parent ?: fallbackDirPath
            scope.launch {
                onBusyChange(true)
                val lower = entry.name.lowercase(Locale.ROOT)
                val res = withContext(Dispatchers.IO) {
                    if (lower.endsWith(".tar") || lower.endsWith(".gz") || lower.endsWith(".tgz") || lower.endsWith(".tar.gz")) {
                        FileExplorerToolsEngine.extractTarOrGzip(entry.path, destParent)
                    } else {
                        FileExplorerEngine.extractZip(entry.path, destParent)
                    }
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
private fun FilesDeleteActionDialog(
    targets: List<FileEntry>,
    onMoveToRecycleBin: () -> Unit,
    onDeletePermanently: () -> Unit,
    onDismiss: () -> Unit
) {
    val label = if (targets.size == 1) "\"${targets.first().name}\"" else "${targets.size} selected items"
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                Icons.Default.DeleteOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error
            )
        },
        title = { Text("Remove $label?") },
        text = {
            Text(
                "Move to Files Recycle Bin so you can restore later, or delete permanently to free space immediately.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        },
        confirmButton = {
            Button(onClick = onMoveToRecycleBin) {
                Text("Recycle Bin")
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = onDismiss) { Text("Cancel") }
                TextButton(
                    onClick = onDeletePermanently,
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                ) {
                    Text("Delete forever")
                }
            }
        }
    )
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
        if (FileExplorerHardening.isWithinRoot(currentPath, rootPath) && currentPath != rootPath) {
            val relative = currentPath.removePrefix(rootPath).trimStart('/')
            if (relative.isNotBlank()) {
                var acc = rootPath.trimEnd('/')
                relative.split('/').filter { it.isNotBlank() }.forEach { part ->
                    acc = "$acc/$part"
                    list.add(part to acc)
                }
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
private fun FilesGroupHeader(
    title: String,
    count: Int
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp, bottom = 4.dp, start = 4.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = "$count ${if (count == 1) "item" else "items"}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun FilesRootDashboard(
    volumes: List<StorageVolumeInfo>,
    customBookmarks: List<QuickBookmark>,
    trashCount: Int,
    onSelectVolume: (StorageVolumeInfo) -> Unit,
    onSelectCategory: (FileCategory) -> Unit,
    onSelectBookmark: (QuickBookmark) -> Unit,
    onOpenAnalyzer: () -> Unit,
    onOpenDuplicates: () -> Unit,
    onOpenTrash: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Full-width tappable storage overview card(s) that open the volume root
        if (volumes.isNotEmpty()) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                volumes.forEach { vol ->
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(
                            width = 1.dp,
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                        ),
                        tonalElevation = 2.dp,
                        shadowElevation = 3.5.dp,
                        onClick = { onSelectVolume(vol) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("files_storage_volume_${vol.rootPath}")
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                    modifier = Modifier.size(40.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Default.Storage,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                            modifier = Modifier.size(22.dp)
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
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Icon(
                                    imageVector = Icons.Default.ChevronRight,
                                    contentDescription = "Open ${vol.name}",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(22.dp)
                                )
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

        // Power Tools Strip
        FilesQuickToolsRow(
            trashCount = trashCount,
            onOpenAnalyzer = onOpenAnalyzer,
            onOpenDuplicates = onOpenDuplicates,
            onOpenTrash = onOpenTrash
        )

        // Smart Categories as 2-column Tiles matching AlbumsScreen's CollectionTile design
        val categories = remember {
            listOf(
                Triple(FileCategory.IMAGES, Icons.Default.Image, "Photos & graphics"),
                Triple(FileCategory.VIDEOS, Icons.Default.Videocam, "Clips & movies"),
                Triple(FileCategory.AUDIO, Icons.Default.Audiotrack, "Music & voice"),
                Triple(FileCategory.DOCUMENTS, Icons.Default.Description, "PDF & office"),
                Triple(FileCategory.ARCHIVES, Icons.Default.Archive, "ZIP & TAR"),
                Triple(FileCategory.APKS, Icons.Default.Apps, "Installers"),
                Triple(FileCategory.LARGE_FILES, Icons.Default.Storage, "Over 50 MB"),
                Triple(FileCategory.RECENT, Icons.Default.History, "Last 7 days")
            )
        }
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            categories.chunked(2).forEach { rowItems ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    rowItems.forEach { (cat, icon, subtitle) ->
                        CollectionTile(
                            title = cat.label,
                            count = subtitle,
                            icon = icon,
                            iconTint = MaterialTheme.colorScheme.onSurface,
                            iconBg = MaterialTheme.colorScheme.surfaceContainerHigh,
                            onClick = { onSelectCategory(cat) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("files_category_tile_${cat.name.lowercase(Locale.ROOT)}")
                        )
                    }
                    if (rowItems.size == 1) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }

        // User-pinned custom bookmarks only (no duplicate default Download/DCIM/Pictures/Documents/Movies/Music row)
        if (customBookmarks.isNotEmpty()) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Pinned",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = 2.dp)
                )
                customBookmarks.chunked(2).forEach { rowItems ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        rowItems.forEach { bm ->
                            CollectionTile(
                                title = bm.label,
                                count = "Pinned folder",
                                icon = Icons.Default.Star,
                                iconTint = MaterialTheme.colorScheme.primary,
                                iconBg = MaterialTheme.colorScheme.surfaceContainerHigh,
                                onClick = { onSelectBookmark(bm) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        if (rowItems.size == 1) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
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
    val isExtractableArchive = remember(entry.name, entry.isDirectory) {
        if (entry.isDirectory) false else {
            val l = entry.name.lowercase(Locale.ROOT)
            l.endsWith(".zip") || l.endsWith(".tar") || l.endsWith(".gz") || l.endsWith(".tgz") || l.endsWith(".tar.gz")
        }
    }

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
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = entry.name,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = if (entry.isDirectory) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (entry.isHidden) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f) else MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (!entry.isDirectory && !entry.isImage && !entry.isVideo && entry.extension.isNotBlank()) {
                        val (_, tint, _) = resolveFileVisualStyle(entry)
                        FileExtensionBadge(extension = entry.extension, tint = tint)
                    }
                }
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
                        if (entry.isDirectory) {
                            DropdownMenuItem(
                                text = { Text("Open in new tab") },
                                leadingIcon = { Icon(Icons.Default.Layers, contentDescription = null) },
                                onClick = { menuExpanded = false; onAction(SingleFileAction.OPEN_IN_NEW_TAB) }
                            )
                        } else {
                            DropdownMenuItem(
                                text = { Text("Open with…") },
                                leadingIcon = { Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null) },
                                onClick = { menuExpanded = false; onAction(SingleFileAction.OPEN_WITH) }
                            )
                            DropdownMenuItem(
                                text = { Text("Inspect as Hex") },
                                leadingIcon = { Icon(Icons.Default.Tune, contentDescription = null) },
                                onClick = { menuExpanded = false; onAction(SingleFileAction.INSPECT_HEX) }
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
                        if (isExtractableArchive) {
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
                            text = { Text("Properties & Hashes") },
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
