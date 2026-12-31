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

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Send
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Audiotrack
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DriveFileMove
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderCopy
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.amresalehin.emre.core.catalog.MediaItem
import com.amresalehin.emre.core.ui.EmreTextField
import com.amresalehin.emre.files.explorer.ClipboardOperation
import com.amresalehin.emre.files.explorer.FileClipboard
import com.amresalehin.emre.files.explorer.FileEntry
import com.amresalehin.emre.files.explorer.FileExplorerEngine
import com.amresalehin.emre.files.explorer.FileExplorerHardening
import com.amresalehin.emre.files.explorer.FileOpenStrategy
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import com.amresalehin.emre.files.explorer.FileGroupBy
import com.amresalehin.emre.files.explorer.FileSortAndViewSheet
import com.amresalehin.emre.files.explorer.FileSortField
import com.amresalehin.emre.files.explorer.FileSortOrder
import com.amresalehin.emre.files.explorer.FileViewMode
import com.amresalehin.emre.gallery.home.FastScrollSection
import com.amresalehin.emre.gallery.home.HomeFastGridScrollbar
import com.amresalehin.emre.gallery.home.HomeFastScrollbar
import com.amresalehin.emre.files.explorer.FileToolScrollableChoicePillRow
import com.amresalehin.emre.files.explorer.FileViewerMode
import com.amresalehin.emre.gallery.home.rememberGalleryFlingBehavior
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.Date
import java.text.SimpleDateFormat
import java.io.FileOutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import androidx.compose.material.icons.outlined.DeleteOutline
import com.amresalehin.emre.gallery.albums.CatalogueSelectionAction
import com.amresalehin.emre.gallery.albums.CollectionSelectionActionBar
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.items as staggeredItems
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import com.amresalehin.emre.gallery.home.GroupSelectAllCheckbox
import com.amresalehin.emre.gallery.albums.CollectionBackToTopButton
import androidx.compose.runtime.derivedStateOf
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import com.amresalehin.emre.core.catalog.RandomSortOrder
import com.amresalehin.emre.gallery.home.HomeViewOptionsBottomSheet

internal enum class TelegramDriveTab(val label: String) {
    DRIVE("Drive"),
    MEDIA("Gallery"),
    STARRED("Starred"),
    STORAGE("Storage"),
    SETTINGS("Settings")
}

private enum class TelegramNavKind {
    HOME,
    CHAT_LIST,
    CATEGORY,
    FOLDER
}

private data class FolderNavNode(
    val chatId: Long?,
    val virtualParentId: String = "0",
    val title: String,
    val nodeKind: TelegramNavKind = TelegramNavKind.FOLDER,
    val chatKind: TelegramChatKind? = null,
    val categoryFilter: TelegramFileFilter? = null
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TelegramDriveScreen(
    isVisible: Boolean = true,
    explorerTabCount: Int? = null,
    onOpenExplorerTabs: (() -> Unit)? = null,
    localClipboard: FileClipboard? = null,
    onClearLocalClipboard: (() -> Unit)? = null,
    onOpenMediaInViewer: (MediaItem, List<MediaItem>) -> Unit,
    onOpenFileInViewer: (FileEntry, FileViewerMode) -> Unit,
    onMessage: (String) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val activeAccountId by remember(context) { TelegramDriveGraph.activeAccountIdFlow(context) }.collectAsState()
    val accounts by remember(context) { TelegramDriveGraph.accountsFlow(context) }.collectAsState()
    val graphEpoch by remember(context) { TelegramDriveGraph.graphEpochFlow(context) }.collectAsState()
    key(activeAccountId, graphEpoch) {
        TelegramDriveAccountScreen(
            activeAccountId = activeAccountId,
            accounts = accounts,
            isVisible = isVisible,
            explorerTabCount = explorerTabCount,
            onOpenExplorerTabs = onOpenExplorerTabs,
            localClipboard = localClipboard,
            onClearLocalClipboard = onClearLocalClipboard,
            onOpenMediaInViewer = onOpenMediaInViewer,
            onOpenFileInViewer = onOpenFileInViewer,
            onMessage = onMessage,
            onBack = onBack
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TelegramDriveAccountScreen(
    activeAccountId: String,
    accounts: List<TelegramAccountProfile>,
    isVisible: Boolean = true,
    explorerTabCount: Int? = null,
    onOpenExplorerTabs: (() -> Unit)? = null,
    localClipboard: FileClipboard? = null,
    onClearLocalClipboard: (() -> Unit)? = null,
    onOpenMediaInViewer: (MediaItem, List<MediaItem>) -> Unit,
    onOpenFileInViewer: (FileEntry, FileViewerMode) -> Unit,
    onMessage: (String) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val graph = remember(context, activeAccountId) { TelegramDriveGraph.getForAccount(context, activeAccountId) }
    var showAccountSwitcherSheet by remember { mutableStateOf(false) }
    val repository = graph.driveRepository
    val transferRepo = graph.transferRepository

    val authStep by repository.authStep.collectAsState()
    val authDetails by repository.authDetails.collectAsState()
    val authError by repository.authError.collectAsState()
    val isSyncing by repository.isSyncing.collectAsState()
    val syncingChatIds by repository.syncingChatIds.collectAsState()
    val transfersMap by transferRepo.transfers.collectAsState()
    val savedChatId by repository.savedMessagesChatIdFlow.collectAsState()
    val sessionPassword by repository.sessionVault.sessionPassword.collectAsState()
    val isVaultUnlocked = sessionPassword != null
    val cloudClipboard by TelegramCloudClipboard.payload.collectAsState()
    val folderStatsState = remember { mutableStateOf(repository.getFolderStatsSnapshot()) }
    LaunchedEffect(Unit) {
        repository.observeFolderStats().collect { folderStatsState.value = it }
    }
    val folderStatsMap = folderStatsState.value
    val telegramChats by repository.telegramChats.collectAsState()

    LaunchedEffect(authStep) {
        if (authStep == TelegramAuthStep.READY && telegramChats.isEmpty()) {
            repository.refreshTelegramChats()
        }
    }

    var activeTab by remember { mutableStateOf(TelegramDriveTab.DRIVE) }
    var searchExpanded by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var searchExtFilter by remember { mutableStateOf("") }
    var searchSizeFilter by remember { mutableStateOf("Any") }
    var scopeSearchToFolder by remember { mutableStateOf(false) }
    val recentFiles by remember(repository) { repository.observeRecentOpenedFiles(12) }.collectAsState(initial = emptyList())
    val activeUploadMode by repository.uploadMode.collectAsState()
    val defaultEncryptOnUpload by repository.defaultEncryptOnUpload.collectAsState()
    val rcloneMirrorRemote by repository.rcloneMirrorRemote.collectAsState()
    val rcloneMirrorPath by repository.rcloneMirrorPath.collectAsState()
    val hasStructuredSearchFilter = searchExtFilter.isNotBlank() || searchSizeFilter != "Any"
    val navStack = remember {
        mutableStateListOf(
            FolderNavNode(
                chatId = null,
                virtualParentId = "0",
                title = "Telegram Drive",
                nodeKind = TelegramNavKind.HOME
            )
        )
    }
    val currentNode = navStack.last()
    val isOnTelegramHome = activeTab == TelegramDriveTab.DRIVE &&
        currentNode.nodeKind == TelegramNavKind.HOME &&
        searchQuery.isBlank() &&
        !hasStructuredSearchFilter

    var selectedIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var showCreateMenu by remember { mutableStateOf(false) }
    var showViewOptionsSheet by remember { mutableStateOf(false) }
    var showLinkChatsSheet by remember { mutableStateOf(false) }
    var showVaultUnlockDialog by remember { mutableStateOf(false) }
    var pendingVaultOpen by remember { mutableStateOf(false) }
    var pendingSecureFolder by remember { mutableStateOf<TelegramDriveItem.Folder?>(null) }

    var viewMode by remember {
        mutableStateOf(
            runCatching {
                TelegramViewMode.valueOf(repository.secureStore.getString("tg_view_mode", TelegramViewMode.LIST.name) ?: TelegramViewMode.LIST.name)
            }.getOrDefault(TelegramViewMode.LIST)
        )
    }
    var gridColumns by remember {
        mutableStateOf(repository.secureStore.getInt("tg_grid_cols", 3).coerceIn(1, 6))
    }
    var driveGridStyle by remember {
        mutableStateOf(repository.secureStore.getString("tg_drive_grid_style", "square") ?: "square")
    }
    var sortOrder by remember {
        mutableStateOf(
            runCatching {
                TelegramSortOrder.valueOf(repository.secureStore.getString("tg_sort_order", TelegramSortOrder.DATE_DESC.name) ?: TelegramSortOrder.DATE_DESC.name)
            }.getOrDefault(TelegramSortOrder.DATE_DESC)
        )
    }
    var fileFilter by remember {
        mutableStateOf(
            runCatching {
                TelegramFileFilter.valueOf(repository.secureStore.getString("tg_file_filter", TelegramFileFilter.ALL.name) ?: TelegramFileFilter.ALL.name)
            }.getOrDefault(TelegramFileFilter.ALL)
        )
    }
    var groupBy by remember {
        mutableStateOf(
            runCatching {
                FileGroupBy.valueOf(repository.secureStore.getString("tg_group_by", FileGroupBy.NONE.name) ?: FileGroupBy.NONE.name)
            }.getOrDefault(FileGroupBy.NONE)
        )
    }
    var showHidden by remember {
        mutableStateOf(repository.secureStore.getBoolean("tg_show_hidden", false))
    }
    var showFolderSizes by remember {
        mutableStateOf(repository.secureStore.getBoolean("tg_show_folder_sizes", true))
    }
    var mediaFilter by remember {
        mutableStateOf(
            runCatching {
                TelegramMediaFilter.valueOf(repository.secureStore.getString("tg_media_filter", TelegramMediaFilter.ALL.name) ?: TelegramMediaFilter.ALL.name)
            }.getOrDefault(TelegramMediaFilter.ALL)
        )
    }
    var mediaGridColumns by remember {
        mutableStateOf(repository.secureStore.getInt("tg_media_grid_cols", 3).coerceIn(1, 6))
    }
    var mediaGridStyle by remember {
        mutableStateOf(repository.secureStore.getString("tg_media_grid_style", "square") ?: "square")
    }
    var mediaListView by remember {
        mutableStateOf(repository.secureStore.getBoolean("tg_media_list_view", false))
    }
    var mediaSortOrder by remember {
        mutableStateOf(
            runCatching {
                TelegramSortOrder.valueOf(repository.secureStore.getString("tg_media_sort_order", TelegramSortOrder.DATE_DESC.name) ?: TelegramSortOrder.DATE_DESC.name)
            }.getOrDefault(TelegramSortOrder.DATE_DESC)
        )
    }
    var mediaSortKey by remember {
        val fallback = when (mediaSortOrder) {
            TelegramSortOrder.DATE_DESC -> "date_taken_desc"
            TelegramSortOrder.DATE_ASC -> "date_taken_asc"
            TelegramSortOrder.NAME_ASC -> "name_asc"
            TelegramSortOrder.NAME_DESC -> "name_desc"
            TelegramSortOrder.SIZE_DESC -> "size_desc"
            TelegramSortOrder.SIZE_ASC -> "size_asc"
        }
        mutableStateOf(repository.secureStore.getString("tg_media_sort_key", fallback) ?: fallback)
    }
    var mediaGroupByMonth by remember {
        mutableStateOf(repository.secureStore.getBoolean("tg_media_group_by_month", true))
    }
    var mediaGroupByKey by remember {
        val fallback = if (mediaGroupByMonth) "month" else "none"
        mutableStateOf(repository.secureStore.getString("tg_media_group_by_key", fallback) ?: fallback)
    }
    var driveSortKey by remember {
        val fallback = when (sortOrder) {
            TelegramSortOrder.DATE_DESC -> "date_taken_desc"
            TelegramSortOrder.DATE_ASC -> "date_taken_asc"
            TelegramSortOrder.NAME_ASC -> "name_asc"
            TelegramSortOrder.NAME_DESC -> "name_desc"
            TelegramSortOrder.SIZE_DESC -> "size_desc"
            TelegramSortOrder.SIZE_ASC -> "size_asc"
        }
        mutableStateOf(repository.secureStore.getString("tg_drive_sort_key", fallback) ?: fallback)
    }
    var driveGroupByKey by remember {
        val fallback = when (groupBy) {
            FileGroupBy.NONE -> "none"
            FileGroupBy.DATE -> "month"
            FileGroupBy.TYPE -> "folder"
            FileGroupBy.INITIAL -> "initial"
            else -> "none"
        }
        mutableStateOf(repository.secureStore.getString("tg_drive_group_by_key", fallback) ?: fallback)
    }
    val nodeListStates = remember { mutableMapOf<FolderNavNode, LazyListState>() }
    val nodeGridStates = remember { mutableMapOf<FolderNavNode, LazyGridState>() }
    val nodeStaggeredStates = remember { mutableMapOf<FolderNavNode, LazyStaggeredGridState>() }
    LaunchedEffect(navStack.size) {
        val activeNodes = navStack.toSet()
        nodeListStates.keys.retainAll(activeNodes)
        nodeGridStates.keys.retainAll(activeNodes)
        nodeStaggeredStates.keys.retainAll(activeNodes)
    }
    val driveListState = nodeListStates.getOrPut(currentNode) { LazyListState() }
    val driveGridState = nodeGridStates.getOrPut(currentNode) { LazyGridState() }
    val driveStaggeredState = nodeStaggeredStates.getOrPut(currentNode) { LazyStaggeredGridState() }
    val dashboardListState = rememberLazyListState()
    val mediaListState = rememberLazyListState()
    val mediaGridState = rememberLazyGridState()
    val mediaStaggeredState = rememberLazyStaggeredGridState()
    val mediaMosaicState = rememberLazyListState()
    val starredListState = rememberLazyListState()
    val flingBehavior = rememberGalleryFlingBehavior()
    val requestThumbCallback = remember(repository) { { f: TelegramDriveItem.File -> repository.requestThumbnail(f) } }
    val cancelThumbCallback = remember(repository) { { f: TelegramDriveItem.File -> repository.cancelThumbnail(f) } }

    LaunchedEffect(activeTab, currentNode) {
        repository.clearPendingThumbnails()
    }

    var createFolderMode by remember { mutableStateOf<String?>(null) }
    var uploadFolderMode by remember { mutableStateOf("folder") }
    var renameTarget by remember { mutableStateOf<TelegramDriveItem?>(null) }
    var shareTarget by remember { mutableStateOf<TelegramDriveItem.File?>(null) }
    var deleteConfirmItems by remember { mutableStateOf<List<TelegramDriveItem>?>(null) }
    var moveTargets by remember { mutableStateOf<List<TelegramDriveItem.File>?>(null) }
    var copyTargets by remember { mutableStateOf<List<TelegramDriveItem.File>?>(null) }
    var colorTargetFolder by remember { mutableStateOf<TelegramDriveItem.Folder?>(null) }
    var propertiesTarget by remember { mutableStateOf<TelegramDriveItem.File?>(null) }
    var zipInspectTarget by remember { mutableStateOf<Pair<File, String>?>(null) }
    var showAutoOrganizeDialog by remember { mutableStateOf(false) }
    val smartFilters by repository.smartFilters.collectAsState()
    val trashItems by repository.observeTrashItems().collectAsState(initial = emptyList())
    val activeLanShare by repository.activeLanShare.collectAsState()
    var showLanQrSheet by remember { mutableStateOf(false) }
    var showUrlFetchDialog by remember { mutableStateOf(false) }
    var showNoteEditorDialog by remember { mutableStateOf(false) }
    var showVoiceMemoSheet by remember { mutableStateOf(false) }
    var zipBuilderTargets by remember { mutableStateOf<List<TelegramDriveItem.File>>(emptyList()) }
    var zipPeekFile by remember { mutableStateOf<TelegramDriveItem.File?>(null) }
    var inspectorFile by remember { mutableStateOf<TelegramDriveItem.File?>(null) }
    var convertOcrFile by remember { mutableStateOf<TelegramDriveItem.File?>(null) }
    var bulkCaptionTargets by remember { mutableStateOf<List<TelegramDriveItem.File>>(emptyList()) }
    var batchRenameTargets by remember { mutableStateOf<List<TelegramDriveItem.File>>(emptyList()) }
    var showSaveSmartFilterDialog by remember { mutableStateOf(false) }
    var folderCoverEditTarget by remember { mutableStateOf<TelegramDriveItem.Folder?>(null) }
    var showRclonePullSheet by remember { mutableStateOf(false) }
    var forwardOrAccountTargets by remember { mutableStateOf<List<TelegramDriveItem.File>>(emptyList()) }
    var showWatchedFoldersSheet by remember { mutableStateOf(false) }
    var showTrashSheet by remember { mutableStateOf(false) }
    var shortcutTargets by remember { mutableStateOf<List<TelegramDriveItem.File>>(emptyList()) }
    var audioQueueFiles by remember { mutableStateOf<List<TelegramDriveItem.File>>(emptyList()) }
    var showUnifiedAccountsDialog by remember { mutableStateOf(false) }
    var activeSmartFolder by remember { mutableStateOf<TelegramSmartFilter?>(null) }
    var showSmartVirtualFolderCreator by remember { mutableStateOf(false) }
    var versionHistoryFile by remember { mutableStateOf<TelegramDriveItem.File?>(null) }
    var smartFilterCounts by remember { mutableStateOf<Map<String, Int>>(emptyMap()) }
    LaunchedEffect(smartFilters) {
        smartFilterCounts = withContext(Dispatchers.IO) { repository.getSmartFilterCounts() }
    }

    fun saveClipboardToTelegram() {
        TelegramClipboardDrop.executeDrop(
            context = context,
            repository = repository
        ) { _, message ->
            onMessage(message)
        }
    }
    var showUploadOptionsDialog by remember { mutableStateOf(false) }
    var pendingUploadModeOverride by remember { mutableStateOf<TelegramUploadMode?>(null) }
    var pendingEncryptOverride by remember { mutableStateOf<Boolean?>(null) }
    var rcloneCopyTargets by remember { mutableStateOf<List<TelegramDriveItem.File>?>(null) }

    val searchSizeBounds = when (searchSizeFilter) {
        "< 10 MB" -> null to (10L * 1024L * 1024L)
        "10–100 MB" -> (10L * 1024L * 1024L) to (100L * 1024L * 1024L)
        "> 100 MB" -> (100L * 1024L * 1024L) to null
        else -> null to null
    }
    val needsItems = activeTab == TelegramDriveTab.DRIVE &&
        (currentNode.nodeKind == TelegramNavKind.FOLDER || searchQuery.isNotBlank() || hasStructuredSearchFilter)
    val itemsState = remember(currentNode) {
        mutableStateOf(
            if (needsItems) {
                repository.getCachedItemsSnapshot(currentNode.chatId, currentNode.virtualParentId, searchQuery)
            } else {
                emptyList()
            }
        )
    }
    var settledSearchQuery by remember(currentNode) { mutableStateOf("") }
    LaunchedEffect(needsItems, currentNode, searchQuery, searchExtFilter, searchSizeFilter, savedChatId, scopeSearchToFolder) {
        if (needsItems) {
            repository.observeItems(
                chatId = currentNode.chatId,
                virtualParentId = currentNode.virtualParentId,
                searchQuery = searchQuery,
                scopeSearchToFolder = scopeSearchToFolder && currentNode.nodeKind == TelegramNavKind.FOLDER,
                extFilter = searchExtFilter,
                minSizeBytes = searchSizeBounds.first,
                maxSizeBytes = searchSizeBounds.second
            ).collect {
                itemsState.value = it
                settledSearchQuery = "$searchQuery|$searchExtFilter|$searchSizeFilter"
            }
        }
    }
    val currentSearchSignature = "$searchQuery|$searchExtFilter|$searchSizeFilter"
    val isSearchPending = (searchQuery.isNotBlank() || hasStructuredSearchFilter) && settledSearchQuery != currentSearchSignature
    val isLoadingItems = (needsItems && itemsState.value == null) || isSearchPending
    val items = itemsState.value.orEmpty()

    val needsHomeSummary = activeTab == TelegramDriveTab.DRIVE &&
        currentNode.nodeKind == TelegramNavKind.HOME &&
        searchQuery.isBlank()
    val homeSummaryState = remember {
        mutableStateOf(repository.getHomeSummarySnapshot())
    }
    LaunchedEffect(needsHomeSummary) {
        if (needsHomeSummary) {
            repository.observeHomeSummary().collect { homeSummaryState.value = it }
        }
    }
    val homeSummary = homeSummaryState.value

    val needsAllFiles = activeTab == TelegramDriveTab.MEDIA ||
        (activeTab == TelegramDriveTab.DRIVE &&
            currentNode.nodeKind == TelegramNavKind.CATEGORY &&
            searchQuery.isBlank())
    val needsStarred = activeTab == TelegramDriveTab.STARRED
    val needsAllFolders = moveTargets != null || copyTargets != null ||
        (activeTab == TelegramDriveTab.DRIVE && currentNode.nodeKind == TelegramNavKind.HOME)

    val allFilesState = remember {
        mutableStateOf(repository.getCachedAllFilesSnapshot())
    }
    LaunchedEffect(needsAllFiles) {
        if (needsAllFiles) {
            repository.observeAllFiles().collect { allFilesState.value = it }
        }
    }
    val isLoadingAllFiles = needsAllFiles && allFilesState.value == null
    val allFiles = allFilesState.value.orEmpty()

    val starredItemsState = remember {
        mutableStateOf(repository.getCachedStarredItemsSnapshot())
    }
    LaunchedEffect(needsStarred) {
        if (needsStarred) {
            repository.observeStarredItems().collect { starredItemsState.value = it }
        }
    }
    val isLoadingStarred = needsStarred && starredItemsState.value == null
    val starredItems = starredItemsState.value.orEmpty()

    val allFoldersState = remember {
        mutableStateOf(repository.getCachedAllFoldersSnapshot())
    }
    LaunchedEffect(needsAllFolders) {
        if (needsAllFolders) {
            repository.observeAllFolders().collect { allFoldersState.value = it }
        }
    }
    val allFolders = allFoldersState.value.orEmpty()

    // ---- File & Folder Launchers ----
    val uploadPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        val chosenMode = pendingUploadModeOverride ?: activeUploadMode
        val chosenEncrypt = pendingEncryptOverride
            ?: (defaultEncryptOnUpload || repository.isFolderEncryptOnUpload(currentNode.chatId, currentNode.virtualParentId))
        pendingUploadModeOverride = null
        pendingEncryptOverride = null
        if (uris.isNotEmpty()) {
            val appCtx = context.applicationContext
            TelegramDriveBgScope.launch(Dispatchers.IO) {
                uris.forEach { uri ->
                    val copied = copyUriToScopedCache(appCtx, uri)
                    if (copied != null) {
                        repository.uploadFile(
                            filePath = copied.first.absolutePath,
                            originalFileName = copied.second,
                            chatId = currentNode.chatId,
                            virtualFolderId = currentNode.virtualParentId.takeIf { it != "0" },
                            deleteSourceAfter = true,
                            uploadMode = chosenMode,
                            encryptOnUpload = chosenEncrypt,
                            onError = { msg -> scope.launch(Dispatchers.Main) { onMessage(msg) } }
                        )
                    }
                }
                withContext(Dispatchers.Main) {
                    onMessage("Queued ${uris.size} upload${if (uris.size == 1) "" else "s"}")
                }
            }
        }
    }

    val uploadFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            val resolved = resolveTreeUriToPath(uri)
            if (resolved != null) {
                repository.uploadLocalFolder(
                    folderPath = resolved,
                    targetChatId = currentNode.chatId,
                    targetVirtualParentId = currentNode.virtualParentId,
                    compressAsZip = uploadFolderMode == "zip",
                    onStatus = { msg -> scope.launch(Dispatchers.Main) { onMessage(msg) } }
                )
            } else {
                onMessage("Could not resolve local folder path")
            }
        }
    }

    val exportManifestLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            val appCtx = context.applicationContext
            TelegramDriveBgScope.launch(Dispatchers.IO) {
                runCatching {
                    val json = repository.exportManifestSnapshotJson()
                    appCtx.contentResolver.openOutputStream(uri)?.use { it.write(json.toByteArray()) }
                }.onSuccess {
                    withContext(Dispatchers.Main) { onMessage("Manifest exported") }
                }.onFailure {
                    withContext(Dispatchers.Main) { onMessage("Export failed") }
                }
            }
        }
    }

    val importManifestLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val appCtx = context.applicationContext
            TelegramDriveBgScope.launch(Dispatchers.IO) {
                val text = runCatching {
                    appCtx.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                }.getOrNull()
                val ok = !text.isNullOrBlank() && repository.importManifestSnapshotJson(text).isSuccess
                withContext(Dispatchers.Main) {
                    onMessage(if (ok) "Manifest imported" else "Invalid manifest JSON")
                }
            }
        }
    }

    val backupFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            val resolved = resolveTreeUriToPath(uri)
            if (resolved != null) {
                repository.addBackupFolder(resolved)
                onMessage("Added backup folder")
            } else {
                onMessage("Could not resolve local folder path")
            }
        }
    }

    val downloadFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
            repository.secureStore.saveDownloadUri(uri.toString())
            onMessage("Download folder updated")
        }
    }

    fun navigateIntoFolder(folder: TelegramDriveItem.Folder) {
        if (folder.isSecure && !isVaultUnlocked) {
            pendingSecureFolder = folder
            pendingVaultOpen = false
            showVaultUnlockDialog = true
            return
        }
        if (folder.isVirtual) {
            navStack.add(
                FolderNavNode(
                    chatId = currentNode.chatId,
                    virtualParentId = folder.virtualId ?: "0",
                    title = folder.name
                )
            )
        } else {
            navStack.add(
                FolderNavNode(
                    chatId = folder.telegramChatId,
                    virtualParentId = "0",
                    title = folder.name
                )
            )
            repository.fetchFiles(folder.telegramChatId)
        }
    }

    fun openPrivateVault() {
        if (!isVaultUnlocked) {
            pendingVaultOpen = true
            pendingSecureFolder = null
            showVaultUnlockDialog = true
            return
        }
        val vaultFolder = repository.ensureVaultFolder()
        activeTab = TelegramDriveTab.DRIVE
        while (navStack.size > 1) navStack.removeAt(navStack.lastIndex)
        navStack.add(
            FolderNavNode(
                chatId = null,
                virtualParentId = vaultFolder.virtualId ?: "0",
                title = vaultFolder.name
            )
        )
    }

    fun inspectZipCloudFile(file: TelegramDriveItem.File) {
        onMessage("Downloading archive…")
        repository.downloadFile(
            file = file,
            onError = { err -> scope.launch(Dispatchers.Main) { onMessage(err) } },
            onReady = { localFile ->
                scope.launch(Dispatchers.Main) {
                    zipInspectTarget = localFile to file.name
                }
            }
        )
    }

    fun buildViewerMediaItem(f: TelegramDriveItem.File, uri: String): MediaItem = MediaItem(
        id = f.id,
        uri = uri,
        name = f.name,
        mimeType = f.mimeType.ifBlank { TelegramDriveFileUtils.getMimeType(f.name) },
        dateAddedSeconds = (f.createdAt / 1000L).coerceAtLeast(0L),
        dateTakenMillis = f.createdAt.coerceAtLeast(0L),
        sizeBytes = f.size,
        width = 0,
        height = 0,
        relativePath = "Telegram Drive",
        isVideo = f.isVideo,
        dateModifiedSeconds = (f.createdAt / 1000L).coerceAtLeast(0L)
    )

    fun buildSwipeablePlaylist(
        tappedFile: TelegramDriveItem.File,
        tappedMediaItem: MediaItem,
        siblingMedia: List<TelegramDriveItem.File>
    ): List<MediaItem> {
        val candidates = siblingMedia.filter {
            !it.isEncrypted && !it.isSplit && (it.isImage || it.isVideo || it.isAudio)
        }
        if (candidates.size <= 1) return listOf(tappedMediaItem)
        val tappedIdx = candidates.indexOfFirst { it.id == tappedFile.id && it.parentChatId == tappedFile.parentChatId }
        val window = if (candidates.size > 400 && tappedIdx >= 0) {
            val start = (tappedIdx - 200).coerceAtLeast(0)
            val end = (start + 400).coerceAtMost(candidates.size)
            candidates.subList(start, end)
        } else {
            candidates
        }
        val playlist = ArrayList<MediaItem>(window.size)
        var includedTapped = false
        window.forEach { sibling ->
            if (sibling.id == tappedFile.id && sibling.parentChatId == tappedFile.parentChatId) {
                playlist.add(tappedMediaItem)
                includedTapped = true
            } else {
                val url = repository.registerLazyStreamUrl(sibling)
                if (url != null) {
                    playlist.add(buildViewerMediaItem(sibling, url))
                }
            }
        }
        if (!includedTapped) playlist.add(0, tappedMediaItem)
        return playlist
    }

    fun openCloudFileInEmre(
        file: TelegramDriveItem.File,
        siblingMedia: List<TelegramDriveItem.File> = emptyList()
    ) {
        if (file.isEncrypted && !isVaultUnlocked) {
            showVaultUnlockDialog = true
            onMessage("Unlock Private Vault to open encrypted files")
            return
        }
        val canStream = !file.isEncrypted &&
            (file.isImage || file.isVideo || file.isAudio)
        repository.recordFileOpened(file)
        if (file.isVideo) {
            val subCandidates = if (siblingMedia.isNotEmpty()) siblingMedia else items.filterIsInstance<TelegramDriveItem.File>()
            val matchedSub = TelegramDrivePowerTools.findMatchingSubtitle(file, subCandidates)
            if (matchedSub != null) {
                repository.downloadFile(matchedSub) { subFile ->
                    scope.launch(Dispatchers.Main) {
                        onMessage("Subtitle ready: ${subFile.name}")
                    }
                }
            }
        }
        val cloudFilesMap = LinkedHashMap<Long, TelegramDriveItem.File>(siblingMedia.size + 1)
        siblingMedia.forEach { cloudFilesMap[it.id] = it }
        cloudFilesMap[file.id] = file
        TelegramViewerCloudBridge.currentActions = TelegramViewerCloudBridge.Actions(
            filesById = cloudFilesMap,
            onSaveToDownloads = { target ->
                repository.saveFileToDownloads(target) { res ->
                    scope.launch(Dispatchers.Main) {
                        onMessage(res.fold({ "Saved ${target.name}" }, { it.message ?: "Save failed" }))
                    }
                }
            },
            onToggleOfflinePin = { target ->
                repository.togglePinnedOffline(target) { msg ->
                    scope.launch(Dispatchers.Main) { onMessage(msg) }
                }
            },
            onToggleStar = { target ->
                repository.toggleStarred(target)
                onMessage(if (target.isStarred) "Unstarred ${target.name}" else "Starred ${target.name}")
            },
            onShare = { target -> shareTarget = target },
            onDelete = { target -> deleteConfirmItems = listOf(target) },
            getResumePositionMs = { targetId ->
                val target = cloudFilesMap[targetId]
                if (target != null) repository.getResumeState(target.id, target.parentChatId)?.resumePositionMs ?: 0L else 0L
            },
            onSavePlaybackPosition = { targetId, posMs, durMs ->
                val target = cloudFilesMap[targetId]
                if (target != null) repository.savePlaybackPosition(target.id, target.parentChatId, posMs, durMs)
            },
            getResumePdfPage = { targetId ->
                val target = cloudFilesMap[targetId]
                if (target != null) repository.getResumeState(target.id, target.parentChatId)?.resumePage ?: 0 else 0
            },
            onSavePdfPage = { targetId, page, total ->
                val target = cloudFilesMap[targetId]
                if (target != null) repository.savePdfPage(target.id, target.parentChatId, page, total)
            }
        )
        val verifiedCompletedPath = repository.liveThumbnailPaths.value[file.telegramFileId]
            ?.takeIf { it.isNotEmpty() }
        val dbLocalPath = file.localPath?.takeIf { it.isNotEmpty() }
        val cachedLocalFile = verifiedCompletedPath?.let(::File)?.takeIf { it.exists() && it.length() > 0L }
            ?: dbLocalPath?.let(::File)?.takeIf { f ->
                f.exists() && f.length() > 0L && (file.size <= 0L || f.length() >= (file.size * 90L) / 100L)
            }
        if (cachedLocalFile != null && !file.isEncrypted && !file.isSplit) {
            if (canStream && siblingMedia.size > 1) {
                val localUrl = repository.registerLazyStreamUrl(file)
                if (localUrl != null) {
                    val tappedItem = buildViewerMediaItem(file, localUrl)
                    val playlist = buildSwipeablePlaylist(file, tappedItem, siblingMedia)
                    onOpenMediaInViewer(tappedItem, playlist)
                    return
                }
            }
            openLocalFileInEmreViewer(
                context = context,
                localFile = cachedLocalFile,
                displayName = file.name,
                mimeType = file.mimeType,
                onOpenMediaInViewer = onOpenMediaInViewer,
                onOpenFileInViewer = onOpenFileInViewer,
                onMessage = onMessage
            )
            return
        }

        if (canStream) {
            repository.prepareStreamUrl(
                file = file,
                onError = { err -> scope.launch(Dispatchers.Main) { onMessage(err) } },
                onReady = { streamUrl ->
                    scope.launch(Dispatchers.Main) {
                        val streamItem = buildViewerMediaItem(file, streamUrl)
                        val playlist = buildSwipeablePlaylist(file, streamItem, siblingMedia)
                        onOpenMediaInViewer(streamItem, playlist)
                    }
                }
            )
            return
        }

        onMessage("Preparing ${file.name}…")
        repository.downloadFile(
            file = file,
            onError = { err -> scope.launch(Dispatchers.Main) { onMessage(err) } },
            onReady = { localFile ->
                scope.launch(Dispatchers.Main) {
                    openLocalFileInEmreViewer(
                        context = context,
                        localFile = localFile,
                        displayName = file.name,
                        mimeType = file.mimeType,
                        onOpenMediaInViewer = onOpenMediaInViewer,
                        onOpenFileInViewer = onOpenFileInViewer,
                        onMessage = onMessage
                    )
                }
            }
        )
    }

    BackHandler(enabled = isVisible) {
        when {
            selectedIds.isNotEmpty() -> selectedIds = emptySet()
            searchExpanded -> {
                searchExpanded = false
                searchQuery = ""
            }
            activeTab == TelegramDriveTab.DRIVE && navStack.size > 1 -> {
                navStack.removeAt(navStack.lastIndex)
            }
            activeTab != TelegramDriveTab.DRIVE -> activeTab = TelegramDriveTab.DRIVE
            else -> onBack()
        }
    }

    val rawSourceItems = if (currentNode.nodeKind == TelegramNavKind.CATEGORY && searchQuery.isBlank()) {
        allFiles
    } else {
        items
    }
    val effectiveFilter = if (currentNode.nodeKind == TelegramNavKind.CATEGORY && searchQuery.isBlank()) {
        currentNode.categoryFilter ?: TelegramFileFilter.ALL
    } else {
        fileFilter
    }
    val syncVisibleItems = remember(rawSourceItems, sortOrder, effectiveFilter) {
        if (rawSourceItems.size <= 1500) {
            applyTelegramViewOptions(rawSourceItems, sortOrder, effectiveFilter)
        } else {
            null
        }
    }
    // Key ONLY on currentNode so background reloads / refreshes on >1500-item folders keep
    // the previous sorted list on screen while Dispatchers.Default computes the updated list
    val asyncVisibleState = remember(currentNode) {
        mutableStateOf<List<TelegramDriveItem>?>(syncVisibleItems)
    }
    LaunchedEffect(rawSourceItems, sortOrder, effectiveFilter) {
        if (syncVisibleItems != null) {
            asyncVisibleState.value = syncVisibleItems
        } else {
            asyncVisibleState.value = withContext(Dispatchers.Default) {
                applyTelegramViewOptions(rawSourceItems, sortOrder, effectiveFilter)
            }
        }
    }
    val isLoadingCurrentView = isLoadingItems || isLoadingAllFiles
    val isSortingVisibleItems = isLoadingCurrentView || (syncVisibleItems == null && asyncVisibleState.value == null)
    val visibleItems = syncVisibleItems ?: asyncVisibleState.value.orEmpty()
    val isCurrentFolderSyncing = isSyncing || ((currentNode.chatId ?: savedChatId) in syncingChatIds)
    val activeTransfersCount = remember(transfersMap) {
        transfersMap.values.count { !TelegramTransferStatus.isTerminal(it.status) }
    }
    val primaryActiveTransfer = remember(transfersMap) {
        transfersMap.values.firstOrNull { !TelegramTransferStatus.isTerminal(it.status) }
    }
    val topBarTitle = when (activeTab) {
        TelegramDriveTab.DRIVE -> currentNode.title
        else -> activeTab.label
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        if (authStep != TelegramAuthStep.READY) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .padding(top = 72.dp)
            ) {
                val hasOtherAccount = accounts.size > 1 && accounts.any { it.id != activeAccountId }
                TelegramDriveAuthView(
                    step = authStep,
                    details = authDetails,
                    error = authError,
                    onSaveApi = { id, hash -> repository.saveApiCredentials(id, hash) },
                    onSubmitPhone = { repository.submitPhoneNumber(it) },
                    onRequestQrLogin = { repository.requestQrLogin() },
                    onSwitchToPhoneLogin = { repository.switchToPhoneLogin() },
                    onSubmitCode = { repository.submitAuthCode(it) },
                    onResendCode = { repository.resendAuthCode() },
                    onEditPhoneNumber = { repository.editPhoneNumber() },
                    onSubmitEmailAddress = { repository.submitEmailAddress(it) },
                    onSubmitEmailCode = { repository.submitEmailCode(it) },
                    onResendEmailCode = { repository.resendEmailCode() },
                    onSubmitPassword = { repository.submitTwoFactorPassword(it) },
                    onRequestPasswordRecovery = { cb ->
                        repository.requestPasswordRecovery { ok, msg ->
                            scope.launch(Dispatchers.Main) { cb(ok, msg) }
                        }
                    },
                    onRecoverPassword = { code, newPwd, newHint ->
                        repository.recoverTwoFactorPassword(code, newPwd, newHint)
                    },
                    onSubmitRegistration = { first, last ->
                        repository.submitRegistration(first, last)
                    },
                    onResetApi = { repository.clearApiCredentials() },
                    onOpenCustomApi = { repository.openCustomApiCredentials() },
                    showResetApi = true,
                    canCancelAddAccount = hasOtherAccount,
                    onCancelAddAccount = if (hasOtherAccount) {
                        { TelegramDriveGraph.cancelAddAccount(context, activeAccountId) }
                    } else null,
                    modifier = Modifier.fillMaxSize()
                )
            }
        } else {
            var headerChromeVisible by remember { mutableStateOf(true) }
            LaunchedEffect(currentNode, activeTab, searchExpanded) {
                headerChromeVisible = true
            }
            val headerAutoHideConnection = remember {
                object : NestedScrollConnection {
                    private var accumulatedDy = 0f
                    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                        val dy = available.y
                        if (dy < -1f) {
                            accumulatedDy = if (accumulatedDy < 0f) accumulatedDy + dy else dy
                            if (accumulatedDy < -36f && headerChromeVisible) {
                                headerChromeVisible = false
                                accumulatedDy = 0f
                            }
                        } else if (dy > 1f) {
                            accumulatedDy = if (accumulatedDy > 0f) accumulatedDy + dy else dy
                            if (accumulatedDy > 20f && !headerChromeVisible) {
                                headerChromeVisible = true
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
                    .statusBarsPadding()
                    .padding(top = 72.dp)
                    .nestedScroll(headerAutoHideConnection)
            ) {

                // Standard Emre PathBreadcrumbBar-style text breadcrumbs inside folders (auto-hides on scroll)
                AnimatedVisibility(
                    visible = activeTab == TelegramDriveTab.DRIVE && navStack.size > 1 && (headerChromeVisible || searchExpanded),
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        navStack.forEachIndexed { idx, node ->
                            val isCurrent = idx == navStack.lastIndex
                            if (idx > 0) {
                                Icon(
                                    imageVector = Icons.Default.ChevronRight,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (isCurrent) {
                                    MaterialTheme.colorScheme.secondaryContainer
                                } else {
                                    Color.Transparent
                                },
                                onClick = {
                                    if (!isCurrent) {
                                        while (navStack.size > idx + 1) {
                                            navStack.removeAt(navStack.lastIndex)
                                        }
                                        selectedIds = emptySet()
                                    }
                                }
                            ) {
                                Text(
                                    text = node.title,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (isCurrent) {
                                        MaterialTheme.colorScheme.onSecondaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    maxLines = 1,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                }

                if (activeTab == TelegramDriveTab.DRIVE) {
                    val showSearchControls = searchExpanded
                    val showSearchScopeRow = searchExpanded && (searchQuery.isNotBlank() || hasStructuredSearchFilter) && currentNode.nodeKind == TelegramNavKind.FOLDER
                    val showFilterPillRow = !showSearchControls && currentNode.nodeKind == TelegramNavKind.FOLDER
                    AnimatedVisibility(
                        visible = showSearchControls || (showFilterPillRow && headerChromeVisible),
                        enter = expandVertically() + fadeIn(),
                        exit = shrinkVertically() + fadeOut()
                    ) {
                        if (showSearchControls) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 4.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                if (showSearchScopeRow) {
                                    FileToolScrollableChoicePillRow(
                                        options = listOf("All Telegram", "This folder"),
                                        selectedOption = if (scopeSearchToFolder) "This folder" else "All Telegram",
                                        labelFor = { it },
                                        onSelect = { chosen -> scopeSearchToFolder = chosen == "This folder" },
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                                FileToolScrollableChoicePillRow(
                                    options = listOf("All", "pdf", "jpg", "mp4", "mp3", "zip"),
                                    selectedOption = searchExtFilter.ifBlank { "All" },
                                    labelFor = { if (it == "All") "All Types" else ".${it.uppercase()}" },
                                    onSelect = { chosen -> searchExtFilter = if (chosen == "All") "" else chosen },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                FileToolScrollableChoicePillRow(
                                    options = listOf("Any", "< 10 MB", "10–100 MB", "> 100 MB"),
                                    selectedOption = searchSizeFilter,
                                    labelFor = { if (it == "Any") "Any Size" else it },
                                    onSelect = { searchSizeFilter = it },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        } else if (showFilterPillRow) {
                            FileToolScrollableChoicePillRow(
                                options = TelegramFileFilter.entries.map { it.label },
                                selectedOption = fileFilter.label,
                                labelFor = { it },
                                onSelect = { label ->
                                    val chosen = TelegramFileFilter.entries.firstOrNull { it.label == label }
                                        ?: TelegramFileFilter.ALL
                                    fileFilter = chosen
                                    repository.secureStore.saveString("tg_file_filter", chosen.name)
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 6.dp)
                            )
                        }
                    }

                    // Paste action is now rendered directly inside TelegramFloatingTopBar (tap to paste, long-press to clear).
                }

                when (activeTab) {
                    TelegramDriveTab.DRIVE -> {
                        when {
                            isOnTelegramHome -> {
                                TelegramDriveHomeDashboard(
                                    homeSummary = homeSummary,
                                    allFoldersCount = allFolders.size,
                                    telegramChats = telegramChats,
                                    recentFiles = recentFiles,
                                    isVaultUnlocked = isVaultUnlocked,
                                    isRefreshing = isSyncing,
                                    onRefresh = {
                                        repository.fetchFiles(null, forceFullSync = true)
                                        repository.refreshTelegramChats()
                                    },
                                    onOpenSavedMessages = {
                                        fileFilter = TelegramFileFilter.ALL
                                        navStack.add(
                                            FolderNavNode(
                                                chatId = null,
                                                virtualParentId = "0",
                                                title = "Saved Messages",
                                                nodeKind = TelegramNavKind.FOLDER
                                            )
                                        )
                                        repository.fetchFiles(null)
                                    },
                                    onOpenPrivateVault = { openPrivateVault() },
                                    onLockVault = {
                                        repository.lockVault()
                                        onMessage("Vault locked")
                                    },
                                    onOpenChatKind = { kind ->
                                        navStack.add(
                                            FolderNavNode(
                                                chatId = null,
                                                virtualParentId = "0",
                                                title = kind.label,
                                                nodeKind = TelegramNavKind.CHAT_LIST,
                                                chatKind = kind
                                            )
                                        )
                                        if (telegramChats.isEmpty()) {
                                            repository.refreshTelegramChats()
                                        }
                                    },
                                    onOpenChat = { chat ->
                                        fileFilter = TelegramFileFilter.ALL
                                        navStack.add(
                                            FolderNavNode(
                                                chatId = chat.chatId,
                                                virtualParentId = "0",
                                                title = chat.title,
                                                nodeKind = TelegramNavKind.FOLDER
                                            )
                                        )
                                        repository.fetchFiles(chat.chatId)
                                    },
                                    onOpenCategory = { filter ->
                                        navStack.add(
                                            FolderNavNode(
                                                chatId = null,
                                                virtualParentId = "0",
                                                title = filter.label,
                                                nodeKind = TelegramNavKind.CATEGORY,
                                                categoryFilter = filter
                                            )
                                        )
                                    },
                                    onBackupPhone = {
                                        repository.triggerFullPhoneBackup()
                                        onMessage("Whole-phone backup queued")
                                    },
                                    onOpenFreeUpSpace = {
                                        activeTab = TelegramDriveTab.STORAGE
                                    },
                                    onOpenRecentFile = { recent ->
                                        scope.launch(Dispatchers.IO) {
                                            val file = repository.getFileById(recent.fileId, recent.parentChatId)
                                            withContext(Dispatchers.Main) {
                                                if (file != null) {
                                                    openCloudFileInEmre(file)
                                                } else {
                                                    onMessage("File is no longer indexed")
                                                }
                                            }
                                        }
                                    },
                                    onAutoOrganize = { showAutoOrganizeDialog = true },
                                    smartFilters = smartFilters,
                                    smartFilterCounts = smartFilterCounts,
                                    onOpenSmartFilter = { sf -> activeSmartFolder = sf },
                                    onAddSmartFilter = { showSmartVirtualFolderCreator = true },
                                    onDeleteSmartFilter = { id -> repository.deleteSmartFilter(id) },
                                    onOpenUnifiedAccounts = { showUnifiedAccountsDialog = true },
                                    trashCount = trashItems.size,
                                    onOpenTrash = { showTrashSheet = true },
                                    onOpenUrlFetch = { showUrlFetchDialog = true },
                                    onOpenNewNote = { showNoteEditorDialog = true },
                                    onOpenVoiceMemo = { showVoiceMemoSheet = true },
                                    onSaveClipboard = { saveClipboardToTelegram() },
                                    onOpenRclonePull = { showRclonePullSheet = true },
                                    onOpenWatchedFolders = { showWatchedFoldersSheet = true },
                                    listState = dashboardListState,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                            currentNode.nodeKind == TelegramNavKind.CHAT_LIST && currentNode.chatKind != null -> {
                                TelegramChatFolderListView(
                                    kind = currentNode.chatKind,
                                    chats = telegramChats,
                                    searchQuery = searchQuery,
                                    isRefreshing = isSyncing,
                                    onRefresh = { repository.refreshTelegramChats() },
                                    onOpenChat = { chat ->
                                        fileFilter = TelegramFileFilter.ALL
                                        searchQuery = ""
                                        navStack.add(
                                            FolderNavNode(
                                                chatId = chat.chatId,
                                                virtualParentId = "0",
                                                title = chat.title,
                                                nodeKind = TelegramNavKind.FOLDER
                                            )
                                        )
                                        repository.fetchFiles(chat.chatId)
                                    },
                                    onTogglePin = { chat ->
                                        repository.togglePinChat(chat.chatId)
                                        onMessage(if (chat.isPinned) "Unpinned ${chat.title}" else "Pinned ${chat.title} to Home")
                                    },
                                    onHideChat = { chat ->
                                        repository.hideChat(chat.chatId)
                                        onMessage("Hidden ${chat.title}")
                                    },
                                    onUnhideChat = { chat ->
                                        repository.unhideChat(chat.chatId)
                                        onMessage("Restored ${chat.title}")
                                    },
                                    chatSyncModeFor = { chatId -> repository.getChatSyncMode(chatId) },
                                    onCycleSyncMode = { chat ->
                                        val nextMode = repository.getChatSyncMode(chat.chatId).next()
                                        repository.setChatSyncMode(chat.chatId, nextMode)
                                        onMessage("${chat.title}: ${nextMode.label}")
                                    },
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                            else -> {
                        key(currentNode) {
                        PullToRefreshBox(
                            isRefreshing = isCurrentFolderSyncing,
                            onRefresh = { repository.fetchFiles(currentNode.chatId, forceFullSync = true) },
                            indicator = {},
                            modifier = Modifier.fillMaxSize()
                        ) {
                            if (visibleItems.isEmpty()) {
                                if (isSortingVisibleItems || (isCurrentFolderSyncing && searchQuery.isBlank())) {
                                    Box(modifier = Modifier.fillMaxSize())
                                } else {
                                    EmptyCenterNotice(
                                        text = if (searchQuery.isNotBlank()) "No matching files" else "Folder is empty"
                                    )
                                }
                            } else if (viewMode == TelegramViewMode.GRID) {
                                val safeCols = gridColumns.coerceIn(1, 6)
                                val fastSections = remember(visibleItems, sortOrder) {
                                    buildTelegramFastScrollSections(visibleItems, sortOrder)
                                }
                                val driveGroups = remember(visibleItems, driveGroupByKey) {
                                    buildTelegramDriveGroups(visibleItems, driveGroupByKey)
                                }
                                val toggleDriveGroupSelection: (List<TelegramDriveItem>) -> Unit = { groupItems ->
                                    val ids = groupItems.map { it.id }.toSet()
                                    selectedIds = if (ids.isNotEmpty() && ids.all { it in selectedIds }) {
                                        selectedIds - ids
                                    } else {
                                        selectedIds + ids
                                    }
                                }
                                if (driveGridStyle == "masonry") {
                                    Box(modifier = Modifier.fillMaxSize()) {
                                    LazyVerticalStaggeredGrid(
                                        state = driveStaggeredState,
                                        columns = StaggeredGridCells.Fixed(safeCols),
                                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 112.dp),
                                        horizontalArrangement = Arrangement.spacedBy(if (safeCols >= 4) 6.dp else 10.dp),
                                        verticalItemSpacing = if (safeCols >= 4) 6.dp else 10.dp,
                                        modifier = Modifier.fillMaxSize()
                                    ) {
                                        if (driveGroups.isNotEmpty()) {
                                            driveGroups.forEach { (groupLabel, groupItems) ->
                                                item(key = "dm_hdr_$groupLabel", span = StaggeredGridItemSpan.FullLine) {
                                                    val allGroupSelected = remember(groupItems, selectedIds) {
                                                        groupItems.isNotEmpty() && groupItems.all { it.id in selectedIds }
                                                    }
                                                    TelegramDriveGroupHeader(
                                                        label = groupLabel,
                                                        count = groupItems.size,
                                                        allSelected = allGroupSelected,
                                                        onToggleSelectGroup = { toggleDriveGroupSelection(groupItems) }
                                                    )
                                                }
                                                staggeredItems(
                                                    groupItems,
                                                    key = { "${it.parentChatId}_${it.id}" },
                                                    contentType = { if (it is TelegramDriveItem.Folder) "folder" else "file" }
                                                ) { item ->
                                                    val stats = if (showFolderSizes && item is TelegramDriveItem.Folder) {
                                                        val key = if (item.isVirtual) item.virtualId?.let { "vf:$it" } else "chat:${item.telegramChatId}"
                                                        key?.let { folderStatsMap[it] }
                                                    } else null
                                                    TelegramDriveGridCard(
                                                        item = item,
                                                        isSelected = item.id in selectedIds,
                                                        folderStats = stats,
                                                        liveThumbnailPathsFlow = repository.liveThumbnailPaths,
                                                        liveFileProgressFlow = repository.liveFileProgress,
                                                        onRequestThumbnail = requestThumbCallback,
                                                        onCancelThumbnail = cancelThumbCallback,
                                                        onClick = {
                                                            if (selectedIds.isNotEmpty()) {
                                                                selectedIds = if (item.id in selectedIds) selectedIds - item.id else selectedIds + item.id
                                                            } else {
                                                                when (item) {
                                                                    is TelegramDriveItem.Folder -> navigateIntoFolder(item)
                                                                    is TelegramDriveItem.File -> openCloudFileInEmre(
                                                                        item,
                                                                        visibleItems.filterIsInstance<TelegramDriveItem.File>()
                                                                    )
                                                                }
                                                            }
                                                        },
                                                        onLongClick = {
                                                            selectedIds = if (item.id in selectedIds) selectedIds - item.id else selectedIds + item.id
                                                        }
                                                    )
                                                }
                                            }
                                        } else {
                                        staggeredItems(
                                            visibleItems,
                                            key = { "${it.parentChatId}_${it.id}" },
                                            contentType = { if (it is TelegramDriveItem.Folder) "folder" else "file" }
                                        ) { item ->
                                            val stats = if (showFolderSizes && item is TelegramDriveItem.Folder) {
                                                val key = if (item.isVirtual) item.virtualId?.let { "vf:$it" } else "chat:${item.telegramChatId}"
                                                key?.let { folderStatsMap[it] }
                                            } else null
                                            TelegramDriveGridCard(
                                                item = item,
                                                isSelected = item.id in selectedIds,
                                                folderStats = stats,
                                                liveThumbnailPathsFlow = repository.liveThumbnailPaths,
                                                liveFileProgressFlow = repository.liveFileProgress,
                                                onRequestThumbnail = requestThumbCallback,
                                                onCancelThumbnail = cancelThumbCallback,
                                                onClick = {
                                                    if (selectedIds.isNotEmpty()) {
                                                        selectedIds = if (item.id in selectedIds) selectedIds - item.id else selectedIds + item.id
                                                    } else {
                                                        when (item) {
                                                            is TelegramDriveItem.Folder -> navigateIntoFolder(item)
                                                            is TelegramDriveItem.File -> openCloudFileInEmre(
                                                                item,
                                                                visibleItems.filterIsInstance<TelegramDriveItem.File>()
                                                            )
                                                        }
                                                    }
                                                },
                                                onLongClick = {
                                                    selectedIds = if (item.id in selectedIds) selectedIds - item.id else selectedIds + item.id
                                                }
                                            )
                                        }
                                        }
                                    }
                                    val showDriveMasonryBackToTop by remember(driveStaggeredState) {
                                        derivedStateOf { driveStaggeredState.firstVisibleItemIndex > 2 }
                                    }
                                    CollectionBackToTopButton(
                                        visible = showDriveMasonryBackToTop,
                                        onClick = { scope.launch { driveStaggeredState.scrollToItem(0) } },
                                        bottomPadding = 96.dp
                                    )
                                    }
                                } else {
                                    val isMosaic = driveGridStyle == "mosaic"
                                    Box(modifier = Modifier.fillMaxSize()) {
                                        LazyVerticalGrid(
                                            state = driveGridState,
                                            columns = GridCells.Fixed(safeCols),
                                            flingBehavior = flingBehavior,
                                            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 112.dp),
                                            horizontalArrangement = Arrangement.spacedBy(if (safeCols >= 4) 6.dp else 10.dp),
                                            verticalArrangement = Arrangement.spacedBy(if (safeCols >= 4) 6.dp else 10.dp),
                                            modifier = Modifier.fillMaxSize()
                                        ) {
                                            if (driveGroups.isNotEmpty()) {
                                                driveGroups.forEach { (groupLabel, groupItems) ->
                                                    item(key = "dg_hdr_$groupLabel", span = { GridItemSpan(maxLineSpan) }) {
                                                        val allGroupSelected = remember(groupItems, selectedIds) {
                                                            groupItems.isNotEmpty() && groupItems.all { it.id in selectedIds }
                                                        }
                                                        TelegramDriveGroupHeader(
                                                            label = groupLabel,
                                                            count = groupItems.size,
                                                            allSelected = allGroupSelected,
                                                            onToggleSelectGroup = { toggleDriveGroupSelection(groupItems) }
                                                        )
                                                    }
                                                    items(
                                                        count = groupItems.size,
                                                        key = { idx -> "${groupItems[idx].parentChatId}_${groupItems[idx].id}" },
                                                        span = { idx ->
                                                            if (isMosaic && safeCols >= 2 && idx % 5 == 0) GridItemSpan(2) else GridItemSpan(1)
                                                        },
                                                        contentType = { idx -> if (groupItems[idx] is TelegramDriveItem.Folder) "folder" else "file" }
                                                    ) { idx ->
                                                        val item = groupItems[idx]
                                                        val stats = if (showFolderSizes && item is TelegramDriveItem.Folder) {
                                                            val key = if (item.isVirtual) item.virtualId?.let { "vf:$it" } else "chat:${item.telegramChatId}"
                                                            key?.let { folderStatsMap[it] }
                                                        } else null
                                                        TelegramDriveGridCard(
                                                            item = item,
                                                            isSelected = item.id in selectedIds,
                                                            folderStats = stats,
                                                            liveThumbnailPathsFlow = repository.liveThumbnailPaths,
                                                            liveFileProgressFlow = repository.liveFileProgress,
                                                            onRequestThumbnail = requestThumbCallback,
                                                            onCancelThumbnail = cancelThumbCallback,
                                                            onClick = {
                                                                if (selectedIds.isNotEmpty()) {
                                                                    selectedIds = if (item.id in selectedIds) selectedIds - item.id else selectedIds + item.id
                                                                } else {
                                                                    when (item) {
                                                                        is TelegramDriveItem.Folder -> navigateIntoFolder(item)
                                                                        is TelegramDriveItem.File -> openCloudFileInEmre(
                                                                            item,
                                                                            visibleItems.filterIsInstance<TelegramDriveItem.File>()
                                                                        )
                                                                    }
                                                                }
                                                            },
                                                            onLongClick = {
                                                                selectedIds = if (item.id in selectedIds) selectedIds - item.id else selectedIds + item.id
                                                            }
                                                        )
                                                    }
                                                }
                                            } else {
                                            items(
                                                count = visibleItems.size,
                                                key = { idx -> "${visibleItems[idx].parentChatId}_${visibleItems[idx].id}" },
                                                span = { idx ->
                                                    if (isMosaic && safeCols >= 2 && idx % 5 == 0) GridItemSpan(2) else GridItemSpan(1)
                                                },
                                                contentType = { idx -> if (visibleItems[idx] is TelegramDriveItem.Folder) "folder" else "file" }
                                            ) { idx ->
                                                val item = visibleItems[idx]
                                                val stats = if (showFolderSizes && item is TelegramDriveItem.Folder) {
                                                    val key = if (item.isVirtual) item.virtualId?.let { "vf:$it" } else "chat:${item.telegramChatId}"
                                                    key?.let { folderStatsMap[it] }
                                                } else null
                                                TelegramDriveGridCard(
                                                    item = item,
                                                    isSelected = item.id in selectedIds,
                                                    folderStats = stats,
                                                    liveThumbnailPathsFlow = repository.liveThumbnailPaths,
                                                    liveFileProgressFlow = repository.liveFileProgress,
                                                    onRequestThumbnail = requestThumbCallback,
                                                    onCancelThumbnail = cancelThumbCallback,
                                                    onClick = {
                                                        if (selectedIds.isNotEmpty()) {
                                                            selectedIds = if (item.id in selectedIds) selectedIds - item.id else selectedIds + item.id
                                                        } else {
                                                            when (item) {
                                                                is TelegramDriveItem.Folder -> navigateIntoFolder(item)
                                                                is TelegramDriveItem.File -> openCloudFileInEmre(
                                                                    item,
                                                                    visibleItems.filterIsInstance<TelegramDriveItem.File>()
                                                                )
                                                            }
                                                        }
                                                    },
                                                    onLongClick = {
                                                        selectedIds = if (item.id in selectedIds) selectedIds - item.id else selectedIds + item.id
                                                    }
                                                )
                                            }
                                            }
                                        }
                                        HomeFastGridScrollbar(
                                            gridState = driveGridState,
                                            thumbColor = MaterialTheme.colorScheme.primary,
                                            sections = fastSections,
                                            previewSections = fastSections
                                        )
                                        val showDriveGridBackToTop by remember(driveGridState) {
                                            derivedStateOf { driveGridState.firstVisibleItemIndex > 2 }
                                        }
                                        CollectionBackToTopButton(
                                            visible = showDriveGridBackToTop,
                                            onClick = { scope.launch { driveGridState.scrollToItem(0) } },
                                            bottomPadding = 96.dp
                                        )
                                    }
                                }
                            } else {
                                val fastSections = remember(visibleItems, sortOrder) {
                                    buildTelegramFastScrollSections(visibleItems, sortOrder)
                                }
                                val driveListGroups = remember(visibleItems, driveGroupByKey) {
                                    buildTelegramDriveGroups(visibleItems, driveGroupByKey)
                                }
                                val listFlatWithHeaders = remember(visibleItems, driveListGroups) {
                                    if (driveListGroups.isEmpty()) {
                                        visibleItems.map { Pair<String?, TelegramDriveItem?>(null, it) }
                                    } else {
                                        buildList {
                                            driveListGroups.forEach { (label, groupItems) ->
                                                add(label to null)
                                                groupItems.forEach { add(null to it) }
                                            }
                                        }
                                    }
                                }
                                val driveListGroupMap = remember(driveListGroups) { driveListGroups.toMap() }
                                Box(modifier = Modifier.fillMaxSize()) {
                                    LazyColumn(
                                        state = driveListState,
                                        modifier = Modifier.fillMaxSize(),
                                        flingBehavior = flingBehavior,
                                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 112.dp),
                                        verticalArrangement = Arrangement.spacedBy(if (viewMode == TelegramViewMode.COMPACT) 6.dp else 8.dp)
                                    ) {
                                        items(
                                            listFlatWithHeaders,
                                            key = { (hdr, item) ->
                                                if (hdr != null) "dl_hdr_$hdr" else "${item!!.parentChatId}_${item.id}"
                                            },
                                            contentType = { (hdr, item) ->
                                                if (hdr != null) "header" else if (item is TelegramDriveItem.Folder) "folder" else "file"
                                            }
                                        ) { (hdr, maybeItem) ->
                                            if (hdr != null) {
                                                val groupItems = driveListGroupMap[hdr].orEmpty()
                                                val allGroupSelected = remember(groupItems, selectedIds) {
                                                    groupItems.isNotEmpty() && groupItems.all { it.id in selectedIds }
                                                }
                                                TelegramDriveGroupHeader(
                                                    label = hdr,
                                                    count = groupItems.size,
                                                    allSelected = allGroupSelected,
                                                    onToggleSelectGroup = {
                                                        val ids = groupItems.map { it.id }.toSet()
                                                        selectedIds = if (ids.isNotEmpty() && ids.all { it in selectedIds }) {
                                                            selectedIds - ids
                                                        } else {
                                                            selectedIds + ids
                                                        }
                                                    }
                                                )
                                                return@items
                                            }
                                            val item = maybeItem ?: return@items
                                            val stats = if (showFolderSizes && item is TelegramDriveItem.Folder) {
                                                val key = if (item.isVirtual) item.virtualId?.let { "vf:$it" } else "chat:${item.telegramChatId}"
                                                key?.let { folderStatsMap[it] }
                                            } else null
                                            DriveItemRow(
                                                item = item,
                                                folderStats = stats,
                                                compact = viewMode == TelegramViewMode.COMPACT,
                                                selected = item.id in selectedIds,
                                                liveThumbnailPathsFlow = repository.liveThumbnailPaths,
                                                liveFileProgressFlow = repository.liveFileProgress,
                                                onRequestThumbnail = requestThumbCallback,
                                                onCancelThumbnail = cancelThumbCallback,
                                            onClick = {
                                                if (selectedIds.isNotEmpty()) {
                                                    selectedIds = if (item.id in selectedIds) {
                                                        selectedIds - item.id
                                                    } else {
                                                        selectedIds + item.id
                                                    }
                                                } else {
                                                    when (item) {
                                                        is TelegramDriveItem.Folder -> navigateIntoFolder(item)
                                                        is TelegramDriveItem.File -> openCloudFileInEmre(
                                                            item,
                                                            visibleItems.filterIsInstance<TelegramDriveItem.File>()
                                                        )
                                                    }
                                                }
                                            },
                                            onLongClick = {
                                                selectedIds = selectedIds + item.id
                                            },
                                            onTogglePinnedOffline = {
                                                when (item) {
                                                    is TelegramDriveItem.File -> {
                                                        repository.togglePinnedOffline(item) { msg ->
                                                            scope.launch(Dispatchers.Main) { onMessage(msg) }
                                                        }
                                                    }
                                                    is TelegramDriveItem.Folder -> {
                                                        repository.toggleFolderPinnedOffline(item) { msg ->
                                                            scope.launch(Dispatchers.Main) { onMessage(msg) }
                                                        }
                                                    }
                                                }
                                            },
                                            onToggleFolderEncrypt = if (item is TelegramDriveItem.Folder && !item.isSecure) {
                                                {
                                                    val next = !item.encryptOnUpload
                                                    repository.setFolderEncryptOnUpload(
                                                        chatId = if (item.isVirtual) null else item.telegramChatId,
                                                        virtualFolderId = if (item.isVirtual) item.virtualId else null,
                                                        enabled = next
                                                    )
                                                    onMessage(
                                                        if (next) "Uploads to ${item.name} will be encrypted"
                                                        else "Encryption disabled for ${item.name}"
                                                    )
                                                }
                                            } else null,
                                            onDownload = {
                                                when (item) {
                                                    is TelegramDriveItem.File -> {
                                                        repository.saveFileToDownloads(item) { res ->
                                                            scope.launch(Dispatchers.Main) {
                                                                res.onSuccess { onMessage("Saved to $it") }
                                                                    .onFailure { onMessage(it.message ?: "Download failed") }
                                                            }
                                                        }
                                                    }
                                                    is TelegramDriveItem.Folder -> {
                                                        repository.downloadFolderContents(item)
                                                        onMessage("Downloading folder contents")
                                                    }
                                                }
                                            },
                                            onToggleStar = { repository.toggleStarred(item) },
                                            onCopyClipboard = if (item is TelegramDriveItem.File) {
                                                {
                                                    TelegramCloudClipboard.set(isCut = false, files = listOf(item))
                                                    onMessage("Copied ${item.name} — switch tab or folder to paste")
                                                }
                                            } else null,
                                            onCutClipboard = if (item is TelegramDriveItem.File) {
                                                {
                                                    TelegramCloudClipboard.set(isCut = true, files = listOf(item))
                                                    onMessage("Cut ${item.name} — switch tab or folder to paste")
                                                }
                                            } else null,
                                            onCopyToFolder = if (item is TelegramDriveItem.File) { { copyTargets = listOf(item) } } else null,
                                            onMove = if (item is TelegramDriveItem.File) { { moveTargets = listOf(item) } } else null,
                                            onFolderColor = if (item is TelegramDriveItem.Folder) { { colorTargetFolder = item } } else null,
                                            onInspectZip = if (item is TelegramDriveItem.File && TelegramDriveFileUtils.isZipArchive(item.name, item.mimeType)) {
                                                { zipPeekFile = item }
                                            } else null,
                                            onProperties = if (item is TelegramDriveItem.File) { { inspectorFile = item } } else null,
                                            onRename = { renameTarget = item },
                                            onShare = {
                                                when (item) {
                                                    is TelegramDriveItem.File -> shareTarget = item
                                                    is TelegramDriveItem.Folder -> {
                                                        if (!item.isVirtual) {
                                                            repository.getFolderInviteLink(item.telegramChatId) { link ->
                                                                scope.launch(Dispatchers.Main) {
                                                                    if (link != null) {
                                                                        copyTextToClipboard(context, link)
                                                                        onMessage("Invite link copied")
                                                                    } else {
                                                                        onMessage("Could not generate invite link")
                                                                    }
                                                                }
                                                            }
                                                        } else {
                                                            onMessage("Virtual folders are private to Saved Messages")
                                                        }
                                                    }
                                                }
                                            },
                                                onDelete = { deleteConfirmItems = listOf(item) }
                                            )
                                        }
                                    }
                                    HomeFastScrollbar(
                                        listState = driveListState,
                                        topContentPadding = 6.dp,
                                        bottomContentPadding = 112.dp,
                                        thumbColor = MaterialTheme.colorScheme.primary,
                                        sections = fastSections,
                                        previewSections = fastSections
                                    )
                                    val showDriveListBackToTop by remember(driveListState) {
                                        derivedStateOf { driveListState.firstVisibleItemIndex > 2 }
                                    }
                                    CollectionBackToTopButton(
                                        visible = showDriveListBackToTop,
                                        onClick = { scope.launch { driveListState.scrollToItem(0) } },
                                        bottomPadding = 96.dp
                                    )
                                }
                            }
                        }
                        }
                            }
                        }
                    }

                    TelegramDriveTab.MEDIA -> {
                        TelegramMediaTimelineView(
                            allFiles = allFiles,
                            gridColumns = mediaGridColumns,
                            gridStyle = mediaGridStyle,
                            listView = mediaListView,
                            mediaFilter = mediaFilter,
                            sortOrder = mediaSortOrder,
                            sortKey = mediaSortKey,
                            groupByMonth = mediaGroupByMonth,
                            groupBy = mediaGroupByKey,
                            isLoading = isLoadingAllFiles,
                            selectedIds = selectedIds,
                            liveThumbnailPathsFlow = repository.liveThumbnailPaths,
                            liveFileProgressFlow = repository.liveFileProgress,
                            onRequestThumbnail = requestThumbCallback,
                            onCancelThumbnail = cancelThumbCallback,
                            onOpenFile = { openCloudFileInEmre(it, allFiles) },
                            onLongPressFile = { file ->
                                selectedIds = if (file.id in selectedIds) selectedIds - file.id else selectedIds + file.id
                            },
                            onToggleGroupSelection = { groupFiles ->
                                val ids = groupFiles.map { it.id }.toSet()
                                selectedIds = if (ids.isNotEmpty() && ids.all { it in selectedIds }) {
                                    selectedIds - ids
                                } else {
                                    selectedIds + ids
                                }
                            },
                            listState = mediaListState,
                            mediaGridState = mediaGridState,
                            staggeredState = mediaStaggeredState,
                            mosaicListState = mediaMosaicState
                        )
                    }

                    TelegramDriveTab.STARRED -> {
                        if (starredItems.isEmpty()) {
                            if (isLoadingStarred) {
                                Box(modifier = Modifier.fillMaxSize())
                            } else {
                                EmptyCenterNotice("No starred items")
                            }
                        } else {
                            val starredSections = remember(starredItems, sortOrder) {
                                buildTelegramFastScrollSections(starredItems, sortOrder)
                            }
                            Box(modifier = Modifier.fillMaxSize()) {
                                LazyColumn(
                                    state = starredListState,
                                    modifier = Modifier.fillMaxSize(),
                                    flingBehavior = flingBehavior,
                                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 112.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    items(starredItems, key = { "star_${it.parentChatId}_${it.id}" }) { item ->
                                        DriveItemRow(
                                            item = item,
                                            selected = item.id in selectedIds,
                                            liveThumbnailPathsFlow = repository.liveThumbnailPaths,
                                            liveFileProgressFlow = repository.liveFileProgress,
                                            onRequestThumbnail = requestThumbCallback,
                                            onCancelThumbnail = cancelThumbCallback,
                                        onClick = {
                                            if (selectedIds.isNotEmpty()) {
                                                selectedIds = if (item.id in selectedIds) selectedIds - item.id else selectedIds + item.id
                                            } else if (item is TelegramDriveItem.File) {
                                                openCloudFileInEmre(item)
                                            } else if (item is TelegramDriveItem.Folder) {
                                                activeTab = TelegramDriveTab.DRIVE
                                                navigateIntoFolder(item)
                                            }
                                        },
                                        onLongClick = {
                                            selectedIds = if (item.id in selectedIds) selectedIds - item.id else selectedIds + item.id
                                        },
                                        onDownload = {
                                            if (item is TelegramDriveItem.File) {
                                                repository.saveFileToDownloads(item) { res ->
                                                    scope.launch(Dispatchers.Main) {
                                                        res.onSuccess { onMessage("Saved to $it") }
                                                            .onFailure { onMessage(it.message ?: "Download failed") }
                                                    }
                                                }
                                            }
                                        },
                                        onToggleStar = { repository.toggleStarred(item) },
                                        onCopyClipboard = if (item is TelegramDriveItem.File) {
                                            {
                                                TelegramCloudClipboard.set(isCut = false, files = listOf(item))
                                                onMessage("Copied ${item.name}")
                                            }
                                        } else null,
                                        onCutClipboard = if (item is TelegramDriveItem.File) {
                                            {
                                                TelegramCloudClipboard.set(isCut = true, files = listOf(item))
                                                onMessage("Cut ${item.name}")
                                            }
                                        } else null,
                                        onMove = if (item is TelegramDriveItem.File) { { moveTargets = listOf(item) } } else null,
                                        onProperties = if (item is TelegramDriveItem.File) { { propertiesTarget = item } } else null,
                                        onRename = { renameTarget = item },
                                            onShare = { if (item is TelegramDriveItem.File) shareTarget = item },
                                            onDelete = { deleteConfirmItems = listOf(item) }
                                        )
                                    }
                                }
                                HomeFastScrollbar(
                                    listState = starredListState,
                                    topContentPadding = 6.dp,
                                    bottomContentPadding = 112.dp,
                                    thumbColor = MaterialTheme.colorScheme.primary,
                                    sections = starredSections,
                                    previewSections = starredSections
                                )
                                val showStarredBackToTop by remember(starredListState) {
                                    derivedStateOf { starredListState.firstVisibleItemIndex > 2 }
                                }
                                CollectionBackToTopButton(
                                    visible = showStarredBackToTop,
                                    onClick = { scope.launch { starredListState.scrollToItem(0) } },
                                    bottomPadding = 96.dp
                                )
                            }
                        }
                    }

                    TelegramDriveTab.STORAGE -> {
                        TelegramStorageTabView(
                            repository = repository,
                            transferRepository = transferRepo,
                            transfers = transfersMap.values.sortedByDescending { it.createdAt },
                            selectedIds = selectedIds,
                            onToggleSelectFile = { file ->
                                selectedIds = if (file.id in selectedIds) selectedIds - file.id else selectedIds + file.id
                            },
                            onJumpToCategory = { filter ->
                                fileFilter = filter
                                repository.secureStore.saveString("tg_file_filter", filter.name)
                                activeTab = TelegramDriveTab.DRIVE
                            },
                            onOpenFile = { openCloudFileInEmre(it) },
                            onPickBackupFolder = { backupFolderLauncher.launch(null) },
                            onMessage = onMessage,
                        )
                    }

                    TelegramDriveTab.SETTINGS -> {
                        TelegramDriveSettingsTab(
                            repository = repository,
                            accounts = accounts,
                            activeAccountId = activeAccountId,
                            onSwitchAccount = { targetId ->
                                TelegramDriveGraph.switchAccount(context, targetId)
                            },
                            onAddAccount = {
                                TelegramDriveGraph.startAddAccount(context)
                            },
                            onExportManifest = { exportManifestLauncher.launch("emre-telegram-manifest.json") },
                            onImportManifest = { importManifestLauncher.launch(arrayOf("application/json", "*/*")) },
                            onPickBackupFolder = { backupFolderLauncher.launch(null) },
                            onPickDownloadFolder = { downloadFolderLauncher.launch(null) },
                            onOpenWatchedFolders = { showWatchedFoldersSheet = true },
                            onMessage = onMessage
                        )
                    }
                }
            }
        }

        val activeSelectableItems: List<TelegramDriveItem> = when (activeTab) {
            TelegramDriveTab.DRIVE -> visibleItems
            TelegramDriveTab.MEDIA -> allFiles.filter { file ->
                when (mediaFilter) {
                    TelegramMediaFilter.ALL -> file.isMedia
                    TelegramMediaFilter.PHOTOS -> file.isImage
                    TelegramMediaFilter.VIDEOS -> file.isVideo
                }
            }
            TelegramDriveTab.STARRED -> starredItems
            TelegramDriveTab.STORAGE -> allFiles
            else -> emptyList()
        }
        LaunchedEffect(activeTab) {
            if (selectedIds.isNotEmpty()) selectedIds = emptySet()
        }

        val tgLocalClip = localClipboard?.takeIf { it.sourcePaths.isNotEmpty() }
        val tgCloudClip = cloudClipboard?.takeIf { it.files.isNotEmpty() }
        val tgPasteCount = (tgLocalClip?.sourcePaths?.size ?: 0) + (tgCloudClip?.files?.size ?: 0)
        val tgPasteDesc = when {
            tgCloudClip != null -> if (tgCloudClip.isCut) "Move ${tgCloudClip.files.size} cloud item(s)" else "Copy ${tgCloudClip.files.size} cloud item(s)"
            tgLocalClip != null -> if (tgLocalClip.operation == ClipboardOperation.MOVE) "Move ${tgLocalClip.sourcePaths.size} local item(s)" else "Paste ${tgLocalClip.sourcePaths.size} local item(s)"
            else -> "Paste"
        }
        TelegramFloatingTopBar(
            title = topBarTitle,
            isReady = authStep == TelegramAuthStep.READY,
            activeTab = activeTab,
            selectedCount = selectedIds.size,
            allSelected = activeSelectableItems.isNotEmpty() && selectedIds.size == activeSelectableItems.size,
            searchExpanded = searchExpanded,
            searchQuery = searchQuery,
            onSearchQueryChange = { searchQuery = it },
            onToggleSearch = {
                searchExpanded = !searchExpanded
                if (!searchExpanded) {
                    searchQuery = ""
                    searchExtFilter = ""
                    searchSizeFilter = "Any"
                }
            },
            onNavigateBack = {
                when {
                    selectedIds.isNotEmpty() -> selectedIds = emptySet()
                    searchExpanded -> {
                        searchExpanded = false
                        searchQuery = ""
                        searchExtFilter = ""
                        searchSizeFilter = "Any"
                    }
                    activeTab != TelegramDriveTab.DRIVE -> activeTab = TelegramDriveTab.DRIVE
                    navStack.size > 1 -> navStack.removeAt(navStack.lastIndex)
                    else -> onBack()
                }
            },
            onSelectAll = {
                selectedIds = if (activeSelectableItems.isNotEmpty() && selectedIds.size == activeSelectableItems.size) {
                    emptySet()
                } else {
                    activeSelectableItems.map { it.id }.toSet()
                }
            },
            onOpenViewOptions = { showViewOptionsSheet = true },
            pasteCount = tgPasteCount,
            pasteDescription = tgPasteDesc,
            onPasteClick = if (tgPasteCount > 0) {
                {
                    when {
                        tgCloudClip != null -> {
                            val targetChat = currentNode.chatId ?: savedChatId
                            val targetVirtual = currentNode.virtualParentId
                            if (tgCloudClip.isCut) {
                                repository.moveDriveFiles(
                                    files = tgCloudClip.files,
                                    targetChatId = targetChat,
                                    targetVirtualFolderId = targetVirtual
                                ) { msg -> scope.launch(Dispatchers.Main) { onMessage(msg) } }
                            } else {
                                repository.copyItemsToFolder(
                                    files = tgCloudClip.files,
                                    destChatId = targetChat,
                                    destVirtualParentId = targetVirtual
                                ) { count -> scope.launch(Dispatchers.Main) { onMessage("Copied $count item(s)") } }
                            }
                            TelegramCloudClipboard.clear()
                        }
                        tgLocalClip != null -> {
                            val paths = tgLocalClip.sourcePaths
                            val isMove = tgLocalClip.operation == ClipboardOperation.MOVE
                            onClearLocalClipboard?.invoke()
                            scope.launch(Dispatchers.IO) {
                                var queued = 0
                                paths.forEach { path ->
                                    val f = File(path)
                                    if (f.isDirectory) {
                                        repository.uploadLocalFolder(
                                            folderPath = f.absolutePath,
                                            targetChatId = currentNode.chatId,
                                            targetVirtualParentId = currentNode.virtualParentId,
                                            deleteAfterUpload = isMove,
                                            onStatus = { msg -> scope.launch(Dispatchers.Main) { onMessage(msg) } }
                                        )
                                        queued++
                                    } else if (f.isFile) {
                                        repository.uploadFile(
                                            filePath = f.absolutePath,
                                            originalFileName = f.name,
                                            chatId = currentNode.chatId,
                                            virtualFolderId = currentNode.virtualParentId.takeIf { it != "0" },
                                            deleteSourceAfter = isMove,
                                            onError = { err -> scope.launch(Dispatchers.Main) { onMessage(err) } }
                                        )
                                        queued++
                                    }
                                }
                                withContext(Dispatchers.Main) {
                                    onMessage("Uploading $queued item(s) to ${currentNode.title}")
                                }
                            }
                        }
                    }
                }
            } else null,
            onPasteLongClick = if (tgPasteCount > 0) {
                {
                    onClearLocalClipboard?.invoke()
                    TelegramCloudClipboard.clear()
                    onMessage("Clipboard cleared")
                }
            } else null,
            onSync = {
                when (currentNode.nodeKind) {
                    TelegramNavKind.HOME -> {
                        repository.fetchFiles(null, forceFullSync = true)
                        repository.refreshTelegramChats()
                    }
                    TelegramNavKind.CHAT_LIST -> repository.refreshTelegramChats()
                    else -> repository.fetchFiles(currentNode.chatId, forceFullSync = true)
                }
            },
            isLoading = isCurrentFolderSyncing || isSortingVisibleItems || primaryActiveTransfer != null,
            loadingBadgeText = when {
                primaryActiveTransfer != null -> {
                    if (primaryActiveTransfer.totalSize > 0L) {
                        "${(primaryActiveTransfer.progress * 100f).toInt().coerceIn(0, 100)}%"
                    } else {
                        TelegramDriveFileUtils.formatSize(primaryActiveTransfer.downloadedSize)
                    }
                }
                isCurrentFolderSyncing && currentNode.nodeKind != TelegramNavKind.HOME && visibleItems.isNotEmpty() ->
                    "${visibleItems.size}"
                else -> null
            },
            onBadgeClick = if (primaryActiveTransfer != null) {
                { activeTab = TelegramDriveTab.STORAGE }
            } else null,
            explorerTabCount = explorerTabCount,
            onOpenExplorerTabs = onOpenExplorerTabs,
            accountCount = accounts.size,
            activeAccountProfile = accounts.firstOrNull { it.id == activeAccountId } ?: accounts.firstOrNull(),
            onOpenAccountSwitcher = if (authStep == TelegramAuthStep.READY || accounts.size > 1) {
                { showAccountSwitcherSheet = true }
            } else null,
            modifier = Modifier.align(Alignment.TopCenter)
        )

        if (authStep == TelegramAuthStep.READY) {
            if (activeTab == TelegramDriveTab.DRIVE && selectedIds.isEmpty()) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .navigationBarsPadding()
                        .padding(end = 16.dp, bottom = 92.dp)
                ) {
                    FloatingActionButton(
                        onClick = { showCreateMenu = true },
                        shape = RoundedCornerShape(18.dp),
                        containerColor = MaterialTheme.colorScheme.inverseSurface,
                        contentColor = MaterialTheme.colorScheme.inverseOnSurface
                    ) {
                        Icon(Icons.Outlined.Add, contentDescription = "Add")
                    }
                    DropdownMenu(
                        expanded = showCreateMenu,
                        onDismissRequest = { showCreateMenu = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("Upload files") },
                            onClick = {
                                showCreateMenu = false
                                uploadPickerLauncher.launch(arrayOf("*/*"))
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Upload options…") },
                            leadingIcon = { Icon(Icons.Outlined.Tune, contentDescription = null) },
                            onClick = {
                                showCreateMenu = false
                                showUploadOptionsDialog = true
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Upload folder") },
                            onClick = {
                                showCreateMenu = false
                                uploadFolderMode = "folder"
                                uploadFolderLauncher.launch(null)
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Compress folder & upload ZIP") },
                            onClick = {
                                showCreateMenu = false
                                uploadFolderMode = "zip"
                                uploadFolderLauncher.launch(null)
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("New virtual folder") },
                            onClick = {
                                showCreateMenu = false
                                createFolderMode = "virtual"
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("New channel folder") },
                            onClick = {
                                showCreateMenu = false
                                createFolderMode = "channel"
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("New secure folder") },
                            onClick = {
                                showCreateMenu = false
                                createFolderMode = "secure"
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Link existing Telegram chat") },
                            onClick = {
                                showCreateMenu = false
                                showLinkChatsSheet = true
                            }
                        )
                        DropdownMenuItem(
                            text = { Text(if (isVaultUnlocked) "Open Private Vault (Unlocked)" else "Open Private Vault") },
                            onClick = {
                                showCreateMenu = false
                                openPrivateVault()
                            }
                        )
                        if (isVaultUnlocked) {
                            DropdownMenuItem(
                                text = { Text("Lock Private Vault") },
                                onClick = {
                                    showCreateMenu = false
                                    repository.lockVault()
                                    onMessage("Vault locked")
                                }
                            )
                        }
                        DropdownMenuItem(
                            text = { Text("Fetch URL to cloud") },
                            leadingIcon = { Icon(Icons.Outlined.Share, contentDescription = null) },
                            onClick = {
                                showCreateMenu = false
                                showUrlFetchDialog = true
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("New Markdown / Text note") },
                            leadingIcon = { Icon(Icons.Outlined.Edit, contentDescription = null) },
                            onClick = {
                                showCreateMenu = false
                                showNoteEditorDialog = true
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Record voice memo") },
                            leadingIcon = { Icon(Icons.Outlined.Audiotrack, contentDescription = null) },
                            onClick = {
                                showCreateMenu = false
                                showVoiceMemoSheet = true
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Save clipboard to cloud") },
                            leadingIcon = { Icon(Icons.Outlined.ContentCopy, contentDescription = null) },
                            onClick = {
                                showCreateMenu = false
                                saveClipboardToTelegram()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Pull from Rclone remote") },
                            leadingIcon = { Icon(Icons.Outlined.KeyboardArrowDown, contentDescription = null) },
                            onClick = {
                                showCreateMenu = false
                                showRclonePullSheet = true
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Play folder audio queue") },
                            leadingIcon = { Icon(Icons.Outlined.Audiotrack, contentDescription = null) },
                            onClick = {
                                showCreateMenu = false
                                val tracks = items.filterIsInstance<TelegramDriveItem.File>().filter { it.isAudio }
                                if (tracks.isEmpty()) onMessage("No audio files in this folder")
                                else audioQueueFiles = tracks
                            }
                        )
                        if (searchQuery.isNotBlank() || hasStructuredSearchFilter) {
                            DropdownMenuItem(
                                text = { Text("Pin current search as Smart Filter") },
                                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                                onClick = {
                                    showCreateMenu = false
                                    showSaveSmartFilterDialog = true
                                }
                            )
                        }
                        DropdownMenuItem(
                            text = { Text("Open Telegram Trash (${trashItems.size})") },
                            leadingIcon = { Icon(Icons.Outlined.Delete, contentDescription = null) },
                            onClick = {
                                showCreateMenu = false
                                showTrashSheet = true
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Auto-organize Saved Messages") },
                            leadingIcon = { Icon(Icons.Outlined.AutoAwesome, contentDescription = null) },
                            onClick = {
                                showCreateMenu = false
                                showAutoOrganizeDialog = true
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Backup whole phone") },
                            onClick = {
                                showCreateMenu = false
                                repository.triggerFullPhoneBackup()
                                onMessage("Whole-phone backup queued")
                            }
                        )
                    }
                }
            }

            if (authStep == TelegramAuthStep.READY && selectedIds.isNotEmpty()) {
                val selectedItems = activeSelectableItems.filter { it.id in selectedIds }
                val selectedFiles = selectedItems.filterIsInstance<TelegramDriveItem.File>()
                val tgSelectionActions = buildList {
                    if (selectedFiles.isNotEmpty()) {
                        add(
                            CatalogueSelectionAction(
                                label = "Copy",
                                icon = Icons.Outlined.ContentCopy,
                                onClick = {
                                    TelegramCloudClipboard.set(isCut = false, files = selectedFiles)
                                    selectedIds = emptySet()
                                    onMessage("Copied ${selectedFiles.size} cloud item(s) — switch tab or folder to paste")
                                }
                            )
                        )
                        add(
                            CatalogueSelectionAction(
                                label = "Cut",
                                icon = Icons.Outlined.DriveFileMove,
                                onClick = {
                                    TelegramCloudClipboard.set(isCut = true, files = selectedFiles)
                                    selectedIds = emptySet()
                                    onMessage("Cut ${selectedFiles.size} cloud item(s) — switch tab or folder to paste")
                                }
                            )
                        )
                    }
                    val singleVirtualFolder = selectedItems.singleOrNull() as? TelegramDriveItem.Folder
                    if (singleVirtualFolder != null && singleVirtualFolder.isVirtual) {
                        add(
                            CatalogueSelectionAction(
                                label = "Cover/Note",
                                icon = Icons.Outlined.Image,
                                onClick = {
                                    selectedIds = emptySet()
                                    folderCoverEditTarget = singleVirtualFolder
                                }
                            )
                        )
                    }
                    add(
                        CatalogueSelectionAction(
                            label = "Star",
                            icon = Icons.Outlined.Star,
                            onClick = {
                                selectedItems.forEach { repository.toggleStarred(it) }
                                selectedIds = emptySet()
                                onMessage("Updated starred status for ${selectedItems.size} item(s)")
                            }
                        )
                    )
                    if (selectedFiles.isNotEmpty()) {
                        add(
                            CatalogueSelectionAction(
                                label = "Move",
                                icon = Icons.Outlined.DriveFileMove,
                                onClick = { moveTargets = selectedFiles }
                            )
                        )
                        add(
                            CatalogueSelectionAction(
                                label = "Rclone",
                                icon = Icons.Outlined.FolderCopy,
                                onClick = { rcloneCopyTargets = selectedFiles }
                            )
                        )
                        add(
                            CatalogueSelectionAction(
                                label = "Tags",
                                icon = Icons.Outlined.Edit,
                                onClick = { bulkCaptionTargets = selectedFiles }
                            )
                        )
                        add(
                            CatalogueSelectionAction(
                                label = "Rename",
                                icon = Icons.Outlined.Edit,
                                onClick = { batchRenameTargets = selectedFiles }
                            )
                        )
                        add(
                            CatalogueSelectionAction(
                                label = "ZIP",
                                icon = Icons.Outlined.Archive,
                                onClick = { zipBuilderTargets = selectedFiles }
                            )
                        )
                        add(
                            CatalogueSelectionAction(
                                label = "Send",
                                icon = Icons.Outlined.Send,
                                onClick = { forwardOrAccountTargets = selectedFiles }
                            )
                        )
                        add(
                            CatalogueSelectionAction(
                                label = "Link",
                                icon = Icons.Outlined.Folder,
                                onClick = { shortcutTargets = selectedFiles }
                            )
                        )
                        if (selectedFiles.size == 1) {
                            val single = selectedFiles.first()
                            add(
                                CatalogueSelectionAction(
                                    label = "LAN QR",
                                    icon = Icons.Outlined.Share,
                                    onClick = {
                                        selectedIds = emptySet()
                                        repository.startLanShareForFile(single) { res ->
                                            res.fold(
                                                onSuccess = { showLanQrSheet = true },
                                                onFailure = { onMessage(it.message ?: "LAN share failed") }
                                            )
                                        }
                                    }
                                )
                            )
                            add(
                                CatalogueSelectionAction(
                                    label = "Convert",
                                    icon = Icons.Outlined.AutoAwesome,
                                    onClick = {
                                        selectedIds = emptySet()
                                        convertOcrFile = single
                                    }
                                )
                            )
                        }
                        add(
                            CatalogueSelectionAction(
                                label = "Trash",
                                icon = Icons.Outlined.Delete,
                                onClick = {
                                    repository.moveFilesToTrash(selectedFiles)
                                    selectedIds = emptySet()
                                    onMessage("Moved ${selectedFiles.size} file(s) to Trash")
                                }
                            )
                        )
                    }
                    add(
                        CatalogueSelectionAction(
                            label = "Delete",
                            icon = Icons.Outlined.DeleteOutline,
                            isDestructive = true,
                            onClick = { deleteConfirmItems = selectedItems }
                        )
                    )
                }
                CollectionSelectionActionBar(
                    actions = tgSelectionActions,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                )
            } else {
                Column(
                    modifier = Modifier.align(Alignment.BottomCenter),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    if (audioQueueFiles.isNotEmpty()) {
                        TelegramFolderAudioQueueBar(
                            queue = audioQueueFiles,
                            repository = repository,
                            onClose = { audioQueueFiles = emptyList() }
                        )
                    }
                    TelegramFloatingNavigationBar(
                        activeTab = activeTab,
                        activeTransfersCount = activeTransfersCount,
                        onSelectTab = { activeTab = it }
                    )
                }
            }
        }
    }

    // ---- Sheets & Dialogs ----
    if (showViewOptionsSheet && activeTab == TelegramDriveTab.MEDIA) {
        HomeViewOptionsBottomSheet(
            sortOrder = mediaSortKey,
            groupBy = mediaGroupByKey,
            gridColumns = mediaGridColumns.coerceIn(1, 6),
            gridStyle = mediaGridStyle,
            onSortOrderChange = { nextKey ->
                mediaSortKey = nextKey
                repository.secureStore.saveString("tg_media_sort_key", nextKey)
                val legacySort = when (nextKey) {
                    "date_taken_asc", "date_added_asc" -> TelegramSortOrder.DATE_ASC
                    "name_asc" -> TelegramSortOrder.NAME_ASC
                    "name_desc" -> TelegramSortOrder.NAME_DESC
                    "size_asc" -> TelegramSortOrder.SIZE_ASC
                    "size_desc" -> TelegramSortOrder.SIZE_DESC
                    else -> TelegramSortOrder.DATE_DESC
                }
                mediaSortOrder = legacySort
                repository.secureStore.saveString("tg_media_sort_order", legacySort.name)
            },
            onGroupByChange = { nextGroup ->
                mediaGroupByKey = nextGroup
                repository.secureStore.saveString("tg_media_group_by_key", nextGroup)
                mediaGroupByMonth = nextGroup == "month"
                repository.secureStore.saveBoolean("tg_media_group_by_month", mediaGroupByMonth)
            },
            onGridColumnsChange = { cols ->
                mediaGridColumns = cols.coerceIn(1, 6)
                repository.secureStore.saveInt("tg_media_grid_cols", mediaGridColumns)
            },
            onGridStyleChange = { nextStyle ->
                mediaGridStyle = nextStyle
                repository.secureStore.saveString("tg_media_grid_style", nextStyle)
            },
            showListOption = true,
            listViewSelected = mediaListView,
            onListViewSelected = { nextList ->
                mediaListView = nextList
                repository.secureStore.saveBoolean("tg_media_list_view", nextList)
            },
            hideFolderSortSection = true,
            onDismiss = { showViewOptionsSheet = false }
        )
    } else if (showViewOptionsSheet) {
        HomeViewOptionsBottomSheet(
            sortOrder = driveSortKey,
            groupBy = driveGroupByKey,
            gridColumns = gridColumns.coerceIn(1, 6),
            gridStyle = driveGridStyle,
            onSortOrderChange = { nextKey ->
                driveSortKey = nextKey
                repository.secureStore.saveString("tg_drive_sort_key", nextKey)
                val mapped = when (nextKey) {
                    "date_taken_asc", "date_added_asc" -> TelegramSortOrder.DATE_ASC
                    "name_asc" -> TelegramSortOrder.NAME_ASC
                    "name_desc" -> TelegramSortOrder.NAME_DESC
                    "size_asc" -> TelegramSortOrder.SIZE_ASC
                    "size_desc" -> TelegramSortOrder.SIZE_DESC
                    else -> TelegramSortOrder.DATE_DESC
                }
                sortOrder = mapped
                repository.secureStore.saveString("tg_sort_order", mapped.name)
            },
            onGroupByChange = { nextGroup ->
                driveGroupByKey = nextGroup
                repository.secureStore.saveString("tg_drive_group_by_key", nextGroup)
                val mappedGroup = when (nextGroup) {
                    "day", "month", "year" -> FileGroupBy.DATE
                    "initial" -> FileGroupBy.INITIAL
                    "folder" -> FileGroupBy.TYPE
                    else -> FileGroupBy.NONE
                }
                groupBy = mappedGroup
                repository.secureStore.saveString("tg_group_by", mappedGroup.name)
            },
            onGridColumnsChange = { cols ->
                gridColumns = cols.coerceIn(1, 6)
                repository.secureStore.saveInt("tg_grid_cols", gridColumns)
            },
            onGridStyleChange = { nextStyle ->
                driveGridStyle = nextStyle
                repository.secureStore.saveString("tg_drive_grid_style", nextStyle)
            },
            showListOption = true,
            listViewSelected = viewMode != TelegramViewMode.GRID,
            onListViewSelected = { nextList ->
                val mapped = if (nextList) TelegramViewMode.LIST else TelegramViewMode.GRID
                viewMode = mapped
                repository.secureStore.saveString("tg_view_mode", mapped.name)
            },
            sortSectionTitle = "Sort Files",
            hideFolderSortSection = true,
            onDismiss = { showViewOptionsSheet = false }
        )
    }

    if (showLinkChatsSheet) {
        TelegramLinkChatsSheet(
            repository = repository,
            onDismiss = { showLinkChatsSheet = false },
            onMessage = onMessage
        )
    }

    colorTargetFolder?.let { folder ->
        TelegramFolderColorSheet(
            folder = folder,
            onSelectColor = { chosen ->
                repository.setFolderColor(folder, chosen.key)
                colorTargetFolder = null
                onMessage("Folder color set to ${chosen.label}")
            },
            onDismiss = { colorTargetFolder = null }
        )
    }

    propertiesTarget?.let { file ->
        TelegramFilePropertiesSheet(
            file = file,
            onOpen = {
                propertiesTarget = null
                openCloudFileInEmre(file)
            },
            onDownload = {
                propertiesTarget = null
                repository.saveFileToDownloads(file) { res ->
                    scope.launch(Dispatchers.Main) {
                        res.onSuccess { onMessage("Saved to $it") }
                            .onFailure { onMessage(it.message ?: "Download failed") }
                    }
                }
            },
            onInspectZip = if (TelegramDriveFileUtils.isZipArchive(file.name, file.mimeType)) {
                {
                    propertiesTarget = null
                    inspectZipCloudFile(file)
                }
            } else null,
            onCopyToFolder = {
                propertiesTarget = null
                copyTargets = listOf(file)
            },
            onMove = {
                propertiesTarget = null
                moveTargets = listOf(file)
            },
            onRename = {
                propertiesTarget = null
                renameTarget = file
            },
            onShare = {
                propertiesTarget = null
                shareTarget = file
            },
            onToggleStar = {
                repository.toggleStarred(file)
                propertiesTarget = null
            },
            onDelete = {
                propertiesTarget = null
                deleteConfirmItems = listOf(file)
            },
            onDismiss = { propertiesTarget = null }
        )
    }

    zipInspectTarget?.let { (zipFile, displayName) ->
        TelegramZipInspectorSheet(
            zipFile = zipFile,
            displayName = displayName,
            onDismiss = { zipInspectTarget = null },
            onMessage = onMessage
        )
    }

    if (showVaultUnlockDialog) {
        TelegramVaultUnlockDialog(
            masterPassword = repository.masterPassword,
            sessionVault = repository.sessionVault,
            onUnlocked = {
                showVaultUnlockDialog = false
                onMessage("Vault unlocked")
                val targetFolder = pendingSecureFolder
                val openVault = pendingVaultOpen
                pendingSecureFolder = null
                pendingVaultOpen = false
                if (targetFolder != null) {
                    if (targetFolder.isVirtual) {
                        navStack.add(
                            FolderNavNode(
                                chatId = currentNode.chatId,
                                virtualParentId = targetFolder.virtualId ?: "0",
                                title = targetFolder.name
                            )
                        )
                    } else {
                        navStack.add(
                            FolderNavNode(
                                chatId = targetFolder.telegramChatId,
                                virtualParentId = "0",
                                title = targetFolder.name
                            )
                        )
                        repository.fetchFiles(targetFolder.telegramChatId)
                    }
                } else if (openVault) {
                    val vaultFolder = repository.ensureVaultFolder()
                    activeTab = TelegramDriveTab.DRIVE
                    while (navStack.size > 1) navStack.removeAt(navStack.lastIndex)
                    navStack.add(FolderNavNode(chatId = null, virtualParentId = vaultFolder.virtualId ?: "0", title = vaultFolder.name))
                }
            },
            onDismiss = {
                showVaultUnlockDialog = false
                pendingSecureFolder = null
                pendingVaultOpen = false
            }
        )
    }

    createFolderMode?.let { mode ->
        var folderName by remember(mode) { mutableStateOf("") }
        val title = when (mode) {
            "secure" -> "New Secure Folder"
            "channel" -> "New Channel Folder"
            else -> "New Virtual Folder"
        }
        AlertDialog(
            onDismissRequest = { createFolderMode = null },
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            title = { Text(title) },
            text = {
                EmreTextField(
                    value = folderName,
                    onValueChange = { folderName = it },
                    label = { Text("Folder name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    enabled = folderName.isNotBlank(),
                    onClick = {
                        when (mode) {
                            "channel" -> repository.createChannelFolder(folderName) {
                                scope.launch(Dispatchers.Main) { onMessage(it) }
                            }
                            "secure" -> repository.createSecureChannelFolder(folderName) {
                                scope.launch(Dispatchers.Main) { onMessage(it) }
                            }
                            else -> {
                                val parent = if (currentNode.virtualParentId != "0") {
                                    currentNode.virtualParentId
                                } else {
                                    currentNode.chatId?.toString() ?: "0"
                                }
                                repository.createVirtualFolder(folderName, parentId = parent)
                                onMessage("Folder created")
                            }
                        }
                        createFolderMode = null
                    }
                ) { Text("Create") }
            },
            dismissButton = {
                TextButton(onClick = { createFolderMode = null }) { Text("Cancel") }
            }
        )
    }

    renameTarget?.let { target ->
        var newName by remember(target) { mutableStateOf(target.name) }
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            title = { Text("Rename") },
            text = {
                EmreTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    label = { Text("Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    enabled = newName.isNotBlank(),
                    onClick = {
                        repository.renameItem(target, newName)
                        renameTarget = null
                    }
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) { Text("Cancel") }
            }
        )
    }

    shareTarget?.let { target ->
        var phone by remember(target) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { shareTarget = null },
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            title = { Text("Forward via Telegram") },
            text = {
                EmreTextField(
                    value = phone,
                    onValueChange = { phone = it },
                    label = { Text("Recipient phone (+country code)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    enabled = phone.trim().length >= 6,
                    onClick = {
                        repository.shareFileToPhone(phone, target.id, target.parentChatId) { ok, err ->
                            scope.launch(Dispatchers.Main) {
                                onMessage(if (ok) "Forwarded ${target.name}" else (err ?: "Forward failed"))
                            }
                        }
                        shareTarget = null
                    }
                ) { Text("Send") }
            },
            dismissButton = {
                TextButton(onClick = { shareTarget = null }) { Text("Cancel") }
            }
        )
    }

    deleteConfirmItems?.let { targets ->
        AlertDialog(
            onDismissRequest = { deleteConfirmItems = null },
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            title = { Text("Delete Permanently") },
            text = {
                Text(
                    if (targets.size == 1) {
                        "Delete \"${targets.first().name}\" from Telegram?"
                    } else {
                        "Delete ${targets.size} items from Telegram?"
                    }
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        repository.permanentlyDeleteItems(targets)
                        selectedIds = emptySet()
                        deleteConfirmItems = null
                    }
                ) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { deleteConfirmItems = null }) { Text("Cancel") }
            }
        )
    }

    moveTargets?.let { filesToMove ->
        MoveToFolderDialog(
            title = if (filesToMove.size == 1) "Move File" else "Move ${filesToMove.size} Files",
            savedChatId = savedChatId,
            folders = allFolders,
            onDismiss = { moveTargets = null },
            onSelectDestination = { targetChatId, targetVirtualId ->
                repository.moveDriveFiles(
                    files = filesToMove,
                    targetChatId = targetChatId,
                    targetVirtualFolderId = targetVirtualId
                ) { msg ->
                    scope.launch(Dispatchers.Main) { onMessage(msg) }
                }
                selectedIds = emptySet()
                moveTargets = null
            }
        )
    }

    copyTargets?.let { filesToCopy ->
        MoveToFolderDialog(
            title = if (filesToCopy.size == 1) "Copy File" else "Copy ${filesToCopy.size} Files",
            savedChatId = savedChatId,
            folders = allFolders,
            onDismiss = { copyTargets = null },
            onSelectDestination = { targetChatId, targetVirtualId ->
                repository.copyItemsToFolder(
                    files = filesToCopy,
                    destChatId = targetChatId,
                    destVirtualParentId = targetVirtualId
                ) { count ->
                    scope.launch(Dispatchers.Main) { onMessage("Copied $count item(s)") }
                }
                selectedIds = emptySet()
                copyTargets = null
            }
        )
    }

    if (showUrlFetchDialog) {
        TelegramUrlFetchDialog(
            onDismiss = { showUrlFetchDialog = false },
            onFetch = { url, customName, enc ->
                showUrlFetchDialog = false
                onMessage("Fetching URL to Telegram Drive...")
                repository.uploadFromUrl(
                    url = url,
                    customName = customName,
                    chatId = currentNode.chatId,
                    virtualFolderId = currentNode.virtualParentId,
                    encrypt = enc
                ) { res ->
                    onMessage(res.fold({ "Queued $it to cloud" }, { it.message ?: "URL fetch failed" }))
                }
            }
        )
    }

    if (showNoteEditorDialog) {
        TelegramMarkdownNoteEditorDialog(
            onDismiss = { showNoteEditorDialog = false },
            onSave = { title, content, asMd, enc ->
                showNoteEditorDialog = false
                repository.createTextNote(
                    title = title,
                    content = content,
                    isMarkdown = asMd,
                    chatId = currentNode.chatId,
                    virtualFolderId = currentNode.virtualParentId,
                    encrypt = enc
                ) { res ->
                    onMessage(res.fold({ "Saved $it to cloud" }, { it.message ?: "Note save failed" }))
                }
            }
        )
    }

    if (showVoiceMemoSheet) {
        TelegramVoiceMemoSheet(
            onDismiss = { showVoiceMemoSheet = false },
            onUploadVoiceMemo = { file, name, enc ->
                showVoiceMemoSheet = false
                repository.uploadFile(
                    filePath = file.absolutePath,
                    originalFileName = name,
                    chatId = currentNode.chatId,
                    virtualFolderId = currentNode.virtualParentId,
                    deleteSourceAfter = true,
                    encryptOnUpload = enc
                )
                onMessage("Uploading voice memo $name")
            }
        )
    }

    if (zipBuilderTargets.isNotEmpty()) {
        val targets = zipBuilderTargets
        TelegramZipBuilderDialog(
            selectedCount = targets.size,
            onDismiss = { zipBuilderTargets = emptyList() },
            onBuildZip = { archiveName, _ ->
                zipBuilderTargets = emptyList()
                selectedIds = emptySet()
                onMessage("Building $archiveName...")
                repository.zipCloudFilesAndUpload(
                    files = targets,
                    zipName = archiveName,
                    chatId = currentNode.chatId,
                    virtualFolderId = currentNode.virtualParentId
                ) { res ->
                    onMessage(res.fold({ "Uploaded $it" }, { it.message ?: "Archive build failed" }))
                }
            }
        )
    }

    zipPeekFile?.let { target ->
        TelegramCloudZipPeekSheet(
            file = target,
            repository = repository,
            currentChatId = currentNode.chatId,
            currentVirtualFolderId = currentNode.virtualParentId,
            onDismiss = { zipPeekFile = null }
        )
    }

    if (showLanQrSheet && activeLanShare != null) {
        TelegramLanQrShareSheet(
            session = activeLanShare!!,
            onStop = { repository.stopLanShare() },
            onDismiss = { showLanQrSheet = false }
        )
    }

    inspectorFile?.let { target ->
        TelegramFileInspectorSheet(
            file = target,
            repository = repository,
            onDismiss = { inspectorFile = null },
            onOpenVersions = {
                inspectorFile = null
                versionHistoryFile = target
            }
        )
    }

    convertOcrFile?.let { target ->
        TelegramCloudConvertAndOcrSheet(
            file = target,
            repository = repository,
            currentChatId = currentNode.chatId,
            currentVirtualFolderId = currentNode.virtualParentId,
            onDismiss = { convertOcrFile = null }
        )
    }

    if (bulkCaptionTargets.isNotEmpty()) {
        val targets = bulkCaptionTargets
        TelegramBulkCaptionTagDialog(
            files = targets,
            onDismiss = { bulkCaptionTargets = emptyList() },
            onApply = { add, rem, cap ->
                bulkCaptionTargets = emptyList()
                selectedIds = emptySet()
                repository.batchEditCaptionsAndTags(targets, add, rem, cap) { updated ->
                    onMessage("Updated captions/tags on $updated file(s)")
                }
            }
        )
    }

    if (batchRenameTargets.isNotEmpty()) {
        val targets = batchRenameTargets
        TelegramBatchRenameDialog(
            files = targets,
            onDismiss = { batchRenameTargets = emptyList() },
            onApply = { rule ->
                batchRenameTargets = emptyList()
                selectedIds = emptySet()
                val count = repository.batchRenameFiles(targets, rule)
                onMessage("Renamed $count file(s)")
            }
        )
    }

    if (showSaveSmartFilterDialog) {
        TelegramSaveSmartFilterDialog(
            initialQuery = searchQuery,
            initialFilter = TelegramFileFilter.ALL,
            onDismiss = { showSaveSmartFilterDialog = false },
            onSave = { name, q, _ ->
                showSaveSmartFilterDialog = false
                repository.saveSmartFilter(
                    TelegramSmartFilter(
                        id = "sf_${System.currentTimeMillis()}",
                        name = name,
                        query = q,
                        extFilter = searchExtFilter.takeIf { it.isNotBlank() }
                    )
                )
                onMessage("Pinned Smart Filter $name to Home")
            }
        )
    }

    folderCoverEditTarget?.let { folder ->
        val folderImages = items.filterIsInstance<TelegramDriveItem.File>().filter { it.isImage }
        TelegramFolderCoverAndNoteDialog(
            folder = folder,
            candidateImages = folderImages,
            onDismiss = { folderCoverEditTarget = null },
            onSave = { coverId, coverPath, note ->
                val vfId = folder.virtualId
                folderCoverEditTarget = null
                if (vfId != null) {
                    repository.updateFolderCoverAndNote(vfId, coverId ?: 0L, coverPath, note.orEmpty())
                    onMessage("Updated folder cover & note")
                }
            }
        )
    }

    if (showRclonePullSheet) {
        TelegramRclonePullSheet(
            onDismiss = { showRclonePullSheet = false },
            onPullFiles = { remote, _, entries, enc ->
                showRclonePullSheet = false
                onMessage("Pulling ${entries.size} file(s) from $remote...")
                repository.pullFilesFromRclone(
                    remoteName = remote,
                    entries = entries,
                    targetChatId = currentNode.chatId,
                    targetVirtualFolderId = currentNode.virtualParentId,
                    encrypt = enc
                ) { ok, fail ->
                    onMessage("Pulled $ok file(s) to Telegram" + if (fail > 0) " ($fail failed)" else "")
                }
            }
        )
    }

    if (forwardOrAccountTargets.isNotEmpty()) {
        val targets = forwardOrAccountTargets
        TelegramForwardOrCrossAccountDialog(
            selectedCount = targets.size,
            chats = telegramChats,
            accounts = accounts,
            activeAccountId = activeAccountId,
            onDismiss = { forwardOrAccountTargets = emptyList() },
            onForwardToChat = { chat ->
                forwardOrAccountTargets = emptyList()
                selectedIds = emptySet()
                repository.forwardFilesToChat(targets, chat.chatId) { _, msg ->
                    onMessage(msg)
                }
            },
            onCopyToAccount = { acc ->
                forwardOrAccountTargets = emptyList()
                selectedIds = emptySet()
                onMessage("Cross-copying ${targets.size} file(s) to ${acc.displayName}...")
                repository.copyFilesToAnotherAccount(
                    files = targets,
                    targetAccountId = acc.id
                ) { ok, fail ->
                    onMessage("Copied $ok file(s) to ${acc.displayName}" + if (fail > 0) " ($fail failed)" else "")
                }
            }
        )
    }

    if (showWatchedFoldersSheet) {
        TelegramWatchedFoldersSheet(
            repository = repository,
            onDismiss = { showWatchedFoldersSheet = false }
        )
    }

    if (showSmartVirtualFolderCreator) {
        TelegramSmartVirtualFolderDialog(
            initialQuery = searchQuery,
            onDismiss = { showSmartVirtualFolderCreator = false },
            onSave = { filter ->
                showSmartVirtualFolderCreator = false
                repository.saveSmartFilter(filter)
                onMessage("Pinned ${filter.name}")
            }
        )
    }

    activeSmartFolder?.let { sf ->
        TelegramSmartFolderResultsDialog(
            filter = sf,
            repository = repository,
            onDismiss = { activeSmartFolder = null },
            onOpenFile = { file ->
                activeSmartFolder = null
                inspectorFile = file
            },
            onDeleteFilter = { id ->
                repository.deleteSmartFilter(id)
                onMessage("Removed ${sf.name}")
            }
        )
    }

    if (showUnifiedAccountsDialog) {
        TelegramUnifiedAccountsDialog(
            repository = repository,
            onDismiss = { showUnifiedAccountsDialog = false },
            onSelectAccountFile = { accountId, file ->
                showUnifiedAccountsDialog = false
                if (accountId != activeAccountId) {
                    TelegramDriveGraph.switchAccount(context, accountId)
                }
                inspectorFile = file
            }
        )
    }

    versionHistoryFile?.let { target ->
        TelegramFileVersionHistorySheet(
            file = target,
            repository = repository,
            onDismiss = { versionHistoryFile = null },
            onRestored = { versionHistoryFile = null }
        )
    }

    if (showTrashSheet) {
        TelegramTrashSheet(
            repository = repository,
            onDismiss = { showTrashSheet = false }
        )
    }

    if (shortcutTargets.isNotEmpty()) {
        val targets = shortcutTargets
        val virtualFolders = items.filterIsInstance<TelegramDriveItem.Folder>().filter { it.isVirtual }
        TelegramAddShortcutFolderDialog(
            files = targets,
            folders = virtualFolders,
            onDismiss = { shortcutTargets = emptyList() },
            onPickFolder = { vfId ->
                shortcutTargets = emptyList()
                selectedIds = emptySet()
                repository.addFileShortcuts(targets, vfId)
                onMessage("Added ${targets.size} virtual shortcut(s)")
            }
        )
    }

    if (showAutoOrganizeDialog) {
        AlertDialog(
            onDismissRequest = { showAutoOrganizeDialog = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            title = { Text("Auto-Organize Saved Messages") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    MoveDestinationRow(
                        title = "By Year / Month",
                        subtitle = "Sort loose files into 2026 / December folders",
                        isSecure = false,
                        onClick = {
                            showAutoOrganizeDialog = false
                            repository.autoOrganizeSavedMessages(TelegramAutoOrganizeMode.BY_YEAR_MONTH) { res ->
                                scope.launch(Dispatchers.Main) {
                                    onMessage(
                                        if (res.movedCount == 0) "No loose files to organize"
                                        else "Organized ${res.movedCount} files into ${res.createdFoldersCount} virtual folder(s)"
                                    )
                                }
                            }
                        }
                    )
                    MoveDestinationRow(
                        title = "By Category",
                        subtitle = "Photos, Videos, PDFs, Audio, Archives, Documents",
                        isSecure = false,
                        onClick = {
                            showAutoOrganizeDialog = false
                            repository.autoOrganizeSavedMessages(TelegramAutoOrganizeMode.BY_CATEGORY) { res ->
                                scope.launch(Dispatchers.Main) {
                                    onMessage(
                                        if (res.movedCount == 0) "No loose files to organize"
                                        else "Organized ${res.movedCount} files into ${res.createdFoldersCount} virtual folder(s)"
                                    )
                                }
                            }
                        }
                    )
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { showAutoOrganizeDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showUploadOptionsDialog) {
        var dialogMode by remember { mutableStateOf(activeUploadMode) }
        val currentFolderEnc = repository.isFolderEncryptOnUpload(currentNode.chatId, currentNode.virtualParentId)
        var dialogEncrypt by remember { mutableStateOf(defaultEncryptOnUpload || currentFolderEnc) }
        var dialogFolderEncrypt by remember { mutableStateOf(currentFolderEnc) }
        AlertDialog(
            onDismissRequest = { showUploadOptionsDialog = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            title = { Text("Upload Options") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    FileToolScrollableChoicePillRow(
                        options = TelegramUploadMode.entries.toList(),
                        selectedOption = dialogMode,
                        labelFor = { it.label },
                        onSelect = { dialogMode = it },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Surface(
                        onClick = { dialogEncrypt = !dialogEncrypt },
                        shape = RoundedCornerShape(12.dp),
                        color = if (dialogEncrypt) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = if (dialogEncrypt) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Encrypt this upload", style = MaterialTheme.typography.bodyMedium)
                            Text(if (dialogEncrypt) "On" else "Off", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    if (currentNode.nodeKind == TelegramNavKind.FOLDER && (currentNode.chatId != null || currentNode.virtualParentId != "0")) {
                        Surface(
                            onClick = {
                                dialogFolderEncrypt = !dialogFolderEncrypt
                                repository.setFolderEncryptOnUpload(
                                    chatId = if (currentNode.virtualParentId == "0") currentNode.chatId else null,
                                    virtualFolderId = currentNode.virtualParentId.takeIf { it != "0" },
                                    enabled = dialogFolderEncrypt
                                )
                            },
                            shape = RoundedCornerShape(12.dp),
                            color = if (dialogFolderEncrypt) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
                            contentColor = if (dialogFolderEncrypt) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Always encrypt this folder", style = MaterialTheme.typography.bodyMedium)
                                Text(if (dialogFolderEncrypt) "On" else "Off", style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingUploadModeOverride = dialogMode
                        pendingEncryptOverride = dialogEncrypt
                        showUploadOptionsDialog = false
                        uploadPickerLauncher.launch(arrayOf("*/*"))
                    }
                ) {
                    Text("Choose Files")
                }
            },
            dismissButton = {
                TextButton(onClick = { showUploadOptionsDialog = false }) { Text("Cancel") }
            }
        )
    }

    rcloneCopyTargets?.let { filesToRclone ->
        TelegramRcloneDestinationDialog(
            title = if (filesToRclone.size == 1) "Copy to Rclone" else "Copy ${filesToRclone.size} Files to Rclone",
            initialRemote = rcloneMirrorRemote,
            initialPath = rcloneMirrorPath,
            confirmLabel = "Copy",
            onDismiss = { rcloneCopyTargets = null },
            onConfirm = { remote, path ->
                rcloneCopyTargets = null
                selectedIds = emptySet()
                onMessage("Copying ${filesToRclone.size} file(s) to $remote…")
                repository.copyFilesToRclone(
                    files = filesToRclone,
                    remoteName = remote,
                    remotePath = path,
                    onComplete = { copied, failed ->
                        scope.launch(Dispatchers.Main) {
                            onMessage(
                                if (failed == 0) "Copied $copied file(s) to $remote"
                                else "Copied $copied file(s) to $remote ($failed failed)"
                            )
                        }
                    }
                )
            }
        )
    }

    if (showAccountSwitcherSheet) {
        ModalBottomSheet(
            onDismissRequest = { showAccountSwitcherSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            dragHandle = { BottomSheetDefaults.DragHandle() }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Telegram Accounts",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                accounts.forEach { account ->
                    val isActive = account.id == activeAccountId
                    Surface(
                        onClick = {
                            showAccountSwitcherSheet = false
                            if (!isActive) {
                                TelegramDriveGraph.switchAccount(context, account.id)
                            }
                        },
                        shape = RoundedCornerShape(14.dp),
                        color = if (isActive) {
                            MaterialTheme.colorScheme.inverseSurface
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHigh
                        },
                        contentColor = if (isActive) {
                            MaterialTheme.colorScheme.inverseOnSurface
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            TelegramAccountAvatar(
                                photoPath = account.profilePhotoPath,
                                label = account.label,
                                size = 34.dp,
                                inverted = isActive
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = account.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                )
                                val subtitle = account.secondaryLabel
                                    ?: if (account.isAuthorized) "Signed in" else "Sign-in incomplete"
                                Text(
                                    text = subtitle,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isActive) {
                                        MaterialTheme.colorScheme.inverseOnSurface.copy(alpha = 0.78f)
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    maxLines = 1
                                )
                            }
                            if (isActive) {
                                Icon(
                                    imageVector = Icons.Outlined.Check,
                                    contentDescription = "Active",
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(2.dp))
                TelegramPrimaryPillButton(
                    label = "Add Account",
                    onClick = {
                        showAccountSwitcherSheet = false
                        TelegramDriveGraph.startAddAccount(context)
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
            }
        }
    }
}

@Composable
private fun MoveToFolderDialog(
    title: String,
    savedChatId: Long,
    folders: List<TelegramDriveItem.Folder>,
    onDismiss: () -> Unit,
    onSelectDestination: (targetChatId: Long, targetVirtualId: String) -> Unit
) {
    val channelFolders = remember(folders) { folders.filter { !it.isVirtual } }
    val virtualFolders = remember(folders) { folders.filter { it.isVirtual && !it.virtualId.isNullOrBlank() } }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        title = { Text(title) },
        text = {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                item(key = "dest_saved_root") {
                    MoveDestinationRow(
                        title = "Saved Messages",
                        subtitle = "Root drive",
                        isSecure = false,
                        onClick = { onSelectDestination(savedChatId, "0") }
                    )
                }
                if (channelFolders.isNotEmpty()) {
                    item(key = "hdr_channels") {
                        Text(
                            text = "Channel Folders",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 6.dp, bottom = 2.dp)
                        )
                    }
                    items(channelFolders, key = { "ch_${it.telegramChatId}" }) { folder ->
                        MoveDestinationRow(
                            title = folder.name,
                            subtitle = if (folder.isSecure) "Secure channel" else "Channel folder",
                            isSecure = folder.isSecure,
                            onClick = { onSelectDestination(folder.telegramChatId, "0") }
                        )
                    }
                }
                if (virtualFolders.isNotEmpty()) {
                    item(key = "hdr_virtual") {
                        Text(
                            text = "Virtual Folders",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 6.dp, bottom = 2.dp)
                        )
                    }
                    items(virtualFolders, key = { "vf_${it.virtualId}" }) { folder ->
                        MoveDestinationRow(
                            title = folder.name,
                            subtitle = if (folder.isSecure) "Encrypted virtual folder" else "Virtual folder",
                            isSecure = folder.isSecure,
                            onClick = {
                                onSelectDestination(
                                    folder.parentChatId.takeIf { it != 0L } ?: savedChatId,
                                    folder.virtualId ?: "0"
                                )
                            }
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun MoveDestinationRow(
    title: String,
    subtitle: String,
    isSecure: Boolean,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = if (isSecure) Icons.Outlined.Lock else Icons.Outlined.Folder,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(20.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DriveItemRow(
    item: TelegramDriveItem,
    folderStats: TelegramFolderStats? = null,
    selected: Boolean,
    compact: Boolean = false,
    liveThumbnailPathsFlow: StateFlow<Map<Int, String>> = EmptyLiveThumbnailPathsFlow,
    liveFileProgressFlow: StateFlow<Map<Int, TelegramLiveFileProgress>> = EmptyLiveFileProgressFlow,
    onRequestThumbnail: (TelegramDriveItem.File) -> Unit = {},
    onCancelThumbnail: (TelegramDriveItem.File) -> Unit = {},
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onDownload: () -> Unit,
    onToggleStar: () -> Unit,
    onCopyClipboard: (() -> Unit)? = null,
    onCutClipboard: (() -> Unit)? = null,
    onCopyToFolder: (() -> Unit)? = null,
    onMove: (() -> Unit)? = null,
    onFolderColor: (() -> Unit)? = null,
    onInspectZip: (() -> Unit)? = null,
    onProperties: (() -> Unit)? = null,
    onTogglePinnedOffline: (() -> Unit)? = null,
    onToggleFolderEncrypt: (() -> Unit)? = null,
    onRename: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (selected) {
            MaterialTheme.colorScheme.surfaceContainerHigh
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        border = BorderStroke(
            width = 1.dp,
            color = if (selected) {
                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f)
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
            }
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = if (compact) 8.dp else 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                contentAlignment = Alignment.Center
            ) {
                if (selected) {
                    Icon(Icons.Outlined.Check, contentDescription = null)
                } else if (item is TelegramDriveItem.File) {
                    TelegramFileThumbnail(
                        item = item,
                        onRequestThumbnail = onRequestThumbnail,
                        liveThumbnailPathsFlow = liveThumbnailPathsFlow,
                        liveFileProgressFlow = liveFileProgressFlow,
                        onCancelThumbnail = onCancelThumbnail,
                        decodeSizePx = 128,
                        iconSize = 22.dp,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    val folder = item as TelegramDriveItem.Folder
                    val icon = if (folder.isSecure) Icons.Outlined.Lock else Icons.Outlined.Folder
                    val tint = if (folder.colorKey != "default") {
                        val c = TelegramFolderColor.fromKey(folder.colorKey)
                        if (c.argb != 0L) Color(c.argb) else MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    }
                    Icon(icon, contentDescription = null, tint = tint)
                }
            }

            Spacer(Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                )
                val subtitle = when (item) {
                    is TelegramDriveItem.Folder -> buildString {
                        if (folderStats != null && folderStats.itemCount > 0) {
                            append("${folderStats.itemCount} item${if (folderStats.itemCount == 1) "" else "s"}")
                            append(" · ${TelegramDriveFileUtils.formatSize(folderStats.totalBytes)}")
                        } else {
                            append(if (item.isVirtual) "Virtual folder" else "Channel folder")
                        }
                        if (item.isSecure) append(" · Encrypted")
                        else if (item.encryptOnUpload) append(" · Encrypt uploads")
                        if (item.isPinnedOffline) append(" · Offline")
                    }
                    is TelegramDriveItem.File -> buildString {
                        append(TelegramDriveFileUtils.formatSize(item.size))
                        if (item.isSplit) append(" · ${item.totalParts} parts")
                        if (item.isEncrypted) append(" · Encrypted")
                    }
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }

            val isItemPinnedOffline = when (item) {
                is TelegramDriveItem.File -> item.isPinnedOffline
                is TelegramDriveItem.Folder -> item.isPinnedOffline
            }
            if (isItemPinnedOffline) {
                Icon(
                    imageVector = Icons.Outlined.CheckCircle,
                    contentDescription = "Pinned offline",
                    modifier = Modifier
                        .padding(end = 4.dp)
                        .size(15.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (item.isStarred) {
                Icon(
                    imageVector = Icons.Outlined.Star,
                    contentDescription = null,
                    modifier = Modifier
                        .padding(end = 4.dp)
                        .size(16.dp),
                    tint = MaterialTheme.colorScheme.onSurface
                )
            }

            Box {
                IconButton(onClick = { menuExpanded = true }) {
                    Icon(Icons.Outlined.MoreVert, contentDescription = "More")
                }
                DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                    if (onInspectZip != null) {
                        DropdownMenuItem(
                            text = { Text("Inspect archive") },
                            leadingIcon = { Icon(Icons.Outlined.Archive, contentDescription = null) },
                            onClick = { menuExpanded = false; onInspectZip() }
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("Save to Downloads") },
                        onClick = { menuExpanded = false; onDownload() }
                    )
                    DropdownMenuItem(
                        text = { Text(if (item.isStarred) "Unstar" else "Star") },
                        onClick = { menuExpanded = false; onToggleStar() }
                    )
                    if (onTogglePinnedOffline != null) {
                        DropdownMenuItem(
                            text = { Text(if (isItemPinnedOffline) "Remove offline pin" else "Keep offline") },
                            leadingIcon = { Icon(Icons.Outlined.CheckCircle, contentDescription = null) },
                            onClick = { menuExpanded = false; onTogglePinnedOffline() }
                        )
                    }
                    if (onToggleFolderEncrypt != null && item is TelegramDriveItem.Folder) {
                        DropdownMenuItem(
                            text = { Text(if (item.encryptOnUpload) "Disable folder encryption" else "Encrypt on upload") },
                            leadingIcon = { Icon(if (item.encryptOnUpload) Icons.Outlined.LockOpen else Icons.Outlined.Lock, contentDescription = null) },
                            onClick = { menuExpanded = false; onToggleFolderEncrypt() }
                        )
                    }
                    if (onCopyClipboard != null) {
                        DropdownMenuItem(
                            text = { Text("Copy") },
                            leadingIcon = { Icon(Icons.Outlined.ContentCopy, contentDescription = null) },
                            onClick = { menuExpanded = false; onCopyClipboard() }
                        )
                    }
                    if (onCutClipboard != null) {
                        DropdownMenuItem(
                            text = { Text("Cut") },
                            leadingIcon = { Icon(Icons.Outlined.DriveFileMove, contentDescription = null) },
                            onClick = { menuExpanded = false; onCutClipboard() }
                        )
                    }
                    if (onCopyToFolder != null) {
                        DropdownMenuItem(
                            text = { Text("Copy to folder…") },
                            leadingIcon = { Icon(Icons.Outlined.FolderCopy, contentDescription = null) },
                            onClick = { menuExpanded = false; onCopyToFolder() }
                        )
                    }
                    if (onMove != null) {
                        DropdownMenuItem(
                            text = { Text("Move to…") },
                            leadingIcon = { Icon(Icons.Outlined.DriveFileMove, contentDescription = null) },
                            onClick = { menuExpanded = false; onMove() }
                        )
                    }
                    if (onFolderColor != null) {
                        DropdownMenuItem(
                            text = { Text("Folder color") },
                            onClick = { menuExpanded = false; onFolderColor() }
                        )
                    }
                    if (onProperties != null) {
                        DropdownMenuItem(
                            text = { Text("Properties") },
                            leadingIcon = { Icon(Icons.Outlined.Info, contentDescription = null) },
                            onClick = { menuExpanded = false; onProperties() }
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("Rename") },
                        onClick = { menuExpanded = false; onRename() }
                    )
                    DropdownMenuItem(
                        text = { Text(if (item is TelegramDriveItem.Folder) "Copy invite link" else "Forward via Telegram") },
                        leadingIcon = { Icon(Icons.Outlined.Share, contentDescription = null) },
                        onClick = { menuExpanded = false; onShare() }
                    )
                    DropdownMenuItem(
                        text = { Text("Delete", color = MaterialTheme.colorScheme.error) },
                        onClick = { menuExpanded = false; onDelete() }
                    )
                }
            }
        }
    }
}

@Composable
private fun EmptyCenterNotice(text: String) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
    }
}

private fun openLocalFileInEmreViewer(
    context: Context,
    localFile: File,
    displayName: String,
    mimeType: String,
    onOpenMediaInViewer: (MediaItem, List<MediaItem>) -> Unit,
    onOpenFileInViewer: (FileEntry, FileViewerMode) -> Unit,
    onMessage: (String) -> Unit
) {
    val fileEntry = FileExplorerEngine.toFileEntry(localFile)
    val strategy = FileExplorerHardening.resolveOpenStrategy(fileEntry)
    when (strategy) {
        FileOpenStrategy.GALLERY_VIEWER -> {
            val isVideo = mimeType.startsWith("video/", ignoreCase = true)
            val item = MediaItem(
                id = localFile.absolutePath.hashCode().toLong(),
                uri = Uri.fromFile(localFile).toString(),
                name = displayName,
                mimeType = fileEntry.mimeType.ifBlank { mimeType.ifBlank { "image/*" } },
                dateAddedSeconds = (localFile.lastModified() / 1000L).coerceAtLeast(0L),
                dateTakenMillis = localFile.lastModified().coerceAtLeast(0L),
                sizeBytes = localFile.length(),
                width = 0,
                height = 0,
                relativePath = "Telegram Drive",
                isVideo = isVideo,
                dateModifiedSeconds = (localFile.lastModified() / 1000L).coerceAtLeast(0L)
            )
            onOpenMediaInViewer(item, listOf(item))
        }
        FileOpenStrategy.PDF_VIEWER,
        FileOpenStrategy.DOCUMENT_VIEWER -> onOpenFileInViewer(fileEntry, FileViewerMode.DOCUMENT)
        FileOpenStrategy.AUDIO_PLAYER -> onOpenFileInViewer(fileEntry, FileViewerMode.AUDIO)
        FileOpenStrategy.ZIP_BROWSER -> onOpenFileInViewer(fileEntry, FileViewerMode.ZIP)
        FileOpenStrategy.APK_INSPECTOR -> onOpenFileInViewer(fileEntry, FileViewerMode.APK)
        FileOpenStrategy.TEXT_EDITOR -> onOpenFileInViewer(fileEntry, FileViewerMode.TEXT)
        FileOpenStrategy.HEX_OR_EXTERNAL -> {
            if (!FileExplorerEngine.openWithSystemApp(context, fileEntry)) {
                onOpenFileInViewer(fileEntry, FileViewerMode.HEX)
            }
        }
    }
}

private fun copyUriToScopedCache(context: Context, uri: Uri): Pair<File, String>? {
    return runCatching {
        var displayName = "upload_${System.currentTimeMillis()}"
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                c.getString(0)?.takeIf { it.isNotBlank() }?.let { displayName = it }
            }
        }
        val dest = File(
            TelegramDriveFileUtils.scopedStagingDir(context),
            "stage_${System.nanoTime()}_${displayName.replace(Regex("[\\\\/:*?\"<>|]"), "_")}"
        )
        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(dest).use { out -> input.copyTo(out) }
        } ?: return null
        dest to displayName
    }.getOrNull()
}

private fun resolveTreeUriToPath(treeUri: Uri): String? {
    val docId = runCatching { android.provider.DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull() ?: return null
    val parts = docId.split(":", limit = 2)
    val volume = parts.getOrNull(0).orEmpty()
    val relative = parts.getOrNull(1).orEmpty()
    return if (volume.equals("primary", ignoreCase = true)) {
        val base = FileExplorerEngine.primaryStorageRootPath().trimEnd('/')
        if (relative.isEmpty()) base else "$base/$relative"
    } else {
        null
    }
}

private fun copyTextToClipboard(context: Context, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText("Telegram Drive Link", text))
}


private val TG_MONTH_SHORT = arrayOf(
    "Jan", "Feb", "Mar", "Apr", "May", "Jun",
    "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"
)

private fun buildTelegramFastScrollSections(
    items: List<TelegramDriveItem>,
    sortOrder: TelegramSortOrder
): List<FastScrollSection> {
    if (items.isEmpty()) return emptyList()
    val sections = ArrayList<FastScrollSection>()
    var lastLabel: String? = null
    val cal = if (sortOrder == TelegramSortOrder.DATE_DESC || sortOrder == TelegramSortOrder.DATE_ASC) {
        java.util.Calendar.getInstance()
    } else null
    var lastYearMonth = Int.MIN_VALUE
    items.forEachIndexed { idx, item ->
        val label = when (sortOrder) {
            TelegramSortOrder.NAME_ASC, TelegramSortOrder.NAME_DESC -> {
                val ch = item.name.trim().firstOrNull()?.uppercaseChar() ?: '#'
                if (ch.isLetter()) ch.toString() else "#"
            }
            TelegramSortOrder.DATE_DESC, TelegramSortOrder.DATE_ASC -> {
                val ts = item.createdAt
                if (ts > 0L && cal != null) {
                    cal.timeInMillis = ts
                    val y = cal.get(java.util.Calendar.YEAR)
                    val m = cal.get(java.util.Calendar.MONTH)
                    val ym = y * 12 + m
                    if (ym == lastYearMonth && lastLabel != null) {
                        lastLabel!!
                    } else {
                        lastYearMonth = ym
                        "${TG_MONTH_SHORT[m.coerceIn(0, 11)]} $y"
                    }
                } else {
                    "Earlier"
                }
            }
            TelegramSortOrder.SIZE_DESC, TelegramSortOrder.SIZE_ASC -> {
                val bytes = (item as? TelegramDriveItem.File)?.size ?: 0L
                when {
                    item is TelegramDriveItem.Folder -> "Folders"
                    bytes >= 100L * 1024L * 1024L -> "100+ MB"
                    bytes >= 10L * 1024L * 1024L -> "10+ MB"
                    bytes >= 1024L * 1024L -> "1+ MB"
                    else -> "< 1 MB"
                }
            }
        }
        if (label != lastLabel) {
            sections += FastScrollSection(itemIndex = idx, label = label)
            lastLabel = label
        }
    }
    return sections
}

private val TelegramDriveBgScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)


private fun buildTelegramDriveGroups(
    items: List<TelegramDriveItem>,
    groupByKey: String
): List<Pair<String, List<TelegramDriveItem>>> {
    val key = groupByKey.trim().lowercase()
    if (key.isBlank() || key == "none" || items.isEmpty()) return emptyList()
    val dayFmt = SimpleDateFormat("MMM d, yyyy", Locale.getDefault())
    val monthFmt = SimpleDateFormat("MMMM yyyy", Locale.getDefault())
    val yearFmt = SimpleDateFormat("yyyy", Locale.getDefault())
    val map = linkedMapOf<String, MutableList<TelegramDriveItem>>()
    items.forEach { item ->
        val label = when (key) {
            "day" -> if (item.createdAt > 0L) dayFmt.format(Date(item.createdAt)) else "Earlier"
            "year" -> if (item.createdAt > 0L) yearFmt.format(Date(item.createdAt)) else "Earlier"
            "initial" -> {
                val first = item.name.trim().firstOrNull()?.uppercaseChar()
                if (first != null && first.isLetter()) first.toString() else "#"
            }
            "folder" -> when (item) {
                is TelegramDriveItem.Folder -> "Folders"
                is TelegramDriveItem.File -> TelegramDriveFileUtils.classifyFileCategory(item.name, item.mimeType).label
            }
            else -> if (item.createdAt > 0L) monthFmt.format(Date(item.createdAt)) else "Earlier"
        }
        map.getOrPut(label) { mutableListOf() }.add(item)
    }
    return map.entries.map { it.key to it.value }
}

@Composable
private fun TelegramDriveGroupHeader(
    label: String,
    count: Int,
    allSelected: Boolean,
    onToggleSelectGroup: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        GroupSelectAllCheckbox(
            allSelected = allSelected,
            contentDescription = if (allSelected) "Deselect all in $label" else "Select all in $label",
            onClick = onToggleSelectGroup
        )
        Spacer(Modifier.width(6.dp))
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
