package com.amresalehin.emre.files.explorer

import com.amresalehin.emre.core.ui.EmreTextField
import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.CancellationException
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.Animatable
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.BackEventCompat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import com.amresalehin.emre.batchorganizer.BatchOrganizerRequest
import com.amresalehin.emre.datefixer.DateFixerRequest
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FolderCopy
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.Audiotrack
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Videocam
import com.amresalehin.emre.files.converter.ConvertCategory
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil.Coil
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import com.amresalehin.emre.core.catalog.MediaItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Unarchive
import androidx.compose.material.icons.outlined.Warning
import com.amresalehin.emre.core.media.formatBytes
import com.amresalehin.emre.core.media.hasAllFilesAccess
import com.amresalehin.emre.core.media.requestAllFilesAccess
import com.amresalehin.emre.core.ui.LocalScreenBackActive
import com.amresalehin.emre.core.ui.predictiveBackForegroundLayer
import com.amresalehin.emre.files.rclone.RcloneIcons
import com.amresalehin.emre.files.rclone.RcloneScreen
import com.amresalehin.emre.files.telegram.TelegramDriveIcons
import com.amresalehin.emre.files.telegram.TelegramDriveScreen
import com.amresalehin.emre.files.telegram.TelegramAuthStep
import com.amresalehin.emre.files.telegram.TelegramCloudClipboard
import com.amresalehin.emre.files.telegram.TelegramDriveGraph
import com.amresalehin.emre.files.disktree.DiskTreeEngine
import com.amresalehin.emre.files.disktree.DiskTreeScreen
import com.amresalehin.emre.files.duplicates.DuplicateFinderScreen
import com.amresalehin.emre.files.converter.FileConverterScreen
import com.amresalehin.emre.files.duplicates.CleanupScanMode
import com.amresalehin.emre.gallery.albums.CollectionTile
import com.amresalehin.emre.gallery.home.FastScrollSection
import com.amresalehin.emre.gallery.home.HomeFastGridScrollbar
import com.amresalehin.emre.gallery.home.HomeFastScrollbar
import com.amresalehin.emre.gallery.home.ObserveScrollBusy
import com.amresalehin.emre.gallery.home.rememberGalleryFlingBehavior
import com.amresalehin.emre.notes.FileSidecarEditorDialog

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun FilesScreen(
    isVisible: Boolean,
    isBackActive: Boolean = isVisible,
    externalRefreshNonce: Int = 0,
    scrollToTopNonce: Int = 0,
    revealFilePath: String? = null,
    revealFileNonce: Int = 0,
    onConsumeRevealFile: () -> Unit = {},
    bottomContentPadding: Dp,
    onOpenMenu: () -> Unit,
    onGlobalNavigationVisibilityChanged: (Boolean) -> Unit,
    onOpenMediaInViewer: (MediaItem, List<MediaItem>) -> Unit,
    onOpenFileInViewer: (FileEntry, FileViewerMode) -> Unit,
    onNotifyMediaStoreChanged: () -> Unit,
    onOpenBatchOrganizer: (BatchOrganizerRequest) -> Unit = {},
    onOpenDateFixer: (DateFixerRequest) -> Unit = {},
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
    val restoredTabs = remember { FilesPreferencesStore.loadSavedTabs(context, initialRoot) }
    var storageVolumes by remember {
        mutableStateOf(
            FileExplorerEngine.peekCachedStorageVolumes()
                ?: FileExplorerEngine.buildInitialPrimaryVolume()
        )
    }
    var tabs by remember { mutableStateOf(restoredTabs.first) }
    var activeTabId by remember { mutableStateOf(restoredTabs.second) }
    val activeTab = remember(tabs, activeTabId) {
        tabs.firstOrNull { it.id == activeTabId } ?: tabs.first()
    }
    val activeVolumeRoot = activeTab.volumeRoot
    val currentPath = activeTab.currentPath
    val activeCategory = activeTab.activeCategory
    val isCurrentSaf = remember(currentPath) { SafStorageBridge.isSafPath(currentPath) }
    val toolScanRoot = if (SafStorageBridge.isSafPath(activeVolumeRoot)) initialRoot else activeVolumeRoot

    LaunchedEffect(tabs, activeTabId) {
        FilesPreferencesStore.saveTabs(context, tabs, activeTabId)
    }

    fun updateActiveTab(transform: (FileExplorerTab) -> FileExplorerTab) {
        tabs = tabs.map { if (it.id == activeTab.id) transform(it) else it }
    }

    var vaultRootPath by remember { mutableStateOf<String?>(null) }

    var recentDirectories by remember { mutableStateOf(FilesPreferencesStore.loadRecentDirectories(context)) }

    fun navigateToPath(targetPath: String, newVolumeRoot: String? = null) {
        val resolvedRoot = when {
            newVolumeRoot != null -> newVolumeRoot
            SafStorageBridge.isSafPath(targetPath) -> {
                val treeUri = SafStorageBridge.decodeSafPath(targetPath)?.first
                storageVolumes.firstOrNull { it.safTreeUri == treeUri }?.rootPath ?: activeVolumeRoot
            }
            vaultRootPath != null &&
                activeVolumeRoot == vaultRootPath &&
                FileExplorerHardening.isWithinRoot(targetPath, vaultRootPath!!) -> vaultRootPath!!
            else -> storageVolumes
                .firstOrNull { !SafStorageBridge.isSafPath(it.rootPath) && FileExplorerHardening.isWithinRoot(targetPath, it.rootPath) }
                ?.rootPath
                ?: activeVolumeRoot
        }
        updateActiveTab {
            it.copy(
                volumeRoot = resolvedRoot,
                currentPath = targetPath,
                activeCategory = null,
                isOnLanding = false
            )
        }
        val normalizedTarget = targetPath.trimEnd('/')
        val normalizedRoot = resolvedRoot.trimEnd('/')
        if (normalizedTarget.isNotEmpty() && normalizedTarget != normalizedRoot) {
            scope.launch(Dispatchers.IO) {
                val updated = FilesPreferencesStore.recordRecentDirectory(context, targetPath)
                withContext(Dispatchers.Main) {
                    recentDirectories = updated
                }
            }
        }
    }

    var customBookmarks by remember { mutableStateOf<List<QuickBookmark>>(emptyList()) }
    var trashCount by remember { mutableIntStateOf(0) }
    var entries by remember { mutableStateOf<List<FileEntry>>(emptyList()) }
    var folderSizesMap by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }
    var isLoading by remember { mutableStateOf(false) }
    var isRefreshing by remember { mutableStateOf(false) }
    var refreshNonce by remember { mutableIntStateOf(0) }
    LaunchedEffect(externalRefreshNonce) {
        if (externalRefreshNonce > 0) refreshNonce++
    }

    // Persisted global display preferences + per-folder overrides
    var globalSortOrder by remember { mutableStateOf(FilesPreferencesStore.loadSortOrder(context)) }
    var globalGroupBy by remember { mutableStateOf(FilesPreferencesStore.loadGroupBy(context)) }
    var globalViewMode by remember { mutableStateOf(FilesPreferencesStore.loadViewMode(context)) }
    var globalGridColumns by remember { mutableIntStateOf(FilesPreferencesStore.loadGridColumns(context)) }
    var globalShowHidden by remember { mutableStateOf(FilesPreferencesStore.loadShowHidden(context)) }
    var showFolderSizes by remember { mutableStateOf(FilesPreferencesStore.loadShowFolderSizes(context)) }
    var folderOverrides by remember { mutableStateOf(FilesPreferencesStore.loadAllFolderOverrides(context)) }
    var applySortToFolderOnly by remember { mutableStateOf(false) }

    // Search state (unified single source of truth via FileSearchFilter + persisted recent searches)
    var isSearchActive by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var telegramSearchMatches by remember {
        mutableStateOf<List<com.amresalehin.emre.files.telegram.TelegramDriveItem>>(emptyList())
    }
    LaunchedEffect(isSearchActive, searchQuery) {
        val trimmed = searchQuery.trim()
        if (!isSearchActive || trimmed.length < 2) {
            telegramSearchMatches = emptyList()
        } else {
            telegramSearchMatches = withContext(Dispatchers.IO) {
                runCatching {
                    com.amresalehin.emre.files.telegram.TelegramDriveGraph
                        .get(context.applicationContext)
                        .database
                        .searchGlobalSync(trimmed)
                        .take(10)
                        .map { it.toDomain() }
                }.getOrDefault(emptyList())
            }
        }
    }
    var searchFilter by remember { mutableStateOf(FileSearchFilter()) }
    var recentSearches by remember { mutableStateOf(FilesPreferencesStore.loadRecentSearches(context)) }
    var contentSnippets by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var isContentSearching by remember { mutableStateOf(false) }
    var lastPhase1Entries by remember { mutableStateOf<List<FileEntry>>(emptyList()) }
    val contentIndexProgress by FileContentSearchEngine.indexingProgress.collectAsState()
    val contentIndexVersion by FileContentSearchEngine.indexVersion.collectAsState()
    val closeSearch: () -> Unit = {
        isSearchActive = false
        searchQuery = ""
        searchFilter = FileSearchFilter()
        contentSnippets = emptyMap()
        isContentSearching = false
        lastPhase1Entries = emptyList()
    }

    var pendingScrollToFilePath by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(revealFileNonce, revealFilePath) {
        if (revealFileNonce > 0 && !revealFilePath.isNullOrBlank()) {
            val targetFile = File(revealFilePath)
            val targetDir = targetFile.parentFile?.absolutePath ?: initialRoot
            closeSearch()
            if (targetFile.name.startsWith(".") && !globalShowHidden) {
                globalShowHidden = true
            }
            pendingScrollToFilePath = targetFile.absolutePath
            navigateToPath(targetDir)
            onConsumeRevealFile()
        }
    }

    var categoryCounts by remember {
        mutableStateOf(
            FileExplorerEngine.peekCachedCategoryCounts(initialRoot, globalShowHidden).orEmpty()
        )
    }
    var forceSqliteSyncNonce by remember { mutableIntStateOf(0) }

    val isOnLanding = activeTab.isOnLanding && activeCategory == null && !isSearchActive
    val activeOverrideKey = remember(currentPath, isOnLanding, activeCategory) {
        when {
            activeCategory != null -> FilesPreferencesStore.categoryOverrideKey(activeCategory)
            !isOnLanding -> currentPath
            else -> null
        }
    }
    val currentFolderOverride = remember(folderOverrides, activeOverrideKey) {
        activeOverrideKey?.let { folderOverrides[it] }
    }
    val sortOrder = currentFolderOverride?.sortOrder ?: globalSortOrder
    val groupBy = currentFolderOverride?.groupBy ?: globalGroupBy
    val viewMode = currentFolderOverride?.viewMode ?: globalViewMode
    val gridColumns = currentFolderOverride?.gridColumns ?: globalGridColumns
    val showHidden = currentFolderOverride?.showHidden ?: globalShowHidden
    val expectedContentKey = remember(
        isOnLanding,
        currentPath,
        activeVolumeRoot,
        activeCategory,
        isSearchActive,
        searchQuery,
        searchFilter,
        showHidden,
        sortOrder
    ) {
        if (isOnLanding) "landing"
        else "$currentPath|$activeVolumeRoot|${activeCategory?.name}|$isSearchActive|$searchQuery|${searchFilter.hashCode()}|$showHidden|$sortOrder"
    }
    var loadedContentKey by remember { mutableStateOf("landing") }
    val isCurrentContentLoaded = loadedContentKey == expectedContentKey
    val displayEntries = remember(
        entries,
        isCurrentContentLoaded,
        isOnLanding,
        isSearchActive,
        searchQuery,
        searchFilter,
        activeCategory,
        currentPath,
        activeVolumeRoot,
        showHidden,
        sortOrder
    ) {
        when {
            isOnLanding -> emptyList()
            isCurrentContentLoaded -> entries
            isSearchActive && (searchQuery.isNotBlank() || searchFilter.hasActiveConstraints) -> entries
            !isSearchActive && activeCategory != null -> {
                val rootForCat = if (SafStorageBridge.isSafPath(activeVolumeRoot)) initialRoot else activeVolumeRoot
                FileExplorerEngine.peekCachedCategory(rootForCat, activeCategory, showHidden, sortOrder) ?: emptyList()
            }
            !isSearchActive && activeCategory == null && !SafStorageBridge.isSafPath(currentPath) -> {
                FileExplorerEngine.peekCachedDirectory(currentPath, showHidden, sortOrder) ?: emptyList()
            }
            else -> emptyList()
        }
    }

    var lastToolCacheResumeTick by remember { mutableIntStateOf(resumeTick) }
    // Keep persistent SQLite index & shared file-tool snapshot warm while on the Files landing screen.
    LaunchedEffect(isVisible, isOnLanding, toolScanRoot, showHidden, refreshNonce, resumeTick, forceSqliteSyncNonce) {
        if (!isVisible || !isOnLanding || SafStorageBridge.isSafPath(activeVolumeRoot)) {
            return@LaunchedEffect
        }
        val wasManualRefresh = isRefreshing
        val forceSync = forceSqliteSyncNonce > 0 || wasManualRefresh
        if (lastToolCacheResumeTick != resumeTick || wasManualRefresh) {
            FileExplorerToolsEngine.invalidateToolScanCache()
            DiskTreeEngine.invalidateCache()
            lastToolCacheResumeTick = resumeTick
        }
        try {
            // Serve persisted SQLite category counts immediately before any background refresh.
            val cachedCounts = withContext(Dispatchers.IO) {
                FileExplorerEngine.queryCategoryCounts(context, toolScanRoot, showHidden)
            }
            if (cachedCounts.isNotEmpty()) {
                categoryCounts = cachedCounts
            }
            withContext(Dispatchers.IO) {
                FileExplorerEngine.syncRootIndex(context, toolScanRoot, force = forceSync)
                FileContentSearchEngine.startBackgroundIndexing(context, toolScanRoot)
                val updatedCounts = FileExplorerEngine.queryCategoryCounts(context, toolScanRoot, showHidden)
                if (updatedCounts.isNotEmpty()) {
                    withContext(Dispatchers.Main) { categoryCounts = updatedCounts }
                }
                FileExplorerToolsEngine.listInstalledApps(context, includeSystemApps = false)
            }
        } finally {
            if (wasManualRefresh) {
                isRefreshing = false
            }
        }
    }

    fun saveDisplayOverrideOrGlobal(
        newSort: FileSortOrder? = null,
        newGroup: FileGroupBy? = null,
        newView: FileViewMode? = null,
        newCols: Int? = null,
        newHidden: Boolean? = null
    ) {
        val overrideKey = activeOverrideKey
        val useScopedOverride = overrideKey != null && (applySortToFolderOnly || activeCategory != null)
        if (useScopedOverride && overrideKey != null) {
            val base = folderOverrides[overrideKey] ?: FolderDisplayOverride()
            val updated = base.copy(
                sortOrder = newSort ?: base.sortOrder,
                groupBy = newGroup ?: base.groupBy,
                viewMode = newView ?: base.viewMode,
                gridColumns = newCols ?: base.gridColumns,
                showHidden = newHidden ?: base.showHidden
            )
            FilesPreferencesStore.saveFolderOverride(context, overrideKey, updated)
            folderOverrides = folderOverrides + (overrideKey to updated)
        } else {
            newSort?.let { globalSortOrder = it; FilesPreferencesStore.saveSortOrder(context, it) }
            newGroup?.let { globalGroupBy = it; FilesPreferencesStore.saveGroupBy(context, it) }
            newView?.let { globalViewMode = it; FilesPreferencesStore.saveViewMode(context, it) }
            newCols?.let { globalGridColumns = it; FilesPreferencesStore.saveGridColumns(context, it) }
            newHidden?.let { globalShowHidden = it; FilesPreferencesStore.saveShowHidden(context, it) }
        }
    }

    // Multi-select & clipboard
    var selectedPaths by remember { mutableStateOf<Set<String>>(emptySet()) }
    var lastSelectedAnchorPath by remember { mutableStateOf<String?>(null) }
    var clipboard by remember { mutableStateOf<FileClipboard?>(null) }
    val telegramCloudClipboard by TelegramCloudClipboard.payload.collectAsState()

    // Background Transfer Engine state
    val transferState by FileTransferManager.state.collectAsState()

    // SAF folder / SD / USB OTG mount launcher
    val safTreeLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val treeUri = result.data?.data
            if (treeUri != null) {
                val mounted = SafStorageBridge.persistTreeUri(context, treeUri)
                if (mounted != null) {
                    onShowMessage("Mounted ${mounted.label}")
                    refreshNonce++
                    SafStorageBridge.rootSafPath(mounted)?.let { safRootPath ->
                        navigateToPath(safRootPath, safRootPath)
                    }
                } else {
                    onShowMessage("Could not mount selected folder")
                }
            }
        }
    }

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
    var multiPropertiesTargets by remember { mutableStateOf<List<FileEntry>>(emptyList()) }
    var passphraseTarget by remember { mutableStateOf<Pair<FileEntry, Boolean>?>(null) }
    var transcribeTarget by remember { mutableStateOf<FileEntry?>(null) }
    var pdfExtractTarget by remember { mutableStateOf<FileEntry?>(null) }

    // Properties & multi-hash state
    var propertiesTarget by remember { mutableStateOf<FileEntry?>(null) }
    var propertiesInfo by remember { mutableStateOf<FilePropertiesInfo?>(null) }
    var propertiesLoading by remember { mutableStateOf(false) }
    var multiHashResult by remember { mutableStateOf<MultiHashResult?>(null) }
    var computingHashes by remember { mutableStateOf(false) }

    // Dedicated full-screen power tool destination
    var activeToolScreen by remember { mutableStateOf<FileExplorerToolScreen?>(null) }
    var showNewVaultNoteDialog by remember { mutableStateOf(false) }
    var sidecarTarget by remember { mutableStateOf<FileEntry?>(null) }
    var vaultNoteCount by remember { mutableIntStateOf(0) }
    LaunchedEffect(isVisible) {
        if (isVisible) {
            val (resolvedVaultPath, count) = withContext(Dispatchers.IO) {
                val appCtx = context.applicationContext
                val rootPath = com.amresalehin.emre.notes.KnowledgeVaultManager.resolveVaultRoot(appCtx).absolutePath
                val notes = com.amresalehin.emre.ai.documents.UnifiedKnowledgeIndexer.countVaultNotes(appCtx)
                rootPath to notes
            }
            vaultRootPath = resolvedVaultPath
            vaultNoteCount = count
        }
    }
    var treeInitialRoot by remember { mutableStateOf<String?>(null) }
    var activeScanMode by remember { mutableStateOf<CleanupScanMode?>(null) }
    var convertInitialPaths by remember { mutableStateOf<List<String>>(emptyList()) }
    var convertAllowedCategories by remember { mutableStateOf<List<ConvertCategory>?>(null) }
    var convertScreenTitle by remember { mutableStateOf("File Converter") }

    var isBusyOperation by remember { mutableStateOf(false) }

    val isSelectionMode = selectedPaths.isNotEmpty()

    // Show the floating bottom navigation bar ONLY on the File Explorer main landing page.
    val isOnMainLandingPage = isOnLanding &&
        activeToolScreen == null &&
        !isSelectionMode &&
        !isSearchActive

    SideEffect {
        if (isVisible) {
            onGlobalNavigationVisibilityChanged(isOnMainLandingPage)
        }
    }

    // Refresh volumes, bookmarks, recent directories, and trash count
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
            updateActiveTab { it.copy(volumeRoot = fallback, currentPath = fallback, isOnLanding = true) }
        }
    }

    // Load directory / category / search results (supports SAF + fast indexed FTS4/fuzzy search)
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
        searchFilter,
        refreshNonce,
        resumeTick
    ) {
        if (!isVisible) return@LaunchedEffect
        val wasManualRefresh = isRefreshing
        if (isOnLanding) {
            entries = emptyList()
            folderSizesMap = emptyMap()
            contentSnippets = emptyMap()
            isContentSearching = false
            selectedPaths = emptySet()
            isLoading = false
            loadedContentKey = expectedContentKey
            if (SafStorageBridge.isSafPath(activeVolumeRoot)) {
                isRefreshing = false
            }
            return@LaunchedEffect
        }
        val searchHasInput = isSearchActive && (searchQuery.isNotBlank() || searchFilter.hasActiveConstraints)
        if (isSearchActive && !searchHasInput) {
            entries = emptyList()
            folderSizesMap = emptyMap()
            contentSnippets = emptyMap()
            isContentSearching = false
            selectedPaths = emptySet()
            isLoading = false
            isRefreshing = false
            loadedContentKey = expectedContentKey
            return@LaunchedEffect
        }
        val searchIsActive = searchHasInput
        if (!searchIsActive && activeCategory != null) {
            val rootForCat = if (SafStorageBridge.isSafPath(activeVolumeRoot)) initialRoot else activeVolumeRoot
            val hotCached = FileExplorerEngine.peekCachedCategory(rootForCat, activeCategory, showHidden, sortOrder)
            if (hotCached != null) {
                entries = hotCached
                folderSizesMap = emptyMap()
                selectedPaths = selectedPaths.intersect(hotCached.mapTo(HashSet()) { it.path })
                isLoading = false
                loadedContentKey = expectedContentKey
                if (!wasManualRefresh) {
                    isRefreshing = false
                }
                try {
                    val changedCount = withContext(Dispatchers.IO) {
                        FileExplorerEngine.syncRootIndex(context, rootForCat, force = wasManualRefresh)
                    }
                    if (changedCount > 0 || wasManualRefresh) {
                        val refreshed = withContext(Dispatchers.IO) {
                            FileExplorerEngine.loadCategoryFilesFast(context, rootForCat, activeCategory, showHidden, sortOrder)
                        }
                        entries = refreshed
                        selectedPaths = selectedPaths.intersect(refreshed.mapTo(HashSet()) { it.path })
                    }
                } finally {
                    isRefreshing = false
                }
                return@LaunchedEffect
            }
        }
        if (!searchIsActive && activeCategory == null && !SafStorageBridge.isSafPath(currentPath)) {
            val rootForDir = if (SafStorageBridge.isSafPath(activeVolumeRoot)) initialRoot else activeVolumeRoot
            val hotDir = FileExplorerEngine.peekCachedDirectory(currentPath, showHidden, sortOrder)
            if (hotDir != null) {
                entries = hotDir
                folderSizesMap = emptyMap()
                selectedPaths = selectedPaths.intersect(hotDir.mapTo(HashSet()) { it.path })
                isLoading = false
                loadedContentKey = expectedContentKey
                if (!wasManualRefresh) {
                    isRefreshing = false
                }
                try {
                    val updated = withContext(Dispatchers.IO) {
                        FileExplorerEngine.refreshDirectoryIfChanged(
                            context = context,
                            rootPath = rootForDir,
                            directoryPath = currentPath,
                            showHidden = showHidden,
                            sortOrder = sortOrder,
                            force = wasManualRefresh
                        )
                    }
                    if (updated != null && updated != entries) {
                        entries = updated
                        selectedPaths = selectedPaths.intersect(updated.mapTo(HashSet()) { it.path })
                    }
                } finally {
                    isRefreshing = false
                }
                return@LaunchedEffect
            }
        }

        if (!searchIsActive) {
            isLoading = true
            contentSnippets = emptyMap()
            isContentSearching = false
        }
        if (searchIsActive) {
            if (searchQuery.isNotBlank()) {
                delay(50)
            }
            val searchRoot = if (activeTab.isOnLanding || activeCategory != null || searchFilter.searchFullStorage) {
                activeVolumeRoot
            } else {
                currentPath
            }
            val effectiveFilter = searchFilter.copy(
                includeSubfolders = searchFilter.includeSubfolders ||
                    activeTab.isOnLanding ||
                    activeCategory != null ||
                    searchFilter.searchFullStorage,
                showHidden = showHidden
            )
            val compiledPreview = FileExplorerSearchEngine.compile(searchQuery, effectiveFilter)
            val explicitContentOnly = compiledPreview.effectiveFilter.searchContent

            // Phase 1: Instant uncapped filename + path search (skipped when Content-only pill/operator is active)
            val phase1 = if (explicitContentOnly && compiledPreview.hasTextQuery) {
                emptyList()
            } else {
                withContext(Dispatchers.IO) {
                    if (SafStorageBridge.isSafPath(searchRoot)) {
                        val safEntries = SafStorageBridge.listSafDirectory(context, searchRoot, showHidden, sortOrder)
                        val ranked = FileExplorerSearchEngine.filterAndRank(
                            candidates = safEntries,
                            compiled = compiledPreview,
                            scopeRootPath = searchRoot,
                            maxResults = Int.MAX_VALUE
                        )
                        if (compiledPreview.hasTextQuery) ranked else FileExplorerEngine.sortEntries(ranked, sortOrder)
                    } else {
                        val raw = FileExplorerEngine.searchAdvancedWithIndex(
                            context = context,
                            rootPath = toolScanRoot,
                            scopePath = searchRoot,
                            query = searchQuery,
                            filter = effectiveFilter,
                            maxResults = Int.MAX_VALUE
                        )
                        if (searchQuery.isNotBlank()) raw else FileExplorerEngine.sortEntries(raw, sortOrder)
                    }
                }
            }

            lastPhase1Entries = phase1
            entries = phase1
            folderSizesMap = emptyMap()
            contentSnippets = emptyMap()
            if (selectedPaths.isNotEmpty()) {
                selectedPaths = selectedPaths.intersect(phase1.mapTo(HashSet()) { it.path })
            }
            isLoading = false
            isRefreshing = false
            loadedContentKey = expectedContentKey

            // Phase 2: Progressive in-file content search (automatic for queries >= 2 chars, or deeper when Content pill/operator is active)
            val shouldScanContents = !SafStorageBridge.isSafPath(searchRoot) &&
                compiledPreview.hasTextQuery &&
                !compiledPreview.effectiveFilter.foldersOnly &&
                FileContentSearchEngine.isCategoryCompatibleWithContentSearch(compiledPreview.effectiveFilter.category) &&
                (explicitContentOnly || searchQuery.trim().length >= 2)

            if (shouldScanContents) {
                if (!explicitContentOnly) {
                    delay(110)
                }
                isContentSearching = true
                try {
                    val phase1Paths = if (explicitContentOnly || phase1.isEmpty()) {
                        emptySet()
                    } else {
                        withContext(Dispatchers.Default) { phase1.mapTo(HashSet(phase1.size)) { it.path } }
                    }
                    val contentMatches = withContext(Dispatchers.IO) {
                        FileExplorerEngine.searchFileContents(
                            context = context,
                            rootPath = toolScanRoot,
                            scopePath = searchRoot,
                            query = searchQuery,
                            filter = effectiveFilter,
                            excludePaths = phase1Paths,
                            maxResults = Int.MAX_VALUE
                        )
                    }
                    if (contentMatches.isNotEmpty() || explicitContentOnly) {
                        val merged = if (explicitContentOnly) {
                            contentMatches.map { it.entry }
                        } else {
                            phase1 + contentMatches.map { it.entry }
                        }
                        entries = merged
                        contentSnippets = contentMatches.associate { it.entry.path to it.snippet }
                        if (selectedPaths.isNotEmpty()) {
                            selectedPaths = selectedPaths.intersect(merged.mapTo(HashSet()) { it.path })
                        }
                    }
                } finally {
                    isContentSearching = false
                }
            } else {
                isContentSearching = false
            }
            return@LaunchedEffect
        }

        val loaded = withContext(Dispatchers.IO) {
            when {
                activeCategory != null -> {
                    val rootForCat = if (SafStorageBridge.isSafPath(activeVolumeRoot)) initialRoot else activeVolumeRoot
                    FileExplorerEngine.loadCategoryFilesFast(context, rootForCat, activeCategory, showHidden, sortOrder)
                }
                SafStorageBridge.isSafPath(currentPath) -> {
                    SafStorageBridge.listSafDirectory(context, currentPath, showHidden, sortOrder)
                }
                else -> {
                    val rootForDir = if (SafStorageBridge.isSafPath(activeVolumeRoot)) initialRoot else activeVolumeRoot
                    FileExplorerEngine.loadDirectoryFast(context, rootForDir, currentPath, showHidden, sortOrder)
                }
            }
        }
        entries = loaded
        folderSizesMap = emptyMap()
        selectedPaths = selectedPaths.intersect(loaded.mapTo(HashSet()) { it.path })
        isLoading = false
        isRefreshing = false
        loadedContentKey = expectedContentKey

        // After serving persisted SQLite rows immediately, check for MediaStore delta in the background.
        if (!searchIsActive && activeCategory != null) {
            val rootForCat = if (SafStorageBridge.isSafPath(activeVolumeRoot)) initialRoot else activeVolumeRoot
            val changedCount = withContext(Dispatchers.IO) {
                FileExplorerEngine.syncRootIndex(context, rootForCat, force = false)
            }
            if (changedCount > 0) {
                val refreshed = withContext(Dispatchers.IO) {
                    FileExplorerEngine.loadCategoryFilesFast(context, rootForCat, activeCategory, showHidden, sortOrder)
                }
                entries = refreshed
                selectedPaths = selectedPaths.intersect(refreshed.mapTo(HashSet()) { it.path })
            }
        } else if (!searchIsActive && activeCategory == null && !SafStorageBridge.isSafPath(currentPath)) {
            val rootForDir = if (SafStorageBridge.isSafPath(activeVolumeRoot)) initialRoot else activeVolumeRoot
            val updated = withContext(Dispatchers.IO) {
                FileExplorerEngine.refreshDirectoryIfChanged(
                    context = context,
                    rootPath = rootForDir,
                    directoryPath = currentPath,
                    showHidden = showHidden,
                    sortOrder = sortOrder,
                    force = false
                )
            }
            if (updated != null && updated != entries) {
                entries = updated
                selectedPaths = selectedPaths.intersect(updated.mapTo(HashSet()) { it.path })
            }
        }
    }

    // Optional inline folder size calculation backed by persistent SQLite cache:
    // publish cached sizes immediately, then walk uncached subfolders progressively and cancellably
    // so navigating into a large folder is never starved by background FUSE walks.
    // Silently refresh Phase 2 content matches (throttled) as background content indexing progresses,
    // without cancelling or flickering Phase 1 filename/path search results.
    LaunchedEffect(isVisible, isSearchActive, contentIndexVersion) {
        if (!isVisible || !isSearchActive || contentIndexVersion <= 0L || searchQuery.trim().length < 2) {
            return@LaunchedEffect
        }
        delay(2_000)
        val searchRoot = if (activeTab.isOnLanding || activeCategory != null || searchFilter.searchFullStorage) {
            activeVolumeRoot
        } else {
            currentPath
        }
        if (SafStorageBridge.isSafPath(searchRoot)) return@LaunchedEffect
        val effectiveFilter = searchFilter.copy(
            includeSubfolders = searchFilter.includeSubfolders ||
                activeTab.isOnLanding ||
                activeCategory != null ||
                searchFilter.searchFullStorage,
            showHidden = showHidden
        )
        val compiledPreview = FileExplorerSearchEngine.compile(searchQuery, effectiveFilter)
        val explicitContentOnly = compiledPreview.effectiveFilter.searchContent
        val shouldScanContents = compiledPreview.hasTextQuery &&
            !compiledPreview.effectiveFilter.foldersOnly &&
            FileContentSearchEngine.isCategoryCompatibleWithContentSearch(compiledPreview.effectiveFilter.category) &&
            (explicitContentOnly || searchQuery.trim().length >= 2)
        if (!shouldScanContents) return@LaunchedEffect

        val basePhase1 = lastPhase1Entries
        val phase1Paths = if (explicitContentOnly || basePhase1.isEmpty()) {
            emptySet()
        } else {
            withContext(Dispatchers.Default) { basePhase1.mapTo(HashSet(basePhase1.size)) { it.path } }
        }
        val contentMatches = withContext(Dispatchers.IO) {
            FileExplorerEngine.searchFileContents(
                context = context,
                rootPath = toolScanRoot,
                scopePath = searchRoot,
                query = searchQuery,
                filter = effectiveFilter,
                excludePaths = phase1Paths,
                maxResults = Int.MAX_VALUE
            )
        }
        if (contentMatches.isNotEmpty() || explicitContentOnly) {
            val merged = if (explicitContentOnly) {
                contentMatches.map { it.entry }
            } else {
                basePhase1 + contentMatches.map { it.entry }
            }
            entries = merged
            contentSnippets = contentMatches.associate { it.entry.path to it.snippet }
            if (selectedPaths.isNotEmpty()) {
                selectedPaths = selectedPaths.intersect(merged.mapTo(HashSet()) { it.path })
            }
        }
    }

    LaunchedEffect(entries, showFolderSizes, isCurrentSaf) {
        if (!showFolderSizes || isCurrentSaf) {
            folderSizesMap = emptyMap()
            return@LaunchedEffect
        }
        val dirs = entries.filter { it.isDirectory }
        if (dirs.isEmpty()) return@LaunchedEffect

        val (cachedMap, uncachedDirs) = withContext(Dispatchers.IO) {
            val db = FileExplorerDatabase.getInstance(context)
            val map = LinkedHashMap<String, Long>()
            val missing = mutableListOf<FileEntry>()
            for (dir in dirs) {
                val cached = db.getCachedFolderSize(dir.path)
                if (cached != null) {
                    map[dir.path] = cached
                } else {
                    missing.add(dir)
                }
            }
            map to missing
        }
        if (cachedMap.isNotEmpty()) {
            folderSizesMap = cachedMap.toMap()
        }
        if (uncachedDirs.isEmpty()) return@LaunchedEffect

        // Let the folder UI and thumbnails settle before starting recursive FUSE walks.
        delay(200L)
        val liveMap = LinkedHashMap<String, Long>(cachedMap)
        for (dir in uncachedDirs) {
            ensureActive()
            val size = withContext(Dispatchers.IO) {
                ensureActive()
                val info = FileExplorerEngine.inspectProperties(dir, includeSha256 = false)
                FileExplorerDatabase.getInstance(context)
                    .saveCachedFolderSize(dir.path, info.recursiveSizeBytes, info.fileCount, info.folderCount)
                info.recursiveSizeBytes
            }
            liveMap[dir.path] = size
            folderSizesMap = liveMap.toMap()
        }
    }

    val flatGroupedEntries = remember(displayEntries, groupBy) {
        if (groupBy != FileGroupBy.NONE || displayEntries.isEmpty()) emptyList()
        else listOf(FileEntryGroup(key = "all", title = null, entries = displayEntries))
    }
    val asyncGroupedEntries by produceState<List<FileEntryGroup>>(
        initialValue = if (groupBy == FileGroupBy.NONE || displayEntries.isEmpty() || displayEntries.size > 500) {
            emptyList()
        } else {
            FileExplorerEngine.groupEntries(displayEntries, groupBy)
        },
        key1 = displayEntries,
        key2 = groupBy
    ) {
        value = if (groupBy == FileGroupBy.NONE || displayEntries.isEmpty()) {
            emptyList()
        } else {
            withContext(Dispatchers.Default) {
                FileExplorerEngine.groupEntries(displayEntries, groupBy)
            }
        }
    }
    val groupedEntries = if (groupBy == FileGroupBy.NONE) flatGroupedEntries else asyncGroupedEntries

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

    fun triggerRefresh(
        notifyMediaStorePaths: List<String> = emptyList(),
        forceFullResync: Boolean = false
    ) {
        if (notifyMediaStorePaths.isNotEmpty()) {
            FileExplorerEngine.notifyMediaScanner(context, notifyMediaStorePaths)
            FileExplorerEngine.invalidatePersistentPaths(context, notifyMediaStorePaths)
            onNotifyMediaStoreChanged()
        }
        FileExplorerToolsEngine.invalidateToolScanCache()
        if (forceFullResync) {
            forceSqliteSyncNonce++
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
                if (SafStorageBridge.isSafPath(currentPath)) {
                    val parent = SafStorageBridge.parentSafPath(currentPath)
                    if (parent != null) {
                        navigateToPath(parent, activeVolumeRoot)
                    } else {
                        navigateToPath(activeVolumeRoot, activeVolumeRoot)
                    }
                } else {
                    val parent = File(currentPath).parentFile
                    if (parent != null && FileExplorerHardening.isWithinRoot(parent.absolutePath, activeVolumeRoot)) {
                        navigateToPath(parent.absolutePath, activeVolumeRoot)
                    } else {
                        navigateToPath(activeVolumeRoot, activeVolumeRoot)
                    }
                }
            } else {
                updateActiveTab { it.copy(isOnLanding = true) }
            }
            return true
        }
        return false
    }

    fun openEntry(entry: FileEntry) {
        if (isSearchActive && searchQuery.isNotBlank()) {
            recentSearches = FilesPreferencesStore.recordRecentSearch(context, searchQuery)
        }
        if (entry.isDirectory) {
            closeSearch()
            navigateToPath(entry.path)
            return
        }
        if (SafStorageBridge.isSafPath(entry.path)) {
            if (DocumentViewerBridge.canOpenInDocumentViewer(entry)) {
                onOpenFileInViewer(entry, FileViewerMode.DOCUMENT)
                return
            }
            if (!SafStorageBridge.openSafDocumentWithSystemApp(context, entry)) {
                onShowMessage("No app found to open ${entry.name}")
            }
            return
        }
        if (entry.name.lowercase(Locale.ROOT).endsWith(FileExplorerToolsEngine.ENCRYPTED_EXTENSION)) {
            passphraseTarget = entry to true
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
            FileOpenStrategy.PDF_VIEWER -> onOpenFileInViewer(entry, FileViewerMode.DOCUMENT)
            FileOpenStrategy.DOCUMENT_VIEWER -> onOpenFileInViewer(entry, FileViewerMode.DOCUMENT)
            FileOpenStrategy.AUDIO_PLAYER -> onOpenFileInViewer(entry, FileViewerMode.AUDIO)
            FileOpenStrategy.ZIP_BROWSER -> onOpenFileInViewer(entry, FileViewerMode.ZIP)
            FileOpenStrategy.APK_INSPECTOR -> onOpenFileInViewer(entry, FileViewerMode.APK)
            FileOpenStrategy.TEXT_EDITOR -> onOpenFileInViewer(entry, FileViewerMode.TEXT)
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
                } else if (!FileExplorerEngine.openWithSystemApp(context, entry)) {
                    onOpenFileInViewer(entry, FileViewerMode.HEX)
                }
            }
        }
    }

    fun toggleSelection(path: String) {
        val next = if (path in selectedPaths) selectedPaths - path else selectedPaths + path
        selectedPaths = next
        lastSelectedAnchorPath = if (next.isEmpty()) null else path
    }

    fun selectRangeOrToggle(path: String) {
        val anchor = lastSelectedAnchorPath
        if (selectedPaths.isNotEmpty() && anchor != null && anchor != path) {
            val anchorIdx = entries.indexOfFirst { it.path == anchor }
            val targetIdx = entries.indexOfFirst { it.path == path }
            if (anchorIdx >= 0 && targetIdx >= 0) {
                val range = if (anchorIdx <= targetIdx) anchorIdx..targetIdx else targetIdx..anchorIdx
                selectedPaths = selectedPaths + entries.subList(range.first, range.last + 1).map { it.path }
                lastSelectedAnchorPath = path
                return
            }
        }
        toggleSelection(path)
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

    fun openTelegramDriveTab() {
        val existing = tabs.firstOrNull { it.isTelegramDrive }
        if (existing != null) {
            activeTabId = existing.id
        } else {
            val newId = "tab_tg_${UUID.randomUUID().toString().take(8)}"
            tabs = tabs + FileExplorerTab(
                id = newId,
                volumeRoot = activeVolumeRoot,
                currentPath = activeVolumeRoot,
                isOnLanding = false,
                isTelegramDrive = true
            )
            activeTabId = newId
        }
        selectedPaths = emptySet()
        showTabSwitcher = false
    }

    fun closeTab(id: String) {
        if (tabs.size <= 1) {
            updateActiveTab {
                it.copy(
                    currentPath = it.volumeRoot,
                    activeCategory = null,
                    isOnLanding = true,
                    isTelegramDrive = false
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

    // Native Android 14+ predictive back for full-screen File Explorer tool overlays
    var isToolPredictiveBackActive by remember { mutableStateOf(false) }
    val toolPredictiveBackProgress = remember { Animatable(0f) }
    var toolPredictiveBackEdge by remember { mutableIntStateOf(BackEventCompat.EDGE_LEFT) }

    fun closeActiveToolScreen() {
        activeScanMode = null
        convertAllowedCategories = null
        convertScreenTitle = "File Converter"
        convertInitialPaths = emptyList()
        treeInitialRoot = null
        activeToolScreen = null
    }

    PredictiveBackHandler(enabled = isBackActive && activeToolScreen != null) { progress: Flow<BackEventCompat> ->
        var cancelled = false
        try {
            isToolPredictiveBackActive = true
            progress.collect { backEvent ->
                toolPredictiveBackEdge = backEvent.swipeEdge
                toolPredictiveBackProgress.snapTo(backEvent.progress)
            }
            closeActiveToolScreen()
        } catch (e: CancellationException) {
            cancelled = true
            scope.launch {
                try {
                    toolPredictiveBackProgress.animateTo(
                        targetValue = 0f,
                        animationSpec = spring(dampingRatio = 0.85f, stiffness = 500f)
                    )
                } finally {
                    isToolPredictiveBackActive = false
                }
            }
            throw e
        } finally {
            if (!cancelled) {
                isToolPredictiveBackActive = false
                scope.launch { toolPredictiveBackProgress.snapTo(0f) }
            }
        }
    }

    // Gate BackHandler so Android 14–15 predictive back works natively when on landing page
    // and never intercepts back presses while ViewerScreen or FileViewerScreen is on top.
    val shouldInterceptBack = isBackActive && activeToolScreen == null && (
        showTabSwitcher ||
            isSelectionMode ||
            isSearchActive ||
            activeCategory != null ||
            !activeTab.isOnLanding
        )
    BackHandler(enabled = shouldInterceptBack) {
        when {
            showTabSwitcher -> showTabSwitcher = false
            isSelectionMode -> selectedPaths = emptySet()
            isSearchActive -> closeSearch()
            navigateUp() -> Unit
            else -> onBack()
        }
    }

    val currentFolderName = remember(currentPath, activeVolumeRoot, activeCategory, isOnLanding, storageVolumes, vaultRootPath) {
        when {
            activeCategory != null -> activeCategory.label
            isOnLanding -> "Files"
            currentPath == activeVolumeRoot -> when {
                vaultRootPath != null && activeVolumeRoot == vaultRootPath -> "Notes"
                else -> storageVolumes.firstOrNull { it.rootPath == activeVolumeRoot }?.name
                    ?: File(activeVolumeRoot).name.ifBlank { "Internal storage" }
            }
            SafStorageBridge.isSafPath(currentPath) -> {
                val docId = SafStorageBridge.decodeSafPath(currentPath)?.second.orEmpty()
                docId.substringAfterLast('/').substringAfterLast(':').ifBlank { "SAF Folder" }
            }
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
            // Emre-consistent Floating Pill Top Bar
            val searchPlaceholder = when {
                (activeTab.isOnLanding && activeCategory == null) || searchFilter.searchFullStorage ->
                    "Search full storage, contents, ext:pdf…"
                else -> "Search in $currentFolderName…"
            }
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
                searchPlaceholder = searchPlaceholder,
                tabCount = tabs.size,
                isCurrentBookmarked = isCurrentBookmarked,
                showHidden = showHidden,
                showOverflow = showTopOverflow,
                onOverflowChange = { showTopOverflow = it },
                onMenuClick = onOpenMenu,
                onNavigateUp = { navigateUp() },
                onSearchToggle = {
                    if (isSearchActive) {
                        closeSearch()
                    } else {
                        searchFilter = FileSearchFilter(
                            category = activeCategory?.takeIf {
                                it != FileCategory.ALL &&
                                    it != FileCategory.LARGE_FILES &&
                                    it != FileCategory.RECENT
                            },
                            minSizeBytes = if (activeCategory == FileCategory.LARGE_FILES) 50L * 1024L * 1024L else null,
                            modifiedAfterMillis = if (activeCategory == FileCategory.RECENT) {
                                System.currentTimeMillis() - 7L * 24L * 60L * 60L * 1000L
                            } else {
                                null
                            },
                            includeSubfolders = true,
                            showHidden = showHidden
                        )
                        isSearchActive = true
                    }
                },
                onSearchQueryChange = { searchQuery = it },
                onSearchSubmit = { submitted ->
                    recentSearches = FilesPreferencesStore.recordRecentSearch(context, submitted)
                },
                onOpenViewOptions = {
                    applySortToFolderOnly = currentFolderOverride != null
                    showSortSheet = true
                },
                onOpenTabs = { showTabSwitcher = true },
                onToggleHidden = {
                    val next = !showHidden
                    saveDisplayOverrideOrGlobal(newHidden = next)
                },
                onRefresh = { triggerRefresh() },
                onNewFolder = { createDialogIsFolder = true },
                onNewTextFile = { createDialogIsFolder = false },
                onToggleBookmark = {
                    if (!isOnLanding && activeCategory == null) {
                        val targetPath = currentPath
                        scope.launch {
                            val (added, updatedBookmarks) = withContext(Dispatchers.IO) {
                                val isAdded = FileExplorerEngine.toggleCustomBookmark(context, targetPath)
                                val list = FileExplorerEngine.loadCustomBookmarks(context)
                                isAdded to list
                            }
                            customBookmarks = updatedBookmarks
                            onShowMessage(if (added) "Pinned folder to bookmarks" else "Removed from bookmarks")
                        }
                    }
                },
                onNewTab = { openNewTab() },
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
            )

            // Solid Explorer-style instant 1-tap horizontal tab strip
            if (!isSearchActive) {
                FilesSolidTabStrip(
                    tabs = tabs,
                    activeTabId = activeTab.id,
                    onSelectTab = { id ->
                        activeTabId = id
                        selectedPaths = emptySet()
                    },
                    onCloseTab = { id -> closeTab(id) },
                    onNewTab = { openNewTab() },
                    onOpenTelegramTab = { openTelegramDriveTab() }
                )
            }

            // Permission fallback banner
            if (!hasAllFiles) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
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
                            Icons.Outlined.Warning,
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

            // Consistent monochrome floating filter pills (when search is active)
            if (isSearchActive) {
                FileAdvancedSearchFilterBar(
                    filter = searchFilter,
                    onFilterChange = { searchFilter = it },
                    showScopePill = !activeTab.isOnLanding && activeCategory == null,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
                )
                val activeIdxProgress = contentIndexProgress?.takeIf { it.isRunning && it.totalCount > 0 }
                if (activeIdxProgress != null) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 2.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = "Indexing full storage contents… ${activeIdxProgress.indexedCount} / ${activeIdxProgress.totalCount}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                        )
                        LinearProgressIndicator(
                            progress = {
                                (activeIdxProgress.indexedCount.toFloat() / activeIdxProgress.totalCount.toFloat())
                                    .coerceIn(0f, 1f)
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(2.dp)
                                .clip(CircleShape)
                        )
                    }
                } else if (isContentSearching) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 2.dp)
                            .height(2.dp)
                            .clip(CircleShape)
                    )
                }
            }

            // Background Transfer Queue Progress Banner
            if (transferState.activeJob != null) {
                FileTransferProgressBanner(
                    transferState = transferState,
                    onCancel = { FileTransferManager.cancelActiveJob() },
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
                )
            }

            // Breadcrumb bar (only inside storage paths, not on landing page or active search)
            if (!isOnLanding && !isSearchActive && activeCategory == null && !isCurrentSaf) {
                PathBreadcrumbBar(
                    rootPath = activeVolumeRoot,
                    rootLabel = when {
                        activeVolumeRoot == "/" -> "/"
                        vaultRootPath != null && activeVolumeRoot == vaultRootPath -> "Notes"
                        else -> storageVolumes.firstOrNull { it.rootPath == activeVolumeRoot }?.name
                            ?: File(activeVolumeRoot).name.ifBlank { "Internal" }
                    },
                    currentPath = currentPath,
                    onSelectPath = { target ->
                        closeSearch()
                        navigateToPath(target, activeVolumeRoot)
                    }
                )

                var folderSidecar by remember(currentPath, refreshNonce) {
                    mutableStateOf<com.amresalehin.emre.notes.FileSidecarMeta?>(null)
                }
                LaunchedEffect(currentPath, refreshNonce) {
                    folderSidecar = withContext(Dispatchers.IO) {
                        val dir = File(currentPath)
                        if (dir.exists() && dir.isDirectory) {
                            com.amresalehin.emre.notes.SidecarTagCodec.readFileSidecar(dir)
                        } else null
                    }
                }
                val activeFolderMeta = folderSidecar
                if (activeFolderMeta != null && (activeFolderMeta.description.isNotBlank() || activeFolderMeta.tags.isNotEmpty())) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 4.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .clickable {
                                sidecarTarget = FileExplorerEngine.toFileEntry(File(currentPath))
                            }
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            if (activeFolderMeta.tags.isNotEmpty()) {
                                Text(
                                    text = activeFolderMeta.tags.joinToString("  ") { "#${it.title}" },
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                )
                            }
                            if (activeFolderMeta.description.isNotBlank()) {
                                Text(
                                    text = activeFolderMeta.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            // Persistent clipboard paste banner (routed through background FileTransferManager with conflict resolution)
            val activeClipboard = clipboard
            if (activeClipboard != null && !isOnLanding && !isSearchActive && activeCategory == null && !isCurrentSaf) {
                ClipboardBanner(
                    clipboard = activeClipboard,
                    isBusy = isBusyOperation,
                    onPasteHere = {
                        val dest = currentPath
                        val clip = activeClipboard
                        clipboard = null
                        FileTransferManager.enqueuePaste(
                            context = context,
                            clipboard = clip,
                            destinationDirPath = dest,
                            defaultPolicy = ConflictPolicy.ASK
                        ) { result ->
                            onShowMessage(result.message)
                            triggerRefresh(result.affectedPaths)
                        }
                    },
                    onCancel = { clipboard = null }
                )
            }

            // Cross-Tab Cloud -> Local paste banner (Telegram Drive -> Local folder)
            val activeCloudClip = telegramCloudClipboard
            if (activeCloudClip != null && activeCloudClip.files.isNotEmpty() && !isOnLanding && !isSearchActive && activeCategory == null && !isCurrentSaf) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = TelegramDriveIcons.TelegramLogo,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = if (activeCloudClip.isCut) {
                                "Move ${activeCloudClip.files.size} cloud item(s) to $currentFolderName"
                            } else {
                                "Paste ${activeCloudClip.files.size} cloud item(s) to $currentFolderName"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            modifier = Modifier
                                .weight(1f)
                                .basicMarquee(iterations = Int.MAX_VALUE)
                        )
                        FilledTonalButton(
                            onClick = {
                                val destDir = File(currentPath)
                                val files = activeCloudClip.files
                                val isCut = activeCloudClip.isCut
                                TelegramCloudClipboard.clear()
                                val repo = TelegramDriveGraph.get(context).driveRepository
                                onShowMessage("Downloading ${files.size} cloud item(s) to $currentFolderName…")
                                var done = 0
                                files.forEach { cloudFile ->
                                    repo.downloadFileToDirectory(
                                        file = cloudFile,
                                        destDir = destDir,
                                        deleteCloudAfter = isCut
                                    ) { result ->
                                        scope.launch(Dispatchers.Main) {
                                            result.onSuccess { saved ->
                                                done++
                                                triggerRefresh(listOf(saved.absolutePath))
                                                if (done == files.size) {
                                                    onShowMessage("Saved ${files.size} item(s) to $currentFolderName")
                                                }
                                            }.onFailure { err ->
                                                onShowMessage(err.message ?: "Download failed")
                                            }
                                        }
                                    }
                                }
                            },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                        ) {
                            Text("Paste")
                        }
                        IconButton(
                            onClick = { TelegramCloudClipboard.clear() },
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(Icons.Default.Close, contentDescription = "Cancel", modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }

            // Pull-to-refresh container wrapping Landing, List, and Grid views with fast scrollbars
            val landingListState = rememberLazyListState()
            val fileListState = rememberLazyListState()
            val fileGridState = rememberLazyGridState()
            LaunchedEffect(scrollToTopNonce) {
                if (scrollToTopNonce > 0) {
                    landingListState.scrollToItem(0)
                    fileListState.scrollToItem(0)
                    fileGridState.scrollToItem(0)
                }
            }
            LaunchedEffect(pendingScrollToFilePath, groupedEntries, currentPath, viewMode, isLoading) {
                val target = pendingScrollToFilePath ?: return@LaunchedEffect
                val targetParent = File(target).parentFile?.absolutePath
                if (targetParent != null && !currentPath.equals(targetParent, ignoreCase = true)) {
                    return@LaunchedEffect
                }
                var lazyIndex = 0
                var matchedEntry: FileEntry? = null
                for (group in groupedEntries) {
                    if (group.title != null) lazyIndex++
                    val pos = group.entries.indexOfFirst { it.path.equals(target, ignoreCase = true) }
                    if (pos >= 0) {
                        lazyIndex += pos
                        matchedEntry = group.entries[pos]
                        break
                    }
                    lazyIndex += group.entries.size
                }
                if (matchedEntry != null) {
                    if (viewMode == FileViewMode.LIST || viewMode == FileViewMode.COMPACT) {
                        fileListState.scrollToItem(lazyIndex)
                    } else {
                        fileGridState.scrollToItem(lazyIndex)
                    }
                    selectedPaths = setOf(matchedEntry.path)
                    pendingScrollToFilePath = null
                } else if (!isLoading && isCurrentContentLoaded) {
                    pendingScrollToFilePath = null
                }
            }
            val nonLandingBottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

            ObserveScrollBusy("files_scroll") {
                landingListState.isScrollInProgress ||
                    fileListState.isScrollInProgress ||
                    fileGridState.isScrollInProgress
            }

            val isDarkFilesTheme = MaterialTheme.colorScheme.surface.luminance() < 0.5f
            val flatGroupedEntries = remember(groupedEntries) {
                groupedEntries.flatMap { it.entries }
            }
            val currentFilesEntries by rememberUpdatedState(flatGroupedEntries)
            LaunchedEffect(viewMode, gridColumns, isOnLanding, isDarkFilesTheme) {
                if (isOnLanding) return@LaunchedEffect
                val isListOrCompact = viewMode == FileViewMode.LIST || viewMode == FileViewMode.COMPACT
                val effectiveCols = gridColumns.coerceIn(1, 6)
                val decodePx = if (isListOrCompact) {
                    if (viewMode == FileViewMode.COMPACT) 96 else 200
                } else {
                    when {
                        effectiveCols <= 1 -> 900
                        effectiveCols == 2 -> 512
                        effectiveCols == 3 -> 360
                        else -> 240
                    }
                }
                val loader = Coil.imageLoader(context)
                snapshotFlow {
                    val lastIdx = if (isListOrCompact) {
                        fileListState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
                    } else {
                        fileGridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
                    }
                    lastIdx / 4
                }
                    .distinctUntilChanged()
                    .collectLatest { bucket ->
                        delay(40L)
                        val list = currentFilesEntries
                        if (list.isEmpty()) return@collectLatest
                        val start = ((bucket + 1) * 4).coerceAtLeast(0)
                        val end = (start + 24).coerceAtMost(list.size)
                        if (start >= end) return@collectLatest
                        val candidates = list.subList(start, end).filter { entry ->
                            !entry.isDirectory && (
                                entry.isImage ||
                                    entry.isVideo ||
                                    FileExplorerThumbnailFetcher.isSupportedExtension(entry.extension)
                                )
                        }
                        if (candidates.isEmpty()) return@collectLatest
                        for (i in candidates.indices step 4) {
                            val batchEnd = (i + 4).coerceAtMost(candidates.size)
                            for (j in i until batchEnd) {
                                val entry = candidates[j]
                                val req = if (entry.isImage || entry.isVideo) {
                                    buildFileMediaThumbRequest(context, entry, decodePx)
                                } else {
                                    buildFileRichPreviewRequest(context, entry, decodePx, isDarkFilesTheme)
                                }
                                loader.enqueue(req)
                            }
                            if (batchEnd < candidates.size) delay(24L)
                        }
                    }
            }

            val fastScrollSections = remember(groupedEntries) {
                buildFileExplorerGroupSections(groupedEntries)
            }
            val fastScrollPreviewSections = remember(groupedEntries, sortOrder) {
                buildFileExplorerSortPreviewSections(groupedEntries, sortOrder)
            }

            LaunchedEffect(currentPath, activeCategory, isSearchActive) {
                if (!isOnLanding) {
                    fileListState.scrollToItem(0)
                    fileGridState.scrollToItem(0)
                }
            }

            val pullRefreshState = rememberPullToRefreshState()
            PullToRefreshBox(
                isRefreshing = isRefreshing,
                onRefresh = {
                    isRefreshing = true
                    triggerRefresh(forceFullResync = true)
                },
                state = pullRefreshState,
                indicator = {
                    PullToRefreshDefaults.Indicator(
                        state = pullRefreshState,
                        isRefreshing = isRefreshing,
                        modifier = Modifier.align(Alignment.TopCenter)
                    )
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

                val dispatchSingleAction: (FileEntry, SingleFileAction) -> Unit = { entry, action ->
                    handleSingleFileAction(
                        action = action,
                        entry = entry,
                        context = context,
                        scope = scope,
                        fallbackDirPath = currentPath,
                        onOpen = { openEntry(entry) },
                        onOpenDocumentView = { onOpenFileInViewer(entry, FileViewerMode.DOCUMENT) },
                        onTranscribeAudio = { transcribeTarget = entry },
                        onExtractPdfPages = { pdfExtractTarget = entry },
                        onInspectHex = { onOpenFileInViewer(entry, FileViewerMode.HEX) },
                        onOpenInNewTab = { openNewTab(path = entry.path) },
                        onAnalyzeTree = {
                            treeInitialRoot = entry.path
                            activeToolScreen = FileExplorerToolScreen.TREE
                        },
                        onConvertFile = {
                            convertInitialPaths = listOf(entry.path)
                            convertAllowedCategories = null
                            convertScreenTitle = "File Converter"
                            activeToolScreen = FileExplorerToolScreen.CONVERT
                        },
                        onRename = { renameTarget = entry },
                        onCopy = { clipboard = FileClipboard(ClipboardOperation.COPY, listOf(entry.path)) },
                        onMove = { clipboard = FileClipboard(ClipboardOperation.MOVE, listOf(entry.path)) },
                        onCompress = { compressTargets = listOf(entry) },
                        onEncryptDecrypt = { isDecrypt -> passphraseTarget = entry to isDecrypt },
                        onExtractFinished = { res ->
                            onShowMessage(res.message)
                            triggerRefresh(res.affectedPaths)
                        },
                        onDelete = { deleteTargets = listOf(entry) },
                        onToggleKnowledgeIndex = {
                            scope.launch {
                                val added = withContext(Dispatchers.IO) {
                                    val appCtx = context.applicationContext
                                    if (com.amresalehin.emre.notes.KnowledgeVaultManager.isFolderIndexed(appCtx, entry.path)) {
                                        com.amresalehin.emre.notes.KnowledgeVaultManager.removeIndexedFolder(appCtx, entry.path)
                                        false
                                    } else {
                                        com.amresalehin.emre.notes.KnowledgeVaultManager.addIndexedFolder(appCtx, entry.path)
                                    }
                                }
                                onShowMessage(
                                    if (added) "Added \"${entry.name}\" to Knowledge Index"
                                    else "Removed \"${entry.name}\" from Knowledge Index"
                                )
                            }
                        },
                        onTagsAndNote = { sidecarTarget = entry },
                        onProperties = { propertiesTarget = entry },
                        onBookmarkToggled = { added ->
                            scope.launch {
                                val updatedBookmarks = withContext(Dispatchers.IO) {
                                    FileExplorerEngine.loadCustomBookmarks(context)
                                }
                                customBookmarks = updatedBookmarks
                                onShowMessage(if (added) "Pinned \"${entry.name}\"" else "Removed bookmark")
                            }
                        },
                        onMessage = onShowMessage,
                        onBusyChange = { isBusyOperation = it }
                    )
                }

                val isSearchIdle = isSearchActive && searchQuery.isBlank() && !searchFilter.hasActiveConstraints
                if (isSearchIdle) {
                    FileSearchIdlePanel(
                        recentSearches = recentSearches,
                        onSelectRecent = { q ->
                            searchQuery = q
                            recentSearches = FilesPreferencesStore.recordRecentSearch(context, q)
                        },
                        onRemoveRecent = { q ->
                            recentSearches = FilesPreferencesStore.removeRecentSearch(context, q)
                        },
                        onClearAllRecent = {
                            FilesPreferencesStore.clearRecentSearches(context)
                            recentSearches = emptyList()
                        },
                        onApplyQuickPreset = { presetQuery, presetFilter ->
                            searchQuery = presetQuery
                            searchFilter = presetFilter
                        },
                        baseFilter = searchFilter,
                        modifier = Modifier.fillMaxSize()
                    )
                } else if (isOnLanding) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        LazyColumn(
                            state = landingListState,
                            flingBehavior = rememberGalleryFlingBehavior(),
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
                                    recentDirectories = recentDirectories,
                                    onSelectRecentDirectory = { path -> navigateToPath(path) },
                                    onRemoveRecentDirectory = { path ->
                                        val remaining = recentDirectories.filterNot { it == path }
                                        recentDirectories = remaining
                                        scope.launch(Dispatchers.IO) {
                                            FilesPreferencesStore.saveRecentDirectories(context, remaining)
                                        }
                                    },
                                    onClearRecentDirectories = {
                                        recentDirectories = emptyList()
                                        scope.launch(Dispatchers.IO) {
                                            FilesPreferencesStore.clearRecentDirectories(context)
                                        }
                                    },
                                    customBookmarks = customBookmarks,
                                    categoryCounts = categoryCounts,
                                    trashCount = trashCount,
                                    onSelectVolume = { vol -> navigateToPath(vol.rootPath, vol.rootPath) },
                                    onSelectCategory = { cat -> updateActiveTab { it.copy(activeCategory = cat) } },
                                    onSelectBookmark = { bm ->
                                        if (bm.isDirectory) {
                                            navigateToPath(bm.path)
                                        } else {
                                            val targetFile = File(bm.path)
                                            if (targetFile.exists() && targetFile.isFile) {
                                                openEntry(FileExplorerEngine.toFileEntry(targetFile, computeChildCount = false))
                                            } else {
                                                onShowMessage("Pinned file not found")
                                            }
                                        }
                                    },
                                    onOpenScanTool = { mode ->
                                        activeScanMode = mode
                                        activeToolScreen = FileExplorerToolScreen.DUPLICATES
                                    },
                                    onOpenTrash = { activeToolScreen = FileExplorerToolScreen.BIN },
                                    onOpenAppManager = { activeToolScreen = FileExplorerToolScreen.APP_MANAGER },
                                    onOpenStorageAccess = { activeToolScreen = FileExplorerToolScreen.SAF },
                                    onOpenTree = {
                                        treeInitialRoot = null
                                        activeToolScreen = FileExplorerToolScreen.TREE
                                    },
                                    onOpenConvertTool = { title, categories ->
                                        convertInitialPaths = emptyList()
                                        convertScreenTitle = title
                                        convertAllowedCategories = categories
                                        activeToolScreen = FileExplorerToolScreen.CONVERT
                                    },
                                    onOpenRclone = {
                                        activeToolScreen = FileExplorerToolScreen.RCLONE
                                    },
                                    onOpenTelegramDrive = {
                                        openTelegramDriveTab()
                                    },
                                    onOpenBatchOrganizer = onOpenBatchOrganizer,
                                    onOpenDateFixer = onOpenDateFixer,
                                    vaultNoteCount = vaultNoteCount,
                                    onOpenVault = {
                                        scope.launch {
                                            val vaultRoot = withContext(Dispatchers.IO) {
                                                com.amresalehin.emre.notes.KnowledgeVaultManager.resolveVaultRoot(context.applicationContext)
                                            }
                                            vaultRootPath = vaultRoot.absolutePath
                                            navigateToPath(
                                                targetPath = vaultRoot.absolutePath,
                                                newVolumeRoot = vaultRoot.absolutePath
                                            )
                                        }
                                    },
                                    onOpenDailyNote = {
                                        scope.launch {
                                            val result = withContext(Dispatchers.IO) {
                                                runCatching {
                                                    val dailyFile = com.amresalehin.emre.notes.KnowledgeVaultManager.ensureDailyNoteFile(context.applicationContext)
                                                    val dailyEntry = FileExplorerEngine.toFileEntry(dailyFile)
                                                    val count = com.amresalehin.emre.ai.documents.UnifiedKnowledgeIndexer.countVaultNotes(context.applicationContext)
                                                    dailyEntry to count
                                                }.getOrNull()
                                            }
                                            if (result != null) {
                                                vaultNoteCount = result.second
                                                onOpenFileInViewer(result.first, FileViewerMode.TEXT)
                                            } else {
                                                Toast.makeText(context, "Could not open Daily Note", Toast.LENGTH_SHORT).show()
                                            }
                                        }
                                    }
                                )
                            }
                        }
                    }
                } else if (viewMode == FileViewMode.LIST || viewMode == FileViewMode.COMPACT) {
                    val isCompact = viewMode == FileViewMode.COMPACT
                    Box(modifier = Modifier.fillMaxSize()) {
                        LazyColumn(
                            state = fileListState,
                            flingBehavior = rememberGalleryFlingBehavior(),
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(
                                start = 14.dp,
                                end = 14.dp,
                                top = 6.dp,
                                bottom = nonLandingBottomInset + 84.dp
                            ),
                            verticalArrangement = Arrangement.spacedBy(if (isCompact) 3.dp else 6.dp)
                        ) {
                            if (isSearchActive && telegramSearchMatches.isNotEmpty()) {
                                item(key = "telegram_search_matches", contentType = "telegram_search") {
                                    TelegramCloudSearchCard(
                                        matches = telegramSearchMatches,
                                        onOpenTelegramDrive = {
                                            openTelegramDriveTab()
                                        }
                                    )
                                }
                            }
                            if (isCurrentContentLoaded && !isLoading && !isContentSearching && displayEntries.isEmpty() && telegramSearchMatches.isEmpty()) {
                                item(key = "empty_state") {
                                    FilesEmptyState(title = emptyTitle, subtitle = emptySubtitle)
                                }
                            } else {
                                groupedEntries.forEach { group ->
                                    if (group.title != null) {
                                        item(key = "group_header_${group.key}", contentType = "group_header") {
                                            FilesGroupHeader(
                                                title = group.title,
                                                count = group.entries.size
                                            )
                                        }
                                    }
                                    items(
                                        items = group.entries,
                                        key = { it.path },
                                        contentType = { entry ->
                                            when {
                                                entry.isDirectory -> "dir"
                                                entry.isImage || entry.isVideo -> "media"
                                                else -> "file"
                                            }
                                        }
                                    ) { entry ->
                                        FileListRow(
                                            entry = entry,
                                            selected = entry.path in selectedPaths,
                                            selectionMode = isSelectionMode,
                                            showParentPath = (isSearchActive || activeCategory != null) && groupBy != FileGroupBy.FOLDER,
                                            compact = isCompact,
                                            folderSizeBytes = folderSizesMap[entry.path],
                                            contentSnippet = if (isSearchActive) contentSnippets[entry.path] else null,
                                            onClick = {
                                                if (isSelectionMode) toggleSelection(entry.path) else openEntry(entry)
                                            },
                                            onLongClick = { selectRangeOrToggle(entry.path) },
                                            onIconTap = { toggleSelection(entry.path) },
                                            onAction = { action -> dispatchSingleAction(entry, action) }
                                        )
                                    }
                                }
                            }
                        }
                        HomeFastScrollbar(
                            listState = fileListState,
                            topContentPadding = 6.dp,
                            bottomContentPadding = nonLandingBottomInset + 24.dp,
                            thumbColor = MaterialTheme.colorScheme.primary,
                            sections = fastScrollSections,
                            previewSections = fastScrollPreviewSections
                        )
                    }
                } else {
                    val effectiveColumns = gridColumns.coerceIn(1, 6)
                    val gridSpacing = if (effectiveColumns >= 4) 6.dp else 8.dp
                    val gridHorizontalPadding = if (effectiveColumns >= 5) 10.dp else 14.dp
                    Box(modifier = Modifier.fillMaxSize()) {
                        LazyVerticalGrid(
                            state = fileGridState,
                            columns = GridCells.Fixed(effectiveColumns),
                            flingBehavior = rememberGalleryFlingBehavior(),
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(
                                start = gridHorizontalPadding,
                                end = gridHorizontalPadding,
                                top = 8.dp,
                                bottom = nonLandingBottomInset + 84.dp
                            ),
                            horizontalArrangement = Arrangement.spacedBy(gridSpacing),
                            verticalArrangement = Arrangement.spacedBy(gridSpacing)
                        ) {
                            if (isSearchActive && telegramSearchMatches.isNotEmpty()) {
                                item(
                                    key = "telegram_search_matches_grid",
                                    span = { GridItemSpan(maxLineSpan) },
                                    contentType = "telegram_search"
                                ) {
                                    TelegramCloudSearchCard(
                                        matches = telegramSearchMatches,
                                        onOpenTelegramDrive = {
                                            openTelegramDriveTab()
                                        }
                                    )
                                }
                            }
                            if (isCurrentContentLoaded && !isLoading && !isContentSearching && displayEntries.isEmpty() && telegramSearchMatches.isEmpty()) {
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
                                            span = { GridItemSpan(maxLineSpan) },
                                            contentType = "group_header"
                                        ) {
                                            FilesGroupHeader(
                                                title = group.title,
                                                count = group.entries.size
                                            )
                                        }
                                    }
                                    gridItems(
                                        items = group.entries,
                                        key = { it.path },
                                        contentType = { entry ->
                                            when {
                                                entry.isDirectory -> "dir"
                                                entry.isImage || entry.isVideo -> "media"
                                                else -> "file"
                                            }
                                        }
                                    ) { entry ->
                                        FileGridCard(
                                            entry = entry,
                                            gridColumns = effectiveColumns,
                                            selected = entry.path in selectedPaths,
                                            selectionMode = isSelectionMode,
                                            folderSizeBytes = folderSizesMap[entry.path],
                                            onClick = {
                                                if (isSelectionMode) toggleSelection(entry.path) else openEntry(entry)
                                            },
                                            onLongClick = { selectRangeOrToggle(entry.path) },
                                            onAction = { action -> dispatchSingleAction(entry, action) }
                                        )
                                    }
                                }
                            }
                        }
                        HomeFastGridScrollbar(
                            gridState = fileGridState,
                            thumbColor = MaterialTheme.colorScheme.primary,
                            sections = fastScrollSections,
                            previewSections = fastScrollPreviewSections
                        )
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
                .navigationBarsPadding()
                .padding(end = 20.dp, bottom = 20.dp)
        ) {
            Box {
                FloatingActionButton(
                    onClick = { showNewMenu = true },
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.testTag("files_create_fab")
                ) {
                    Icon(Icons.Outlined.Add, contentDescription = "Create new")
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
                    if (!isCurrentSaf) {
                        DropdownMenuItem(
                            text = { Text("New Note") },
                            leadingIcon = { Icon(Icons.Outlined.Edit, contentDescription = null) },
                            onClick = {
                                showNewMenu = false
                                showNewVaultNoteDialog = true
                            }
                        )
                    }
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

        // Emre-consistent Multi-Select Floating Action Toolbar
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
                },
                onInvertSelection = {
                    val allPaths = entries.mapTo(HashSet()) { it.path }
                    selectedPaths = allPaths - selectedPaths
                },
                onMultiProperties = {
                    if (selectedEntries.isNotEmpty()) {
                        multiPropertiesTargets = selectedEntries
                    }
                },
                onUploadToTelegramDrive = {
                    val uploadFiles = selectedEntries.filter { !it.isDirectory }
                    if (uploadFiles.isEmpty()) {
                        onShowMessage("Select at least one file to upload")
                    } else {
                        val repo = TelegramDriveGraph.get(context).driveRepository
                        if (repo.authStep.value != TelegramAuthStep.READY) {
                            onShowMessage("Sign in to Telegram Drive first")
                            selectedPaths = emptySet()
                            openTelegramDriveTab()
                        } else {
                            val destChatId = repo.backupDestinationChatId.value.takeIf { it != 0L }
                            uploadFiles.forEach { entry ->
                                repo.uploadFile(
                                    filePath = entry.path,
                                    originalFileName = entry.name,
                                    chatId = destChatId,
                                    onError = { err -> onShowMessage(err) }
                                )
                            }
                            selectedPaths = emptySet()
                            onShowMessage("Queued ${uploadFiles.size} file${if (uploadFiles.size == 1) "" else "s"} for Telegram Drive")
                        }
                    }
                }
            )
        }

        // Embedded Telegram Drive Tab (Solid Explorer-style seamless tab switching + cross-tab copy/cut/paste)
        if (activeTab.isTelegramDrive && activeToolScreen == null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .zIndex(3f)
                    .background(MaterialTheme.colorScheme.background)
            ) {
                TelegramDriveScreen(
                    isVisible = isBackActive && !showTabSwitcher,
                    explorerTabCount = tabs.size,
                    onOpenExplorerTabs = { showTabSwitcher = true },
                    topTabStrip = {
                        FilesSolidTabStrip(
                            tabs = tabs,
                            activeTabId = activeTab.id,
                            onSelectTab = { id ->
                                activeTabId = id
                                selectedPaths = emptySet()
                            },
                            onCloseTab = { id -> closeTab(id) },
                            onNewTab = { openNewTab() },
                            onOpenTelegramTab = { openTelegramDriveTab() }
                        )
                    },
                    localClipboard = clipboard,
                    onClearLocalClipboard = { clipboard = null },
                    onOpenMediaInViewer = onOpenMediaInViewer,
                    onOpenFileInViewer = onOpenFileInViewer,
                    onMessage = onShowMessage,
                    onBack = {
                        val localTab = tabs.firstOrNull { !it.isTelegramDrive }
                        if (localTab != null) {
                            activeTabId = localTab.id
                        } else {
                            closeTab(activeTab.id)
                        }
                    }
                )
            }
        }

        // Dedicated full-screen tool screens (Duplicate, Bin, SAF, App Manager, Convert, Tree, Rclone)
        if (activeToolScreen != null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .zIndex(5f)
                    .predictiveBackForegroundLayer(
                        active = isToolPredictiveBackActive,
                        progressProvider = { toolPredictiveBackProgress.value },
                        edgeProvider = { toolPredictiveBackEdge }
                    )
                    .background(MaterialTheme.colorScheme.background)
            ) {
        CompositionLocalProvider(LocalScreenBackActive provides isBackActive) {
        when (activeToolScreen) {
            FileExplorerToolScreen.DUPLICATES,
            FileExplorerToolScreen.ALIKE,
            FileExplorerToolScreen.CLEANER -> {
                val focusedMode = activeScanMode
                val (toolTitle, toolModes, toolTag) = if (focusedMode != null) {
                    Triple(
                        focusedMode.label,
                        listOf(focusedMode),
                        "files_tool_screen_${focusedMode.name.lowercase()}"
                    )
                } else {
                    when (activeToolScreen) {
                        FileExplorerToolScreen.ALIKE -> Triple(
                            "Alike",
                            listOf(
                                CleanupScanMode.SIMILAR_IMAGES,
                                CleanupScanMode.SIMILAR_VIDEOS,
                                CleanupScanMode.SAME_MUSIC
                            ),
                            "files_tool_screen_alike"
                        )
                        FileExplorerToolScreen.CLEANER -> Triple(
                            "Cleaner",
                            listOf(
                                CleanupScanMode.BIG_FILES,
                                CleanupScanMode.EMPTY_FILES,
                                CleanupScanMode.TEMPORARY_FILES,
                                CleanupScanMode.BAD_EXTENSIONS,
                                CleanupScanMode.BROKEN_FILES
                            ),
                            "files_tool_screen_cleaner"
                        )
                        else -> Triple(
                            "Duplicates",
                            listOf(CleanupScanMode.DUPLICATES),
                            "files_tool_screen_duplicates"
                        )
                    }
                }
                DuplicateFinderScreen(
                    rootPath = toolScanRoot,
                    showHidden = showHidden,
                    screenTitle = toolTitle,
                    allowedModes = toolModes,
                    initialMode = focusedMode ?: toolModes.first(),
                    screenTestTag = toolTag,
                    onDeletePaths = { paths ->
                        activeToolScreen = null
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
                    onOpenEntry = { entry ->
                        activeToolScreen = null
                        openEntry(entry)
                    },
                    onJumpToFolder = { targetPath ->
                        activeToolScreen = null
                        val targetFile = File(targetPath)
                        val destDir = if (targetFile.isDirectory) targetFile.absolutePath else (targetFile.parent ?: toolScanRoot)
                        navigateToPath(destDir)
                    },
                    onRefreshExplorer = { affected -> triggerRefresh(affected) },
                    onMessage = onShowMessage,
                    onBack = {
                        activeScanMode = null
                        activeToolScreen = null
                    }
                )
            }
            FileExplorerToolScreen.BIN -> {
                FilesRecycleBinScreen(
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
                    onBack = { activeToolScreen = null }
                )
            }
            FileExplorerToolScreen.SAF -> {
                StorageAccessScreen(
                    onRequestMountSaf = {
                        activeToolScreen = null
                        safTreeLauncher.launch(SafStorageBridge.buildOpenTreeIntent())
                    },
                    onOpenSafRoot = { root ->
                        activeToolScreen = null
                        SafStorageBridge.rootSafPath(root)?.let { safRootPath ->
                            navigateToPath(safRootPath, safRootPath)
                        }
                    },
                    onUnmountSafRoot = { root ->
                        SafStorageBridge.unmountTreeUri(context, root.treeUri)
                        onShowMessage("Unmounted ${root.label}")
                        refreshNonce++
                    },
                    onBack = { activeToolScreen = null }
                )
            }
            FileExplorerToolScreen.APP_MANAGER -> {
                val backupDir = File(initialRoot, "Download/APK_Backups").absolutePath
                AppManagerScreen(
                    backupDestinationDir = backupDir,
                    onBackupComplete = { msg ->
                        onShowMessage(msg)
                        triggerRefresh()
                    },
                    onBack = { activeToolScreen = null }
                )
            }
            FileExplorerToolScreen.TREE -> {
                DiskTreeScreen(
                    rootPath = treeInitialRoot ?: toolScanRoot,
                    volumes = storageVolumes,
                    showHidden = showHidden,
                    onOpenEntry = { entry ->
                        activeToolScreen = null
                        openEntry(entry)
                    },
                    onJumpToFolder = { targetPath ->
                        activeToolScreen = null
                        val targetFile = File(targetPath)
                        val destDir = if (targetFile.isDirectory) targetFile.absolutePath else (targetFile.parent ?: toolScanRoot)
                        navigateToPath(destDir)
                    },
                    onConvertPaths = { paths ->
                        convertInitialPaths = paths
                        convertAllowedCategories = null
                        convertScreenTitle = "File Converter"
                        activeToolScreen = FileExplorerToolScreen.CONVERT
                    },
                    onRefreshExplorer = { affected -> triggerRefresh(affected) },
                    onMessage = onShowMessage,
                    onBack = {
                        treeInitialRoot = null
                        activeToolScreen = null
                    }
                )
            }
            FileExplorerToolScreen.CONVERT -> {
                FileConverterScreen(
                    rootPath = toolScanRoot,
                    initialPaths = convertInitialPaths,
                    showHidden = showHidden,
                    isVisible = isBackActive,
                    allowedCategories = convertAllowedCategories,
                    screenTitle = convertScreenTitle,
                    onOpenEntry = { entry ->
                        convertAllowedCategories = null
                        convertScreenTitle = "File Converter"
                        activeToolScreen = null
                        openEntry(entry)
                    },
                    onJumpToFolder = { targetPath ->
                        convertAllowedCategories = null
                        convertScreenTitle = "File Converter"
                        activeToolScreen = null
                        navigateToPath(targetPath)
                    },
                    onRefreshExplorer = { affected -> triggerRefresh(affected) },
                    onMessage = onShowMessage,
                    onBack = {
                        convertInitialPaths = emptyList()
                        convertAllowedCategories = null
                        convertScreenTitle = "File Converter"
                        activeToolScreen = null
                    }
                )
            }
            FileExplorerToolScreen.RCLONE -> {
                RcloneScreen(
                    localStorageRoot = toolScanRoot,
                    isVisible = isBackActive,
                    onOpenMediaInViewer = onOpenMediaInViewer,
                    onOpenFileInViewer = onOpenFileInViewer,
                    onMessage = onShowMessage,
                    onBack = { activeToolScreen = null }
                )
            }
            FileExplorerToolScreen.TELEGRAM_DRIVE -> {
                TelegramDriveScreen(
                    isVisible = isBackActive,
                    onOpenMediaInViewer = onOpenMediaInViewer,
                    onOpenFileInViewer = onOpenFileInViewer,
                    onMessage = onShowMessage,
                    onBack = { activeToolScreen = null }
                )
            }
            null -> Unit
        }
        }
            }
        }

    }

    // --- Dialogs & Sheets ---

    transcribeTarget?.let { target ->
        AudioTranscribeBottomSheet(
            entry = target,
            onDismiss = { transcribeTarget = null },
            onShowMessage = onShowMessage
        )
    }

    pdfExtractTarget?.let { target ->
        PdfPageExtractBottomSheet(
            entry = target,
            onDismiss = { pdfExtractTarget = null },
            onShowMessage = onShowMessage
        )
    }

    if (showSortSheet) {
        FileSortAndViewSheet(
            sortOrder = sortOrder,
            groupBy = groupBy,
            viewMode = viewMode,
            gridColumns = gridColumns,
            showHidden = showHidden,
            onSortOrderChange = { saveDisplayOverrideOrGlobal(newSort = it) },
            onGroupByChange = { saveDisplayOverrideOrGlobal(newGroup = it) },
            onViewModeChange = { saveDisplayOverrideOrGlobal(newView = it) },
            onGridColumnsChange = { saveDisplayOverrideOrGlobal(newCols = it) },
            onShowHiddenChange = { saveDisplayOverrideOrGlobal(newHidden = it) },
            onDismiss = { showSortSheet = false },
            showFolderSizes = showFolderSizes,
            onShowFolderSizesChange = {
                showFolderSizes = it
                FilesPreferencesStore.saveShowFolderSizes(context, it)
            },
            isPerFolderScopeAvailable = !isOnLanding && activeCategory == null,
            applyToFolderOnly = applySortToFolderOnly,
            hasFolderOverride = currentFolderOverride != null,
            onApplyToFolderOnlyChange = { applySortToFolderOnly = it },
            onClearFolderOverride = {
                val keyToClear = activeOverrideKey ?: currentPath
                FilesPreferencesStore.clearFolderOverride(context, keyToClear)
                folderOverrides = folderOverrides - keyToClear
                applySortToFolderOnly = false
                onShowMessage("Reset view to global defaults")
            }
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
            onNewTelegramTab = { openTelegramDriveTab() },
            onDismiss = { showTabSwitcher = false }
        )
    }

    sidecarTarget?.let { entry ->
        FileSidecarEditorDialog(
            file = File(entry.path),
            onDismiss = { sidecarTarget = null },
            onSavedPaths = { paths -> triggerRefresh(paths) }
        )
    }

    if (showNewVaultNoteDialog) {
        val vaultRoot = remember(context) {
            com.amresalehin.emre.notes.KnowledgeVaultManager.resolveVaultRoot(context)
        }
        val targetVaultDir = remember(currentPath, vaultRoot) {
            val cur = File(currentPath)
            if (cur.absolutePath.startsWith(vaultRoot.absolutePath)) cur else null
        }
        var noteTitle by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showNewVaultNoteDialog = false },
            title = { Text("New Note") },
            text = {
                EmreTextField(
                    value = noteTitle,
                    onValueChange = { noteTitle = it },
                    placeholder = { Text("Note title") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val cleanTitle = noteTitle.trim().ifBlank { "Untitled Note" }
                        showNewVaultNoteDialog = false
                        scope.launch {
                            val savedFile = withContext(Dispatchers.IO) {
                                val appCtx = context.applicationContext
                                if (targetVaultDir != null && targetVaultDir.exists() && targetVaultDir.isDirectory) {
                                    com.amresalehin.emre.notes.KnowledgeVaultManager.saveMarkdownNote(
                                        context = appCtx,
                                        title = cleanTitle,
                                        body = "# $cleanTitle\n\n",
                                        subFolder = "",
                                        vaultRootOverride = targetVaultDir
                                    )
                                } else {
                                    com.amresalehin.emre.notes.KnowledgeVaultManager.saveMarkdownNote(
                                        context = appCtx,
                                        title = cleanTitle,
                                        body = "# $cleanTitle\n\n"
                                    )
                                }
                            }
                            val entry = withContext(Dispatchers.IO) {
                                FileExplorerEngine.toFileEntry(savedFile)
                            }
                            triggerRefresh(listOf(savedFile.absolutePath))
                            vaultNoteCount = withContext(Dispatchers.IO) {
                                com.amresalehin.emre.ai.documents.UnifiedKnowledgeIndexer.countVaultNotes(context)
                            }
                            onOpenFileInViewer(entry, FileViewerMode.TEXT)
                        }
                    }
                ) {
                    Text("Create")
                }
            },
            dismissButton = {
                TextButton(onClick = { showNewVaultNoteDialog = false }) {
                    Text("Cancel")
                }
            }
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
                        if (SafStorageBridge.isSafPath(currentPath)) {
                            if (isFolder) {
                                SafStorageBridge.createSafFolder(context, currentPath, name)
                            } else {
                                FileOperationResult(0, 1, "Creating text files directly inside SAF mounts is not supported")
                            }
                        } else if (isFolder) {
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
                val destZip = File(currentPath, safeZipName).absolutePath
                FileTransferManager.enqueueCompressZip(
                    context = context,
                    sourcePaths = targets.map { it.path },
                    destinationZipPath = destZip
                ) { result ->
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
                val safTargets = targets.filter { SafStorageBridge.isSafPath(it.path) }
                val localTargets = targets.filterNot { SafStorageBridge.isSafPath(it.path) }
                if (safTargets.isNotEmpty()) {
                    scope.launch {
                        val res = withContext(Dispatchers.IO) {
                            SafStorageBridge.deleteSafPaths(context, safTargets.map { it.path })
                        }
                        onShowMessage(res.message)
                        triggerRefresh(res.affectedPaths)
                    }
                }
                if (localTargets.isNotEmpty()) {
                    FileTransferManager.enqueueMoveToTrash(
                        context = context,
                        paths = localTargets.map { it.path }
                    ) { res ->
                        onShowMessage(res.message)
                        triggerRefresh(res.affectedPaths)
                    }
                }
            },
            onDeletePermanently = {
                deleteTargets = emptyList()
                selectedPaths = emptySet()
                val safTargets = targets.filter { SafStorageBridge.isSafPath(it.path) }
                val localTargets = targets.filterNot { SafStorageBridge.isSafPath(it.path) }
                if (safTargets.isNotEmpty()) {
                    scope.launch {
                        val res = withContext(Dispatchers.IO) {
                            SafStorageBridge.deleteSafPaths(context, safTargets.map { it.path })
                        }
                        onShowMessage(res.message)
                        triggerRefresh(res.affectedPaths)
                    }
                }
                if (localTargets.isNotEmpty()) {
                    FileTransferManager.enqueueDelete(
                        context = context,
                        paths = localTargets.map { it.path }
                    ) { res ->
                        onShowMessage(res.message)
                        triggerRefresh(res.affectedPaths)
                    }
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

    // Interactive Conflict Resolution Dialog driven by FileTransferManager
    transferState.pendingConflict?.let { conflict ->
        FileConflictResolutionDialog(
            conflict = conflict,
            onDecision = { decision -> FileTransferManager.resolveConflict(decision) },
            onCancelTransfer = { FileTransferManager.cancelActiveJob() }
        )
    }

    if (multiPropertiesTargets.isNotEmpty()) {
        MultiItemPropertiesDialog(
            entries = multiPropertiesTargets,
            onDismiss = { multiPropertiesTargets = emptyList() }
        )
    }



    passphraseTarget?.let { (entry, isDecrypt) ->
        FilePassphraseDialog(
            entry = entry,
            isDecrypt = isDecrypt,
            onConfirm = { passphrase ->
                passphraseTarget = null
                scope.launch {
                    isBusyOperation = true
                    val res = withContext(Dispatchers.IO) {
                        if (isDecrypt) {
                            FileExplorerToolsEngine.decryptFileWithPassphrase(entry.path, passphrase)
                        } else {
                            FileExplorerToolsEngine.encryptFileWithPassphrase(entry.path, passphrase)
                        }
                    }
                    isBusyOperation = false
                    onShowMessage(res.message)
                    triggerRefresh(res.affectedPaths)
                }
            },
            onDismiss = { passphraseTarget = null }
        )
    }
}

private enum class SingleFileAction {
    OPEN, OPEN_IN_DOCUMENT_VIEWER, TRANSCRIBE_AUDIO, EXTRACT_PDF_PAGES, OPEN_WITH, OPEN_IN_NEW_TAB, ANALYZE_TREE, CONVERT, INSPECT_HEX, RENAME, COPY, MOVE, COMPRESS, EXTRACT, ENCRYPT_DECRYPT, SHARE, BOOKMARK, TOGGLE_KNOWLEDGE_INDEX, TAGS_AND_NOTE, PROPERTIES, DELETE
}

private fun handleSingleFileAction(
    action: SingleFileAction,
    entry: FileEntry,
    context: android.content.Context,
    scope: kotlinx.coroutines.CoroutineScope,
    fallbackDirPath: String,
    onOpen: () -> Unit,
    onOpenDocumentView: () -> Unit,
    onTranscribeAudio: () -> Unit,
    onExtractPdfPages: () -> Unit,
    onInspectHex: () -> Unit,
    onOpenInNewTab: () -> Unit,
    onAnalyzeTree: () -> Unit,
    onConvertFile: () -> Unit,
    onRename: () -> Unit,
    onCopy: () -> Unit,
    onMove: () -> Unit,
    onCompress: () -> Unit,
    onEncryptDecrypt: (Boolean) -> Unit,
    onExtractFinished: (FileOperationResult) -> Unit,
    onDelete: () -> Unit,
    onToggleKnowledgeIndex: () -> Unit,
    onTagsAndNote: () -> Unit,
    onProperties: () -> Unit,
    onBookmarkToggled: (Boolean) -> Unit,
    onMessage: (String) -> Unit,
    onBusyChange: (Boolean) -> Unit
) {
    when (action) {
        SingleFileAction.OPEN -> onOpen()
        SingleFileAction.OPEN_IN_DOCUMENT_VIEWER -> onOpenDocumentView()
        SingleFileAction.TRANSCRIBE_AUDIO -> onTranscribeAudio()
        SingleFileAction.EXTRACT_PDF_PAGES -> onExtractPdfPages()
        SingleFileAction.OPEN_WITH -> {
            if (!FileExplorerEngine.openWithSystemApp(context, entry)) {
                onMessage("No app found to open ${entry.name}")
            }
        }
        SingleFileAction.OPEN_IN_NEW_TAB -> onOpenInNewTab()
        SingleFileAction.ANALYZE_TREE -> onAnalyzeTree()
        SingleFileAction.CONVERT -> onConvertFile()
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
        SingleFileAction.ENCRYPT_DECRYPT -> {
            val isEncrypted = entry.name.lowercase(Locale.ROOT).endsWith(FileExplorerToolsEngine.ENCRYPTED_EXTENSION)
            onEncryptDecrypt(isEncrypted)
        }
        SingleFileAction.EXTRACT -> {
            val destParent = File(entry.path).parent ?: fallbackDirPath
            val lower = entry.name.lowercase(Locale.ROOT)
            if (lower.endsWith(".tar") || lower.endsWith(".gz") || lower.endsWith(".tgz") || lower.endsWith(".tar.gz")) {
                scope.launch {
                    onBusyChange(true)
                    val res = withContext(Dispatchers.IO) {
                        FileExplorerToolsEngine.extractTarOrGzip(entry.path, destParent)
                    }
                    onBusyChange(false)
                    onExtractFinished(res)
                }
            } else {
                FileTransferManager.enqueueExtractZip(
                    context = context,
                    zipPath = entry.path,
                    destinationParentPath = destParent
                ) { res ->
                    onExtractFinished(res)
                }
            }
        }
        SingleFileAction.SHARE -> {
            if (!FileExplorerEngine.shareFiles(context, listOf(entry))) {
                onMessage("Cannot share folders directly — compress to ZIP first")
            }
        }
        SingleFileAction.BOOKMARK -> {
            scope.launch {
                val added = withContext(Dispatchers.IO) {
                    FileExplorerEngine.toggleCustomBookmark(context, entry.path)
                }
                onBookmarkToggled(added)
            }
        }
        SingleFileAction.TOGGLE_KNOWLEDGE_INDEX -> onToggleKnowledgeIndex()
        SingleFileAction.TAGS_AND_NOTE -> onTagsAndNote()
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
                Icons.Outlined.DeleteOutline,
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
    recentDirectories: List<String> = emptyList(),
    onSelectRecentDirectory: (String) -> Unit = {},
    onRemoveRecentDirectory: (String) -> Unit = {},
    onClearRecentDirectories: () -> Unit = {},
    customBookmarks: List<QuickBookmark>,
    categoryCounts: Map<FileCategory, Int>,
    trashCount: Int,
    onSelectVolume: (StorageVolumeInfo) -> Unit,
    onSelectCategory: (FileCategory) -> Unit,
    onSelectBookmark: (QuickBookmark) -> Unit,
    onOpenScanTool: (CleanupScanMode) -> Unit,
    onOpenTrash: () -> Unit,
    onOpenAppManager: () -> Unit,
    onOpenStorageAccess: () -> Unit,
    onOpenTree: () -> Unit,
    onOpenConvertTool: (String, List<ConvertCategory>) -> Unit,
    onOpenRclone: () -> Unit,
    onOpenTelegramDrive: () -> Unit,
    onOpenBatchOrganizer: (BatchOrganizerRequest) -> Unit = {},
    onOpenDateFixer: (DateFixerRequest) -> Unit = {},
    vaultNoteCount: Int = 0,
    onOpenVault: () -> Unit = {},
    onOpenDailyNote: () -> Unit = {}
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {

        if (recentDirectories.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("files_recent_folders_section"),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Recent",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Clear",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable(onClick = onClearRecentDirectories)
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                            .testTag("files_recent_folders_clear")
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    recentDirectories.forEach { dirPath ->
                        val folderLabel = dirPath.trimEnd('/').substringAfterLast('/').ifBlank { dirPath }
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable { onSelectRecentDirectory(dirPath) }
                        ) {
                            Row(
                                modifier = Modifier.padding(start = 12.dp, end = 6.dp, top = 7.dp, bottom = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Folder,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = folderLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier
                                        .widthIn(max = 140.dp)
                                        .basicMarquee(iterations = Int.MAX_VALUE)
                                )
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Remove $folderLabel from recent",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier
                                        .size(16.dp)
                                        .clip(CircleShape)
                                        .clickable { onRemoveRecentDirectory(dirPath) }
                                )
                            }
                        }
                    }
                }
            }
        }

        // Storage volumes, Recycle Bin, and SAF Storage Access grouped together at the top
        val mountedSafCount = remember(volumes) {
            volumes.count { SafStorageBridge.isSafPath(it.rootPath) }
        }
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "Storage",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = 2.dp)
            )
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                volumes.forEach { vol ->
                    Surface(
                        shape = RoundedCornerShape(16.dp),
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
                                            imageVector = Icons.Outlined.Storage,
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
                                        softWrap = false,
                                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                    )
                                    Text(
                                        text = "${formatBytes(vol.freeBytes)} free of ${formatBytes(vol.totalBytes)}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                    )
                                }
                                Icon(
                                    imageVector = Icons.Outlined.KeyboardArrowRight,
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

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    CollectionTile(
                        title = "Bin",
                        count = if (trashCount > 0) "$trashCount ${if (trashCount == 1) "item" else "items"}" else "Empty",
                        icon = Icons.Outlined.DeleteOutline,
                        iconTint = MaterialTheme.colorScheme.onSurface,
                        iconBg = MaterialTheme.colorScheme.surfaceContainerHigh,
                        onClick = onOpenTrash,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("files_tool_trash")
                    )
                    CollectionTile(
                        title = "SAF",
                        count = if (mountedSafCount > 0) "$mountedSafCount mounted" else "Storage access",
                        icon = Icons.Outlined.Shield,
                        iconTint = MaterialTheme.colorScheme.onSurface,
                        iconBg = MaterialTheme.colorScheme.surfaceContainerHigh,
                        onClick = onOpenStorageAccess,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("files_tool_saf")
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    CollectionTile(
                        title = "Notes",
                        count = if (vaultNoteCount > 0) "$vaultNoteCount ${if (vaultNoteCount == 1) "note" else "notes"}" else "Empty",
                        icon = androidx.compose.material.icons.Icons.Outlined.FolderCopy,
                        iconTint = MaterialTheme.colorScheme.onSurface,
                        iconBg = MaterialTheme.colorScheme.surfaceContainerHigh,
                        onClick = onOpenVault,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("files_tool_vault")
                    )
                    CollectionTile(
                        title = "Daily Note",
                        count = "Quick capture",
                        icon = androidx.compose.material.icons.Icons.Outlined.Edit,
                        iconTint = MaterialTheme.colorScheme.onSurface,
                        iconBg = MaterialTheme.colorScheme.surfaceContainerHigh,
                        onClick = onOpenDailyNote,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("files_tool_daily_note")
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    CollectionTile(
                        title = "Rclone",
                        count = "Cloud remotes",
                        icon = RcloneIcons.RcloneLogo,
                        iconTint = MaterialTheme.colorScheme.onSurface,
                        iconBg = MaterialTheme.colorScheme.surfaceContainerHigh,
                        onClick = onOpenRclone,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("files_tool_rclone")
                    )
                    CollectionTile(
                        title = "Telegram Drive",
                        count = "Unlimited cloud",
                        icon = TelegramDriveIcons.TelegramLogo,
                        iconTint = MaterialTheme.colorScheme.onSurface,
                        iconBg = MaterialTheme.colorScheme.surfaceContainerHigh,
                        onClick = onOpenTelegramDrive,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("files_tool_telegram_drive")
                    )
                }
            }
        }

        // User-pinned custom bookmarks right below Storage for instant access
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
                                count = if (bm.isDirectory) "Pinned folder" else "Pinned file",
                                icon = if (bm.isDirectory) Icons.Outlined.Star else Icons.Outlined.Description,
                                iconTint = MaterialTheme.colorScheme.onSurface,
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

        // Smart Categories as 2-column Tiles matching AlbumsScreen's CollectionTile design
        val categories = remember {
            listOf(
                Triple(FileCategory.RECENT, Icons.Outlined.History, "Last 7 days"),
                Triple(FileCategory.DOCUMENTS, Icons.Outlined.Description, "PDF & office"),
                Triple(FileCategory.IMAGES, Icons.Outlined.Image, "Photos & graphics"),
                Triple(FileCategory.VIDEOS, Icons.Outlined.Videocam, "Clips & movies"),
                Triple(FileCategory.AUDIO, Icons.Outlined.Audiotrack, "Music & voice"),
                Triple(FileCategory.ARCHIVES, Icons.Outlined.Archive, "ZIP & TAR"),
                Triple(FileCategory.APKS, Icons.Outlined.Apps, "Installers"),
                Triple(FileCategory.LARGE_FILES, Icons.Outlined.Storage, "Over 50 MB")
            )
        }
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "Categories",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = 2.dp)
            )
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
                            val countValue = categoryCounts[cat]
                            val countLabel = if (countValue != null) {
                                "$countValue ${if (countValue == 1) "item" else "items"}"
                            } else {
                                subtitle
                            }
                            CollectionTile(
                                title = cat.label,
                                count = countLabel,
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
        }

        // Power Tools grouped by purpose below Categories
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "Tools",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = 2.dp)
            )
            FilesQuickToolsRow(
                onOpenScanTool = onOpenScanTool,
                onOpenAppManager = onOpenAppManager,
                onOpenTree = onOpenTree,
                onOpenConvertTool = onOpenConvertTool,
                onOpenBatchOrganizer = onOpenBatchOrganizer,
                onOpenDateFixer = onOpenDateFixer
            )
        }
    }
}

@Composable
private fun FileItemOptionsMenu(
    entry: FileEntry,
    expanded: Boolean,
    onDismiss: () -> Unit,
    onAction: (SingleFileAction) -> Unit
) {
    val isExtractableArchive = remember(entry.name, entry.isDirectory) {
        if (entry.isDirectory) false else {
            val l = entry.name.lowercase(Locale.ROOT)
            l.endsWith(".zip") || l.endsWith(".tar") || l.endsWith(".gz") || l.endsWith(".tgz") || l.endsWith(".tar.gz")
        }
    }
    val isEncrypted = remember(entry.name, entry.isDirectory) {
        !entry.isDirectory && entry.name.lowercase(Locale.ROOT).endsWith(FileExplorerToolsEngine.ENCRYPTED_EXTENSION)
    }
    val isSaf = remember(entry.path) { SafStorageBridge.isSafPath(entry.path) }
    val isTranscribableAudio = remember(entry.path, entry.name, entry.extension, entry.category, entry.mimeType, entry.isDirectory) {
        AudioTranscriptionHelper.isTranscribableAudio(entry)
    }
    val isPdfFile = remember(entry.path, entry.name, entry.extension, entry.mimeType, entry.isDirectory) {
        PdfPageExtractHelper.isPdfEntry(entry)
    }

    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss
    ) {
        DropdownMenuItem(
            text = { Text("Open") },
            leadingIcon = { Icon(Icons.Default.FolderOpen, contentDescription = null) },
            onClick = { onDismiss(); onAction(SingleFileAction.OPEN) }
        )
        if (entry.isDirectory) {
            DropdownMenuItem(
                text = { Text("Open in new tab") },
                leadingIcon = { Icon(Icons.Default.Layers, contentDescription = null) },
                onClick = { onDismiss(); onAction(SingleFileAction.OPEN_IN_NEW_TAB) }
            )
            if (!isSaf) {
                DropdownMenuItem(
                    text = { Text("Analyze in Tree") },
                    leadingIcon = { Icon(Icons.Default.AutoAwesomeMosaic, contentDescription = null) },
                    onClick = { onDismiss(); onAction(SingleFileAction.ANALYZE_TREE) }
                )
            }
        } else {
            DropdownMenuItem(
                text = { Text("Document View") },
                leadingIcon = { Icon(Icons.Default.Description, contentDescription = null) },
                onClick = { onDismiss(); onAction(SingleFileAction.OPEN_IN_DOCUMENT_VIEWER) }
            )
            if (!isSaf && isTranscribableAudio) {
                DropdownMenuItem(
                    text = { Text("Transcribe audio") },
                    leadingIcon = { Icon(Icons.Default.ClosedCaption, contentDescription = null) },
                    onClick = { onDismiss(); onAction(SingleFileAction.TRANSCRIBE_AUDIO) }
                )
            }
            if (!isSaf && isPdfFile) {
                DropdownMenuItem(
                    text = { Text("Extract pages as images") },
                    leadingIcon = { Icon(Icons.Default.AutoAwesomeMosaic, contentDescription = null) },
                    onClick = { onDismiss(); onAction(SingleFileAction.EXTRACT_PDF_PAGES) }
                )
            }
            DropdownMenuItem(
                text = { Text("Open with…") },
                leadingIcon = { Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null) },
                onClick = { onDismiss(); onAction(SingleFileAction.OPEN_WITH) }
            )
            if (!isSaf) {
                DropdownMenuItem(
                    text = { Text("Convert format") },
                    leadingIcon = { Icon(Icons.Default.CompareArrows, contentDescription = null) },
                    onClick = { onDismiss(); onAction(SingleFileAction.CONVERT) }
                )
                DropdownMenuItem(
                    text = { Text("Inspect as Hex") },
                    leadingIcon = { Icon(Icons.Outlined.Tune, contentDescription = null) },
                    onClick = { onDismiss(); onAction(SingleFileAction.INSPECT_HEX) }
                )
            }
        }
        if (!isSaf) {
            DropdownMenuItem(
                text = { Text("Rename") },
                leadingIcon = { Icon(Icons.Outlined.Edit, contentDescription = null) },
                onClick = { onDismiss(); onAction(SingleFileAction.RENAME) }
            )
            DropdownMenuItem(
                text = { Text("Copy") },
                leadingIcon = { Icon(Icons.Default.ContentCopy, contentDescription = null) },
                onClick = { onDismiss(); onAction(SingleFileAction.COPY) }
            )
            DropdownMenuItem(
                text = { Text("Move") },
                leadingIcon = { Icon(Icons.Default.DriveFileMove, contentDescription = null) },
                onClick = { onDismiss(); onAction(SingleFileAction.MOVE) }
            )
            DropdownMenuItem(
                text = { Text("Compress to ZIP") },
                leadingIcon = { Icon(Icons.Outlined.Archive, contentDescription = null) },
                onClick = { onDismiss(); onAction(SingleFileAction.COMPRESS) }
            )
            if (isExtractableArchive) {
                DropdownMenuItem(
                    text = { Text("Extract here") },
                    leadingIcon = { Icon(Icons.Outlined.Unarchive, contentDescription = null) },
                    onClick = { onDismiss(); onAction(SingleFileAction.EXTRACT) }
                )
            }
            if (!entry.isDirectory) {
                DropdownMenuItem(
                    text = { Text(if (isEncrypted) "Decrypt (.emreenc)" else "Encrypt (AES-256)") },
                    leadingIcon = {
                        Icon(
                            if (isEncrypted) Icons.Outlined.LockOpen else Icons.Outlined.Lock,
                            contentDescription = null
                        )
                    },
                    onClick = { onDismiss(); onAction(SingleFileAction.ENCRYPT_DECRYPT) }
                )
                DropdownMenuItem(
                    text = { Text("Share") },
                    leadingIcon = { Icon(Icons.Outlined.Share, contentDescription = null) },
                    onClick = { onDismiss(); onAction(SingleFileAction.SHARE) }
                )
            } else {
                val contextForMenu = LocalContext.current
                val isKnowledgeIndexed = remember(entry.path, expanded) {
                    com.amresalehin.emre.notes.KnowledgeVaultManager.isFolderIndexed(
                        contextForMenu,
                        entry.path
                    )
                }
                DropdownMenuItem(
                    text = { Text(if (isKnowledgeIndexed) "Remove from Search Index" else "Add to Search Index") },
                    leadingIcon = { Icon(Icons.Outlined.FolderCopy, contentDescription = null) },
                    onClick = { onDismiss(); onAction(SingleFileAction.TOGGLE_KNOWLEDGE_INDEX) }
                )
            }
            DropdownMenuItem(
                text = { Text(if (entry.isDirectory) "Pin / Unpin folder" else "Pin / Unpin file") },
                leadingIcon = { Icon(Icons.Default.BookmarkAdd, contentDescription = null) },
                onClick = { onDismiss(); onAction(SingleFileAction.BOOKMARK) }
            )
            DropdownMenuItem(
                text = { Text(if (entry.isDirectory) "Folder Tags & Note" else "Tags & Note") },
                leadingIcon = { Icon(Icons.Outlined.Edit, contentDescription = null) },
                onClick = { onDismiss(); onAction(SingleFileAction.TAGS_AND_NOTE) }
            )
            DropdownMenuItem(
                text = { Text("Properties & Hashes") },
                leadingIcon = { Icon(Icons.Outlined.Info, contentDescription = null) },
                onClick = { onDismiss(); onAction(SingleFileAction.PROPERTIES) }
            )
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        DropdownMenuItem(
            text = { Text("Delete", color = MaterialTheme.colorScheme.error) },
            leadingIcon = { Icon(Icons.Outlined.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            onClick = { onDismiss(); onAction(SingleFileAction.DELETE) }
        )
    }
}

private val fileRowDateFormatter = ThreadLocal.withInitial {
    SimpleDateFormat("d MMM yyyy", Locale.ENGLISH)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileListRow(
    entry: FileEntry,
    selected: Boolean,
    selectionMode: Boolean,
    showParentPath: Boolean,
    compact: Boolean = false,
    folderSizeBytes: Long? = null,
    contentSnippet: String? = null,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onIconTap: () -> Unit,
    onAction: (SingleFileAction) -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val dateFormatter = fileRowDateFormatter.get()!!

    val compactMetric = remember(entry, folderSizeBytes) {
        if (entry.isDirectory) {
            when {
                folderSizeBytes != null && folderSizeBytes > 0L -> formatBytes(folderSizeBytes)
                entry.childCount >= 0 -> "${entry.childCount}"
                else -> ""
            }
        } else if (entry.sizeBytes == 0L) {
            "0 B"
        } else {
            formatBytes(entry.sizeBytes)
        }
    }

    val subtitle = remember(entry, showParentPath, folderSizeBytes) {
        val primary = if (entry.isDirectory) {
            val countStr = if (entry.childCount >= 0) {
                "${entry.childCount} ${if (entry.childCount == 1) "item" else "items"}"
            } else {
                "Folder"
            }
            if (folderSizeBytes != null && folderSizeBytes > 0L) {
                "$countStr · ${formatBytes(folderSizeBytes)}"
            } else {
                countStr
            }
        } else {
            val sizeStr = if (entry.sizeBytes == 0L) "0 B" else formatBytes(entry.sizeBytes)
            val dateStr = if (entry.lastModifiedMillis > 0L) dateFormatter.format(Date(entry.lastModifiedMillis)) else ""
            listOf(sizeStr, dateStr).filter { it.isNotBlank() }.joinToString(" · ")
        }
        if (showParentPath && !SafStorageBridge.isSafPath(entry.path)) {
            val parent = File(entry.path).parent?.substringAfterLast('/') ?: ""
            if (parent.isNotBlank()) "$primary · $parent" else primary
        } else {
            primary
        }
    }

    val cornerRadius = if (compact) 10.dp else 16.dp
    Surface(
        shape = RoundedCornerShape(cornerRadius),
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        border = if (selected) BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary) else null,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(cornerRadius))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = if (compact) 10.dp else 12.dp,
                    vertical = if (compact) 5.dp else 10.dp
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 12.dp)
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(if (compact) 8.dp else 12.dp))
                    .clickable(onClick = onIconTap)
            ) {
                FileLeadingThumbnail(
                    entry = entry,
                    size = if (compact) 28.dp else 52.dp,
                    cornerRadius = if (compact) 8.dp else 12.dp,
                    decodeSizePx = if (compact) 96 else 200
                )
            }

            if (compact) {
                Text(
                    text = entry.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (entry.isDirectory) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (entry.isHidden) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f) else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.weight(1f).basicMarquee(iterations = Int.MAX_VALUE)
                )
                if (compactMetric.isNotBlank()) {
                    Text(
                        text = compactMetric,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                }
            } else {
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
                            softWrap = false,
                            modifier = Modifier.weight(1f, fill = false).basicMarquee(iterations = Int.MAX_VALUE)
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
                        softWrap = false,
                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                    )
                    if (!contentSnippet.isNullOrBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = contentSnippet,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.9f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            if (selectionMode) {
                Icon(
                    imageVector = if (selected) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank,
                    contentDescription = if (selected) "Selected" else "Not selected",
                    tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(if (compact) 20.dp else 24.dp)
                )
            } else {
                Box {
                    IconButton(
                        onClick = { menuExpanded = true },
                        modifier = Modifier.size(if (compact) 28.dp else 36.dp)
                    ) {
                        Icon(
                            Icons.Outlined.MoreVert,
                            contentDescription = "File options",
                            modifier = Modifier.size(if (compact) 18.dp else 20.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (menuExpanded) {
                        FileItemOptionsMenu(
                            entry = entry,
                            expanded = true,
                            onDismiss = { menuExpanded = false },
                            onAction = onAction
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
    gridColumns: Int,
    selected: Boolean,
    selectionMode: Boolean,
    folderSizeBytes: Long? = null,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onAction: (SingleFileAction) -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val cardCorner = when {
        gridColumns >= 5 -> 10.dp
        gridColumns == 4 -> 12.dp
        else -> 16.dp
    }
    val textPaddingHorizontal = when {
        gridColumns >= 5 -> 5.dp
        gridColumns == 4 -> 6.dp
        gridColumns == 3 -> 8.dp
        else -> 10.dp
    }
    val textPaddingVertical = when {
        gridColumns >= 5 -> 5.dp
        gridColumns == 4 -> 6.dp
        else -> 8.dp
    }
    val showOverflowButton = gridColumns <= 4
    val showSecondaryLine = gridColumns <= 4
    val isMedia = entry.isImage || entry.isVideo

    val subtitleText = remember(entry, folderSizeBytes) {
        if (entry.isDirectory) {
            val countStr = if (entry.childCount >= 0) "${entry.childCount} items" else "Folder"
            if (folderSizeBytes != null && folderSizeBytes > 0L) {
                "$countStr · ${formatBytes(folderSizeBytes)}"
            } else {
                countStr
            }
        } else if (entry.sizeBytes == 0L) {
            "0 B"
        } else {
            formatBytes(entry.sizeBytes)
        }
    }

    Surface(
        shape = RoundedCornerShape(cardCorner),
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        border = if (selected) BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary) else null,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(cardCorner))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f),
                contentAlignment = Alignment.Center
            ) {
                FileGridThumbnail(
                    entry = entry,
                    gridColumns = gridColumns
                )
                if (selectionMode) {
                    Surface(
                        shape = CircleShape,
                        color = if (isMedia) Color.Black.copy(alpha = 0.45f) else Color.Transparent,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(if (gridColumns >= 4) 4.dp else 6.dp)
                    ) {
                        Icon(
                            imageVector = if (selected) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank,
                            contentDescription = if (selected) "Selected" else "Not selected",
                            tint = when {
                                selected -> MaterialTheme.colorScheme.primary
                                isMedia -> Color.White
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier
                                .padding(2.dp)
                                .size(if (gridColumns >= 5) 16.dp else 20.dp)
                        )
                    }
                } else if (showOverflowButton) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(if (gridColumns == 4) 4.dp else 6.dp)
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = if (isMedia) Color.Black.copy(alpha = 0.42f) else MaterialTheme.colorScheme.surface.copy(alpha = 0.72f)
                        ) {
                            IconButton(
                                onClick = { menuExpanded = true },
                                modifier = Modifier.size(if (gridColumns == 4) 24.dp else 28.dp)
                            ) {
                                Icon(
                                    Icons.Outlined.MoreVert,
                                    contentDescription = "File options",
                                    modifier = Modifier.size(if (gridColumns == 4) 15.dp else 18.dp),
                                    tint = if (isMedia) Color.White else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        if (menuExpanded) {
                            FileItemOptionsMenu(
                                entry = entry,
                                expanded = true,
                                onDismiss = { menuExpanded = false },
                                onAction = onAction
                            )
                        }
                    }
                }
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = textPaddingHorizontal, vertical = textPaddingVertical),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = entry.name,
                    style = when {
                        gridColumns <= 2 -> MaterialTheme.typography.bodyMedium
                        gridColumns == 3 -> MaterialTheme.typography.bodySmall
                        else -> MaterialTheme.typography.labelSmall
                    },
                    fontWeight = if (entry.isDirectory) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (entry.isHidden) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f) else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier
                        .fillMaxWidth()
                        .basicMarquee(iterations = Int.MAX_VALUE)
                )
                if (showSecondaryLine) {
                    Text(
                        text = subtitleText,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                    )
                }
            }
        }
    }
}

private fun buildFileMediaThumbRequest(
    context: Context,
    entry: FileEntry,
    decodeSizePx: Int
): ImageRequest {
    val key = "file_thumb:${entry.path}:${entry.lastModifiedMillis}:$decodeSizePx"
    val mayHaveAlpha = entry.extension.equals("png", ignoreCase = true) ||
        entry.extension.equals("webp", ignoreCase = true) ||
        entry.extension.equals("gif", ignoreCase = true)
    return ImageRequest.Builder(context)
        .data(File(entry.path))
        .size(decodeSizePx)
        .precision(Precision.INEXACT)
        .memoryCacheKey(key)
        .diskCacheKey(key)
        .bitmapConfig(if (mayHaveAlpha) Bitmap.Config.ARGB_8888 else Bitmap.Config.RGB_565)
        .allowHardware(true)
        .crossfade(false)
        .build()
}

private fun buildFileRichPreviewRequest(
    context: Context,
    entry: FileEntry,
    decodeSizePx: Int,
    isDarkTheme: Boolean
): ImageRequest {
    val isApk = entry.extension.equals("apk", ignoreCase = true)
    val key = "file_preview:${entry.path}:${entry.lastModifiedMillis}:${entry.sizeBytes}:$decodeSizePx:$isDarkTheme"
    return ImageRequest.Builder(context)
        .data(
            FilePreviewRequest(
                path = entry.path,
                extension = entry.extension,
                lastModifiedMillis = entry.lastModifiedMillis,
                sizeBytes = entry.sizeBytes,
                isDarkTheme = isDarkTheme
            )
        )
        .size(decodeSizePx)
        .precision(Precision.INEXACT)
        .memoryCacheKey(key)
        .diskCacheKey(key)
        .bitmapConfig(if (isApk) Bitmap.Config.ARGB_8888 else Bitmap.Config.RGB_565)
        .allowHardware(true)
        .crossfade(false)
        .build()
}

@Composable
private fun FileGridThumbnail(
    entry: FileEntry,
    gridColumns: Int
) {
    val context = LocalContext.current
    val decodeSizePx = when {
        gridColumns <= 1 -> 900
        gridColumns == 2 -> 512
        gridColumns == 3 -> 360
        else -> 240
    }
    if (entry.isImage || entry.isVideo) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
            contentAlignment = Alignment.Center
        ) {
            val imageRequest = remember(context, entry.path, entry.lastModifiedMillis, decodeSizePx) {
                buildFileMediaThumbRequest(context, entry, decodeSizePx)
            }
            AsyncImage(
                model = imageRequest,
                contentDescription = entry.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            if (entry.isVideo) {
                val badgeSize = when {
                    gridColumns <= 2 -> 40.dp
                    gridColumns == 3 -> 32.dp
                    else -> 24.dp
                }
                val iconSize = when {
                    gridColumns <= 2 -> 24.dp
                    gridColumns == 3 -> 18.dp
                    else -> 14.dp
                }
                Surface(
                    shape = CircleShape,
                    color = Color.Black.copy(alpha = 0.58f),
                    modifier = Modifier.size(badgeSize)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Outlined.PlayArrow,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(iconSize)
                        )
                    }
                }
            }
        }
    } else {
        val (icon, tint, containerColor) = resolveFileVisualStyle(entry)
        val isDarkTheme = MaterialTheme.colorScheme.surface.luminance() < 0.5f
        val supportsRichPreview = !entry.isDirectory &&
            FileExplorerThumbnailFetcher.isSupportedExtension(entry.extension)
        val isApk = entry.extension.equals("apk", ignoreCase = true)
        var hasLoadedPreview by remember(entry.path, entry.lastModifiedMillis, entry.sizeBytes) {
            mutableStateOf(false)
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(containerColor),
            contentAlignment = Alignment.Center
        ) {
            if (!hasLoadedPreview) {
                val badge = remember(entry.name, entry.extension, entry.mimeType, entry.isDirectory) {
                    resolveFileExtensionBadge(entry.name, entry.extension, entry.mimeType, entry.isDirectory)
                }
                val iconDp = when {
                    gridColumns <= 2 -> 38.dp
                    gridColumns == 3 -> 30.dp
                    else -> 24.dp
                }
                FileTypeIconBadge(
                    icon = icon,
                    badge = badge,
                    tint = tint,
                    iconSize = iconDp
                )
            }
            if (supportsRichPreview) {
                val previewRequest = remember(
                    context,
                    entry.path,
                    entry.extension,
                    entry.lastModifiedMillis,
                    entry.sizeBytes,
                    decodeSizePx,
                    isDarkTheme
                ) {
                    buildFileRichPreviewRequest(context, entry, decodeSizePx, isDarkTheme)
                }
                AsyncImage(
                    model = previewRequest,
                    contentDescription = entry.name,
                    contentScale = if (isApk) ContentScale.Fit else ContentScale.Crop,
                    onSuccess = { hasLoadedPreview = true },
                    onError = { hasLoadedPreview = false },
                    modifier = Modifier
                        .fillMaxSize()
                        .then(
                            if (isApk) Modifier.padding(if (gridColumns >= 4) 10.dp else 18.dp)
                            else Modifier
                        )
                )
            }
            if (!entry.isDirectory && entry.extension.isNotBlank() && gridColumns <= 4) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(if (gridColumns == 4) 5.dp else 8.dp)
                ) {
                    FileExtensionBadge(extension = entry.extension, tint = tint)
                }
            }
        }
    }
}

@Composable
private fun FileLeadingThumbnail(
    entry: FileEntry,
    size: Dp,
    cornerRadius: Dp = 12.dp,
    decodeSizePx: Int = 160
) {
    val context = LocalContext.current
    if (entry.isImage || entry.isVideo) {
        Box(
            modifier = Modifier
                .size(size)
                .clip(RoundedCornerShape(cornerRadius))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
            contentAlignment = Alignment.Center
        ) {
            val imageRequest = remember(context, entry.path, entry.lastModifiedMillis, decodeSizePx) {
                buildFileMediaThumbRequest(context, entry, decodeSizePx)
            }
            AsyncImage(
                model = imageRequest,
                contentDescription = entry.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            if (entry.isVideo) {
                val badgeSize = (size * 0.44f).coerceIn(14.dp, 24.dp)
                Surface(
                    shape = CircleShape,
                    color = Color.Black.copy(alpha = 0.55f),
                    modifier = Modifier.size(badgeSize)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Outlined.PlayArrow,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(badgeSize * 0.64f)
                        )
                    }
                }
            }
        }
    } else {
        val (icon, tint, containerColor) = resolveFileVisualStyle(entry)
        val isDarkTheme = MaterialTheme.colorScheme.surface.luminance() < 0.5f
        val supportsRichPreview = !entry.isDirectory &&
            FileExplorerThumbnailFetcher.isSupportedExtension(entry.extension)
        val isApk = entry.extension.equals("apk", ignoreCase = true)
        var hasLoadedPreview by remember(entry.path, entry.lastModifiedMillis, entry.sizeBytes) {
            mutableStateOf(false)
        }
        Surface(
            shape = RoundedCornerShape(cornerRadius),
            color = containerColor,
            modifier = Modifier.size(size)
        ) {
            Box(contentAlignment = Alignment.Center) {
                if (!hasLoadedPreview) {
                    val badge = remember(entry.name, entry.extension, entry.mimeType, entry.isDirectory) {
                        resolveFileExtensionBadge(entry.name, entry.extension, entry.mimeType, entry.isDirectory)
                    }
                    FileTypeIconBadge(
                        icon = icon,
                        badge = badge,
                        tint = tint,
                        iconSize = size * 0.52f
                    )
                }
                if (supportsRichPreview) {
                    val previewRequest = remember(
                        context,
                        entry.path,
                        entry.extension,
                        entry.lastModifiedMillis,
                        entry.sizeBytes,
                        decodeSizePx,
                        isDarkTheme
                    ) {
                        buildFileRichPreviewRequest(context, entry, decodeSizePx, isDarkTheme)
                    }
                    AsyncImage(
                        model = previewRequest,
                        contentDescription = entry.name,
                        contentScale = if (isApk) ContentScale.Fit else ContentScale.Crop,
                        onSuccess = { hasLoadedPreview = true },
                        onError = { hasLoadedPreview = false },
                        modifier = Modifier
                            .fillMaxSize()
                            .then(if (isApk) Modifier.padding(6.dp) else Modifier)
                    )
                }
            }
        }
    }
}

internal fun resolveFileExtensionBadge(
    name: String,
    extension: String = "",
    mimeType: String = "",
    isDir: Boolean = false
): String? {
    if (isDir) return null
    val mime = mimeType.lowercase(Locale.ROOT)
    val rawExt = extension
        .ifBlank { if (name.contains('.')) name.substringAfterLast('.', "") else "" }
        .trim()
        .lowercase(Locale.ROOT)
    if (rawExt.isEmpty()) {
        return when {
            mime.contains("google-apps.document") -> "GDOC"
            mime.contains("google-apps.spreadsheet") -> "GSHT"
            mime.contains("google-apps.presentation") -> "GSLD"
            mime.contains("google-apps.form") -> "FORM"
            mime.contains("google-apps.drawing") -> "DRAW"
            mime.contains("google-apps.map") -> "MAP"
            mime == "application/pdf" -> "PDF"
            else -> null
        }
    }
    return when (rawExt) {
        "markdown" -> "MD"
        "jpeg" -> "JPG"
        "tiff" -> "TIF"
        "sqlite3", "sqlite" -> "DB"
        "properties" -> "PROP"
        "appimage" -> "APP"
        "torrent" -> "TRNT"
        "numbers" -> "NUM"
        "pages" -> "PAGE"
        else -> rawExt.take(4).uppercase(Locale.ROOT)
    }
}

@Composable
internal fun FileTypeIconBadge(
    icon: ImageVector,
    badge: String?,
    tint: Color,
    iconSize: androidx.compose.ui.unit.Dp,
    modifier: Modifier = Modifier
) {
    if (badge.isNullOrBlank()) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = modifier.size(iconSize)
        )
    } else {
        Column(
            modifier = modifier,
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size((iconSize * 0.78f).coerceAtLeast(12.dp))
            )
            Text(
                text = badge,
                color = tint,
                fontSize = (iconSize.value * 0.34f).coerceIn(6.5f, 11f).sp,
                lineHeight = (iconSize.value * 0.36f).coerceIn(7f, 12f).sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                letterSpacing = 0.sp
            )
        }
    }
}

internal fun resolveFileTypeIcon(
    name: String,
    extension: String = "",
    mimeType: String = "",
    isDir: Boolean = false,
    isImage: Boolean = false,
    isVideo: Boolean = false,
    isAudio: Boolean = false,
    isTextEditable: Boolean = false
): ImageVector {
    if (isDir) return Icons.Outlined.Folder
    val ext = extension
        .ifBlank { name.substringAfterLast('.', "") }
        .lowercase(Locale.ROOT)
    val mime = mimeType.lowercase(Locale.ROOT)
    return when {
        // Specific visual types before generic image/video checks
        ext == "gif" || mime == "image/gif" -> Icons.Default.Gif
        ext in setOf("svg", "svgz", "ai", "eps") || mime == "image/svg+xml" -> Icons.Default.Palette
        isVideo || mime.startsWith("video/") -> Icons.Default.Videocam
        isImage || mime.startsWith("image/") || mime.contains("google-apps.drawing") -> Icons.Default.Image
        isAudio || mime.startsWith("audio/") || mime.contains("google-apps.audio") -> Icons.Default.Audiotrack

        // Documents & office
        ext == "pdf" || mime == "application/pdf" -> Icons.Default.PictureAsPdf
        ext in setOf("xls", "xlsx", "xlsm", "ods", "csv", "tsv", "numbers") ||
            mime.contains("spreadsheet") || mime.contains("excel") || mime == "text/csv" ->
            Icons.Default.TableChart
        ext in setOf("ppt", "pptx", "pptm", "odp", "key") ||
            mime.contains("presentation") || mime.contains("powerpoint") ->
            Icons.Default.Slideshow
        ext in setOf("epub", "mobi", "azw", "azw3", "fb2", "djvu", "cbz", "cbr") ||
            mime == "application/epub+zip" ->
            Icons.Default.MenuBook
        ext in setOf("doc", "docx", "docm", "odt", "rtf", "pages", "md", "markdown") ||
            mime.contains("wordprocessing") || mime.contains("msword") ||
            mime.contains("google-apps.document") ->
            Icons.Default.Description

        // Subtitles & captions
        ext in setOf("srt", "vtt", "ass", "ssa", "sub", "lrc", "sbv") -> Icons.Default.ClosedCaption

        // Web pages
        ext in setOf("html", "htm", "xhtml", "mht", "mhtml") || mime == "text/html" -> Icons.Default.Language

        // Calendars
        ext in setOf("ics", "vcs", "ical") || mime == "text/calendar" -> Icons.Default.CalendarToday

        // Fonts
        ext in setOf("ttf", "otf", "woff", "woff2", "eot") || mime.startsWith("font/") -> Icons.Default.FontDownload

        // 3D models
        ext in setOf("obj", "stl", "glb", "gltf", "fbx", "blend", "3ds", "dae", "ply") -> Icons.Default.ViewInAr

        // Databases & disk images
        ext in setOf("db", "sqlite", "sqlite3", "mdb", "accdb", "parquet", "feather", "arrow", "iso", "img", "vhd", "vhdx", "qcow2", "dmg") ->
            Icons.Default.Storage

        // Keys, certificates & encrypted containers
        ext in setOf("pem", "crt", "cer", "key", "jks", "keystore", "p12", "pfx", "pub", "gpg", "pgp", "asc", "kdbx", "age") ->
            Icons.Default.Key

        // Config & settings
        ext in setOf("ini", "cfg", "conf", "env", "properties", "toml", "yaml", "yml", "gradle") -> Icons.Outlined.Tune

        // Source code & structured data
        ext in setOf(
            "kt", "kts", "java", "py", "js", "jsx", "mjs", "cjs", "ts", "tsx", "c", "cpp", "cc", "h", "hpp",
            "cs", "go", "rs", "swift", "dart", "rb", "php", "json", "jsonl", "xml", "css", "scss", "sass",
            "less", "sh", "bash", "zsh", "ps1", "bat", "cmd", "sql", "tex", "r", "lua", "pl", "makefile"
        ) -> Icons.Default.Code

        // Packages & executables
        ext in setOf("apk", "apks", "xapk", "aab", "exe", "msi", "deb", "rpm", "appimage") ||
            mime == "application/vnd.android.package-archive" ->
            Icons.Default.Apps

        // Archives
        ext in setOf("zip", "rar", "7z", "tar", "gz", "bz2", "xz", "zst", "tgz", "lz4") -> Icons.Outlined.Archive

        // Plain text
        isTextEditable || ext in setOf("txt", "log", "me", "nfo", "readme") || mime.startsWith("text/") ->
            Icons.Default.Notes

        else -> Icons.Default.InsertDriveFile
    }
}

@Composable
private fun resolveFileVisualStyle(entry: FileEntry): Triple<ImageVector, Color, Color> {
    val iconTint = if (entry.isDirectory) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    val containerColor = if (entry.isDirectory) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val icon = resolveFileTypeIcon(
        name = entry.name,
        extension = entry.extension,
        mimeType = entry.mimeType,
        isDir = entry.isDirectory,
        isImage = entry.category == FileCategory.IMAGES,
        isVideo = entry.category == FileCategory.VIDEOS,
        isAudio = entry.category == FileCategory.AUDIO,
        isTextEditable = entry.isTextEditable
    )
    return Triple(icon, iconTint, containerColor)
}

internal fun fastScrollInitialLabel(name: String): String {
    val trimmed = name.trim()
    if (trimmed.isEmpty()) return ""
    val codePoint = Character.codePointAt(trimmed, 0)
    val firstGlyph = String(Character.toChars(codePoint))
    return if (Character.isLetter(codePoint)) firstGlyph.uppercase(Locale.getDefault()) else firstGlyph
}

private fun buildFileExplorerGroupSections(
    groupedEntries: List<FileEntryGroup>
): List<FastScrollSection> {
    if (groupedEntries.isEmpty() || groupedEntries.none { it.title != null }) return emptyList()
    val sections = ArrayList<FastScrollSection>(groupedEntries.size)
    var itemIndex = 0
    for (group in groupedEntries) {
        val title = group.title
        if (title != null) {
            sections += FastScrollSection(itemIndex = itemIndex, label = title)
            itemIndex += 1
        }
        itemIndex += group.entries.size
    }
    return sections
}

private fun buildFileExplorerSortPreviewSections(
    groupedEntries: List<FileEntryGroup>,
    sortOrder: FileSortOrder
): List<FastScrollSection> {
    if (groupedEntries.isEmpty()) return emptyList()
    val dateFormat = if (sortOrder.field == FileSortField.DATE_MODIFIED) {
        SimpleDateFormat("d MMM yyyy", Locale.getDefault())
    } else {
        null
    }
    val sections = ArrayList<FastScrollSection>()
    var itemIndex = 0
    var lastLabel: String? = null
    for (group in groupedEntries) {
        if (group.title != null) {
            itemIndex += 1
        }
        for (entry in group.entries) {
            val label = when (sortOrder.field) {
                FileSortField.DATE_MODIFIED -> {
                    if (entry.lastModifiedMillis > 0L) {
                        dateFormat!!.format(Date(entry.lastModifiedMillis))
                    } else {
                        ""
                    }
                }
                FileSortField.SIZE -> if (entry.isDirectory) "Folders" else formatBytes(entry.sizeBytes)
                FileSortField.TYPE -> if (entry.isDirectory) {
                    "Folders"
                } else {
                    entry.extension.uppercase(Locale.ROOT).ifBlank { entry.category.label }
                }
                FileSortField.NAME -> fastScrollInitialLabel(entry.name)
            }
            if (label.isNotEmpty() && label != lastLabel) {
                sections += FastScrollSection(itemIndex = itemIndex, label = label)
                lastLabel = label
            }
            itemIndex += 1
        }
    }
    return sections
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


@Composable
private fun TelegramCloudSearchCard(
    matches: List<com.amresalehin.emre.files.telegram.TelegramDriveItem>,
    onOpenTelegramDrive: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = com.amresalehin.emre.files.telegram.TelegramDriveIcons.TelegramLogo,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "Telegram Drive (${matches.size})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                Text(
                    text = "Open Drive",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable(onClick = onOpenTelegramDrive)
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
            matches.take(5).forEach { item ->
                val subtitle = when (item) {
                    is com.amresalehin.emre.files.telegram.TelegramDriveItem.File ->
                        com.amresalehin.emre.files.telegram.TelegramDriveFileUtils.formatSize(item.size)
                    is com.amresalehin.emre.files.telegram.TelegramDriveItem.Folder ->
                        if (item.isVirtual) "Virtual Folder" else "Cloud Folder"
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(onClick = onOpenTelegramDrive)
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = if (item is com.amresalehin.emre.files.telegram.TelegramDriveItem.Folder) {
                            Icons.Outlined.Folder
                        } else {
                            Icons.Outlined.Description
                        },
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = item.name,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        modifier = Modifier
                            .weight(1f)
                            .basicMarquee(iterations = Int.MAX_VALUE)
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}
